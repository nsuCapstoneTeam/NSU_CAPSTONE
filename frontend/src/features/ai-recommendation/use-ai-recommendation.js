import { useCallback, useEffect, useMemo, useState } from 'react';
import { AUTH_API_MODE } from '../auth/api/auth-api.js';
import { tokenStore } from '../auth/api/auth-token.js';
import { localDemoStore } from '../../storage/local-demo-store.js';
import { CONSENT_VERSION } from './ai-analysis-consent.js';
import { ERROR_MESSAGES, AiRecommendationApiError, createAiRecommendationApi } from './ai-recommendation-api.js';
import { createResponseOrder, followUpAfterFailure } from './ai-recommendation-rules.js';

// AI 추천 스위치의 상태와 동작 (계약 13, NSU-215). 판단 규칙은 ai-recommendation-rules.js, 요청은 ai-recommendation-api.js에 있다.

const TURNED_OFF = {
  isTurnedOn: false,
  consent: null,
  isRecommendationEnabled: false,
  notRecommendableReasons: ['NOT_TURNED_ON'],
};

const messageOf = (error) =>
  error instanceof AiRecommendationApiError ? error.message : ERROR_MESSAGES.UNKNOWN_ERROR;

// userId: 체험 모드에서 이 브라우저에 계정별로 저장할 때만 쓴다. 서버 모드는 로그인 출입증으로 계정을 정한다
export function useAiRecommendation(userId) {
  // 계정이 바뀌면 요청 창구와 응답 순번을 함께 새로 만든다
  const { api, order } = useMemo(
    () => ({
      api: createAiRecommendationApi({
        mode: AUTH_API_MODE,
        authHeader: () => tokenStore.authHeader(),
        store: localDemoStore,
        userId,
      }),
      order: createResponseOrder(),
    }),
    [userId],
  );

  // status: null이면 아직 못 읽음. loadError: 지금 상태를 읽지 못한 문구(status가 있으면 그 값은 마지막으로 확인한 상태)
  // notice: { tone: 'ok' | 'error', text }
  const [status, setStatus] = useState(null);
  const [loadError, setLoadError] = useState('');
  const [notice, setNotice] = useState(null);
  const [busy, setBusy] = useState(false);

  // 지금 상태를 다시 읽는다. 읽었으면 true. 더 나중에 시작한 요청의 결과가 이미 보이면 이 응답은 버린다(그때도 true)
  const reload = useCallback(async () => {
    const id = order.start();
    try {
      const value = await api.get();
      if (!order.accept(id)) return true;
      setStatus(value);
      setLoadError('');
      return true;
    } catch (error) {
      if (order.accept(id)) setLoadError(messageOf(error));
      return false;
    }
  }, [api, order]);

  // 화면을 열 때 한 번 읽는다 (reload와 같은 순번 규칙)
  useEffect(() => {
    const id = order.start();
    api.get().then(
      (value) => {
        if (!order.accept(id)) return;
        setStatus(value);
        setLoadError('');
      },
      (error) => {
        if (order.accept(id)) setLoadError(messageOf(error));
      },
    );
  }, [api, order]);

  // 켜기·끄기 하나를 한 번만 보낸다. 실패하면 안내를 띄우고, 규칙에 따라 상태를 다시 읽는다. { ok, code }를 돌려준다
  async function perform(action, okText) {
    const id = order.beginChange();
    setBusy(true);
    setNotice(null);
    try {
      const next = await action();
      if (next) {
        if (order.accept(id)) {
          setStatus(next);
          setLoadError('');
        }
      } else if (!(await reload()) && order.accept(order.start())) {
        // 끄기는 204라 본문이 없다. 다시 읽지 못해도 꺼진 것은 확실하므로 화면을 꺼짐으로 둔다
        // (실패한 다시 읽기가 끄기보다 큰 번호라 새 번호로 반영한다)
        setStatus((prev) => prev && { ...prev, ...TURNED_OFF });
      }
      setNotice({ tone: 'ok', text: okText });
      return { ok: true, code: null };
    } catch (error) {
      const code = error instanceof AiRecommendationApiError ? error.code : 'UNKNOWN_ERROR';
      let text = messageOf(error);
      if (followUpAfterFailure(code) === 'reload') {
        const reloaded = await reload();
        if (code === 'NETWORK_ERROR') {
          text = reloaded
            ? '응답을 받지 못했어요. 지금 상태를 다시 불러왔으니 확인해 주세요.'
            : '응답을 받지 못했고 지금 상태도 확인하지 못했어요. 반영됐을 수 있으니 다시 불러와 확인해 주세요.';
        }
      }
      setNotice({ tone: 'error', text });
      return { ok: false, code };
    } finally {
      order.endChange();
      setBusy(false);
    }
  }

  // [다시 불러오기] 버튼용: 켜기·끄기가 진행 중이면 보내지 않는다 (그 결과는 변경이 끝난 뒤 perform이 반영한다)
  const reloadByUser = () => (order.canUserReload() ? reload() : Promise.resolve(false));

  return {
    isDemo: AUTH_API_MODE !== 'server',
    status,
    loadError,
    notice,
    busy,
    reload: reloadByUser,
    turnOn: () =>
      perform(
        () => api.turnOn({ consentVersion: CONSENT_VERSION, revision: status?.revision ?? 0 }),
        'AI 추천을 켰어요.',
      ),
    turnOff: () => perform(() => api.turnOff(), 'AI 추천을 껐어요.'),
  };
}

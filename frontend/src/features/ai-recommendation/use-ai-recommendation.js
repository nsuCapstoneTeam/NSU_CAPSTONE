import { useCallback, useEffect, useMemo, useState } from 'react';
import { AUTH_API_MODE } from '../auth/api/auth-api.js';
import { tokenStore } from '../auth/api/auth-token.js';
import { localDemoStore } from '../../storage/local-demo-store.js';
import { CONSENT_VERSION } from './ai-analysis-consent.js';
import { ERROR_MESSAGES, AiRecommendationApiError, createAiRecommendationApi } from './ai-recommendation-api.js';
import { followUpAfterFailure } from './ai-recommendation-rules.js';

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
  const api = useMemo(
    () =>
      createAiRecommendationApi({
        mode: AUTH_API_MODE,
        authHeader: () => tokenStore.authHeader(),
        store: localDemoStore,
        userId,
      }),
    [userId],
  );

  // status: null이면 아직 못 읽음. loadError: 처음 읽기에 실패한 문구. notice: { tone: 'ok' | 'error', text }
  const [status, setStatus] = useState(null);
  const [loadError, setLoadError] = useState('');
  const [notice, setNotice] = useState(null);
  const [busy, setBusy] = useState(false);

  // 지금 상태를 다시 읽는다. 성공하면 true
  const reload = useCallback(async () => {
    try {
      setStatus(await api.get());
      setLoadError('');
      return true;
    } catch (error) {
      setLoadError(messageOf(error));
      return false;
    }
  }, [api]);

  useEffect(() => {
    let cancelled = false;
    api
      .get()
      .then((value) => {
        if (!cancelled) setStatus(value);
      })
      .catch((error) => {
        if (!cancelled) setLoadError(messageOf(error));
      });
    return () => {
      cancelled = true;
    };
  }, [api]);

  // 켜기·끄기 하나를 한 번만 보낸다. 실패하면 안내를 띄우고, 규칙에 따라 상태를 다시 읽는다. { ok, code }를 돌려준다
  async function perform(action, okText) {
    setBusy(true);
    setNotice(null);
    try {
      const next = await action();
      if (next) setStatus(next);
      // 끄기는 204라 본문이 없다. 다시 읽지 못해도 꺼진 것은 확실하므로 화면을 꺼짐으로 둔다
      else if (!(await reload())) setStatus((prev) => prev && { ...prev, ...TURNED_OFF });
      setNotice({ tone: 'ok', text: okText });
      return { ok: true, code: null };
    } catch (error) {
      const code = error instanceof AiRecommendationApiError ? error.code : 'UNKNOWN_ERROR';
      let text = messageOf(error);
      if (followUpAfterFailure(code) === 'reload' && (await reload()) && code === 'NETWORK_ERROR') {
        text = '응답을 받지 못했어요. 지금 상태를 다시 불러왔으니 확인해 주세요.';
      }
      setNotice({ tone: 'error', text });
      return { ok: false, code };
    } finally {
      setBusy(false);
    }
  }

  return {
    isDemo: AUTH_API_MODE !== 'server',
    status,
    loadError,
    notice,
    busy,
    reload,
    turnOn: () =>
      perform(
        () => api.turnOn({ consentVersion: CONSENT_VERSION, revision: status?.revision ?? 0 }),
        'AI 추천을 켰어요.',
      ),
    turnOff: () => perform(() => api.turnOff(), 'AI 추천을 껐어요.'),
  };
}

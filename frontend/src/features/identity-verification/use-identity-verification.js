// 실명 본인확인 상태와 요청 (계약 docs/api/08_identity_verification.md §6, NSU-149)
// 순서: 상태 GET → (안내 확인) 시작 POST → PortOne 창 → code가 없을 때만 완료 PUT
// 모바일은 창이 끝나면 페이지가 다시 열리므로, 돌아온 주소의 값(identity-return.js)으로 완료를 이어 간다.
import { useEffect, useEffectEvent, useRef, useState } from 'react';
import { tokenStore } from '../auth/api/auth-token.js';
import { createIdentityVerificationApi } from './identity-verification-api.js';
import { identityReturn, returnUrlOf } from './identity-return.js';
import {
  CLOSED_MESSAGE,
  DONE_MESSAGE,
  WINDOW_FAILED_MESSAGE,
  failureAction,
  windowOutcome,
} from './identity-verification-rules.js';

const defaultApi = createIdentityVerificationApi({ authHeader: () => tokenStore.authHeader() });

// PortOne 창 열기. SDK는 버튼을 누른 뒤에만 불러와, 화면을 여는 것만으로 외부 요청이 가지 않게 한다 (ADR demo_environment/00 §7)
const defaultOpenWindow = (request) =>
  import('@portone/browser-sdk/v2').then((sdk) => sdk.requestIdentityVerification(request));

// 돌아온 주소의 완료 요청은 한 번만 보낸다. StrictMode가 효과를 두 번 돌려도 같은 Promise를 쓴다
let returnRun = null;
let returnApplied = false;
function runReturn(api) {
  if (returnRun) return returnApplied ? null : returnRun;
  const outcome = identityReturn.claim();
  if (!outcome) return null;
  returnRun =
    outcome.kind === 'complete'
      ? api.complete(outcome.identityVerificationId).then(
          (status) => ({ kind: 'done', status }),
          (error) => ({ kind: 'failed', error, id: outcome.identityVerificationId }),
        )
      : Promise.resolve({ kind: 'closed' });
  return returnRun;
}

// enabled: 서버 모드의 아티스트일 때만 true. 아니면 아무 요청도 보내지 않는다
export function useIdentityVerification({ enabled, api = defaultApi, openWindow = defaultOpenWindow }) {
  // status: { isVerified, verifiedAt } | null(아직 모름)
  const [status, setStatus] = useState(null);
  const [loadError, setLoadError] = useState('');
  // busy: 'load' | 'start' | 'window' | 'complete' | null
  const [busy, setBusy] = useState(enabled ? 'load' : null);
  // notice: { tone: 'ok' | 'error', text }
  const [notice, setNotice] = useState(null);
  // recheck: 같은 ID로 완료를 다시 부를 수 있는 시도 { id, expiresAt }
  const [recheck, setRecheck] = useState(null);
  const alive = useRef(true);

  // 실패 → 다음에 할 일 (계약 08 §4.1)
  function applyFailure(error, phase, attempt = null) {
    const { next, message } = failureAction(error, phase);
    setNotice({ tone: next === 'verified' ? 'ok' : 'error', text: message });
    setRecheck(next === 'recheck' && attempt ? attempt : null);
    if (next === 'verified') reload();
  }

  function finishWithStatus(next) {
    setStatus(next);
    setLoadError('');
    setRecheck(null);
    setNotice(next.isVerified ? { tone: 'ok', text: DONE_MESSAGE } : null);
  }

  function reload() {
    setBusy('load');
    setLoadError('');
    return api.getStatus().then(
      (next) => {
        if (!alive.current) return;
        setStatus(next);
        setBusy(null);
      },
      (error) => {
        if (!alive.current) return;
        setLoadError(failureAction(error, 'start').message);
        setBusy(null);
      },
    );
  }

  // 완료 PUT. 시도는 열려 있으므로 실패해도 같은 ID로 다시 부를 수 있다 (계약 08 §5)
  async function complete(attempt) {
    setBusy('complete');
    setNotice(null);
    try {
      const next = await api.complete(attempt.id);
      if (alive.current) finishWithStatus(next);
    } catch (error) {
      if (alive.current) applyFailure(error, 'complete', attempt);
    } finally {
      if (alive.current) setBusy(null);
    }
  }

  // 시작 POST → 창. 창을 다시 열 때는 매번 새 ID를 받는다 (계약 08 §4.2)
  async function begin() {
    setBusy('start');
    setNotice(null);
    setRecheck(null);
    let attempt;
    try {
      attempt = await api.startAttempt();
    } catch (error) {
      if (alive.current) {
        applyFailure(error, 'start');
        setBusy(null);
      }
      return;
    }
    if (!alive.current) return;
    setBusy('window');
    let result;
    try {
      result = await openWindow({
        storeId: attempt.storeId,
        identityVerificationId: attempt.identityVerificationId,
        channelKey: attempt.channelKey,
        redirectUrl: returnUrlOf(window.location.origin),
      });
    } catch {
      // SDK를 불러오지 못했거나 창을 열기 전에 실패함. PortOne 오류 문구는 보이지 않는다
      if (alive.current) {
        setNotice({ tone: 'error', text: WINDOW_FAILED_MESSAGE });
        setBusy(null);
      }
      return;
    }
    if (!alive.current) return;
    const outcome = windowOutcome(result, attempt.identityVerificationId);
    // 모바일: 페이지가 PortOne 창으로 넘어가는 중. 돌아오면 identity-return.js가 이어 간다
    if (outcome.kind === 'redirecting') return;
    if (outcome.kind === 'closed') {
      setNotice({ tone: 'error', text: CLOSED_MESSAGE });
      setBusy(null);
      return;
    }
    await complete({ id: outcome.identityVerificationId, expiresAt: attempt.expiresAt });
  }

  // 모바일 창에서 돌아온 완료 결과를 화면에 반영. 실패면 지금 상태를 다시 읽는다(load)
  const onReturn = useEffectEvent((result, load) => {
    returnApplied = true;
    if (result.kind === 'done') {
      finishWithStatus(result.status);
      setBusy(null);
      return;
    }
    if (result.kind === 'closed') setNotice({ tone: 'error', text: CLOSED_MESSAGE });
    else applyFailure(result.error, 'complete', { id: result.id, expiresAt: null });
    load();
  });

  // 처음: 모바일 창에서 돌아왔으면 완료를 먼저 끝내고, 아니면 상태를 읽는다
  useEffect(() => {
    alive.current = true;
    if (!enabled) return undefined;
    let cancelled = false;
    const load = () =>
      api.getStatus().then(
        (next) => {
          if (cancelled) return;
          setStatus(next);
          setBusy(null);
        },
        (error) => {
          if (cancelled) return;
          setLoadError(failureAction(error, 'start').message);
          setBusy(null);
        },
      );
    const pending = runReturn(api);
    if (pending) {
      pending.then((result) => {
        if (!cancelled) onReturn(result, load);
      });
    } else {
      load();
    }
    return () => {
      cancelled = true;
      alive.current = false;
    };
  }, [enabled, api]);

  return {
    status,
    loadError,
    busy,
    notice,
    recheck,
    reload,
    begin,
    recheckNow: () => (recheck ? complete(recheck) : undefined),
    clearNotice: () => setNotice(null),
  };
}

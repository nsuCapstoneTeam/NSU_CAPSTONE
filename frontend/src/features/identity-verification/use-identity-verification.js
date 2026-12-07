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
import { pendingAttempt } from './pending-attempt.js';

const defaultApi = createIdentityVerificationApi({ authHeader: () => tokenStore.authHeader() });
const defaultUserId = () => tokenStore.read()?.userId ?? null;

// PortOne 창 열기. SDK는 버튼을 누른 뒤에만 불러와, 화면을 여는 것만으로 외부 요청이 가지 않게 한다 (ADR demo_environment/00 §7)
const defaultOpenWindow = (request) =>
  import('@portone/browser-sdk/v2').then((sdk) => sdk.requestIdentityVerification(request));

// 돌아온 주소의 완료 요청은 한 번만 보낸다. StrictMode가 효과를 두 번 돌려도 같은 Promise를 쓴다.
// 완료를 시작한 계정을 함께 기억해, 그 사이 다른 계정으로 바뀌면 그 계정에는 결과를 보이지 않는다
let returnRun = null;
function runReturn(api, userId) {
  if (returnRun) return !returnRun.applied && returnRun.userId === userId ? returnRun.promise : null;
  const outcome = identityReturn.claim();
  if (!outcome) return null;
  const promise =
    outcome.kind === 'complete'
      ? api.complete(outcome.identityVerificationId).then(
          (status) => ({ kind: 'done', status }),
          (error) => ({ kind: 'failed', error, id: outcome.identityVerificationId }),
        )
      : Promise.resolve({ kind: 'closed' });
  returnRun = { userId, promise, applied: false };
  return promise;
}

// enabled: 서버 모드의 아티스트일 때만 true. 아니면 아무 요청도 보내지 않는다
// getUserId: 지금 로그인한 계정 (다시 확인할 시도와 돌아온 결과를 계정별로 나눈다)
export function useIdentityVerification({
  enabled,
  api = defaultApi,
  openWindow = defaultOpenWindow,
  getUserId = defaultUserId,
  pending = pendingAttempt,
}) {
  // status: { isVerified, verifiedAt } | null(아직 모름)
  const [status, setStatus] = useState(null);
  const [loadError, setLoadError] = useState('');
  // busy: 'load' | 'start' | 'window' | 'complete' | null
  const [busy, setBusy] = useState(enabled ? 'load' : null);
  // notice: { tone: 'ok' | 'error', text }
  const [notice, setNotice] = useState(null);
  // recheck: 같은 ID로 완료를 다시 부를 수 있는 시도 { userId, id, expiresAt }. userId는 시도를 시작한 계정이다.
  // 로그인 시간이 지나 다시 로그인한 뒤에도 이어지도록 계정별로 보관한다 (pending-attempt.js)
  const [recheck, setRecheckState] = useState(() => (enabled ? pending.read(getUserId()) : null));
  const alive = useRef(true);

  function setRecheck(next) {
    setRecheckState(next);
    // 저장하는 순간에는 출입증이 만료됐을 수 있어 시도에 붙은 계정을 쓴다
    if (next) pending.save(next);
    else pending.clear();
  }

  // 상태 GET. busy는 이 조회가 끝날 때 푼다.
  // afterFailure: 앞 요청이 실패한 뒤의 조회. 이미 마친 것으로 확인되면 앞 오류 안내를 지우고 완료로 보인다
  // isCurrent: 이 응답을 화면에 반영해도 되는지
  function loadStatus(options) {
    setBusy('load');
    setLoadError('');
    return fetchStatus(options);
  }

  // 상태 GET의 응답 처리만 (처음 불러올 때는 busy가 이미 'load'라 바로 이것을 부른다)
  function fetchStatus({ afterFailure = false, isCurrent = () => alive.current } = {}) {
    return api.getStatus().then(
      (next) => {
        if (!isCurrent()) return;
        if (next.isVerified) {
          if (afterFailure) finishWithStatus(next);
          else {
            setStatus(next);
            setRecheck(null);
          }
        } else {
          setStatus(next);
        }
        setBusy(null);
      },
      (error) => {
        if (!isCurrent()) return;
        setLoadError(failureAction(error, 'start').message);
        setBusy(null);
      },
    );
  }

  // 실패 → 다음에 할 일 (계약 08 §4.1). 상태를 다시 읽기 시작했으면 true (그 조회가 busy를 푼다)
  function applyFailure(error, phase, attempt = null) {
    const { next, message } = failureAction(error, phase);
    setNotice({ tone: next === 'verified' ? 'ok' : 'error', text: message });
    setRecheck(next === 'recheck' && attempt ? attempt : null);
    if (next !== 'verified') return false;
    loadStatus({ afterFailure: true });
    return true;
  }

  function finishWithStatus(next) {
    setStatus(next);
    setLoadError('');
    setRecheck(null);
    setNotice(next.isVerified ? { tone: 'ok', text: DONE_MESSAGE } : null);
  }

  // 완료 PUT. 시도는 열려 있으므로 실패해도 같은 ID로 다시 부를 수 있다 (계약 08 §5)
  async function complete(attempt) {
    setBusy('complete');
    setNotice(null);
    try {
      const next = await api.complete(attempt.id);
      if (!alive.current) return;
      finishWithStatus(next);
      setBusy(null);
    } catch (error) {
      if (!alive.current) return;
      if (!applyFailure(error, 'complete', attempt)) setBusy(null);
    }
  }

  // 시작 POST → 창. 창을 다시 열 때는 매번 새 ID를 받는다 (계약 08 §4.2)
  async function begin() {
    // 시작할 때의 계정을 시도에 붙인다. 창을 여는 동안 출입증이 만료돼도 [다시 확인]을 이 계정에 남긴다
    const userId = getUserId();
    setBusy('start');
    setNotice(null);
    setRecheck(null);
    let attempt;
    try {
      attempt = await api.startAttempt();
    } catch (error) {
      if (alive.current && !applyFailure(error, 'start')) setBusy(null);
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
    await complete({ userId, id: outcome.identityVerificationId, expiresAt: attempt.expiresAt });
  }

  // 모바일 창에서 돌아온 완료 결과를 화면에 반영. 실패·닫힘이면 지금 상태를 다시 읽는다
  const onReturn = useEffectEvent((result, isCurrent) => {
    returnRun.applied = true;
    if (result.kind === 'done') {
      finishWithStatus(result.status);
      setBusy(null);
      return;
    }
    if (result.kind === 'closed') {
      setNotice({ tone: 'error', text: CLOSED_MESSAGE });
      loadStatus({ afterFailure: true, isCurrent });
      return;
    }
    // 'verified'면 applyFailure가 이미 상태를 다시 읽는다
    if (!applyFailure(result.error, 'complete', { userId: returnRun.userId, id: result.id, expiresAt: null })) {
      loadStatus({ afterFailure: true, isCurrent });
    }
  });

  const onFirstLoad = useEffectEvent((isCurrent) => fetchStatus({ isCurrent }));

  // 처음: 모바일 창에서 돌아왔으면 완료를 먼저 끝내고, 아니면 상태를 읽는다
  useEffect(() => {
    alive.current = true;
    if (!enabled) return undefined;
    let cancelled = false;
    const isCurrent = () => !cancelled;
    const run = runReturn(api, getUserId());
    if (run) {
      run.then((result) => {
        if (!cancelled) onReturn(result, isCurrent);
      });
    } else {
      onFirstLoad(isCurrent);
    }
    return () => {
      cancelled = true;
      alive.current = false;
    };
  }, [enabled, api, getUserId]);

  return {
    status,
    loadError,
    busy,
    notice,
    recheck,
    reload: () => loadStatus(),
    begin,
    recheckNow: () => (recheck ? complete(recheck) : undefined),
    clearNotice: () => setNotice(null),
  };
}

// 곡 업로드 상태와 요청 (계약 docs/api/04_music.md §2, NSU-200)
// 올리기 전에 실명 본인확인 상태를 읽어, 본인확인 전이면 [올리기]를 막는다 (계약 §2.3 "화면이 할 일" 권장).
import { useEffect, useEffectEvent, useRef, useState } from 'react';
import { AUTH_API_MODE } from '../auth/api/auth-api.js';
import { tokenStore } from '../auth/api/auth-token.js';
import { createIdentityVerificationApi } from '../identity-verification/identity-verification-api.js';
import { createMusicUploadApi } from './music-upload-api.js';
import { POLL_INTERVAL_MS, POLL_LIMIT_MS, hasProcessing, isWaitingForAi, mergeMySongs, uploadErrorOf } from './music-upload-rules.js';

const authHeader = () => tokenStore.authHeader();
const defaultApi = createMusicUploadApi({ mode: AUTH_API_MODE, authHeader });
const defaultIdentity = createIdentityVerificationApi({ authHeader });

const defaultNow = () => Date.now();

// isDemo: 체험 모드. 본인확인을 읽지 않고 서버에 보내지 않는다
// active: '작업물' 메뉴가 보이는지. 다른 메뉴(프로필)에서 본인확인을 마치고 돌아오면 다시 읽는다 (CodeRabbit 리뷰)
// aiTurnedOn: AI 추천이 켜져 있는지 (계약 13 §3 isTurnedOn). false면 분석을 기다리는 곡은 자동 갱신하지 않는다.
//   null(아직 못 읽음·읽지 못함)이면 지금처럼 자동 갱신한다 (NSU-268, 계약 04 §1.2)
export function useMusicUpload({ isDemo, active = true, aiTurnedOn = null, api = defaultApi, identity = defaultIdentity, now = defaultNow }) {
  // identityState: 'demo' | 'checking' | 'verified' | 'unverified' | 'unknown'(읽지 못함. 서버가 판정하게 보낼 수 있음)
  const [identityState, setIdentityState] = useState(isDemo ? 'demo' : 'checking');
  const [busy, setBusy] = useState(false);
  // retry: 다시 보내는 중이면 { n, total }
  const [retry, setRetry] = useState(null);
  // notice: { tone: 'ok' | 'error', text }
  const [notice, setNotice] = useState(null);
  // waitUntil: 429 뒤 다시 올릴 수 있는 시각(ms). 지나면 null
  const [waitUntil, setWaitUntil] = useState(null);
  // 내 곡: 메뉴가 보일 때마다 내 곡 목록(계약 §1.2, NSU-207)을 읽고, 이 화면에서 올린 곡을 더한다.
  // 다른 화면(저작권 등록 정보)에 다녀와 이 칸이 다시 그려져도 목록이 돌아온다 (CodeRabbit 리뷰)
  const [songs, setSongs] = useState([]);
  // 내 곡 목록을 읽지 못함 (이 화면에서 올린 곡만 보임)
  const [listFailed, setListFailed] = useState(false);
  // AI가 분석하지 못해 서버가 지운 곡 (계약 §1.2 deletedItems)
  const [deletedSongs, setDeletedSongs] = useState([]);
  // 분석 중 자동 갱신을 멈춤 (3분이 지남, 탭이 가려짐). [새로 고침]으로 다시 시작
  const [pollStopped, setPollStopped] = useState(false);
  // 이 화면에서 올렸지만 아직 목록에 안 들어온 곡
  const pendingIds = useRef(new Set());
  // 목록 요청 세대: 늦게 온 앞 응답은 버린다
  const listSeq = useRef(0);
  // 자동 갱신을 멈출 시각
  const pollDeadline = useRef(null);
  // waitSeconds: 다시 올릴 수 있을 때까지 남은 초 (1초마다 줄어듦, 화면 표시용)
  const [waitSeconds, setWaitSeconds] = useState(0);
  // 동의 문구가 바뀌었다는 응답을 받은 횟수. 바뀌면 화면이 동의 체크를 풀고 권리 확인 줄로 이동한다
  const [termsChanged, setTermsChanged] = useState(0);
  // 이 화면의 동의 문구가 서버 문구보다 오래됨. 새로고침해야 새 문구와 버전을 받으므로 그때까지 올리기를 막는다
  const [termsStale, setTermsStale] = useState(false);
  const alive = useRef(true);

  useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
    };
  }, []);

  // 본인확인 상태: 메뉴가 보일 때마다 다시 읽는다. 읽지 못하면 막지 않고 서버가 판정하게 둔다
  useEffect(() => {
    if (isDemo || !active) return undefined;
    let cancelled = false;
    identity.getStatus().then(
      (status) => {
        if (!cancelled) setIdentityState(status.isVerified ? 'verified' : 'unverified');
      },
      () => {
        if (!cancelled) setIdentityState((prev) => (prev === 'verified' ? prev : 'unknown'));
      },
    );
    return () => {
      cancelled = true;
    };
  }, [isDemo, identity, active]);

  // 내 곡 목록 읽기 (계약 §1.2). restart: 자동 갱신을 처음부터 다시 시작 (메뉴가 다시 보임, [새로 고침])
  function refreshList({ restart = false } = {}) {
    if (!api.listMine) return Promise.resolve();
    const seq = (listSeq.current += 1);
    return api.listMine().then(
      (list) => {
        if (!alive.current || seq !== listSeq.current) return;
        for (const s of [...list.items, ...list.deletedItems]) pendingIds.current.delete(s.musicId);
        setSongs((prev) => mergeMySongs(prev, list, pendingIds.current));
        setDeletedSongs(list.deletedItems);
        setListFailed(false);
        if (restart) restartPolling();
      },
      () => {
        if (alive.current && seq === listSeq.current) setListFailed(true);
      },
    );
  }

  // 자동 갱신을 처음부터: 지금부터 3분 뒤를 새 마감으로 둔다. 이미 돌고 있어도 마감만 늦춰 계속 돈다 (Codex 리뷰)
  function restartPolling() {
    pollDeadline.current = now() + POLL_LIMIT_MS;
    setPollStopped(false);
  }

  // 메뉴가 보일 때마다 읽는다. 다른 화면(저작권 등록 정보)에 다녀와 이 칸이 다시 그려져도 목록이 돌아온다
  const onShown = useEffectEvent(() => {
    refreshList({ restart: true });
  });
  useEffect(() => {
    if (active) onShown();
  }, [active]);

  // AI 추천을 켜면 자동 갱신을 처음부터 시작하고 목록을 다시 읽는다 (꺼짐 → 켜짐일 때만)
  // 자동 갱신은 목록 읽기의 성공과 관계없이 먼저 다시 시작한다. 한 번 읽지 못해도 5초 뒤에 다시 읽는다 (CodeRabbit 리뷰)
  const lastAi = useRef(aiTurnedOn);
  const onAiTurnedOn = useEffectEvent(() => {
    restartPolling();
    refreshList();
  });
  useEffect(() => {
    const was = lastAi.current;
    lastAi.current = aiTurnedOn;
    if (active && was === false && aiTurnedOn === true) onAiTurnedOn();
  }, [active, aiTurnedOn]);

  // 분석 중인 곡이 있으면 5초마다 다시 읽는다. 분석 중인 곡이 없어지거나, 3분이 지나거나, 탭이 가려지면 멈춘다 (계약 §1.2)
  // AI 추천이 꺼져 있어 기다리는 곡과, 분석하지 않는 곡(권리 중단·시연용)은 자동 갱신하지 않는다 (NSU-268)
  const processing = hasProcessing(songs, aiTurnedOn);
  const waitingForAi = isWaitingForAi(songs, aiTurnedOn);
  const onPollTick = useEffectEvent(() => {
    if (!pollDeadline.current) pollDeadline.current = now() + POLL_LIMIT_MS;
    if (document.hidden || now() >= pollDeadline.current) {
      pollDeadline.current = null;
      setPollStopped(true);
      return;
    }
    refreshList();
  });
  useEffect(() => {
    if (!processing) pollDeadline.current = null;
    if (!active || !processing || pollStopped) return undefined;
    if (!pollDeadline.current) pollDeadline.current = now() + POLL_LIMIT_MS;
    const timer = setInterval(onPollTick, POLL_INTERVAL_MS);
    const onVisibility = () => {
      if (document.hidden) onPollTick();
    };
    document.addEventListener('visibilitychange', onVisibility);
    return () => {
      clearInterval(timer);
      document.removeEventListener('visibilitychange', onVisibility);
    };
  }, [active, processing, pollStopped, now]);

  // 429의 Retry-After: 1초마다 남은 시간을 갱신하고, 지나면 다시 올릴 수 있게 푼다 (CodeRabbit 리뷰)
  useEffect(() => {
    if (!waitUntil) return undefined;
    const tick = () => {
      const left = Math.ceil((waitUntil - now()) / 1000);
      if (left > 0) {
        setWaitSeconds(left);
      } else {
        setWaitSeconds(0);
        setWaitUntil(null);
        // 기다림이 끝나면 "요청이 너무 많아요" 알림도 지운다 (다른 알림이 떠 있으면 그대로)
        setNotice((prev) => (prev?.kind === 'wait' ? null : prev));
      }
    };
    const first = setTimeout(tick, 0);
    const timer = setInterval(tick, 1000);
    return () => {
      clearTimeout(first);
      clearInterval(timer);
    };
  }, [waitUntil, now]);

  // 올리기. 응답을 받기 전에는 다시 누를 수 없다. 성공하면 true
  async function submit(form) {
    if (busy) return false;
    setBusy(true);
    setNotice(null);
    setRetry(null);
    try {
      const song = await api.upload(form, { onRetry: (n, total) => alive.current && setRetry({ n, total }) });
      if (!alive.current) return false;
      pendingIds.current.add(song.musicId);
      setSongs((list) => [song, ...list.filter((s) => s.musicId !== song.musicId)]);
      // 새로 올린 곡은 분석 중이라 자동 갱신을 다시 시작한다
      restartPolling();
      setNotice({
        tone: 'ok',
        text: isDemo
          ? `"${song.title}" 곡 올리기를 흉내 냈어요. 체험 모드라 서버에는 보내지 않았어요.`
          : `"${song.title}" 곡이 올라갔어요. AI 분석이 끝나면 추천에 쓸 수 있어요.`,
      });
      return true;
    } catch (error) {
      if (!alive.current) return false;
      const { kind, message } = uploadErrorOf(error);
      // 본인확인 전이면 위쪽 본인확인 안내가 같은 말을 하므로 아래 알림은 띄우지 않는다
      setNotice(kind === 'identity' ? null : { tone: 'error', text: message, kind });
      if (kind === 'identity') setIdentityState('unverified');
      if (kind === 'terms') {
        setTermsChanged((n) => n + 1);
        setTermsStale(true);
      }
      if (kind === 'wait' && error.retryAfterSeconds) setWaitUntil(now() + error.retryAfterSeconds * 1000);
      return false;
    } finally {
      if (alive.current) {
        setBusy(false);
        setRetry(null);
      }
    }
  }

  return {
    identityState,
    busy,
    retry,
    notice,
    waitUntil,
    waitSeconds,
    songs,
    listFailed,
    deletedSongs,
    processing,
    waitingForAi,
    pollStopped,
    refreshList: () => refreshList({ restart: true }),
    termsChanged,
    termsStale,
    submit,
    clearNotice: () => setNotice(null),
  };
}

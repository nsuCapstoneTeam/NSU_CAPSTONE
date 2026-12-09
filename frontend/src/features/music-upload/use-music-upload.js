// 곡 업로드 상태와 요청 (계약 docs/api/04_music.md §2, NSU-200)
// 올리기 전에 실명 본인확인 상태를 읽어, 본인확인 전이면 [올리기]를 막는다 (계약 §2.3 "화면이 할 일" 권장).
import { useEffect, useRef, useState } from 'react';
import { AUTH_API_MODE } from '../auth/api/auth-api.js';
import { tokenStore } from '../auth/api/auth-token.js';
import { createIdentityVerificationApi } from '../identity-verification/identity-verification-api.js';
import { createMusicUploadApi } from './music-upload-api.js';
import { uploadErrorOf } from './music-upload-rules.js';

const authHeader = () => tokenStore.authHeader();
const defaultApi = createMusicUploadApi({ mode: AUTH_API_MODE, authHeader });
const defaultIdentity = createIdentityVerificationApi({ authHeader });

const defaultNow = () => Date.now();

// isDemo: 체험 모드. 본인확인을 읽지 않고 서버에 보내지 않는다
// active: '작업물' 메뉴가 보이는지. 다른 메뉴(프로필)에서 본인확인을 마치고 돌아오면 다시 읽는다 (CodeRabbit 리뷰)
export function useMusicUpload({ isDemo, active = true, api = defaultApi, identity = defaultIdentity, now = defaultNow }) {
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

  // 내 곡 목록: 메뉴가 보일 때마다 읽는다. 목록에 아직 없는 방금 올린 곡은 앞에 남긴다
  useEffect(() => {
    if (!active || !api.listMine) return undefined;
    let cancelled = false;
    api.listMine().then(
      (list) => {
        if (cancelled) return;
        setSongs((prev) => [...prev.filter((s) => !list.items.some((i) => i.musicId === s.musicId)), ...list.items]);
        setListFailed(false);
      },
      () => {
        if (!cancelled) setListFailed(true);
      },
    );
    return () => {
      cancelled = true;
    };
  }, [api, active]);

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
      setSongs((list) => [song, ...list.filter((s) => s.musicId !== song.musicId)]);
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
    termsChanged,
    termsStale,
    submit,
    clearNotice: () => setNotice(null),
  };
}

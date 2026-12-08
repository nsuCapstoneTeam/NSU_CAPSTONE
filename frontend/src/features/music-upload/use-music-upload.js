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

// isDemo: 체험 모드. 본인확인을 읽지 않고 서버에 보내지 않는다
export function useMusicUpload({ isDemo, api = defaultApi, identity = defaultIdentity, now = () => Date.now() }) {
  // identityState: 'demo' | 'checking' | 'verified' | 'unverified' | 'unknown'(읽지 못함. 서버가 판정하게 보낼 수 있음)
  const [identityState, setIdentityState] = useState(isDemo ? 'demo' : 'checking');
  const [busy, setBusy] = useState(false);
  // retry: 다시 보내는 중이면 { n, total }
  const [retry, setRetry] = useState(null);
  // notice: { tone: 'ok' | 'error', text }
  const [notice, setNotice] = useState(null);
  // waitUntil: 429 뒤 다시 올릴 수 있는 시각(ms). 지나면 null
  const [waitUntil, setWaitUntil] = useState(null);
  // 이번에 올린 곡 (곡 목록 API가 아직 없어 이 화면에서 올린 것만 보임, NSU-12)
  const [songs, setSongs] = useState([]);
  // 동의 문구가 바뀌었다는 응답을 받은 횟수. 바뀌면 화면이 동의 체크를 풀고 문구를 다시 보인다
  const [termsChanged, setTermsChanged] = useState(0);
  const alive = useRef(true);

  useEffect(() => {
    alive.current = true;
    let cancelled = false;
    if (!isDemo) {
      identity.getStatus().then(
        (status) => {
          if (!cancelled) setIdentityState(status.isVerified ? 'verified' : 'unverified');
        },
        () => {
          if (!cancelled) setIdentityState('unknown');
        },
      );
    }
    return () => {
      cancelled = true;
      alive.current = false;
    };
  }, [isDemo, identity]);

  // 429의 Retry-After가 지나면 다시 올릴 수 있게 푼다
  useEffect(() => {
    if (!waitUntil) return undefined;
    const timer = setTimeout(() => setWaitUntil(null), Math.max(0, waitUntil - now()));
    return () => clearTimeout(timer);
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
      setNotice(kind === 'identity' ? null : { tone: 'error', text: message });
      if (kind === 'identity') setIdentityState('unverified');
      if (kind === 'terms') setTermsChanged((n) => n + 1);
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
    songs,
    termsChanged,
    submit,
    clearNotice: () => setNotice(null),
  };
}

// 곡 저작권 등록 정보 제출 상태와 요청 (계약 docs/api/04_music.md §1.2·§3, NSU-199)
// 내 곡 목록에서 주소의 곡을 찾아 제목을 보이고, 등록번호와 등록증을 내 대조 결과를 보인다.
// 제출은 한 번에 하나만 보내고 자동으로 다시 보내지 않는다 (계약 §3.2 "화면이 할 일")
import { useEffect, useEffectEvent, useRef, useState } from 'react';
import { AUTH_API_MODE } from '../auth/api/auth-api.js';
import { tokenStore } from '../auth/api/auth-token.js';
import { createCopyrightApi } from './copyright-api.js';
import { copyrightErrorOf, findSong, listErrorOf } from './copyright-rules.js';

const defaultApi = createCopyrightApi({ mode: AUTH_API_MODE, authHeader: () => tokenStore.authHeader() });
const defaultNow = () => Date.now();

export function useCopyrightRegistration({ musicId, api = defaultApi, now = defaultNow }) {
  // listStatus: 'loading' | 'ready' | 'error'. 목록을 못 읽어도 제출은 할 수 있다
  const [listStatus, setListStatus] = useState('loading');
  const [listMessage, setListMessage] = useState('');
  // 주소의 곡 (목록에서 찾음. 없으면 null). 제출에 성공하면 응답의 곡으로 바꾼다
  const [song, setSong] = useState(null);
  const [busy, setBusy] = useState(false);
  // result: { type: 'match' } | { type: 'mismatch', message } | null
  const [result, setResult] = useState(null);
  // notice: 불일치가 아닌 실패 { kind, message }
  const [notice, setNotice] = useState(null);
  // 429 뒤 다시 낼 수 있는 시각(ms)과 남은 초
  const [waitUntil, setWaitUntil] = useState(null);
  const [waitSeconds, setWaitSeconds] = useState(0);
  const alive = useRef(true);
  const sending = useRef(false);

  useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
    };
  }, []);

  // 목록 요청 세대. 목록을 새로 부르거나 제출에 성공하면 올려, 그 전에 보낸 목록 응답은 버린다
  // (등록 전에 읽은 목록이 제출 결과를 덮지 않게, CodeRabbit 리뷰)
  const listSeq = useRef(0);

  function loadList() {
    const seq = (listSeq.current += 1);
    return api.listMine().then(
      (list) => {
        if (!alive.current || seq !== listSeq.current) return;
        setSong(findSong(list.items, musicId));
        setListStatus('ready');
        setListMessage('');
      },
      (error) => {
        if (!alive.current || seq !== listSeq.current) return;
        setListMessage(listErrorOf(error));
        setListStatus('error');
      },
    );
  }

  const onFirstLoad = useEffectEvent(() => {
    loadList();
  });
  useEffect(() => {
    onFirstLoad();
  }, [api, musicId]);

  // 429의 Retry-After: 1초마다 남은 시간을 갱신하고, 지나면 다시 낼 수 있게 푼다
  useEffect(() => {
    if (!waitUntil) return undefined;
    const tick = () => {
      const left = Math.ceil((waitUntil - now()) / 1000);
      if (left > 0) {
        setWaitSeconds(left);
      } else {
        setWaitSeconds(0);
        setWaitUntil(null);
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

  // 제출. 성공하면 true. 응답을 받기 전에는 다시 낼 수 없다
  async function submit(form) {
    if (sending.current || waitUntil) return false;
    sending.current = true;
    setBusy(true);
    setNotice(null);
    setResult(null);
    try {
      const next = await api.submit(musicId, form);
      if (!alive.current) return false;
      // 제출 응답이 가장 새 곡 상태다. 진행 중인 목록 응답은 버리고, 목록 오류 안내도 지운다
      listSeq.current += 1;
      setSong(next);
      setListStatus('ready');
      setListMessage('');
      setResult({ type: 'match' });
      return true;
    } catch (error) {
      if (!alive.current) return false;
      const { kind, message } = copyrightErrorOf(error);
      if (kind === 'mismatch') setResult({ type: 'mismatch', message });
      else setNotice({ kind, message });
      if (kind === 'wait' && error.retryAfterSeconds) setWaitUntil(now() + error.retryAfterSeconds * 1000);
      return false;
    } finally {
      sending.current = false;
      if (alive.current) setBusy(false);
    }
  }

  return {
    isDemo: api.mode !== 'server',
    listStatus,
    listMessage,
    song,
    busy,
    result,
    notice,
    waitSeconds,
    submit,
    // 입력을 바꾸면 지난 실패 안내를 지운다(새 파일도 거절된 것처럼 보이지 않게). 429 기다림 안내는 시간이 지날 때까지 둔다
    clearNotice: () => setNotice((prev) => (prev?.kind === 'wait' ? prev : null)),
    reloadList: () => {
      setListStatus('loading');
      return loadList();
    },
  };
}

// 관심 아티스트 상태와 요청 (계약 docs/api/18_saved_artists.md §9, NSU-260)
// 매칭 결과의 [관심 저장]과 마이페이지 '관심 아티스트' 탭이 함께 씁니다(app.jsx가 하나 만들어 넘김).
//   - 서버 모드: 화면에 들어올 때 refresh()로 저장 목록을 읽어 저장한 아티스트 집합을 만듦
//   - 같은 아티스트의 다음 요청은 앞 요청의 응답을 받은 뒤에 보냄 (§6.3 표)
//   - 체험 모드: 지금처럼 이 브라우저에 아티스트 ID 배열로 저장
import { useEffect, useRef, useState } from 'react';
import { AUTH_API_MODE } from '../auth/api/auth-api.js';
import { tokenStore } from '../auth/api/auth-token.js';
import { createSavedArtistsApi } from './saved-artists-api.js';
import { demoSavedItems, savedErrorOf } from './saved-artists.js';

const defaultApi = createSavedArtistsApi({ mode: AUTH_API_MODE, authHeader: () => tokenStore.authHeader() });

const SAVED_TEXT = '관심 아티스트에 저장했습니다. 마이페이지에서 확인하세요.';
const REMOVED_TEXT = '관심 아티스트에서 해제했습니다.';

// enabled: 행사 관계자로 로그인했는지 (서버 모드에서만 봄)
// account: 지금 계정. 다른 계정으로 읽은 목록은 쓰지 않음 (다시 읽을 때까지 빈 목록)
// demoSaved·setDemoSaved: 체험 모드의 저장 값(아티스트 ID 배열)과 저장 함수 (app.jsx의 hm-mvp-saved-v1)
// notify: 화면 위 안내
export function useSavedArtists({ enabled, account = null, demoSaved, setDemoSaved, notify, api = defaultApi }) {
  const isServer = api.mode === 'server';
  // 서버 목록: status 'idle' | 'loading' | 'ready' | 'error', account: 이 목록을 읽은 계정
  //   ids: 저장한 아티스트 ID. 매칭 화면에서 저장하면 목록을 다시 읽지 않고 ids에만 더함
  const [loaded, setServer] = useState({ status: 'idle', account: null, items: [], ids: [] });
  const server = loaded.account === account ? loaded : { status: loaded.status === 'idle' ? 'idle' : 'loading', items: [], ids: [] };
  // 지금 요청을 보내는 아티스트 ID (버튼을 막음)
  const [pending, setPending] = useState([]);
  const busy = useRef(new Set());
  // 저장·해제를 보낼 때와 응답을 받을 때 올림. 목록을 읽는 사이 이 값이 바뀌었으면 그 목록은 버리고 다시 읽음
  // (응답을 받을 때도 올려야, 먼저 보낸 저장이 목록 응답보다 먼저 끝났을 때 옛 목록이 덮어쓰지 않음)
  const writes = useRef(0);
  const loadSeq = useRef(0);

  const ids = isServer ? server.ids : demoSaved;
  const items = isServer ? server.items : demoSavedItems(demoSaved);

  // 지금 계정. 늦게 끝난 앞 계정의 요청이 이 계정의 목록을 읽거나 바꾸지 않게 비교함
  const accountRef = useRef(account);
  useEffect(() => {
    accountRef.current = account;
  }, [account]);
  // 쓰기가 모두 끝난 뒤 목록을 다시 읽어야 하는지
  // (쓰기와 겹친 목록 응답을 버렸을 때, 저장에 성공했을 때, 응답을 못 받았을 때)
  const reloadAfterWrites = useRef(false);

  // 저장 목록 읽기 (매칭 화면과 마이페이지 관심 아티스트 탭에 들어올 때)
  // 쓰기가 진행 중이면 끝난 뒤에 읽고, 쓰기와 겹친 목록 응답은 쓰지 않음
  function refresh() {
    if (!isServer || !enabled) return;
    const forAccount = account;
    if (forAccount !== accountRef.current) return;
    if (busy.current.size > 0) {
      reloadAfterWrites.current = true;
      return;
    }
    const seq = (loadSeq.current += 1);
    const writesAtStart = writes.current;
    setServer((s) => (s.account === forAccount && s.status === 'ready' ? s : { status: 'loading', account: forAccount, items: [], ids: [] }));
    api.list().then(
      (list) => {
        if (seq !== loadSeq.current || forAccount !== accountRef.current) return;
        if (writes.current !== writesAtStart || busy.current.size > 0) {
          reloadAfterWrites.current = true;
          if (busy.current.size === 0) refresh();
          return;
        }
        setServer({ status: 'ready', account: forAccount, items: list, ids: list.map((item) => item.artistId) });
        // 서버 모드에서는 브라우저에 남은 예전 값을 옮기지 않고 지움 (§9)
        if (demoSaved.length) setDemoSaved([]);
      },
      () => {
        if (seq !== loadSeq.current || forAccount !== accountRef.current) return;
        setServer((s) => (s.account === forAccount ? { ...s, status: 'error' } : s));
      },
    );
  }

  // [관심 저장]·[저장 해제]
  async function toggle(artistId) {
    if (!artistId || busy.current.has(artistId)) return;
    const wasSaved = ids.includes(artistId);
    if (!isServer) {
      const saved = setDemoSaved(wasSaved ? demoSaved.filter((id) => id !== artistId) : [...demoSaved, artistId]);
      notify(saved ? (wasSaved ? REMOVED_TEXT : SAVED_TEXT) : '브라우저 저장에 실패했습니다. 새로고침하면 바뀐 내용이 사라질 수 있습니다.');
      return;
    }
    if (!enabled) return;
    busy.current.add(artistId);
    writes.current += 1;
    setPending([...busy.current]);
    const forAccount = account;
    const update = (change) => setServer((s) => (s.account === forAccount ? change(s) : s));
    const drop = () =>
      update((s) => ({ ...s, items: s.items.filter((item) => item.artistId !== artistId), ids: s.ids.filter((id) => id !== artistId) }));
    let message;
    try {
      if (wasSaved) {
        await api.remove(artistId);
        drop();
      } else {
        await api.save(artistId);
        update((s) => (s.ids.includes(artistId) ? s : { ...s, ids: [...s.ids, artistId] }));
        // 새 카드(이름·사진·확인 항목)는 목록에만 있으므로 다시 읽어 맞춤
        reloadAfterWrites.current = true;
      }
      message = wasSaved ? REMOVED_TEXT : SAVED_TEXT;
    } catch (error) {
      const { action, message: text } = savedErrorOf(error);
      if (action === 'drop') drop();
      // 응답을 못 받았거나 5xx: 저장됐는지 몰라 목록을 다시 읽음
      if (action === 'reload') reloadAfterWrites.current = true;
      message = text;
    } finally {
      writes.current += 1;
      busy.current.delete(artistId);
      setPending([...busy.current]);
    }
    // 그사이 계정이 바뀌었으면 앞 계정의 안내와 다시 읽기는 하지 않음
    if (forAccount !== accountRef.current) return;
    notify(message);
    if (busy.current.size === 0 && reloadAfterWrites.current) {
      reloadAfterWrites.current = false;
      refresh();
    }
  }

  return {
    isServer,
    status: isServer ? server.status : 'ready',
    items,
    isSaved: (artistId) => ids.includes(artistId),
    isPending: (artistId) => pending.includes(artistId),
    refresh,
    toggle,
  };
}

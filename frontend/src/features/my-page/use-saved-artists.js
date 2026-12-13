// 관심 아티스트 상태와 요청 (계약 docs/api/18_saved_artists.md §9, NSU-260)
// 매칭 결과의 [관심 저장]과 마이페이지 '관심 아티스트' 탭이 함께 씁니다(app.jsx가 하나 만들어 넘김).
//   - 서버 모드: 화면에 들어올 때 refresh()로 저장 목록을 읽어 저장한 아티스트 집합을 만듦
//   - 같은 아티스트의 다음 요청은 앞 요청의 응답을 받은 뒤에 보냄 (§6.3 표)
//   - 체험 모드: 지금처럼 이 브라우저에 아티스트 ID 배열로 저장
import { useEffect, useEffectEvent, useRef, useState } from 'react';
import { AUTH_API_MODE } from '../auth/api/auth-api.js';
import { tokenStore } from '../auth/api/auth-token.js';
import { createSavedArtistsApi } from './saved-artists-api.js';
import { demoSavedItems, savedErrorOf } from './saved-artists.js';
import { createWriteTracker } from './saved-writes.js';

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
  // 지금 요청을 보내는 [아티스트 ID, 계정] (버튼을 막음). 진행 상태는 계정별로 셈 (saved-writes.js)
  const [pending, setPending] = useState([]);
  const [writing] = useState(createWriteTracker);
  // 저장·해제를 보낼 때와 응답을 받을 때 올림. 목록을 읽는 사이 이 값이 바뀌었으면 그 목록은 버리고 다시 읽음
  // (응답을 받을 때도 올려야, 먼저 보낸 저장이 목록 응답보다 먼저 끝났을 때 옛 목록이 덮어쓰지 않음)
  const writes = useRef(0);
  const loadSeq = useRef(0);

  const ids = isServer ? server.ids : demoSaved;
  const items = isServer ? server.items : demoSavedItems(demoSaved);

  // 지금 계정. 늦게 끝난 앞 계정의 요청이 이 계정의 목록을 읽거나 바꾸지 않게 비교함
  const accountRef = useRef(account);
  // 가장 최근에 그린 refresh (지금 계정으로 읽음). 앞 계정의 요청이 끝났을 때도 지금 계정의 미뤄 둔 읽기를 이것으로 실행
  const refreshRef = useRef(null);
  useEffect(() => {
    accountRef.current = account;
    refreshRef.current = refresh;
  });
  // 화면이 한 번이라도 목록을 읽어 달라고 했는지와, 마지막으로 읽기 시작한 계정
  const wanted = useRef(false);
  const requestedFor = useRef(null);
  // 계정이 바뀌면(같은 화면에 머문 채 로그인한 경우 포함) 화면이 읽어 달라고 한 적이 있을 때 새 계정으로 다시 읽음
  // 이미 그 계정으로 읽기 시작했으면 다시 보내지 않음 (처음 그릴 때 화면의 읽기와 겹치지 않게)
  const reloadForAccount = useEffectEvent(() => {
    if (wanted.current && requestedFor.current !== account) refresh();
  });
  useEffect(() => {
    reloadForAccount();
  }, [account, enabled]);
  // 쓰기가 모두 끝난 뒤 목록을 다시 읽어야 하는지
  // (쓰기와 겹친 목록 응답을 버렸을 때, 저장에 성공했을 때, 응답을 못 받았을 때)
  const reloadAfterWrites = useRef(false);

  // 저장 목록 읽기 (매칭 화면과 마이페이지 관심 아티스트 탭에 들어올 때)
  // 부르는 쪽은 늘 지금 그린 refresh를 부름(useEffectEvent, refreshRef)이라 account는 지금 계정이다.
  // 처음 그릴 때는 자식(매칭 화면)의 effect가 이 훅의 accountRef 갱신보다 먼저 돌므로, 시작할 때 accountRef와 비교하지 않음.
  // 응답을 받을 때만 비교해 계정이 바뀐 뒤의 응답은 버림
  // 쓰기가 진행 중이면 끝난 뒤에 읽고, 쓰기와 겹친 목록 응답은 쓰지 않음
  function refresh() {
    if (!isServer || !enabled) return;
    wanted.current = true;
    const forAccount = account;
    requestedFor.current = forAccount;
    if (writing.busyFor(forAccount)) {
      reloadAfterWrites.current = true;
      return;
    }
    const seq = (loadSeq.current += 1);
    const writesAtStart = writes.current;
    // 같은 계정이면 앞서 받은 카드와 ID는 둔 채로 읽음 (실패 뒤 다시 시도해도 사라지지 않게)
    setServer((s) =>
      s.account === forAccount
        ? { ...s, status: s.status === 'ready' ? 'ready' : 'loading' }
        : { status: 'loading', account: forAccount, items: [], ids: [] },
    );
    api.list().then(
      (list) => {
        if (seq !== loadSeq.current || forAccount !== accountRef.current) return;
        if (writes.current !== writesAtStart || writing.busyFor(forAccount)) {
          reloadAfterWrites.current = true;
          if (!writing.busyFor(forAccount)) refresh();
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
    if (!artistId) return;
    const wasSaved = ids.includes(artistId);
    if (!isServer) {
      const saved = setDemoSaved(wasSaved ? demoSaved.filter((id) => id !== artistId) : [...demoSaved, artistId]);
      notify(saved ? (wasSaved ? REMOVED_TEXT : SAVED_TEXT) : '브라우저 저장에 실패했습니다. 새로고침하면 바뀐 내용이 사라질 수 있습니다.');
      return;
    }
    if (!enabled) return;
    const forAccount = account;
    if (!writing.start(forAccount, artistId)) return;
    writes.current += 1;
    setPending(writing.snapshot());
    let failure = null;
    try {
      if (wasSaved) await api.remove(artistId);
      else await api.save(artistId);
    } catch (error) {
      failure = error;
    } finally {
      writes.current += 1;
      writing.finish(artistId);
      setPending(writing.snapshot());
    }
    // 응답은 보낸 계정이 지금 계정일 때만 반영함 (계정이 바뀌었으면 목록·안내를 건드리지 않음)
    if (forAccount === accountRef.current) {
      const update = (change) => setServer((s) => (s.account === forAccount ? change(s) : s));
      const drop = () =>
        update((s) => ({ ...s, items: s.items.filter((item) => item.artistId !== artistId), ids: s.ids.filter((id) => id !== artistId) }));
      if (!failure) {
        if (wasSaved) drop();
        else {
          update((s) => (s.ids.includes(artistId) ? s : { ...s, ids: [...s.ids, artistId] }));
          // 새 카드(이름·사진·확인 항목)는 목록에만 있으므로 다시 읽어 맞춤
          reloadAfterWrites.current = true;
        }
        notify(wasSaved ? REMOVED_TEXT : SAVED_TEXT);
      } else {
        const { action, message } = savedErrorOf(failure);
        if (action === 'drop') drop();
        // 응답을 못 받았거나 5xx: 저장됐는지 몰라 목록을 다시 읽음
        if (action === 'reload') reloadAfterWrites.current = true;
        notify(message);
      }
    }
    // 지금 계정의 쓰기가 모두 끝났고 미뤄 둔 읽기가 있으면, 지금 계정으로 읽음 (앞 계정의 요청이 끝난 경우 포함)
    if (reloadAfterWrites.current && !writing.busyFor(accountRef.current)) {
      reloadAfterWrites.current = false;
      refreshRef.current?.();
    }
  }

  return {
    isServer,
    status: isServer ? server.status : 'ready',
    items,
    isSaved: (artistId) => ids.includes(artistId),
    isPending: (artistId) => pending.some(([id, owner]) => id === artistId && owner === account),
    refresh,
    toggle,
  };
}

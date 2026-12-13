// 관심 아티스트 상태와 요청 (계약 docs/api/18_saved_artists.md §9, NSU-260)
// 매칭 결과의 [관심 저장]과 마이페이지 '관심 아티스트' 탭이 함께 씁니다(app.jsx가 하나 만들어 넘김).
//   - 서버 모드: 순서 규칙은 saved-artists-store.js(React 밖, 테스트 있음)에 있고, 이 훅은 그 값을 구독만 함
//   - 체험 모드: 지금처럼 이 브라우저에 아티스트 ID 배열로 저장
import { useEffect, useState, useSyncExternalStore } from 'react';
import { AUTH_API_MODE } from '../auth/api/auth-api.js';
import { tokenStore } from '../auth/api/auth-token.js';
import { createSavedArtistsApi } from './saved-artists-api.js';
import { REMOVED_TEXT, SAVED_TEXT, createSavedArtistsStore } from './saved-artists-store.js';
import { demoSavedItems } from './saved-artists.js';

const defaultApi = createSavedArtistsApi({ mode: AUTH_API_MODE, authHeader: () => tokenStore.authHeader() });

// enabled: 행사 관계자로 로그인했는지 (서버 모드에서만 봄)
// account: 지금 계정. 다른 계정으로 읽은 목록은 쓰지 않음 (다시 읽을 때까지 빈 목록)
// demoSaved·setDemoSaved: 체험 모드의 저장 값(아티스트 ID 배열)과 저장 함수 (app.jsx의 hm-mvp-saved-v1)
// notify: 화면 위 안내
export function useSavedArtists({ enabled, account = null, demoSaved, setDemoSaved, notify, api = defaultApi }) {
  const isServer = api.mode === 'server';
  const [store] = useState(() => createSavedArtistsStore(api));
  const { list, pending } = useSyncExternalStore(store.subscribe, store.getSnapshot);

  // 안내와, 서버 목록을 처음 받았을 때 브라우저에 남은 예전 값을 지우는 일 (옮기지 않음, §9)
  useEffect(() => {
    store.setHandlers({
      notify,
      onLoaded: () => {
        if (demoSaved.length) setDemoSaved([]);
      },
    });
  });
  useEffect(() => {
    if (isServer) store.setContext({ account, enabled });
  }, [store, isServer, account, enabled]);

  // 다른 계정으로 읽은 목록은 쓰지 않음
  const server = list.account === account ? list : { status: list.status === 'idle' ? 'idle' : 'loading', items: [], ids: [] };
  const ids = isServer ? server.ids : demoSaved;
  const items = isServer ? server.items : demoSavedItems(demoSaved);
  // 부르는 쪽이 지금 그린 계정으로 넘김 (자식 화면의 effect가 위 setContext보다 먼저 돌 때도 맞는 계정으로)
  const ctx = { account, enabled };

  function toggle(artistId) {
    if (isServer) return store.toggle(ctx, artistId);
    if (!artistId) return undefined;
    const wasSaved = demoSaved.includes(artistId);
    const saved = setDemoSaved(wasSaved ? demoSaved.filter((id) => id !== artistId) : [...demoSaved, artistId]);
    notify(saved ? (wasSaved ? REMOVED_TEXT : SAVED_TEXT) : '브라우저 저장에 실패했습니다. 새로고침하면 바뀐 내용이 사라질 수 있습니다.');
    return undefined;
  }

  return {
    isServer,
    status: isServer ? server.status : 'ready',
    items,
    isSaved: (artistId) => ids.includes(artistId),
    isPending: (artistId) => isServer && pending.some(([id, owner]) => id === artistId && owner === account),
    refresh: () => (isServer ? store.refresh(ctx) : undefined),
    toggle,
  };
}

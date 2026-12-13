import { AUTH_API_MODE } from '../auth/api/auth-api.js';
import { tokenStore } from '../auth/api/auth-token.js';
import { createInstantRecommendationApi } from './instant-recommendation-api.js';
import { createAudioUrlFetcher } from './instant-playback.js';
import { EMPTY_SELECTION, toRequestBody } from './music-conditions.js';
import { createSearchRunner } from './instant-search-runner.js';
import { saveDraft, stateFor } from './instant-search-state.js';

const api = createInstantRecommendationApi({ mode: AUTH_API_MODE, authHeader: () => tokenStore.authHeader() });
// 결과 곡의 재생 주소 받기 (서버 모드, 계약 02 §8.6, NSU-267)
const fetchAudioUrl = createAudioUrlFetcher({ authHeader: () => tokenStore.authHeader() });
// 앱 전체에서 하나 (화면이 다시 마운트돼도 검색 잠금이 남는다)
const runSearch = createSearchRunner({ api });

// 검색창 즉시 추천의 상태와 검색 (NSU-126). 상태는 App이 보관한다(instant-search-state.js)
// state·setState: App의 즉시 추천 상태
// sessionKey: 지금 계정과 로그인 세션. 로그인·로그아웃마다 바뀌어 앞 세션의 조건·결과·늦은 응답을 쓰지 않는다
export function useInstantRecommendation(state, setState, sessionKey) {
  const mine = stateFor(state, sessionKey);
  const lastKey = mine?.last ? JSON.stringify(mine.last.body) : null;

  return {
    isDemo: AUTH_API_MODE !== 'server',
    loading: Boolean(mine?.pending),
    failure: mine?.failure ?? null,
    last: mine?.last ?? null,
    // 고르는 중인 조건 (검색하지 않은 선택도 화면을 나갔다 오면 남는다)
    selection: mine?.draft ?? mine?.last?.selection ?? EMPTY_SELECTION,
    setSelection: (update) =>
      setState((prev) => {
        const current = stateFor(prev, sessionKey);
        const draft = current?.draft ?? current?.last?.selection ?? EMPTY_SELECTION;
        return saveDraft(prev, sessionKey, typeof update === 'function' ? update(draft) : update);
      }),
    // 지금 고른 조건이 마지막으로 검색한 조건과 다른지
    isChanged: (selection) => lastKey !== null && JSON.stringify(toRequestBody(selection)) !== lastKey,
    run: (selection) => runSearch({ selection, sessionKey, setState }),
    fetchAudioUrl,
  };
}

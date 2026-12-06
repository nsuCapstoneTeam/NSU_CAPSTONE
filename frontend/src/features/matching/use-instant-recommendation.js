import { AUTH_API_MODE } from '../auth/api/auth-api.js';
import { tokenStore } from '../auth/api/auth-token.js';
import {
  ERROR_MESSAGES,
  InstantRecommendationApiError,
  createInstantRecommendationApi,
} from './instant-recommendation-api.js';
import { EMPTY_SELECTION, toRequestBody } from './music-conditions.js';
import { finishSearch, saveDraft, startSearch, stateFor } from './instant-search-state.js';

const api = createInstantRecommendationApi({ mode: AUTH_API_MODE, authHeader: () => tokenStore.authHeader() });
// 요청마다 다른 번호 (진행 중 표시와 완료를 짝 짓는다)
let requestSeq = 0;

// 검색창 즉시 추천의 상태와 검색 (NSU-126). 상태는 App이 보관한다(instant-search-state.js)
// state·setState: App의 즉시 추천 상태, accountKey: 지금 로그인한 계정(userId)
export function useInstantRecommendation(state, setState, accountKey) {
  const mine = stateFor(state, accountKey);
  const loading = Boolean(mine?.pending);

  // 응답이 올 때까지 다시 보내지 않는다. 화면을 나갔다 와도 진행 중 표시가 남는다
  async function run(selection) {
    if (loading) return false;
    requestSeq += 1;
    const id = requestSeq;
    const startKey = accountKey;
    setState((prev) => startSearch(prev, startKey, id));
    try {
      const results = await api.search(selection);
      const last = { selection, body: toRequestBody(selection), results, searchedAt: Date.now() };
      setState((prev) => finishSearch(prev, startKey, id, { last, failure: null }));
      return true;
    } catch (error) {
      const known = error instanceof InstantRecommendationApiError;
      const failure = {
        code: known ? error.code : 'UNKNOWN_ERROR',
        text: known ? error.message : ERROR_MESSAGES.UNKNOWN_ERROR,
      };
      setState((prev) => finishSearch(prev, startKey, id, { failure }));
      return false;
    }
  }

  const lastKey = mine?.last ? JSON.stringify(mine.last.body) : null;

  return {
    isDemo: AUTH_API_MODE !== 'server',
    loading,
    failure: mine?.failure ?? null,
    last: mine?.last ?? null,
    // 고르는 중인 조건 (검색하지 않은 선택도 화면을 나갔다 오면 남는다)
    selection: mine?.draft ?? mine?.last?.selection ?? EMPTY_SELECTION,
    setSelection: (update) =>
      setState((prev) => {
        const current = stateFor(prev, accountKey);
        const draft = current?.draft ?? current?.last?.selection ?? EMPTY_SELECTION;
        return saveDraft(prev, accountKey, typeof update === 'function' ? update(draft) : update);
      }),
    // 지금 고른 조건이 마지막으로 검색한 조건과 다른지
    isChanged: (selection) => lastKey !== null && JSON.stringify(toRequestBody(selection)) !== lastKey,
    run,
  };
}

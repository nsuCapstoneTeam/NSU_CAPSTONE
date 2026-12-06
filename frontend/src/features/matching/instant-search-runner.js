// 즉시 추천 검색 실행 (NSU-126). 같은 세션의 검색은 응답이 올 때까지 한 번만 보낸다.
// 잠금은 이 함수를 만든 곳(모듈)에 있어 화면이 다시 마운트돼도 남고, 렌더링 전에 두 번 눌러도 POST는 한 번이다.
import { ERROR_MESSAGES, InstantRecommendationApiError } from './instant-recommendation-api.js';
import { toRequestBody } from './music-conditions.js';
import { finishSearch, startSearch } from './instant-search-state.js';

// api: { search(selection) }, now: 결과를 받은 시각
export function createSearchRunner({ api, now = () => Date.now() }) {
  // 검색 중인 세션 (sessionKey). 응답·실패·시간 초과 뒤에 푼다
  const running = new Set();
  let seq = 0;

  // sessionKey: 계정과 로그인 세션을 함께 가리키는 값, setState: App의 즉시 추천 상태 바꾸기
  // 반환: 이번 호출이 검색을 보냈고 결과를 받았으면 true
  return async function run({ selection, sessionKey, setState }) {
    if (running.has(sessionKey)) return false;
    running.add(sessionKey);
    seq += 1;
    const id = seq;
    setState((prev) => startSearch(prev, sessionKey, id));
    try {
      const results = await api.search(selection);
      const last = { selection, body: toRequestBody(selection), results, searchedAt: now() };
      setState((prev) => finishSearch(prev, sessionKey, id, { last, failure: null }));
      return true;
    } catch (error) {
      const known = error instanceof InstantRecommendationApiError;
      const failure = {
        code: known ? error.code : 'UNKNOWN_ERROR',
        text: known ? error.message : ERROR_MESSAGES.UNKNOWN_ERROR,
      };
      setState((prev) => finishSearch(prev, sessionKey, id, { failure }));
      return false;
    } finally {
      running.delete(sessionKey);
    }
  };
}

import { useMemo, useState } from 'react';
import { AUTH_API_MODE } from '../auth/api/auth-api.js';
import { tokenStore } from '../auth/api/auth-token.js';
import {
  ERROR_MESSAGES,
  InstantRecommendationApiError,
  createInstantRecommendationApi,
} from './instant-recommendation-api.js';
import { toRequestBody } from './music-conditions.js';

const api = createInstantRecommendationApi({ mode: AUTH_API_MODE, authHeader: () => tokenStore.authHeader() });

// 검색창 즉시 추천의 상태와 검색 (NSU-126)
// search·setSearch: App이 보관하는 마지막 검색 { selection: 고른 조건, body: 보낸 조건, results, searchedAt } (다른 화면에 다녀와도 결과 유지)
export function useInstantRecommendation(search, setSearch) {
  const [loading, setLoading] = useState(false);
  // 마지막 검색의 실패 { code, text } | null
  const [failure, setFailure] = useState(null);

  // 한 번만 보낸다. 응답이 올 때까지 다시 보내지 않는다(같은 계정 진행 중이면 429)
  async function run(selection) {
    if (loading) return false;
    setLoading(true);
    setFailure(null);
    try {
      const results = await api.search(selection);
      setSearch({ selection, body: toRequestBody(selection), results, searchedAt: Date.now() });
      return true;
    } catch (error) {
      const known = error instanceof InstantRecommendationApiError;
      setFailure({
        code: known ? error.code : 'UNKNOWN_ERROR',
        text: known ? error.message : ERROR_MESSAGES.UNKNOWN_ERROR,
      });
      return false;
    } finally {
      setLoading(false);
    }
  }

  const searchedKey = useMemo(() => (search?.body ? JSON.stringify(search.body) : null), [search]);

  return {
    isDemo: AUTH_API_MODE !== 'server',
    loading,
    failure,
    results: search?.results ?? null,
    // 지금 고른 조건이 마지막으로 검색한 조건과 다른지
    isChanged: (selection) => searchedKey !== null && JSON.stringify(toRequestBody(selection)) !== searchedKey,
    run,
  };
}

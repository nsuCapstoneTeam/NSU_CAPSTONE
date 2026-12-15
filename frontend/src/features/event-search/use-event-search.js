// 행사 찾기 서버 모드의 목록과 지역별 행사 수 (계약 15, NSU-229 PR 2)
// 지역을 바꾸면 첫 페이지부터 다시 부르고(cursor 없이), [더 보기]는 같은 지역에 nextCursor를 더해 부른다 (§4, §6 화면이 할 일)
// 지역별 행사 수는 전국 기준으로 받아 지도 숫자와 총 건수에 쓴다. 지역을 바꿔도 다시 부르지 않는다
// 찾기 조건(NSU-229 PR 3b)을 바꾸면 목록 첫 페이지와 지역별 행사 수를 같은 조건으로 함께 다시 부른다 (§6 화면이 할 일)
// 늦게 도착한 앞 요청의 응답은 버린다 (요청 순번). 받은 결과는 요청 열쇠(지역·다시 시도 횟수)와 함께 두고,
// 열쇠가 지금과 다르면 아직 받는 중으로 본다 (효과 안에서 '불러오는 중' 상태를 따로 넣지 않음)
import { useCallback, useEffect, useRef, useState } from 'react';
import { eventSearchApi } from './event-search-api.js';

const EMPTY_LIST = { status: 'idle', items: [], nextCursor: null, error: null, more: 'idle', moreError: null };
const EMPTY_COUNTS = { status: 'idle', regions: [], error: null };
const NO_FILTERS = {};

// 조건이 바뀔 때마다 세대를 올림. A → B → A로 돌아와도 예전 A의 결과를 새 A로 보지 않게 (CodeRabbit 리뷰)
// 렌더 중에 고쳐 효과 안에서 상태를 바꾸지 않음
function useGeneration(key) {
  const [gen, setGen] = useState({ key, n: 0 });
  if (gen.key !== key) setGen({ key, n: gen.n + 1 });
  return gen.key === key ? gen.n : gen.n + 1;
}

// enabled: 부를지 (서버 모드이고 로그인했을 때). regionCode: 고른 시·군·구 또는 시·도 코드, 전국이면 ''
// filters: 찾기 조건 파라미터 (search-filters.js의 filterParams 결과, 지역 제외)
export function useEventSearch({ enabled, regionCode = '', filters = NO_FILTERS, api = eventSearchApi }) {
  const [listState, setList] = useState({ key: null, ...EMPTY_LIST });
  const [countsState, setCounts] = useState({ key: null, ...EMPTY_COUNTS });
  // [다시 시도]를 누를 때마다 올림. 지역별 행사 수는 따로도 다시 받을 수 있게 횟수를 따로 둔다 (Codex 리뷰)
  const [attempt, setAttempt] = useState(0);
  const [countsAttempt, setCountsAttempt] = useState(0);
  const listSeq = useRef(0);
  // 조건은 객체라 글자로 바꿔 비교 (같은 조건이면 같은 글자)
  const filtersKey = JSON.stringify(filters);
  const listGen = useGeneration(`${regionCode}|${filtersKey}`);
  const countsGen = useGeneration(filtersKey);
  const listKey = `${listGen}|${attempt}`;
  const countsKey = `${countsGen}|${countsAttempt}`;
  const loading = enabled && api ? 'loading' : 'idle';
  const list = listState.key === listKey ? listState : { ...EMPTY_LIST, status: loading };
  const counts = countsState.key === countsKey ? countsState : { ...EMPTY_COUNTS, status: loading };

  // 첫 페이지: 지역이나 조건이 바뀌거나 다시 시도할 때
  useEffect(() => {
    if (!enabled || !api) return undefined;
    const seq = (listSeq.current += 1);
    const key = listKey;
    let stale = false;
    api.search({ regionCode, filters: JSON.parse(filtersKey) }).then(
      (page) => {
        if (!stale && seq === listSeq.current) setList({ key, ...EMPTY_LIST, status: 'ready', items: page.items, nextCursor: page.nextCursor });
      },
      (error) => {
        if (!stale && seq === listSeq.current) setList({ key, ...EMPTY_LIST, status: 'error', error });
      },
    );
    return () => {
      stale = true;
    };
  }, [enabled, api, regionCode, filtersKey, listKey]);

  // 지역별 행사 수: 처음, 조건이 바뀔 때, 다시 시도할 때 (전국 기준). 목록의 [다시 시도]도 함께 다시 받는다
  useEffect(() => {
    if (!enabled || !api) return undefined;
    let stale = false;
    const key = countsKey;
    api.regionCounts(JSON.parse(filtersKey)).then(
      (value) => {
        if (!stale) setCounts({ key, status: 'ready', regions: value.regions, error: null });
      },
      (error) => {
        if (!stale) setCounts({ key, ...EMPTY_COUNTS, status: 'error', error });
      },
    );
    return () => {
      stale = true;
    };
  }, [enabled, api, filtersKey, countsKey]);

  // 더 보기: 같은 지역·조건, 받은 nextCursor. 이미 받은 행사는 겹치지 않게 뺀다 (시작을 바꾼 행사가 두 번 나올 수 있음, §4)
  const loadMore = useCallback(() => {
    if (!api || list.status !== 'ready' || !list.nextCursor || list.more === 'loading') return;
    const seq = listSeq.current;
    const cursor = list.nextCursor;
    setList((prev) => ({ ...prev, more: 'loading', moreError: null }));
    api.search({ regionCode, cursor, filters: JSON.parse(filtersKey) }).then(
      (page) => {
        if (seq !== listSeq.current) return;
        setList((prev) => {
          const seen = new Set(prev.items.map((e) => e.id));
          return { ...prev, items: [...prev.items, ...page.items.filter((e) => !seen.has(e.id))], nextCursor: page.nextCursor, more: 'idle' };
        });
      },
      (error) => {
        if (seq === listSeq.current) setList((prev) => ({ ...prev, more: 'error', moreError: error }));
      },
    );
  }, [api, list.status, list.nextCursor, list.more, regionCode, filtersKey]);

  // 목록의 [다시 시도]: 목록과 지역별 행사 수를 함께. 지도 머리의 [다시 시도]: 지역별 행사 수만
  const retry = useCallback(() => {
    setAttempt((n) => n + 1);
    setCountsAttempt((n) => n + 1);
  }, []);
  const retryCounts = useCallback(() => setCountsAttempt((n) => n + 1), []);

  return { list, counts, loadMore, retry, retryCounts };
}

// 행사 찾기 API 창구 (계약 15, NSU-229 PR 2)
import test from 'node:test';
import assert from 'node:assert/strict';
import {
  EventSearchApiError,
  countIn,
  countsQuery,
  createEventSearchApi,
  districtCounts,
  provinceCounts,
  searchErrorOf,
  searchQuery,
  toRegionCounts,
  toSearchPage,
} from './event-search-api.js';
import { EMPTY_FILTERS, filterParams } from './search-filters.js';

// 행사 응답(계약 03 §3.5) 한 건
const serverEvent = (id, regionCode = '11440') => ({
  id,
  status: 'OPEN',
  name: `행사 ${id}`,
  eventType: 'UNIVERSITY_FESTIVAL',
  startDate: '2026-12-30',
  startTime: '18:00',
  endDate: '2026-12-30',
  endTime: '20:00',
  performanceMinutes: 40,
  venue: '본무대',
  regionCode,
  artistType: null,
  genres: ['ROCK'],
  mood: null,
  tempo: null,
  vocal: null,
  venueType: 'OUTDOOR',
  venueAddress: null,
  budgetMin: 300000,
  budgetMax: 500000,
  expectedAudience: 500,
  description: '야외 무대',
  visibility: 'PUBLIC',
  details: {},
  revision: 2,
});

function fakeFetch(responses) {
  const calls = [];
  const fetchImpl = async (url, init) => {
    calls.push({ url, ...init });
    const next = responses.shift();
    if (next === 'offline') throw new TypeError('Failed to fetch');
    const { status = 200, body = null } = next;
    return { ok: status < 400, status, text: async () => (body === null ? '' : JSON.stringify(body)) };
  };
  return { fetchImpl, calls };
}
const server = (responses) => {
  const fake = fakeFetch(responses);
  const api = createEventSearchApi({ mode: 'server', fetchImpl: fake.fetchImpl, authHeader: () => ({ Authorization: 'Bearer t' }) });
  return { api, calls: fake.calls };
};

test('체험 모드는 창구가 없다 (예시 행사를 화면에서 거른다)', () => {
  assert.equal(createEventSearchApi({ mode: 'demo' }), null);
});

test('쿼리: 쓰지 않는 조건은 빼고, 화면은 size=8로 부른다', () => {
  assert.equal(searchQuery(), '?size=8');
  assert.equal(searchQuery({ regionCode: '11' }), '?regionCode=11&size=8');
  assert.equal(searchQuery({ regionCode: '11440', cursor: 'abc' }), '?regionCode=11440&cursor=abc&size=8');
  assert.equal(searchQuery({ regionCode: '', cursor: null }), '?size=8');
});

test('목록 응답: 화면 행사로 바꾸고 nextCursor를 둔다. 모양이 다르면 UNKNOWN_ERROR', () => {
  const page = toSearchPage({ items: [serverEvent('e1'), { name: 'id 없음' }], nextCursor: 'c1' });
  assert.equal(page.items.length, 1);
  assert.equal(page.items[0].id, 'e1');
  assert.equal(page.items[0].eventType, '대학 축제');
  assert.equal(page.items[0].budgetMax, 50);
  assert.equal(page.items[0].revision, 2);
  assert.equal(page.nextCursor, 'c1');
  assert.equal(toSearchPage({ items: [], nextCursor: null }).nextCursor, null);
  assert.equal(toSearchPage({ items: [], nextCursor: '' }).nextCursor, null);
  assert.throws(() => toSearchPage({ nextCursor: null }), (e) => e.code === 'UNKNOWN_ERROR');
});

test('지역별 행사 수: 모양이 다른 줄은 빼고 total을 다시 더한다', () => {
  const value = toRegionCounts({
    total: 99,
    regions: [
      { regionCode: '11440', count: 1 },
      { regionCode: '11680', count: 2 },
      { regionCode: '26', count: 3 },
      { regionCode: '41135', count: 0 },
      { regionCode: '41135', count: 1.5 },
    ],
  });
  assert.equal(value.total, 3);
  assert.deepEqual(value.regions.map((r) => r.regionCode), ['11440', '11680']);
  assert.throws(() => toRegionCounts({ total: 0 }), (e) => e.code === 'UNKNOWN_ERROR');
});

test('지도 숫자: 시·도는 앞 두 자리로 더하고, 시·도 안은 시·군·구별, 고른 지역의 수', () => {
  const regions = [
    { regionCode: '11440', count: 1 },
    { regionCode: '11680', count: 2 },
    { regionCode: '26110', count: 4 },
  ];
  assert.deepEqual(provinceCounts(regions), { 11: 3, 26: 4 });
  assert.deepEqual(districtCounts(regions, '11'), { 11440: 1, 11680: 2 });
  assert.equal(countIn(regions), 7);
  assert.equal(countIn(regions, '11'), 3);
  assert.equal(countIn(regions, '11', '11680'), 2);
  assert.equal(countIn(regions, '41'), 0);
});

test('서버 목록: 로그인 헤더를 붙여 GET, 지역과 cursor를 쿼리로', async () => {
  const { api, calls } = server([{ body: { items: [serverEvent('e1')], nextCursor: 'c1' } }, { body: { items: [serverEvent('e2')], nextCursor: null } }]);
  const first = await api.search({ regionCode: '11' });
  const next = await api.search({ regionCode: '11', cursor: first.nextCursor });
  assert.equal(calls[0].method, 'GET');
  assert.equal(calls[0].url, '/api/v1/events?regionCode=11&size=8');
  assert.equal(calls[0].headers.Authorization, 'Bearer t');
  assert.equal(calls[1].url, '/api/v1/events?regionCode=11&cursor=c1&size=8');
  assert.equal(next.nextCursor, null);
});

test('서버 지역별 행사 수: 조건 없이 전국 기준', async () => {
  const { api, calls } = server([{ body: { total: 3, regions: [{ regionCode: '11440', count: 3 }] } }]);
  const value = await api.regionCounts();
  assert.equal(calls[0].url, '/api/v1/events/region-counts');
  assert.equal(value.total, 3);
});

test('서버 오류: 스위치가 꺼짐(503), 로그인 만료(401), 연결 실패, 코드 없는 5xx', async () => {
  const off = server([{ status: 503, body: { code: 'EVENT_SEARCH_UNAVAILABLE' } }]);
  await assert.rejects(off.api.search({}), (e) => e instanceof EventSearchApiError && e.code === 'EVENT_SEARCH_UNAVAILABLE' && e.status === 503);
  const expired = server([{ status: 401 }]);
  await assert.rejects(expired.api.regionCounts(), (e) => e.code === 'AUTHENTICATION_REQUIRED');
  const down = server(['offline']);
  await assert.rejects(down.api.search({}), (e) => e.code === 'NETWORK_ERROR');
  const proxy = server([{ status: 502 }]);
  await assert.rejects(proxy.api.search({}), (e) => e.code === 'NETWORK_ERROR' && e.status === 502);
});

test('화면 안내: 스위치가 꺼짐과 로그인 만료는 다시 시도를 두지 않는다', () => {
  assert.equal(searchErrorOf({ code: 'EVENT_SEARCH_UNAVAILABLE' }).retry, false);
  assert.match(searchErrorOf({ code: 'EVENT_SEARCH_UNAVAILABLE' }).text, /아직 열리지 않았어요/);
  assert.equal(searchErrorOf({ code: 'AUTHENTICATION_REQUIRED' }).retry, false);
  assert.equal(searchErrorOf({ code: 'NETWORK_ERROR' }).retry, true);
  assert.equal(searchErrorOf(null).retry, true);
});

// 찾기 조건 (계약 15 §3, §6, NSU-229 PR 3b)
test('조건 파라미터: 목록은 지역·조건·cursor·size, 지역별 행사 수는 같은 조건에 지역 없이', async () => {
  const filters = filterParams({ ...EMPTY_FILTERS, dateFrom: '2026-12-18', genres: ['ROCK', 'JAZZ'], feeMin: '30', visibility: 'PUBLIC' });
  assert.equal(
    searchQuery({ regionCode: '11', cursor: 'c1', filters }),
    '?regionCode=11&startDateFrom=2026-12-18&genres=ROCK&genres=JAZZ&feeMin=300000&visibility=PUBLIC&cursor=c1&size=8',
  );
  assert.equal(countsQuery(filters), '?startDateFrom=2026-12-18&genres=ROCK&genres=JAZZ&feeMin=300000&visibility=PUBLIC');
  assert.equal(countsQuery({}), '');
  const { api, calls } = server([{ body: { total: 0, regions: [] } }]);
  await api.regionCounts({ eventTypes: ['WEDDING'] });
  assert.equal(calls[0].url, '/api/v1/events/region-counts?eventTypes=WEDDING');
});

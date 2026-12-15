// 행사 찾기 API 창구 (계약 docs/api/15_event_search.md, NSU-229 PR 2)
//   GET /api/v1/events               행사 찾기 목록 (cursor 방식, 화면은 size=8)
//   GET /api/v1/events/region-counts 지역별 행사 수 (지도 숫자와 총 건수)
// 두 API는 서버의 행사 찾기 공개 스위치를 켰을 때만 열린다. 꺼져 있으면 503 EVENT_SEARCH_UNAVAILABLE (§1, §7)
// 체험 모드는 이 파일을 쓰지 않고 예시 행사(event-search-data.js)를 그대로 보여 준다.
// (실행 테스트: node --test src/features/event-search/event-search-api.test.js)
import { AUTH_API_MODE, errorCodeOf } from '../auth/api/auth-api.js';
import { tokenStore } from '../auth/api/auth-token.js';
import { fromResponse } from '../events/event-api-mapper.js';

export const EVENTS_PATH = '/api/v1/events';
export const REGION_COUNTS_PATH = '/api/v1/events/region-counts';
// 화면은 8건씩 받는다 (계약 15 §12)
export const SEARCH_PAGE_SIZE = 8;
export const REQUEST_TIMEOUT_MS = 15000;

export class EventSearchApiError extends Error {
  constructor(code, status = 0) {
    super(code);
    this.name = 'EventSearchApiError';
    this.code = code;
    this.status = status;
  }
}

// 화면 안내 { text, retry }. retry: [다시 시도]를 보일지
export function searchErrorOf(error) {
  const code = error?.code;
  if (code === 'EVENT_SEARCH_UNAVAILABLE') {
    return { text: '행사 찾기는 아직 열리지 않았어요. 행사 관계자에게 받은 행사 주소로 들어오면 그 행사를 볼 수 있어요.', retry: false };
  }
  if (code === 'AUTHENTICATION_REQUIRED') return { text: '로그인 시간이 지났어요. 다시 로그인해 주세요.', retry: false };
  return { text: '행사를 불러오지 못했어요. 잠시 뒤 다시 시도해 주세요.', retry: true };
}

// 조건 파라미터(search-filters.js의 filterParams 결과)를 쿼리에 더함. 여러 값은 이름을 반복 (§3.2)
function appendFilters(params, filters = {}) {
  for (const [name, value] of Object.entries(filters)) {
    if (Array.isArray(value)) value.forEach((v) => params.append(name, v));
    else if (value !== '' && value != null) params.set(name, String(value));
  }
}

// 검색 조건 → 쿼리 문자열. 쓰지 않는 조건은 뺀다 (빈 값은 400, 계약 15 §3.2)
export function searchQuery({ regionCode = '', cursor = null, size = SEARCH_PAGE_SIZE, filters = {} } = {}) {
  const params = new URLSearchParams();
  if (regionCode) params.set('regionCode', regionCode);
  appendFilters(params, filters);
  if (cursor) params.set('cursor', cursor);
  if (size) params.set('size', String(size));
  const text = params.toString();
  return text ? `?${text}` : '';
}

// 지역별 행사 수의 쿼리: 목록과 같은 조건, 지역은 빼고 전국 기준 (지도는 regionCode 없이 부름, §6)
export function countsQuery(filters = {}) {
  const params = new URLSearchParams();
  appendFilters(params, filters);
  const text = params.toString();
  return text ? `?${text}` : '';
}

const isObject = (value) => value !== null && typeof value === 'object' && !Array.isArray(value);

// 목록 응답(§5) → { items: 화면 행사[], nextCursor }. 모양이 다르면 UNKNOWN_ERROR
export function toSearchPage(data) {
  if (!isObject(data) || !Array.isArray(data.items)) throw new EventSearchApiError('UNKNOWN_ERROR');
  const items = data.items.filter((item) => isObject(item) && typeof item.id === 'string' && item.id).map(fromResponse);
  const nextCursor = typeof data.nextCursor === 'string' && data.nextCursor ? data.nextCursor : null;
  return { items, nextCursor };
}

// 지역별 행사 수 응답(§6) → { total, regions: [{ regionCode, count }] }. 모양이 다른 줄은 뺀다
export function toRegionCounts(data) {
  if (!isObject(data) || !Array.isArray(data.regions)) throw new EventSearchApiError('UNKNOWN_ERROR');
  const regions = data.regions.filter(
    (r) => isObject(r) && typeof r.regionCode === 'string' && /^\d{5}$/.test(r.regionCode) && Number.isSafeInteger(r.count) && r.count > 0,
  );
  const total = regions.reduce((sum, r) => sum + r.count, 0);
  return { total, regions };
}

// 전국 지도 숫자 { 시·도 코드 2자리: 수 }. 시·도별 수는 화면이 앞 두 자리로 더한다 (§6)
export function provinceCounts(regions) {
  const counts = {};
  for (const r of regions) {
    const code = r.regionCode.slice(0, 2);
    counts[code] = (counts[code] ?? 0) + r.count;
  }
  return counts;
}

// 시·도 지도 숫자 { 시·군·구 코드: 수 }
export function districtCounts(regions, province) {
  const counts = {};
  for (const r of regions) if (r.regionCode.startsWith(province)) counts[r.regionCode] = r.count;
  return counts;
}

// 고른 지역의 행사 수. 시·군·구를 골랐으면 그 시·군·구, 시·도만 골랐으면 그 시·도 전체, 아니면 전국
export function countIn(regions, province = '', district = '') {
  const prefix = district || province;
  return regions
    .filter((r) => (district ? r.regionCode === district : r.regionCode.startsWith(prefix)))
    .reduce((sum, r) => sum + r.count, 0);
}

function parseJson(text) {
  if (!text) return null;
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

function createServerApi({ fetchImpl, authHeader, timeoutMs }) {
  async function request(path) {
    const controller = typeof AbortController === 'undefined' ? null : new AbortController();
    const timer = controller ? setTimeout(() => controller.abort(), timeoutMs) : null;
    let response;
    let text;
    try {
      response = await fetchImpl(path, { method: 'GET', headers: { ...authHeader() }, signal: controller?.signal });
      text = await response.text();
    } catch {
      throw new EventSearchApiError('NETWORK_ERROR');
    } finally {
      if (timer) clearTimeout(timer);
    }
    const data = parseJson(text);
    if (!response.ok) {
      const code = data?.code || (response.status === 401 ? 'AUTHENTICATION_REQUIRED' : errorCodeOf(data, response.status));
      throw new EventSearchApiError(code, response.status);
    }
    return data;
  }
  return {
    mode: 'server',
    async search(condition) {
      return toSearchPage(await request(`${EVENTS_PATH}${searchQuery(condition)}`));
    },
    async regionCounts(filters = {}) {
      return toRegionCounts(await request(`${REGION_COUNTS_PATH}${countsQuery(filters)}`));
    },
  };
}

// mode가 server가 아니면 null (체험 모드는 예시 행사를 쓴다)
export function createEventSearchApi({
  mode = AUTH_API_MODE,
  fetchImpl = (...args) => fetch(...args),
  authHeader = () => tokenStore.authHeader(),
  timeoutMs = REQUEST_TIMEOUT_MS,
} = {}) {
  return mode === 'server' ? createServerApi({ fetchImpl, authHeader, timeoutMs }) : null;
}

export const eventSearchApi = createEventSearchApi();

// 지원·섭외 요청 API 창구 (계약 docs/api/22_offers.md, NSU-265)
//   - server: 아티스트 쪽 네 가지 (내 섭외 건 목록, 지원, 취소, 거절)
//   - demo  : 서버 없이 이 탭의 메모리에만 둠 (새로고침하면 처음 예시로 돌아감). 브라우저 저장소는 쓰지 않음
// 보내기는 멱등 키가 없어 다시 보내지 않음. 응답을 못 받으면 화면이 목록을 다시 읽음 (§6)
// (실행 테스트: node --test src/features/offers/offers-api.test.js)
import { AUTH_API_MODE, errorCodeOf, parseRetryAfter } from '../auth/api/auth-api.js';
import { tokenStore } from '../auth/api/auth-token.js';
import { DEMO_PUBLIC_EVENTS } from '../event-search/event-search-data.js';
import { cleanMessage, toOffer, toOfferPage } from './offers.js';

const PAGE_SIZE = 100;

export class OffersApiError extends Error {
  constructor(code, status = 0, retryAfterSeconds = null) {
    super(code);
    this.name = 'OffersApiError';
    this.code = code;
    this.status = status;
    this.retryAfterSeconds = retryAfterSeconds;
  }
}

function parseJson(text) {
  if (!text) return null;
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

function createServerApi({ fetchImpl, authHeader }) {
  async function request(method, path, body) {
    let response;
    let text;
    try {
      response = await fetchImpl(path, {
        method,
        headers: { ...authHeader(), ...(body === undefined ? {} : { 'Content-Type': 'application/json' }) },
        body: body === undefined ? undefined : JSON.stringify(body),
      });
      text = await response.text();
    } catch {
      throw new OffersApiError('NETWORK_ERROR');
    }
    const data = parseJson(text);
    if (!response.ok) {
      // code 없는 400(Spring ProblemDetail)은 입력 오류, 401은 로그인 만료로 봄
      const code =
        response.status === 401 ? 'AUTHENTICATION_REQUIRED' : response.status === 400 && !data?.code ? 'VALIDATION_ERROR' : errorCodeOf(data, response.status);
      throw new OffersApiError(code, response.status, parseRetryAfter(response.headers?.get('retry-after') ?? undefined));
    }
    return data;
  }

  return {
    mode: 'server',
    // 내 섭외 건 전체 (서버 순서 그대로: 최근이 먼저). eventId를 주면 그 행사와의 것만 (§3.2)
    // initiator를 빼서 받은 섭외 요청과 내 지원을 함께 읽음. 빈 쪽이 오면 멈춤
    async listMine({ eventId } = {}) {
      const items = [];
      const seen = new Set();
      for (let page = 0, totalPages = 1; page < totalPages; page += 1) {
        const query = new URLSearchParams({ page: String(page), size: String(PAGE_SIZE) });
        if (eventId) query.set('eventId', eventId);
        const data = toOfferPage(await request('GET', `/api/v1/me/offers?${query}`));
        if (!data) throw new OffersApiError('INVALID_RESPONSE');
        if (data.items.length === 0) break;
        for (const item of data.items) {
          if (seen.has(item.id)) continue;
          seen.add(item.id);
          items.push(item);
        }
        totalPages = data.totalPages;
      }
      return items;
    },
    // 지원 (§2.1). 성공하면 만든 섭외 건
    async apply(eventId, { fee, message }) {
      const data = toOffer(await request('POST', `/api/v1/events/${encodeURIComponent(eventId)}/applications`, { fee, message: cleanMessage(message) }));
      if (!data) throw new OffersApiError('INVALID_RESPONSE');
      return data;
    },
    cancel: (offerId) => request('PUT', `/api/v1/offers/${encodeURIComponent(offerId)}/cancellation`).then(() => null),
    reject: (offerId) => request('PUT', `/api/v1/offers/${encodeURIComponent(offerId)}/rejection`).then(() => null),
  };
}

// ── 체험 모드 ──────────────────────────────────────────────
// 예시 행사(행사 찾기)로 만든 섭외 건. 받은 섭외 요청 둘(하나는 이미 거절함)과 취소한 내 지원 하나
const iso = (date, time) => `${date}T${time}:00+09:00`;
function demoEventSummary(e) {
  return {
    id: e.id,
    name: e.name,
    status: e.status ?? 'OPEN',
    visibility: e.visibility,
    startDate: e.date,
    startTime: e.startTime,
    endDate: e.endDate ?? e.date,
    endTime: e.endTime,
    performanceMinutes: e.performanceMinutes,
    regionCode: e.regionCode,
    venue: e.venue,
  };
}
function demoSeed() {
  const pick = (n) => DEMO_PUBLIC_EVENTS.find((e) => e.id === `demo-event-${n}`) ?? DEMO_PUBLIC_EVENTS[0];
  const offer = (n, fields) => ({
    eventId: pick(n).id,
    artistId: 'demo-artist',
    closedAt: null,
    isEventUpdated: false,
    event: demoEventSummary(pick(n)),
    ...fields,
  });
  return [
    offer(2, { id: 'demo-offer-1', initiator: 'EVENT_PARTNER', status: 'SENT', fee: 450000, message: '저녁 한옥 마당 무대예요. 음향은 저희가 준비합니다.', createdAt: iso('2026-12-12', '16:25'), isEventUpdated: true }),
    offer(4, { id: 'demo-offer-2', initiator: 'EVENT_PARTNER', status: 'REJECTED', fee: 300000, message: null, createdAt: iso('2026-12-09', '11:10'), closedAt: iso('2026-12-10', '09:40') }),
    offer(3, { id: 'demo-offer-3', initiator: 'ARTIST', status: 'CANCELLED', fee: 200000, message: '오후 공연 가능합니다.', createdAt: iso('2026-12-08', '20:05'), closedAt: iso('2026-12-11', '13:00') }),
  ];
}

export function createDemoOffersApi({ now = () => new Date() } = {}) {
  let items = demoSeed();
  let next = 1;
  const stamp = () => {
    const d = new Date(now().getTime() + 9 * 3600 * 1000);
    return `${d.toISOString().slice(0, 19)}+09:00`;
  };
  const copy = (o) => ({ ...o, event: o.event ? { ...o.event } : null });
  function close(offerId, status, initiator) {
    const target = items.find((o) => o.id === offerId);
    if (!target) throw new OffersApiError('OFFER_NOT_FOUND', 404);
    if (target.initiator !== initiator) throw new OffersApiError('ACCESS_DENIED', 403);
    if (target.status === status) return null;
    if (target.status !== 'SENT') throw new OffersApiError('OFFER_ALREADY_CLOSED', 409);
    items = items.map((o) => (o.id === offerId ? { ...o, status, closedAt: stamp() } : o));
    return null;
  }
  return {
    mode: 'demo',
    async listMine({ eventId } = {}) {
      return items.filter((o) => !eventId || o.eventId === eventId).map(copy);
    },
    async apply(eventId, { fee, message }) {
      const pair = items.filter((o) => o.eventId === eventId);
      if (pair.some((o) => o.status === 'SENT')) throw new OffersApiError('OFFER_ALREADY_EXISTS', 409);
      if (pair.some((o) => o.initiator === 'ARTIST' && o.status === 'REJECTED')) throw new OffersApiError('OFFER_REJECTED', 409);
      const e = DEMO_PUBLIC_EVENTS.find((x) => x.id === eventId);
      const created = {
        id: `demo-application-${next++}`,
        eventId,
        artistId: 'demo-artist',
        initiator: 'ARTIST',
        status: 'SENT',
        fee,
        message: cleanMessage(message),
        createdAt: stamp(),
        closedAt: null,
        isEventUpdated: false,
        event: e ? demoEventSummary(e) : null,
      };
      items = [created, ...items];
      return copy(created);
    },
    cancel: async (offerId) => close(offerId, 'CANCELLED', 'ARTIST'),
    reject: async (offerId) => close(offerId, 'REJECTED', 'EVENT_PARTNER'),
  };
}

// mode: 'server' | 'demo'
export function createOffersApi({ mode = 'demo', fetchImpl = (...args) => fetch(...args), authHeader = () => ({}) } = {}) {
  return mode === 'server' ? createServerApi({ fetchImpl, authHeader }) : createDemoOffersApi();
}

// 화면이 함께 쓰는 창구 하나 (체험 모드에서 행사 상세와 마이페이지가 같은 예시를 봄)
export const offersApi = createOffersApi({ mode: AUTH_API_MODE, authHeader: () => tokenStore.authHeader() });

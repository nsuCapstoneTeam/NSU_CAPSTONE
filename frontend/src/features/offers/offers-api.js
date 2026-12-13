// 지원·섭외 요청 API 창구 (계약 docs/api/22_offers.md, NSU-265)
//   - server: 아티스트 쪽(내 섭외 건 목록, 지원), 행사 관계자 쪽(행사의 섭외 건 목록, 섭외 요청 보내기), 함께 쓰는 취소·거절
//   - demo  : 서버 없이 이 탭의 메모리에만 둠 (새로고침하면 처음 예시로 돌아감). 브라우저 저장소는 쓰지 않음
// 보내기는 멱등 키가 없어 다시 보내지 않음. 응답을 못 받으면 화면이 목록을 다시 읽음 (§6)
// (실행 테스트: node --test src/features/offers/offers-api.test.js)
import { AUTH_API_MODE, errorCodeOf, parseRetryAfter } from '../auth/api/auth-api.js';
import { tokenStore } from '../auth/api/auth-token.js';
import { DEMO_PUBLIC_EVENTS } from '../event-search/event-search-data.js';
import { demoSavedArtist } from '../matching/demo-instant-results.js';
import { cleanMessage, toOffer, toOfferPage } from './offers.js';

const PAGE_SIZE = 100;
// 요청과 응답 본문 읽기를 합쳐 기다리는 시간(ms). 넘으면 TIMEOUT으로 끝내고 다시 보내지 않음 (화면이 상태를 다시 읽음)
export const REQUEST_TIMEOUT_MS = 15000;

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

function createServerApi({ fetchImpl, authHeader, timeoutMs }) {
  async function request(method, path, body) {
    let response;
    let text;
    // 서버가 연결을 잡은 채 본문을 끝내지 않아도 화면이 '보내는 중'에 멈추지 않게, 본문을 다 읽을 때까지 기한을 둠
    const controller = new AbortController();
    let timedOut = false;
    const timer = setTimeout(() => {
      timedOut = true;
      controller.abort();
    }, timeoutMs);
    try {
      const reading = (async () => {
        response = await fetchImpl(path, {
          method,
          headers: { ...authHeader(), ...(body === undefined ? {} : { 'Content-Type': 'application/json' }) },
          body: body === undefined ? undefined : JSON.stringify(body),
          signal: controller.signal,
        });
        text = await response.text();
      })();
      // 기한이 먼저 와서 race가 끝난 뒤 늦게 실패해도 처리되지 않은 오류로 남지 않게
      reading.catch(() => {});
      // fetch가 signal을 무시해도 기한에 끝나게 함
      const deadline = new Promise((_, reject) => controller.signal.addEventListener('abort', () => reject(new Error('timeout'))));
      await Promise.race([reading, deadline]);
    } catch {
      throw new OffersApiError(timedOut ? 'TIMEOUT' : 'NETWORK_ERROR');
    } finally {
      clearTimeout(timer);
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

  // 목록 쪽을 totalPages까지 모두 읽음 (서버 순서 그대로: 최근이 먼저). 빈 쪽이 오면 멈춤
  async function readAll(path, params) {
    const items = [];
    const seen = new Set();
    for (let page = 0, totalPages = 1; page < totalPages; page += 1) {
      const query = new URLSearchParams({ page: String(page), size: String(PAGE_SIZE), ...params });
      const data = toOfferPage(await request('GET', `${path}?${query}`));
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
  }

  return {
    mode: 'server',
    // 행사의 섭외 건 전체 (등록자, §3.1). initiator 없이 받은 지원과 보낸 섭외 요청을 함께 읽음
    listForEvent: (eventId) => readAll(`/api/v1/events/${encodeURIComponent(eventId)}/offers`, {}),
    // 섭외 요청 보내기 (§2.2). 성공하면 만든 섭외 건. 다시 보내지 않음 (§6)
    async sendOffer(eventId, { artistId, fee, message }) {
      const data = toOffer(
        await request('POST', `/api/v1/events/${encodeURIComponent(eventId)}/offers`, { artistId, fee, message: cleanMessage(message) }),
      );
      if (!data) throw new OffersApiError('INVALID_RESPONSE');
      return data;
    },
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
  // 행사 관계자 쪽 예시의 취소·거절. initiator: 그 동작을 할 수 있는 섭외 건의 보낸 쪽 (취소는 보낸 쪽, 거절은 받은 쪽)
  function closeOrganizer({ found }, status, initiator) {
    if (found.initiator !== initiator) throw new OffersApiError('ACCESS_DENIED', 403);
    if (found.status === status) return null;
    if (found.status !== 'SENT') throw new OffersApiError('OFFER_ALREADY_CLOSED', 409);
    found.status = status;
    found.closedAt = stamp();
    return null;
  }

  // 행사 관계자 쪽 예시: 행사마다 처음 읽을 때 받은 지원 둘(하나는 이미 거절함)을 만들어 둠
  const organizer = new Map();
  const DEMO_APPLICANTS = [
    ['0192f3a4-0000-7000-8000-000000000002', 'SENT', 500000, '토요일 저녁 공연 가능합니다. 장비는 직접 가져갑니다.'],
    ['0192f3a4-0000-7000-8000-000000000005', 'REJECTED', 900000, null],
  ];
  function eventOffers(eventId) {
    if (!organizer.has(eventId)) {
      organizer.set(
        eventId,
        DEMO_APPLICANTS.map(([artistId, status, fee, message], i) => {
          const card = demoSavedArtist(artistId);
          return {
            id: `demo-event-offer-${eventId}-${i + 1}`,
            eventId,
            artistId,
            initiator: 'ARTIST',
            status,
            fee,
            message,
            createdAt: iso('2026-12-12', i ? '10:02' : '16:20'),
            closedAt: status === 'SENT' ? null : iso('2026-12-12', '18:30'),
            isEventUpdated: false,
            event: null,
            artist: card?.artist ?? null,
            trustProfile: card?.trustProfile ?? null,
          };
        }),
      );
    }
    return organizer.get(eventId);
  }
  function findOrganizerOffer(offerId) {
    for (const list of organizer.values()) {
      const found = list.find((o) => o.id === offerId);
      if (found) return { list, found };
    }
    return null;
  }

  return {
    mode: 'demo',
    async listForEvent(eventId) {
      return eventOffers(eventId).map(copy);
    },
    // card: 체험 모드에서 목록에 보일 아티스트 카드 { artist, trustProfile } (서버는 쓰지 않음)
    async sendOffer(eventId, { artistId, fee, message }, card = {}) {
      const list = eventOffers(eventId);
      const pair = list.filter((o) => o.artistId === artistId);
      if (pair.some((o) => o.status === 'SENT')) throw new OffersApiError('OFFER_ALREADY_EXISTS', 409);
      if (pair.some((o) => o.initiator === 'EVENT_PARTNER' && o.status === 'REJECTED')) throw new OffersApiError('OFFER_REJECTED', 409);
      const fallback = demoSavedArtist(artistId);
      const created = {
        id: `demo-sent-offer-${next++}`,
        eventId,
        artistId,
        initiator: 'EVENT_PARTNER',
        status: 'SENT',
        fee,
        message: cleanMessage(message),
        createdAt: stamp(),
        closedAt: null,
        isEventUpdated: false,
        event: null,
        // 예시 아티스트면 저장 목록과 같은 카드(지역·출연료 포함), 아니면 정보 창이 넘긴 값
        artist: fallback?.artist ?? card.artist ?? null,
        trustProfile: fallback?.trustProfile ?? card.trustProfile ?? null,
      };
      organizer.set(eventId, [created, ...list]);
      return copy(created);
    },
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
    // 아티스트 쪽 예시와 행사 관계자 쪽 예시는 따로 둠. 그 섭외 건이 있는 쪽에서 처리
    async cancel(offerId) {
      const org = findOrganizerOffer(offerId);
      return org ? closeOrganizer(org, 'CANCELLED', 'EVENT_PARTNER') : close(offerId, 'CANCELLED', 'ARTIST');
    },
    async reject(offerId) {
      const org = findOrganizerOffer(offerId);
      return org ? closeOrganizer(org, 'REJECTED', 'ARTIST') : close(offerId, 'REJECTED', 'EVENT_PARTNER');
    },
  };
}

// mode: 'server' | 'demo'
export function createOffersApi({
  mode = 'demo',
  fetchImpl = (...args) => fetch(...args),
  authHeader = () => ({}),
  timeoutMs = REQUEST_TIMEOUT_MS,
} = {}) {
  return mode === 'server' ? createServerApi({ fetchImpl, authHeader, timeoutMs }) : createDemoOffersApi();
}

// 화면이 함께 쓰는 창구 하나 (체험 모드에서 행사 상세와 마이페이지가 같은 예시를 봄)
export const offersApi = createOffersApi({ mode: AUTH_API_MODE, authHeader: () => tokenStore.authHeader() });

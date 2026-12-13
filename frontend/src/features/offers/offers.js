// 지원·섭외 요청 (계약 docs/api/22_offers.md, NSU-265)
// 지원: 아티스트 → 행사. 섭외 요청: 행사 관계자 → 아티스트. 둘을 합쳐 '섭외 건'이라 부르고 initiator로 가른다.
// 화면 없이 값만 다루는 순수 함수 (실행 테스트: node --test src/features/offers/offers.test.js)
import { ERROR_MESSAGES as AUTH_ERROR_MESSAGES, errorMessageOf, formatWait } from '../auth/api/auth-api.js';
import { shortRegion } from '../event-search/event-search.js';
import { feeText, savedArtistCard } from '../my-page/saved-artists.js';

export const FEE_MAX = 1_000_000_000; // 출연료 상한(원, 계약 §2.1)
export const MESSAGE_MAX = 1000; // 메시지 상한(코드포인트, 계약 §2.3)

const INITIATORS = ['ARTIST', 'EVENT_PARTNER'];
const isText = (v) => typeof v === 'string' && v !== '';
const isTextOrNull = (v) => v === null || typeof v === 'string';

// 행사 요약 (아티스트 목록에만 옴, §3.2). venue·details가 null이면 줄인 요약
function toEventSummary(e) {
  if (!e || typeof e !== 'object') return null;
  if (!isText(e.id) || !isText(e.name) || !isText(e.startDate) || !isText(e.startTime)) return null;
  return {
    id: e.id,
    name: e.name,
    status: e.status,
    visibility: e.visibility,
    startDate: e.startDate,
    startTime: e.startTime,
    endDate: isText(e.endDate) ? e.endDate : e.startDate,
    endTime: isText(e.endTime) ? e.endTime : '',
    performanceMinutes: Number.isSafeInteger(e.performanceMinutes) ? e.performanceMinutes : null,
    regionCode: typeof e.regionCode === 'string' ? e.regionCode : '',
    venue: typeof e.venue === 'string' ? e.venue : null,
  };
}

// 응답의 섭외 건 하나 → 화면 값. 모양이 틀리면 null
export function toOffer(data) {
  if (!data || typeof data !== 'object') return null;
  const { id, eventId, artistId, initiator, status, fee, message, createdAt, closedAt } = data;
  if (!isText(id) || !isText(eventId) || !isText(artistId) || !INITIATORS.includes(initiator)) return null;
  if (!isText(status) || !Number.isSafeInteger(fee) || fee < 0 || !isTextOrNull(message) || !isText(createdAt)) return null;
  if (!isTextOrNull(closedAt ?? null)) return null;
  const event = data.event === undefined ? null : toEventSummary(data.event);
  if (data.event !== undefined && !event) return null;
  // 행사의 섭외 건 목록(등록자, §3.1)에만 오는 아티스트 카드(18 §2.2)와 Trust Profile
  const artist = data.artist && typeof data.artist === 'object' ? data.artist : null;
  if (data.artist !== undefined && !artist) return null;
  const trustProfile = data.trustProfile && typeof data.trustProfile === 'object' ? data.trustProfile : null;
  return {
    id,
    eventId,
    artistId,
    initiator,
    status,
    fee,
    message,
    createdAt,
    closedAt: closedAt ?? null,
    isEventUpdated: data.isEventUpdated === true,
    event,
    artist,
    trustProfile,
  };
}

// 목록 한 쪽 → { items, totalPages }. 모양이 틀리면 null (틀린 항목이 하나라도 있으면 쪽 전체를 믿지 않음)
export function toOfferPage(data) {
  if (!data || !Array.isArray(data.items) || !Number.isSafeInteger(data.totalPages) || data.totalPages < 0) return null;
  const items = data.items.map(toOffer);
  if (items.some((item) => !item)) return null;
  return { items, totalPages: data.totalPages };
}

// 보는 쪽(viewer: 'ARTIST' | 'EVENT_PARTNER')에서 본 상태 이름과 배지 색
//   받은 것: 내가 거절하면 '거절함', 상대가 취소하면 '취소됨'
//   보낸 것: 상대가 거절하면 '거절됨', 내가 취소하면 '취소함'
// 모르는 상태는 '알 수 없음' (계약 §2.4, 수락이 생기면 값이 더해짐)
export function statusOf(offer, viewer = 'ARTIST') {
  const mine = offer.initiator === viewer;
  if (offer.status === 'SENT') return { label: '진행 중', tone: 'sent' };
  if (offer.status === 'REJECTED') return mine ? { label: '거절됨', tone: 'rejected' } : { label: '거절함', tone: 'closed' };
  if (offer.status === 'CANCELLED') return mine ? { label: '취소함', tone: 'closed' } : { label: '취소됨', tone: 'closed' };
  return { label: '알 수 없음', tone: 'closed' };
}

const WEEKDAYS = ['일', '월', '화', '수', '목', '금', '토'];
// 'YYYY-MM-DD' → '12월 26일(토)'
export function dayText(date) {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(date ?? '');
  if (!m) return '';
  const day = new Date(Date.UTC(Number(m[1]), Number(m[2]) - 1, Number(m[3]))).getUTCDay();
  return `${Number(m[2])}월 ${Number(m[3])}일(${WEEKDAYS[day]})`;
}

// 시각(ISO, 오프셋 포함) → 서울 시각 '12월 12일 16:25'. 읽을 수 없으면 ''
export function momentText(iso) {
  const time = Date.parse(iso ?? '');
  if (!Number.isFinite(time)) return '';
  const seoul = new Date(time + 9 * 3600 * 1000);
  const hh = String(seoul.getUTCHours()).padStart(2, '0');
  const mm = String(seoul.getUTCMinutes()).padStart(2, '0');
  return `${seoul.getUTCMonth() + 1}월 ${seoul.getUTCDate()}일 ${hh}:${mm}`;
}

// 출연료(원) → '45만 원', '12,500원'
export const wonText = (fee) => feeText(fee, fee);

// 행사 요약 줄 두 개. 다음 날 끝나는 행사는 '18:00~다음 날 02:00'
//   when: '12월 26일(토) 18:00~21:00, 그중 40분 공연'
//   place: '서울 강남구, 강남구 야외무대' (줄인 요약이면 지역만)
export function eventLines(event) {
  const overnight = event.endDate && event.endDate !== event.startDate;
  const range = `${event.startTime}~${overnight ? '다음 날 ' : ''}${event.endTime}`;
  const minutes = event.performanceMinutes ? `, 그중 ${event.performanceMinutes}분 공연` : '';
  const region = shortRegion({ regionCode: event.regionCode });
  return {
    when: `${dayText(event.startDate)} ${range}${minutes}`,
    place: [region, event.venue].filter(Boolean).join(', '),
    hidden: event.venue === null,
  };
}

// 섭외 건 → 카드 값 (마이페이지 섭외 요청 탭)
export function offerCard(offer) {
  const received = offer.initiator === 'EVENT_PARTNER';
  const status = statusOf(offer);
  const at = momentText(offer.status === 'SENT' ? offer.createdAt : (offer.closedAt ?? offer.createdAt));
  const verb = offer.status === 'SENT' ? (received ? '받음' : '보냄') : status.label;
  return {
    id: offer.id,
    status,
    when: at ? `${at} ${verb}` : verb,
    title: offer.event?.name ?? '행사',
    lines: offer.event ? eventLines(offer.event) : null,
    feeLabel: received ? '제안한 출연료' : '내가 적은 출연료',
    fee: wonText(offer.fee),
    message: offer.message,
    changed: offer.isEventUpdated && offer.status === 'SENT',
    // 진행 중일 때만: 받은 요청은 거절, 내 지원은 취소 (§4)
    action: offer.status !== 'SENT' ? null : received ? 'reject' : 'cancel',
    // 줄인 요약(끝난 비공개 행사)은 상세가 404일 수 있어 [행사 보기]를 두지 않음
    canOpenEvent: Boolean(offer.event) && !(offer.event.venue === null && offer.event.visibility === 'PRIVATE'),
  };
}

// 행사 상세 [지원하기] 칸의 상태: 이 행사와 주고받은 섭외 건(서버 순서: 최근이 먼저)에서 고름
//   offered: 받은 섭외 요청이 진행 중 (지원하면 409 OFFER_ALREADY_EXISTS라 버튼 대신 요청을 보여 줌, §3.2)
//   applied: 내 지원이 진행 중
//   rejected: 가장 최근 내 지원이 거절됨 (같은 방향으로 다시 보낼 수 없음, §4)
//   none: 지원할 수 있음
export function applyStateOf(offers) {
  const offered = offers.find((o) => o.initiator === 'EVENT_PARTNER' && o.status === 'SENT');
  if (offered) return { kind: 'offered', offer: offered };
  const applied = offers.find((o) => o.initiator === 'ARTIST' && o.status === 'SENT');
  if (applied) return { kind: 'applied', offer: applied };
  const rejected = offers.find((o) => o.initiator === 'ARTIST' && o.status === 'REJECTED');
  if (rejected) return { kind: 'rejected', offer: rejected };
  return { kind: 'none', offer: null };
}

// 출연료 입력 → 원(정수). 쉼표·공백은 무시. 비었거나 숫자가 아니거나 범위 밖이면 null
export function parseFee(input) {
  const digits = String(input ?? '').replace(/[,\s]/g, '');
  if (!/^\d{1,10}$/.test(digits)) return null;
  const fee = Number(digits);
  return fee <= FEE_MAX ? fee : null;
}
// 입력 칸에 보일 모양: '500000' → '500,000'
// 숫자(와 쉼표·공백)만 있을 때만 쉼표를 다시 넣는다. 자리를 자르지 않아 상한을 넘는 값도 그대로 보이고 parseFee가 거른다
// 소수·음수·글자가 섞인 입력('40.9', '-5', '5만')은 바꾸지 않고 그대로 둔다 (다른 금액으로 바뀌어 보내지지 않게)
export const feeInputText = (input) => {
  const raw = String(input ?? '');
  if (!/^[\d,\s]*$/.test(raw)) return raw;
  const digits = raw.replace(/\D/g, '').replace(/^0+(?=\d)/, '');
  return digits.replace(/\B(?=(\d{3})+(?!\d))/g, ',');
};

// 메시지 정리: 줄바꿈을 LF로, 앞뒤 공백 제거, 비면 null (계약 §2.3. 최종 검사는 서버)
export function cleanMessage(text) {
  const trimmed = String(text ?? '').replace(/\r\n?/g, '\n').trim();
  return trimmed ? trimmed : null;
}
// 글자 수(코드포인트)
export const messageLength = (text) => [...String(text ?? '').replace(/\r\n?/g, '\n').trim()].length;

// ── 행사 관계자 쪽 (NSU-265 PR 2) ──

// 행사의 섭외 건 → 카드 값 (마이페이지 내 행사 카드 안의 목록, §3.1)
//   받은 지원(initiator ARTIST): 진행 중이면 [거절]. 보낸 섭외 요청: 진행 중이면 [요청 취소]
export function organizerCard(offer) {
  const received = offer.initiator === 'ARTIST';
  const status = statusOf(offer, 'EVENT_PARTNER');
  const at = momentText(offer.status === 'SENT' ? offer.createdAt : (offer.closedAt ?? offer.createdAt));
  const verb = offer.status === 'SENT' ? (received ? '받음' : '보냄') : status.label;
  const artist = savedArtistCard({ artistId: offer.artistId, artist: artistOf(offer.artist), trustProfile: offer.trustProfile });
  return {
    id: offer.id,
    artistId: offer.artistId,
    status,
    when: at ? `${at} ${verb}` : verb,
    artist,
    feeLabel: received ? '아티스트가 적은 출연료' : '제안한 출연료',
    fee: wonText(offer.fee),
    message: offer.message,
    action: offer.status !== 'SENT' ? null : received ? 'reject' : 'cancel',
  };
}
const EMPTY_ARTIST = { name: null, profileImageUrl: null, artistTypes: [], genres: [], regionCodes: [], feeMin: null, feeMax: null };
// 아티스트 카드의 빈 칸을 채움 (목록 칸이 빠지거나 배열이 아니어도 카드가 깨지지 않게)
function artistOf(value) {
  const a = { ...EMPTY_ARTIST, ...(value ?? {}) };
  const list = (v) => (Array.isArray(v) ? v.filter((x) => typeof x === 'string') : []);
  const won = (v) => (Number.isSafeInteger(v) ? v : null);
  return {
    name: typeof a.name === 'string' ? a.name : null,
    profileImageUrl: typeof a.profileImageUrl === 'string' ? a.profileImageUrl : null,
    artistTypes: list(a.artistTypes),
    genres: list(a.genres),
    regionCodes: list(a.regionCodes),
    feeMin: won(a.feeMin),
    feeMax: won(a.feeMax),
  };
}

// 섭외 요청을 보낼 수 있는 내 행사: 취소하지 않았고 시작 전인 행사, 가까운 날짜가 먼저 (§2.2·§5)
// events: 내 행사(events-api 모양: id, name, status, date, startTime, endTime, endDate, regionCode)
// checkStart: 시작 여부를 볼지 (체험 행사는 지난 날짜의 예시일 수 있어 보지 않음. 최종 판정은 서버)
export function sendableEvents(events, { now = Date.now(), checkStart = true } = {}) {
  return (events ?? [])
    .filter((e) => e && e.status !== 'CANCELLED' && !(checkStart && hasStarted(e, now)))
    .sort((a, b) => `${a.date}T${a.startTime}`.localeCompare(`${b.date}T${b.startTime}`));
}

// 행사 고르기 한 줄: '12월 26일(토) 18:00~21:00, 서울 강남구'
export function eventOptionText(event) {
  const overnight = event.endDate && event.endDate !== event.date;
  const range = `${event.startTime}~${overnight ? '다음 날 ' : ''}${event.endTime}`;
  const region = shortRegion({ regionCode: event.regionCode, region: event.region });
  return [`${dayText(event.date)} ${range}`, region].filter(Boolean).join(', ');
}

// 성공한 보내기·취소·거절을 목록에 바로 반영 (다시 읽기에 실패해도 끝난 섭외 건이 진행 중으로 남지 않게)
//   { type: 'created', offer }: 맨 앞에 더함 (서버 순서도 최근이 먼저)
//   { type: 'closed', offerId, status, at }: 그 섭외 건을 CANCELLED·REJECTED로
export function applyResult(items, change) {
  if (change?.type === 'created' && change.offer) return [change.offer, ...items.filter((o) => o.id !== change.offer.id)];
  if (change?.type === 'closed') {
    return items.map((o) => (o.id === change.offerId && o.status === 'SENT' ? { ...o, status: change.status, closedAt: change.at } : o));
  }
  return items;
}

// 행사가 시작했는지 (행사 시간대는 서울, 계약 §3.2). 읽을 수 없으면 false
export function hasStarted(event, now = Date.now()) {
  const date = event?.date ?? event?.startDate;
  if (!/^\d{4}-\d{2}-\d{2}$/.test(date ?? '') || !/^\d{2}:\d{2}$/.test(event?.startTime ?? '')) return false;
  return Date.parse(`${date}T${event.startTime}:00+09:00`) <= now;
}

// 실패 → 안내 { message, action }
//   action: 'identity'(본인확인 화면으로) · 'profile'(프로필 화면으로) · 'reload'(상태를 다시 읽음) · 'keep'
const MESSAGES = {
  ...AUTH_ERROR_MESSAGES,
  AUTHENTICATION_REQUIRED: '로그인 시간이 지났어요. 다시 로그인해 주세요.',
  ACCESS_DENIED: '이 계정으로는 지금 할 수 없어요.',
  DEMO_WRITE_NOT_ALLOWED: '시연 서버에서는 팀 계정만 지원하거나 섭외 요청을 다룰 수 있어요.',
  IDENTITY_VERIFICATION_REQUIRED: '실명 본인확인을 마친 아티스트만 지원할 수 있어요.',
  PROFILE_REQUIRED: '아티스트 프로필을 먼저 만들어 주세요.',
  VALIDATION_ERROR: '출연료와 메시지를 다시 확인해 주세요.',
  INVALID_EVENT_ID: '행사를 찾을 수 없어요.',
  INVALID_OFFER_ID: '요청을 찾을 수 없어요. 목록을 다시 불러왔어요.',
  EVENT_NOT_FOUND: '행사를 찾을 수 없어요. 삭제됐거나 볼 수 없는 행사예요.',
  EVENT_CANCELLED: '취소된 행사라 지원할 수 없어요.',
  EVENT_ALREADY_STARTED: '이미 시작한 행사라 지원할 수 없어요.',
  // 섭외 요청 대상이 없거나 정지·탈퇴함 (§5). 서버가 확실히 거절한 실패라 다시 읽지 않음
  ARTIST_NOT_FOUND: '지금은 볼 수 없는 아티스트예요.',
  OFFER_ALREADY_EXISTS: '이 행사와 진행 중인 지원이나 섭외 요청이 있어요. 상태를 다시 불러왔어요.',
  OFFER_REJECTED: '행사 관계자가 거절한 지원은 다시 보낼 수 없어요.',
  OFFER_NOT_FOUND: '이미 사라진 요청이에요. 목록을 다시 불러왔어요.',
  OFFER_ALREADY_CLOSED: '이미 취소되었거나 거절된 요청이에요. 목록을 다시 불러왔어요.',
  OFFER_BUSY: '다른 변경을 처리하는 중이에요. 잠시 뒤 다시 시도해 주세요.',
  TOO_MANY_REQUESTS: '요청이 너무 많아요. 잠시 뒤 다시 시도해 주세요.',
};
const ACTIONS = {
  IDENTITY_VERIFICATION_REQUIRED: 'identity',
  PROFILE_REQUIRED: 'profile',
  OFFER_ALREADY_EXISTS: 'reload',
  OFFER_REJECTED: 'reload',
  OFFER_NOT_FOUND: 'reload',
  OFFER_ALREADY_CLOSED: 'reload',
  INVALID_OFFER_ID: 'reload',
};
// 응답을 받은 실패: 서버가 바꾸지 않았음. 그 밖(응답을 못 받음, 시간 초과 TIMEOUT, 5xx)은 바뀌었는지 몰라 상태를 다시 읽음 (§6)
const ANSWERED = new Set(Object.keys(MESSAGES));

// 행사 관계자가 보낼 때 뜻이 달라지는 안내 (§5)
const ORGANIZER_MESSAGES = {
  ACCESS_DENIED: '이 계정으로는 이 행사의 섭외 요청을 다룰 수 없어요.',
  EVENT_NOT_FOUND: '행사를 찾을 수 없어요. 삭제됐는지 내 행사에서 확인해 주세요.',
  EVENT_CANCELLED: '취소된 행사로는 섭외 요청을 보낼 수 없어요.',
  EVENT_ALREADY_STARTED: '이미 시작한 행사로는 섭외 요청을 보낼 수 없어요.',
  ARTIST_NOT_FOUND: '지금은 볼 수 없는 아티스트라 섭외 요청을 보낼 수 없어요.',
  OFFER_ALREADY_EXISTS: '이 행사로 이미 진행 중인 요청이 있어요. 이 아티스트와 이 행사 사이에 진행 중인 지원이나 섭외 요청이 있어요. 마이페이지 내 행사에서 확인해 주세요.',
  OFFER_REJECTED: '다시 보낼 수 없는 요청이에요. 이 아티스트가 이 행사 요청을 거절했어요. 다른 행사로는 보낼 수 있어요.',
  VALIDATION_ERROR: '출연료와 메시지를 다시 확인해 주세요.',
};
const UNKNOWN_SEND = '보냈는지 확인하지 못했어요. 다시 보내기 전에 마이페이지 내 행사에서 보냈는지 먼저 확인해 주세요.';
// 보낸 뒤 화면의 [요청 취소] 실패 (이 화면은 목록을 다시 읽지 않으므로 '다시 불러왔어요'라고 하지 않음)
const CANCEL_SENT_MESSAGES = {
  OFFER_ALREADY_CLOSED: '이미 끝난 요청이라 취소할 수 없어요. 아티스트가 먼저 거절했을 수 있어요. 마이페이지 내 행사에서 확인해 주세요.',
  OFFER_NOT_FOUND: '이미 사라진 요청이에요. 마이페이지 내 행사에서 확인해 주세요.',
  INVALID_OFFER_ID: '요청을 찾을 수 없어요. 마이페이지 내 행사에서 확인해 주세요.',
};
const UNKNOWN_CANCEL = '취소됐는지 확인하지 못했어요. 마이페이지 내 행사에서 확인해 주세요.';

// side: 'artist'(기본) | 'organizer'
// kind(행사 관계자): 'send'(섭외 요청 보내기) · 'close'(내 행사 목록의 거절·취소, 목록을 다시 읽음) · 'cancelSent'(보낸 뒤 화면의 [요청 취소])
//   cancelSent의 action 'closed'는 이미 끝난 요청이라 [요청 취소]를 거둬야 한다는 뜻
export function offerErrorOf(error = {}, side = 'artist', kind = 'send') {
  const result = artistOfferErrorOf(error);
  if (side !== 'organizer') return result;
  const known = ACTIONS[error.code];
  if (kind === 'cancelSent') {
    if (CANCEL_SENT_MESSAGES[error.code]) return { action: 'closed', message: CANCEL_SENT_MESSAGES[error.code] };
    if (result.action === 'reload') return { action: 'keep', message: UNKNOWN_CANCEL };
  }
  if (kind === 'send' && result.action === 'reload' && !known) return { action: 'reload', message: UNKNOWN_SEND };
  if (kind === 'close') return result;
  const message = ORGANIZER_MESSAGES[error.code];
  return message ? { ...result, message } : result;
}

function artistOfferErrorOf({ code, status = 0, retryAfterSeconds = null } = {}) {
  if (code === 'TOO_MANY_REQUESTS' && retryAfterSeconds) {
    return { action: 'keep', message: `요청이 너무 많아요. ${formatWait(retryAfterSeconds)} 뒤에 다시 시도해 주세요.` };
  }
  if (code === 'OFFER_BUSY') return { action: 'keep', message: MESSAGES.OFFER_BUSY };
  if (code && ANSWERED.has(code) && status < 500 && code !== 'NETWORK_ERROR') {
    return { action: ACTIONS[code] ?? 'keep', message: errorMessageOf(MESSAGES, code, status) };
  }
  return { action: 'reload', message: '처리됐는지 확인하지 못해 상태를 다시 불러왔어요. 결과를 확인해 주세요.' };
}

// 목록 읽기 실패 안내
export function listErrorOf({ code, status = 0 } = {}) {
  if (code === 'AUTHENTICATION_REQUIRED') return MESSAGES.AUTHENTICATION_REQUIRED;
  if (code === 'ACCESS_DENIED') return '아티스트 계정으로 로그인해야 볼 수 있어요.';
  return status >= 500 || code === 'NETWORK_ERROR' || code === 'SERVER_BUSY'
    ? '목록을 불러오지 못했어요. 잠시 뒤 다시 시도해 주세요.'
    : '목록을 불러오지 못했어요. 다시 불러와 주세요.';
}

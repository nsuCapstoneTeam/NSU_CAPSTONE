// 지원·섭외 요청 규칙 테스트 (실행: node --test src/features/offers/offers.test.js)
import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import {
  applyResult,
  applyStateOf,
  cleanMessage,
  dayText,
  eventOptionText,
  eventLines,
  feeInputText,
  hasStarted,
  messageLength,
  momentText,
  offerCard,
  offerErrorOf,
  organizerCard,
  parseFee,
  sendableEvents,
  statusOf,
  toOffer,
  toOfferPage,
} from './offers.js';

const EVENT = {
  id: 'e1',
  name: '2026 가을 축제 1일차 밴드 공연',
  status: 'OPEN',
  visibility: 'PRIVATE',
  startDate: '2026-12-26',
  startTime: '18:00',
  endDate: '2026-12-26',
  endTime: '21:00',
  performanceMinutes: 40,
  regionCode: '11680',
  venue: '강남구 야외무대',
  details: null,
};
const raw = (fields = {}) => ({
  id: 'o1',
  eventId: 'e1',
  artistId: 'a1',
  initiator: 'EVENT_PARTNER',
  status: 'SENT',
  fee: 450000,
  message: null,
  createdAt: '2026-12-12T16:25:40+09:00',
  closedAt: null,
  isEventUpdated: false,
  event: EVENT,
  ...fields,
});

describe('응답 모양', () => {
  it('계약 예시 항목을 읽는다', () => {
    const offer = toOffer(raw());
    assert.equal(offer.fee, 450000);
    assert.equal(offer.event.venue, '강남구 야외무대');
  });
  it('행사 요약이 없는 응답(보내기 201)도 읽는다', () => {
    const noEvent = raw();
    delete noEvent.event;
    assert.equal(toOffer(noEvent).event, null);
  });
  it('필수 값이 틀리면 null, 쪽에 틀린 항목이 하나라도 있으면 쪽 전체가 null', () => {
    assert.equal(toOffer(raw({ fee: 40.9 })), null);
    assert.equal(toOffer(raw({ initiator: 'artist' })), null);
    assert.equal(toOffer(raw({ event: { id: 'e1' } })), null);
    assert.equal(toOfferPage({ items: [raw(), raw({ id: '' })], totalPages: 1 }), null);
    assert.equal(toOfferPage({ items: [raw()], totalPages: 1 }).items.length, 1);
  });
});

describe('상태 이름', () => {
  it('받은 요청과 내 지원에서 거절·취소를 다르게 부른다', () => {
    assert.equal(statusOf(toOffer(raw({ status: 'REJECTED' }))).label, '거절함');
    assert.equal(statusOf(toOffer(raw({ initiator: 'ARTIST', status: 'REJECTED' }))).label, '거절됨');
    assert.equal(statusOf(toOffer(raw({ status: 'CANCELLED' }))).label, '취소됨');
    assert.equal(statusOf(toOffer(raw({ initiator: 'ARTIST', status: 'CANCELLED' }))).label, '취소함');
    assert.equal(statusOf(toOffer(raw({ status: 'ACCEPTED' }))).label, '알 수 없음');
  });
});

describe('문구', () => {
  it('날짜와 서울 시각', () => {
    assert.equal(dayText('2026-12-26'), '12월 26일(토)');
    assert.equal(momentText('2026-12-12T07:25:40Z'), '12월 12일 16:25');
    assert.equal(momentText('nope'), '');
  });
  it('행사 요약 두 줄과 줄인 요약', () => {
    assert.deepEqual(eventLines(toOffer(raw()).event), {
      when: '12월 26일(토) 18:00~21:00, 그중 40분 공연',
      place: '서울 강남구, 강남구 야외무대',
      hidden: false,
    });
    const reduced = eventLines(toOffer(raw({ event: { ...EVENT, venue: null } })).event);
    assert.equal(reduced.place, '서울 강남구');
    assert.equal(reduced.hidden, true);
    const overnight = eventLines(toOffer(raw({ event: { ...EVENT, endDate: '2026-12-27', endTime: '02:00' } })).event);
    assert.match(overnight.when, /18:00~다음 날 02:00/);
  });
  it('카드: 진행 중인 받은 요청은 거절, 내 지원은 취소, 끝난 건은 버튼 없음', () => {
    const received = offerCard(toOffer(raw({ isEventUpdated: true })));
    assert.equal(received.action, 'reject');
    assert.equal(received.when, '12월 12일 16:25 받음');
    assert.equal(received.fee, '45만 원');
    assert.equal(received.changed, true);
    assert.equal(offerCard(toOffer(raw({ initiator: 'ARTIST' }))).action, 'cancel');
    const closed = offerCard(toOffer(raw({ status: 'REJECTED', closedAt: '2026-12-13T10:02:00+09:00', isEventUpdated: true })));
    assert.equal(closed.action, null);
    assert.equal(closed.when, '12월 13일 10:02 거절함');
    assert.equal(closed.changed, false);
  });
  it('끝난 비공개 행사의 줄인 요약에는 [행사 보기]를 두지 않는다', () => {
    assert.equal(offerCard(toOffer(raw({ status: 'REJECTED', event: { ...EVENT, venue: null } }))).canOpenEvent, false);
    assert.equal(offerCard(toOffer(raw())).canOpenEvent, true);
  });
  it('한 줄에 가운뎃점이 없다 (DESIGN.md)', () => {
    const card = offerCard(toOffer(raw()));
    for (const text of [card.when, card.lines.when, card.lines.place]) assert.ok((text.match(/·/g) ?? []).length <= 1, text);
  });
});

describe('행사 상세 [지원하기] 칸 상태', () => {
  const o = (fields) => toOffer(raw(fields));
  it('받은 요청이 진행 중이면 그것을 먼저', () => {
    assert.equal(applyStateOf([o({ id: 'x', initiator: 'ARTIST', status: 'CANCELLED' }), o({})]).kind, 'offered');
  });
  it('내 지원이 진행 중, 거절됨, 없음', () => {
    assert.equal(applyStateOf([o({ initiator: 'ARTIST' })]).kind, 'applied');
    assert.equal(applyStateOf([o({ initiator: 'ARTIST', status: 'REJECTED' })]).kind, 'rejected');
    assert.equal(applyStateOf([o({ initiator: 'ARTIST', status: 'CANCELLED' })]).kind, 'none');
    assert.equal(applyStateOf([o({ status: 'REJECTED' })]).kind, 'none', '내가 거절한 요청은 지원을 막지 않음');
    assert.equal(applyStateOf([]).kind, 'none');
  });
});

describe('성공한 요청을 목록에 바로 반영', () => {
  const o = (fields) => toOffer(raw(fields));
  it('취소·거절은 그 섭외 건만 끝난 상태로 바꾼다', () => {
    const items = [o({ id: 'a', initiator: 'ARTIST' }), o({ id: 'b' })];
    const next = applyResult(items, { type: 'closed', offerId: 'a', status: 'CANCELLED', at: '2026-12-13T10:00:00Z' });
    assert.equal(next[0].status, 'CANCELLED');
    assert.equal(next[0].closedAt, '2026-12-13T10:00:00Z');
    assert.equal(next[1].status, 'SENT');
    assert.equal(applyStateOf(next).kind, 'offered');
  });
  it('이미 끝난 섭외 건은 바꾸지 않는다', () => {
    const items = [o({ id: 'a', status: 'REJECTED', closedAt: 'x' })];
    assert.deepEqual(applyResult(items, { type: 'closed', offerId: 'a', status: 'CANCELLED', at: 'y' }), items);
  });
  it('보낸 지원은 맨 앞에 더하고, 같은 ID는 한 번만', () => {
    const created = o({ id: 'n', initiator: 'ARTIST', event: undefined });
    const next = applyResult([o({ id: 'a', status: 'CANCELLED' })], { type: 'created', offer: created });
    assert.deepEqual(next.map((x) => x.id), ['n', 'a']);
    assert.equal(applyResult(next, { type: 'created', offer: created }).length, 2);
    assert.equal(applyStateOf(next).kind, 'applied');
  });
});

describe('입력', () => {
  it('출연료: 쉼표를 무시하고 0~10억', () => {
    assert.equal(parseFee('500,000'), 500000);
    assert.equal(parseFee('0'), 0);
    assert.equal(parseFee('1,000,000,000'), 1000000000);
    assert.equal(parseFee('1000000001'), null);
    assert.equal(parseFee(''), null);
    assert.equal(parseFee('40.9'), null);
    assert.equal(feeInputText('0500000'), '500,000');
    // 소수·음수·글자가 섞이면 바꾸지 않고 그대로 두어 parseFee가 거른다 (40.9가 409로 바뀌지 않게)
    for (const typed of ['40.9', '-5', '5만', '500,000원']) {
      assert.equal(feeInputText(typed), typed);
      assert.equal(parseFee(feeInputText(typed)), null, typed);
    }
    // 상한을 넘는 값은 자르지 않고 그대로 보여 주고, parseFee가 거른다
    assert.equal(feeInputText('10000000000'), '10,000,000,000');
    assert.equal(parseFee(feeInputText('10000000000')), null);
    assert.equal(feeInputText('123456789012345678901'), '123,456,789,012,345,678,901');
  });
  it('메시지: CRLF를 LF로, 앞뒤 공백 제거, 비면 null, 글자 수는 코드포인트', () => {
    assert.equal(cleanMessage('  가\r\n나  '), '가\n나');
    assert.equal(cleanMessage('   '), null);
    assert.equal(messageLength('😀가'), 2);
  });
  it('행사 시작 판정은 서울 시각', () => {
    const event = { date: '2026-12-26', startTime: '18:00' };
    assert.equal(hasStarted(event, Date.parse('2026-12-26T08:59:00Z')), false);
    assert.equal(hasStarted(event, Date.parse('2026-12-26T09:00:00Z')), true);
    assert.equal(hasStarted({ date: '', startTime: '' }), false);
  });
});

describe('오류 안내', () => {
  it('본인확인·프로필은 그 화면으로, 겹침·거절은 다시 읽기', () => {
    assert.equal(offerErrorOf({ code: 'IDENTITY_VERIFICATION_REQUIRED', status: 403 }).action, 'identity');
    assert.equal(offerErrorOf({ code: 'PROFILE_REQUIRED', status: 403 }).action, 'profile');
    assert.equal(offerErrorOf({ code: 'OFFER_ALREADY_EXISTS', status: 409 }).action, 'reload');
    assert.equal(offerErrorOf({ code: 'OFFER_ALREADY_CLOSED', status: 409 }).action, 'reload');
  });
  it('응답을 못 받았거나 5xx면 다시 읽고, OFFER_BUSY와 429는 안내만', () => {
    assert.equal(offerErrorOf({ code: 'NETWORK_ERROR' }).action, 'reload');
    assert.equal(offerErrorOf({ code: 'INTERNAL_SERVER_ERROR', status: 500 }).action, 'reload');
    assert.equal(offerErrorOf({ code: 'TIMEOUT' }).action, 'reload');
    assert.equal(offerErrorOf({ code: 'OFFER_BUSY', status: 503 }).action, 'keep');
    const limited = offerErrorOf({ code: 'TOO_MANY_REQUESTS', status: 429, retryAfterSeconds: 90 });
    assert.equal(limited.action, 'keep');
    assert.match(limited.message, /2분 뒤/);
  });
});

describe('행사 관계자 쪽', () => {
  it('상태 이름은 보는 쪽에 따라 다르다', () => {
    assert.equal(statusOf(toOffer(raw({ initiator: 'ARTIST', status: 'REJECTED' })), 'EVENT_PARTNER').label, '거절함');
    assert.equal(statusOf(toOffer(raw({ initiator: 'EVENT_PARTNER', status: 'REJECTED' })), 'EVENT_PARTNER').label, '거절됨');
    assert.equal(statusOf(toOffer(raw({ initiator: 'EVENT_PARTNER', status: 'CANCELLED' })), 'EVENT_PARTNER').label, '취소함');
  });
  it('행사의 섭외 건 카드: 받은 지원은 거절, 보낸 요청은 취소, 아티스트 카드 포함', () => {
    const artist = { name: '새벽기타', profileImageUrl: null, artistTypes: ['SOLO'], genres: ['POP'], regionCodes: ['11'], feeMin: 300000, feeMax: 800000 };
    const applied = organizerCard(toOffer(raw({ initiator: 'ARTIST', event: undefined, artist, trustProfile: {} })));
    assert.equal(applied.action, 'reject');
    assert.equal(applied.feeLabel, '아티스트가 적은 출연료');
    assert.equal(applied.artist.name, '새벽기타');
    assert.equal(applied.when, '12월 12일 16:25 받음');
    const sent = organizerCard(toOffer(raw({ initiator: 'EVENT_PARTNER', event: undefined, artist })));
    assert.equal(sent.action, 'cancel');
    assert.equal(sent.when, '12월 12일 16:25 보냄');
    const noProfile = organizerCard(toOffer(raw({ initiator: 'ARTIST', event: undefined })));
    assert.equal(noProfile.artist.noProfile, true);
  });
  it('보낼 수 있는 행사: 취소·시작한 행사를 빼고 가까운 날짜순', () => {
    const now = Date.parse('2026-12-13T12:00:00Z');
    const events = [
      { id: 'b', status: 'OPEN', date: '2026-12-30', startTime: '19:00' },
      { id: 'x', status: 'CANCELLED', date: '2026-12-20', startTime: '19:00' },
      { id: 'p', status: 'OPEN', date: '2026-12-01', startTime: '19:00' },
      { id: 'a', status: 'OPEN', date: '2026-12-26', startTime: '18:00' },
    ];
    assert.deepEqual(sendableEvents(events, { now }).map((e) => e.id), ['a', 'b']);
    assert.deepEqual(sendableEvents(events, { now, checkStart: false }).map((e) => e.id), ['p', 'a', 'b']);
  });
  it('행사 고르기 한 줄', () => {
    assert.equal(
      eventOptionText({ date: '2026-12-26', startTime: '18:00', endTime: '21:00', endDate: '2026-12-26', regionCode: '11680' }),
      '12월 26일(토) 18:00~21:00, 서울 강남구',
    );
  });
  it('보내기 실패 안내: 응답을 못 받으면 보냈는지 먼저 확인하라고 한다', () => {
    assert.match(offerErrorOf({ code: 'NETWORK_ERROR' }, 'organizer').message, /보냈는지 먼저 확인/);
    assert.equal(offerErrorOf({ code: 'NETWORK_ERROR' }, 'organizer').action, 'reload');
    assert.match(offerErrorOf({ code: 'OFFER_REJECTED', status: 409 }, 'organizer').message, /다른 행사로는 보낼 수 있어요/);
    assert.match(offerErrorOf({ code: 'EVENT_CANCELLED', status: 409 }, 'organizer').message, /섭외 요청을 보낼 수 없어요/);
    assert.match(offerErrorOf({ code: 'EVENT_CANCELLED', status: 409 }).message, /지원할 수 없어요/);
  });
  it('볼 수 없는 아티스트(404 ARTIST_NOT_FOUND)는 확정된 실패: 다시 읽지 않고 그 안내', () => {
    const result = offerErrorOf({ code: 'ARTIST_NOT_FOUND', status: 404 }, 'organizer');
    assert.equal(result.action, 'keep');
    assert.match(result.message, /볼 수 없는 아티스트라 섭외 요청을 보낼 수 없어요/);
  });
  it('보낸 뒤 [요청 취소] 실패: 이미 끝난 요청이면 closed, 응답을 못 받으면 keep. 다시 불러왔다고 하지 않음', () => {
    const closed = offerErrorOf({ code: 'OFFER_ALREADY_CLOSED', status: 409 }, 'organizer', 'cancelSent');
    assert.equal(closed.action, 'closed');
    assert.doesNotMatch(closed.message, /다시 불러왔어요/);
    assert.equal(offerErrorOf({ code: 'OFFER_NOT_FOUND', status: 404 }, 'organizer', 'cancelSent').action, 'closed');
    const unknown = offerErrorOf({ code: 'NETWORK_ERROR' }, 'organizer', 'cancelSent');
    assert.equal(unknown.action, 'keep');
    assert.match(unknown.message, /취소됐는지 확인하지 못했어요/);
  });
  it('내 행사 목록의 거절·취소 실패는 보냈는지가 아니라 처리됐는지를 안내하고 다시 읽음', () => {
    const result = offerErrorOf({ code: 'NETWORK_ERROR' }, 'organizer', 'close');
    assert.equal(result.action, 'reload');
    assert.doesNotMatch(result.message, /보냈는지/);
  });
});

describe('행사 관계자 쪽 카드의 빈 칸', () => {
  it('아티스트 카드에 목록 칸이 빠져도 깨지지 않는다 (추천 항목의 짧은 카드)', () => {
    const card = organizerCard(toOffer(raw({ initiator: 'EVENT_PARTNER', event: undefined, artist: { name: '블루아워', profileImageUrl: null } })));
    assert.equal(card.artist.name, '블루아워');
    assert.ok(Array.isArray(card.artist.meta));
  });
});

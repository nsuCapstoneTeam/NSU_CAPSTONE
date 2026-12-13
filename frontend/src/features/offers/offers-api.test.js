// 지원·섭외 요청 API 창구 테스트 (실행: node --test src/features/offers/offers-api.test.js)
import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import { createDemoOffersApi, createOffersApi } from './offers-api.js';

const item = (id, fields = {}) => ({
  id,
  eventId: 'e1',
  artistId: 'a1',
  initiator: 'ARTIST',
  status: 'SENT',
  fee: 500000,
  message: null,
  createdAt: '2026-12-12T16:20:05+09:00',
  closedAt: null,
  isEventUpdated: false,
  ...fields,
});
function fakeFetch(responses) {
  const calls = [];
  const fetchImpl = async (url, init) => {
    calls.push({ url, ...init });
    const next = responses.shift();
    return {
      ok: next.status < 400,
      status: next.status,
      headers: { get: (name) => next.headers?.[name.toLowerCase()] ?? null },
      text: async () => (next.body === undefined ? '' : JSON.stringify(next.body)),
    };
  };
  return { calls, api: createOffersApi({ mode: 'server', fetchImpl, authHeader: () => ({ Authorization: 'Bearer t' }) }) };
}

describe('서버 모드', () => {
  it('목록은 initiator 없이 totalPages까지 읽고, eventId를 붙인다', async () => {
    const { calls, api } = fakeFetch([
      { status: 200, body: { items: [item('o1')], page: 0, size: 100, totalElements: 2, totalPages: 2 } },
      { status: 200, body: { items: [item('o2')], page: 1, size: 100, totalElements: 2, totalPages: 2 } },
    ]);
    const list = await api.listMine({ eventId: 'e 1' });
    assert.deepEqual(list.map((o) => o.id), ['o1', 'o2']);
    assert.equal(calls[0].url, '/api/v1/me/offers?page=0&size=100&eventId=e+1');
    assert.equal(calls[1].url, '/api/v1/me/offers?page=1&size=100&eventId=e+1');
    assert.equal(calls[0].headers.Authorization, 'Bearer t');
  });
  it('빈 쪽에서 멈추고, 모양이 틀리면 INVALID_RESPONSE', async () => {
    const { calls, api } = fakeFetch([{ status: 200, body: { items: [], page: 0, size: 100, totalElements: 1, totalPages: 3 } }]);
    assert.deepEqual(await api.listMine(), []);
    assert.equal(calls.length, 1);
    const broken = fakeFetch([{ status: 200, body: { items: 'x' } }]).api;
    await assert.rejects(broken.listMine(), { code: 'INVALID_RESPONSE' });
  });
  it('지원은 정리한 메시지를 JSON으로 한 번만 보낸다', async () => {
    const { calls, api } = fakeFetch([{ status: 201, body: item('o9', { message: '가\n나' }) }]);
    const created = await api.apply('e1', { fee: 500000, message: '  가\r\n나 ' });
    assert.equal(created.id, 'o9');
    assert.equal(calls[0].method, 'POST');
    assert.equal(calls[0].url, '/api/v1/events/e1/applications');
    assert.deepEqual(JSON.parse(calls[0].body), { fee: 500000, message: '가\n나' });
    assert.equal(calls[0].headers['Content-Type'], 'application/json');
  });
  it('취소·거절은 본문 없는 PUT', async () => {
    const { calls, api } = fakeFetch([{ status: 204 }, { status: 204 }]);
    await api.cancel('o1');
    await api.reject('o2');
    assert.deepEqual(calls.map((c) => [c.method, c.url, c.body]), [
      ['PUT', '/api/v1/offers/o1/cancellation', undefined],
      ['PUT', '/api/v1/offers/o2/rejection', undefined],
    ]);
  });
  it('오류 코드, code 없는 400, 401, Retry-After, 연결 실패', async () => {
    const { api } = fakeFetch([
      { status: 409, body: { code: 'OFFER_ALREADY_EXISTS', message: '...' } },
      { status: 400, body: { title: 'Bad Request' } },
      { status: 401, body: {} },
      { status: 429, body: { code: 'TOO_MANY_REQUESTS' }, headers: { 'retry-after': '30' } },
    ]);
    await assert.rejects(api.apply('e1', { fee: 1, message: null }), { code: 'OFFER_ALREADY_EXISTS', status: 409 });
    await assert.rejects(api.apply('e1', { fee: 1, message: null }), { code: 'VALIDATION_ERROR' });
    await assert.rejects(api.cancel('o1'), { code: 'AUTHENTICATION_REQUIRED' });
    await assert.rejects(api.reject('o1'), { code: 'TOO_MANY_REQUESTS', retryAfterSeconds: 30 });
    const offline = createOffersApi({ mode: 'server', fetchImpl: async () => { throw new TypeError('x'); } });
    await assert.rejects(offline.listMine(), { code: 'NETWORK_ERROR' });
  });
});

describe('응답 시간 제한', () => {
  it('본문이 끝나지 않으면 기한에 TIMEOUT으로 끝나고 다시 보내지 않는다', async () => {
    let calls = 0;
    let signal;
    const fetchImpl = async (url, init) => {
      calls += 1;
      signal = init.signal;
      return { ok: true, status: 200, headers: { get: () => null }, text: () => new Promise(() => {}) };
    };
    const api = createOffersApi({ mode: 'server', fetchImpl, timeoutMs: 20 });
    await assert.rejects(api.apply('e1', { fee: 1, message: null }), { code: 'TIMEOUT' });
    assert.equal(calls, 1);
    assert.equal(signal.aborted, true);
  });
  it('signal로 끊긴 연결도 TIMEOUT', async () => {
    const fetchImpl = (url, init) =>
      new Promise((_, reject) => init.signal.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError'))));
    const api = createOffersApi({ mode: 'server', fetchImpl, timeoutMs: 20 });
    await assert.rejects(api.listMine(), { code: 'TIMEOUT' });
  });
});

describe('체험 모드', () => {
  const now = () => new Date('2026-12-13T01:00:00Z');
  it('예시 섭외 건 셋으로 시작하고, 받은 요청을 거절하면 목록에 반영된다', async () => {
    const api = createDemoOffersApi({ now });
    const list = await api.listMine();
    assert.equal(list.length, 3);
    const sent = list.find((o) => o.initiator === 'EVENT_PARTNER' && o.status === 'SENT');
    await api.reject(sent.id);
    await api.reject(sent.id);
    const after = (await api.listMine()).find((o) => o.id === sent.id);
    assert.equal(after.status, 'REJECTED');
    assert.equal(after.closedAt, '2026-12-13T10:00:00+09:00');
    await assert.rejects(api.cancel(sent.id), { code: 'ACCESS_DENIED' });
  });
  it('지원: 진행 중인 건이 있으면 409, 없으면 맨 앞에 생기고 취소할 수 있다', async () => {
    const api = createDemoOffersApi({ now });
    await assert.rejects(api.apply('demo-event-2', { fee: 1, message: null }), { code: 'OFFER_ALREADY_EXISTS' });
    const created = await api.apply('demo-event-1', { fee: 300000, message: ' 안녕하세요 ' });
    assert.equal(created.message, '안녕하세요');
    assert.equal((await api.listMine())[0].id, created.id);
    assert.equal((await api.listMine({ eventId: 'demo-event-1' })).length, 1);
    await api.cancel(created.id);
    await assert.rejects(api.reject(created.id), { code: 'ACCESS_DENIED' });
    // 취소한 방향은 다시 보낼 수 있다 (§4)
    assert.ok(await api.apply('demo-event-1', { fee: 300000, message: null }));
  });
});

describe('행사 관계자 쪽 (서버 모드)', () => {
  it('행사의 섭외 건 목록은 initiator 없이 totalPages까지 읽는다', async () => {
    const withArtist = (id) => item(id, { artist: { name: 'A', profileImageUrl: null, artistTypes: [], genres: [], regionCodes: [], feeMin: null, feeMax: null }, trustProfile: {} });
    const { calls, api } = fakeFetch([
      { status: 200, body: { items: [withArtist('o1')], page: 0, size: 100, totalElements: 2, totalPages: 2 } },
      { status: 200, body: { items: [withArtist('o2')], page: 1, size: 100, totalElements: 2, totalPages: 2 } },
    ]);
    const list = await api.listForEvent('e1');
    assert.deepEqual(list.map((o) => o.id), ['o1', 'o2']);
    assert.equal(list[0].artist.name, 'A');
    assert.equal(calls[0].url, '/api/v1/events/e1/offers?page=0&size=100');
  });
  it('섭외 요청은 artistId·출연료·정리한 메시지를 한 번만 보낸다', async () => {
    const { calls, api } = fakeFetch([{ status: 201, body: item('n1', { initiator: 'EVENT_PARTNER' }) }]);
    const created = await api.sendOffer('e1', { artistId: 'a1', fee: 450000, message: '  안녕하세요\r\n' });
    assert.equal(created.initiator, 'EVENT_PARTNER');
    assert.equal(calls[0].method, 'POST');
    assert.equal(calls[0].url, '/api/v1/events/e1/offers');
    assert.deepEqual(JSON.parse(calls[0].body), { artistId: 'a1', fee: 450000, message: '안녕하세요' });
  });
});

describe('행사 관계자 쪽 (체험 모드)', () => {
  const now = () => new Date('2026-12-13T01:00:00Z');
  it('행사마다 받은 지원 둘로 시작하고, 진행 중인 지원을 거절할 수 있다', async () => {
    const api = createDemoOffersApi({ now });
    const list = await api.listForEvent('my-1');
    assert.deepEqual(list.map((o) => [o.initiator, o.status]), [['ARTIST', 'SENT'], ['ARTIST', 'REJECTED']]);
    assert.ok(list[0].artist?.name);
    await api.reject(list[0].id);
    assert.equal((await api.listForEvent('my-1'))[0].status, 'REJECTED');
    await assert.rejects(api.cancel(list[1].id), { code: 'ACCESS_DENIED' });
  });
  it('섭외 요청: 진행 중인 건이 있으면 409, 없으면 맨 앞에 생기고 취소할 수 있다', async () => {
    const api = createDemoOffersApi({ now });
    const [applied] = await api.listForEvent('my-2');
    await assert.rejects(api.sendOffer('my-2', { artistId: applied.artistId, fee: 1, message: null }), { code: 'OFFER_ALREADY_EXISTS' });
    const artistId = '0192f3a4-0000-7000-8000-000000000001';
    const created = await api.sendOffer('my-2', { artistId, fee: 300000, message: ' 부탁드려요 ' });
    assert.equal(created.message, '부탁드려요');
    assert.equal((await api.listForEvent('my-2'))[0].id, created.id);
    await api.cancel(created.id);
    assert.equal((await api.listForEvent('my-2'))[0].status, 'CANCELLED');
    // 아티스트 쪽 예시와 섞이지 않음
    assert.equal((await api.listMine()).length, 3);
  });
});

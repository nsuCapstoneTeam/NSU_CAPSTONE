// 곡 저작권 등록 정보 API 테스트 (실행: node --test src/features/music-copyright/copyright-api.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { CopyrightApiError, createCopyrightApi, toMusicList } from './copyright-api.js';
import { DEMO_REGISTRY } from '../music-upload/demo-music-store.js';

const SONG = {
  musicId: '0192f3c8-5d6e-7f80-9a1b-2c3d4e5f6a7b',
  title: '봄비',
  rights: { basis: 'DECLARED', isRegistrationMatched: true, registrySource: 'DEMO', isSuspended: false },
  audioStatus: 'ACTIVE',
  createdAt: '2026-10-20T21:00:00+09:00',
};

class FakeForm {
  parts = [];
  append(name, value) {
    this.parts.push([name, value]);
  }
}

function fakeFetch(...responses) {
  const calls = [];
  const fetchImpl = async (url, init) => {
    calls.push({ url, ...init });
    const next = responses.shift();
    if (next instanceof Error) throw next;
    const { status = 200, body = null, headers = {} } = next;
    return {
      ok: status >= 200 && status < 300,
      status,
      headers: { get: (name) => headers[name.toLowerCase()] ?? null },
      text: async () => (body === null ? '' : JSON.stringify(body)),
    };
  };
  return { fetchImpl, calls };
}

const server = (...responses) => {
  const fake = fakeFetch(...responses);
  const api = createCopyrightApi({
    mode: 'server',
    fetchImpl: fake.fetchImpl,
    authHeader: () => ({ Authorization: 'Bearer t' }),
    FormDataImpl: FakeForm,
  });
  return { api, calls: fake.calls };
};

async function rejectsWith(promise, code) {
  await assert.rejects(promise, (error) => error instanceof CopyrightApiError && error.code === code);
}

describe('서버 모드', () => {
  it('내 곡 목록: GET /api/v1/me/music, 로그인 헤더', async () => {
    const { api, calls } = server({ body: { items: [SONG], deletedItems: [] } });
    const list = await api.listMine();
    assert.equal(calls[0].url, '/api/v1/me/music');
    assert.equal(calls[0].method, 'GET');
    assert.equal(calls[0].headers.Authorization, 'Bearer t');
    assert.equal(list.items[0].title, '봄비');
  });

  it('제출: PUT .../copyright-registration, multipart 파트 두 개, Content-Type을 직접 넣지 않는다', async () => {
    const { api, calls } = server({ body: SONG });
    const cert = { name: 'c.png', type: 'image/png', size: 10 };
    const song = await api.submit(SONG.musicId, { registrationNumber: ' DEMO-1 ', certificate: cert });
    assert.equal(calls[0].url, `/api/v1/me/music/${SONG.musicId}/copyright-registration`);
    assert.equal(calls[0].method, 'PUT');
    assert.equal(calls[0].headers['Content-Type'], undefined);
    assert.deepEqual(calls[0].body.parts, [
      ['registrationNumber', 'DEMO-1'],
      ['certificate', cert],
    ]);
    assert.equal(song.isRegistrationMatched, true);
    assert.equal(song.registrySource, 'DEMO');
  });

  it('곡 ID는 주소에 넣을 때 인코딩한다', async () => {
    const { api, calls } = server({ body: SONG });
    await api.submit('a/b', { registrationNumber: 'x', certificate: {} });
    assert.equal(calls[0].url, '/api/v1/me/music/a%2Fb/copyright-registration');
  });

  it('응답 없음·5xx는 다시 보내지 않는다', async () => {
    const a = server(new Error('down'));
    await rejectsWith(a.api.submit('m', { registrationNumber: 'x', certificate: {} }), 'NETWORK_ERROR');
    assert.equal(a.calls.length, 1);
    const b = server({ status: 503, body: { code: 'COPYRIGHT_REGISTRY_UNAVAILABLE' } });
    await rejectsWith(b.api.submit('m', { registrationNumber: 'x', certificate: {} }), 'COPYRIGHT_REGISTRY_UNAVAILABLE');
    assert.equal(b.calls.length, 1);
  });

  it('불일치 400, 429와 Retry-After, code 없는 413, 401', async () => {
    await rejectsWith(server({ status: 400, body: { code: 'COPYRIGHT_REGISTRATION_MISMATCH' } }).api.submit('m', {}), 'COPYRIGHT_REGISTRATION_MISMATCH');
    await assert.rejects(server({ status: 429, body: { code: 'TOO_MANY_REQUESTS' }, headers: { 'retry-after': '120' } }).api.submit('m', {}), (e) => e.retryAfterSeconds === 120);
    await rejectsWith(server({ status: 413, body: { type: 'about:blank', status: 413 } }).api.submit('m', {}), 'FILE_TOO_LARGE');
    await rejectsWith(server({ status: 413, body: { code: 'CERTIFICATE_TOO_LARGE' } }).api.submit('m', {}), 'CERTIFICATE_TOO_LARGE');
    await rejectsWith(server({ status: 401, body: null }).api.submit('m', {}), 'AUTHENTICATION_REQUIRED');
  });

  it('성공 응답의 모양이 다르면 INVALID_RESPONSE', async () => {
    await rejectsWith(server({ body: { items: 'x' } }).api.listMine(), 'INVALID_RESPONSE');
    await rejectsWith(server({ body: { title: 1 } }).api.submit('m', {}), 'INVALID_RESPONSE');
  });
});

describe('toMusicList', () => {
  it('모르는 registrySource, DEMO_SEED(신고 네 칸 null)인 곡도 받는다', () => {
    const seedSong = { ...SONG, musicId: 'b', isCover: null, isOwnComposition: null, hasThirdPartyRights: null, isCollectivelyManaged: null, rights: { basis: 'DEMO_SEED', isRegistrationMatched: true, registrySource: 'NEW_SOURCE', isSuspended: false } };
    const list = toMusicList({ items: [SONG, seedSong, { bad: true }], deletedItems: [{ musicId: 'x', title: 't' }, 'bad'] });
    assert.equal(list.items.length, 2);
    assert.equal(list.items[1].basis, 'DEMO_SEED');
    assert.equal(list.items[1].registrySource, 'NEW_SOURCE');
    assert.equal(list.deletedItems.length, 1);
  });
});

describe('체험 모드', () => {
  const demo = () => createCopyrightApi({ mode: 'demo', sleep: async () => {} });

  it('예시 등록번호를 제목이 같은 곡에 내면 일치, 다른 곡에 내면 불일치', async () => {
    const a = demo();
    const { items } = await a.listMine();
    const spring = items.find((s) => s.title === DEMO_REGISTRY.title);
    const other = items.find((s) => s.title !== DEMO_REGISTRY.title);
    await rejectsWith(a.submit(other.musicId, { registrationNumber: DEMO_REGISTRY.registrationNumber }), 'COPYRIGHT_REGISTRATION_MISMATCH');
    const matched = await a.submit(spring.musicId, { registrationNumber: ` ${DEMO_REGISTRY.registrationNumber} ` });
    assert.equal(matched.isRegistrationMatched, true);
    assert.equal(matched.registrySource, 'DEMO');
    await rejectsWith(a.submit(other.musicId, { registrationNumber: DEMO_REGISTRY.registrationNumber }), 'COPYRIGHT_REGISTRATION_ALREADY_USED');
    await rejectsWith(a.submit('nope', { registrationNumber: 'x' }), 'MUSIC_NOT_FOUND');
  });
});

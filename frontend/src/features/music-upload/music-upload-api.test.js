// 곡 업로드 API 창구 테스트 (실행: node --test src/features/music-upload/music-upload-api.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { MUSIC_PATH, MusicUploadApiError, createMusicUploadApi, toSong } from './music-upload-api.js';
import { EMPTY_FORM } from './music-upload-rules.js';

// 계약 04 §1.1 예시
const SONG = {
  musicId: '0192f3c8-5d6e-7f80-9a1b-2c3d4e5f6a7b',
  title: '봄비',
  isCover: false,
  isOwnComposition: true,
  hasThirdPartyRights: false,
  isCollectivelyManaged: false,
  rights: { basis: 'DECLARED', isRegistrationMatched: false, registrySource: null, isSuspended: false },
  audioStatus: 'PROCESSING',
  createdAt: '2026-10-20T21:00:00+09:00',
};
const FORM = {
  ...EMPTY_FORM,
  file: new File([new Uint8Array(10)], 'song.mp3', { type: 'audio/mpeg' }),
  title: '봄비',
  isCover: false,
  isOwnComposition: true,
  hasThirdPartyRights: false,
  isCollectivelyManaged: false,
  agreed: true,
};

function fakeFetch(...responses) {
  const calls = [];
  const fetchImpl = async (path, init) => {
    calls.push({ path, ...init });
    const next = responses.shift();
    if (next instanceof Error) throw next;
    const { status = 201, body, headers = {}, raw } = next;
    return {
      ok: status >= 200 && status < 300,
      status,
      headers: { get: (name) => headers[name.toLowerCase()] ?? null },
      text: async () => raw ?? (body === undefined ? '' : JSON.stringify(body)),
    };
  };
  return { fetchImpl, calls };
}

let account = 'Bearer a';
const api = (fetchImpl, extra = {}) =>
  createMusicUploadApi({
    mode: 'server',
    fetchImpl,
    authHeader: () => ({ Authorization: account }),
    sleep: async () => {},
    ...extra,
  });

async function rejectsWith(promise, code, extra = {}) {
  await assert.rejects(promise, (error) => {
    assert.ok(error instanceof MusicUploadApiError);
    assert.equal(error.code, code);
    for (const [key, value] of Object.entries(extra)) assert.equal(error[key], value);
    return true;
  });
}

describe('요청 (계약 §2.1)', () => {
  it('POST /api/v1/me/music에 multipart 본문과 로그인 헤더를 붙인다. Content-Type은 직접 넣지 않는다', async () => {
    const { fetchImpl, calls } = fakeFetch({ body: SONG });
    const song = await api(fetchImpl).upload(FORM);
    assert.equal(calls.length, 1);
    assert.equal(calls[0].path, MUSIC_PATH);
    assert.equal(calls[0].path, '/api/v1/me/music');
    assert.equal(calls[0].method, 'POST');
    assert.deepEqual(calls[0].headers, { Authorization: 'Bearer a' });
    assert.ok(calls[0].body instanceof FormData);
    assert.equal(calls[0].body.get('title'), '봄비');
    assert.equal(song.musicId, SONG.musicId);
    assert.equal(song.basis, 'DECLARED');
    assert.equal(song.audioStatus, 'PROCESSING');
  });
});

describe('다시 보내기 (계약 §2.3 "화면이 할 일")', () => {
  it('응답이 없거나 5xx면 같은 입력으로 1·2·4초 간격 3번까지 다시 보낸다', async () => {
    const waits = [];
    const retries = [];
    const { fetchImpl, calls } = fakeFetch(
      new TypeError('offline'),
      { status: 503, body: { code: 'MUSIC_UPLOAD_UNAVAILABLE' } },
      { status: 500, body: { code: 'INTERNAL_SERVER_ERROR' } },
      { body: SONG },
    );
    const song = await api(fetchImpl, { sleep: async (ms) => waits.push(ms) }).upload(FORM, {
      onRetry: (n, total) => retries.push(`${n}/${total}`),
    });
    assert.equal(song.title, '봄비');
    assert.equal(calls.length, 4);
    assert.deepEqual(waits, [1000, 2000, 4000]);
    assert.deepEqual(retries, ['1/3', '2/3', '3/3']);
    assert.ok(calls.every((call) => call.body.get('file').name === 'song.mp3'));
  });

  it('3번 다시 보내도 안 되면 실패를 알린다', async () => {
    const { fetchImpl, calls } = fakeFetch(...Array.from({ length: 4 }, () => new TypeError('offline')));
    await rejectsWith(api(fetchImpl).upload(FORM), 'NETWORK_ERROR');
    assert.equal(calls.length, 4);
  });

  it('4xx·409·429는 다시 보내지 않는다. 429는 Retry-After를 담는다', async () => {
    const limit = fakeFetch({ status: 429, body: { code: 'TOO_MANY_REQUESTS' }, headers: { 'retry-after': '90' } });
    await rejectsWith(api(limit.fetchImpl).upload(FORM), 'TOO_MANY_REQUESTS', { retryAfterSeconds: 90 });
    assert.equal(limit.calls.length, 1);
    const dup = fakeFetch({ status: 409, body: { code: 'MUSIC_ALREADY_UPLOADED' } });
    await rejectsWith(api(dup.fetchImpl).upload(FORM), 'MUSIC_ALREADY_UPLOADED');
    assert.equal(dup.calls.length, 1);
  });

  it('기다리는 동안 계정이 바뀌면 멈춘다', async () => {
    account = 'Bearer a';
    const { fetchImpl, calls } = fakeFetch(new TypeError('offline'), { body: SONG });
    const sleep = async () => {
      account = 'Bearer b';
    };
    await rejectsWith(api(fetchImpl, { sleep }).upload(FORM), 'ACCOUNT_CHANGED');
    assert.equal(calls.length, 1);
    account = 'Bearer a';
  });
});

describe('실패 code (계약 §4)', () => {
  it('code 없는 413은 파일 크기, 401은 로그인 필요', async () => {
    await rejectsWith(api(fakeFetch({ status: 413, raw: '{"type":"about:blank","status":413}' }).fetchImpl).upload(FORM), 'FILE_TOO_LARGE');
    await rejectsWith(api(fakeFetch({ status: 413, body: { code: 'LICENSE_TOO_LARGE' } }).fetchImpl).upload(FORM), 'LICENSE_TOO_LARGE');
    await rejectsWith(api(fakeFetch({ status: 401, raw: '' }).fetchImpl).upload(FORM), 'AUTHENTICATION_REQUIRED');
  });

  it('본인확인 전은 403 IDENTITY_VERIFICATION_REQUIRED', async () => {
    await rejectsWith(
      api(fakeFetch({ status: 403, body: { code: 'IDENTITY_VERIFICATION_REQUIRED' } }).fetchImpl).upload(FORM),
      'IDENTITY_VERIFICATION_REQUIRED',
      { status: 403 },
    );
  });

  it('성공 응답의 모양이 다르면 INVALID_RESPONSE', async () => {
    await rejectsWith(api(fakeFetch({ body: [] }).fetchImpl).upload(FORM), 'INVALID_RESPONSE');
    assert.equal(toSong({ title: 'x' }), null);
  });
});

describe('체험 모드', () => {
  it('서버에 보내지 않고 새 곡 모양을 돌려준다', async () => {
    const demo = createMusicUploadApi({ mode: 'demo', sleep: async () => {}, newId: () => 'm-1', now: () => new Date('2026-12-07T00:00:00Z') });
    const song = await demo.upload({ ...FORM, title: ' 봄비 ' });
    assert.deepEqual(song, {
      musicId: 'm-1',
      title: '봄비',
      basis: 'DECLARED',
      isRegistrationMatched: false,
      registrySource: null,
      isSuspended: false,
      audioStatus: 'PROCESSING',
      createdAt: '2026-12-07T00:00:00.000Z',
    });
  });
});

describe('내 곡 목록 (계약 §1.2, NSU-207)', () => {
  it('GET /api/v1/me/music, 로그인 헤더, 모양이 다른 곡은 빼고 받는다', async () => {
    const { fetchImpl, calls } = fakeFetch({ status: 200, body: { items: [SONG, { bad: 1 }], deletedItems: [] } });
    const list = await api(fetchImpl).listMine();
    assert.equal(calls[0].path, MUSIC_PATH);
    assert.equal(calls[0].method, 'GET');
    assert.equal(calls[0].headers.Authorization, account);
    assert.equal(list.items.length, 1);
    assert.equal(list.items[0].musicId, SONG.musicId);
  });

  it('401, 응답 없음, 모양이 다른 응답', async () => {
    await rejectsWith(api(fakeFetch({ status: 401 }).fetchImpl).listMine(), 'AUTHENTICATION_REQUIRED');
    await rejectsWith(api(fakeFetch(new Error('down')).fetchImpl).listMine(), 'NETWORK_ERROR');
    await rejectsWith(api(fakeFetch({ status: 200, body: { items: 'x' } }).fetchImpl).listMine(), 'INVALID_RESPONSE');
  });

  it('체험 모드는 예시 곡과 이 탭에서 올린 곡을 준다', async () => {
    const demo = createMusicUploadApi({ mode: 'demo', sleep: async () => {}, newId: () => 'demo-new-1' });
    await demo.upload({ ...EMPTY_FORM, title: '새 곡' });
    const { items } = await demo.listMine();
    assert.ok(items.some((s) => s.musicId === 'demo-new-1' && s.title === '새 곡'));
    assert.ok(items.some((s) => s.title === '봄비'));
  });
});

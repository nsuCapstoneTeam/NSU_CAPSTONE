import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { ArtistProfileApiError, ERROR_MESSAGES, createArtistProfileApi, toArtistProfile } from './artist-profile-api.js';

const ID = '0192f3a4-0000-7000-8000-000000000003';
const reply = (status, body) => async () => ({ ok: status >= 200 && status < 300, status, text: async () => (body === undefined ? '' : JSON.stringify(body)) });

describe('아티스트 프로필 열람', () => {
  it('서버 응답을 화면 모양으로 바꾼다', async () => {
    let called;
    const api = createArtistProfileApi({
      mode: 'server',
      authHeader: () => ({ Authorization: 'Bearer t' }),
      fetchImpl: async (url, init) => {
        called = { url, init };
        return reply(200, { name: '모노 트리오', bio: null, artistTypes: ['BAND'], genres: ['JAZZ'], regionCodes: ['11'], feeMin: 300000, feeMax: 500000, updatedAt: '2026-12-01T10:00:00+09:00', profileImageUrl: null })();
      },
    });
    const profile = await api.getProfile(ID);
    assert.equal(called.url, `/api/v1/artists/${ID}/profile`);
    assert.equal(called.init.headers.Authorization, 'Bearer t');
    assert.equal(profile.exists, true);
    assert.deepEqual(profile.genres, ['JAZZ']);
    assert.equal(profile.feeMin, 300000);
  });

  it('프로필이 없으면 exists: false (updatedAt = null)', () => {
    const profile = toArtistProfile({ name: null, bio: null, artistTypes: [], genres: [], regionCodes: [], feeMin: null, feeMax: null, updatedAt: null, profileImageUrl: null });
    assert.equal(profile.exists, false);
    assert.deepEqual(profile.genres, []);
  });

  it('출연료 짝이 맞지 않으면 보이지 않는다', () => {
    assert.equal(toArtistProfile({ feeMin: 5, feeMax: 1 }).feeMin, null);
    assert.equal(toArtistProfile({ feeMin: 5, feeMax: null }).feeMax, null);
  });

  it('404는 ARTIST_NOT_FOUND, 연결 실패는 NETWORK_ERROR', async () => {
    const notFound = createArtistProfileApi({ mode: 'server', fetchImpl: reply(404, { code: 'ARTIST_NOT_FOUND', message: 'x' }) });
    await assert.rejects(notFound.getProfile(ID), (err) => err instanceof ArtistProfileApiError && err.code === 'ARTIST_NOT_FOUND' && err.message === '지금은 볼 수 없는 아티스트예요.');
    const offline = createArtistProfileApi({ mode: 'server', fetchImpl: async () => { throw new Error('offline'); } });
    await assert.rejects(offline.getProfile(ID), (err) => err.code === 'NETWORK_ERROR');
  });

  it('체험 모드는 서버를 부르지 않고 예시 프로필을 준다', async () => {
    let called = false;
    const api = createArtistProfileApi({ mode: 'demo', fetchImpl: async () => { called = true; } });
    const profile = await api.getProfile(ID);
    assert.equal(called, false);
    assert.equal(profile.name, '모노 트리오');
    assert.deepEqual(profile.genres, ['JAZZ']);
    await assert.rejects(api.getProfile('nope'), (err) => err.code === 'ARTIST_NOT_FOUND');
  });
});

describe('아티스트 프로필 열람: 서버가 바쁠 때 (NSU-261)', () => {
  it('SERVER_BUSY는 잠시 후 다시 안내, 표에 없는 code도 5xx면 서버 문제 안내', () => {
    assert.equal(new ArtistProfileApiError('SERVER_BUSY', 503).message, ERROR_MESSAGES.SERVER_BUSY);
    assert.equal(new ArtistProfileApiError('SOME_NEW_CODE', 503).message, ERROR_MESSAGES.INTERNAL_SERVER_ERROR);
    assert.equal(new ArtistProfileApiError('SOME_NEW_CODE', 400).message, ERROR_MESSAGES.UNKNOWN_ERROR);
  });
});

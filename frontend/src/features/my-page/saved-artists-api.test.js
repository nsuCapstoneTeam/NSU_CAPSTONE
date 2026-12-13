// 관심 아티스트 API 창구 테스트 (실행: node --test src/features/my-page/saved-artists-api.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { SavedArtistsApiError, createSavedArtistsApi } from './saved-artists-api.js';

const A = '0193a1b2-c3d4-7e5f-8a6b-7c8d9e0f1a2b';
const item = (artistId) => ({ artistId, savedAt: null, artist: { name: '이름', genres: [], regionCodes: [] }, trustProfile: {} });

function fakeFetch(...responses) {
  const calls = [];
  const fetchImpl = async (path, init) => {
    calls.push({ path, ...init });
    const next = responses.shift();
    if (next instanceof Error) throw next;
    const { status = 200, body, headers = {} } = next;
    return {
      ok: status >= 200 && status < 300,
      status,
      headers: { get: (name) => headers[name.toLowerCase()] ?? null },
      text: async () => (body === undefined ? '' : JSON.stringify(body)),
    };
  };
  return { fetchImpl, calls };
}
const api = (fetchImpl) => createSavedArtistsApi({ mode: 'server', fetchImpl, authHeader: () => ({ Authorization: 'Bearer t' }) });
async function rejectsWith(promise, code, extra = {}) {
  await assert.rejects(promise, (error) => {
    assert.ok(error instanceof SavedArtistsApiError);
    assert.equal(error.code, code);
    for (const [k, v] of Object.entries(extra)) assert.equal(error[k], v);
    return true;
  });
}

describe('관심 아티스트 창구', () => {
  it('체험 모드는 서버를 부르지 않는다', () => {
    assert.deepEqual(createSavedArtistsApi({ mode: 'demo' }), { mode: 'demo' });
  });
  it('목록은 100개씩 읽고, totalPages만큼 다음 쪽도 읽어 서버 순서 그대로 합친다', async () => {
    const { fetchImpl, calls } = fakeFetch(
      { body: { items: [item('a'), item('b')], page: 0, size: 100, totalElements: 3, totalPages: 2 } },
      { body: { items: [item('b'), item('c')], page: 1, size: 100, totalElements: 3, totalPages: 2 } },
    );
    const list = await api(fetchImpl).list();
    assert.deepEqual(
      calls.map((c) => c.path),
      ['/api/v1/me/saved-artists?page=0&size=100', '/api/v1/me/saved-artists?page=1&size=100'],
    );
    assert.equal(calls[0].headers.Authorization, 'Bearer t');
    assert.deepEqual(list.map((i) => i.artistId), ['a', 'b', 'c']);
  });
  it('정지가 풀려 열 쪽을 넘어도 totalPages까지 모두 읽는다 (계약 §3)', async () => {
    const pages = Array.from({ length: 12 }, (_, page) => ({
      body: { items: [item(`a${page}`)], page, size: 100, totalElements: 12, totalPages: 12 },
    }));
    const { fetchImpl, calls } = fakeFetch(...pages);
    const list = await api(fetchImpl).list();
    assert.equal(calls.length, 12);
    assert.equal(list.length, 12);
    assert.equal(list[11].artistId, 'a11');
  });
  it('totalPages가 남았어도 빈 쪽이 오면 멈춘다', async () => {
    const { fetchImpl, calls } = fakeFetch(
      { body: { items: [item('a')], page: 0, size: 100, totalElements: 3, totalPages: 3 } },
      { body: { items: [], page: 1, size: 100, totalElements: 3, totalPages: 3 } },
    );
    assert.deepEqual((await api(fetchImpl).list()).map((i) => i.artistId), ['a']);
    assert.equal(calls.length, 2);
  });
  it('목록 모양이 다르면 INVALID_RESPONSE', async () => {
    const { fetchImpl } = fakeFetch({ body: { items: 'x' } });
    await rejectsWith(api(fetchImpl).list(), 'INVALID_RESPONSE');
  });
  it('저장은 PUT, 해제는 DELETE (본문 없음)', async () => {
    const { fetchImpl, calls } = fakeFetch({ status: 204 }, { status: 204 });
    const saved = api(fetchImpl);
    assert.equal(await saved.save(A), null);
    assert.equal(await saved.remove(A), null);
    assert.deepEqual(
      calls.map((c) => `${c.method} ${c.path} ${c.body === undefined}`),
      [`PUT /api/v1/me/saved-artists/${A} true`, `DELETE /api/v1/me/saved-artists/${A} true`],
    );
  });
  it('오류 코드와 Retry-After를 넘긴다. 응답을 못 받으면 NETWORK_ERROR', async () => {
    const { fetchImpl } = fakeFetch(
      { status: 409, body: { code: 'SAVED_ARTIST_LIMIT_EXCEEDED' } },
      { status: 429, body: { code: 'TOO_MANY_REQUESTS' }, headers: { 'retry-after': '8' } },
      { status: 401 },
      new TypeError('offline'),
    );
    const saved = api(fetchImpl);
    await rejectsWith(saved.save(A), 'SAVED_ARTIST_LIMIT_EXCEEDED', { status: 409 });
    await rejectsWith(saved.save(A), 'TOO_MANY_REQUESTS', { retryAfterSeconds: 8 });
    await rejectsWith(saved.remove(A), 'AUTHENTICATION_REQUIRED', { status: 401 });
    await rejectsWith(saved.save(A), 'NETWORK_ERROR');
  });
  it('경로의 아티스트 ID를 감싸 보낸다', async () => {
    const { fetchImpl, calls } = fakeFetch({ status: 400, body: { code: 'INVALID_ARTIST_ID' } });
    await rejectsWith(api(fetchImpl).save('a/b'), 'INVALID_ARTIST_ID');
    assert.equal(calls[0].path, '/api/v1/me/saved-artists/a%2Fb');
  });
});

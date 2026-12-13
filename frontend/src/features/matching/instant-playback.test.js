// 즉시 추천 곡 재생 테스트 (실행: node --test src/features/matching/instant-playback.test.js)
import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import { canStream, createAudioUrlFetcher, isFresh, playbackErrorOf, toAudioUrl } from './instant-playback.js';

const MUSIC = '0193a1b2-c3d4-7e5f-8a6b-7c8d9e0f1a2b';
function fakeFetch(...responses) {
  const calls = [];
  const fetchImpl = async (path, init) => {
    calls.push({ path, ...init });
    const next = responses.shift();
    if (next instanceof Error) throw next;
    return {
      ok: next.status < 400,
      status: next.status,
      headers: { get: (name) => next.headers?.[name.toLowerCase()] ?? null },
      text: async () => (next.body === undefined ? '' : JSON.stringify(next.body)),
    };
  };
  return { calls, fetchImpl };
}

describe('재생 버튼을 보일지', () => {
  it('서버가 재생을 켜고 그 곡에 재생 표가 있을 때만', () => {
    assert.equal(canStream({ isPlaybackEnabled: true }, { playbackToken: 'abc' }), true);
    assert.equal(canStream({ isPlaybackEnabled: false }, { playbackToken: null }), false);
    assert.equal(canStream({ isPlaybackEnabled: true }, { playbackToken: null }), false);
    assert.equal(canStream({ isPlaybackEnabled: true }, { playbackToken: '' }), false);
    assert.equal(canStream(null, { playbackToken: 'abc' }), false);
  });
});

describe('재생 주소 받기', () => {
  it('Playback-Token 머리글로 보내고 주소는 쿼리에 넣지 않는다', async () => {
    const { calls, fetchImpl } = fakeFetch({
      status: 200,
      body: { url: 'https://s3/x?sig=1', expiresAt: '2026-12-13T22:10:00+09:00', availability: 'AVAILABLE' },
    });
    const fetchAudioUrl = createAudioUrlFetcher({ fetchImpl, authHeader: () => ({ Authorization: 'Bearer t' }) });
    const result = await fetchAudioUrl(MUSIC, 'tok_-123');
    assert.equal(calls[0].path, `/api/v1/instant-recommendations/music/${MUSIC}/audio-url`);
    assert.equal(calls[0].method, 'GET');
    assert.deepEqual(calls[0].headers, { Authorization: 'Bearer t', 'Playback-Token': 'tok_-123' });
    assert.ok(!calls[0].path.includes('tok_'));
    assert.deepEqual(result, { url: 'https://s3/x?sig=1', expiresAt: Date.parse('2026-12-13T13:10:00Z'), availability: 'AVAILABLE' });
  });
  it('오류 코드, code 없는 400, 401, Retry-After, 연결 실패, 틀린 응답', async () => {
    const { fetchImpl } = fakeFetch(
      { status: 409, body: { code: 'INSTANT_RECOMMENDATION_EXPIRED' } },
      { status: 400, body: { title: 'Bad Request' } },
      { status: 401, body: {} },
      { status: 429, body: { code: 'TOO_MANY_REQUESTS' }, headers: { 'retry-after': '4' } },
      new TypeError('offline'),
      { status: 200, body: { url: '' } },
    );
    const fetchAudioUrl = createAudioUrlFetcher({ fetchImpl });
    await assert.rejects(fetchAudioUrl(MUSIC, 't'), { code: 'INSTANT_RECOMMENDATION_EXPIRED', status: 409 });
    await assert.rejects(fetchAudioUrl(MUSIC, 't'), { code: 'VALIDATION_ERROR' });
    await assert.rejects(fetchAudioUrl(MUSIC, 't'), { code: 'AUTHENTICATION_REQUIRED' });
    await assert.rejects(fetchAudioUrl(MUSIC, 't'), { code: 'TOO_MANY_REQUESTS', retryAfterSeconds: 4 });
    await assert.rejects(fetchAudioUrl(MUSIC, 't'), { code: 'NETWORK_ERROR' });
    await assert.rejects(fetchAudioUrl(MUSIC, 't'), { code: 'INVALID_RESPONSE' });
  });
  it('기한 안에 응답이 없으면 TIMEOUT', async () => {
    const fetchImpl = (path, init) =>
      new Promise((_, reject) => init.signal.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError'))));
    await assert.rejects(createAudioUrlFetcher({ fetchImpl, timeoutMs: 20 })(MUSIC, 't'), { code: 'TIMEOUT' });
  });
});

describe('주소 응답과 다시 쓰기', () => {
  it('음원이 바뀐 곡은 MUSIC_REVISED를 그대로 넘긴다', () => {
    assert.equal(toAudioUrl({ url: 'u', expiresAt: '2026-12-13T22:10:00+09:00', availability: 'MUSIC_REVISED' }).availability, 'MUSIC_REVISED');
    assert.equal(toAudioUrl({ url: 'u' }).expiresAt, null);
    assert.equal(toAudioUrl(null), null);
  });
  it('만료 5초 전까지만 같은 주소를 다시 쓴다', () => {
    const now = Date.parse('2026-12-13T13:00:00Z');
    assert.equal(isFresh({ expiresAt: now + 60000 }, now), true);
    assert.equal(isFresh({ expiresAt: now + 4000 }, now), false);
    assert.equal(isFresh({ expiresAt: null }, now), false);
    assert.equal(isFresh(null, now), false);
  });
});

describe('재생 실패 안내', () => {
  it('만료된 검색 결과는 다시 검색하라고 하고, 503은 지금 재생할 수 없다고 한다 (계약 문구)', () => {
    assert.equal(playbackErrorOf({ code: 'INSTANT_RECOMMENDATION_EXPIRED' }), '검색 결과가 만료되었습니다. 다시 검색해 주세요.');
    assert.equal(playbackErrorOf({ code: 'PLAYBACK_UNAVAILABLE' }), '지금은 재생할 수 없습니다.');
    assert.match(playbackErrorOf({ code: 'TOO_MANY_REQUESTS', retryAfterSeconds: 4 }), /4초 뒤/);
    assert.equal(playbackErrorOf({ code: 'NETWORK_ERROR' }), '곡을 불러오지 못했어요. 다시 눌러 주세요.');
  });
});

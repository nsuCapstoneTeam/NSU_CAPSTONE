// 검색창 즉시 추천 API 창구 테스트 (실행: node --test src/features/matching/instant-recommendation-api.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { buildDemoInstantResults, DEMO_ELIGIBILITY_TEXT, demoTrustProfile } from './demo-instant-results.js';
import {
  ERROR_MESSAGES,
  INSTANT_RECOMMENDATION_PATH,
  InstantRecommendationApiError,
  createInstantRecommendationApi,
  formatRetryAt,
  retryAtOf,
} from './instant-recommendation-api.js';
import { EMPTY_SELECTION, toggleChoice } from './music-conditions.js';

// 시연 범위 안의 선택지(NOT_READY 밖)
const SELECTION = [
  ['eventType', 'WEDDING'],
  ['genres', 'JAZZ'],
  ['genres', 'CLASSICAL'],
  ['mood', 'CALM'],
].reduce((sel, [key, code]) => toggleChoice(sel, key, code), EMPTY_SELECTION);

// 정해 둔 응답을 차례로 돌려주고, 받은 요청을 기록하는 가짜 fetch
function fakeFetch(...responses) {
  const calls = [];
  const fetchImpl = async (path, init) => {
    calls.push({ path, ...init, body: init.body === undefined ? undefined : JSON.parse(init.body) });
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

const NOW = new Date('2026-12-10T06:00:00Z'); // 한국 시간 15:00
const serverApi = (fetchImpl, extra = {}) =>
  createInstantRecommendationApi({
    mode: 'server',
    fetchImpl,
    authHeader: () => ({ Authorization: 'Bearer t' }),
    now: () => NOW,
    ...extra,
  });

async function codeOf(promise) {
  const error = await promise.then(
    () => null,
    (e) => e,
  );
  assert.ok(error instanceof InstantRecommendationApiError, String(error));
  return error;
}

const ITEM = buildDemoInstantResults({ mood: 'CALM' }).recommendations[0];

describe('요청 (계약 02 §8.1·§8.2)', () => {
  it('POST 한 번에 고른 필드만 보내고, 장르는 표 순서다', async () => {
    const { fetchImpl, calls } = fakeFetch({ body: { recommendations: [] } });
    assert.deepEqual(await serverApi(fetchImpl).search(SELECTION), { isPlaybackEnabled: false, recommendations: [] });
    assert.equal(calls.length, 1);
    assert.equal(calls[0].path, INSTANT_RECOMMENDATION_PATH);
    assert.equal(calls[0].path, '/api/v1/instant-recommendations');
    assert.equal(calls[0].method, 'POST');
    assert.equal(calls[0].headers.Authorization, 'Bearer t');
    assert.equal(calls[0].headers['Content-Type'], 'application/json');
    assert.deepEqual(calls[0].body, { eventType: 'WEDDING', genres: ['JAZZ', 'CLASSICAL'], mood: 'CALM' });
  });

  it('결과를 rank 오름차순으로 돌려준다', async () => {
    const second = { ...ITEM, rank: 2 };
    const first = { ...ITEM, rank: 1 };
    const { fetchImpl } = fakeFetch({ body: { recommendations: [second, first] } });
    const { recommendations } = await serverApi(fetchImpl).search(SELECTION);
    assert.deepEqual(
      recommendations.map((r) => r.rank),
      [1, 2],
    );
  });

  it('recommendations가 배열이 아니면 INVALID_RESPONSE', async () => {
    for (const body of [{}, [], { recommendations: null }]) {
      const { fetchImpl } = fakeFetch({ body });
      assert.equal((await codeOf(serverApi(fetchImpl).search(SELECTION))).code, 'INVALID_RESPONSE');
    }
  });
});

describe('오류 (계약 02 §8.4)', () => {
  const cases = [
    [400, 'VALIDATION_ERROR'],
    [401, 'AUTHENTICATION_REQUIRED'],
    [403, 'ACCESS_DENIED'],
    [503, 'RATE_LIMIT_UNAVAILABLE'],
    [503, 'RECOMMENDATION_UNAVAILABLE'],
    [504, 'RECOMMENDATION_TIMEOUT'],
    [500, 'INTERNAL_SERVER_ERROR'],
  ];
  for (const [status, code] of cases) {
    it(`${status} ${code}는 code와 안내 문구로 구분한다`, async () => {
      const { fetchImpl, calls } = fakeFetch({ status, body: { code, message: 'x' } }, { body: { recommendations: [] } });
      const error = await codeOf(serverApi(fetchImpl).search(SELECTION));
      assert.equal(error.code, code);
      assert.equal(error.status, status);
      assert.equal(error.message, ERROR_MESSAGES[code]);
      assert.equal(calls.length, 1, '자동으로 다시 보내지 않는다');
    });
  }

  it('code 없는 400(Spring ProblemDetail)은 조건 오류로 안내한다', async () => {
    const { fetchImpl } = fakeFetch({ status: 400, body: { title: 'Bad Request' } });
    assert.equal((await codeOf(serverApi(fetchImpl).search(SELECTION))).code, 'VALIDATION_ERROR');
  });

  it('403은 EVENT_PARTNER 계정만 쓸 수 있다고 안내한다', () => {
    assert.match(ERROR_MESSAGES.ACCESS_DENIED, /EVENT_PARTNER/);
  });

  it('429는 다시 검색할 수 있는 시각을 안내하고 다시 보내지 않는다', async () => {
    const { fetchImpl, calls } = fakeFetch(
      { status: 429, body: { code: 'TOO_MANY_REQUESTS' }, headers: { 'retry-after': '1800' } },
      { body: { recommendations: [] } },
    );
    const error = await codeOf(serverApi(fetchImpl).search(SELECTION));
    assert.equal(error.code, 'TOO_MANY_REQUESTS');
    assert.equal(error.retryAfterSeconds, 1800);
    assert.equal(error.message, '요청이 많아요. 오후 3:30부터 다시 검색할 수 있어요.');
    assert.equal(calls.length, 1);
  });

  it('Retry-After가 없는 429는 일반 문구', async () => {
    const { fetchImpl } = fakeFetch({ status: 429, body: { code: 'TOO_MANY_REQUESTS' } });
    assert.equal((await codeOf(serverApi(fetchImpl).search(SELECTION))).message, ERROR_MESSAGES.TOO_MANY_REQUESTS);
  });

  it('연결 실패는 NETWORK_ERROR이고 다시 보내지 않는다', async () => {
    const { fetchImpl, calls } = fakeFetch(new TypeError('Failed to fetch'), { body: { recommendations: [] } });
    assert.equal((await codeOf(serverApi(fetchImpl).search(SELECTION))).code, 'NETWORK_ERROR');
    assert.equal(calls.length, 1);
  });

  it('정한 시간 안에 응답이 없으면 요청을 끊고 CLIENT_TIMEOUT (다시 보내지 않음)', async () => {
    let count = 0;
    const fetchImpl = (path, init) =>
      new Promise((resolve, reject) => {
        count += 1;
        init.signal.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')));
      });
    assert.equal((await codeOf(serverApi(fetchImpl, { timeoutMs: 20 }).search(SELECTION))).code, 'CLIENT_TIMEOUT');
    assert.equal(count, 1);
  });

  it('계약 §8.4 표의 모든 code에 문구가 있다', () => {
    const contract = readFileSync(
      new URL('../../../../docs/api/02_recommendation_trust_and_new_artist.md', import.meta.url),
      'utf8',
    );
    const section = contract.split('### 8.4')[1].split('### 8.5')[0];
    const codes = [...new Set([...section.matchAll(/code: ([A-Z_]+)/g)].map((m) => m[1]))];
    assert.ok(codes.includes('RECOMMENDATION_TIMEOUT'));
    assert.deepEqual(
      codes.filter((code) => !ERROR_MESSAGES[code]),
      [],
    );
  });
});

describe('다시 검색할 수 있는 시각', () => {
  it('초가 남으면 다음 분으로 올려 안내한 시각보다 늦게 풀리지 않는다', () => {
    // 한국 시간 15:19:10 + 1800초 = 15:49:10 → 오후 3:50
    const now = new Date('2026-12-10T06:19:10Z');
    assert.equal(formatRetryAt(retryAtOf(now, 1800)), '오후 3:50');
    // 딱 맞아떨어지면 그대로
    assert.equal(formatRetryAt(retryAtOf(new Date('2026-12-10T06:00:00Z'), 1800)), '오후 3:30');
    assert.ok(retryAtOf(now, 1800).getTime() >= now.getTime() + 1800 * 1000);
  });

  it('한국 시간 오전·오후로 보인다', () => {
    assert.equal(formatRetryAt(new Date('2026-12-10T00:05:00Z')), '오전 9:05');
    assert.equal(formatRetryAt(new Date('2026-12-10T15:00:00Z')), '오전 12:00');
    assert.equal(formatRetryAt(new Date('2026-12-10T03:00:00Z')), '오후 12:00');
  });
});

describe('체험 모드', () => {
  const demoApi = () => createInstantRecommendationApi({ mode: 'demo', delayMs: 0 });

  it('아무것도 안 고르거나 기타만 고르면 VALIDATION_ERROR (서버와 같음)', async () => {
    assert.equal((await codeOf(demoApi().search(EMPTY_SELECTION))).code, 'VALIDATION_ERROR');
    const other = toggleChoice(EMPTY_SELECTION, 'eventType', 'OTHER');
    assert.equal((await codeOf(demoApi().search(other))).code, 'VALIDATION_ERROR');
  });

  it('예시 결과는 계약 §8.3 모양이다', async () => {
    const { recommendations } = await demoApi().search(SELECTION);
    assert.ok(recommendations.length > 10, '더보기를 확인할 수 있게 10곡보다 많다');
    recommendations.forEach((item, index) => {
      assert.equal(item.rank, index + 1);
      assert.deepEqual(item.eligibility.passedConditions, ['ACCOUNT_ACTIVE', 'COPYRIGHT_SATISFIED']);
      assert.equal(item.availability, 'AVAILABLE');
      assert.ok(Number.isInteger(item.matching.musicSimilarity));
      assert.equal(item.matching.reasons.at(-1).text, DEMO_ELIGIBILITY_TEXT);
      if (index > 0) assert.ok(item.matching.musicSimilarity <= recommendations[index - 1].matching.musicSimilarity);
      for (const field of ['recommendationId', 'createdAt', 'isEventChanged', 'excludedCount']) {
        assert.ok(!(field in item));
      }
    });
  });

  it('예시 Trust Profile은 관측 수와 신뢰도·주의 신호 창·근거가 서로 맞는다 (계약 01 §4.2·§4.5)', () => {
    for (let index = 0; index < 18; index += 1) {
      const profile = demoTrustProfile(index);
      const n = profile.reliability.observationCount;
      const level = n <= 3 ? 'LOW' : n <= 9 ? 'MEDIUM' : 'HIGH';
      assert.equal(profile.reliability.confidenceLevel, level, `index ${index}`);
      assert.equal(profile.reliability.ratePercent === null, level === 'LOW', `index ${index}`);
      const { completedCount, artistCancellations, noShowCount } = profile.evidence.observations;
      const cancellations = Object.values(artistCancellations).reduce((sum, value) => sum + value, 0);
      assert.equal(completedCount + cancellations + noShowCount, n, `index ${index}`);
      for (const signal of profile.riskSignals) {
        assert.equal(signal.windowObservationCount, Math.min(14, n), `index ${index}`);
        assert.ok(signal.count >= 1 && signal.count <= cancellations, `index ${index}`);
      }
    }
  });

  it('ELIGIBILITY 문장은 계약 §8.3 문장과 같다', () => {
    const contract = readFileSync(
      new URL('../../../../docs/api/02_recommendation_trust_and_new_artist.md', import.meta.url),
      'utf8',
    );
    assert.ok(contract.includes(DEMO_ELIGIBILITY_TEXT));
  });
});

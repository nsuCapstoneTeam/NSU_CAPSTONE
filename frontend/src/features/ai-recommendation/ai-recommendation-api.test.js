// AI 추천 설정 API 창구 테스트 (실행: node --test src/features/ai-recommendation/ai-recommendation-api.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { ERROR_MESSAGES as AUTH_ERROR_MESSAGES } from '../auth/api/auth-api.js';
import { createLocalDemoStore } from '../../storage/local-demo-store.js';
import { CONSENT_VERSION } from './ai-analysis-consent.js';
import {
  AI_RECOMMENDATION_PATH,
  AiRecommendationApiError,
  DEMO_STORE_KEY,
  ERROR_MESSAGES,
  createAiRecommendationApi,
} from './ai-recommendation-api.js';

// 계약 13 §8 예시
const ON_STATUS = {
  isTurnedOn: true,
  consent: { version: 'v1', consentedAt: '2026-12-10T10:02:03+09:00' },
  isRecommendationEnabled: false,
  notRecommendableReasons: ['NO_RECOMMENDABLE_MUSIC'],
  revision: 1,
};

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

const serverApi = (fetchImpl, extra = {}) =>
  createAiRecommendationApi({
    mode: 'server',
    fetchImpl,
    authHeader: () => ({ Authorization: 'Bearer t' }),
    ...extra,
  });

async function rejectsWith(promise, code) {
  await assert.rejects(promise, (error) => error instanceof AiRecommendationApiError && error.code === code);
}

describe('서버 모드 요청 (계약 13 §1·§2)', () => {
  it('상태 조회는 GET 한 번이고 로그인 헤더를 붙인다', async () => {
    const { fetchImpl, calls } = fakeFetch({ body: ON_STATUS });
    assert.deepEqual(await serverApi(fetchImpl).get(), ON_STATUS);
    assert.equal(calls.length, 1);
    assert.equal(calls[0].path, AI_RECOMMENDATION_PATH);
    assert.equal(calls[0].path, '/api/v1/me/ai-recommendation');
    assert.equal(calls[0].method, 'GET');
    assert.equal(calls[0].headers.Authorization, 'Bearer t');
    assert.equal(calls[0].body, undefined);
  });

  it('켜기는 PUT에 보여 준 문구 버전과 마지막으로 받은 revision을 보낸다', async () => {
    const { fetchImpl, calls } = fakeFetch({ body: ON_STATUS });
    assert.deepEqual(await serverApi(fetchImpl).turnOn({ consentVersion: 'v1', revision: 0 }), ON_STATUS);
    assert.equal(calls[0].method, 'PUT');
    assert.equal(calls[0].headers['Content-Type'], 'application/json');
    assert.deepEqual(calls[0].body, { consentVersion: 'v1', revision: 0 });
  });

  it('끄기는 본문 없는 DELETE이고 204를 성공으로 본다', async () => {
    const { fetchImpl, calls } = fakeFetch({ status: 204 });
    assert.equal(await serverApi(fetchImpl).turnOff(), undefined);
    assert.equal(calls[0].method, 'DELETE');
    assert.equal(calls[0].body, undefined);
  });

  it('응답의 빠진 칸은 꺼진 상태 기본값으로 맞춘다', async () => {
    const { fetchImpl } = fakeFetch({ body: { isTurnedOn: false } });
    assert.deepEqual(await serverApi(fetchImpl).get(), {
      isTurnedOn: false,
      consent: null,
      isRecommendationEnabled: false,
      notRecommendableReasons: [],
      revision: 0,
    });
  });
});

describe('서버 모드 실패 (계약 13 §1·§4)', () => {
  it('끄기가 연결 실패면 다시 보내지 않고 NETWORK_ERROR를 던진다', async () => {
    const { fetchImpl, calls } = fakeFetch(new TypeError('Failed to fetch'), { status: 204 });
    await rejectsWith(serverApi(fetchImpl).turnOff(), 'NETWORK_ERROR');
    assert.equal(calls.length, 1);
  });

  it('응답이 정한 시간 안에 오지 않으면 요청을 끊고 NETWORK_ERROR를 던진다 (끄기도 한 번뿐)', async () => {
    const calls = [];
    const fetchImpl = (path, init) =>
      new Promise((resolve, reject) => {
        calls.push(init.method);
        init.signal.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')));
      });
    await rejectsWith(serverApi(fetchImpl, { timeoutMs: 20 }).turnOff(), 'NETWORK_ERROR');
    assert.deepEqual(calls, ['DELETE']);
  });

  it('성공 응답의 본문을 끝까지 받지 못하면 꺼짐으로 바꾸지 않고 NETWORK_ERROR를 던진다', async () => {
    for (const run of [(api) => api.get(), (api) => api.turnOn({ consentVersion: 'v1', revision: 0 })]) {
      const fetchImpl = async () => ({
        ok: true,
        status: 200,
        headers: { get: () => null },
        text: async () => {
          throw new TypeError('network error');
        },
      });
      await rejectsWith(run(serverApi(fetchImpl)), 'NETWORK_ERROR');
    }
  });

  it('GET·PUT 성공 응답의 본문이 비었거나 JSON 객체가 아니면(배열·null 포함) NETWORK_ERROR (상태를 알 수 없음)', async () => {
    for (const body of [undefined, 'not json', 42, [], null]) {
      const fetchImpl = async () => ({
        ok: true,
        status: 200,
        headers: { get: () => null },
        text: async () => (body === undefined ? '' : body === 'not json' ? body : JSON.stringify(body)),
      });
      await rejectsWith(serverApi(fetchImpl).get(), 'NETWORK_ERROR');
    }
  });

  it('끄기 204의 빈 본문은 그대로 성공이다', async () => {
    const { fetchImpl } = fakeFetch({ status: 204 });
    assert.equal(await serverApi(fetchImpl).turnOff(), undefined);
  });

  it('409는 AI_RECOMMENDATION_STATE_CHANGED와 안내 문구', async () => {
    const { fetchImpl } = fakeFetch({ status: 409, body: { code: 'AI_RECOMMENDATION_STATE_CHANGED', message: 'x' } });
    const error = await serverApi(fetchImpl)
      .turnOn({ consentVersion: 'v1', revision: 3 })
      .catch((e) => e);
    assert.equal(error.code, 'AI_RECOMMENDATION_STATE_CHANGED');
    assert.equal(error.status, 409);
    assert.equal(error.message, ERROR_MESSAGES.AI_RECOMMENDATION_STATE_CHANGED);
  });

  it('400 REQUIRED_TERMS_NOT_AGREED, 503 AI_RECOMMENDATION_BUSY, 403 DEMO_WRITE_NOT_ALLOWED', async () => {
    for (const [status, code] of [
      [400, 'REQUIRED_TERMS_NOT_AGREED'],
      [503, 'AI_RECOMMENDATION_BUSY'],
      [403, 'DEMO_WRITE_NOT_ALLOWED'],
    ]) {
      const { fetchImpl } = fakeFetch({ status, body: { code, message: 'x' } });
      const error = await serverApi(fetchImpl)
        .turnOn({ consentVersion: 'v1', revision: 0 })
        .catch((e) => e);
      assert.equal(error.code, code);
      assert.equal(error.message, ERROR_MESSAGES[code]);
    }
  });

  it('429는 Retry-After 남은 시간을 문구에 넣는다', async () => {
    const { fetchImpl } = fakeFetch({
      status: 429,
      body: { code: 'TOO_MANY_REQUESTS', message: 'x' },
      headers: { 'retry-after': '90' },
    });
    const error = await serverApi(fetchImpl)
      .turnOff()
      .catch((e) => e);
    assert.equal(error.code, 'TOO_MANY_REQUESTS');
    assert.equal(error.retryAfterSeconds, 90);
    assert.equal(error.message, '요청이 너무 많아요. 2분 뒤에 다시 시도해 주세요.');
  });

  it('code 없는 5xx는 연결 실패로 본다', async () => {
    const { fetchImpl } = fakeFetch({ status: 502 });
    await rejectsWith(serverApi(fetchImpl).get(), 'NETWORK_ERROR');
  });
});

describe('오류 문구', () => {
  const contract = readFileSync(new URL('../../../../docs/api/13_ai_recommendation_settings.md', import.meta.url), 'utf8');
  const section4 = contract.split('## 4.')[1].split('## 5.')[0];
  // 표의 마지막 칸(`code`)만 읽는다
  const codeCells = section4
    .split('\n')
    .filter((line) => line.startsWith('| ') && !line.startsWith('| 상황'))
    .map((line) => line.split('|').at(-2));
  const codes = [...new Set(codeCells.flatMap((cell) => [...cell.matchAll(/`([A-Z][A-Z_]+)`/g)].map((m) => m[1])))];

  it('계약 §4 표의 모든 code에 문구가 있다', () => {
    assert.ok(codes.includes('AI_RECOMMENDATION_STATE_CHANGED') && codes.includes('DEMO_WRITE_NOT_ALLOWED'));
    assert.deepEqual(
      codes.filter((code) => !ERROR_MESSAGES[code]),
      [],
    );
  });

  it('로그인 쪽에도 있는 공통 코드는 로그인 쪽 문구를 그대로 쓴다', () => {
    for (const code of codes.filter((c) => AUTH_ERROR_MESSAGES[c])) {
      assert.equal(ERROR_MESSAGES[code], AUTH_ERROR_MESSAGES[code], code);
    }
  });
});

describe('체험 모드 (이 브라우저에만 저장)', () => {
  function memoryStore() {
    const data = new Map();
    return createLocalDemoStore(() => ({
      getItem: (key) => (data.has(key) ? data.get(key) : null),
      setItem: (key, value) => data.set(key, value),
    }));
  }
  const NOW = new Date('2026-12-10T01:02:03Z');
  const demoApi = (store, userId = 'demo-a') => createAiRecommendationApi({ mode: 'demo', store, userId, now: () => NOW });

  it('처음에는 꺼져 있고 revision 0', async () => {
    assert.deepEqual(await demoApi(memoryStore()).get(), {
      isTurnedOn: false,
      consent: null,
      isRecommendationEnabled: false,
      notRecommendableReasons: ['NOT_TURNED_ON', 'NO_RECOMMENDABLE_MUSIC'],
      revision: 0,
    });
  });

  it('켜면 동의가 남고, 곡이 없어 추천되지 않는다', async () => {
    const api = demoApi(memoryStore());
    assert.deepEqual(await api.turnOn({ consentVersion: CONSENT_VERSION, revision: 0 }), {
      isTurnedOn: true,
      consent: { version: CONSENT_VERSION, consentedAt: NOW.toISOString() },
      isRecommendationEnabled: false,
      notRecommendableReasons: ['NO_RECOMMENDABLE_MUSIC'],
      revision: 1,
    });
  });

  it('같은 버전으로 다시 켜면 revision이 낡아도 그대로 200 (멱등)', async () => {
    const api = demoApi(memoryStore());
    const first = await api.turnOn({ consentVersion: CONSENT_VERSION, revision: 0 });
    assert.deepEqual(await api.turnOn({ consentVersion: CONSENT_VERSION, revision: 0 }), first);
  });

  it('끈 뒤에 낡은 revision으로 켜면 409이고 꺼진 채로 남는다', async () => {
    const api = demoApi(memoryStore());
    await api.turnOn({ consentVersion: CONSENT_VERSION, revision: 0 });
    await api.turnOff();
    await rejectsWith(api.turnOn({ consentVersion: CONSENT_VERSION, revision: 1 }), 'AI_RECOMMENDATION_STATE_CHANGED');
    const status = await api.get();
    assert.equal(status.isTurnedOn, false);
    assert.equal(status.revision, 2);
  });

  it('꺼진 상태에서 끄기도 revision을 올린다', async () => {
    const api = demoApi(memoryStore());
    await api.turnOff();
    assert.equal((await api.get()).revision, 1);
  });

  it('지금 버전이 아닌 문구는 REQUIRED_TERMS_NOT_AGREED, 빈 버전·음수 revision은 VALIDATION_ERROR', async () => {
    const api = demoApi(memoryStore());
    await rejectsWith(api.turnOn({ consentVersion: 'v0', revision: 0 }), 'REQUIRED_TERMS_NOT_AGREED');
    await rejectsWith(api.turnOn({ consentVersion: ' ', revision: 0 }), 'VALIDATION_ERROR');
    await rejectsWith(api.turnOn({ consentVersion: CONSENT_VERSION, revision: -1 }), 'VALIDATION_ERROR');
  });

  it('계정마다 따로 저장한다', async () => {
    const store = memoryStore();
    await demoApi(store, 'demo-a').turnOn({ consentVersion: CONSENT_VERSION, revision: 0 });
    assert.equal((await demoApi(store, 'demo-b').get()).isTurnedOn, false);
    assert.equal((await demoApi(store, 'demo-a').get()).isTurnedOn, true);
    assert.deepEqual(Object.keys(store.read(DEMO_STORE_KEY, {})), ['demo-a']);
  });

  it('저장에 실패하면 DEMO_STORAGE_FAILED', async () => {
    const store = createLocalDemoStore(() => ({
      getItem: () => null,
      setItem: () => {
        throw new Error('quota');
      },
    }));
    await rejectsWith(demoApi(store).turnOn({ consentVersion: CONSENT_VERSION, revision: 0 }), 'DEMO_STORAGE_FAILED');
  });
});

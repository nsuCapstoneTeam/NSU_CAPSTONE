// 즉시 추천 검색 실행 테스트 (실행: node --test src/features/matching/instant-search-runner.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { InstantRecommendationApiError } from './instant-recommendation-api.js';
import { createSearchRunner } from './instant-search-runner.js';
import { stateFor } from './instant-search-state.js';

const SELECTION = { eventType: null, genres: [], mood: 'CALM', tempo: null, vocal: null };
const RESULTS = { recommendations: [] };

// App의 useState처럼 함수형 업데이트를 받는 상태
function appState(initial = null) {
  let value = initial;
  return {
    get: () => value,
    set: (update) => {
      value = typeof update === 'function' ? update(value) : update;
    },
  };
}

// 응답을 직접 끝낼 수 있는 가짜 API
function controllableApi() {
  const calls = [];
  return {
    calls,
    search: () =>
      new Promise((resolve, reject) => {
        calls.push({ resolve, reject });
      }),
  };
}

describe('같은 세션의 중복 검색', () => {
  it('렌더링 전에 두 번 불러도 POST는 한 번이다', async () => {
    const api = controllableApi();
    const run = createSearchRunner({ api, now: () => 1 });
    const state = appState();
    const first = run({ selection: SELECTION, sessionKey: 'a#1', setState: state.set });
    const second = run({ selection: SELECTION, sessionKey: 'a#1', setState: state.set });
    assert.equal(await second, false);
    assert.equal(api.calls.length, 1);
    api.calls[0].resolve(RESULTS);
    assert.equal(await first, true);
    assert.equal(stateFor(state.get(), 'a#1').last.results, RESULTS);
  });

  it('응답이 오면 잠금을 풀어 다시 검색할 수 있다 (실패해도 풀림)', async () => {
    const api = controllableApi();
    const run = createSearchRunner({ api });
    const state = appState();
    const first = run({ selection: SELECTION, sessionKey: 'a#1', setState: state.set });
    api.calls[0].reject(new InstantRecommendationApiError('RECOMMENDATION_TIMEOUT', 504));
    assert.equal(await first, false);
    assert.equal(stateFor(state.get(), 'a#1').failure.code, 'RECOMMENDATION_TIMEOUT');
    const again = run({ selection: SELECTION, sessionKey: 'a#1', setState: state.set });
    assert.equal(api.calls.length, 2);
    api.calls[1].resolve(RESULTS);
    assert.equal(await again, true);
  });
});

describe('세션이 바뀐 뒤 늦게 온 응답', () => {
  it('로그아웃으로 상태를 비우면 앞 세션의 응답은 저장되지 않는다', async () => {
    const api = controllableApi();
    const run = createSearchRunner({ api });
    const state = appState();
    const pending = run({ selection: SELECTION, sessionKey: 'a#1', setState: state.set });
    state.set(null); // App의 resetSearch (로그아웃)
    api.calls[0].resolve(RESULTS);
    await pending;
    assert.equal(state.get(), null);
  });

  it('같은 계정이 다시 로그인해도(새 세션 번호) 앞 세션의 결과는 보이지 않고, 새 세션은 바로 검색할 수 있다', async () => {
    const api = controllableApi();
    const run = createSearchRunner({ api });
    const state = appState();
    const old = run({ selection: SELECTION, sessionKey: 'a#1', setState: state.set });
    state.set(null);
    const fresh = run({ selection: SELECTION, sessionKey: 'a#2', setState: state.set });
    assert.equal(api.calls.length, 2, '새 세션은 앞 세션의 검색에 막히지 않는다');
    api.calls[0].resolve({ recommendations: [{ rank: 1, music: {}, artist: {} }] });
    await old;
    assert.equal(stateFor(state.get(), 'a#1'), null);
    assert.equal(stateFor(state.get(), 'a#2').last, null);
    api.calls[1].resolve(RESULTS);
    await fresh;
    assert.equal(stateFor(state.get(), 'a#2').last.results, RESULTS);
  });
});

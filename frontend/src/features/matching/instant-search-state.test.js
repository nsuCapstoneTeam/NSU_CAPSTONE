// 즉시 추천 상태 보관 규칙 테스트 (실행: node --test src/features/matching/instant-search-state.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { finishSearch, saveDraft, startSearch, stateFor } from './instant-search-state.js';

const LAST = { selection: { mood: 'CALM' }, body: { mood: 'CALM' }, results: { recommendations: [] }, searchedAt: 1 };

describe('계정별 상태', () => {
  it('다른 계정의 상태는 없는 것으로 본다', () => {
    const a = saveDraft(null, 'user-a', { mood: 'CALM' });
    assert.equal(stateFor(a, 'user-b'), null);
    assert.deepEqual(stateFor(a, 'user-a').draft, { mood: 'CALM' });
  });
  it('다른 계정이 조건을 고르면 앞 계정의 상태를 이어받지 않는다', () => {
    const a = { ...saveDraft(null, 'user-a', { mood: 'CALM' }), last: LAST };
    const b = saveDraft(a, 'user-b', { tempo: 'FAST' });
    assert.equal(b.accountKey, 'user-b');
    assert.equal(b.last, null);
  });
});

describe('고르던 조건 (검색하지 않아도 남음)', () => {
  it('검색 전 고른 조건과, 검색 뒤 바꾼 조건이 결과와 따로 남는다', () => {
    let state = saveDraft(null, 'a', { mood: 'CALM' });
    state = { ...state, last: LAST };
    state = saveDraft(state, 'a', { mood: 'ENERGETIC' });
    assert.deepEqual(state.draft, { mood: 'ENERGETIC' });
    assert.equal(state.last, LAST);
  });
});

describe('진행 중인 검색 (화면 밖에서 보관)', () => {
  it('진행 중이면 두 번째 시작을 받지 않는다', () => {
    const first = startSearch(null, 'a', 1);
    assert.deepEqual(first.pending, { id: 1 });
    assert.equal(startSearch(first, 'a', 2), first);
  });
  it('끝나면 진행 중 표시를 지우고 결과를 남긴다', () => {
    const done = finishSearch(startSearch(null, 'a', 1), 'a', 1, { last: LAST, failure: null });
    assert.equal(done.pending, null);
    assert.equal(done.last, LAST);
  });
  it('실패도 진행 중 표시를 지우고 안내를 남긴다', () => {
    const failed = finishSearch(startSearch(null, 'a', 1), 'a', 1, { failure: { code: 'RECOMMENDATION_TIMEOUT', text: 't' } });
    assert.equal(failed.pending, null);
    assert.equal(failed.failure.code, 'RECOMMENDATION_TIMEOUT');
  });
});

describe('계정이 바뀐 뒤 늦게 온 응답', () => {
  it('B 계정이 새로 검색 중이면 A의 늦은 응답은 버린다', () => {
    const a = startSearch(null, 'a', 1);
    const b = startSearch(a, 'b', 2);
    assert.equal(finishSearch(b, 'a', 1, { last: LAST }), b);
  });
  it('B가 고르기만 했어도 A의 늦은 응답은 버린다', () => {
    const a = startSearch(null, 'a', 1);
    const b = saveDraft(a, 'b', { mood: 'CALM' });
    assert.equal(finishSearch(b, 'a', 1, { last: LAST }), b);
  });
  it('B가 아무것도 하지 않았으면 A의 상태로만 남고 B에게는 보이지 않는다', () => {
    const done = finishSearch(startSearch(null, 'a', 1), 'a', 1, { last: LAST });
    assert.equal(stateFor(done, 'b'), null);
  });
  it('같은 계정이라도 다른 요청 번호의 응답은 반영하지 않는다', () => {
    const state = startSearch(null, 'a', 2);
    assert.equal(finishSearch(state, 'a', 1, { last: LAST }), state);
  });
});

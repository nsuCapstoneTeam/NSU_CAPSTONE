// 게시글 작성 키 테스트 (실행: node --test src/features/board/board-draft.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { DRAFT_KEY, createDraftStore } from './board-draft.js';

function memoryStorage() {
  const map = new Map();
  return {
    map,
    failWrite: false,
    failRemove: false,
    getItem: (k) => (map.has(k) ? map.get(k) : null),
    setItem(k, v) {
      if (this.failWrite) throw new Error('quota');
      map.set(k, String(v));
    },
    removeItem(k) {
      if (this.failRemove) throw new Error('blocked');
      map.delete(k);
    },
  };
}
const ids = ['3B9D6F2A-8C41-4E57-A0D3-7E2F19C4B685', '11111111-2222-4333-8444-555555555555'];
const make = (storage) => {
  const queue = [...ids];
  return createDraftStore(() => storage, () => queue.shift());
};
const A = { category: 'FREE', title: '제목', body: '내용' };
const B = { category: 'FREE', title: '고친 제목', body: '내용' };
const stored = (storage) => JSON.parse(storage.getItem(DRAFT_KEY));

describe('createDraftStore', () => {
  it('보내기 직전에 소문자 키를 만들고 계정·본문과 함께 잠가 둔다 (응답 전에 새로고침해도 잠김)', () => {
    const storage = memoryStorage();
    const draft = make(storage).prepare('u1', A);
    assert.equal(draft.key, ids[0].toLowerCase());
    assert.deepEqual(stored(storage), { key: draft.key, userId: 'u1', body: A, locked: true });
    assert.equal(make(storage).restore('u1').locked, true);
  });
  it('저장되지 않았음이 확정되면(unlock) 같은 키로 본문을 바꿔 보낼 수 있다', () => {
    const store = make(memoryStorage());
    const first = store.prepare('u1', A);
    store.unlock('u1', first.key);
    const second = store.prepare('u1', B);
    assert.equal(second.key, first.key);
    assert.deepEqual(second.body, B);
  });
  it('잠긴 키는 저장된 본문 그대로 다시 보낸다', () => {
    const store = make(memoryStorage());
    store.prepare('u1', A);
    const again = store.prepare('u1', B);
    assert.deepEqual(again.body, A);
    assert.equal(again.locked, true);
  });
  it('lock·unlock·discard는 그 계정·키의 초안에만 적용한다 (다른 계정의 늦은 응답)', () => {
    const storage = memoryStorage();
    const store = make(storage);
    const a = store.prepare('u1', A);
    store.discard();
    const b = store.prepare('u2', B);
    store.unlock('u2', b.key);
    store.lock('u1', a.key);
    assert.equal(store.restore('u2').locked, false);
    store.discard('u1', a.key);
    assert.equal(store.restore('u2').key, b.key);
    store.discard('u2', b.key);
    assert.equal(store.restore('u2'), null);
  });
  it('다른 계정이면 버린다', () => {
    const storage = memoryStorage();
    make(storage).prepare('u1', A);
    const store = make(storage);
    assert.equal(store.restore('u2'), null);
    assert.equal(storage.getItem(DRAFT_KEY), null);
  });
  it('버리면 다음 글은 새 키', () => {
    const store = make(memoryStorage());
    const first = store.prepare('u1', A).key;
    store.discard();
    assert.notEqual(store.prepare('u1', A).key, first);
  });
  it('저장소 쓰기가 실패해도 이 탭은 최신 본문을 잠근다', () => {
    const storage = memoryStorage();
    const store = make(storage);
    const first = store.prepare('u1', A);
    store.unlock('u1', first.key);
    storage.failWrite = true;
    store.prepare('u1', B);
    store.lock('u1', first.key);
    assert.deepEqual(store.restore('u1').body, B);
    assert.deepEqual(store.prepare('u1', A).body, B);
  });
  it('저장소에서 지우지 못해도 이 탭에서는 다시 열리지 않고, 실패를 알린다', () => {
    const storage = memoryStorage();
    const store = make(storage);
    store.prepare('u1', A);
    storage.failRemove = true;
    assert.equal(store.discard(), false);
    assert.equal(store.restore('u1'), null);
  });
  it('저장소에 닿지 못하면 discard가 false를 돌려준다 (지웠다고 하지 않음)', () => {
    const blocked = createDraftStore(
      () => {
        throw new Error('blocked');
      },
      () => ids[0],
    );
    blocked.prepare('u1', A);
    assert.equal(blocked.discard(), false);
    assert.equal(blocked.restore('u1'), null);
    const missing = createDraftStore(() => null, () => ids[0]);
    missing.prepare('u1', A);
    assert.equal(missing.discard(), false);
  });
  it('처음 읽을 때 저장소에 닿지 못하면 남은 초안이 있는지 모른다고(unknown) 알리고, 지우기에 성공하면 풀린다', () => {
    const storage = memoryStorage();
    make(storage).prepare('u1', A);
    let reachable = false;
    const store = createDraftStore(
      () => {
        if (!reachable) throw new Error('blocked');
        return storage;
      },
      () => ids[1],
    );
    assert.equal(store.restore('u1'), null);
    assert.equal(store.unknown(), true);
    assert.equal(store.discard(), false);
    assert.equal(store.unknown(), true);
    reachable = true;
    assert.equal(store.discard(), true);
    assert.equal(store.unknown(), false);
    assert.equal(storage.getItem(DRAFT_KEY), null);
  });
  it('읽기 전에 지우기가 실패해도(로그아웃 때 등) 남은 초안이 있는지 모른다고 기억한다', () => {
    const storage = memoryStorage();
    make(storage).prepare('u1', A);
    let reachable = false;
    const store = createDraftStore(
      () => {
        if (!reachable) throw new Error('blocked');
        return storage;
      },
      () => ids[1],
    );
    assert.equal(store.discard(), false);
    assert.equal(store.unknown(), true);
    reachable = true;
    assert.equal(store.restore('u1'), null);
    assert.equal(store.unknown(), true);
    assert.equal(store.discard(), true);
    assert.equal(store.unknown(), false);
    assert.equal(storage.getItem(DRAFT_KEY), null);
  });
  it('지우기가 예외를 내도 모른다고 기억한다', () => {
    const storage = memoryStorage();
    const store = make(storage);
    store.prepare('u1', A);
    storage.failRemove = true;
    assert.equal(store.discard(), false);
    assert.equal(store.unknown(), true);
  });
  it('저장값이 깨진 것(JSON 오류)은 모르는 것이 아니라 없는 것으로 본다', () => {
    const storage = memoryStorage();
    storage.setItem(DRAFT_KEY, '{');
    const store = make(storage);
    assert.equal(store.restore('u1'), null);
    assert.equal(store.unknown(), false);
  });
  it('저장소를 아예 못 써도 이 탭에서는 같은 키', () => {
    const store = createDraftStore(
      () => {
        throw new Error('blocked');
      },
      () => ids[0],
    );
    const first = store.prepare('u1', A).key;
    assert.equal(store.prepare('u1', B).key, first);
  });
  it('형식이 틀린 저장값은 무시한다', () => {
    const storage = memoryStorage();
    storage.setItem(DRAFT_KEY, JSON.stringify({ key: 'nope', userId: 'u1', body: A, locked: false }));
    assert.equal(make(storage).restore('u1'), null);
  });
});

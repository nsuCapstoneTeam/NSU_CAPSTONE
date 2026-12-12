// 게시글 작성 키 테스트 (실행: node --test src/features/board/board-draft.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { DRAFT_KEY, createDraftStore } from './board-draft.js';

function memoryStorage() {
  const map = new Map();
  return {
    map,
    getItem: (k) => (map.has(k) ? map.get(k) : null),
    setItem: (k, v) => map.set(k, String(v)),
    removeItem: (k) => map.delete(k),
  };
}
const ids = ['3B9D6F2A-8C41-4E57-A0D3-7E2F19C4B685', '11111111-2222-4333-8444-555555555555'];
const make = (storage) => {
  const queue = [...ids];
  return createDraftStore(() => storage, () => queue.shift());
};
const A = { category: 'FREE', title: '제목', body: '내용' };
const B = { category: 'FREE', title: '고친 제목', body: '내용' };

describe('createDraftStore', () => {
  it('처음 보낼 때 소문자 키를 만들고 계정·본문과 함께 둔다', () => {
    const storage = memoryStorage();
    const draft = make(storage).prepare('u1', A);
    assert.equal(draft.key, ids[0].toLowerCase());
    assert.deepEqual(JSON.parse(storage.getItem(DRAFT_KEY)), { key: draft.key, userId: 'u1', body: A, locked: false });
  });
  it('잠기지 않은 키는 같은 키로 본문만 바꾼다 (400 뒤 고쳐 보냄)', () => {
    const store = make(memoryStorage());
    const first = store.prepare('u1', A);
    const second = store.prepare('u1', B);
    assert.equal(second.key, first.key);
    assert.deepEqual(second.body, B);
  });
  it('잠긴 키는 저장된 본문 그대로 다시 보낸다', () => {
    const store = make(memoryStorage());
    store.prepare('u1', A);
    store.lock();
    const again = store.prepare('u1', B);
    assert.deepEqual(again.body, A);
    assert.equal(again.locked, true);
  });
  it('새로고침 뒤에도 같은 키 (저장소에서 되살림)', () => {
    const storage = memoryStorage();
    const key = make(storage).prepare('u1', A).key;
    assert.equal(make(storage).restore('u1').key, key);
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
  it('저장소를 못 써도 이 탭에서는 같은 키', () => {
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

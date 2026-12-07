// 다시 확인할 본인확인 시도 보관 테스트 (실행: node --test src/features/identity-verification/pending-attempt.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { PENDING_KEY, createPendingAttempt } from './pending-attempt.js';

const ID = '01937a5e8c2b7e419a7d4f1c2b3e5d6a';
const NOW = Date.parse('2026-12-07T20:00:00+09:00');

function memoryStorage() {
  const map = new Map();
  return {
    map,
    getItem: (key) => (map.has(key) ? map.get(key) : null),
    setItem: (key, value) => map.set(key, String(value)),
    removeItem: (key) => map.delete(key),
  };
}

describe('계정별 보관 (계약 08 §4.1 401, §6)', () => {
  it('저장한 계정만 다시 읽는다', () => {
    const storage = memoryStorage();
    const pending = createPendingAttempt(() => storage, () => NOW);
    pending.save('user-a', { id: ID, expiresAt: '2026-12-07T20:10:00+09:00' });
    assert.deepEqual(pending.read('user-a'), { id: ID, expiresAt: '2026-12-07T20:10:00+09:00' });
    assert.equal(pending.read('user-b'), null);
    assert.equal(pending.read(null), null);
  });

  it('expiresAt이 지났으면 지우고 null이다', () => {
    const storage = memoryStorage();
    const pending = createPendingAttempt(() => storage, () => NOW);
    pending.save('user-a', { id: ID, expiresAt: '2026-12-07T19:59:59+09:00' });
    assert.equal(pending.read('user-a'), null);
    assert.equal(storage.map.has(PENDING_KEY), false);
  });

  it('expiresAt을 모르면(모바일에서 돌아옴) 그대로 둔다. 만료는 서버가 판정한다', () => {
    const storage = memoryStorage();
    const pending = createPendingAttempt(() => storage, () => NOW);
    pending.save('user-a', { id: ID, expiresAt: null });
    assert.deepEqual(pending.read('user-a'), { id: ID, expiresAt: null });
  });

  it('지우면 없어지고, 계정이나 ID를 모르면 저장하지 않는다', () => {
    const storage = memoryStorage();
    const pending = createPendingAttempt(() => storage, () => NOW);
    pending.save(null, { id: ID });
    pending.save('user-a', { id: '' });
    assert.equal(storage.map.size, 0);
    pending.save('user-a', { id: ID });
    pending.clear();
    assert.equal(pending.read('user-a'), null);
  });

  it('깨진 값이나 저장소를 못 쓰는 환경에서도 오류 없이 null이다', () => {
    const storage = memoryStorage();
    storage.setItem(PENDING_KEY, '{not json');
    assert.equal(createPendingAttempt(() => storage, () => NOW).read('user-a'), null);
    const broken = createPendingAttempt(() => {
      throw new Error('blocked');
    });
    broken.save('user-a', { id: ID });
    assert.equal(broken.read('user-a'), null);
    broken.clear();
  });
});

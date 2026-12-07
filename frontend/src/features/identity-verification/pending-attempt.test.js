// 다시 확인할 본인확인 시도 보관 테스트 (실행: node --test src/features/identity-verification/pending-attempt.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { createTokenStore } from '../auth/api/auth-token.js';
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
    pending.save({ userId: 'user-a', id: ID, expiresAt: '2026-12-07T20:10:00+09:00' });
    assert.deepEqual(pending.read('user-a'), { userId: 'user-a', id: ID, expiresAt: '2026-12-07T20:10:00+09:00' });
    assert.equal(pending.read('user-b'), null);
    assert.equal(pending.read(null), null);
  });

  it('expiresAt이 지났으면 지우고 null이다', () => {
    const storage = memoryStorage();
    const pending = createPendingAttempt(() => storage, () => NOW);
    pending.save({ userId: 'user-a', id: ID, expiresAt: '2026-12-07T19:59:59+09:00' });
    assert.equal(pending.read('user-a'), null);
    assert.equal(storage.map.has(PENDING_KEY), false);
  });

  it('expiresAt을 모르면(모바일에서 돌아옴) 그대로 둔다. 만료는 서버가 판정한다', () => {
    const storage = memoryStorage();
    const pending = createPendingAttempt(() => storage, () => NOW);
    pending.save({ userId: 'user-a', id: ID, expiresAt: null });
    assert.deepEqual(pending.read('user-a'), { userId: 'user-a', id: ID, expiresAt: null });
  });

  it('지우면 없어지고, 계정이나 ID를 모르면 저장하지 않는다', () => {
    const storage = memoryStorage();
    const pending = createPendingAttempt(() => storage, () => NOW);
    pending.save({ userId: null, id: ID });
    pending.save({ userId: 'user-a', id: '' });
    assert.equal(storage.map.size, 0);
    pending.save({ userId: 'user-a', id: ID });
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
    broken.save({ userId: 'user-a', id: ID });
    assert.equal(broken.read('user-a'), null);
    broken.clear();
  });
});

describe('창을 여는 동안 출입증이 만료될 때 (CodeRabbit 리뷰)', () => {
  it('시작할 때 붙인 계정으로 저장하고, 같은 계정이 다시 로그인하면 이어 간다', () => {
    let clock = NOW;
    const session = memoryStorage();
    const tokens = createTokenStore(() => session, () => clock);
    const store = memoryStorage();
    const pending = createPendingAttempt(() => store, () => clock);
    tokens.save({ accessToken: 't', expiresIn: 1800, userId: 'user-a', role: 'ARTIST' });

    // 시작: 이때의 계정을 시도에 붙인다
    const attempt = { userId: tokens.read()?.userId ?? null, id: ID, expiresAt: '2026-12-07T20:40:00+09:00' };
    // 창을 여는 동안 30분이 지나 출입증이 만료됨 → 완료가 401
    clock = NOW + 31 * 60 * 1000;
    assert.equal(tokens.read(), null);
    pending.save(attempt);

    // 다른 계정에는 보이지 않고, 같은 계정이 다시 로그인하면 같은 ID가 남아 있다
    tokens.save({ accessToken: 't2', expiresIn: 1800, userId: 'user-b', role: 'ARTIST' });
    assert.equal(pending.read(tokens.read().userId), null);
    tokens.save({ accessToken: 't3', expiresIn: 1800, userId: 'user-a', role: 'ARTIST' });
    assert.deepEqual(pending.read(tokens.read().userId), { userId: 'user-a', id: ID, expiresAt: '2026-12-07T20:40:00+09:00' });
  });
});

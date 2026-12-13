// 관심 아티스트 쓰기 진행 상태 테스트 (실행: node --test src/features/my-page/saved-writes.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { createWriteTracker } from './saved-writes.js';

describe('createWriteTracker', () => {
  it('같은 아티스트의 쓰기는 앞 쓰기가 끝나야 다시 시작한다', () => {
    const writes = createWriteTracker();
    assert.equal(writes.start('A', 'x'), true);
    assert.equal(writes.start('A', 'x'), false);
    writes.finish('x');
    assert.equal(writes.start('A', 'x'), true);
  });
  it('계정이 바뀌어도 앞 계정의 쓰기는 새 계정의 목록 읽기를 미루지 않는다', () => {
    const writes = createWriteTracker();
    writes.start('A', 'x');
    assert.equal(writes.busyFor('A'), true);
    assert.equal(writes.busyFor('B'), false);
    assert.equal(writes.pendingFor('B', 'x'), false);
    assert.equal(writes.pendingFor('A', 'x'), true);
  });
  it('새 계정의 쓰기가 끝나면 그 계정은 다시 비어 있다 (미뤄 둔 읽기를 실행할 때)', () => {
    const writes = createWriteTracker();
    writes.start('A', 'x');
    writes.start('B', 'y');
    writes.finish('y');
    assert.equal(writes.busyFor('B'), false);
    assert.equal(writes.busyFor('A'), true);
    assert.deepEqual(writes.snapshot(), [['x', 'A']]);
  });
});

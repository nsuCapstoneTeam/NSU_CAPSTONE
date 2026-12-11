import { test } from 'node:test';
import assert from 'node:assert/strict';
import { BOARD_STEPS, PHASE_MS, boardFrame, boardTimes, slotState } from './condition-board-steps.js';
import { SAMPLE_PICKS, joinPieces, sampleSelection, sampleSentencePieces } from './matching-sample.js';

test('낱말 조각을 이으면 고른 개수마다 화면 문장과 같다', () => {
  for (let count = 0; count <= SAMPLE_PICKS.length; count += 1) {
    assert.equal(joinPieces(sampleSentencePieces(count)), sampleSelection(count).sentence);
  }
});

test('고른 낱말은 칸 번호와 함께 한 번씩만 들어간다', () => {
  const slots = sampleSentencePieces(SAMPLE_PICKS.length).filter((p) => p.slot !== undefined).map((p) => p.slot);
  assert.deepEqual([...slots].sort(), [0, 1, 2, 3, 4]);
});

test('칩마다 이동, 누름, 날아감, 꽂힘 순서로 진행한다', () => {
  assert.deepEqual(boardFrame(0), { count: 0, pick: null, phase: 'idle' });
  assert.deepEqual(boardFrame(1), { count: 0, pick: 0, phase: 'move' });
  assert.deepEqual(boardFrame(2), { count: 1, pick: 0, phase: 'lift' });
  assert.deepEqual(boardFrame(4), { count: 1, pick: 0, phase: 'land' });
  assert.deepEqual(boardFrame(5), { count: 1, pick: 1, phase: 'move' });
  assert.deepEqual(boardFrame(BOARD_STEPS + 1), { count: 5, pick: null, phase: 'done' });
});

test('들어오는 칸만 빈 자리였다가 꽂히고, 나머지는 자리 잡은 모습', () => {
  assert.equal(slotState(boardFrame(2), 0), 'pending');
  assert.equal(slotState(boardFrame(3), 0), 'pending');
  assert.equal(slotState(boardFrame(4), 0), 'landed');
  assert.equal(slotState(boardFrame(5), 0), 'set');
  assert.equal(slotState(boardFrame(7), 0), 'set');
});

test('넘어가는 시각은 단계 시간만큼 늘어난다', () => {
  const times = boardTimes(1000);
  assert.equal(times.length, BOARD_STEPS + 1);
  assert.equal(times[0], 1000);
  assert.equal(times[1] - times[0], PHASE_MS.move);
  assert.ok(times.every((t, i) => i === 0 || t > times[i - 1]));
});

import { test } from 'node:test';
import assert from 'node:assert/strict';
import { BOARD_STEPS, NOTE_MAX_STEP, PHASE_MS, boardFrame, boardTimes, staffCount, staffOffset } from './condition-board-steps.js';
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

test('칩마다 이동, 누름, 날아감, 내려앉음 뒤 돌며 모이고 문장이 나온다', () => {
  assert.deepEqual(boardFrame(0), { count: 0, pick: null, phase: 'idle' });
  assert.deepEqual(boardFrame(1), { count: 0, pick: 0, phase: 'move' });
  assert.deepEqual(boardFrame(2), { count: 1, pick: 0, phase: 'lift' });
  assert.deepEqual(boardFrame(4), { count: 1, pick: 0, phase: 'land' });
  assert.deepEqual(boardFrame(5), { count: 1, pick: 1, phase: 'move' });
  assert.deepEqual(boardFrame(BOARD_STEPS + 1), { count: 5, pick: null, phase: 'gather' });
  assert.deepEqual(boardFrame(BOARD_STEPS + 2), { count: 5, pick: null, phase: 'reveal' });
  assert.deepEqual(boardFrame(BOARD_STEPS + 3), { count: 5, pick: null, phase: 'done' });
});

test('누르는 순간 오선의 음표들이 새 개수로 비켜 서고, 내려앉으면 하나 늘어난다', () => {
  assert.deepEqual(staffCount(boardFrame(5)), { onStaff: 1, spread: 1 });
  assert.deepEqual(staffCount(boardFrame(6)), { onStaff: 1, spread: 2 });
  assert.deepEqual(staffCount(boardFrame(7)), { onStaff: 1, spread: 2 });
  assert.deepEqual(staffCount(boardFrame(8)), { onStaff: 2, spread: 2 });
  assert.deepEqual(staffCount(boardFrame(BOARD_STEPS + 1)), { onStaff: 0, spread: 0 });
});

test('음표 간격은 오선 너비를 나누되 최대 96px이고, 무리는 가운데에 놓인다', () => {
  assert.equal(staffOffset(0, 1, 520), 0);
  assert.deepEqual([0, 1].map((k) => staffOffset(k, 2, 520)), [-NOTE_MAX_STEP / 2, NOTE_MAX_STEP / 2]);
  const five = [0, 1, 2, 3, 4].map((k) => staffOffset(k, 5, 520));
  assert.equal(five[2], 0);
  assert.equal(five[1] - five[0], NOTE_MAX_STEP);
  const seven = [0, 6].map((k) => staffOffset(k, 7, 520));
  assert.ok(seven[1] - seven[0] <= 520 - 60);
  assert.ok((seven[1] - seven[0]) / 6 < NOTE_MAX_STEP);
});

test('넘어가는 시각은 단계 시간만큼 늘어난다', () => {
  const times = boardTimes(1000);
  assert.equal(times.length, BOARD_STEPS + 3);
  assert.equal(times[0], 1000);
  assert.equal(times[1] - times[0], PHASE_MS.move);
  assert.equal(times.at(-2) - times.at(-3), PHASE_MS.gather);
  assert.equal(times.at(-1) - times.at(-2), PHASE_MS.reveal);
  assert.ok(times.every((t, i) => i === 0 || t > times[i - 1]));
});

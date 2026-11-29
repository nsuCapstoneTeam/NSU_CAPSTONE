import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MATCHING_SAMPLE } from './matching-sample.js';
import {
  CONDITION_ANGLE,
  SONG_OFFSETS,
  barMs,
  beatCells,
  beatX,
  polar,
  polyline,
  scaleY,
  waveY,
} from './matching-charts.js';

test('방향 그림: 오른쪽은 0도, 위쪽은 90도', () => {
  assert.deepEqual(polar([0, 0], 0, 10), [10, 0]);
  assert.deepEqual(polar([0, 0], 90, 10), [0, -10]);
});

test('순위가 내려갈수록 조건 화살표에서 더 벌어진다', () => {
  const gaps = SONG_OFFSETS.map(Math.abs);
  assert.ok(gaps.every((g, i) => i === 0 || g > gaps[i - 1]));
  assert.ok(SONG_OFFSETS.every((o) => CONDITION_ANGLE + o > 0 && CONDITION_ANGLE + o < 90));
});

test('물결은 1·5·9·13칸에서 꼭대기에 닿는다', () => {
  for (const p of [1, 5, 9, 13]) assert.equal(waveY(p, 100, 20), 80);
  assert.equal(waveY(3, 100, 20), 120);
});

test('칸 위치는 0.5칸 앞부터 16.5칸까지 펼쳐진다', () => {
  assert.equal(beatX(0.5, 0, 160), 0);
  assert.equal(beatX(16.5, 0, 160), 160);
  assert.equal(beatX(1, 0, 160), 5);
});

test('홈 예시 곡은 한 마디에 박이 10번', () => {
  assert.equal(beatCells(MATCHING_SAMPLE.beats).length, 10);
  assert.equal(beatCells([1, 0, 1])[1], 3);
});

test('BPM 98이면 한 마디(4박)가 약 2.4초', () => {
  assert.equal(barMs(98), 2449);
});

test('세로 눈금과 꺾은선', () => {
  assert.equal(scaleY(90, 60, 90, 0, 120), 0);
  assert.equal(scaleY(60, 60, 90, 0, 120), 120);
  assert.equal(polyline([[1, 2], [3, 4]]), 'M1 2 L3 4');
});

import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MATCHING_SAMPLE } from './matching-sample.js';
import { CONDITION_ANGLE, SONG_OFFSETS, polar, polyline, scaleY } from './matching-charts.js';

test('방향 그림: 오른쪽은 0도, 위쪽은 90도', () => {
  assert.deepEqual(polar([0, 0], 0, 10), [10, 0]);
  assert.deepEqual(polar([0, 0], 90, 10), [0, -10]);
});

test('순위가 내려갈수록 조건 화살표에서 더 벌어진다', () => {
  const gaps = SONG_OFFSETS.map(Math.abs);
  assert.ok(gaps.every((g, i) => i === 0 || g > gaps[i - 1]));
  assert.ok(SONG_OFFSETS.every((o) => CONDITION_ANGLE + o > 0 && CONDITION_ANGLE + o < 90));
});

test('예시 검색 문구는 고른 조건의 영어 문구를 문장 틀 순서로 잇는다', () => {
  const english = Object.fromEntries(MATCHING_SAMPLE.conditions.map(([label, , phrase]) => [label, phrase]));
  const order = ['분위기', '템포', '장르', '보컬', '행사 종류'];
  const at = order.map((label) => MATCHING_SAMPLE.keyphrase.indexOf(english[label]));
  assert.ok(at.every((i) => i >= 0));
  assert.ok(at.every((i, n) => n === 0 || i > at[n - 1]));
  assert.ok(MATCHING_SAMPLE.keyphrase.includes(' music '));
});

test('세로 눈금과 꺾은선', () => {
  assert.equal(scaleY(90, 60, 90, 0, 120), 0);
  assert.equal(scaleY(60, 60, 90, 0, 120), 120);
  assert.equal(polyline([[1, 2], [3, 4]]), 'M1 2 L3 4');
});

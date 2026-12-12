import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MATCHING_SAMPLE } from './matching-sample.js';
import {
  CONDITION_ANGLE,
  NEEDLE_MS,
  NEEDLE_START,
  SONG_OFFSETS,
  TOUR_HOLD_MS,
  TOUR_MOVE_MS,
  TOUR_MS,
  TOUR_RANKS,
  needleAngle,
  needleTour,
  polar,
  polyline,
  rankAngle,
  scaleY,
  wrapWords,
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

test('예시 검색 문구는 고른 조건의 영어 문구를 문장 틀 순서로 잇는다', () => {
  const english = Object.fromEntries(MATCHING_SAMPLE.conditions.map(([label, , phrase]) => [label, phrase]));
  // 문장 틀: [분위기] [템포] [연주곡] [장르들] music [보컬] [for 행사 종류]. 예시는 템포를 고르지 않고(준비 중) 보컬이 연주곡이라 장르 앞
  const order = ['분위기', '보컬', '장르', '행사 종류'];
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

test('1위 화살표는 계기판 바늘처럼 위에서 내려와 조금 지나쳤다 제자리에 멈춘다', () => {
  const end = CONDITION_ANGLE + SONG_OFFSETS[0];
  assert.equal(needleAngle(0), NEEDLE_START);
  assert.equal(needleAngle(NEEDLE_MS), end);
  assert.equal(needleAngle(NEEDLE_MS * 3), end);
  const path = Array.from({ length: 41 }, (_, i) => needleAngle((NEEDLE_MS * i) / 40));
  const lowest = Math.min(...path);
  assert.ok(lowest < end && lowest > CONDITION_ANGLE, `${lowest}`);
});

test('긴 문구는 낱말 단위로 줄을 나누고, 넘치면 마지막 줄에 …를 붙인다', () => {
  assert.deepEqual(wrapWords('a bb ccc', 20, 3), ['a bb ccc']);
  assert.deepEqual(wrapWords('aaaa bbbb cccc dddd', 9, 2), ['aaaa bbbb', 'cccc dddd']);
  assert.deepEqual(wrapWords('aaaa bbbb cccc dddd eeee', 9, 2), ['aaaa bbbb', 'cccc dddd …']);
  const lines = wrapWords(MATCHING_SAMPLE.keyphrase, 17, 3);
  assert.equal(lines.length, 3);
  assert.ok(lines.at(-1).endsWith('…'));
});

test('계기판 바늘은 5위부터 2위까지 들렀다가 1위에 멈춘다', () => {
  assert.deepEqual(needleTour(0), { angle: NEEDLE_START, rank: null });
  const stops = TOUR_RANKS.map((rank, i) => needleTour(i * (TOUR_MOVE_MS + TOUR_HOLD_MS) + TOUR_MOVE_MS + 10));
  assert.deepEqual(
    stops.map((s) => s.rank),
    [5, 4, 3, 2, 1],
  );
  stops.forEach((s) => assert.equal(s.angle, rankAngle(s.rank)));
  assert.deepEqual(needleTour(TOUR_MS), { angle: rankAngle(1), rank: 1 });
  assert.deepEqual(needleTour(TOUR_MS * 2), { angle: rankAngle(1), rank: 1 });
  // 조건 화살표 양쪽을 오가며 점점 가까워짐
  const gaps = TOUR_RANKS.map((r) => rankAngle(r) - CONDITION_ANGLE);
  gaps.slice(1).forEach((g, i) => {
    assert.ok(Math.abs(g) < Math.abs(gaps[i]));
    assert.ok(Math.sign(g) !== Math.sign(gaps[i]));
  });
  // 움직이는 동안은 순위 없음
  assert.equal(needleTour(TOUR_MOVE_MS / 2).rank, null);
});

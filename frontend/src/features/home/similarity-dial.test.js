import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MATCHING_SAMPLE as SAMPLE } from './matching-sample.js';
import {
  AUDIO_SIGN_Y,
  DIAL_HUB_RADIUS,
  DIAL_NEEDLE_END,
  DIAL_RADIUS,
  SIGN_H,
  SIGN_W,
  SIGN_X,
  TEXT_SIGN_Y,
  arrowHead,
  dialNeedle,
  keywordChips,
  rankTicks,
} from './similarity-dial.js';
import { DIAL_CD_RADIUS, DIAL_CENTER, STAGE_HEIGHT, STAGE_WIDTH } from './turntable-scenes.js';

test('화살표와 눈금은 CD 테두리 안쪽에 있다', () => {
  assert.ok(DIAL_RADIUS + 30 < DIAL_CD_RADIUS);
  assert.ok(DIAL_HUB_RADIUS < DIAL_RADIUS);
});

test('1~10위 눈금은 무대 안에 있고, 1위 칸은 바늘이 멈추는 자리다', () => {
  const ticks = rankTicks();
  assert.deepEqual(
    ticks.map((t) => t.rank),
    [1, 2, 3, 4, 5, 6, 7, 8, 9, 10],
  );
  const { top } = dialNeedle(DIAL_NEEDLE_END);
  assert.deepEqual(ticks[0].dot, top);
  ticks.forEach(({ dot, label }, i) => {
    assert.ok(label[0] > 0 && label[0] < STAGE_WIDTH && label[1] > 45 && label[1] < STAGE_HEIGHT);
    if (i > 0) assert.ok(Math.hypot(dot[0] - top[0], dot[1] - top[1]) > 30);
  });
});

test('고른 키워드 칩은 두 줄로, 인코더 간판 위 가운데에 놓인다', () => {
  const chips = keywordChips(SAMPLE.keywords);
  assert.equal(chips.length, SAMPLE.keywords.length);
  const ys = [...new Set(chips.map((c) => c.y))];
  assert.equal(ys.length, 2);
  chips.forEach((c) => {
    assert.ok(c.y + 34 < TEXT_SIGN_Y - SIGN_H / 2);
    assert.ok(c.x > SIGN_X - 150 && c.x + c.w < SIGN_X + 150);
  });
});

test('두 인코더 간판은 CD 가운데보다 왼쪽에 있다', () => {
  assert.ok(SIGN_X + SIGN_W / 2 < DIAL_CENTER[0] - DIAL_HUB_RADIUS);
  assert.ok(TEXT_SIGN_Y < AUDIO_SIGN_Y);
});

test('화살촉 끝은 tip이고 방향 반대쪽으로 벌어진다', () => {
  const [tip, b1, b2] = arrowHead([10, 10], [1, 0], 5)
    .split(' ')
    .map((p) => p.split(',').map(Number));
  assert.deepEqual(tip, [10, 10]);
  assert.ok(b1[0] < 10 && b2[0] < 10);
  assert.equal(b1[0], b2[0]);
});

test('바늘이 조건 화살표 아래로 가면 곡 이름과 θ 호도 반대쪽으로 놓인다', () => {
  const up = dialNeedle(DIAL_NEEDLE_END);
  const down = dialNeedle(29);
  assert.equal(up.anchor, 'end');
  assert.equal(up.arcSweep, 0);
  assert.equal(down.anchor, 'start');
  assert.equal(down.arcSweep, 1);
  assert.ok(down.label[0] > DIAL_CENTER[0] && down.label[1] > up.label[1]);
});

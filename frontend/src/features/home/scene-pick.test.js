import test from 'node:test';
import assert from 'node:assert/strict';
import { SCENE_LINE, pickScene } from './scene-pick.js';

const LINE = 900 * SCENE_LINE;

test('기준선을 넘은 글 블록 중 마지막 장면을 고른다', () => {
  // 0·1은 위로 지나갔고, 2는 기준선 위, 3은 아직 아래
  assert.equal(pickScene([-1200, -300, 400, 1300, 2300, 3300], LINE), 2);
});

test('다음 글이 기준선에 닿기 전에는 앞 장면을 유지한다', () => {
  assert.equal(pickScene([-900, 330, LINE + 1, 1600], LINE), 1);
  assert.equal(pickScene([-900, 330, LINE, 1600], LINE), 2);
});

test('빠르게 내려 중간 장면을 건너뛰어도 지금 위치의 장면을 고른다', () => {
  assert.equal(pickScene([-5000, -4000, -3000, -2000, -1000, 200], LINE), 5);
});

test('아무 글도 기준선을 넘지 않았으면 첫 장면', () => {
  assert.equal(pickScene([700, 1700], LINE), 0);
  assert.equal(pickScene([], LINE), 0);
});

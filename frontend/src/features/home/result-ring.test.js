import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  BACK_OPACITY,
  BACK_SCALE,
  FRONT_SCALE,
  RING_COUNT,
  RING_TILT,
  dwellStart,
  depthLook,
  easeInOut,
  frontIndex,
  ringPlace,
  ringSlot,
  shortestTurn,
  switchFrame,
  turnDuration,
  TURN_MS,
} from './result-ring.js';
import { SCENES, cameraTransform } from './turntable-scenes.js';

const results = SCENES.find((s) => s.key === 'results');

test('앞 곡은 고리 맨 앞, 2위는 오른쪽 앞, 맨 뒤 곡은 반대편에 있다', () => {
  const front = ringSlot(0, 0);
  assert.equal(front.y, 1);
  assert.equal(front.off, 0);
  const second = ringSlot(1, 0);
  assert.ok(second.x > 0 && second.y > 0);
  assert.equal(second.off, 60);
  const last = ringSlot(RING_COUNT - 1, 0);
  assert.ok(last.x < 0 && last.y > 0);
  const far = ringSlot(RING_COUNT / 2, 0);
  assert.equal(far.y, -1);
  assert.equal(far.off, 180);
});

test('한 칸 돌면 2위가 앞으로 오고 1위는 왼쪽 앞으로 빠진다', () => {
  assert.deepEqual(ringSlot(1, 1), ringSlot(0, 0));
  assert.ok(ringSlot(0, 1).x < 0);
  assert.equal(frontIndex(1), 1);
  assert.equal(frontIndex(RING_COUNT), 0);
  assert.equal(frontIndex(-1), RING_COUNT - 1);
});

test('고리는 턴테이블 바닥과 같은 기울기이고, CD는 가까울수록 크고 멀수록 작고 흐리다', () => {
  assert.equal(RING_TILT, 0.5);
  assert.deepEqual(depthLook(1), { scale: FRONT_SCALE, opacity: 1 });
  assert.deepEqual(depthLook(0), { scale: BACK_SCALE, opacity: BACK_OPACITY });
  const nearSide = depthLook(ringSlot(1, 0).depth);
  const farSide = depthLook(ringSlot(2, 0).depth);
  const back = depthLook(ringSlot(RING_COUNT / 2, 0).depth);
  assert.ok(FRONT_SCALE > nearSide.scale && nearSide.scale > farSide.scale && farSide.scale > back.scale);
  assert.ok(nearSide.opacity > farSide.opacity && farSide.opacity > back.opacity);
});

test('고른 곡은 가까운 쪽으로 돌고, 멀수록 조금 더 오래 돈다', () => {
  assert.equal(shortestTurn(0, 2), 2);
  assert.equal(shortestTurn(0, 5), -1);
  assert.equal(shortestTurn(5, 0), 1);
  assert.equal(shortestTurn(7, 1), 0);
  assert.equal(turnDuration(1), TURN_MS);
  assert.equal(turnDuration(-1), TURN_MS);
  assert.ok(turnDuration(3) > turnDuration(2) && turnDuration(2) > TURN_MS);
});

test('카드는 글이 먼저 사라진 뒤 닫히고, 열릴 때는 CD가 왼쪽 끝에서 오른쪽 끝까지 굴러간 뒤 글이 나타난다', () => {
  assert.deepEqual(switchFrame('rest', 0), { open: 1, roll: 1, text: 1, turn: 0, boost: 0 });
  const closingEarly = switchFrame('closing', 0.3);
  assert.equal(closingEarly.open, 1);
  assert.ok(closingEarly.text < 1);
  assert.deepEqual(switchFrame('closing', 1), { open: 0, roll: 0, text: 0, turn: 0, boost: 0 });
  assert.equal(switchFrame('turning', 0.5).turn, 0.5);
  // 열림: CD가 카드 왼쪽 끝에 먼저 오고(open), 오른쪽으로 굴러간 뒤(roll), 글이 나타남(text)
  const atLeft = switchFrame('opening', 0.27);
  assert.ok(atLeft.open === 1 && atLeft.roll === 0 && atLeft.text === 0);
  const rolling = switchFrame('opening', 0.5);
  assert.ok(rolling.roll > 0 && rolling.roll < 1 && rolling.text === 0);
  const rolled = switchFrame('opening', 0.75);
  assert.ok(rolled.roll === 1 && rolled.text === 0);
  assert.deepEqual(switchFrame('opening', 1), { open: 1, roll: 1, text: 1, turn: 1, boost: 0 });
});

test('누른 CD는 닫히는 동안 커지고, 카드가 열리며 카드 안 크기로 이어진다', () => {
  assert.equal(switchFrame('closing', 1, true).boost, 1);
  assert.equal(switchFrame('turning', 0.5, true).boost, 1);
  assert.equal(switchFrame('opening', 1, true).boost, 0);
  assert.equal(switchFrame('closing', 1, false).boost, 0);
});

test('움직임은 천천히 출발해 천천히 멈춘다', () => {
  assert.equal(easeInOut(0), 0);
  assert.equal(easeInOut(1), 1);
  assert.equal(easeInOut(0.5), 0.5);
  assert.ok(easeInOut(0.1) < 0.1 && easeInOut(0.9) > 0.9);
  assert.equal(easeInOut(2), 1);
});

test('고리 가운데는 턴테이블 가운데이고, 옆 CD와 앞 카드가 글 블록과 화면 끝에 닿지 않는다', () => {
  for (const [width, height] of [
    [1440, 900],
    [1280, 800],
    [1024, 768],
    [1920, 1080],
  ]) {
    const view = { width, height };
    const fit = Math.max(width / 1440, height / 900);
    const place = ringPlace(view, fit, cameraTransform(results));
    const textRight = width * 0.08 + Math.min(500, width * 0.4);
    assert.ok(place.cx - place.rx - 80 >= textRight || place.rx === 160, `왼쪽 ${width}`);
    assert.ok(place.cx + place.rx + 80 <= width, `오른쪽 ${width}`);
    assert.ok(place.cx - 240 >= textRight && place.cx + 240 <= width, `카드 ${width}`);
    assert.ok(place.cy + place.ry + 44 + 75 + 18 + 32 <= height, `아래 ${width}`);
  }
  const place = ringPlace({ width: 1440, height: 900 }, 1, cameraTransform(results));
  assert.equal(place.cx, 1010);
  assert.equal(place.cy, 444);
  assert.equal(ringPlace(null, 1, cameraTransform(results)), null);
});

test('낮은 화면에서는 카드와 멈춤 버튼이 화면 안에 들어오게 고리를 줄인다', () => {
  for (const [width, height] of [
    [1920, 600],
    [1440, 700],
  ]) {
    const fit = Math.max(width / 1440, height / 900);
    const place = ringPlace({ width, height }, fit, cameraTransform(results));
    assert.ok(place, `고리 ${width}×${height}`);
    assert.ok(place.cy + place.ry + 44 + 75 + 18 + 32 <= height, `아래 ${width}×${height}`);
  }
});

test('카드나 고리가 들어갈 자리가 없으면 고리 대신 목록을 쓴다(null)', () => {
  for (const [width, height] of [
    [1024, 1366],
    [1440, 420],
  ]) {
    const fit = Math.max(width / 1440, height / 900);
    assert.equal(ringPlace({ width, height }, fit, cameraTransform(results)), null, `${width}×${height}`);
  }
});

test('멈춤이나 포커스가 바뀌어도 넘어가는 중에는 그 단계의 시작 시각을 그대로 둔다', () => {
  assert.equal(dwellStart('rest', 100, 900), 900);
  for (const phase of ['closing', 'turning', 'opening']) assert.equal(dwellStart(phase, 100, 900), 100);
});

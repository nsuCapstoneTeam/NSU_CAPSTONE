import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  CD_LABEL_RADIUS,
  CD_RADIUS,
  CD_WAVE_INNER,
  CD_WAVE_MAX,
  CAMERA_TARGET,
  CD_PLANE,
  CD_UPRIGHT_SCALE,
  LIFT_PX,
  PARTS,
  SCENES,
  armLayer,
  cameraTransform,
  cdWaveBars,
  floorGridPath,
  isDimmed,
  isUpright,
  partLift,
  sceneFocus,
} from './turntable-scenes.js';

const scene = (key) => SCENES.find((s) => s.key === key);

test('장면은 위 부품부터 처음 → 음악 유사도 → 고른 음악 조건 → 순위 → 필수 조건 → 추천 결과', () => {
  assert.deepEqual(
    SCENES.map((s) => s.key),
    ['intro', 'similarity', 'music', 'ranking', 'conditions', 'results'],
  );
});

test('부품은 위에서부터 하나씩 더 띄워진다', () => {
  const lifted = SCENES.slice(1, 5).map((s) => s.lift.length);
  assert.deepEqual(lifted, [1, 2, 3, 4]);
  SCENES.slice(2, 5).forEach((s, i) => {
    assert.ok(SCENES[i + 1].lift.every((part) => s.lift.includes(part)));
  });
});

test('장면마다 부품을 띄우고, 마지막 장면에서 다시 조립된다', () => {
  assert.equal(scene('conditions').lift.length, 4);
  assert.ok(scene('music').lift.includes('platter') && scene('music').lift.includes('record'));
  assert.deepEqual(scene('similarity').lift, ['record']);
  assert.equal(scene('results').lift.length, 0);
  assert.equal(partLift(scene('similarity'), 'record'), LIFT_PX.record);
  assert.equal(partLift(scene('similarity'), 'platter'), 0);
});

test('카메라는 초점을 화면의 같은 자리로 옮긴다', () => {
  for (const s of SCENES) {
    const { x, y, zoom } = cameraTransform(s);
    const [fx, fy] = sceneFocus(s);
    assert.ok(Math.abs(fx * zoom + x - CAMERA_TARGET[0]) < 0.1);
    assert.ok(Math.abs(fy * zoom + y - CAMERA_TARGET[1]) < 0.1);
  }
});

test('유리 CD 장면은 띄운 레코드판 가운데를 본다', () => {
  assert.deepEqual(sceneFocus(scene('similarity')).map(Math.round), [1000, 156]);
});

test('톤암은 띄운 부품 사이에 그린다', () => {
  assert.equal(armLayer(scene('intro')), 'top');
  assert.equal(armLayer(scene('conditions')), 'low');
  assert.equal(armLayer(scene('music')), 'low');
  assert.equal(armLayer(scene('similarity')), 'mid');
  assert.equal(armLayer(scene('ranking')), 'low');
});

test('강조할 부품이 있으면 나머지는 흐리게', () => {
  assert.equal(isDimmed(scene('similarity'), 'record'), false);
  assert.equal(isDimmed(scene('similarity'), 'base'), true);
  assert.ok(PARTS.every((part) => !isDimmed(SCENES[0], part)));
});

test('짧은 표시 글에 긴 대시를 쓰지 않는다 (DESIGN.md 10.7)', () => {
  const tags = SCENES.flatMap((s) => s.tags.map(([text]) => text));
  assert.ok(tags.every((t) => !/[–—]/.test(t)));
});

test('유리 CD 파형은 라벨 바깥, 원판 안쪽에 둥글게 놓인다', () => {
  const bars = cdWaveBars(96);
  assert.equal(bars.length, 96);
  assert.ok(CD_WAVE_INNER > CD_LABEL_RADIUS);
  assert.ok(CD_WAVE_INNER + CD_WAVE_MAX < CD_RADIUS);
  bars.forEach(({ angle, length }, i) => {
    assert.ok(angle >= 0 && angle < 360);
    if (i > 0) assert.ok(angle > bars[i - 1].angle);
    assert.ok(length > 0 && length <= CD_WAVE_MAX);
  });
  assert.deepEqual(cdWaveBars(96), bars);
});

test('무대 바닥 격자는 가운데를 지나는 가로세로 선이다', () => {
  const path = floorGridPath(26, 13);
  assert.equal(path.match(/M/g).length, 10);
  assert.ok(path.startsWith('M-26 -26L-26 26M-26 -26L26 -26'));
  assert.ok(path.includes('M0 -26L0 26M-26 0L26 0'));
});

test('유리 CD 장면에서만 레코드판을 정면으로 세운다', () => {
  assert.equal(isUpright(scene('similarity'), 'record'), true);
  assert.equal(isUpright(scene('similarity'), 'platter'), false);
  assert.ok(SCENES.filter((s) => s.key !== 'similarity').every((s) => !isUpright(s, 'record')));
  assert.deepEqual(scene('similarity').tags, []);
});

test('세로로 CD_UPRIGHT_SCALE배 늘리면 CD 윗면 타원이 원이 된다', () => {
  const [a, b, c, d] = CD_PLANE;
  const radius = (t) =>
    Math.hypot(a * Math.cos(t) + c * Math.sin(t), (b * Math.cos(t) + d * Math.sin(t)) * CD_UPRIGHT_SCALE);
  for (let i = 1; i < 12; i += 1) {
    assert.ok(Math.abs(radius((i / 12) * Math.PI * 2) - radius(0)) < 0.01);
  }
});

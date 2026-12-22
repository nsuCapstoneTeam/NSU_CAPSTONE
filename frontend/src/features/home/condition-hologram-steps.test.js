import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  GROOVE_RADII,
  HOLO_CENTER,
  HOLO_ON_MS,
  HOLO_RADIUS,
  PHASE_MS,
  holoDoneStep,
  holoFrame,
  holoTimes,
  lampPoints,
  planePoint,
} from './condition-hologram-steps.js';

test('조건마다 확인 중, 통과를 거쳐 다음으로 넘어가고, 모두 통과에서 멈춘다', () => {
  assert.deepEqual(holoFrame(0, 5), { on: false, lit: 0, current: null, phase: null, done: false });
  assert.deepEqual(holoFrame(1, 5), { on: true, lit: 0, current: 0, phase: 'check', done: false });
  assert.deepEqual(holoFrame(2, 5), { on: true, lit: 1, current: 0, phase: 'pass', done: false });
  assert.deepEqual(holoFrame(3, 5), { on: true, lit: 1, current: 1, phase: 'check', done: false });
  assert.deepEqual(holoFrame(10, 5), { on: true, lit: 5, current: 4, phase: 'pass', done: false });
  assert.deepEqual(holoFrame(11, 5), { on: true, lit: 5, current: null, phase: null, done: true });
  assert.deepEqual(holoFrame(99, 5), holoFrame(11, 5));
});

test('카메라가 더 오래 움직이면 그만큼 늦게 켜지고, 간격은 같다', () => {
  const normal = holoTimes(5);
  const slow = holoTimes(5, 2600);
  assert.equal(slow[0], 2600);
  slow.forEach((t, i) => assert.equal(t - normal[i], 2600 - HOLO_ON_MS));
});

test('움직임 줄이기에서 보여 줄 step은 모두 통과이고, 마지막 시각의 step과 같다', () => {
  for (const count of [1, 3, 5]) {
    assert.equal(holoFrame(holoDoneStep(count), count).done, true);
    assert.equal(holoFrame(holoDoneStep(count) - 1, count).done, false);
    assert.equal(holoTimes(count).length, holoDoneStep(count));
  }
});

test('넘어가는 시각은 카메라가 다가간 뒤부터 확인 중, 통과 시간을 번갈아 더한다', () => {
  const times = holoTimes(5);
  assert.equal(times.length, 11);
  assert.equal(times[0], HOLO_ON_MS);
  times.slice(1).forEach((t, i) => assert.equal(t - times[i], i % 2 === 0 ? PHASE_MS.check : PHASE_MS.pass));
  assert.ok(times.at(-1) - times[0] >= 5 * 1200, '조건 하나에 1.2초 이상');
});

test('윗면 가운데는 바닥판 홈 가운데이고, 원 선은 홈 안에 바깥부터 차례로 있다', () => {
  assert.deepEqual(planePoint(0, 0), HOLO_CENTER);
  assert.ok(GROOVE_RADII.every((r, i) => r < HOLO_RADIUS && (i === 0 || r < GROOVE_RADII[i - 1])));
});

test('램프는 홈 밖 바닥판 위에 앞에서 뒤로 놓이고 손잡이와 상자를 비켜 간다', () => {
  const lamps = lampPoints(5);
  assert.equal(lamps.length, 5);
  const r = 11;
  const hits = (x, y, [x0, y0, x1, y1]) => x + r > x0 && x - r < x1 && y + r > y0 && y - r < y1;
  lamps.forEach(([x, y], i) => {
    assert.ok(!hits(x, y, [273, 585, 285, 606]), `손잡이와 겹침: ${i}`);
    assert.ok(!hits(x, y, [431, 485, 464, 510]), `상자와 겹침: ${i}`);
    if (i > 0) assert.ok(y < lamps[i - 1][1] && x > lamps[i - 1][0]);
  });
  assert.deepEqual(lampPoints(1), [planePoint(69.7, 0)]);
});

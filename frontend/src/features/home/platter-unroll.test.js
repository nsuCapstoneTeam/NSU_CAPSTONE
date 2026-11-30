import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  CELLS,
  MARK_T,
  STRIP_H,
  STRIP_W,
  UNROLL_CENTER,
  cellMiddle,
  cellPath,
  hitGlow,
  needleTip,
  unrollPoint,
  unrollState,
} from './platter-unroll.js';
import { PLATTER_PLANE } from './turntable-scenes.js';

const near = (a, b, tol = 0.5) => Math.abs(a - b) < tol;

test('감겼을 때(k=1) 칸 가운데는 플래터 그림의 16칸 표시와 겹친다', () => {
  const [a, b, c, d, e, f] = PLATTER_PLANE;
  for (let i = 0; i < CELLS; i += 1) {
    const t = ((-90 + (i / CELLS) * 360) * Math.PI) / 180;
    const x = 45.4 * Math.cos(t);
    const y = 45.4 * Math.sin(t);
    const [px, py] = unrollPoint(cellMiddle(i), MARK_T, 1);
    assert.ok(near(px, e + a * x + c * y) && near(py, f + b * x + d * y), `${i}: ${px},${py}`);
  }
});

test('다 풀리면(k=0) 플래터 가운데에 놓인 STRIP_W×STRIP_H 직사각형이 되고 1칸부터 왼쪽에 놓인다', () => {
  const [cx, cy] = UNROLL_CENTER;
  const squash = PLATTER_PLANE[1] / PLATTER_PLANE[0];
  assert.deepEqual(
    unrollPoint(-0.5, 0, 0).map((v) => Math.round(v)),
    [Math.round(cx - STRIP_W / 2), Math.round(cy + (STRIP_H / 2) * squash)],
  );
  assert.deepEqual(
    unrollPoint(0.5, 1, 0).map((v) => Math.round(v)),
    [Math.round(cx + STRIP_W / 2), Math.round(cy - (STRIP_H / 2) * squash)],
  );
  const xs = Array.from({ length: CELLS }, (_, i) => unrollPoint(cellMiddle(i), MARK_T, 0)[0]);
  xs.forEach((x, i) => i > 0 && assert.ok(x > xs[i - 1]));
});

test('풀리는 도중의 모양은 k가 0에 가까워질수록 직사각형에 이어진다', () => {
  const flat = unrollPoint(0.3, 0.5, 0);
  const almost = unrollPoint(0.3, 0.5, 0.001);
  assert.ok(near(flat[0], almost[0], 1) && near(flat[1], almost[1], 1));
  assert.match(cellPath(3, 0.5), /^M[\d.]+ [\d.]+(L[\d.]+ [\d.]+)+Z$/);
});

test('되풀이 순서: 바늘 → 풀림 → 공 → 감김 → 쉼', () => {
  assert.deepEqual(unrollState(0.1), { k: 1, open: false, needle: -45 + 144, ball: null });
  assert.equal(unrollState(0.31).open, true);
  assert.ok(unrollState(0.31).k > 0 && unrollState(0.31).k < 1);
  assert.equal(unrollState(0.4).k, 0);
  assert.ok(unrollState(0.4).ball !== null);
  assert.ok(unrollState(0.68).k > 0 && unrollState(0.68).k < 1);
  assert.deepEqual(unrollState(0.9), { k: 1, open: false, needle: null, ball: null });
});

test('박 있는 칸은 바늘과 공이 짚은 직후에만 빛난다', () => {
  const cycle = 9796;
  assert.equal(hitGlow(0, 0, cycle), 1);
  assert.equal(hitGlow(0.37 + 0.25 * (5 / 16), 5, cycle), 1);
  assert.equal(hitGlow(0.2, 0, cycle), 0);
  const tip = needleTip(-45);
  const mark = unrollPoint(cellMiddle(0), MARK_T, 1);
  assert.ok(near(tip[0], mark[0]) && near(tip[1], mark[1]));
});

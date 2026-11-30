import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  CELLS,
  MARK_T,
  STRIP_H,
  STRIP_W,
  UNROLL_CENTER,
  ZOOM_DROP,
  ZOOM_H,
  ZOOM_SHIFT,
  ZOOM_W,
  cellMiddle,
  cellPath,
  axisStripPath,
  cellToS,
  chartLayout,
  ballAt,
  ballHitAt,
  glowAfter,
  nextUnroll,
  notePoint,
  rectPoint,
  unrollAt,
  unrollPoint,
  unrollTimeline,
  waveShape,
  wavePoint,
  waveStripPath,
} from './platter-unroll.js';
import { beatX, waveY } from './matching-charts.js';
import { CD_UPRIGHT_SCALE as CD_SCALE, PLATTER_PLANE } from './turntable-scenes.js';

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

test('직사각형은 그대로 이어서 커지고, 커진 크기 안에 그래프가 들어간다', () => {
  for (const [sx, t] of [
    [-0.5, 0],
    [0.2, 0.7],
    [0.5, 1],
  ]) {
    const a = rectPoint(sx, t, 0);
    const b = unrollPoint(sx, t, 0);
    assert.ok(near(a[0], b[0], 0.01) && near(a[1], b[1], 0.01));
  }
  const [cx, cy] = UNROLL_CENTER;
  assert.deepEqual(rectPoint(-0.5, 1, 1), [cx + ZOOM_SHIFT - ZOOM_W / 2, cy + ZOOM_DROP - ZOOM_H / 2]);
  const { left, right, top, bottom, axis, amp, numberY } = chartLayout();
  assert.ok(axis - amp > top && axis + amp < numberY - 8 && numberY < bottom);
  // 다 커진 띠의 물결은 왼쪽 '왜?' 상자 그래프와 같은 모양 (beatX, waveY)이고 칸 가운데가 맞음
  for (let p = 1; p <= CELLS; p += 0.5) {
    const [x, y] = wavePoint(p, 0, 1);
    assert.ok(near(x, beatX(p, left, right), 0.15) && near(y, waveY(p, axis, amp), 0.15), `${p}`);
  }
  for (let i = 0; i < CELLS; i += 1) {
    assert.ok(near(cellToS(i + 1), cellMiddle(i), 1e-9));
  }
  assert.ok(left < right);
});

const BAR = 2449;
const TL = unrollTimeline(BAR);

test('들어오면 원 위 그래프 1마디 → 풀림 → 커짐 순서로 한 번 나아가고, 끝에서 멈춘다', () => {
  assert.deepEqual(unrollAt(0, TL), { k: 1, z: 0, numbers: 0 });
  assert.deepEqual(unrollAt(TL.hold[1] - 1, TL), { k: 1, z: 0, numbers: 0 });
  const opening = unrollAt((TL.open[0] + TL.open[1]) / 2, TL);
  assert.ok(opening.k > 0 && opening.k < 1 && opening.z === 0);
  const zooming = unrollAt((TL.zoom[0] + TL.zoom[1]) / 2, TL);
  assert.ok(zooming.k === 0 && zooming.z > 0 && zooming.z < 1);
  assert.deepEqual(unrollAt(TL.end, TL), { k: 0, z: 1, numbers: 1 });
  let x = 0;
  for (let i = 0; i < 400; i += 1) x = nextUnroll(x, 16, true, TL);
  assert.equal(x, TL.end);
});

test('나가면 커짐과 풀림만 거꾸로 돌아가 원으로 돌아온다', () => {
  let x = TL.end;
  let last = null;
  while (x > 0) {
    x = nextUnroll(x, 16, false, TL);
    last = unrollAt(x, TL);
  }
  assert.deepEqual(last, { k: 1, z: 0, numbers: 0 });
  assert.equal(nextUnroll(TL.hold[1] / 2, 16, false, TL), 0);
});

test('원에서는 1칸마다 출렁이는 촘촘한 물결, 띠에서는 4칸마다 출렁이는 물결', () => {
  assert.equal(waveShape(1).period, 1);
  assert.equal(waveShape(0).period, 4);
  // 원: 칸 가운데마다 꼭대기 (바깥쪽), 반 칸 뒤는 골
  const center = UNROLL_CENTER;
  const dist = ([x, y]) => Math.hypot(x - center[0], (y - center[1]) * CD_SCALE);
  for (let p = 1; p <= CELLS; p += 1) {
    assert.ok(dist(wavePoint(p, 1, 0)) > dist(wavePoint(p + 0.5, 1, 0)));
    // 박 동그라미는 기준선 위
    const [nx, ny] = notePoint(p, 1, 0);
    assert.ok(Number.isFinite(nx) && Number.isFinite(ny));
  }
  assert.match(waveStripPath(0.5, 0), /^M[\d.]+ [\d.]+(L[\d.]+ [\d.]+)+$/);
  assert.match(axisStripPath(1, 0), /^M[\d.]+ [\d.]+(L[\d.]+ [\d.]+)+$/);
});

test('공은 장면에 있는 동안 한 마디마다 되풀이하고, 박 있는 칸은 지난 직후에만 빛난다', () => {
  assert.equal(ballAt(0, BAR), 0.5);
  assert.ok(near(ballAt(BAR * 1.5, BAR), 8.5, 0.01));
  assert.ok(near(ballAt(ballHitAt(5, BAR), BAR), 6, 0.01));
  assert.equal(glowAfter(0), 1);
  assert.equal(glowAfter(-1), 0);
  assert.equal(glowAfter(300), 0);
});

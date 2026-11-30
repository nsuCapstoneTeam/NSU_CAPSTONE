// 홈 03 리듬 장면(NSU-188): 플래터를 16칸 띠로 풀어 직사각형으로 만들었다가 다시 원으로 감는 모양과 시간 계산
// 모양은 플래터를 정면에서 본 평면에서 계산하고(가운데 0,0, 단위 px), 세로를 UNROLL_SQUASH배로 눌러 플래터 윗면에 눕힙니다.
// 플래터 윗면은 화면과 나란한 타원이라(CD_PLANE과 같은 기울기) 이렇게 누르면 그림과 꼭 겹칩니다.
import { CD_UPRIGHT_SCALE, PLATTER_PLANE } from './turntable-scenes.js';

const UNIT = PLATTER_PLANE[0] * Math.SQRT2;
const RAD = Math.PI / 180;

export const UNROLL_CENTER = [PLATTER_PLANE[4], PLATTER_PLANE[5]];
export const UNROLL_SQUASH = 1 / CD_UPRIGHT_SCALE;
export const CELLS = 16;
// 생성기 값 (원판 단위 × UNIT): 플래터 반지름 48, 가장자리 칸 표시 45.4, 가운데 축 1.4
export const PLATTER_R = 48 * UNIT;
export const SPINDLE_R = 1.4 * UNIT;
export const MARK_T = (45.4 * UNIT - SPINDLE_R) / (PLATTER_R - SPINDLE_R);
// 다 풀린 직사각형 (정면 평면 px)
export const STRIP_W = 300;
export const STRIP_H = 70;
// 다 풀린 뒤 크게 키운 직사각형 (그림 px, 눌리지 않은 화면 크기). 안에 리듬 그래프가 들어감
export const ZOOM_W = 340;
export const ZOOM_H = 110;
// 커지면서 아래로 내려가는 거리 (위에 떠 있는 유리 CD와 겹치지 않게)
export const ZOOM_DROP = 20;
// 커지면서 왼쪽(화면 가운데 쪽)으로 옮기는 거리. 리듬 장면의 왼쪽 글 블록을 좁혀 자리를 냄 (track-matching.css .is-rhythm)
export const ZOOM_SHIFT = -50;
// 1칸 가운데 방향(도, 정면 평면, 시계 방향). 생성기의 첫 칸(-90도)이 정면 평면에서는 -45도
export const FIRST_CELL_DEG = -45;
// 띠 가운데가 가리키는 방향: 감겼을 때(칸이 그림의 칸 자리와 겹치게)와 다 풀렸을 때(위)
const WRAP_DEG = FIRST_CELL_DEG + 180 - 180 / CELLS;
const OPEN_DEG = 270;

// 장면에 들어올 때 한 번 나아가는 순서와 길이(한 마디 bar 밀리초 기준).
// 원 위에서 그래프 1마디(공이 한 바퀴) → 풀림 → 커짐. 나갈 때는 커짐·풀림만 거꾸로 돌아감
export function unrollTimeline(bar) {
  const hold = [0, bar];
  const open = [hold[1], hold[1] + Math.round(bar * 0.4)];
  const zoom = [open[1], open[1] + Math.round(bar * 0.24)];
  return { hold, open, zoom, end: zoom[1] };
}
const HIT_MS = 220;

const smooth = (v) => v * v * (3 - 2 * v);
const round1 = (v) => Math.round(v * 10) / 10;

// 띠 위의 점을 그림 좌표로. s: 가로(-0.5 왼쪽 끝 ~ 0.5 오른쪽 끝), t: 안쪽(0)~바깥(1), k: 감긴 정도(1 원, 0 직사각형)
// 띠 안쪽 길이와 바깥 길이를 k에 따라 바꿔, k=1이면 가운데 축~가장자리 원판, k=0이면 STRIP_W×STRIP_H 직사각형이 됨
export function unrollPoint(s, t, k) {
  const height = STRIP_H * (1 - k) + (PLATTER_R - SPINDLE_R) * k;
  const wrap = WRAP_DEG * RAD;
  // 띠 아래 가운데 점: 원일 때 가운데 축 위, 다 풀리면 직사각형 아래 가운데
  const px = k * SPINDLE_R * Math.cos(wrap);
  const py = (STRIP_H / 2) * (1 - k) + k * SPINDLE_R * Math.sin(wrap);
  let x;
  let y;
  if (k < 1e-4) {
    x = px + s * STRIP_W;
    y = py - t * height;
  } else {
    const psi = (OPEN_DEG - (OPEN_DEG - WRAP_DEG) * k) * RAD;
    const inner = (STRIP_W / (2 * Math.PI * k)) * (1 - k) + SPINDLE_R * k;
    const ox = px - inner * Math.cos(psi);
    const oy = py - inner * Math.sin(psi);
    const a = psi + s * 2 * Math.PI * k;
    const r = inner + t * height;
    x = ox + r * Math.cos(a);
    y = oy + r * Math.sin(a);
  }
  return [UNROLL_CENTER[0] + x, UNROLL_CENTER[1] + y * UNROLL_SQUASH];
}

// 다 풀린 직사각형 위의 점. z: 커진 정도(0 플래터에 누운 크기, 1 ZOOM_W×ZOOM_H로 세워 키운 크기)
// z=0이면 unrollPoint(s, t, 0)과 같은 자리
export function rectPoint(s, t, z) {
  const width = STRIP_W + (ZOOM_W - STRIP_W) * z;
  const height = STRIP_H * UNROLL_SQUASH + (ZOOM_H - STRIP_H * UNROLL_SQUASH) * z;
  return [UNROLL_CENTER[0] + ZOOM_SHIFT * z + s * width, UNROLL_CENTER[1] + ZOOM_DROP * z + height / 2 - t * height];
}

// 띠 위의 점: 감긴 정도 k와 커진 정도 z를 함께 (z는 k=0일 때만 씀)
export function stripPoint(s, t, k, z = 0) {
  return k > 0 ? unrollPoint(s, t, k) : rectPoint(s, t, z);
}

// 커진 직사각형 안 리듬 그래프 자리 (왼쪽 '왜?' 상자의 리듬 그래프와 같은 모양)
export function chartLayout() {
  const cx = UNROLL_CENTER[0] + ZOOM_SHIFT;
  const cy = UNROLL_CENTER[1] + ZOOM_DROP;
  const left = cx - ZOOM_W / 2;
  const right = cx + ZOOM_W / 2;
  const top = cy - ZOOM_H / 2;
  const bottom = cy + ZOOM_H / 2;
  const axis = round1(cy - 6);
  const amp = 30;
  return { left, right, top, bottom, axis, amp, numberY: round1(bottom - 9) };
}

// n번째 칸(0부터)의 가운데 가로 위치
export function cellMiddle(i) {
  return (i + 0.5) / CELLS - 0.5;
}

// n번째 칸 모양 (SVG path). 바깥 테두리와 안쪽 테두리를 몇 점으로 나눠 이음
export function cellPath(i, k, z = 0, steps = 4) {
  const s0 = i / CELLS - 0.5;
  const s1 = (i + 1) / CELLS - 0.5;
  const pts = [];
  for (let j = 0; j <= steps; j += 1) pts.push(stripPoint(s0 + ((s1 - s0) * j) / steps, 1, k, z));
  for (let j = steps; j >= 0; j -= 1) pts.push(stripPoint(s0 + ((s1 - s0) * j) / steps, 0, k, z));
  return `${pts.map(([x, y], j) => `${j ? 'L' : 'M'}${round1(x)} ${round1(y)}`).join('')}Z`;
}

// 나아간 정도 x(밀리초, 0~timeline.end)에 보일 모양
// k: 감긴 정도(1 원, 0 직사각형), z: 커진 정도, numbers: 칸 번호 보임(0~1, 다 커졌을 때만)
export function unrollAt(x, timeline) {
  const { open, zoom } = timeline;
  const part = ([from, to]) => Math.min(1, Math.max(0, (x - from) / (to - from)));
  const k = 1 - smooth(part(open));
  const z = smooth(part(zoom));
  return { k, z, numbers: Math.min(1, Math.max(0, (z - 0.6) / 0.4)) };
}

// 다음 프레임의 x. 들어와 있으면(playing) 끝까지 나아가고, 나가면 거꾸로 돌아감.
// 거꾸로 돌아가다 원 구간(hold)에 닿으면 바로 0
export function nextUnroll(x, dt, playing, timeline) {
  if (playing) return Math.min(timeline.end, x + dt);
  const back = x - dt;
  return back <= timeline.hold[1] ? 0 : back;
}

// ── 띠 위의 리듬 그래프 ──
// 그래프도 띠 좌표(s, t)로 그려 띠와 함께 감기고 풀림. 커진 직사각형에서는 chartLayout과 같은 자리
// 원(k=1)에서는 1칸마다 한 번 출렁이는 촘촘한 물결, 띠(k=0)에서는 4칸마다 한 번(기본 박)
const STRIP_WAVE = (() => {
  const { bottom, axis, amp } = chartLayout();
  return { axis: (bottom - axis) / ZOOM_H, amp: amp / ZOOM_H, period: 4 };
})();
const RING_WAVE = { axis: 0.6, amp: 0.16, period: 1 };
const lerp = (a, b, k) => a + (b - a) * k;

// 감긴 정도 k일 때 물결의 기준선 높이(t), 높낮이(t), 한 번 출렁이는 칸 수
export function waveShape(k) {
  return {
    axis: lerp(STRIP_WAVE.axis, RING_WAVE.axis, k),
    amp: lerp(STRIP_WAVE.amp, RING_WAVE.amp, k),
    period: lerp(STRIP_WAVE.period, RING_WAVE.period, k),
  };
}

// 칸 p(0.5~16.5)의 띠 가로 위치
export function cellToS(p) {
  return (p - 0.5) / CELLS - 0.5;
}

// 물결 위 점 (그림 좌표). 1칸 가운데가 꼭대기
export function wavePoint(p, k, z) {
  const { axis, amp, period } = waveShape(k);
  return stripPoint(cellToS(p), axis + amp * Math.cos((2 * Math.PI * (p - 1)) / period), k, z);
}

// 물결 전체 (SVG path)
export function waveStripPath(k, z, steps = 192) {
  const pts = [];
  for (let j = 0; j <= steps; j += 1) pts.push(wavePoint(0.5 + (16 * j) / steps, k, z));
  return `M${pts.map(([x, y]) => `${round1(x)} ${round1(y)}`).join('L')}`;
}

// 기준선 (SVG path)과 기준선 위 칸 p의 점 (박 동그라미 자리)
export function axisStripPath(k, z, steps = 64) {
  const { axis } = waveShape(k);
  const pts = [];
  for (let j = 0; j <= steps; j += 1) pts.push(stripPoint(-0.5 + j / steps, axis, k, z));
  return `M${pts.map(([x, y]) => `${round1(x)} ${round1(y)}`).join('L')}`;
}
export function notePoint(p, k, z) {
  return stripPoint(cellToS(p), waveShape(k).axis, k, z);
}

// 공이 있는 칸 p(0.5~16.5): 장면에 있는 동안 한 마디마다 되풀이
export function ballAt(ms, bar) {
  return 0.5 + (16 * (((ms % bar) + bar) % bar)) / bar;
}

// 짚힌 지 ms가 지난 칸이 빛나는 정도 (0~1)
export function glowAfter(ms) {
  return ms >= 0 && ms < HIT_MS ? 1 - ms / HIT_MS : 0;
}

// n번째 칸(0부터)을 공이 지나는 때: 칸 가운데 (n+0.5)/16 지점
export function ballHitAt(i, bar) {
  return (bar * (i + 0.5)) / CELLS;
}

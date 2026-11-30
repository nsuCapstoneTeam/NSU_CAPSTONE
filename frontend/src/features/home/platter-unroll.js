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
// 1칸 가운데 방향(도, 정면 평면, 시계 방향). 생성기의 첫 칸(-90도)이 정면 평면에서는 -45도
export const FIRST_CELL_DEG = -45;
// 띠 가운데가 가리키는 방향: 감겼을 때(칸이 그림의 칸 자리와 겹치게)와 다 풀렸을 때(위)
const WRAP_DEG = FIRST_CELL_DEG + 180 - 180 / CELLS;
const OPEN_DEG = 270;

// 한 번 되풀이(4마디) 안에서의 때 (0~1)
export const UNROLL_TIMES = {
  needle: [0, 0.25],
  open: [0.25, 0.37],
  ball: [0.37, 0.62],
  close: [0.62, 0.74],
};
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

// n번째 칸(0부터)의 가운데 가로 위치
export function cellMiddle(i) {
  return (i + 0.5) / CELLS - 0.5;
}

// n번째 칸 모양 (SVG path). 바깥 테두리와 안쪽 테두리를 몇 점으로 나눠 이음
export function cellPath(i, k, steps = 4) {
  const s0 = i / CELLS - 0.5;
  const s1 = (i + 1) / CELLS - 0.5;
  const pts = [];
  for (let j = 0; j <= steps; j += 1) pts.push(unrollPoint(s0 + ((s1 - s0) * j) / steps, 1, k));
  for (let j = steps; j >= 0; j -= 1) pts.push(unrollPoint(s0 + ((s1 - s0) * j) / steps, 0, k));
  return `${pts.map(([x, y], j) => `${j ? 'L' : 'M'}${round1(x)} ${round1(y)}`).join('')}Z`;
}

// 되풀이 안의 때(phase, 0~1)에 보일 상태: k(감긴 정도), needle(바늘 각도, 도), ball(공의 가로 위치)
export function unrollState(phase) {
  const { needle, open, ball, close } = UNROLL_TIMES;
  let k = 1;
  if (phase >= open[0] && phase < open[1]) k = 1 - smooth((phase - open[0]) / (open[1] - open[0]));
  else if (phase >= open[1] && phase < close[0]) k = 0;
  else if (phase >= close[0] && phase < close[1]) k = smooth((phase - close[0]) / (close[1] - close[0]));
  const needleAt = phase >= needle[0] && phase < needle[1] ? (phase - needle[0]) / (needle[1] - needle[0]) : null;
  const ballAt = phase >= ball[0] && phase < ball[1] ? (phase - ball[0]) / (ball[1] - ball[0]) : null;
  return {
    k,
    open: phase >= open[0] && phase < close[1],
    needle: needleAt === null ? null : FIRST_CELL_DEG + 360 * needleAt,
    ball: ballAt === null ? null : Math.min(0.5, cellMiddle(0) + ballAt),
  };
}

// 박 있는 칸이 바늘이나 공에 짚힌 뒤 빛나는 정도 (0~1). n번째 칸은 한 마디의 n/16 때에 짚힘
export function hitGlow(phase, i, cycleMs) {
  const { needle, ball } = UNROLL_TIMES;
  const hits = [needle, ball].map(([from, to]) => from + ((to - from) * i) / CELLS);
  return Math.max(
    0,
    ...hits.map((at) => {
      const ms = (phase - at) * cycleMs;
      return ms >= 0 && ms < HIT_MS ? 1 - ms / HIT_MS : 0;
    }),
  );
}

// 바늘 끝 (그림 좌표)
export function needleTip(deg) {
  const r = SPINDLE_R + MARK_T * (PLATTER_R - SPINDLE_R);
  return [UNROLL_CENTER[0] + r * Math.cos(deg * RAD), UNROLL_CENTER[1] + r * Math.sin(deg * RAD) * UNROLL_SQUASH];
}

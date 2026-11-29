// 홈 03 구간(NSU-188) '왜?' 상자 그래프의 좌표 계산. 그리는 일은 components/matching-charts.jsx가 합니다.

const round1 = (v) => Math.round(v * 10) / 10;

// ── 음악 유사도: 고른 조건과 곡이 가리키는 방향 (평면에 줄여 그린 예시) ──
// 원점에서 각도(도)·길이만큼 간 점. 화면 좌표라 위쪽이 -y
export function polar([ox, oy], degrees, length) {
  const rad = (degrees * Math.PI) / 180;
  return [round1(ox + length * Math.cos(rad)), round1(oy - length * Math.sin(rad))];
}

// 고른 조건 화살표 각도와, 순위별 곡이 조건에서 벌어진 각도(1위부터).
// 순서만 보여 주는 예시 값이며 실제 각도가 아닙니다. (음악 유사도 0~100 변환은 NSUAI-12에서 정함)
export const CONDITION_ANGLE = 40;
export const SONG_OFFSETS = [8, -11, 14, -17, 20, -23, 26, -29, 32, -35];

// ── 리듬: 한 마디 16칸 위의 물결과 박 ──
// 칸 p(1~16)의 가로 위치. 0.5칸 앞부터 16.5칸까지 left~right에 펼침
export function beatX(p, left, right) {
  return round1(left + ((right - left) * (p - 0.5)) / 16);
}

// 물결 높이: 4칸마다(1, 5, 9, 13칸) 꼭대기에 닿는 cos 물결
export function waveY(p, axis, amp) {
  return round1(axis - amp * Math.cos((2 * Math.PI * (p - 1)) / 4));
}

// 물결 경로 (SVG path d)
export function wavePath(left, right, axis, amp, steps = 160) {
  const points = [];
  for (let i = 0; i <= steps; i += 1) {
    const p = 0.5 + (16 * i) / steps;
    points.push(`${beatX(p, left, right)} ${waveY(p, axis, amp)}`);
  }
  return `M${points.join(' L')}`;
}

// 박이 있는 칸 번호(1~16)
export function beatCells(beats) {
  return beats.flatMap((on, i) => (on ? [i + 1] : []));
}

// 한 마디(4박)가 지나가는 시간(밀리초)
export function barMs(bpm) {
  return Math.round((4 * 60 * 1000) / bpm);
}

// ── 템포: 순위별 음악 유사도와 BPM 두 선 ──
// 값 v를 [lo, hi] 범위에서 top~bottom 세로 위치로 (값이 크면 위)
export function scaleY(v, lo, hi, top, bottom) {
  return round1(bottom - ((bottom - top) * (v - lo)) / (hi - lo));
}

// 점들을 잇는 꺾은선 경로 (SVG path d)
export function polyline(points) {
  return `M${points.map(([x, y]) => `${x} ${y}`).join(' L')}`;
}

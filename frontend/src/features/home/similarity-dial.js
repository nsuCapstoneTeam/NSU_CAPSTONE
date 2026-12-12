// 홈 03 음악 유사도 장면(NSU-188)의 계기판 그림 좌표. 그리는 일은 components/similarity-dial.jsx가 합니다.
// 카메라가 선 유리 CD를 무대 배경처럼 크게 키우면(turntable-scenes.js DIAL_CENTER, DIAL_CD_RADIUS),
// 그 CD 위에 같은 공간의 두 화살표와 순위 눈금, 그리고 화살표를 만드는 CLAP의 두 인코더를 겹쳐 그립니다.
// 좌표는 모두 무대(1440×900) 좌표이며, Figma '홈 03 음악 유사도 그림 시안' 제안 2를 무대 크기로 옮긴 값입니다.
import { CONDITION_ANGLE, SONG_OFFSETS, polar } from './matching-charts.js';
import { DIAL_CENTER } from './turntable-scenes.js';

const round1 = (v) => Math.round(v * 10) / 10;

// 두 화살표 길이(순위 눈금 원 반지름), θ 호 반지름, 가운데 축 반지름
export const DIAL_RADIUS = 510;
export const DIAL_THETA_RADIUS = 180;
export const DIAL_HUB_RADIUS = 27;
// 1위 화살표가 멈추는 각도
export const DIAL_NEEDLE_END = CONDITION_ANGLE + SONG_OFFSETS[0];

// 두 인코더 간판 (가운데 x, 위·아래 간판 가운데 y, 폭·높이)
export const SIGN_X = 568;
export const SIGN_W = 186;
export const SIGN_H = 48;
export const TEXT_SIGN_Y = 309;
export const AUDIO_SIGN_Y = 615;

// 고른 키워드 칩: 한 줄에 2개, 줄 가운데 y
export const CHIP_ROWS_Y = [189, 231];
export const CHIP_H = 34;
const CHIP_GAP = 8;
const CHIP_PAD = 14;

// 15px 글자의 대략 폭 (한글 15, 빈칸 5, 그 밖 9). 칩 크기를 정할 때만 씀
export function textWidth(text) {
  let w = 0;
  for (const ch of text) w += /[가-힣]/.test(ch) ? 15 : ch === ' ' ? 5 : 9;
  return w;
}

// 키워드 칩 자리: 한 줄에 perRow개씩, 줄마다 SIGN_X를 가운데로
export function keywordChips(words, perRow = 2) {
  const chips = [];
  for (let row = 0; row * perRow < words.length && row < CHIP_ROWS_Y.length; row += 1) {
    const line = words.slice(row * perRow, row * perRow + perRow);
    const widths = line.map((w) => textWidth(w) + CHIP_PAD * 2);
    const total = widths.reduce((a, b) => a + b, 0) + CHIP_GAP * (line.length - 1);
    let x = SIGN_X - total / 2;
    line.forEach((text, i) => {
      chips.push({ text, x: round1(x), y: CHIP_ROWS_Y[row] - CHIP_H / 2, w: widths[i] });
      x += widths[i] + CHIP_GAP;
    });
  }
  return chips;
}

// 화살촉 삼각형 (SVG points). tip: 끝점, dir: 향하는 방향, size: 반폭
export function arrowHead([x, y], [dx, dy], size = 7) {
  const l = Math.hypot(dx, dy);
  const ux = dx / l;
  const uy = dy / l;
  const bx = x - size * 1.6 * ux;
  const by = y - size * 1.6 * uy;
  return `${round1(x)},${round1(y)} ${round1(bx - size * uy)},${round1(by + size * ux)} ${round1(bx + size * uy)},${round1(by - size * ux)}`;
}

// 바늘이 각도 angle을 가리킬 때의 자리들.
// 곡 이름은 바늘 가운데쯤, 조건 화살표 반대쪽에 둠 (바늘이 조건보다 위면 왼쪽에 끝 맞춤, 아래면 오른쪽에 시작 맞춤)
// arcSweep: 조건 화살표에서 바늘까지 θ 호를 그리는 방향 (SVG arc sweep-flag)
export function dialNeedle(angle) {
  const mid = polar(DIAL_CENTER, angle, DIAL_RADIUS * 0.68);
  const above = angle >= CONDITION_ANGLE;
  return {
    top: polar(DIAL_CENTER, angle, DIAL_RADIUS),
    label: above ? [round1(mid[0] - 33), mid[1]] : [round1(mid[0] + 26), round1(mid[1] + 34)],
    anchor: above ? 'end' : 'start',
    arcTo: polar(DIAL_CENTER, angle, DIAL_THETA_RADIUS),
    arcSweep: above ? 0 : 1,
    theta: polar(DIAL_CENTER, (CONDITION_ANGLE + angle) / 2, DIAL_THETA_RADIUS + 28),
  };
}

// 1~10위 눈금 칸과 숫자 자리 (1위 칸은 바늘이 멈추면 바늘 끝에 덮임)
export function rankTicks() {
  return SONG_OFFSETS.map((offset, i) => ({
    rank: i + 1,
    dot: polar(DIAL_CENTER, CONDITION_ANGLE + offset, DIAL_RADIUS),
    label: polar(DIAL_CENTER, CONDITION_ANGLE + offset, DIAL_RADIUS + 30),
  }));
}

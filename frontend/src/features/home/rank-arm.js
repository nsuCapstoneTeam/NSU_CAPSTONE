// 홈 03 '순위' 장면: 톤암이 후보 곡의 음악 유사도를 하나씩 재며 순위 그래프를 그리는 움직임 (NSU-188)
// 차례는 Figma '홈 03 순위 지진계' 23장(제자리 → 1위 자리로 → 1~10위 → 빠르게 9~1위로 되돌아감 → 제자리 → 1위 표시)과 같고,
// 그래프의 바닥은 Figma의 곧은 선 대신 둥근 호, 점을 잇는 선은 부드러운 곡선입니다(사용자 스케치 12-12).
// 좌표는 모두 무대(1440×900) 좌표. 톤암 그림(턴테이블 그림 500×700)은 ART_MATRIX로 무대에 놓습니다.
// 이 장면의 카메라(turntable-scenes.js 'ranking')가 Figma와 같아서, 쉬는 자세의 톤암은 원래 그림과 겹칩니다.
import { buildSongResults } from '../matching/song-results.js';

// 턴테이블 그림 좌표 → 무대 좌표 (카메라 3.5배, 톤암을 띄운 자리). SVG matrix(a b c d e f)
export const ART_SCALE = 3.5;
export const ART_MATRIX = [ART_SCALE, 0, 0, ART_SCALE, -534.25, -1481];
export const toStage = ([x, y]) => [ART_MATRIX[4] + x * ART_SCALE, ART_MATRIX[5] + y * ART_SCALE];

// 톤암 축 (팔이 도는 점). 팔 선과 균형추 선은 여기서 시작
export const PIVOT = [916.5, 210.2];

// 상위 10곡의 음악 유사도 (추천 결과 체험 데이터와 같은 값: 86, 83, … 66)
export const RANK_VALUES = buildSongResults(new Date(0))
  .items.slice(0, 10)
  .map((item) => item.musicSimilarity);

// 그래프: 막대는 세로로 서고, 위 끝(점)은 음악 유사도, 아래 끝은 둥근 바닥(호) 위에 놓임 (사용자 스케치 12-12)
//   순위마다 35px, 음악 유사도 1점에 11.56px (Figma 값). 점을 잇는 선은 부드러운 곡선
export const GRAPH = { left: 404.5, right: 763.5, firstX: 426.5, step: 35, y70: 464.8, perPoint: 11.56 };
export const GRID_VALUES = [60, 70, 80];
const round1 = (v) => Math.round(v * 10) / 10;
export const rankX = (rank) => GRAPH.firstX + GRAPH.step * (rank - 1);
export const valueY = (value) => round1(GRAPH.y70 - (value - 70) * GRAPH.perPoint);
export const rankPoint = (rank) => [rankX(rank), valueY(RANK_VALUES[rank - 1])];

// 둥근 바닥: 중심 BOWL.center, 반지름 BOWL.radius인 원의 아래쪽 호. 왼쪽 위에서 시작해 내려갔다가 오른쪽으로 살짝 올라옴
export const BOWL = { center: [615, 481], radius: 204, from: 175, to: 43 };
const rad = (deg) => (deg * Math.PI) / 180;
const onBowl = (deg) => [
  round1(BOWL.center[0] + BOWL.radius * Math.cos(rad(deg))),
  round1(BOWL.center[1] + BOWL.radius * Math.sin(rad(deg))),
];
// x 자리의 바닥 높이 (호 아래쪽)
export function bowlY(x) {
  const dx = Math.max(-BOWL.radius, Math.min(BOWL.radius, x - BOWL.center[0]));
  return round1(BOWL.center[1] + Math.sqrt(BOWL.radius * BOWL.radius - dx * dx));
}
export const rankBase = (rank) => [rankX(rank), bowlY(rankX(rank))];
// 바닥 호 경로 (왼쪽 → 오른쪽)
export const BOWL_PATH = (() => {
  const [x1, y1] = onBowl(BOWL.from);
  const [x2, y2] = onBowl(BOWL.to);
  return `M${x1} ${y1}A${BOWL.radius} ${BOWL.radius} 0 0 0 ${x2} ${y2}`;
})();

// 점을 잇는 부드러운 곡선을 순위 칸마다 한 조각씩 (Catmull-Rom → 3차 베지어). 조각 k는 k위 점에서 k+1위 점까지
export function curvePieces(points) {
  const at = (i) => points[Math.max(0, Math.min(points.length - 1, i))];
  return points.slice(0, -1).map((p1, i) => {
    const p0 = at(i - 1);
    const p2 = at(i + 1);
    const p3 = at(i + 2);
    const c1 = [p1[0] + (p2[0] - p0[0]) / 6, p1[1] + (p2[1] - p0[1]) / 6];
    const c2 = [p2[0] - (p3[0] - p1[0]) / 6, p2[1] - (p3[1] - p1[1]) / 6];
    const f = (v) => round1(v);
    return `M${f(p1[0])} ${f(p1[1])}C${f(c1[0])} ${f(c1[1])} ${f(c2[0])} ${f(c2[1])} ${f(p2[0])} ${f(p2[1])}`;
  });
}

// 순위마다 막대·점 색: 1위 핫핑크에서 10위 파랑까지 (Figma 값)
export const RANK_COLORS = ['#ff3d9a', '#e34db8', '#d058cc', '#bd63e1', '#aa6ef5', '#9378ff', '#857dff', '#7782ff', '#6987ff', '#5b8cff'];

// 헤드 펜 끝 = 헤드 자리 + PEN_OFFSET. 펜 끝이 그 순위의 점에 닿음
export const PEN_OFFSET = [3.5, 42.7];
// 펜 끝 둘레의 옅은 빛 (헤드 자리 기준 가운데, 반지름)
export const PEN_GLOW = { offset: [3.8, 43], radius: 19.5, tip: 6 };

// 자세: 팔꿈치, 헤드 자리, 균형추 자리, 눈금 블록 이동 (Figma 값). 쉬는 자세의 헤드는 1위 점에 닿아 있음
const REST = { elbow: [681.3, 123.4], head: [423, 237.2], weight: [1010.7, 207.4], gauge: [0, 0] };
const RANK_POSES = [
  { elbow: [681.3, 123.4], head: [423, 237.2], weight: [1010.6, 207.4], gauge: [86.2, -43.1] },
  { elbow: [642, 144.8], head: [458, 271.8], weight: [1005.3, 201], gauge: [65.1, -32.6] },
  { elbow: [629.8, 161.6], head: [493, 295], weight: [999.3, 196.6], gauge: [51, -25.5] },
  { elbow: [624.9, 178.6], head: [528, 318.1], weight: [993.1, 192], gauge: [36.9, -18.5] },
  { elbow: [624.3, 195.7], head: [563, 341.2], weight: [986.8, 187.4], gauge: [22.8, -11.4] },
  { elbow: [626.6, 218], head: [598, 375.9], weight: [980.5, 180.5], gauge: [1.7, -0.9] },
  { elbow: [631.1, 235.1], head: [633, 399], weight: [974.1, 175.9], gauge: [-12.4, 6.2] },
  { elbow: [637.4, 252.3], head: [668, 422.1], weight: [967.7, 171.2], gauge: [-26.5, 13.2] },
  { elbow: [645.2, 269.6], head: [703, 445.2], weight: [961.2, 166.5], gauge: [-40.6, 20.3] },
  { elbow: [654.3, 286.8], head: [738, 468.4], weight: [954.7, 161.8], gauge: [-54.6, 27.3] },
];
export const REST_POSE = REST;
export const rankPose = (rank) => RANK_POSES[rank - 1];

// '지금 값' 글자 자리: 눈금 블록과 함께 움직임
export const NOW_LABEL = [864, 441.5];

// 차례 23장. ms: 앞 장에서 이 장까지 걸리는 시간
//   wave: 눈금이 음파 막대로 바뀐 상태, pen: 헤드 펜 끝이 빛남(재는 동안만), drawn: 그려진 막대 수,
//   now: '지금 값'으로 보일 순위, labels: 순위 숫자, top: '1위 86'
const step = (at, ms, more) => ({ pose: at, ms, wave: false, pen: false, drawn: 0, now: null, labels: false, top: false, ...more });
export const RANK_STEPS = [
  step(REST, 0),
  step(RANK_POSES[0], 700, { wave: true, pen: true, now: 1 }),
  step(RANK_POSES[0], 450, { wave: true, pen: true, now: 1, drawn: 1 }),
  ...RANK_POSES.slice(1).map((at, i) => step(at, 500, { wave: true, pen: true, now: i + 2, drawn: i + 2 })),
  // 다 그리면 왔던 길을 빠르게 되돌아감 (9위 → 1위)
  ...RANK_POSES.slice(0, 9)
    .reverse()
    .map((at, i) => step(at, 130, { wave: true, now: 9 - i, drawn: 10 })),
  step(REST, 700, { drawn: 10, labels: true }),
  step(REST, 400, { drawn: 10, labels: true, top: true }),
];
export const RANK_TOTAL_MS = RANK_STEPS.reduce((sum, s) => sum + s.ms, 0);

const ease = (t) => (t < 0.5 ? 2 * t * t : 1 - (-2 * t + 2) ** 2 / 2);
const mix = (a, b, t) => [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t];

// 시작 뒤 t ms의 모습: { index: 마지막으로 도착한 장, pose: 지금 자세(장 사이는 부드럽게 섞음) }
export function rankFrame(t) {
  if (t <= 0) return { index: 0, pose: RANK_STEPS[0].pose };
  let at = 0;
  for (let i = 1; i < RANK_STEPS.length; i += 1) {
    const { ms, pose: to } = RANK_STEPS[i];
    if (t < at + ms) {
      const from = RANK_STEPS[i - 1].pose;
      const k = ease((t - at) / ms);
      return {
        index: i - 1,
        pose: {
          elbow: mix(from.elbow, to.elbow, k),
          head: mix(from.head, to.head, k),
          weight: mix(from.weight, to.weight, k),
          gauge: mix(from.gauge, to.gauge, k),
        },
      };
    }
    at += ms;
  }
  const last = RANK_STEPS.length - 1;
  return { index: last, pose: RANK_STEPS[last].pose };
}

// 두 점을 잇는 선을 transform으로: 시작점, 각도(도), 길이
export function segment([x1, y1], [x2, y2]) {
  return {
    x: x1,
    y: y1,
    angle: (Math.atan2(y2 - y1, x2 - x1) * 180) / Math.PI,
    length: Math.hypot(x2 - x1, y2 - y1),
  };
}

// 자로 쓰는 눈금 41칸: 쉬는 동안은 짧은 사선 눈금(짝수 칸은 비움), 재는 동안은 세운 음파 막대 (Figma 값)
// [가운데 x, y, 눈금 길이, 눈금 종류('', 'short', 'long'), 음파 가운데 x, y, 음파 높이, 음파 색]
const TICK_RAW = [
  [922, 398.6, 2.1, '', 933.9, 395.8, 3.8, '#ff3d9a'],
  [929.3, 402.2, 18.3, 'long', 925.1, 400.2, 17.5, '#ff3d9a'],
  [913.2, 403, 2.1, '', 916.3, 404.6, 18.7, '#ff3d9a'],
  [907.7, 409, 9.4, 'short', 907.5, 409, 9.8, '#ff3d9a'],
  [895.6, 411.8, 2.1, '', 898.7, 413.4, 5.3, '#f344a7'],
  [890, 417.8, 9.4, 'short', 889.9, 417.8, 12.9, '#e74bb3'],
  [878, 420.6, 2.1, '', 881.1, 422.2, 23.2, '#dc51c0'],
  [872.4, 426.6, 9.4, 'short', 872.3, 426.6, 18.3, '#d058cc'],
  [860.4, 429.4, 2.1, '', 863.5, 431, 18.2, '#c45fd9'],
  [858.8, 437.4, 18.3, 'long', 854.7, 435.4, 42.1, '#b866e6'],
  [842.7, 438.2, 2.1, '', 845.9, 439.8, 42.6, '#ad6cf2'],
  [837.2, 444.2, 9.4, 'short', 837.1, 444.2, 18.1, '#a173ff'],
  [825.1, 447.1, 2.1, '', 828.3, 448.6, 23.6, '#9876ff'],
  [819.6, 453.1, 9.4, 'short', 819.5, 453, 29.8, '#8f79ff'],
  [807.5, 455.9, 2.1, '', 810.7, 457.4, 17, '#877cff'],
  [802, 461.9, 9.4, 'short', 801.9, 461.8, 8.3, '#7e80ff'],
  [789.9, 464.7, 2.1, '', 793.1, 466.2, 17.9, '#7583ff'],
  [788.4, 472.6, 18.3, 'long', 784.2, 470.6, 35.4, '#6d86ff'],
  [772.3, 473.5, 2.1, '', 775.4, 475, 34.2, '#6489ff'],
  [766.8, 479.5, 9.4, 'short', 766.6, 479.4, 11.1, '#5b8cff'],
  [754.7, 482.3, 2.1, '', 757.8, 483.8, 45.3, '#5b8cff'],
  [749.1, 488.3, 9.4, 'short', 749, 488.2, 54.4, '#5b8cff'],
  [737.1, 491.1, 2.1, '', 740.2, 492.6, 31.5, '#5b8cff'],
  [731.5, 497.1, 9.4, 'short', 731.4, 497, 16.2, '#5b8cff'],
  [719.5, 499.9, 2.1, '', 722.6, 501.4, 27.4, '#5b8cff'],
  [717.9, 507.9, 18.3, 'long', 713.8, 505.8, 16.8, '#5b8cff'],
  [701.8, 508.7, 2.1, '', 705, 510.2, 9.4, '#5b8cff'],
  [696.3, 514.7, 9.4, 'short', 696.2, 514.6, 14.3, '#5b8cff'],
  [684.2, 517.5, 2.1, '', 687.4, 519, 32.5, '#5b8cff'],
  [678.7, 523.5, 9.4, 'short', 678.6, 523.4, 36.8, '#5b8cff'],
  [666.6, 526.3, 2.1, '', 669.8, 527.8, 15.8, '#5b8cff'],
  [661.1, 532.3, 9.4, 'short', 661, 532.2, 28.4, '#5b8cff'],
  [649, 535.1, 2.1, '', 652.2, 536.7, 41.8, '#5b8cff'],
  [647.5, 543.1, 18.3, 'long', 643.3, 541.1, 29.4, '#5b8cff'],
  [631.4, 543.9, 2.1, '', 634.5, 545.5, 7.1, '#5b8cff'],
  [625.9, 549.9, 9.4, 'short', 625.7, 549.9, 15, '#5b8cff'],
  [613.8, 552.7, 2.1, '', 616.9, 554.3, 9.8, '#5b8cff'],
  [608.3, 558.7, 9.4, 'short', 608.1, 558.7, 7.3, '#5b8cff'],
  [596.2, 561.5, 2.1, '', 599.3, 563.1, 5.8, '#5b8cff'],
  [590.6, 567.5, 9.4, 'short', 590.5, 567.5, 16.7, '#5b8cff'],
  [587.4, 565.9, 2.1, '', 581.7, 571.9, 21.5, '#5b8cff'],
];
export const TICK_ANGLE = 26.1;
export const TICK_WIDTH = 2.1;
export const WAVE_WIDTH = 2.8;
export const TICKS = TICK_RAW.map(([x, y, length, kind, wx, wy, height, color]) => ({
  tick: { x, y, length, kind },
  wave: { x: wx, y: wy, height, color },
}));

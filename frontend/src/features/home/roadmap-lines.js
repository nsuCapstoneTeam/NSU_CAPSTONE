// 홈 로드맵 구간(NSU-187)의 카드 자리와 카드를 잇는 선.
// 자리는 Figma '홈 로드맵 + 03 스크롤' 로드맵 프레임(1440×1040) 기준 비율로 놓고,
// 선은 화면에 그려진 카드 상자를 재서 그 테두리 위의 점끼리 잇습니다. (글자 크기는 줄이지 않음)

// 무대 크기 (Figma 프레임)
export const ROADMAP_WIDTH = 1440;
export const ROADMAP_HEIGHT = 1040;
export const CARD_WIDTH = 390;

// 카드 왼쪽 위 자리 (Figma 좌표)
export const CARD_SPOTS = [
  { x: 40, y: 440 },
  { x: 990, y: 90 },
  { x: 1020, y: 570 },
];

// 카드 자리를 무대 크기에 대한 비율(%)로 바꿈
export function cardSpotPercent({ x, y }) {
  const round = (v) => Math.round(v * 100) / 100;
  return { left: round((x / ROADMAP_WIDTH) * 100), top: round((y / ROADMAP_HEIGHT) * 100) };
}

// 선 세 개: 01→02, 02→03, 03→01. 각 끝은 카드 테두리의 어느 변(side), 그 변의 몇 % 지점(at)인지로 정함
export const ROADMAP_LINKS = [
  { from: { card: 0, side: 'top', at: 0.5 }, to: { card: 1, side: 'left', at: 0.15 } },
  { from: { card: 1, side: 'bottom', at: 0.54 }, to: { card: 2, side: 'top', at: 0.46 } },
  { from: { card: 2, side: 'left', at: 0.89 }, to: { card: 0, side: 'right', at: 0.92 } },
];

// 선 하나를 그리는 시간과, 다음 선 전에 쉬는 시간 (밀리초)
export const DRAW_MS = 1200;
export const REST_MS = 400;

const round1 = (v) => Math.round(v * 10) / 10;

// 상자({x, y, width, height}) 테두리 위의 점
export function edgePoint(box, side, at) {
  switch (side) {
    case 'top':
      return [round1(box.x + box.width * at), round1(box.y)];
    case 'bottom':
      return [round1(box.x + box.width * at), round1(box.y + box.height)];
    case 'left':
      return [round1(box.x), round1(box.y + box.height * at)];
    default:
      return [round1(box.x + box.width), round1(box.y + box.height * at)];
  }
}

// 카드 상자 세 개 → 선 세 개 ({ from, to, card: 도착 카드 번호 })
export function roadmapLines(boxes) {
  return ROADMAP_LINKS.map(({ from, to }) => ({
    from: edgePoint(boxes[from.card], from.side, from.at),
    to: edgePoint(boxes[to.card], to.side, to.at),
    card: to.card,
  }));
}

// 선을 그리기 시작하는 보이는 높이 (px). section: 구간 높이, view: 화면 높이 (모르면 null)
// 구간의 40%가 화면에 들어갈 수 있으면 40%가 보일 때, 구간이 길어 40%가 화면에 다 들어오지 않으면 구간이 화면을 꽉 채울 때
// 반올림 차이로 기준에 못 닿는 일이 없도록 1px 여유를 둠
export const DRAW_RATIO = 0.4;
const DRAW_SLACK_PX = 1;
export function drawStartPx({ section, view }) {
  if (!(section > 0) || !(view > 0)) return null;
  return Math.max(0, Math.min(section * DRAW_RATIO, view) - DRAW_SLACK_PX);
}

// IntersectionObserver에 넘길 관찰 기준: 보이는 높이가 drawStartPx가 되는 비율 (0~1, 모르면 null)
export function drawThreshold(size) {
  const px = drawStartPx(size);
  return px === null ? null : Math.min(1, px / size.section);
}

// 선을 그리기 시작할 만큼 구간이 보이는지. visible: 보이는 높이 (px)
// 관찰 기준을 지났다고 알린 값이 소수점 차이로 모자라지 않게 0.5px까지 봐줌
export function readyToDraw({ visible, section, view }) {
  const px = drawStartPx({ section, view });
  return px !== null && visible + 0.5 >= px;
}

// n번째 선이 그려지기 시작하는 때 (밀리초)
export function lineDelay(index) {
  return index * (DRAW_MS + REST_MS);
}

// 카드에 선이 도착하는 때 (밀리초). 도착하는 선이 없으면 null
export function arriveDelay(card) {
  const index = ROADMAP_LINKS.findIndex((link) => link.to.card === card);
  return index < 0 ? null : lineDelay(index) + DRAW_MS;
}

// 선 끝의 화살촉 세 점 (길이 len, 반폭 half). SVG polygon points 문자열로 돌려줍니다.
export function arrowHead([x1, y1], [x2, y2], len = 12, half = 6) {
  const angle = Math.atan2(y2 - y1, x2 - x1);
  const bx = x2 - len * Math.cos(angle);
  const by = y2 - len * Math.sin(angle);
  const nx = half * Math.sin(angle);
  const ny = half * Math.cos(angle);
  return [
    [x2, y2],
    [bx + nx, by - ny],
    [bx - nx, by + ny],
  ]
    .map(([x, y]) => `${round1(x)},${round1(y)}`)
    .join(' ');
}

// SVG path와 CSS offset-path에서 함께 쓰는 선 경로
export function linePath({ from, to }) {
  return `M${from[0]} ${from[1]} L${to[0]} ${to[1]}`;
}

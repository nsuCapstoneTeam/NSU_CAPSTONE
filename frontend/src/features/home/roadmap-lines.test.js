import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  CARD_SPOTS,
  CARD_WIDTH,
  DRAW_MS,
  REST_MS,
  ROADMAP_HEIGHT,
  ROADMAP_WIDTH,
  arriveDelay,
  arrowHead,
  cardSpotPercent,
  drawThreshold,
  edgePoint,
  lineDelay,
  linePath,
  readyToDraw,
  roadmapLines,
} from './roadmap-lines.js';

// Figma 프레임에서의 카드 상자 (높이 326px)
const FIGMA_BOXES = CARD_SPOTS.map(({ x, y }) => ({ x, y, width: CARD_WIDTH, height: 326 }));

test('카드 3개는 무대 안에 있다', () => {
  for (const { x, y } of CARD_SPOTS) {
    assert.ok(x >= 0 && x + CARD_WIDTH <= ROADMAP_WIDTH);
    assert.ok(y >= 0 && y + 326 <= ROADMAP_HEIGHT);
  }
});

test('카드 자리는 무대에 대한 비율로 바뀐다', () => {
  assert.deepEqual(cardSpotPercent(CARD_SPOTS[1]), { left: 68.75, top: 8.65 });
});

test('테두리 위의 점', () => {
  const box = { x: 10, y: 20, width: 100, height: 50 };
  assert.deepEqual(edgePoint(box, 'top', 0.5), [60, 20]);
  assert.deepEqual(edgePoint(box, 'bottom', 0.5), [60, 70]);
  assert.deepEqual(edgePoint(box, 'left', 0.2), [10, 30]);
  assert.deepEqual(edgePoint(box, 'right', 0.2), [110, 30]);
});

test('Figma 크기에서는 시안과 같은 자리에 선이 놓인다 (01→02→03→01)', () => {
  const lines = roadmapLines(FIGMA_BOXES);
  assert.deepEqual(
    lines.map((line) => line.card),
    [1, 2, 0],
  );
  assert.deepEqual(lines[0].from, [235, 440]);
  assert.deepEqual(lines[1].from[1], 416);
  assert.deepEqual(lines[1].to[1], 570);
  assert.deepEqual(lines[2].to[0], 430);
});

test('선은 한 줄씩 차례로 그려지고, 카드에는 선이 끝날 때 도착한다', () => {
  assert.equal(lineDelay(0), 0);
  assert.equal(lineDelay(2), 2 * (DRAW_MS + REST_MS));
  assert.equal(arriveDelay(1), DRAW_MS);
  assert.equal(arriveDelay(2), DRAW_MS + REST_MS + DRAW_MS);
  assert.equal(arriveDelay(0), lineDelay(2) + DRAW_MS);
});

test('화살촉은 선 끝에서 시작하고 선 방향 반대로 벌어진다', () => {
  assert.deepEqual(arrowHead([0, 0], [100, 0]).split(' '), ['100,0', '88,-6', '88,6']);
  assert.deepEqual(arrowHead([0, 0], [0, 50]).split(' '), ['0,50', '6,38', '-6,38']);
});

test('선 경로 문자열', () => {
  assert.equal(linePath({ from: [1, 2], to: [3, 4] }), 'M1 2 L3 4');
});

test('구간의 40%가 화면에 들어갈 수 있으면 40%가 보일 때 그린다', () => {
  // 구간 1,000px, 화면 500px: 30%(300px)에서는 아직 그리지 않음
  assert.equal(readyToDraw({ visible: 10, section: 1000, view: 900 }), false);
  assert.equal(readyToDraw({ visible: 300, section: 1000, view: 500 }), false);
  assert.equal(readyToDraw({ visible: 400, section: 1000, view: 500 }), true);
});

test('구간이 길어 40%가 화면에 다 들어오지 않으면 화면을 꽉 채울 때 그린다', () => {
  // 구간 1,000px, 화면 180px: 최대로 보이는 비율이 18%
  assert.equal(readyToDraw({ visible: 150, section: 1000, view: 180 }), false);
  assert.equal(readyToDraw({ visible: 180, section: 1000, view: 180 }), true);
});

test('크기를 모르면 그리지 않는다', () => {
  assert.equal(readyToDraw({ visible: 600, section: 1000, view: null }), false);
  assert.equal(readyToDraw({ visible: 600, section: 0, view: 900 }), false);
  assert.equal(drawThreshold({ section: 1000, view: null }), null);
});

test('관찰 기준은 늘 닿을 수 있고, 기준을 지나면 그린다', () => {
  const sizes = [
    [1000, 500],
    [1000, 180],
    [1000, 900],
    [760, 900],
    [1250, 500],
    [2400, 700],
    [600, 1200],
  ];
  for (const [section, view] of sizes) {
    const threshold = drawThreshold({ section, view });
    const maxRatio = Math.min(1, view / section);
    assert.ok(threshold > 0 && threshold <= maxRatio, `${section}/${view}: ${threshold}`);
    // IntersectionObserver가 기준을 지났다고 알릴 때 보이는 높이
    assert.equal(readyToDraw({ visible: threshold * section, section, view }), true);
    assert.equal(readyToDraw({ visible: threshold * section - 2, section, view }), false);
  }
});

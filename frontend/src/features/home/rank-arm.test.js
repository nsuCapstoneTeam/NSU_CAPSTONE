// 홈 03 순위 장면 값 테스트 (실행: node --test src/features/home/rank-arm.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  PEN_OFFSET,
  RANK_COLORS,
  RANK_STEPS,
  RANK_TOTAL_MS,
  RANK_VALUES,
  REST_POSE,
  TICKS,
  BOWL_PATH,
  PIVOT,
  bowlY,
  curvePieces,
  rankBase,
  rankFrame,
  rankPoint,
  rankPose,
  rankX,
  segment,
  toStage,
  valueY,
} from './rank-arm.js';
import { LIFT_PX, MACHINE_X, MACHINE_Y, SCENES, cameraTransform } from './turntable-scenes.js';

const near = (a, b, d = 0.3) => assert.ok(Math.abs(a - b) <= d, `${a} ≈ ${b}`);

describe('순위 그래프', () => {
  it('상위 10곡 음악 유사도는 높은 순서 (86 → 66)', () => {
    assert.equal(RANK_VALUES.length, 10);
    assert.equal(RANK_VALUES[0], 86);
    assert.equal(RANK_VALUES[9], 66);
    RANK_VALUES.slice(1).forEach((v, i) => assert.ok(v <= RANK_VALUES[i]));
    assert.equal(RANK_COLORS.length, 10);
  });

  it('순위 자세의 펜 끝이 그 순위의 점에 닿는다 (Figma 좌표)', () => {
    RANK_VALUES.forEach((value, i) => {
      const { head } = rankPose(i + 1);
      near(head[0] + PEN_OFFSET[0], rankX(i + 1));
      near(head[1] + PEN_OFFSET[1], valueY(value));
    });
  });

  it('쉬는 자세의 헤드는 1위 점에 닿고 원래 톤암 그림의 헤드 자리와 같다', () => {
    near(REST_POSE.head[0] + PEN_OFFSET[0], rankX(1));
    near(REST_POSE.head[1] + PEN_OFFSET[1], valueY(86));
    // arm-dark-on.svg 팔 선의 헤드 쪽 끝 (273.4, 490.9)
    const [x, y] = toStage([273.4, 490.9]);
    near(x, REST_POSE.head[0], 0.5);
    near(y, REST_POSE.head[1], 0.5);
  });

  it('둥근 바닥: 막대 아래 끝은 모두 점보다 아래이고, 가운데가 양 끝보다 깊다', () => {
    for (let rank = 1; rank <= 10; rank += 1) {
      const [, top] = rankPoint(rank);
      const [x, bottom] = rankBase(rank);
      assert.equal(x, rankX(rank));
      assert.ok(bottom > top + 40, `${rank}위`);
    }
    assert.ok(bowlY(rankX(5)) > bowlY(rankX(1)));
    assert.ok(bowlY(rankX(5)) > bowlY(rankX(10)));
    assert.match(BOWL_PATH, /^M[\d.]+ [\d.]+A204 204 0 0 0 [\d.]+ [\d.]+$/);
  });

  it('곡선 조각: 9개, 조각마다 앞 점에서 시작해 다음 점에서 끝남', () => {
    const points = RANK_VALUES.map((_, i) => rankPoint(i + 1));
    const pieces = curvePieces(points);
    assert.equal(pieces.length, 9);
    pieces.forEach((d, i) => {
      assert.ok(d.startsWith(`M${points[i][0]} ${points[i][1]}C`));
      assert.ok(d.endsWith(`${points[i + 1][0]} ${points[i + 1][1]}`));
    });
  });
});

describe('차례', () => {
  it('23장: 제자리 → 1~10위 → 되돌아감 → 제자리 → 1위 표시', () => {
    assert.equal(RANK_STEPS.length, 23);
    assert.equal(RANK_STEPS[0].drawn, 0);
    assert.equal(RANK_STEPS[11].drawn, 10);
    assert.equal(RANK_STEPS[20].now, 1);
    assert.equal(RANK_STEPS[22].top, true);
    assert.equal(RANK_STEPS[22].wave, false);
  });

  it('되돌아갈 때는 그릴 때보다 빠르다', () => {
    assert.ok(RANK_STEPS[13].ms < RANK_STEPS[4].ms);
  });

  it('rankFrame: 처음은 쉬는 자세, 끝나면 마지막 장, 장 사이는 섞인 자세', () => {
    assert.equal(rankFrame(0).index, 0);
    assert.deepEqual(rankFrame(0).pose, REST_POSE);
    assert.equal(rankFrame(RANK_TOTAL_MS + 10).index, 22);
    const before = RANK_STEPS.slice(0, 4).reduce((sum, s) => sum + s.ms, 0);
    const mid = rankFrame(before + RANK_STEPS[4].ms / 2);
    assert.equal(mid.index, 3);
    // 2위와 3위 사이: 축을 도는 각도도 그 사이
    const turn = ([x, y]) => Math.atan2(y - PIVOT[1], x - PIVOT[0]);
    const [a, b] = [turn(rankPose(2).head), turn(rankPose(3).head)];
    const m = turn(mid.pose.head);
    assert.ok((m - a) * (m - b) < 0);
  });
});

describe('그리기 도움', () => {
  it('segment: 각도와 길이', () => {
    const s = segment([0, 0], [3, 4]);
    assert.equal(s.length, 5);
    near(s.angle, 53.13, 0.01);
  });

  it('눈금 41칸: 쉬는 동안 보이는 눈금은 20칸, 음파 막대는 41칸', () => {
    assert.equal(TICKS.length, 41);
    assert.equal(TICKS.filter((t) => t.tick.kind).length, 20);
    assert.ok(TICKS.every((t) => t.wave.height > 0));
  });
});

describe('카메라', () => {
  it('순위 장면의 카메라는 톤암 그림을 ART_MATRIX 자리에 놓는다 (쉬는 톤암과 원래 그림이 겹침)', () => {
    const camera = cameraTransform(SCENES.find((s) => s.key === 'ranking'));
    near(camera.zoom, 3.5, 0);
    near(camera.x + camera.zoom * MACHINE_X, -534.25, 0.2);
    near(camera.y + camera.zoom * (MACHINE_Y - LIFT_PX.arm), -1481, 0.2);
  });
});

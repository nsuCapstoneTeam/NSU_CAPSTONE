import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  CD_LABEL_RADIUS,
  CD_RADIUS,
  CD_WAVE_INNER,
  CD_WAVE_MAX,
  CAMERA_TARGET,
  CD_PLANE,
  CD_UPRIGHT_SCALE,
  CD_FACE_RADIUS,
  DIAL_CD_RADIUS,
  DIAL_CENTER,
  LIFT_PX,
  WAVE_COLORS,
  PARTS,
  SCENES,
  CAMERA_MS,
  DIAL_CAMERA_MS,
  armLayer,
  cameraDuration,
  cameraTransform,
  cdWaveBars,
  floorGridPath,
  isDimmed,
  isUpright,
  partLift,
  sceneFocus,
  waveColor,
  boardFold,
  boardPlace,
  stageCropX,
} from './turntable-scenes.js';

const scene = (key) => SCENES.find((s) => s.key === key);

test('장면은 위 부품부터 처음 → 음악 유사도 → 고른 음악 조건 → 순위 → 필수 조건 → 추천 결과', () => {
  assert.deepEqual(
    SCENES.map((s) => s.key),
    ['intro', 'similarity', 'music', 'ranking', 'conditions', 'results'],
  );
});

test('부품은 위에서부터 하나씩 더 띄워진다', () => {
  const lifted = SCENES.slice(1, 5).map((s) => s.lift.length);
  // 필수 조건 장면은 바닥판과 받침을 합친 채 둠 (NSU-271)
  assert.deepEqual(lifted, [1, 2, 3, 3]);
  SCENES.slice(2, 5).forEach((s, i) => {
    assert.ok(SCENES[i + 1].lift.every((part) => s.lift.includes(part)));
  });
});

test('장면마다 부품을 띄우고, 마지막 장면에서 다시 조립된다', () => {
  assert.deepEqual(scene('conditions').lift, ['record', 'platter', 'arm']);
  assert.equal(partLift(scene('conditions'), 'plate'), 0);
  assert.ok(scene('music').lift.includes('platter') && scene('music').lift.includes('record'));
  assert.deepEqual(scene('similarity').lift, ['record']);
  assert.equal(scene('results').lift.length, 0);
  assert.equal(partLift(scene('similarity'), 'record'), LIFT_PX.record);
  assert.equal(partLift(scene('similarity'), 'platter'), 0);
});

test('카메라는 초점을 화면의 정한 자리로 옮긴다', () => {
  for (const s of SCENES) {
    const { x, y, zoom } = cameraTransform(s);
    const [fx, fy] = sceneFocus(s);
    const [tx, ty] = s.anchor ?? CAMERA_TARGET;
    assert.ok(Math.abs(fx * zoom + x - tx) < 0.1);
    assert.ok(Math.abs(fy * zoom + y - ty) < 0.1);
  }
});

test('음악 유사도 장면은 선 CD를 계기판 자리에 계기판 크기로 키운다', () => {
  const s = scene('similarity');
  const { x, y, zoom } = cameraTransform(s);
  const [fx, fy] = sceneFocus(s);
  assert.ok(Math.abs(fx * zoom + x - DIAL_CENTER[0]) < 0.1);
  assert.ok(Math.abs(fy * zoom + y - DIAL_CENTER[1]) < 0.1);
  assert.ok(Math.abs(CD_FACE_RADIUS * zoom - DIAL_CD_RADIUS) < 0.01);
  // 초점 자리를 따로 정하는 장면은 음악 유사도(계기판)와 순위(Figma 카메라, rank-arm.test.js)뿐
  assert.deepEqual(
    SCENES.filter((v) => v.anchor).map((v) => v.key),
    ['similarity', 'ranking'],
  );
});

test('CD 파형 막대 색은 이웃한 두 색을 섞으며 한 바퀴 돌아 처음 색으로 온다', () => {
  assert.deepEqual(waveColor(0), { from: 0, to: 1, mix: 0 });
  assert.deepEqual(waveColor(0.5 / WAVE_COLORS), { from: 0, to: 1, mix: 50 });
  assert.deepEqual(waveColor((WAVE_COLORS - 0.25) / WAVE_COLORS), { from: WAVE_COLORS - 1, to: 0, mix: 75 });
  cdWaveBars(96).forEach(({ color }) => {
    assert.ok(color.from >= 0 && color.from < WAVE_COLORS);
    assert.ok(color.mix >= 0 && color.mix <= 100);
  });
});

test('유리 CD 장면은 띄운 레코드판 가운데를 본다', () => {
  assert.deepEqual(sceneFocus(scene('similarity')).map(Math.round), [1000, 156]);
});

test('톤암은 띄운 부품 사이에 그린다', () => {
  assert.equal(armLayer(scene('intro')), 'top');
  assert.equal(armLayer(scene('conditions')), 'low');
  assert.equal(armLayer(scene('music')), 'low');
  assert.equal(armLayer(scene('similarity')), 'mid');
  assert.equal(armLayer(scene('ranking')), 'low');
});

test('강조할 부품이 있으면 나머지는 흐리게', () => {
  assert.equal(isDimmed(scene('similarity'), 'record'), false);
  assert.equal(isDimmed(scene('similarity'), 'base'), true);
  assert.ok(PARTS.every((part) => !isDimmed(SCENES[0], part)));
});

test('짧은 표시 글에 긴 대시를 쓰지 않는다 (DESIGN.md 10.7)', () => {
  const tags = SCENES.flatMap((s) => s.tags.map(([text]) => text));
  assert.ok(tags.every((t) => !/[–—]/.test(t)));
});

test('유리 CD 파형은 라벨 바깥, 원판 안쪽에 둥글게 놓인다', () => {
  const bars = cdWaveBars(96);
  assert.equal(bars.length, 96);
  assert.ok(CD_WAVE_INNER > CD_LABEL_RADIUS);
  assert.ok(CD_WAVE_INNER + CD_WAVE_MAX < CD_RADIUS);
  bars.forEach(({ angle, length }, i) => {
    assert.ok(angle >= 0 && angle < 360);
    if (i > 0) assert.ok(angle > bars[i - 1].angle);
    assert.ok(length > 0 && length <= CD_WAVE_MAX);
  });
  assert.deepEqual(cdWaveBars(96), bars);
});

test('무대 바닥 격자는 가운데를 지나는 가로세로 선이다', () => {
  const path = floorGridPath(26, 13);
  assert.equal(path.match(/M/g).length, 10);
  assert.ok(path.startsWith('M-26 -26L-26 26M-26 -26L26 -26'));
  assert.ok(path.includes('M0 -26L0 26M-26 0L26 0'));
});

test('유리 CD 장면에서만 레코드판을 정면으로 세운다', () => {
  assert.equal(isUpright(scene('similarity'), 'record'), true);
  assert.equal(isUpright(scene('similarity'), 'platter'), false);
  assert.ok(SCENES.filter((s) => s.key !== 'similarity').every((s) => !isUpright(s, 'record')));
  assert.deepEqual(scene('similarity').tags, []);
});

test('세로로 CD_UPRIGHT_SCALE배 늘리면 CD 윗면 타원이 원이 된다', () => {
  const [a, b, c, d] = CD_PLANE;
  const radius = (t) =>
    Math.hypot(a * Math.cos(t) + c * Math.sin(t), (b * Math.cos(t) + d * Math.sin(t)) * CD_UPRIGHT_SCALE);
  for (let i = 1; i < 12; i += 1) {
    assert.ok(Math.abs(radius((i / 12) * Math.PI * 2) - radius(0)) < 0.01);
  }
});

test('음악 유사도 장면으로 들어가고 나올 때만 카메라가 천천히 움직인다', () => {
  assert.equal(cameraDuration(scene('intro'), scene('similarity')), DIAL_CAMERA_MS);
  assert.equal(cameraDuration(scene('similarity'), scene('music')), DIAL_CAMERA_MS);
  assert.equal(cameraDuration(scene('music'), scene('ranking')), CAMERA_MS);
  assert.ok(DIAL_CAMERA_MS > CAMERA_MS * 2);
});

test('무대 조건판은 글 블록 오른쪽 남는 자리를 채우되, 좁으면 배율 대신 너비를 줄인다', () => {
  const wide = boardPlace({ width: 1440, height: 900 });
  assert.equal(wide['--board-w'], '600px');
  assert.ok(Number(wide['--board-scale']) > 1 && Number(wide['--board-scale']) <= 1.4);
  assert.equal(boardPlace({ width: 2560, height: 1440 })['--board-scale'], '1.400');
  const small = boardPlace({ width: 1024, height: 768 });
  assert.equal(small['--board-scale'], '1.000');
  assert.equal(small['--board-w'], '420px');
  assert.deepEqual(boardPlace(null), { '--board-x': '70%', '--board-w': '600px', '--board-scale': 1 });
});

test('조건판은 지금 장면의 플래터 자리로 접히고, 조건 장면과 음악 유사도 장면에서는 기본 자리', () => {
  const view = { width: 1440, height: 900 };
  const place = boardPlace(view);
  const at = (key) => boardFold(SCENES.find((s) => s.key === key), view, 1, place);
  assert.deepEqual(at('music'), {});
  assert.deepEqual(at('similarity'), {});
  const ranking = at('ranking');
  // 순위 장면에서는 카메라가 톤암으로 가서 플래터가 판보다 왼쪽 위에 보임
  assert.ok(parseFloat(ranking['--fold-dx']) < 0);
  assert.ok(parseFloat(ranking['--fold-dy']) < 0);
  assert.ok(Number(ranking['--fold-sy']) < Number(ranking['--fold-sx']));
  assert.deepEqual(boardFold(SCENES[0], null, 1, place), {});
});

test('stageCropX: 화면이 무대보다 좁은 비율이면 양옆이 잘린 폭(무대 px), 아니면 0', () => {
  assert.equal(stageCropX(null, null), 0);
  assert.equal(stageCropX(1, { width: 1440, height: 900 }), 0);
  assert.equal(stageCropX(4 / 3, { width: 1920, height: 1200 }), 0);
  // 1024×768: 배율 0.853, 무대 너비 1228.8px → 한쪽 102.4px 잘림 = 무대 120px
  const fit = 768 / 900;
  assert.equal(stageCropX(fit, { width: 1024, height: 768 }), 120);
});

test('boardFold: 순위 장면에서 카메라를 옮긴 만큼(shift) 접힘 자리도 함께 옮김', () => {
  const view = { width: 1024, height: 768 };
  const fit = 768 / 900;
  const ranking = scene('ranking');
  const place = boardPlace(view);
  const base = boardFold(ranking, view, fit, place);
  const moved = boardFold(ranking, view, fit, place, 120);
  assert.equal(parseFloat(moved['--fold-dx']) - parseFloat(base['--fold-dx']), Math.round(120 * fit));
  assert.equal(moved['--fold-dy'], base['--fold-dy']);
});

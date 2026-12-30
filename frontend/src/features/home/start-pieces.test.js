import { test } from 'node:test';
import assert from 'node:assert/strict';
import { DWELL_MS, ROLES, STEPS, STEP_SECONDS, backHint, canExpand, previewMode, resumeAt, stepAt } from './start-pieces.js';

test('넓은 화면에서 마우스를 올리면 떠오르고 영상이 나오고 머물면 펼쳐진다', () => {
  assert.deepEqual(previewMode({ input: 'mouse', wide: true, reduce: false }), {
    active: true,
    lift: true,
    video: true,
    dwell: true,
  });
});

test('키보드 초점은 떠오르고 영상이 나오지만 저절로 펼치지 않는다', () => {
  const mode = previewMode({ input: 'keyboard', wide: true, reduce: false });
  assert.equal(mode.lift, true);
  assert.equal(mode.video, true);
  assert.equal(mode.dwell, false);
});

test('움직임 줄이기에서는 테두리만 밝아진다', () => {
  for (const input of ['mouse', 'keyboard']) {
    assert.deepEqual(previewMode({ input, wide: true, reduce: true }), {
      active: true,
      lift: false,
      video: false,
      dwell: false,
    });
  }
});

test('좁은 화면이나 터치에서는 아무것도 하지 않는다', () => {
  const none = { active: false, lift: false, video: false, dwell: false };
  assert.deepEqual(previewMode({ input: 'mouse', wide: false, reduce: false }), none);
  assert.deepEqual(previewMode({ input: 'touch', wide: true, reduce: false }), none);
  assert.deepEqual(previewMode({ input: 'pen', wide: true, reduce: false }), none);
});

test('펼친 영상은 조각 영상이 있던 장면에서 이어 간다', () => {
  assert.equal(resumeAt({ time: 2.4, duration: 6 }), 2.4);
  assert.equal(resumeAt({ time: 6, duration: 6 }), 0);
  assert.equal(resumeAt({ time: -1, duration: 6 }), 0);
  assert.equal(resumeAt({ time: 0, duration: Number.NaN }), 0);
  assert.equal(resumeAt({ time: 3, duration: 0 }), 0);
});

test('펼치기까지 3초, 역할은 아티스트 다음 행사 관계자', () => {
  assert.equal(DWELL_MS, 3000);
  assert.deepEqual(ROLES, ['artist', 'organizer']);
});

test('3단계 글은 영상의 3초 장면에 맞춰 바뀐다', () => {
  assert.equal(STEP_SECONDS, 3);
  assert.equal(stepAt(0), 0);
  assert.equal(stepAt(2.99), 0);
  assert.equal(stepAt(3), 1);
  assert.equal(stepAt(6), 2);
  // 마지막 장면은 3.25초라 9초를 넘어도 3단계
  assert.equal(stepAt(9.2), 2);
  assert.equal(stepAt(Number.NaN), 0);
  assert.equal(stepAt(-1), 0);
});

test('역할마다 세 단계', () => {
  for (const role of ROLES) assert.equal(STEPS[role].length, 3);
});

test('펼친 화면은 넓은 화면이고 움직임 줄이기가 꺼져 있을 때만 열린다', () => {
  assert.equal(canExpand({ wide: true, reduce: false }), true);
  assert.equal(canExpand({ wide: false, reduce: false }), false);
  assert.equal(canExpand({ wide: true, reduce: true }), false);
});

test('돌아가는 방법 안내는 연 방법에 맞춘다', () => {
  assert.equal(backHint('pointer'), '마우스를 치우면 이전 화면으로 돌아갑니다');
  assert.equal(backHint('keyboard'), 'Esc를 누르면 이전 화면으로 돌아갑니다');
});

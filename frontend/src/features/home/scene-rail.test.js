import test from 'node:test';
import assert from 'node:assert/strict';
import { RAIL_STEPS, railCount, railLabel, railProgress, railStatus, railVisible } from './scene-rail.js';
import { SCENES } from './turntable-scenes.js';

test('점은 제목 장면을 뺀 장면마다 하나이고, 순서와 이름이 글 블록과 같다', () => {
  assert.equal(RAIL_STEPS.length, SCENES.length - 1);
  assert.deepEqual(
    RAIL_STEPS.map((s) => s.name),
    ['음악 유사도', '고른 음악 조건', '순위', '필수 조건', '추천 결과'],
  );
  RAIL_STEPS.forEach((s, i) => {
    assert.equal(s.step, i + 1);
    assert.equal(s.key, SCENES[i + 1].key);
  });
});

test('제목 장면에서는 숨기고 첫 단계부터 보인다', () => {
  assert.equal(railVisible(0), false);
  assert.equal(railVisible(1), true);
  assert.equal(railVisible(5), true);
  assert.equal(railVisible(6), false);
});

test('점 상태는 지난 장면, 지금 장면, 남은 장면으로 나뉜다', () => {
  assert.deepEqual(
    [1, 2, 3, 4, 5].map((step) => railStatus(step, 3)),
    ['past', 'past', 'now', 'next', 'next'],
  );
});

test('몇 번째인지와 화면 읽기 이름', () => {
  assert.equal(railCount(2), '2 / 5');
  assert.equal(railCount(0), '');
  assert.equal(railLabel(2), '2단계 고른 음악 조건');
  assert.equal(railLabel(9), '');
});

test('지나온 선은 첫 단계 0에서 마지막 단계 1까지', () => {
  assert.equal(railProgress(0), 0);
  assert.equal(railProgress(1), 0);
  assert.equal(railProgress(3), 0.5);
  assert.equal(railProgress(5), 1);
});

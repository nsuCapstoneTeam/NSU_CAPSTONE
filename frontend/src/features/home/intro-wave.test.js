import { test } from 'node:test';
import assert from 'node:assert/strict';
import { photoLeft, waveBars } from './intro-wave.js';

test('사진 틀 왼쪽 끝은 화면 폭의 38.9%, 540px보다 작지 않다', () => {
  assert.equal(Math.round(photoLeft(1440)), 560);
  assert.equal(photoLeft(1100), 540);
});

test('막대 묶음은 사선의 위 끝에서 시작해 사선 방향으로 돈다', () => {
  const wave = waveBars(1440, 900);
  const bottom = photoLeft(1440);
  const top = bottom + (1440 - bottom) * 0.227;
  assert.equal(wave.x, Math.round(top * 10) / 10);
  // 위 끝이 아래 끝보다 오른쪽이라 시계 방향으로 조금 돈다
  assert.ok(wave.angle > 0 && wave.angle < 20);
  assert.equal(wave.bars[0].y, 0);
  assert.ok(wave.bars.at(-1).y <= wave.length);
});

test('막대는 가운데가 길고 양 끝은 짧다', () => {
  const { bars } = waveBars(1440, 900);
  const mid = bars.slice(bars.length * 0.25, bars.length * 0.75);
  assert.ok(Math.max(...mid.map((b) => b.length)) > 60);
  assert.ok(bars[0].length <= 6);
  assert.ok(bars.at(-1).length <= 6);
  assert.ok(bars.every((b) => b.length <= 900 * 0.13));
});

test('같은 크기면 매번 같은 모양 (움직임 값도 정해진 범위)', () => {
  assert.deepEqual(waveBars(1440, 900), waveBars(1440, 900));
  for (const b of waveBars(1440, 900).bars) {
    assert.ok(b.duration >= 0.9 && b.duration <= 1.8);
    assert.ok(b.delay <= 0 && b.delay >= -1.5);
    assert.ok(b.low >= 0.3 && b.low <= 0.65);
  }
});

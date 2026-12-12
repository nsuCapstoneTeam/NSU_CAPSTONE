import test from 'node:test';
import assert from 'node:assert/strict';
import { BAR_REST, barScale, followLevel, rippleLag } from './music-motion.js';

test('followLevel: 커질 때는 바로 따라가고 작아질 때는 천천히 줄어든다', () => {
  assert.equal(followLevel(0.2, 0.8), 0.8);
  assert.equal(followLevel(0.5, 0, 0.9), 0.45);
  assert.equal(followLevel(Number.NaN, undefined), 0);
  assert.equal(followLevel(0, 3), 1);
});

test('rippleLag: 가운데 막대가 먼저, 바깥 막대가 늦게 움직인다', () => {
  assert.equal(rippleLag(19, 40) <= rippleLag(0, 40), true);
  assert.equal(rippleLag(0, 40), rippleLag(39, 40));
  assert.equal(rippleLag(0, 1), 0);
});

test('barScale: 소리가 없으면 쉬는 높이, 가장 크면 막대 모양 높이까지', () => {
  assert.equal(barScale(0, 1), BAR_REST);
  assert.equal(barScale(1, 1), 1);
  assert.ok(barScale(1, 0.5) < barScale(1, 1));
});

import test from 'node:test';
import assert from 'node:assert/strict';
import { BAR_REST, barScale, followLevel, playbackPulse, rippleLag } from './music-motion.js';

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

test('playbackPulse: 재생 위치로 박마다 솟았다 줄어들고, 마디 첫 박이 가장 크다 (NSU-269)', () => {
  // 120 BPM: 0.5초마다 한 박. 박 시작이 가장 크고 박 끝으로 갈수록 작아진다
  assert.ok(playbackPulse(0) > playbackPulse(0.4));
  assert.ok(playbackPulse(0.5) > playbackPulse(0.9));
  // 마디의 첫 박(0초, 2초) > 셋째 박(1초) > 둘째·넷째 박(0.5초, 1.5초)
  assert.ok(playbackPulse(0) > playbackPulse(1));
  assert.ok(playbackPulse(1) > playbackPulse(0.5));
  assert.equal(playbackPulse(2), playbackPulse(0));
  // 배율(2.6)을 곱해도 1을 크게 넘지 않고, 박 사이에도 0이 되지 않는다
  assert.ok(playbackPulse(0) * 2.6 <= 1);
  assert.ok(playbackPulse(0.49) > 0);
  // 읽을 수 없는 위치는 0
  assert.equal(playbackPulse(Number.NaN), 0);
  assert.equal(playbackPulse(-1), 0);
  assert.equal(playbackPulse(1, 0), 0);
});

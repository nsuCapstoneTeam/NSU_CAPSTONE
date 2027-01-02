import test from 'node:test';
import assert from 'node:assert/strict';
import {
  BAR_REST,
  CD_BAR_MAX,
  CD_BAR_MIN,
  barScale,
  cdBarScale,
  followLevel,
  playbackPulse,
  rippleLag,
  ringLag,
} from './music-motion.js';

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

test('ringLag: 둘레 순서대로 늦게 따라오고 마지막 막대가 가장 늦다 (NSU-277)', () => {
  assert.equal(ringLag(0, 70), 0);
  assert.equal(ringLag(69, 70), 24);
  assert.ok(ringLag(20, 70) < ringLag(40, 70));
  assert.equal(ringLag(3, 1), 0);
});

test('cdBarScale: 조용하면 줄고, 소리가 크면 멈춘 모양보다 길어지되 한도를 넘지 않는다 (NSU-277)', () => {
  assert.equal(cdBarScale(0, 1), CD_BAR_MIN);
  assert.ok(cdBarScale(1, 1) > 1);
  assert.equal(cdBarScale(5, 1), CD_BAR_MAX);
  assert.ok(cdBarScale(0.6, 0.2) < cdBarScale(0.6, 1));
  assert.equal(cdBarScale(Number.NaN, 1), CD_BAR_MIN);
});

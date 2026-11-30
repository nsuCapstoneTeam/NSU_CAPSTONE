import { test } from 'node:test';
import assert from 'node:assert/strict';
import { TRACKS, trackIndex } from './home-tracks.js';

test('구간 순서: 홈 → 소개 → 로드맵 → 매칭 → 시작하기', () => {
  assert.deepEqual(
    TRACKS.map((track) => track.key),
    ['home', 'intro', 'roadmap', 'matching', 'start'],
  );
});

test('구간 id와 이름은 겹치지 않는다', () => {
  assert.equal(new Set(TRACKS.map((track) => track.id)).size, TRACKS.length);
  assert.equal(new Set(TRACKS.map((track) => track.key)).size, TRACKS.length);
});

test('뒤쪽 무대 사진 번호는 사진 4장 안에 있다', () => {
  assert.ok(TRACKS.every((track) => Number.isInteger(track.photo) && track.photo >= 0 && track.photo < 4));
});

test('이름으로 구간 번호를 찾는다', () => {
  assert.equal(trackIndex('roadmap'), 2);
  assert.equal(trackIndex('matching'), 3);
  assert.equal(trackIndex('없는 구간'), -1);
});

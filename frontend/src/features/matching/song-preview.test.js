import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { PREVIEW_SECONDS, WAVE_BARS, playbackText, previewTrackOf, progressPercent, waveBars } from './song-preview.js';

const item = { musicId: '0192f3d1-0000-7000-8000-000000000004' };

describe('결과 카드 곡 듣기', () => {
  it('쓸 수 없으면 재생할 곡이 없다 (서버 연결 모드는 NSU-219 전까지)', () => {
    assert.equal(previewTrackOf(item, { canPlay: false }), null);
    assert.equal(previewTrackOf({}, { canPlay: true }), null);
  });

  it('체험 소리는 곡마다 같은 빠르기와 박자이고 첫 박은 늘 친다', () => {
    const a = previewTrackOf(item, { canPlay: true });
    const b = previewTrackOf(item, { canPlay: true });
    assert.deepEqual(a, b);
    assert.equal(a.key, item.musicId);
    assert.equal(a.duration, PREVIEW_SECONDS);
    assert.equal(a.beats.length, 16);
    assert.equal(a.beats[0], true);
    assert.ok(a.bpm >= 76 && a.bpm < 140);
  });

  it('재생 시간과 위치', () => {
    assert.equal(playbackText(19.6, 59), '0:19 / 0:59');
    assert.equal(progressPercent(29.5, 59), 50);
    assert.equal(progressPercent(80, 59), 100);
    assert.equal(progressPercent(1, 0), 0);
  });
});

describe('듣는 카드의 음파 막대', () => {
  it('곡마다 같은 높이이고 0.25~1 사이다', () => {
    const track = previewTrackOf(item, { canPlay: true });
    const bars = waveBars(track);
    assert.equal(bars.length, WAVE_BARS);
    assert.deepEqual(bars, waveBars(track));
    assert.ok(bars.every((h) => h >= 0.25 && h <= 1));
    assert.ok(bars[0] >= 0.7, '첫 박 칸은 높다');
  });

  it('곡이 없으면 막대도 없다', () => {
    assert.deepEqual(waveBars(null), []);
  });
});

import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { DEFAULT_WAVE, GENRE_COLORS, genreName, genreShortName, genreWave, knownGenres } from './genre-palette.js';
import { GENRE_CODES } from '../events/event-codes.js';

describe('장르 색', () => {
  it('계약의 장르 10개마다 색이 있다', () => {
    assert.deepEqual(Object.keys(GENRE_COLORS).sort(), GENRE_CODES.map(([code]) => code).sort());
  });

  it('아는 장르만 계약 표 순서로 최대 3개 남긴다', () => {
    assert.deepEqual(knownGenres(['TROT', 'POP', 'UNKNOWN', 'POP']), ['POP', 'TROT']);
    assert.deepEqual(knownGenres(['TROT', 'CLASSICAL', 'JAZZ', 'ROCK']), ['ROCK', 'JAZZ', 'CLASSICAL']);
    assert.deepEqual(knownGenres(null), []);
  });

  it('물결은 첫 장르에서 마지막 장르 색으로, 모르면 기본 파랑', () => {
    assert.deepEqual(genreWave(['ROCK', 'JAZZ']), { from: GENRE_COLORS.ROCK, to: GENRE_COLORS.JAZZ });
    assert.deepEqual(genreWave(['JAZZ']), { from: GENRE_COLORS.JAZZ, to: GENRE_COLORS.JAZZ });
    assert.deepEqual(genreWave([]), DEFAULT_WAVE);
    assert.deepEqual(genreWave(['NEW_GENRE']), DEFAULT_WAVE);
  });

  it('장르 이름', () => {
    assert.equal(genreName('RNB_SOUL'), 'R&B·소울');
    assert.equal(genreName('NOPE'), null);
  });

  it('카드 태그의 짧은 이름에는 가운뎃점이 없다', () => {
    for (const [code] of GENRE_CODES) {
      assert.ok(genreShortName(code));
      assert.equal(genreShortName(code).includes('·'), false, code);
    }
    assert.equal(genreShortName('POP'), '팝');
    assert.equal(genreShortName('JAZZ'), '재즈');
    assert.equal(genreShortName('NOPE'), null);
  });
});

// 즉시 추천 음악 조건 테스트 (실행: node --test src/features/matching/music-conditions.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import {
  AXES,
  EMPTY_SELECTION,
  choiceLabel,
  hasCondition,
  selectionLabels,
  toRequestBody,
  toggleChoice,
} from './music-conditions.js';

const events03 = readFileSync(new URL('../../../../docs/api/03_events.md', import.meta.url), 'utf8');
const adr = readFileSync(
  new URL('../../../../docs/adr/recommendation_search_input/00_canonical_keyphrase.md', import.meta.url),
  'utf8',
);
const pick = (...steps) => steps.reduce((sel, [key, code]) => toggleChoice(sel, key, code), EMPTY_SELECTION);

describe('선택지 코드와 화면 이름', () => {
  it('다섯 축의 모든 코드와 이름이 ADR 결정 3 표와 같다', () => {
    for (const axis of AXES) {
      for (const [code, name] of axis.options) {
        assert.ok(adr.includes(`| \`${code}\` | ${name} |`), `${axis.key} ${code} ${name}`);
      }
    }
  });
  it('행사 종류·장르 코드는 행사 계약 03 §3.3과 같다', () => {
    for (const key of ['eventType', 'genres']) {
      for (const [code, name] of AXES.find((axis) => axis.key === key).options) {
        assert.ok(events03.includes(`| \`${code}\` | ${name} |`), `${code} ${name}`);
      }
    }
  });
  it('리듬·악기 편성은 v1에 없다', () => {
    assert.deepEqual(
      AXES.map((axis) => axis.key),
      ['eventType', 'genres', 'mood', 'tempo', 'vocal'],
    );
  });
});

describe('고르기', () => {
  it('하나만 고르는 축은 바꾸면 바뀌고, 다시 누르면 해제된다', () => {
    let sel = pick(['mood', 'CALM'], ['mood', 'ENERGETIC']);
    assert.equal(sel.mood, 'ENERGETIC');
    sel = toggleChoice(sel, 'mood', 'ENERGETIC');
    assert.equal(sel.mood, null);
  });
  it('장르는 3개까지이고, 다시 누르면 뺀다', () => {
    const sel = pick(['genres', 'ROCK'], ['genres', 'POP'], ['genres', 'JAZZ'], ['genres', 'TROT']);
    assert.deepEqual(sel.genres, ['ROCK', 'POP', 'JAZZ']);
    assert.deepEqual(toggleChoice(sel, 'genres', 'POP').genres, ['ROCK', 'JAZZ']);
  });
  it('목록에 없는 코드와 준비 중인 코드는 고를 수 없다', () => {
    assert.equal(toggleChoice(EMPTY_SELECTION, 'mood', 'SAD'), EMPTY_SELECTION);
    const notReady = { ...{ eventType: [], genres: [], mood: [], tempo: ['FAST'], vocal: [] } };
    assert.equal(toggleChoice(EMPTY_SELECTION, 'tempo', 'FAST', notReady).tempo, null);
  });
});

describe('요청 본문 (계약 02 §8.2)', () => {
  it('고른 필드만 보낸다', () => {
    assert.deepEqual(toRequestBody(pick(['mood', 'ENERGETIC'])), { mood: 'ENERGETIC' });
    assert.deepEqual(toRequestBody(EMPTY_SELECTION), {});
  });
  it('장르는 고른 순서와 관계없이 계약 표 순서로 보낸다', () => {
    assert.deepEqual(toRequestBody(pick(['genres', 'ROCK'], ['genres', 'POP'])).genres, ['POP', 'ROCK']);
  });
  it('다섯 축을 모두 고르면 다섯 필드를 보낸다', () => {
    const body = toRequestBody(
      pick(['eventType', 'UNIVERSITY_FESTIVAL'], ['genres', 'ELECTRONIC'], ['mood', 'ENERGETIC'], ['tempo', 'FAST'], [
        'vocal',
        'WITH_VOCALS',
      ]),
    );
    assert.deepEqual(body, {
      eventType: 'UNIVERSITY_FESTIVAL',
      genres: ['ELECTRONIC'],
      mood: 'ENERGETIC',
      tempo: 'FAST',
      vocal: 'WITH_VOCALS',
    });
  });
  it('준비 중으로 바뀐 값은 이미 골라 두었어도 보내지 않는다', () => {
    const sel = pick(['tempo', 'FAST'], ['mood', 'CALM']);
    const notReady = { eventType: [], genres: [], mood: [], tempo: ['FAST'], vocal: [] };
    assert.deepEqual(toRequestBody(sel, notReady), { mood: 'CALM' });
  });
});

describe('검색할 수 있는지', () => {
  it('아무것도 안 고르면 검색할 수 없다', () => {
    assert.equal(hasCondition(EMPTY_SELECTION), false);
  });
  it('행사 종류 OTHER(기타)만 고르면 검색할 수 없다', () => {
    assert.equal(hasCondition(pick(['eventType', 'OTHER'])), false);
  });
  it('OTHER와 다른 조건을 함께 고르면 검색할 수 있다', () => {
    assert.equal(hasCondition(pick(['eventType', 'OTHER'], ['vocal', 'INSTRUMENTAL'])), true);
  });
});

describe('화면 이름', () => {
  it('보컬은 곡의 목소리 이름이다', () => {
    assert.equal(choiceLabel('vocal', 'FEMALE_VOCALS'), '여성 보컬');
  });
  it('고른 조건을 축 순서로 보인다', () => {
    assert.deepEqual(selectionLabels(pick(['mood', 'ENERGETIC'], ['genres', 'ROCK'], ['eventType', 'WEDDING'])), [
      '결혼식',
      '록',
      '신나는',
    ]);
  });
});

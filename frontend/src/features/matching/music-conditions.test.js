// 즉시 추천 음악 조건 테스트 (실행: node --test src/features/matching/music-conditions.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import {
  AXES,
  EMPTY_SELECTION,
  NOT_READY,
  splitOptions,
  choiceLabel,
  describeSelection,
  hasCondition,
  toRequestBody,
  toggleChoice,
} from './music-conditions.js';

const events03 = readFileSync(new URL('../../../../docs/api/03_events.md', import.meta.url), 'utf8');
const adr = readFileSync(
  new URL('../../../../docs/adr/recommendation_search_input/00_canonical_keyphrase.md', import.meta.url),
  'utf8',
);
// 선택 동작은 모두 열린 상태(ALL_READY)로 본다. 실제 준비 중 목록은 아래 'NOT_READY (NSU-159 시연 범위)'에서 본다
const ALL_READY = { eventType: [], genres: [], mood: [], tempo: [], vocal: [] };
const pick = (...steps) => steps.reduce((sel, [key, code]) => toggleChoice(sel, key, code, ALL_READY), EMPTY_SELECTION);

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
    sel = toggleChoice(sel, 'mood', 'ENERGETIC', ALL_READY);
    assert.equal(sel.mood, null);
  });
  it('장르는 3개까지이고, 다시 누르면 뺀다', () => {
    const sel = pick(['genres', 'ROCK'], ['genres', 'POP'], ['genres', 'JAZZ'], ['genres', 'TROT']);
    assert.deepEqual(sel.genres, ['ROCK', 'POP', 'JAZZ']);
    assert.deepEqual(toggleChoice(sel, 'genres', 'POP', ALL_READY).genres, ['ROCK', 'JAZZ']);
  });
  it('목록에 없는 코드와 준비 중인 코드는 고를 수 없다', () => {
    assert.equal(toggleChoice(EMPTY_SELECTION, 'mood', 'SAD'), EMPTY_SELECTION);
    const notReady = { ...{ eventType: [], genres: [], mood: [], tempo: ['FAST'], vocal: [] } };
    assert.equal(toggleChoice(EMPTY_SELECTION, 'tempo', 'FAST', notReady).tempo, null);
  });
});

describe('요청 본문 (계약 02 §8.2)', () => {
  it('고른 필드만 보낸다', () => {
    assert.deepEqual(toRequestBody(pick(['mood', 'ENERGETIC']), ALL_READY), { mood: 'ENERGETIC' });
    assert.deepEqual(toRequestBody(EMPTY_SELECTION, ALL_READY), {});
  });
  it('장르는 고른 순서와 관계없이 계약 표 순서로 보낸다', () => {
    assert.deepEqual(toRequestBody(pick(['genres', 'ROCK'], ['genres', 'POP']), ALL_READY).genres, ['POP', 'ROCK']);
  });
  it('다섯 축을 모두 고르면 다섯 필드를 보낸다', () => {
    const body = toRequestBody(
      pick(['eventType', 'UNIVERSITY_FESTIVAL'], ['genres', 'ELECTRONIC'], ['mood', 'ENERGETIC'], ['tempo', 'FAST'], [
        'vocal',
        'WITH_VOCALS',
      ]),
      ALL_READY,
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
    assert.equal(hasCondition(EMPTY_SELECTION, ALL_READY), false);
  });
  it('행사 종류 OTHER(기타)만 고르면 검색할 수 없다', () => {
    assert.equal(hasCondition(pick(['eventType', 'OTHER']), ALL_READY), false);
  });
  it('OTHER와 다른 조건을 함께 고르면 검색할 수 있다', () => {
    assert.equal(hasCondition(pick(['eventType', 'OTHER'], ['vocal', 'INSTRUMENTAL']), ALL_READY), true);
  });
});

describe('화면 이름', () => {
  it('보컬은 곡의 목소리 이름이다', () => {
    assert.equal(choiceLabel('vocal', 'FEMALE_VOCALS'), '여성 보컬');
  });
});

describe('고른 조건을 한 문장으로', () => {
  const sentence = (...steps) =>
    describeSelection(pick(...steps), ALL_READY);

  it('다섯 축을 모두 고르면 한 문장으로 잇는다', () => {
    assert.equal(
      sentence(['eventType', 'UNIVERSITY_FESTIVAL'], ['genres', 'ROCK'], ['genres', 'POP'], ['mood', 'ENERGETIC'], [
        'tempo',
        'FAST',
      ], ['vocal', 'FEMALE_VOCALS']),
      '대학 축제에 어울리는, 여성 보컬의 신나고 빠른 팝 또는 록 음악을 찾고 있어요.',
    );
  });
  it('연주곡은 "음악" 대신 "연주곡"이고, 장르 3개는 쉼표와 "또는"으로 잇는다', () => {
    assert.equal(
      sentence(['genres', 'JAZZ'], ['genres', 'CLASSICAL'], ['genres', 'ACOUSTIC'], ['vocal', 'INSTRUMENTAL'], [
        'mood',
        'CALM',
      ]),
      '차분한 재즈, 어쿠스틱 또는 클래식 연주곡을 찾고 있어요.',
    );
  });
  it('하나만 골라도 문장이 된다', () => {
    assert.equal(sentence(['eventType', 'WEDDING']), '결혼식에 어울리는 음악을 찾고 있어요.');
    assert.equal(sentence(['tempo', 'SLOW']), '느린 음악을 찾고 있어요.');
    assert.equal(sentence(['vocal', 'WITH_VOCALS']), '보컬이 있는 음악을 찾고 있어요.');
  });
  it('기타는 문장에서 빠지고, 기타만 골랐으면 빈 글자', () => {
    assert.equal(sentence(['eventType', 'OTHER']), '');
    assert.equal(sentence(['eventType', 'OTHER'], ['mood', 'ROMANTIC']), '로맨틱한 음악을 찾고 있어요.');
    assert.equal(sentence(), '');
  });
  it('모든 선택지에 문장용 이름이 있고, 문장에 가운뎃점이 없다', () => {
    for (const axis of AXES) {
      for (const [code] of axis.options) {
        if (code === 'OTHER') continue;
        const text = sentence([axis.key, code]);
        assert.ok(text && !text.includes('undefined'), `${axis.key} ${code}: ${text}`);
        assert.ok(!text.includes('·'), text);
      }
    }
  });
});

// Slack #dev 12-07 김동엽 요청(NSU-159, 서버 협의 022 시연 매핑 범위)
describe('NOT_READY (NSU-159 시연 범위)', () => {
  it('열린 선택지는 결혼식·공연/콘서트·카페/소규모 공연·기타, 재즈·클래식, 차분한·웅장한, 연주곡뿐이고 템포는 없다', () => {
    const open = Object.fromEntries(AXES.map((axis) => [axis.key, splitOptions(axis).ready.map(([code]) => code)]));
    assert.deepEqual(open, {
      eventType: ['CONCERT', 'SMALL_VENUE', 'WEDDING', 'OTHER'],
      genres: ['JAZZ', 'CLASSICAL'],
      mood: ['CALM', 'GRAND'],
      tempo: [],
      vocal: ['INSTRUMENTAL'],
    });
  });
  it('준비 중인 값은 고를 수 없고, 이미 골라 둔 값도 요청과 문장에서 빠진다', () => {
    assert.equal(toggleChoice(EMPTY_SELECTION, 'genres', 'ROCK').genres.length, 0);
    const stale = { ...EMPTY_SELECTION, genres: ['ROCK', 'JAZZ'], tempo: 'FAST', mood: 'ENERGETIC' };
    assert.deepEqual(toRequestBody(stale), { genres: ['JAZZ'] });
    assert.equal(describeSelection(stale), '재즈 음악을 찾고 있어요.');
  });
  it('준비 중인 값만 골랐으면 검색할 수 없다', () => {
    assert.equal(hasCondition({ ...EMPTY_SELECTION, tempo: 'FAST', genres: ['ROCK'] }), false);
  });
  it('NOT_READY의 모든 코드는 선택지 표에 있는 코드다 (오타 방지)', () => {
    for (const axis of AXES) {
      for (const code of NOT_READY[axis.key]) {
        assert.ok(axis.options.some(([value]) => value === code), `${axis.key} ${code}`);
      }
    }
  });
});

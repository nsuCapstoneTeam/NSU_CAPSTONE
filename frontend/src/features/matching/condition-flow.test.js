// 조건 고르기 흐름, 선택지 색, CD 둘레 파형 테스트 (NSU-277, 실행: node --test src/features/matching/condition-flow.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { AXES, EMPTY_SELECTION } from './music-conditions.js';
import {
  choiceAnnouncement,
  initialPicking,
  isAnswered,
  pageView,
  primaryAction,
  shouldAutoAdvance,
  showQuickSearch,
  stepLabel,
  stepOfAxis,
} from './condition-flow.js';
import { CHOICE_ICONS, OPTION_COLORS, QUESTIONS, choiceIcon, headlineColors, zoneColors } from './condition-style.js';
import { CD_BARS, cdBars, currentArc } from './glass-cd.js';

const WEDDING = { ...EMPTY_SELECTION, eventType: 'WEDDING' };

describe('한 질문씩 고르기', () => {
  it('질문 순서는 AXES 순서다', () => {
    assert.deepEqual(
      AXES.map((axis) => stepOfAxis(axis.key)),
      [0, 1, 2, 3, 4],
    );
    assert.equal(stepLabel(1), '2 / 5');
  });

  it('하나만 고르는 질문은 새로 고르면 넘어간다', () => {
    assert.equal(shouldAutoAdvance('eventType', EMPTY_SELECTION, WEDDING), true);
    assert.equal(shouldAutoAdvance('mood', EMPTY_SELECTION, { ...EMPTY_SELECTION, mood: 'CALM' }), true);
    assert.equal(shouldAutoAdvance('tempo', EMPTY_SELECTION, { ...EMPTY_SELECTION, tempo: 'FAST' }), true);
  });

  it('빼거나, 장르거나, 마지막 보컬이거나, 고치러 온 질문이면 넘어가지 않는다', () => {
    assert.equal(shouldAutoAdvance('eventType', WEDDING, EMPTY_SELECTION), false);
    assert.equal(shouldAutoAdvance('genres', EMPTY_SELECTION, { ...EMPTY_SELECTION, genres: ['JAZZ'] }), false);
    assert.equal(shouldAutoAdvance('vocal', EMPTY_SELECTION, { ...EMPTY_SELECTION, vocal: 'INSTRUMENTAL' }), false);
    assert.equal(shouldAutoAdvance('eventType', EMPTY_SELECTION, WEDDING, { editing: true }), false);
  });

  it('주 버튼: 고르지 않았으면 건너뛰기, 골랐으면 다음 질문, 마지막은 추천받기', () => {
    assert.deepEqual(primaryAction(0, EMPTY_SELECTION), { kind: 'next', label: '건너뛰기', disabled: false });
    assert.deepEqual(primaryAction(0, WEDDING), { kind: 'next', label: '다음: 장르', disabled: false });
    assert.deepEqual(primaryAction(4, WEDDING), { kind: 'search', label: '이 조건으로 추천받기', disabled: false });
    assert.equal(primaryAction(4, EMPTY_SELECTION).disabled, true);
    assert.equal(primaryAction(1, WEDDING, { editing: true }).label, '이 조건으로 다시 추천받기');
  });

  it('바로 추천받기는 찾을 수 있을 때만, 마지막과 고치러 온 질문에서는 숨긴다', () => {
    assert.equal(showQuickSearch(1, WEDDING), true);
    assert.equal(showQuickSearch(1, EMPTY_SELECTION), false);
    assert.equal(showQuickSearch(1, { ...EMPTY_SELECTION, eventType: 'OTHER' }), false);
    assert.equal(showQuickSearch(4, WEDDING), false);
    assert.equal(showQuickSearch(1, WEDDING, { editing: true }), false);
  });

  it('고른 것 알림은 받침에 맞는 조사를 쓴다', () => {
    assert.equal(choiceAnnouncement('eventType', 'WEDDING', 1), '결혼식을 골랐어요. 2단계, 장르');
    assert.equal(choiceAnnouncement('mood', 'CALM', 3), '차분한을 골랐어요. 4단계, 템포');
    assert.equal(choiceAnnouncement('genres', 'JAZZ'), '재즈를 골랐어요.');
    assert.equal(choiceAnnouncement('genres', 'NOPE'), '');
    assert.equal(isAnswered('genres', { genres: [] }), false);
  });
});

describe('보일 화면', () => {
  it('찾는 중이면 찾는 중, 결과가 있고 질문 화면을 열지 않았으면 결과, 나머지는 질문', () => {
    assert.equal(pageView({ loading: true, hasResults: true, picking: true }), 'loading');
    assert.equal(pageView({ loading: false, hasResults: true, picking: false }), 'results');
    assert.equal(pageView({ loading: false, hasResults: true, picking: true }), 'pick');
    assert.equal(pageView({ loading: false, hasResults: false, picking: false }), 'pick');
  });

  it('첫 검색 중에 다시 들어오면 질문 화면을 열지 않아, 끝나면 결과가 보인다', () => {
    const picking = initialPicking({ hasResults: false, loading: true });
    assert.equal(picking, false);
    assert.equal(pageView({ loading: false, hasResults: true, picking }), 'results');
    assert.equal(initialPicking({ hasResults: false, loading: false }), true);
    assert.equal(initialPicking({ hasResults: true, loading: false }), false);
  });
});

describe('선택지 색과 아이콘', () => {
  it('모든 선택지에 색과 아이콘이 있다', () => {
    for (const axis of AXES) {
      for (const [code] of axis.options) {
        assert.ok(OPTION_COLORS[axis.key][code], `${axis.key} ${code} 색`);
        assert.ok(CHOICE_ICONS[code], `${code} 아이콘`);
      }
      assert.ok(QUESTIONS[axis.key].en && QUESTIONS[axis.key].ko);
    }
    assert.equal(choiceIcon('ROCK').rotate, true);
    assert.equal(choiceIcon('NOPE'), null);
  });

  it('영어 질문 색은 마지막에 고른 선택지를 따르고, 고르지 않았으면 null', () => {
    assert.equal(headlineColors('eventType', EMPTY_SELECTION), null);
    assert.deepEqual(headlineColors('eventType', WEDDING), { light: '#dc4a80', dark: '#f4c6d7' });
    assert.equal(headlineColors('genres', { genres: ['JAZZ', 'ACOUSTIC'] }).light, '#608d29');
  });

  it('CD 칸 색: 고른 순서대로, 고르지 않은 칸은 빈 목록', () => {
    assert.deepEqual(zoneColors({ ...WEDDING, genres: ['JAZZ', 'ACOUSTIC'] }), [
      ['#f4c6d7'],
      ['#ebb576', '#b7d197'],
      [],
      [],
      [],
    ]);
  });
});

describe('CD 둘레 파형', () => {
  it('막대 70개, 칸마다 14개', () => {
    const bars = cdBars([], 1);
    assert.equal(bars.length, CD_BARS);
    assert.equal(bars.filter((bar) => bar.zone === 0).length, 14);
  });

  it('지금 칸은 current, 건너뛴 칸은 skipped, 남은 칸은 empty', () => {
    const bars = cdBars([['#f4c6d7'], [], [], [], []], 3);
    assert.ok(bars.filter((bar) => bar.zone === 0).every((bar) => bar.kind === 'chosen' && bar.color === '#f4c6d7'));
    assert.ok(bars.filter((bar) => bar.zone === 1).every((bar) => bar.kind === 'skipped'));
    assert.ok(bars.filter((bar) => bar.zone === 2).every((bar) => bar.kind === 'current'));
    assert.ok(bars.filter((bar) => bar.zone === 4).every((bar) => bar.kind === 'empty'));
  });

  it('여러 색이면 막대마다 번갈아 쓴다', () => {
    const genre = cdBars([[], ['#a', '#b', '#c']], 2).filter((bar) => bar.zone === 1);
    assert.deepEqual(
      genre.slice(0, 4).map((bar) => bar.color),
      ['#a', '#b', '#c', '#a'],
    );
    assert.deepEqual(
      genre.slice(0, 4).map((bar) => bar.slot),
      [0, 1, 2, 0],
    );
  });

  it('다 골랐으면 안쪽 파란 호가 없다', () => {
    assert.equal(currentArc(0), null);
    assert.match(currentArc(2), /^M[\d.]+ [\d.]+ A/);
  });
});

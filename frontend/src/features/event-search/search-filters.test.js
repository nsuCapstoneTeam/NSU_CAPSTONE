import test from 'node:test';
import assert from 'node:assert/strict';
import {
  EMPTY_FILTERS,
  appliedChips,
  dateProblem,
  feeProblem,
  filterParams,
  hasFilters,
  isAxisActive,
  matchesFilters,
  pillLabel,
  toggleChoice,
} from './search-filters.js';

const EVENT = {
  date: '2026-12-20',
  genres: ['록', '재즈'],
  eventType: '대학 축제',
  budgetMin: 30,
  budgetMax: 50,
  visibility: 'PUBLIC',
};

test('조건이 없으면 파라미터도 없고, 모든 행사가 맞는다', () => {
  assert.deepEqual(filterParams(EMPTY_FILTERS), {});
  assert.equal(hasFilters(EMPTY_FILTERS), false);
  assert.equal(matchesFilters(EVENT, EMPTY_FILTERS), true);
});

test('파라미터: 계약 15 §3의 이름, 출연료는 만 원 × 10,000, 쓰지 않는 조건은 뺀다', () => {
  const params = filterParams({
    ...EMPTY_FILTERS,
    dateFrom: '2026-12-18',
    genres: ['ROCK', 'JAZZ'],
    eventTypes: ['UNIVERSITY_FESTIVAL'],
    feeMin: '30',
    visibility: 'PUBLIC',
  });
  assert.deepEqual(params, {
    startDateFrom: '2026-12-18',
    genres: ['ROCK', 'JAZZ'],
    eventTypes: ['UNIVERSITY_FESTIVAL'],
    feeMin: 300000,
    visibility: 'PUBLIC',
  });
  assert.equal(filterParams({ ...EMPTY_FILTERS, feeMin: '0' }).feeMin, 0);
  assert.equal('feeMin' in filterParams({ ...EMPTY_FILTERS, feeMin: '3.5' }), false);
});

test('기간과 출연료 칸의 문제 문구', () => {
  assert.equal(dateProblem('', ''), '');
  assert.equal(dateProblem('2026-12-18', '2026-12-18'), '');
  assert.equal(dateProblem('2026-12-31', '2026-12-18'), '끝 날짜를 시작 날짜와 같거나 뒤로 골라 주세요.');
  assert.match(dateProblem('1999-12-31', ''), /2000-01-01~2099-12-31/);
  assert.equal(feeProblem(''), '');
  assert.equal(feeProblem('100000'), '');
  assert.match(feeProblem('100001'), /0~100,000/);
  assert.match(feeProblem('-1'), /숫자/);
});

test('체험 모드 거르기: 날짜, 장르(하나라도), 행사 종류, 출연료(예산 최대 이상), 공개 범위', () => {
  const f = (x) => matchesFilters(EVENT, { ...EMPTY_FILTERS, ...x });
  assert.equal(f({ dateFrom: '2026-12-20', dateTo: '2026-12-20' }), true);
  assert.equal(f({ dateFrom: '2026-12-21' }), false);
  assert.equal(f({ dateTo: '2026-12-19' }), false);
  assert.equal(f({ genres: ['JAZZ', 'POP'] }), true);
  assert.equal(f({ genres: ['POP'] }), false);
  assert.equal(f({ eventTypes: ['UNIVERSITY_FESTIVAL', 'WEDDING'] }), true);
  assert.equal(f({ eventTypes: ['WEDDING'] }), false);
  assert.equal(f({ feeMin: '50' }), true);
  assert.equal(f({ feeMin: '51' }), false);
  assert.equal(f({ visibility: 'PUBLIC' }), true);
  assert.equal(f({ visibility: 'PRIVATE' }), false);
});

test('조건 버튼 글자와 고른 조건 칩', () => {
  const filters = { ...EMPTY_FILTERS, dateFrom: '2026-12-18', dateTo: '2026-12-31', genres: ['ROCK', 'JAZZ'], feeMin: '30', visibility: 'PRIVATE' };
  assert.equal(pillLabel('date', filters), '12.18~12.31');
  assert.equal(pillLabel('genres', filters), '장르 2');
  assert.equal(pillLabel('eventTypes', filters), '행사 종류');
  assert.equal(pillLabel('feeMin', filters), '30만 원 이상');
  assert.equal(pillLabel('visibility', filters), '비공개 행사만');
  assert.equal(pillLabel('region', filters, '서울 마포구'), '서울 마포구');
  assert.equal(pillLabel('date', { ...EMPTY_FILTERS, dateTo: '2026-12-31' }), '12.31까지');
  assert.equal(isAxisActive('genres', filters), true);
  assert.equal(isAxisActive('eventTypes', filters), false);
  const chips = appliedChips(filters);
  assert.deepEqual(
    chips.map((c) => c.label),
    ['기간: 12월 18일~12월 31일', '장르: 록', '장르: 재즈', '30만 원 이상', '비공개 행사만'],
  );
  // 칩의 ×는 그 조건만 뺀다
  assert.deepEqual(chips[1].without(filters).genres, ['JAZZ']);
  assert.equal(chips[0].without(filters).dateFrom, '');
});

test('여러 개 고르는 조건은 선택지 순서대로 두고, 다시 누르면 뺀다', () => {
  let f = toggleChoice(EMPTY_FILTERS, 'genres', 'JAZZ');
  f = toggleChoice(f, 'genres', 'POP');
  assert.deepEqual(f.genres, ['POP', 'JAZZ']);
  assert.deepEqual(toggleChoice(f, 'genres', 'POP').genres, ['JAZZ']);
});

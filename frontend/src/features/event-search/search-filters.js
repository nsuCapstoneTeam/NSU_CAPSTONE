// 행사 찾기 조건 (계약 docs/api/15_event_search.md §3, NSU-229 PR 3b)
// 조건 줄(components/search-filters.jsx)이 고른 값을 담고, 서버 파라미터와 체험 모드 거르기로 바꿉니다.
// 지역(regionCode)은 지도와 같은 값이라 화면(event-search-page.jsx)의 시·도·시·군·구 상태가 그대로 맡습니다.
// 장소 종류(venueTypes)는 아직 넣지 않았습니다. 늘릴 때는 FILTER_AXES와 이 파일의 표에 한 축을 더하면 됩니다.
// 화면 없이 값만 다루는 순수 함수 (실행 테스트: node --test src/features/event-search/search-filters.test.js)
import { EVENT_TYPE_CODES, GENRE_CODES, eventTypeCode, genreCode } from '../events/event-codes.js';

// 조건 값. 장르·행사 종류는 코드 목록, 날짜는 'YYYY-MM-DD', 출연료는 만 원 단위 문자열, 공개 범위는 ''(전체)·'PUBLIC'·'PRIVATE'
export const EMPTY_FILTERS = {
  dateFrom: '',
  dateTo: '',
  genres: [],
  eventTypes: [],
  feeMin: '',
  visibility: '',
};

// 조건 줄 버튼 순서 (지역은 화면이 따로 그리지만 순서를 맞추려고 함께 둠)
export const FILTER_AXES = [
  ['date', '기간'],
  ['region', '지역'],
  ['genres', '장르'],
  ['eventTypes', '행사 종류'],
  ['feeMin', '최소 출연료'],
  ['visibility', '공개 범위'],
];

// 여러 개 고르는 조건의 선택지 [코드, 이름] (등록 폼과 같은 이름)
export const MULTI_CHOICES = { genres: GENRE_CODES, eventTypes: EVENT_TYPE_CODES };
export const VISIBILITY_CHOICES = [
  ['', '전체'],
  ['PUBLIC', '공개 행사만'],
  ['PRIVATE', '비공개 행사만 (나에게 열린 행사)'],
];

// 출연료 상한: 계약 0~1,000,000,000원 → 만 원 단위 100,000
export const FEE_MAX = 100000;
const DATE = /^\d{4}-\d{2}-\d{2}$/;
const DATE_MIN = '2000-01-01';
const DATE_MAX = '2099-12-31';

const nameOf = (table, code) => table.find(([c]) => c === code)?.[1] ?? code;

// 날짜 한 칸이 보낼 수 있는 값인지 ('' 포함, 계약 15 §3.1의 범위)
export const isDateValue = (value) => value === '' || (DATE.test(value) && value >= DATE_MIN && value <= DATE_MAX);

// 기간 칸의 문제 문구 (없으면 ''). 시작이 끝보다 늦으면 400이라 보내지 않음 (§3.1)
export function dateProblem(from, to) {
  if (!isDateValue(from) || !isDateValue(to)) return '날짜를 2000-01-01~2099-12-31 사이로 골라 주세요.';
  if (from && to && from > to) return '끝 날짜를 시작 날짜와 같거나 뒤로 골라 주세요.';
  return '';
}

// 출연료 칸의 문제 문구 (없으면 ''). 0 이상 정수(만 원)
export function feeProblem(value) {
  const text = String(value ?? '').trim();
  if (text === '') return '';
  if (!/^\d+$/.test(text) || Number(text) > FEE_MAX) return `0~${FEE_MAX.toLocaleString()} 사이의 숫자(만 원)로 적어 주세요.`;
  return '';
}

// 고른 조건이 하나라도 있는지 (지역 제외)
export function hasFilters(filters) {
  const f = { ...EMPTY_FILTERS, ...filters };
  return Boolean(f.dateFrom || f.dateTo || f.genres.length || f.eventTypes.length || String(f.feeMin).trim() || f.visibility);
}

// 서버 파라미터 (쓰지 않는 조건은 뺌, 빈 값은 400 §3.2). 출연료는 만 원 × 10,000 (§3.1)
export function filterParams(filters) {
  const f = { ...EMPTY_FILTERS, ...filters };
  const params = {};
  if (f.dateFrom) params.startDateFrom = f.dateFrom;
  if (f.dateTo) params.startDateTo = f.dateTo;
  if (f.genres.length) params.genres = [...f.genres];
  if (f.eventTypes.length) params.eventTypes = [...f.eventTypes];
  const fee = String(f.feeMin).trim();
  if (fee !== '' && !feeProblem(fee)) params.feeMin = Number(fee) * 10000;
  if (f.visibility) params.visibility = f.visibility;
  return params;
}

// 체험 모드: 예시 행사(한국어 이름) 거르기. 서버와 같은 뜻 (§3.1)
//   장르는 하나라도 겹치면, 행사 종류는 그중 하나면, 출연료는 예산 최대 ≥ 최소 출연료
export function matchesFilters(event, filters) {
  const f = { ...EMPTY_FILTERS, ...filters };
  if (f.dateFrom && event.date < f.dateFrom) return false;
  if (f.dateTo && event.date > f.dateTo) return false;
  if (f.genres.length && !event.genres.some((g) => f.genres.includes(genreCode(g)))) return false;
  if (f.eventTypes.length && !f.eventTypes.includes(eventTypeCode(event.eventType))) return false;
  const fee = String(f.feeMin).trim();
  if (fee !== '' && !feeProblem(fee) && !(Number(event.budgetMax) >= Number(fee))) return false;
  if (f.visibility && event.visibility !== f.visibility) return false;
  return true;
}

// '2026-12-18' → '12월 18일'
const monthDay = (date) => {
  const [, m, d] = date.split('-').map(Number);
  return `${m}월 ${d}일`;
};
// '2026-12-18' → '12.18'
const dotDay = (date) => date.slice(5).replace('-', '.');

// 기간 문구: '12월 18일~12월 31일', '12월 18일부터', '12월 31일까지' (short면 '12.18~12.31')
function dateText(from, to, short) {
  const fmt = short ? dotDay : monthDay;
  if (from && to) return `${fmt(from)}~${fmt(to)}`;
  if (from) return `${fmt(from)}부터`;
  if (to) return `${fmt(to)}까지`;
  return '';
}

// 조건 줄 버튼 글자. 고르지 않았으면 축 이름, 골랐으면 요약 (지역은 화면이 넘겨 줌)
export function pillLabel(axis, filters, regionText = '') {
  const f = { ...EMPTY_FILTERS, ...filters };
  const name = FILTER_AXES.find(([id]) => id === axis)?.[1] ?? axis;
  if (axis === 'date') return dateText(f.dateFrom, f.dateTo, true) || name;
  if (axis === 'region') return regionText || name;
  if (axis === 'genres' || axis === 'eventTypes') return f[axis].length ? `${name} ${f[axis].length}` : name;
  if (axis === 'feeMin') {
    const fee = String(f.feeMin).trim();
    return fee !== '' && !feeProblem(fee) ? `${Number(fee).toLocaleString()}만 원 이상` : name;
  }
  if (axis === 'visibility') return f.visibility ? nameOf(VISIBILITY_CHOICES, f.visibility).replace(/ \(.*\)$/, '') : name;
  return name;
}

// 골랐는지 (버튼을 파랗게)
export function isAxisActive(axis, filters, regionText = '') {
  return pillLabel(axis, filters, regionText) !== (FILTER_AXES.find(([id]) => id === axis)?.[1] ?? axis);
}

// 고른 조건 칩 [{ id, label, without(filters) }]. ×를 누르면 without으로 그 조건만 뺌 (지역 칩은 화면이 앞에 붙임)
export function appliedChips(filters) {
  const f = { ...EMPTY_FILTERS, ...filters };
  const chips = [];
  if (f.dateFrom || f.dateTo) {
    chips.push({ id: 'date', label: `기간: ${dateText(f.dateFrom, f.dateTo, false)}`, without: (x) => ({ ...x, dateFrom: '', dateTo: '' }) });
  }
  for (const axis of ['genres', 'eventTypes']) {
    const name = FILTER_AXES.find(([id]) => id === axis)[1];
    for (const code of f[axis]) {
      chips.push({
        id: `${axis}-${code}`,
        label: `${name}: ${nameOf(MULTI_CHOICES[axis], code)}`,
        without: (x) => ({ ...x, [axis]: x[axis].filter((c) => c !== code) }),
      });
    }
  }
  const fee = pillLabel('feeMin', f);
  if (fee !== '최소 출연료') chips.push({ id: 'feeMin', label: fee, without: (x) => ({ ...x, feeMin: '' }) });
  if (f.visibility) chips.push({ id: 'visibility', label: pillLabel('visibility', f), without: (x) => ({ ...x, visibility: '' }) });
  return chips;
}

// 여러 개 고르는 조건에서 한 값을 켜고 끔 (선택지 순서대로 둠)
export function toggleChoice(filters, axis, code) {
  const current = filters[axis] ?? [];
  const on = current.includes(code) ? current.filter((c) => c !== code) : [...current, code];
  const order = MULTI_CHOICES[axis].map(([c]) => c);
  return { ...filters, [axis]: order.filter((c) => on.includes(c)) };
}

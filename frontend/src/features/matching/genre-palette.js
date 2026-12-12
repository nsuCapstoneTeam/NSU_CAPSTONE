// 아티스트 매칭 결과 카드의 장르 색 (NSU-90). 색은 Figma '아티스트 매칭 · 다시 짠 안'의 장르 색상표와 같다.
// 추천 응답에는 곡 장르가 없어서(계약 02 §2.1·§2.2), 카드는 그 아티스트 프로필의 장르(계약 09 §3 genres)로 칠한다.
// 응답에 곡 장르가 생기면 그 값을 넘기면 된다. 색은 꾸밈이고 순위나 판정에 쓰지 않는다.
import { GENRE_CODES } from '../events/event-codes.js';

export const GENRE_COLORS = {
  POP: '#f2a8cf',
  BALLAD: '#bba4eb',
  ROCK: '#cceb83',
  HIPHOP: '#ee976c',
  RNB_SOUL: '#dca0c4',
  JAZZ: '#ebb576',
  ELECTRONIC: '#79dce9',
  ACOUSTIC: '#b7d197',
  CLASSICAL: '#e7d9bb',
  TROT: '#f7b977',
};

// 장르를 모를 때 쓰는 물결 색 (할래말래 파랑을 옅게)
export const DEFAULT_WAVE = { from: '#8fb4ff', to: '#bfd2ff' };

const ORDER = GENRE_CODES.map(([code]) => code);
const NAMES = Object.fromEntries(GENRE_CODES);

// 아는 장르만 계약 표 순서로, 중복 없이, 최대 3개 (모르는 값은 버린다. enum은 늘 수 있음)
export function knownGenres(codes) {
  if (!Array.isArray(codes)) return [];
  return ORDER.filter((code) => codes.includes(code)).slice(0, 3);
}

// 장르 코드 → 화면 이름 (모르면 null)
export function genreName(code) {
  return NAMES[code] ?? null;
}

// 장르 코드 → 짧은 이름 (결과 카드의 태그용). 한 줄에 가운뎃점이 하나만 오도록 '팝·대중가요' 같은 이름을 줄인다 (DESIGN.md)
const SHORT_NAMES = { POP: '팝', HIPHOP: '힙합', RNB_SOUL: 'R&B', ELECTRONIC: 'EDM', ACOUSTIC: '어쿠스틱' };
export function genreShortName(code) {
  return SHORT_NAMES[code] ?? genreName(code);
}

// 카드 물결의 두 색: 첫 장르 → 마지막 장르. 장르가 하나면 같은 색, 없으면 기본 파랑
export function genreWave(codes) {
  const genres = knownGenres(codes);
  if (genres.length === 0) return DEFAULT_WAVE;
  return { from: GENRE_COLORS[genres[0]], to: GENRE_COLORS[genres[genres.length - 1]] };
}

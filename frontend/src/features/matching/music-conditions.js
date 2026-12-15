// 검색창 즉시 추천의 음악 조건 선택지 (NSU-126). 선택지를 이 파일 한 곳에서 정한다.
// NSU-259: AI 담당이 모든 선택지를 열어도 된다고 해(2026-12-12) 막아 두었던 '준비 중' 선택지(NSU-159)를 없앴다. 서버 매핑 범위 확장과 함께 배포한다
// - 코드와 화면 이름: 행사 API docs/api/03_events.md §3.3, ADR recommendation_search_input/00 결정 2·3
// - 요청 규칙: docs/api/02_recommendation_trust_and_new_artist.md §8.2 (고른 필드만 보냄, 하나 이상, OTHER는 고르지 않은 것)
// 화면은 코드만 보낸다. 영어 검색 문구는 서버(Spring)가 만든다(서버 협의 016).
import { EVENT_TYPE_CODES, GENRE_CODES, GENRE_MAX } from '../events/event-codes.js';

// [코드, 화면 이름] (ADR 결정 3 표 순서)
export const MOOD_CODES = [
  ['ENERGETIC', '신나는'],
  ['CHEERFUL', '밝은'],
  ['EMOTIONAL', '감성적인'],
  ['CALM', '차분한'],
  ['ROMANTIC', '로맨틱한'],
  ['GRAND', '웅장한'],
];
export const TEMPO_CODES = [
  ['SLOW', '느림'],
  ['MEDIUM', '보통'],
  ['FAST', '빠름'],
];
// 곡에 들리는 목소리를 고르는 값이며, 아티스트의 성별을 고르는 값이 아니다(ADR 결정 3)
export const VOCAL_CODES = [
  ['INSTRUMENTAL', '연주곡'],
  ['WITH_VOCALS', '보컬 있음'],
  ['MALE_VOCALS', '남성 보컬'],
  ['FEMALE_VOCALS', '여성 보컬'],
];

// 화면에 그릴 축. multiple이면 여러 개(최대 max), 아니면 하나만 고르거나 고르지 않는다
export const AXES = [
  { key: 'eventType', label: '행사 종류', multiple: false, options: EVENT_TYPE_CODES },
  { key: 'genres', label: '장르', multiple: true, max: GENRE_MAX, options: GENRE_CODES },
  { key: 'mood', label: '분위기', multiple: false, options: MOOD_CODES },
  { key: 'tempo', label: '템포', multiple: false, options: TEMPO_CODES },
  { key: 'vocal', label: '보컬', multiple: false, options: VOCAL_CODES },
];

export const EMPTY_SELECTION = { eventType: null, genres: [], mood: null, tempo: null, vocal: null };

const axisOf = (key) => AXES.find((axis) => axis.key === key);

// 선택지 하나를 누른 결과. 하나만 고르는 축은 다시 누르면 해제, 장르는 최대 개수까지 더하고 다시 누르면 뺀다
export function toggleChoice(selection, key, code) {
  const axis = axisOf(key);
  if (!axis || !axis.options.some(([value]) => value === code)) return selection;
  if (!axis.multiple) return { ...selection, [key]: selection[key] === code ? null : code };
  const chosen = selection[key] ?? [];
  if (chosen.includes(code)) return { ...selection, [key]: chosen.filter((value) => value !== code) };
  if (chosen.length >= axis.max) return selection;
  return { ...selection, [key]: [...chosen, code] };
}

// 요청 본문: 고른 필드만, 표에 없는 값은 빼고, 장르는 계약 표 순서로 (계약 02 §8.2)
export function toRequestBody(selection) {
  const body = {};
  for (const axis of AXES) {
    const order = axis.options.map(([value]) => value);
    const known = (code) => order.includes(code);
    if (axis.multiple) {
      const values = [...new Set(selection?.[axis.key] ?? [])].filter(known);
      values.sort((a, b) => order.indexOf(a) - order.indexOf(b));
      if (values.length) body[axis.key] = values.slice(0, axis.max);
    } else if (known(selection?.[axis.key])) {
      body[axis.key] = selection[axis.key];
    }
  }
  return body;
}

// 검색할 수 있는지: 하나 이상 골랐는가. 행사 종류 OTHER(기타)는 검색 문구에서 빠지므로 세지 않는다 (계약 02 §8.2)
export function hasCondition(selection) {
  const body = toRequestBody(selection);
  return Object.entries(body).some(([key, value]) => !(key === 'eventType' && value === 'OTHER'));
}

// 코드 → 화면 이름
export function choiceLabel(key, code) {
  return axisOf(key)?.options.find(([value]) => value === code)?.[1] ?? null;
}

// 고른 조건을 한국어 한 문장으로 (화면 표시 전용, 서버에는 코드만 보낸다)
// 문장에서는 가운뎃점이 이어지지 않게 짧은 이름을 쓴다 (DESIGN.md: 한 줄에 가운뎃점은 하나까지)
const SENTENCE_EVENT = {
  UNIVERSITY_FESTIVAL: '대학 축제',
  CAMPUS_EVENT: '동아리나 학과 행사',
  LOCAL_FESTIVAL: '지역 축제',
  CORPORATE_EVENT: '기업 행사',
  CONCERT: '콘서트',
  SMALL_VENUE: '카페 공연',
  WEDDING: '결혼식',
};
const SENTENCE_GENRE = {
  POP: '팝',
  BALLAD: '발라드',
  ROCK: '록',
  HIPHOP: '힙합',
  RNB_SOUL: 'R&B',
  JAZZ: '재즈',
  ELECTRONIC: 'EDM',
  ACOUSTIC: '어쿠스틱',
  CLASSICAL: '클래식',
  TROT: '트로트',
};
// 분위기: [뒤에 템포가 올 때, 홀로 쓸 때]
const SENTENCE_MOOD = {
  ENERGETIC: ['신나고', '신나는'],
  CHEERFUL: ['밝고', '밝은'],
  EMOTIONAL: ['감성적이고', '감성적인'],
  CALM: ['차분하고', '차분한'],
  ROMANTIC: ['로맨틱하고', '로맨틱한'],
  GRAND: ['웅장하고', '웅장한'],
};
const SENTENCE_TEMPO = { SLOW: '느린', MEDIUM: '보통 빠르기의', FAST: '빠른' };
const SENTENCE_VOCAL = { WITH_VOCALS: '보컬이 있는', MALE_VOCALS: '남성 보컬의', FEMALE_VOCALS: '여성 보컬의' };

// 예: '대학 축제에 어울리는, 여성 보컬의 신나고 빠른 팝 또는 록 음악을 찾고 있어요.'
// 고른 것이 없으면(또는 '기타'만) 빈 글자
export function describeSelection(selection) {
  if (!hasCondition(selection)) return '';
  const body = toRequestBody(selection);
  const event = SENTENCE_EVENT[body.eventType];
  const vocal = SENTENCE_VOCAL[body.vocal];
  const mood = SENTENCE_MOOD[body.mood];
  const tempo = SENTENCE_TEMPO[body.tempo];
  const genres = (body.genres ?? []).map((code) => SENTENCE_GENRE[code]);
  const genreText =
    genres.length <= 1 ? (genres[0] ?? '') : `${genres.slice(0, -1).join(', ')} 또는 ${genres.at(-1)}`;
  const feel = mood && tempo ? `${mood[0]} ${tempo}` : (mood?.[1] ?? tempo ?? '');
  const noun = body.vocal === 'INSTRUMENTAL' ? '연주곡' : '음악';
  const lead = event ? `${event}에 어울리는${vocal ? ',' : ''}` : '';
  const words = [lead, vocal, feel, genreText, noun].filter(Boolean);
  return `${words.join(' ')}을 찾고 있어요.`;
}

// 아티스트 매칭 조건 고르기의 질문 글, 선택지 색, 선택지 아이콘 (NSU-277)
// Figma '매칭 조건 고르기 · 최종 시안 (둘레 파형 CD)'와 같은 값이다. 색과 아이콘은 꾸밈이라 고른 내용은 늘 글자로 함께 보인다.
// - fill: 고른 칸 바탕, CD 둘레 막대 색 (진한 글자 #142840과 4.5:1 이상)
// - deep: 고르지 않은 칸의 아이콘, 영어 질문 글자 (밝은 바탕 #f2f6fd에서 3.6:1 이상)
// 장르 fill은 결과 카드의 장르 색(genre-palette.js)과 같다.
import { GENRE_COLORS } from './genre-palette.js';
import { AXES } from './music-conditions.js';

export const OPTION_COLORS = {
  eventType: {
    UNIVERSITY_FESTIVAL: { fill: '#86b4ff', deep: '#2a7bff' },
    CAMPUS_EVENT: { fill: '#b9cdf2', deep: '#497ddd' },
    LOCAL_FESTIVAL: { fill: '#95d3a2', deep: '#2a9140' },
    CORPORATE_EVENT: { fill: '#b9c3d4', deep: '#507ecc' },
    CONCERT: { fill: '#f3c85a', deep: '#a3790c' },
    SMALL_VENUE: { fill: '#d6b08a', deep: '#ae7033' },
    WEDDING: { fill: '#f4c6d7', deep: '#dc4a80' },
    OTHER: { fill: '#d3dbe7', deep: '#4c7fcb' },
  },
  genres: {
    POP: { fill: GENRE_COLORS.POP, deep: '#e23e94' },
    BALLAD: { fill: GENRE_COLORS.BALLAD, deep: '#8f69de' },
    ROCK: { fill: GENRE_COLORS.ROCK, deep: '#698b16' },
    HIPHOP: { fill: GENRE_COLORS.HIPHOP, deep: '#d65719' },
    RNB_SOUL: { fill: GENRE_COLORS.RNB_SOUL, deep: '#cd539c' },
    JAZZ: { fill: GENRE_COLORS.JAZZ, deep: '#b76f1b' },
    ELECTRONIC: { fill: GENRE_COLORS.ELECTRONIC, deep: '#198c9b' },
    ACOUSTIC: { fill: GENRE_COLORS.ACOUSTIC, deep: '#608d29' },
    CLASSICAL: { fill: GENRE_COLORS.CLASSICAL, deep: '#9e7a2e' },
    TROT: { fill: GENRE_COLORS.TROT, deep: '#c0680b' },
  },
  mood: {
    ENERGETIC: { fill: '#ffa05e', deep: '#d85900' },
    CHEERFUL: { fill: '#ffe07a', deep: '#9e7900' },
    EMOTIONAL: { fill: '#c4a9ef', deep: '#9564e2' },
    CALM: { fill: '#9dd5cb', deep: '#298d7b' },
    ROMANTIC: { fill: '#ff9acb', deep: '#e0117a' },
    GRAND: { fill: '#a7b1f2', deep: '#6476e8' },
  },
  // 템포는 보라 한 가지를 빠를수록 진하게, 보컬은 하늘색 한 가지 (성별 고정색을 쓰지 않음)
  tempo: {
    SLOW: { fill: '#d9ccff', deep: '#8961ff' },
    MEDIUM: { fill: '#bca6ff', deep: '#8961ff' },
    FAST: { fill: '#9e80ff', deep: '#8961ff' },
  },
  vocal: {
    INSTRUMENTAL: { fill: '#c6eafb', deep: '#0b87c0' },
    WITH_VOCALS: { fill: '#8ed7f8', deep: '#0b87c0' },
    MALE_VOCALS: { fill: '#4fc3f7', deep: '#0b87c0' },
    FEMALE_VOCALS: { fill: '#7fdfe4', deep: '#1f8c92' },
  },
};

// 질문 글. en은 꾸밈(화면 읽기에서 숨김), ko가 제목이다
export const QUESTIONS = {
  eventType: {
    en: "What's the occasion?",
    ko: '어떤 행사에서 음악이 필요해요?',
    help: '하나만 고를 수 있어요. 고르지 않고 넘어가도 돼요.',
  },
  genres: {
    en: 'Which genres?',
    ko: '어떤 장르가 어울려요?',
    help: '3개까지 고를 수 있어요. 고른 색이 장르 칸에 번갈아 들어가요.',
  },
  mood: {
    en: "What's the vibe?",
    ko: '어떤 분위기면 좋아요?',
    help: '하나만 고를 수 있어요. 고르지 않고 넘어가도 돼요.',
  },
  tempo: { en: 'How fast?', ko: '어떤 빠르기가 좋아요?', help: '하나만 고를 수 있어요. 빠를수록 진한 보라예요.' },
  vocal: {
    en: 'Any vocals?',
    ko: '어떤 목소리가 들리면 좋아요?',
    help: '하나만 고를 수 있어요. 고르지 않고 추천받아도 돼요.',
  },
};

// 선택지 색 (모르는 값이면 null)
export function optionColor(axisKey, code) {
  return OPTION_COLORS[axisKey]?.[code] ?? null;
}

// 그 질문에서 가장 나중에 고른 값 (장르는 마지막에 고른 것, 없으면 null)
export function latestChoice(axisKey, selection) {
  const value = selection?.[axisKey];
  if (Array.isArray(value)) return value.length ? value[value.length - 1] : null;
  return value ?? null;
}

// 영어 질문 색: 고른 선택지의 deep(밝은 화면)과 fill(어두운 화면). 고르지 않았으면 null(기본 파랑)
export function headlineColors(axisKey, selection) {
  const color = optionColor(axisKey, latestChoice(axisKey, selection));
  return color ? { light: color.deep, dark: color.fill } : null;
}

// CD 둘레 5칸의 색. 칸마다 고른 선택지의 fill 목록 (장르는 고른 순서, 고르지 않았으면 빈 목록)
export function zoneColors(selection) {
  return AXES.map((axis) => {
    const value = selection?.[axis.key];
    const codes = Array.isArray(value) ? value : value ? [value] : [];
    return codes.map((code) => optionColor(axis.key, code)?.fill).filter(Boolean);
  });
}

// 선 아이콘 (32칸 격자, 선 굵기 1.8, 둥근 끝). 꾸밈이라 화면 읽기에서 숨긴다. 'rotate:'로 시작하면 기울여 그린다
const MIC = 'M12 8 a4 4 0 0 1 8 0 v6 a4 4 0 0 1 -8 0 z M8 14 a8 8 0 0 0 16 0 M16 22 V27 M11 27 H21';
const SMALL_MIC =
  'M8 8.5 a3.5 3.5 0 0 1 7 0 v5 a3.5 3.5 0 0 1 -7 0 z M5 13.5 a6.5 6.5 0 0 0 13 0 M11.5 20 V25 M8 25 H15';
const GAUGE = 'M5 22 A11 11 0 0 1 27 22 M16 22 a1.5 1.5 0 1 0 0.1 0';
export const CHOICE_ICONS = {
  UNIVERSITY_FESTIVAL: 'M3 12 L16 6 L29 12 L16 18 Z M9 15 V21 C9 24 23 24 23 21 V15 M29 12 V19',
  CAMPUS_EVENT:
    'M7 12 a4 4 0 1 0 8 0 a4 4 0 1 0 -8 0 M3.5 26 C3.5 19.5 18.5 19.5 18.5 26 M19 13 a3.5 3.5 0 1 0 7 0 a3.5 3.5 0 1 0 -7 0 M20.5 20.2 C25 19.5 28.5 21.5 28.5 26',
  LOCAL_FESTIVAL:
    'M3 6 C10 11 22 11 29 6 M7 8.3 L9 14.5 L11.2 9.6 M14 10 L16 16.5 L18 10 M20.8 9.6 L23 14.5 L25 8.3 M8 27 L16 19 L24 27 M4 27 H28 M16 19 V27',
  CORPORATE_EVENT:
    'M7 28 V6 H21 V28 M21 12 H26 V28 M4 28 H28 M11 10 H13 M15 10 H17 M11 15 H13 M15 15 H17 M11 20 H13 M15 20 H17 M13 28 V24 H15 V28',
  CONCERT: 'M7 4 h5 M20 4 h5 M8 5 L4 19 M11 5 L14 19 M21 5 L18 19 M24 5 L28 19 M3 23 H29 M5 23 V28 M27 23 V28',
  SMALL_VENUE:
    'M6 12 H22 V20 a6 6 0 0 1 -6 6 h-4 a6 6 0 0 1 -6 -6 Z M22 14 h2 a3 3 0 0 1 0 6 h-2 M11 4 c-1.5 2 1.5 3 0 5 M16 4 c-1.5 2 1.5 3 0 5',
  WEDDING:
    'M6 19.5 a6 6 0 1 0 12 0 a6 6 0 1 0 -12 0 M14 19.5 a6 6 0 1 0 12 0 a6 6 0 1 0 -12 0 M9 10 L11 7 H13 L15 10 L12 13 Z',
  OTHER:
    'M7.5 16 a1.5 1.5 0 1 0 3 0 a1.5 1.5 0 1 0 -3 0 M14.5 16 a1.5 1.5 0 1 0 3 0 a1.5 1.5 0 1 0 -3 0 M21.5 16 a1.5 1.5 0 1 0 3 0 a1.5 1.5 0 1 0 -3 0',
  POP: 'M15 4 L17.3 12.7 L26 15 L17.3 17.3 L15 26 L12.7 17.3 L4 15 L12.7 12.7 Z M25 22 V28 M22 25 H28',
  BALLAD:
    'M14 23 a4 3.2 0 1 1 -8 0 a4 3.2 0 1 1 8 0 M14 23 V6 M22 17 C17.5 14 17.5 10.5 19.5 9.5 C20.8 8.8 22 9.8 22 10.8 C22 9.8 23.2 8.8 24.5 9.5 C26.5 10.5 26.5 14 22 17 Z',
  ROCK: 'rotate:M14.5 2.5 h3 v4 h-3 z M16 6.5 V15.5 M16 14 L12 15.5 L13.5 18.5 L9.5 22 L11.5 28.5 L19 28.5 L23 21.5 L19.5 18.5 L21 15 Z M13.5 23 H18.5',
  HIPHOP:
    'M4 11 H28 V26 H4 Z M9 11 V7 H23 V11 M6.5 18.5 a3.5 3.5 0 1 0 7 0 a3.5 3.5 0 1 0 -7 0 M18.5 18.5 a3.5 3.5 0 1 0 7 0 a3.5 3.5 0 1 0 -7 0 M15 15 H17',
  RNB_SOUL:
    'M19 5 A11 11 0 1 0 27 21 A9 9 0 0 1 19 5 Z M24 6 V12 M24 6 L27 7 M24 12 a1.5 1.2 0 1 1 -3 0 a1.5 1.2 0 1 1 3 0',
  JAZZ: 'M20 3 H25 M22.5 3 V19 C22.5 25 18 28 13.5 26.5 C9.5 25 8.5 21.5 10.5 19 L13 17.5 L15.5 21.5 M19.5 8 H22.5 M19.5 12 H22.5 M19.5 16 H22.5',
  ELECTRONIC: 'M6 20 V12 M11 24 V8 M16 22 V10 M21 27 V5 M26 19 V13',
  ACOUSTIC:
    'M14.5 2.5 h3 v4 h-3 z M16 6.5 V15.5 M16 14 C12 14 11 16 12 18.5 C8 19.5 8 24 10 26.5 C12 29 20 29 22 26.5 C24 24 24 19.5 20 18.5 C21 16 20 14 16 14 Z M14 22 a2 2 0 1 0 4 0 a2 2 0 1 0 -4 0',
  CLASSICAL:
    'M16.5 28 V4 C21 6 21.5 11 16.5 14 C10.5 17.5 10 22.5 13.5 24.5 C17.5 26.5 22 23.5 20 19.5 C18.5 16.5 13.5 17.5 14.5 21 M16.5 28 C14.5 29.5 12 28.5 12.5 26.5',
  TROT: 'M17 10 a5 5 0 1 0 10 0 a5 5 0 1 0 -10 0 M18.5 13.5 L8 24 L10 26 L20.5 15.5 M5 5 V10 M2.5 7.5 H7.5 M25 21 V26 M22.5 23.5 H27.5',
  ENERGETIC:
    'M5 27 L10 13 L19 22 Z M14 8 L15 4.5 M20 11 L24.5 8.5 M22 16 L27.5 16 M19 4 L19.1 4 M27 5 L27.1 5 M27.5 11 L27.6 11',
  CHEERFUL:
    'M11 16 a5 5 0 1 0 10 0 a5 5 0 1 0 -10 0 M16 4 V7 M16 25 V28 M4 16 H7 M25 16 H28 M7.5 7.5 L9.6 9.6 M22.4 22.4 L24.5 24.5 M7.5 24.5 L9.6 22.4 M22.4 9.6 L24.5 7.5',
  EMOTIONAL: 'M9 20 a7 7 0 0 1 14 0 M4 20 H28 M8 24 H24 M12 28 H20 M16 6 V9 M7 10 L9 12 M25 10 L23 12',
  CALM: 'M4 11 C8 8 12 14 16 11 C20 8 24 14 28 11 M4 17 C8 14 12 20 16 17 C20 14 24 20 28 17 M4 23 C8 20 12 26 16 23 C20 20 24 26 28 23',
  ROMANTIC: 'M16 27 C5 20 4 13 7.5 9.5 C10.5 6.5 14 8 16 11 C18 8 21.5 6.5 24.5 9.5 C28 13 27 20 16 27 Z',
  GRAND: 'M5 24 L4 10 L11 16 L16 7 L21 16 L28 10 L27 24 Z M5 28 H27',
  SLOW: `${GAUGE} M16 22 L8.5 16`,
  MEDIUM: `${GAUGE} M16 22 L16 12`,
  FAST: `${GAUGE} M16 22 L23.5 16`,
  INSTRUMENTAL:
    'M4 9 H28 V25 H4 Z M10 9 V25 M16 9 V25 M22 9 V25 M8.5 9 V17 H11.5 V9 M14.5 9 V17 H17.5 V9 M20.5 9 V17 H23.5 V9',
  WITH_VOCALS: MIC,
  MALE_VOCALS: `${SMALL_MIC} M19 16 C21 10 23 10 25 16 C27 22 29 22 30 16`,
  FEMALE_VOCALS: `${SMALL_MIC} M19 16 L20.4 12 L21.8 20 L23.2 12 L24.6 20 L26 12 L27.4 20 L28.8 16`,
};

// 아이콘 경로와 기울기 (모르는 값이면 null)
export function choiceIcon(code) {
  const path = CHOICE_ICONS[code];
  if (!path) return null;
  return path.startsWith('rotate:') ? { d: path.slice(7), rotate: true } : { d: path, rotate: false };
}

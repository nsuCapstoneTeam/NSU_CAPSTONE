// 관심 아티스트 (행사 관계자, 계약 docs/api/18_saved_artists.md, NSU-260)
// 서버 모드는 관심 아티스트 API, 체험 모드는 이 브라우저(hm-mvp-saved-v1)에 아티스트 ID 배열로 저장합니다.
// 화면 없이 값만 다루는 순수 함수 (실행 테스트: node --test src/features/my-page/saved-artists.test.js)
import { ERROR_MESSAGES as AUTH_ERROR_MESSAGES, errorMessageOf, formatWait } from '../auth/api/auth-api.js';
import { provinceName } from '../event-search/event-search.js';
import { genreShortName, knownGenres } from '../matching/genre-palette.js';
import { demoSavedArtist } from '../matching/demo-instant-results.js';
import { regionLabel } from './event-place.js';
import { describeVerifications } from './verification-badge.js';

export const SAVED_LIMIT = 100; // 저장할 수 있는 아티스트 수 (계약 §3)

// 새로고침 때 저장소에서 읽은 값이 저장 목록 형식인지 확인 (NSU-139)
// id가 지금 데이터에 있는지는 보지 않음. 모르는 id는 카드를 만들 때 건너뜀
export function isSavedArtistList(value) {
  return Array.isArray(value) && value.every((id) => typeof id === 'string' && id !== '');
}

const isObject = (value) => value !== null && typeof value === 'object' && !Array.isArray(value);
const texts = (value) => (Array.isArray(value) ? value.filter((v) => typeof v === 'string') : []);
const textOrNull = (value) => (typeof value === 'string' && value.trim() ? value : null);
const won = (value) => (Number.isInteger(value) && value >= 0 ? value : null);

// 목록 항목(계약 §2.2) → 화면 값. artistId가 없으면 null
export function toSavedItem(data) {
  if (!isObject(data) || typeof data.artistId !== 'string' || !data.artistId) return null;
  const artist = isObject(data.artist) ? data.artist : {};
  return {
    artistId: data.artistId,
    savedAt: typeof data.savedAt === 'string' ? data.savedAt : null,
    artist: {
      name: textOrNull(artist.name),
      profileImageUrl: textOrNull(artist.profileImageUrl),
      artistTypes: texts(artist.artistTypes),
      genres: texts(artist.genres),
      regionCodes: texts(artist.regionCodes),
      feeMin: won(artist.feeMin),
      feeMax: won(artist.feeMax),
    },
    trustProfile: isObject(data.trustProfile) ? data.trustProfile : null,
  };
}

// 목록 페이지(계약 00 §5 offset) → { items, totalPages }. 모양이 다르면 null
export function toSavedPage(data) {
  if (!isObject(data) || !Array.isArray(data.items) || !Number.isInteger(data.totalPages) || data.totalPages < 0) return null;
  const items = data.items.map(toSavedItem);
  if (items.some((item) => item === null)) return null;
  return { items, totalPages: data.totalPages };
}

// 체험 모드: 저장한 ID → 목록 항목. 서버처럼 최근에 저장한 아티스트가 먼저 (계약 §2.2)
// 지금 예시 아티스트가 아닌 ID(예전 매칭 화면의 ID 등)는 건너뜀
export const demoSavedItems = (ids) => [...ids].reverse().map(demoSavedArtist).filter(Boolean);

// 원 → '30만 원' (만 원 단위로 나눠지지 않으면 '12,500원')
function wonText(value) {
  return value % 10000 === 0 ? `${(value / 10000).toLocaleString('ko-KR')}만 원` : `${value.toLocaleString('ko-KR')}원`;
}
// 출연료 범위: '30만~80만 원' (둘 다 만 원 단위가 아니면 '12,500원~3만 원'). 없으면 ''
export function feeText(min, max) {
  if (min === null || max === null || min > max) return '';
  if (min === max) return wonText(min);
  if (min % 10000 === 0 && max % 10000 === 0) {
    return `${(min / 10000).toLocaleString('ko-KR')}만~${(max / 10000).toLocaleString('ko-KR')}만 원`;
  }
  return `${wonText(min)}~${wonText(max)}`;
}
// 공연 가능 지역: 시·도('11')나 시·군·구('41110') 코드 → '서울특별시, 경기도 수원시'. 셋을 넘으면 '외 N곳'
export function regionText(codes) {
  const names = codes.map((code) => (code.length === 2 ? provinceName(code) : regionLabel(code))).filter(Boolean);
  if (names.length <= 3) return names.join(', ');
  return `${names.slice(0, 3).join(', ')} 외 ${names.length - 3}곳`;
}

// 목록 항목 → 카드에 보일 값. 이름이 없으면 프로필을 아직 채우지 않은 아티스트 (계약 §9)
export function savedArtistCard(item) {
  const { artist } = item;
  // 짧은 이름: '팝·대중가요'처럼 가운뎃점이 든 이름이 한 줄에 둘 오지 않게 (DESIGN.md)
  const genres = knownGenres(artist.genres).map(genreShortName).filter(Boolean);
  return {
    id: item.artistId,
    name: artist.name ?? '이름 없는 아티스트',
    noProfile: artist.name === null,
    image: artist.profileImageUrl,
    tone: [...item.artistId].reduce((sum, ch) => sum + ch.charCodeAt(0), 0) % 4,
    badge: describeVerifications(item.trustProfile?.verifications ?? []),
    sub: artist.name === null ? '프로필을 아직 채우지 않았어요' : genres.join(', ') || '장르를 정하지 않았어요',
    meta: [
      ['공연 가능 지역', regionText(artist.regionCodes) || '정하지 않았어요'],
      ['출연료', feeText(artist.feeMin, artist.feeMax) || '정하지 않았어요'],
    ],
  };
}

// 실패 → 안내 { message, action }
//   action: 'drop'(그 아티스트를 저장 목록에서 뺌) · 'reload'(저장됐는지 몰라 목록을 다시 읽음) · 'keep'
const MESSAGES = {
  ...AUTH_ERROR_MESSAGES,
  AUTHENTICATION_REQUIRED: '로그인 시간이 지났어요. 다시 로그인해 주세요.',
  ACCESS_DENIED: '이 계정은 지금 관심 아티스트를 저장할 수 없어요.',
  DEMO_WRITE_NOT_ALLOWED: '시연 서버에서는 팀 계정만 관심 아티스트를 저장할 수 있어요.',
  INVALID_ARTIST_ID: '아티스트 정보가 맞지 않아요. 다시 추천받아 주세요.',
  ARTIST_NOT_FOUND: '지금은 볼 수 없는 아티스트라 저장할 수 없어요.',
  SAVED_ARTIST_LIMIT_EXCEEDED: `관심 아티스트는 ${SAVED_LIMIT}명까지 저장할 수 있어요. 마이페이지에서 몇 명을 해제한 뒤 저장해 주세요.`,
  SAVED_ARTIST_BUSY: '처리하는 중이라 바꾸지 못했어요. 잠시 뒤 다시 시도해 주세요.',
  TOO_MANY_REQUESTS: '요청이 너무 많아요. 잠시 뒤 다시 시도해 주세요.',
};
const KEEP = new Set([
  'AUTHENTICATION_REQUIRED',
  'ACCESS_DENIED',
  'DEMO_WRITE_NOT_ALLOWED',
  'INVALID_ARTIST_ID',
  'SAVED_ARTIST_LIMIT_EXCEEDED',
  'SAVED_ARTIST_BUSY',
  'TOO_MANY_REQUESTS',
  'VALIDATION_ERROR',
]);

// 404는 저장에서만 온다(해제는 늘 204, 계약 §4). 저장한 적 없는 아티스트이므로 '뺐다'고 하지 않음
export function savedErrorOf({ code, status = 0, retryAfterSeconds = null } = {}) {
  if (code === 'TOO_MANY_REQUESTS' && retryAfterSeconds) {
    return { action: 'keep', message: `요청이 너무 많아요. ${formatWait(retryAfterSeconds)} 뒤에 다시 시도해 주세요.` };
  }
  if (code === 'ARTIST_NOT_FOUND') return { action: 'drop', message: MESSAGES.ARTIST_NOT_FOUND };
  if (KEEP.has(code)) return { action: 'keep', message: errorMessageOf(MESSAGES, code, status) };
  // 응답을 못 받았거나 서버 오류: 바뀌었는지 모르므로 목록을 다시 읽어 맞춤
  return { action: 'reload', message: '저장 상태를 확인하지 못해 목록을 다시 불러왔어요. 버튼 상태를 확인해 주세요.' };
}

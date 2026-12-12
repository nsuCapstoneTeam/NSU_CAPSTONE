// 아티스트 프로필 열람 API 창구 (계약 docs/api/09_artist_profile.md §1·§3·§4.2, NSU-90)
// 행사 관계자가 추천 결과의 아티스트 프로필을 본다. 결과 카드는 장르 색에, 프로필 보기(NSU-260)는 전체 값에 쓴다.
// 체험(demo) 모드는 서버를 부르지 않고 예시 프로필을 돌려준다.
import { ERROR_MESSAGES as AUTH_ERROR_MESSAGES, errorCodeOf, errorMessageOf } from '../auth/api/auth-api.js';
import { demoArtistProfile } from './demo-instant-results.js';

export const ERROR_MESSAGES = {
  ...AUTH_ERROR_MESSAGES,
  INVALID_ARTIST_ID: '아티스트 정보가 맞지 않아요. 다시 추천받아 주세요.',
  ARTIST_NOT_FOUND: '지금은 볼 수 없는 아티스트예요.',
};

export class ArtistProfileApiError extends Error {
  constructor(code, status = 0) {
    super(errorMessageOf(ERROR_MESSAGES, code, status));
    this.name = 'ArtistProfileApiError';
    this.code = code;
    this.status = status;
  }
}

function parseJson(text) {
  if (!text) return null;
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

const list = (value) => (Array.isArray(value) ? value.filter((v) => typeof v === 'string') : []);
const text = (value) => (typeof value === 'string' && value.trim() ? value : null);
const won = (value) => (Number.isInteger(value) && value >= 0 ? value : null);

// 응답 본문 → 화면이 쓰는 모양. 프로필이 없으면(updatedAt = null) exists: false (계약 §3 불변식)
export function toArtistProfile(data) {
  if (!data || typeof data !== 'object') return null;
  const feeMin = won(data.feeMin);
  const feeMax = won(data.feeMax);
  const hasFee = feeMin !== null && feeMax !== null && feeMin <= feeMax;
  return {
    exists: data.updatedAt != null && text(data.name) !== null,
    name: text(data.name),
    bio: text(data.bio),
    artistTypes: list(data.artistTypes),
    genres: list(data.genres),
    regionCodes: list(data.regionCodes),
    feeMin: hasFee ? feeMin : null,
    feeMax: hasFee ? feeMax : null,
    profileImageUrl: text(data.profileImageUrl),
  };
}

// mode: 'server' | 'demo', fetchImpl·authHeader: 테스트에서 바꿔 끼운다
export function createArtistProfileApi({ mode = 'demo', fetchImpl = (...args) => fetch(...args), authHeader = () => ({}) } = {}) {
  return {
    getProfile: async (artistId) => {
      if (mode !== 'server') {
        const demo = demoArtistProfile(artistId);
        if (!demo) throw new ArtistProfileApiError('ARTIST_NOT_FOUND', 404);
        return toArtistProfile(demo);
      }
      let response;
      try {
        response = await fetchImpl(`/api/v1/artists/${encodeURIComponent(artistId)}/profile`, {
          method: 'GET',
          headers: { ...authHeader() },
        });
      } catch {
        throw new ArtistProfileApiError('NETWORK_ERROR');
      }
      const data = parseJson(await response.text().catch(() => ''));
      if (!response.ok) throw new ArtistProfileApiError(errorCodeOf(data, response.status), response.status);
      const profile = toArtistProfile(data);
      if (!profile) throw new ArtistProfileApiError('UNKNOWN_ERROR', response.status);
      return profile;
    },
  };
}

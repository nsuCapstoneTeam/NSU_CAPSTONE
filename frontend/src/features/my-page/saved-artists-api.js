// 관심 아티스트 API 창구 (계약 docs/api/18_saved_artists.md, NSU-260)
// 서버 모드에서만 부릅니다. 체험 모드는 use-saved-artists.js가 이 브라우저에 저장합니다.
// 저장·해제는 멱등이라 같은 요청을 다시 보내도 되지만, 여기서는 한 번만 보내고 실패하면 화면이 목록을 다시 읽습니다.
import { errorCodeOf, parseRetryAfter } from '../auth/api/auth-api.js';
import { toSavedPage } from './saved-artists.js';

const PAGE_SIZE = 100; // 저장 집합을 만들 때 한 번에 받는 수 (계약 §9)

export class SavedArtistsApiError extends Error {
  constructor(code, status = 0, retryAfterSeconds = null) {
    super(code);
    this.name = 'SavedArtistsApiError';
    this.code = code;
    this.status = status;
    this.retryAfterSeconds = retryAfterSeconds;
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

function createServerApi({ fetchImpl, authHeader }) {
  async function request(method, path) {
    let response;
    let text;
    try {
      response = await fetchImpl(path, { method, headers: { ...authHeader() } });
      text = await response.text();
    } catch {
      throw new SavedArtistsApiError('NETWORK_ERROR');
    }
    const data = parseJson(text);
    if (!response.ok) {
      const code =
        response.status === 401 ? 'AUTHENTICATION_REQUIRED' : response.status === 400 && !data?.code ? 'VALIDATION_ERROR' : errorCodeOf(data, response.status);
      throw new SavedArtistsApiError(code, response.status, parseRetryAfter(response.headers?.get('retry-after') ?? undefined));
    }
    return data;
  }
  const one = (artistId) => `/api/v1/me/saved-artists/${encodeURIComponent(artistId)}`;

  return {
    mode: 'server',
    // 저장한 아티스트 전체 (서버 순서 그대로). totalPages까지 다음 쪽도 모두 읽음 (§9)
    // 정지가 풀려 상한 100명을 넘은 목록도 모두 보여 준다 (§3). 빈 쪽이 오면 거기서 멈춤
    async list() {
      const items = [];
      const seen = new Set();
      for (let page = 0, totalPages = 1; page < totalPages; page += 1) {
        const data = toSavedPage(await request('GET', `/api/v1/me/saved-artists?page=${page}&size=${PAGE_SIZE}`));
        if (!data) throw new SavedArtistsApiError('INVALID_RESPONSE');
        if (data.items.length === 0) break;
        for (const item of data.items) {
          if (seen.has(item.artistId)) continue;
          seen.add(item.artistId);
          items.push(item);
        }
        totalPages = data.totalPages;
      }
      return items;
    },
    save: (artistId) => request('PUT', one(artistId)).then(() => null),
    remove: (artistId) => request('DELETE', one(artistId)).then(() => null),
  };
}

// mode: 'server' | 'demo'. 체험 모드 창구는 부르지 않으므로 mode만 둠
export function createSavedArtistsApi({ mode = 'demo', fetchImpl = (...args) => fetch(...args), authHeader = () => ({}) } = {}) {
  return mode === 'server' ? createServerApi({ fetchImpl, authHeader }) : { mode: 'demo' };
}

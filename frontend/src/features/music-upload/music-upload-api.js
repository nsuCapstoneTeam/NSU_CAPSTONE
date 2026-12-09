// 곡 업로드 API 창구 (계약 docs/api/04_music.md §2, NSU-200)
// 화면은 이 파일의 함수만 부릅니다. 실패하면 MusicUploadApiError를 던지고, code로 어떤 실패인지 구분합니다.
// 서버 모드는 POST /api/v1/me/music (multipart/form-data). 체험 모드는 서버에 보내지 않고 올린 것처럼 응답만 만듭니다.
import { errorCodeOf, parseRetryAfter } from '../auth/api/auth-api.js';
import { demoSongs, saveDemoSong } from './demo-music-store.js';
import { toFormData } from './music-upload-rules.js';

export const MUSIC_PATH = '/api/v1/me/music';

// 응답을 이 시간 안에 받지 못하면 연결 실패로 본다. 서버의 업로드 트랜잭션 상한(2분)보다 넉넉히
const TIMEOUT_MS = 150000;

export class MusicUploadApiError extends Error {
  constructor(code, status = 0, retryAfterSeconds = null) {
    super(code);
    this.name = 'MusicUploadApiError';
    this.code = code;
    this.status = status;
    this.retryAfterSeconds = retryAfterSeconds;
  }
}

const isObject = (value) => value !== null && typeof value === 'object' && !Array.isArray(value);

// 곡 응답(계약 §1.1) → 화면 곡. 모양이 다르면 null
export function toSong(data) {
  if (!isObject(data) || typeof data.musicId !== 'string' || !data.musicId || typeof data.title !== 'string') return null;
  const rights = isObject(data.rights) ? data.rights : {};
  return {
    musicId: data.musicId,
    title: data.title,
    basis: typeof rights.basis === 'string' ? rights.basis : null,
    isRegistrationMatched: rights.isRegistrationMatched === true,
    registrySource: typeof rights.registrySource === 'string' ? rights.registrySource : null,
    isSuspended: rights.isSuspended === true,
    audioStatus: typeof data.audioStatus === 'string' ? data.audioStatus : null,
    createdAt: typeof data.createdAt === 'string' ? data.createdAt : null,
  };
}

// 내 곡 목록 응답(계약 §1.2) → { items, deletedItems }. 모양이 다르면 null. 모양이 다른 곡 하나 때문에 목록 전체를 버리지 않는다
export function toMusicList(data) {
  if (!isObject(data) || !Array.isArray(data.items)) return null;
  return {
    items: data.items.map(toSong).filter(Boolean),
    deletedItems: Array.isArray(data.deletedItems) ? data.deletedItems.filter((d) => isObject(d) && typeof d.musicId === 'string') : [],
  };
}

function parseJson(text) {
  if (!text) return null;
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

// 응답을 못 받았거나 5xx면 같은 파일과 입력으로 다시 보낸다 (계약 §2.3 "화면이 할 일")
const retryable = (error) => error.code === 'NETWORK_ERROR' || error.status >= 500;

// fetchImpl: 요청 보내는 함수, authHeader: 로그인 헤더, sleep: 기다리기, retryDelays: 다시 보내기 간격(ms)
function createServerApi({ fetchImpl, authHeader, sleep, retryDelays, timeoutMs, FormDataImpl }) {
  async function send(form, auth) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    let response;
    let text;
    try {
      // Content-Type은 브라우저가 multipart 경계와 함께 붙이므로 직접 넣지 않는다
      response = await fetchImpl(MUSIC_PATH, {
        method: 'POST',
        headers: { ...auth },
        body: toFormData(form, FormDataImpl),
        signal: controller.signal,
      });
      text = await response.text();
    } catch {
      throw new MusicUploadApiError('NETWORK_ERROR');
    } finally {
      clearTimeout(timer);
    }
    const data = parseJson(text);
    if (!response.ok) {
      // 10MiB·36MiB 초과는 code 없는 표준 413(ProblemDetail)이라 상태 코드로 나눈다 (계약 §2.2 크기)
      const code =
        response.status === 413 && !data?.code
          ? 'FILE_TOO_LARGE'
          : response.status === 401
            ? 'AUTHENTICATION_REQUIRED'
            : errorCodeOf(data, response.status);
      throw new MusicUploadApiError(code, response.status, parseRetryAfter(response.headers?.get('retry-after') ?? undefined));
    }
    const song = toSong(data);
    if (!song) throw new MusicUploadApiError('INVALID_RESPONSE', response.status);
    return song;
  }

  // 내 곡 목록 (계약 §1.2): GET /api/v1/me/music. 실패하면 MusicUploadApiError
  async function listMine() {
    let response;
    let text;
    try {
      response = await fetchImpl(MUSIC_PATH, { method: 'GET', headers: { ...authHeader() } });
      text = await response.text();
    } catch {
      throw new MusicUploadApiError('NETWORK_ERROR');
    }
    const data = parseJson(text);
    if (!response.ok) throw new MusicUploadApiError(response.status === 401 ? 'AUTHENTICATION_REQUIRED' : errorCodeOf(data, response.status), response.status);
    const list = toMusicList(data);
    if (!list) throw new MusicUploadApiError('INVALID_RESPONSE', response.status);
    return list;
  }

  return {
    mode: 'server',
    listMine,
    // onRetry(n, total): n번째로 다시 보낼 때 (화면 표시용)
    // 기다리는 동안 로그인 계정이 바뀌면 남은 재시도를 멈춘다 (다른 계정으로 올라가지 않게)
    async upload(form, { onRetry = () => {} } = {}) {
      const auth = authHeader();
      const sameAccount = () => JSON.stringify(authHeader()) === JSON.stringify(auth);
      for (let attempt = 0; ; attempt += 1) {
        try {
          return await send(form, auth);
        } catch (error) {
          if (!retryable(error) || attempt >= retryDelays.length) throw error;
          onRetry(attempt + 1, retryDelays.length);
          await sleep(retryDelays[attempt]);
          if (!sameAccount()) throw new MusicUploadApiError('ACCOUNT_CHANGED');
        }
      }
    },
  };
}

// 체험 모드: 서버에 보내지 않는다. 화면 흐름을 보려고 서버의 새 곡 응답 모양만 만든다
function createDemoApi({ sleep, now, newId }) {
  return {
    mode: 'demo',
    // 체험판 내 곡 (예시 곡과 이 탭에서 올린 곡)
    async listMine() {
      return toMusicList({ items: demoSongs(), deletedItems: [] });
    },
    async upload(form) {
      await sleep(600);
      // 저작권 등록 정보 화면(NSU-199)도 이 곡을 찾을 수 있게 체험판 내 곡에 넣는다
      const song = saveDemoSong({
        musicId: newId(),
        title: form.title.trim(),
        isCover: false,
        isOwnComposition: true,
        hasThirdPartyRights: form.hasThirdPartyRights === true,
        isCollectivelyManaged: false,
        rights: { basis: 'DECLARED', isRegistrationMatched: false, registrySource: null, isSuspended: false },
        audioStatus: 'PROCESSING',
        createdAt: now().toISOString(),
      });
      return toSong(song);
    },
  };
}

export function createMusicUploadApi({
  mode = 'demo',
  fetchImpl = (...args) => fetch(...args),
  authHeader = () => ({}),
  sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms)),
  retryDelays = [1000, 2000, 4000],
  timeoutMs = TIMEOUT_MS,
  FormDataImpl = globalThis.FormData,
  now = () => new Date(),
  newId = () => crypto.randomUUID(),
} = {}) {
  return mode === 'server'
    ? createServerApi({ fetchImpl, authHeader, sleep, retryDelays, timeoutMs, FormDataImpl })
    : createDemoApi({ sleep, now, newId });
}

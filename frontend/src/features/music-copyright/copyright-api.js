// 곡 저작권 등록 정보 API 창구 (계약 docs/api/04_music.md §1.2·§3, NSU-199)
// 화면은 이 파일의 함수만 부릅니다. 실패하면 CopyrightApiError를 던지고, code로 어떤 실패인지 구분합니다.
//   listMine(): GET /api/v1/me/music → { items: 곡[], deletedItems: [] }
//   submit(musicId, { registrationNumber, certificate }): PUT /api/v1/me/music/{musicId}/copyright-registration (multipart)
// 제출은 자동으로 다시 보내지 않는다. 다시 낼 때마다 등록부 조회 횟수를 쓰기 때문 (계약 §3.2 "화면이 할 일")
import { errorCodeOf, parseRetryAfter } from '../auth/api/auth-api.js';
import { DEMO_REGISTRY, demoSong, demoSongs, saveDemoSong } from '../music-upload/demo-music-store.js';
import { MUSIC_PATH, toSong } from '../music-upload/music-upload-api.js';
import { toFormData } from './copyright-rules.js';

// 등록부 조회와 등록증 저장을 기다린다. 서버의 외부 조회 시간 제한보다 넉넉히
const TIMEOUT_MS = 60000;

export class CopyrightApiError extends Error {
  constructor(code, status = 0, retryAfterSeconds = null) {
    super(code);
    this.name = 'CopyrightApiError';
    this.code = code;
    this.status = status;
    this.retryAfterSeconds = retryAfterSeconds;
  }
}

const isObject = (value) => value !== null && typeof value === 'object' && !Array.isArray(value);

// 목록 응답(계약 §1.2) → { items, deletedItems }. 모양이 다르면 null. 모양이 다른 곡 하나 때문에 목록 전체를 버리지 않는다
export function toMusicList(data) {
  if (!isObject(data) || !Array.isArray(data.items)) return null;
  return {
    items: data.items.map(toSong).filter(Boolean),
    deletedItems: Array.isArray(data.deletedItems) ? data.deletedItems.filter((d) => isObject(d) && typeof d.musicId === 'string') : [],
  };
}

export const copyrightPath = (musicId) => `${MUSIC_PATH}/${encodeURIComponent(musicId)}/copyright-registration`;

function parseJson(text) {
  if (!text) return null;
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

function createServerApi({ fetchImpl, authHeader, timeoutMs, FormDataImpl }) {
  async function request(method, path, { body, shape } = {}) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    let response;
    let text;
    try {
      // multipart는 브라우저가 경계와 함께 Content-Type을 붙이므로 직접 넣지 않는다
      response = await fetchImpl(path, { method, headers: { ...authHeader() }, body, signal: controller.signal });
      text = await response.text();
    } catch {
      throw new CopyrightApiError('NETWORK_ERROR');
    } finally {
      clearTimeout(timer);
    }
    const data = parseJson(text);
    if (!response.ok) {
      // 10MiB 초과는 code 없는 표준 413(ProblemDetail)이라 상태 코드로 나눈다 (계약 §4)
      const code =
        response.status === 413 && !data?.code
          ? 'FILE_TOO_LARGE'
          : response.status === 401
            ? 'AUTHENTICATION_REQUIRED'
            : errorCodeOf(data, response.status);
      throw new CopyrightApiError(code, response.status, parseRetryAfter(response.headers?.get('retry-after') ?? undefined));
    }
    const value = shape(data);
    if (value === null) throw new CopyrightApiError('INVALID_RESPONSE', response.status);
    return value;
  }

  return {
    mode: 'server',
    listMine: () => request('GET', MUSIC_PATH, { shape: toMusicList }),
    submit: (musicId, form) => request('PUT', copyrightPath(musicId), { body: toFormData(form, FormDataImpl), shape: toSong }),
  };
}

// 체험 모드: 서버에 보내지 않는다. 체험판 내 곡과 예시 등록부(등록번호 하나)로 일치·불일치를 흉내 낸다
// 본인확인 이름 대조는 하지 않는다(체험판에는 본인확인 이름이 없음). 번호와 제목만 본다
function createDemoApi({ sleep }) {
  const sameTitle = (a, b) => String(a).normalize('NFC').trim().replace(/\s+/g, ' ').toLowerCase() === String(b).normalize('NFC').trim().replace(/\s+/g, ' ').toLowerCase();
  // 체험판에서 이 탭에 낸 등록번호 → 곡 (한 등록번호는 내 곡 하나에만, 계약 §3.2 검사 9)
  const used = new Map();
  return {
    mode: 'demo',
    async listMine() {
      await sleep(250);
      return toMusicList({ items: demoSongs(), deletedItems: [] });
    },
    async submit(musicId, { registrationNumber }) {
      await sleep(700);
      const song = demoSong(musicId);
      if (!song) throw new CopyrightApiError('MUSIC_NOT_FOUND', 404);
      const number = String(registrationNumber ?? '').trim();
      if (used.has(number) && used.get(number) !== musicId) throw new CopyrightApiError('COPYRIGHT_REGISTRATION_ALREADY_USED', 409);
      if (number !== DEMO_REGISTRY.registrationNumber || !sameTitle(song.title, DEMO_REGISTRY.title)) {
        throw new CopyrightApiError('COPYRIGHT_REGISTRATION_MISMATCH', 400);
      }
      used.set(number, musicId);
      const next = saveDemoSong({ ...song, rights: { ...song.rights, isRegistrationMatched: true, registrySource: 'DEMO' } });
      return toSong(next);
    },
  };
}

export function createCopyrightApi({
  mode = 'demo',
  fetchImpl = (...args) => fetch(...args),
  authHeader = () => ({}),
  timeoutMs = TIMEOUT_MS,
  FormDataImpl = globalThis.FormData,
  sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms)),
} = {}) {
  return mode === 'server' ? createServerApi({ fetchImpl, authHeader, timeoutMs, FormDataImpl }) : createDemoApi({ sleep });
}

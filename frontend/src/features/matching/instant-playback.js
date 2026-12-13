// 아티스트 매칭(검색창 즉시 추천) 결과 곡의 원본 재생 (계약 02 §8.3·§8.6, NSU-267)
// 즉시 추천 응답의 곡마다 오는 재생 표(playbackToken)를 머리글로 보내 재생 주소(Signed URL)를 받는다.
// 재생 표와 주소는 화면 상태(메모리)에만 두고 주소창, 브라우저 저장소, 로그에 남기지 않는다 (§8.3)
// 화면 없이 값만 다루는 모듈 (실행 테스트: node --test src/features/matching/instant-playback.test.js)
import { errorCodeOf, formatWait, parseRetryAfter } from '../auth/api/auth-api.js';

export const audioUrlPath = (musicId) => `/api/v1/instant-recommendations/music/${encodeURIComponent(musicId)}/audio-url`;

// 요청과 본문 읽기를 합쳐 기다리는 시간(ms). 넘으면 TIMEOUT
export const AUDIO_URL_TIMEOUT_MS = 15000;

export class PlaybackApiError extends Error {
  constructor(code, status = 0, retryAfterSeconds = null) {
    super(code);
    this.name = 'PlaybackApiError';
    this.code = code;
    this.status = status;
    this.retryAfterSeconds = retryAfterSeconds;
  }
}

// 재생 버튼을 보일지: 서버가 재생 주소를 발급하고(isPlaybackEnabled), 그 곡의 재생 표가 있을 때만
export function canStream(results, item) {
  return results?.isPlaybackEnabled === true && typeof item?.playbackToken === 'string' && item.playbackToken !== '';
}

// 재생 주소 응답 → { url, expiresAt(ms), availability }. 모양이 틀리면 null
export function toAudioUrl(data) {
  if (!data || typeof data.url !== 'string' || !data.url) return null;
  const expiresAt = Date.parse(data.expiresAt ?? '');
  return {
    url: data.url,
    expiresAt: Number.isFinite(expiresAt) ? expiresAt : null,
    availability: typeof data.availability === 'string' ? data.availability : 'AVAILABLE',
  };
}

// 받은 주소를 다시 써도 되는지: 만료 시각까지 margin(ms) 넘게 남았을 때만. 만료 시각을 모르면 다시 받음
export const isFresh = (source, now = Date.now(), margin = 5000) => Boolean(source?.expiresAt) && source.expiresAt - now > margin;

// 서버 창구: 재생 주소 받기 (GET, 다시 보내도 안전하지만 여기서는 한 번만 보냄. 끊기면 재생기가 다시 부름)
export function createAudioUrlFetcher({ fetchImpl = (...args) => fetch(...args), authHeader = () => ({}), timeoutMs = AUDIO_URL_TIMEOUT_MS } = {}) {
  return async function fetchAudioUrl(musicId, playbackToken) {
    const controller = new AbortController();
    let timedOut = false;
    const timer = setTimeout(() => {
      timedOut = true;
      controller.abort();
    }, timeoutMs);
    let response;
    let text;
    try {
      response = await fetchImpl(audioUrlPath(musicId), {
        method: 'GET',
        headers: { ...authHeader(), 'Playback-Token': playbackToken },
        signal: controller.signal,
      });
      text = await response.text();
    } catch {
      throw new PlaybackApiError(timedOut ? 'TIMEOUT' : 'NETWORK_ERROR');
    } finally {
      clearTimeout(timer);
    }
    let data;
    try {
      data = text ? JSON.parse(text) : null;
    } catch {
      data = null;
    }
    if (!response.ok) {
      const code =
        response.status === 401 ? 'AUTHENTICATION_REQUIRED' : response.status === 400 && !data?.code ? 'VALIDATION_ERROR' : errorCodeOf(data, response.status);
      throw new PlaybackApiError(code, response.status, parseRetryAfter(response.headers?.get('retry-after') ?? undefined));
    }
    const result = toAudioUrl(data);
    if (!result) throw new PlaybackApiError('INVALID_RESPONSE', response.status);
    return result;
  };
}

// 재생 실패 → 카드에 보일 안내 (계약 02 §2.5·§8.6)
const MESSAGES = {
  // 자동으로 다시 검색하지 않는다(다시 검색은 즉시 추천 한도를 씀, §8.6)
  INSTANT_RECOMMENDATION_EXPIRED: '검색 결과가 만료되었습니다. 다시 검색해 주세요.',
  MUSIC_NOT_FOUND: '지금은 들을 수 없는 곡이에요. 다시 검색하면 이 곡이 빠질 수 있어요.',
  PLAYBACK_UNAVAILABLE: '지금은 재생할 수 없습니다.',
  SERVER_BUSY: '서버가 바빠 곡을 불러오지 못했어요. 잠시 뒤 다시 눌러 주세요.',
  TOO_MANY_REQUESTS: '재생 요청이 많아요. 잠시 뒤 다시 눌러 주세요.',
  AUTHENTICATION_REQUIRED: '로그인 시간이 지났어요. 다시 로그인해 주세요.',
  ACCESS_DENIED: '이 계정으로는 곡을 들을 수 없어요.',
};
export function playbackErrorOf({ code, retryAfterSeconds = null } = {}) {
  if (code === 'TOO_MANY_REQUESTS' && retryAfterSeconds) return `재생 요청이 많아요. ${formatWait(retryAfterSeconds)} 뒤에 다시 눌러 주세요.`;
  return MESSAGES[code] ?? '곡을 불러오지 못했어요. 다시 눌러 주세요.';
}

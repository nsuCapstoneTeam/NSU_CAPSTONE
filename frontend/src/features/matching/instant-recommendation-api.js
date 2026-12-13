// 검색창 즉시 추천 API 창구 (계약 docs/api/02_recommendation_trust_and_new_artist.md §8, NSU-126)
// 화면은 이 파일의 함수만 부릅니다. 실패하면 InstantRecommendationApiError를 던지고, code로 어떤 실패인지 구분합니다.
// 서버 연결 모드(VITE_AUTH_API=server)는 서버를 부르고, 체험(demo) 모드는 예시 결과(demo-instant-results.js)를 돌려줍니다.
// 요청은 한 번만 보냅니다. 429·503·504와 시간 초과도 자동으로 다시 보내지 않습니다(계약 §8.4, 다시 보낸 요청도 한도를 씀).
import { ERROR_MESSAGES as AUTH_ERROR_MESSAGES, errorCodeOf, errorMessageOf, parseRetryAfter } from '../auth/api/auth-api.js';
import { buildDemoInstantResults } from './demo-instant-results.js';
import { hasCondition, toRequestBody } from './music-conditions.js';

export const INSTANT_RECOMMENDATION_PATH = '/api/v1/instant-recommendations';

// 응답까지 30초 넘게 걸릴 수 있어 넉넉히 기다린다 (계약 §8.5 "예: 60초")
export const TIMEOUT_MS = 60000;

// 화면에 보일 안내. 공통 오류는 로그인 쪽 문구를 쓰되, 이 화면에서 뜻이 더 분명해야 하는 두 code는 바꿔 쓴다
// - VALIDATION_ERROR: 이 화면의 입력은 음악 조건뿐이라 "조건을 다시 골라" 달라고 한다
// - ACCESS_DENIED: "EVENT_PARTNER 계정만 쓸 수 있다"로 안내한다 (Slack #dev 12-03 NSU-122 스레드)
export const ERROR_MESSAGES = {
  ...AUTH_ERROR_MESSAGES,
  VALIDATION_ERROR: '고른 조건으로 검색할 수 없어요. 조건을 다시 골라 주세요.',
  ACCESS_DENIED: '검색창 즉시 추천은 행사 관계자(EVENT_PARTNER) 계정만 쓸 수 있어요.',
  RECOMMENDATION_UNAVAILABLE: '지금은 추천을 만들 수 없어요. 잠시 뒤 다시 검색해 주세요.',
  RATE_LIMIT_UNAVAILABLE: '지금은 추천을 만들 수 없어요. 잠시 뒤 다시 검색해 주세요.',
  RECOMMENDATION_TIMEOUT: '추천이 오래 걸려요. 잠시 뒤 다시 검색해 주세요.',
  CLIENT_TIMEOUT: '응답이 오래 걸려 기다리기를 멈췄어요. 잠시 뒤 다시 검색해 주세요.',
  INVALID_RESPONSE: '추천 결과를 읽지 못했어요. 잠시 뒤 다시 검색해 주세요.',
};

// 다시 검색할 수 있는 시각: 초가 남으면 다음 분으로 올린다. 안내한 시각보다 먼저 풀리는 일은 있어도 늦게 풀리지 않게
export function retryAtOf(now, retryAfterSeconds) {
  const at = now.getTime() + retryAfterSeconds * 1000;
  return new Date(Math.ceil(at / 60000) * 60000);
}

// 시각 → "오후 3:20" (한국 시간)
export function formatRetryAt(date) {
  const parts = Object.fromEntries(
    new Intl.DateTimeFormat('en-US', { timeZone: 'Asia/Seoul', hour: 'numeric', minute: '2-digit', hour12: false })
      .formatToParts(date)
      .map(({ type, value }) => [type, value]),
  );
  const hour = Number(parts.hour) % 24;
  return `${hour < 12 ? '오전' : '오후'} ${hour % 12 || 12}:${parts.minute}`;
}

export class InstantRecommendationApiError extends Error {
  constructor(code, status = 0, retryAfterSeconds = null, now = new Date()) {
    // 429: 값의 크기로 한도 종류를 추측하지 않고 다시 보낼 수 있는 시각만 안내한다 (계약 §8.5)
    const message =
      code === 'TOO_MANY_REQUESTS' && retryAfterSeconds
        ? `요청이 많아요. ${formatRetryAt(retryAtOf(now, retryAfterSeconds))}부터 다시 검색할 수 있어요.`
        : errorMessageOf(ERROR_MESSAGES, code, status);
    super(message);
    this.name = 'InstantRecommendationApiError';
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

// 응답 → 화면이 쓰는 목록. recommendations가 배열이 아니면 읽지 못한 것으로 본다. rank 오름차순으로 맞춘다
// isPlaybackEnabled: 서버가 곡 재생 주소를 발급하는지 (§8.3, NSU-267). 원소의 playbackToken은 그대로 둔다(메모리에만)
export function toResults(data) {
  if (!data || typeof data !== 'object' || !Array.isArray(data.recommendations)) {
    throw new InstantRecommendationApiError('INVALID_RESPONSE');
  }
  const items = data.recommendations.filter((item) => item && typeof item === 'object' && item.music && item.artist);
  return {
    isPlaybackEnabled: data.isPlaybackEnabled === true,
    recommendations: [...items].sort((a, b) => (a.rank ?? 0) - (b.rank ?? 0)),
  };
}

function createServerApi({ fetchImpl, authHeader, timeoutMs, now }) {
  return {
    async search(selection) {
      const controller = new AbortController();
      let timedOut = false;
      const timer = setTimeout(() => {
        timedOut = true;
        controller.abort();
      }, timeoutMs);
      let response;
      let text;
      try {
        response = await fetchImpl(INSTANT_RECOMMENDATION_PATH, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', ...authHeader() },
          body: JSON.stringify(toRequestBody(selection)),
          signal: controller.signal,
        });
        text = await response.text();
      } catch {
        // 화면이 먼저 끊어도 서버는 그 검색을 끝까지 처리한다(계약 §8.5). 다시 보내지 않는다
        throw new InstantRecommendationApiError(timedOut ? 'CLIENT_TIMEOUT' : 'NETWORK_ERROR');
      } finally {
        clearTimeout(timer);
      }
      const data = parseJson(text);
      if (response.ok) return toResults(data);
      // code 없는 400은 Spring 표준 ProblemDetail(본문을 읽지 못함)이다. 이 화면에서는 조건 문제로 안내한다
      const code = response.status === 400 && !data?.code ? 'VALIDATION_ERROR' : errorCodeOf(data, response.status);
      throw new InstantRecommendationApiError(
        code,
        response.status,
        parseRetryAfter(response.headers?.get('retry-after') ?? undefined),
        now(),
      );
    },
  };
}

// 체험 모드: 서버와 같은 입력 검사를 하고 잠시 기다린 뒤 예시 결과를 돌려준다
function createDemoApi({ delayMs }) {
  return {
    async search(selection) {
      if (!hasCondition(selection)) throw new InstantRecommendationApiError('VALIDATION_ERROR', 400);
      await new Promise((resolve) => setTimeout(resolve, delayMs));
      return toResults(buildDemoInstantResults(toRequestBody(selection)));
    },
  };
}

export function createInstantRecommendationApi({
  mode = 'demo',
  fetchImpl = (...args) => fetch(...args),
  authHeader = () => ({}),
  timeoutMs = TIMEOUT_MS,
  delayMs = 900,
  now = () => new Date(),
} = {}) {
  return mode === 'server'
    ? createServerApi({ fetchImpl, authHeader, timeoutMs, now })
    : createDemoApi({ delayMs });
}

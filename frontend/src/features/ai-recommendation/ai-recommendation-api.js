// AI 추천 설정 API 창구 (계약 docs/api/13_ai_recommendation_settings.md, NSU-215)
// 화면은 이 파일의 함수만 부릅니다. 실패하면 AiRecommendationApiError를 던지고, code로 어떤 실패인지 구분합니다.
// 서버 연결 모드(VITE_AUTH_API=server)는 서버를 부르고, 체험(demo) 모드는 이 브라우저에만 저장합니다.
import { ERROR_MESSAGES as AUTH_ERROR_MESSAGES, errorCodeOf, errorMessageOf, formatWait, parseRetryAfter } from '../auth/api/auth-api.js';
import { CONSENT_VERSION } from './ai-analysis-consent.js';

// 화면에 보일 한국어 안내. 공통 오류(로그인 필요, 권한 없음, 요청 한도 등)는 로그인 쪽 문구를 그대로 쓴다
export const ERROR_MESSAGES = {
  ...AUTH_ERROR_MESSAGES,
  AI_RECOMMENDATION_STATE_CHANGED: '다른 탭이나 기기에서 AI 추천 설정이 바뀌었어요. 지금 상태를 다시 불러왔으니 확인해 주세요.',
  AI_RECOMMENDATION_BUSY: '다른 변경을 처리하고 있어요. 잠시 후 다시 시도해 주세요.',
  DEMO_WRITE_NOT_ALLOWED: '시연 환경에서는 이 계정으로 AI 추천 설정을 바꿀 수 없어요.',
  DEMO_STORAGE_FAILED: '이 브라우저에 저장하지 못했어요. 저장 공간이나 시크릿 창 설정을 확인해 주세요.',
};

export class AiRecommendationApiError extends Error {
  constructor(code, status = 0, retryAfterSeconds = null) {
    const base = errorMessageOf(ERROR_MESSAGES, code, status);
    super(
      code === 'TOO_MANY_REQUESTS' && retryAfterSeconds
        ? `요청이 너무 많아요. ${formatWait(retryAfterSeconds)} 뒤에 다시 시도해 주세요.`
        : base,
    );
    this.name = 'AiRecommendationApiError';
    this.code = code;
    this.status = status;
    this.retryAfterSeconds = retryAfterSeconds;
  }
}

export const AI_RECOMMENDATION_PATH = '/api/v1/me/ai-recommendation';

// 응답을 이 시간 안에 받지 못하면 연결 실패로 본다. 끄기는 다시 보내지 않고 상태를 다시 읽는다 (계약 13 §1)
const TIMEOUT_MS = 15000;

function parseJson(text) {
  if (!text) return null;
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

// 상태 응답을 화면이 쓰는 모양으로 맞춘다 (계약 13 §3)
function toStatus(data) {
  const consent = data?.consent ?? null;
  return {
    isTurnedOn: Boolean(data?.isTurnedOn),
    consent: consent ? { version: consent.version, consentedAt: consent.consentedAt } : null,
    isRecommendationEnabled: Boolean(data?.isRecommendationEnabled),
    notRecommendableReasons: Array.isArray(data?.notRecommendableReasons) ? data.notRecommendableReasons : [],
    revision: Number.isInteger(data?.revision) ? data.revision : 0,
  };
}

// fetchImpl: 요청 보내는 함수, authHeader: 로그인 출입증 헤더를 돌려주는 함수 (둘 다 테스트에서 바꿔 끼운다)
function createServerApi({ fetchImpl, authHeader, timeoutMs }) {
  // 요청은 한 번만 보낸다. 실패해도 여기서 다시 보내지 않는다
  async function request(method, body) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    let response;
    let text;
    try {
      response = await fetchImpl(AI_RECOMMENDATION_PATH, {
        method,
        headers: { ...(body === undefined ? {} : { 'Content-Type': 'application/json' }), ...authHeader() },
        body: body === undefined ? undefined : JSON.stringify(body),
        signal: controller.signal,
      });
      // 본문을 끝까지 받지 못하면(연결 끊김·시간 초과) 응답을 받지 못한 것으로 본다
      text = await response.text();
    } catch {
      throw new AiRecommendationApiError('NETWORK_ERROR');
    } finally {
      clearTimeout(timer);
    }
    const data = parseJson(text);
    if (response.ok) {
      // 상태를 돌려주는 GET·PUT의 본문이 객체(배열 아님)가 아니면 지금 상태를 알 수 없으므로 꺼짐으로 바꿔 보이지 않는다
      if (method !== 'DELETE' && (data === null || typeof data !== 'object' || Array.isArray(data))) {
        throw new AiRecommendationApiError('NETWORK_ERROR', response.status);
      }
      return data;
    }
    throw new AiRecommendationApiError(
      errorCodeOf(data, response.status),
      response.status,
      parseRetryAfter(response.headers?.get('retry-after') ?? undefined),
    );
  }

  return {
    get: async () => toStatus(await request('GET')),
    turnOn: async ({ consentVersion, revision }) => toStatus(await request('PUT', { consentVersion, revision })),
    turnOff: async () => {
      await request('DELETE');
    },
  };
}

// 체험 모드: 서버 대신 이 브라우저에 { [userId]: { consent, revision } }로 저장한다.
// 서버와 같은 규칙(버전 검사, revision 409, 끄기는 언제나 revision +1)을 따르고, 곡이 서버에 없으므로 늘 추천되지 않는다
export const DEMO_STORE_KEY = 'hm-mvp-ai-recommendation-v1';

function createDemoApi({ store, userId, now }) {
  const key = userId || 'demo-anonymous';
  const readAll = () => store.read(DEMO_STORE_KEY, {}, (value) => typeof value === 'object' && !Array.isArray(value));
  const readMine = () => {
    const mine = readAll()[key];
    return {
      consent: mine?.consent ?? null,
      revision: Number.isInteger(mine?.revision) ? mine.revision : 0,
    };
  };
  const writeMine = (mine) => {
    if (!store.write(DEMO_STORE_KEY, { ...readAll(), [key]: mine })) {
      throw new AiRecommendationApiError('DEMO_STORAGE_FAILED');
    }
  };
  const statusOf = ({ consent, revision }) =>
    toStatus({
      isTurnedOn: consent !== null,
      consent,
      isRecommendationEnabled: false,
      notRecommendableReasons: [...(consent ? [] : ['NOT_TURNED_ON']), 'NO_RECOMMENDABLE_MUSIC'],
      revision,
    });

  return {
    get: async () => statusOf(readMine()),
    turnOn: async ({ consentVersion, revision }) => {
      if (typeof consentVersion !== 'string' || !consentVersion.trim() || !Number.isInteger(revision) || revision < 0) {
        throw new AiRecommendationApiError('VALIDATION_ERROR', 400);
      }
      if (consentVersion !== CONSENT_VERSION) throw new AiRecommendationApiError('REQUIRED_TERMS_NOT_AGREED', 400);
      const mine = readMine();
      if (mine.consent?.version === consentVersion) return statusOf(mine);
      if (revision !== mine.revision) throw new AiRecommendationApiError('AI_RECOMMENDATION_STATE_CHANGED', 409);
      const next = { consent: { version: consentVersion, consentedAt: now().toISOString() }, revision: mine.revision + 1 };
      writeMine(next);
      return statusOf(next);
    },
    turnOff: async () => {
      const mine = readMine();
      writeMine({ consent: null, revision: mine.revision + 1 });
    },
  };
}

export function createAiRecommendationApi({
  mode = 'demo',
  fetchImpl = (...args) => fetch(...args),
  authHeader = () => ({}),
  timeoutMs = TIMEOUT_MS,
  store,
  userId,
  now = () => new Date(),
} = {}) {
  return mode === 'server'
    ? createServerApi({ fetchImpl, authHeader, timeoutMs })
    : createDemoApi({ store, userId, now });
}

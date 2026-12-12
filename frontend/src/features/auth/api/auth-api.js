// 회원가입·로그인 API 창구 (백엔드 PR #99·#101·#103 가입, #114 로그인 기준)
// 화면은 이 파일의 함수만 부르고, 실제 서버와 데모 중 어디로 갈지는 여기서 정합니다.
//   - server: Vite 개발 서버가 /api 요청을 백엔드(localhost:8080)로 넘김 (vite.config.js)
//   - demo  : 서버 없이 같은 규칙으로 흉내 (기본값)
// frontend/.env.local 에 VITE_AUTH_API=server 를 적으면 서버 모드가 됩니다.
import { isAdult } from '../signup-rules.js';
import { REQUIRED_TERM_VERSIONS, SIGNUP_TERMS } from '../signup-terms.js';

// 역할 → API 주소 조각 (AUTH-005: 가입 화면·API를 역할별로 분리)
const ROLE_PATH = { artist: 'artist', 'event-partner': 'event-partner' };

// 가입 세션 생성에 보낼 필수 약관 id·버전 (signup-terms.js에서 만듦. 서버 SIGNUP_REQUIRED_TERMS와 같은 값)
export { REQUIRED_TERM_VERSIONS };

// 백엔드 오류 코드(ErrorCode) → 화면 안내 문구
export const ERROR_MESSAGES = {
  VALIDATION_ERROR: '입력한 값을 다시 확인해 주세요.',
  EMAIL_ALREADY_EXISTS: '이미 가입된 이메일이에요. 처음 가입한 방법으로 로그인해 주세요.',
  SIGNUP_SESSION_INVALID: '가입 진행 시간(30분)이 지났어요. 처음부터 다시 진행해 주세요.',
  EMAIL_VERIFICATION_REQUIRED: '이메일 인증을 먼저 완료해 주세요.',
  PHONE_VERIFICATION_REQUIRED: '휴대폰 인증을 먼저 완료해 주세요.',
  ADULT_CONFIRMATION_REQUIRED: '생년월일로 만 18세 이상인지 확인해 주세요.',
  VERIFICATION_CODE_INVALID: '인증번호가 맞지 않아요. 다시 확인해 주세요.',
  VERIFICATION_CODE_EXPIRED: '인증번호 유효시간(5분)이 지났어요. 인증번호를 다시 받아 주세요.',
  VERIFICATION_REQUEST_LIMIT_EXCEEDED:
    '지금은 인증번호를 다시 보낼 수 없어요. 잠시 후 다시 시도해 주세요. 이미 받은 인증번호는 아래에 입력해 확인할 수 있어요.',
  VERIFICATION_ATTEMPT_LIMIT_EXCEEDED: '확인 횟수(5회)를 넘었어요. 인증번호를 다시 받아 주세요.',
  VERIFICATION_DELIVERY_FAILED: '인증번호를 보내지 못했어요. 잠시 후 다시 시도해 주세요.',
  TERMS_AGREEMENT_INVALID: '약관 정보가 맞지 않아요. 새로고침 후 다시 시도해 주세요.',
  // 화면은 빠진 약관이 있으면 요청을 보내지 않으므로, 이 응답은 약관 버전이 바뀐 경우 (ADR demo_environment/00 §1)
  REQUIRED_TERMS_NOT_AGREED: '약관이 바뀌었어요. 새로고침한 뒤 다시 동의해 주세요.',
  RATE_LIMIT_UNAVAILABLE: '지금은 처리할 수 없어요. 잠시 후 다시 시도해 주세요.',
  ADULT_CONFIRMATION_EVIDENCE_INVALID: '생년월일을 다시 확인해 주세요.',
  ADULT_REQUIREMENT_NOT_MET: '만 18세 이상만 가입할 수 있어요.',
  INVALID_LOGIN_CREDENTIALS: '이메일 또는 비밀번호가 맞지 않아요.',
  AUTHENTICATION_REQUIRED: '로그인이 필요해요. 다시 로그인해 주세요.',
  ACCESS_DENIED: '이 기능을 쓸 수 있는 권한이 없어요.',
  INTERNAL_SERVER_ERROR: '서버에 문제가 생겼어요. 잠시 후 다시 시도해 주세요.',
  // DB 연결이 꽉 차 처리하지 못함 (503 + Retry-After, 백엔드 NSU-226·PR #389, NSU-261)
  SERVER_BUSY: '서버가 바빠 처리하지 못했어요. 잠시 후 다시 시도해 주세요.',
  NETWORK_ERROR: '서버에 연결할 수 없어요. 백엔드가 켜져 있는지 확인해 주세요.',
  OAUTH_NOT_READY: '간편가입은 아직 준비 중이에요. 이메일로 가입해 주세요.',
  TOO_MANY_REQUESTS: '요청이 너무 많아요. 잠시 뒤에 다시 시도해 주세요.',
  LOGIN_CANCELLED: '로그인을 취소했어요. 다시 로그인해 주세요.',
  SESSION_STORAGE_FAILED: '브라우저 저장이 막혀 있어 로그인을 유지할 수 없어요. 시크릿 창이라면 일반 창에서 다시 시도해 주세요.',
  UNKNOWN_ERROR: '알 수 없는 문제가 생겼어요. 잠시 후 다시 시도해 주세요.',
};

// 다시 시도할 수 있을 때까지 남은 시간이 있으면 쓰는 문구 (ADR demo_environment/00 §4 표). {wait}에 남은 시간
const WAIT_MESSAGES = {
  VERIFICATION_REQUEST_LIMIT_EXCEEDED:
    '지금은 인증번호를 다시 보낼 수 없어요. {wait} 뒤에 받을 수 있어요. 이미 받은 인증번호는 아래에 입력해 확인할 수 있어요.',
  VERIFICATION_DELIVERY_FAILED: '인증번호를 보내지 못했어요. {wait} 뒤에 다시 받아 주세요.',
  VERIFICATION_ATTEMPT_LIMIT_EXCEEDED: '오늘 확인 횟수를 다 썼어요. {wait} 뒤에 다시 시도해 주세요.',
  TOO_MANY_REQUESTS: '요청이 너무 많아요. {wait} 뒤에 다시 시도해 주세요.',
};

// 응답 헤더 Retry-After → 초. 1 이상의 정수일 때만, 없거나 비었거나 0·음수·다른 형식이면 null
export function parseRetryAfter(value) {
  if (typeof value !== 'string' || !/^\d+$/.test(value.trim())) return null;
  const seconds = Number(value.trim());
  return seconds >= 1 ? seconds : null;
}

// 남은 시간 문구: 60초 미만 "N초", 그 이상은 분으로 올려 "N분", 60분 이상이면 "H시간 M분"(M이 0이면 "H시간")
export function formatWait(seconds) {
  if (seconds < 60) return `${seconds}초`;
  const minutes = Math.ceil(seconds / 60);
  if (minutes < 60) return `${minutes}분`;
  const hours = Math.floor(minutes / 60);
  const rest = minutes % 60;
  return rest ? `${hours}시간 ${rest}분` : `${hours}시간`;
}

// 오류 코드 → 문구 표(table)의 문구. 표에 없는 code라도 HTTP 상태가 5xx면 '잠시 후 다시' 안내 (NSU-261)
// 서버에 새 code가 생겨도 표를 먼저 고치지 않아도 되게 한다. table은 ERROR_MESSAGES를 펼쳐 만든 표도 받는다
export function errorMessageOf(table, code, status = 0) {
  if (code && Object.hasOwn(table, code)) return table[code];
  return status >= 500 ? table.INTERNAL_SERVER_ERROR : table.UNKNOWN_ERROR;
}

// 오류 코드(+ 남은 시간, 상태) → 화면 문구
function messageOf(code, retryAfterSeconds, status) {
  if (retryAfterSeconds && WAIT_MESSAGES[code]) {
    return WAIT_MESSAGES[code].replace('{wait}', formatWait(retryAfterSeconds));
  }
  return errorMessageOf(ERROR_MESSAGES, code, status);
}

// API 실패를 나타내는 오류. code로 어떤 실패인지 구분합니다.
// retryAfterSeconds: 요청 제한 응답의 Retry-After(초). 있으면 문구에 남은 시간이 들어감
export class AuthApiError extends Error {
  constructor(code, status = 0, retryAfterSeconds = null) {
    super(messageOf(code, retryAfterSeconds, status));
    this.name = 'AuthApiError';
    this.code = code;
    this.status = status;
    this.retryAfterSeconds = retryAfterSeconds;
  }
}

// 어떤 오류든 화면에 보여 줄 한국어 문구로 바꿈
export const messageFor = (error) =>
  error instanceof AuthApiError ? error.message : ERROR_MESSAGES.UNKNOWN_ERROR;

// 글자를 JSON으로 바꾸되, 비어 있거나 JSON이 아니면 null
function parseJson(text) {
  if (!text) return null;
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

// 실패 응답 → 오류 코드
// 백엔드가 보낸 code가 있으면 그대로 쓰고, 없으면 상태 번호로 추측
//   5xx + code 없음: 백엔드가 꺼져 있어 Vite proxy·게이트웨이가 대신 답한 경우가 대부분 → NETWORK_ERROR
//   그 밖에 code 없음: UNKNOWN_ERROR
export function errorCodeOf(data, status) {
  if (typeof data?.code === 'string' && data.code) return data.code;
  return status >= 500 ? 'NETWORK_ERROR' : 'UNKNOWN_ERROR';
}

// ── 서버 모드: fetch로 실제 백엔드 호출 ─────────────────────────
function createServerApi(fetchImpl) {
  // JSON 요청을 보내고, 실패하면 AuthApiError를 던짐
  async function request(path, body, method = 'POST') {
    let response;
    try {
      response = await fetchImpl(path, {
        method,
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(body),
      });
    } catch {
      // 서버가 꺼져 있거나 인터넷이 끊긴 경우
      throw new AuthApiError('NETWORK_ERROR');
    }
    // 202·204 응답은 본문이 비어 있으므로 글자로 먼저 읽고, JSON일 때만 바꿈
    // (Spring 기본 오류 화면·프록시 오류처럼 JSON이 아닌 응답이 와도 SyntaxError가 나지 않게)
    const data = parseJson(await response.text().catch(() => ''));
    if (!response.ok) {
      const retryAfter = parseRetryAfter(response.headers?.get?.('Retry-After') ?? null);
      throw new AuthApiError(errorCodeOf(data, response.status), response.status, retryAfter);
    }
    return data;
  }

  const base = (role) => `/api/v1/auth/signup/${ROLE_PATH[role]}`;

  return {
    // 약관 동의는 세션을 만들 때 함께 보냄 (계약 §1.1. 예전 약관 PUT은 없어짐)
    createSession: (role, { email, phone, agreements }) =>
      request(`${base(role)}/session`, { email, phone, agreements }),
    sendEmailCode: (role, signupSessionId) =>
      request(`${base(role)}/session/email-verification/send`, { signupSessionId }),
    confirmEmailCode: (role, signupSessionId, code) =>
      request(`${base(role)}/session/email-verification/confirm`, { signupSessionId, code }),
    sendPhoneCode: (role, signupSessionId) =>
      request(`${base(role)}/session/phone-verification/send`, { signupSessionId }),
    confirmPhoneCode: (role, signupSessionId, code) =>
      request(`${base(role)}/session/phone-verification/confirm`, { signupSessionId, code }),
    confirmAdult: (role, signupSessionId, birthDate) =>
      request(`${base(role)}/session/adult-confirmation`, { signupSessionId, birthDate }),
    signUp: (role, signupSessionId, password) => request(base(role), { signupSessionId, password }),
    // 일반 로그인 (NSU-78): 성공하면 { accessToken, tokenType, expiresIn, userId, role, status }
    login: (email, password) => request('/api/v1/auth/login', { email, password }),
    // 간편가입 API(NSU-75)는 아직 없음
    startOAuth: async () => {
      throw new AuthApiError('OAUTH_NOT_READY');
    },
  };
}

// ── 데모 모드: 서버 없이 백엔드와 같은 규칙으로 흉내 ──────────────
// taken@example.com 은 이미 가입된 이메일로 처리합니다. 인증번호는 숫자 6자리면 통과합니다.
// 로그인: 비밀번호가 8자 이상이면 통과(실제 비밀번호는 8자 이상이라 그보다 짧으면 틀린 것으로 처리).
//         역할은 로그인 화면에서 넘겨준 roleHint를 따릅니다 (서버 모드에서는 서버가 알려 준 역할 사용).
export const DEMO_TAKEN_EMAIL = 'taken@example.com';

// 체험 계정 id: 정규화한 이메일(앞뒤 공백 제거, 소문자)에서 만듦. 가입과 로그인이 같은 값을 받음.
// 로그아웃 뒤에도 저장한 프로필에 남으므로 이메일 원문을 담지 않고 해시(FNV-1a 32비트 두 번)만 씀
// (ADR demo_environment/00 §8)
export function demoUserId(email) {
  const text = String(email ?? '').trim().toLowerCase();
  const fnv = (seed) => {
    let h = seed;
    for (let i = 0; i < text.length; i += 1) {
      h ^= text.charCodeAt(i);
      h = Math.imul(h, 0x01000193) >>> 0;
    }
    return h.toString(16).padStart(8, '0');
  };
  return `demo-user-${fnv(0x811c9dc5)}${fnv(0x9e3779b9)}`;
}

// 데모 모드의 약관 검사 (계약 §1.1과 같은 순서·코드)
export function checkAgreements(agreements) {
  const known = new Map(SIGNUP_TERMS.map(({ id, version }) => [id, version]));
  const seen = new Set();
  for (const item of Array.isArray(agreements) ? agreements : []) {
    if (!known.has(item?.id) || seen.has(item.id)) throw new AuthApiError('TERMS_AGREEMENT_INVALID', 400);
    seen.add(item.id);
  }
  const agreed = new Map((Array.isArray(agreements) ? agreements : []).map((a) => [a.id, a.version]));
  for (const [id, version] of known) {
    if (agreed.get(id) !== version) throw new AuthApiError('REQUIRED_TERMS_NOT_AGREED', 400);
  }
}

function createDemoApi(wait) {
  const sessions = new Map();

  // 세션을 찾고, 없으면 백엔드처럼 SIGNUP_SESSION_INVALID
  async function session(id) {
    await wait();
    const found = sessions.get(id);
    if (!found) throw new AuthApiError('SIGNUP_SESSION_INVALID', 400);
    return found;
  }
  const checkCode = (code) => {
    if (!/^\d{6}$/.test(code || '')) throw new AuthApiError('VERIFICATION_CODE_INVALID', 400);
  };

  return {
    // 서버와 같은 약관 검사: 같은 id 두 번·모르는 id → TERMS_AGREEMENT_INVALID, 빠졌거나 버전이 다름 → REQUIRED_TERMS_NOT_AGREED
    async createSession(role, { email, phone, agreements = [], emailVerified = false }) {
      await wait();
      checkAgreements(agreements);
      const id = `demo-${sessions.size + 1}`;
      sessions.set(id, { role, email, phone, emailVerified, phoneVerified: false });
      return { signupSessionId: id };
    },
    sendEmailCode: async (role, id) => void (await session(id)),
    async confirmEmailCode(role, id, code) {
      const s = await session(id);
      checkCode(code);
      s.emailVerified = true;
      return null;
    },
    sendPhoneCode: async (role, id) => void (await session(id)),
    async confirmPhoneCode(role, id, code) {
      const s = await session(id);
      checkCode(code);
      s.phoneVerified = true;
      return null;
    },
    async confirmAdult(role, id, birthDate) {
      const s = await session(id);
      if (!isAdult(birthDate)) throw new AuthApiError('ADULT_REQUIREMENT_NOT_MET', 400);
      s.adultConfirmed = true;
      return null;
    },
    // 백엔드 signup과 같은 순서로 조건 확인 → 중복 이메일 → 완료
    async signUp(role, id) {
      const s = await session(id);
      if (!s.emailVerified) throw new AuthApiError('EMAIL_VERIFICATION_REQUIRED', 400);
      if (!s.phoneVerified) throw new AuthApiError('PHONE_VERIFICATION_REQUIRED', 400);
      if (!s.adultConfirmed) throw new AuthApiError('ADULT_CONFIRMATION_REQUIRED', 400);
      if (s.email.trim().toLowerCase() === DEMO_TAKEN_EMAIL) {
        throw new AuthApiError('EMAIL_ALREADY_EXISTS', 409);
      }
      sessions.delete(id);
      return {
        userId: demoUserId(s.email),
        email: s.email,
        role: role === 'artist' ? 'ARTIST' : 'EVENT_PARTNER',
        status: 'ACTIVE',
      };
    },
    async login(email, password, { roleHint = 'artist' } = {}) {
      await wait();
      // null·undefined·빈 값도 서버처럼 '로그인 정보가 틀림'으로 통일
      const validEmail = typeof email === 'string' && email.trim() !== '';
      const validPassword = typeof password === 'string' && password.length >= 8;
      if (!validEmail || !validPassword) throw new AuthApiError('INVALID_LOGIN_CREDENTIALS', 401);
      return {
        accessToken: `demo-token-${Date.now()}`,
        tokenType: 'Bearer',
        expiresIn: 3600,
        userId: demoUserId(email),
        role: roleHint === 'organizer' ? 'EVENT_PARTNER' : 'ARTIST',
        status: 'ACTIVE',
      };
    },
    // 간편가입 흉내: Google·Naver는 인증된 이메일, Kakao는 이메일 없음
    async startOAuth(provider) {
      await wait();
      if (provider === 'kakao') return { provider, email: '', emailVerified: false };
      return { provider, email: `demo.${provider}@example.com`, emailVerified: true };
    },
  };
}

// mode·fetch·대기 시간을 바꿔 끼울 수 있게 만든 공장 함수 (테스트에서 사용)
export function createAuthApi({ mode = 'demo', fetchImpl, delayMs = 400 } = {}) {
  if (mode === 'server') return createServerApi(fetchImpl || ((...args) => fetch(...args)));
  const wait = () => new Promise((resolve) => setTimeout(resolve, delayMs));
  return createDemoApi(wait);
}

// 화면에서 쓰는 기본 창구 (.env의 VITE_AUTH_API 값으로 모드 결정)
export const AUTH_API_MODE = import.meta.env?.VITE_AUTH_API === 'server' ? 'server' : 'demo';
export const authApi = createAuthApi({ mode: AUTH_API_MODE });

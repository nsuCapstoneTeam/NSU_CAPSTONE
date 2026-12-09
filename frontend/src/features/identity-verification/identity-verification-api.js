// 실명 본인확인 API 창구 (계약 docs/api/08_identity_verification.md, NSU-149)
// 화면은 이 파일의 함수만 부릅니다. 실패하면 IdentityVerificationApiError를 던지고, code로 어떤 실패인지 구분합니다.
// 체험(demo) 모드에는 본인확인이 없으므로 서버 모드에서만 씁니다(화면이 안내만 보임).
import { errorCodeOf, parseRetryAfter } from '../auth/api/auth-api.js';

export const IDENTITY_VERIFICATION_PATH = '/api/v1/me/identity-verification';

// 응답을 이 시간 안에 받지 못하면 연결 실패로 본다.
// 완료는 서버가 PortOne을 다시 조회하고(연결 3초, 읽기 5초) 잠금을 기다릴 수 있어(3초) 넉넉히 둔다 (계약 08 §4)
const TIMEOUT_MS = 20000;

export class IdentityVerificationApiError extends Error {
  constructor(code, status = 0, retryAfterSeconds = null) {
    super(code);
    this.name = 'IdentityVerificationApiError';
    this.code = code;
    this.status = status;
    this.retryAfterSeconds = retryAfterSeconds;
  }
}

const isObject = (value) => value !== null && typeof value === 'object' && !Array.isArray(value);
const isText = (value) => typeof value === 'string' && value.length > 0;

function parseJson(text) {
  if (!text) return null;
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

// 상태 응답(계약 08 §2.1) → { isVerified, verifiedAt }. 모양이 다르면 null
export function toStatus(data) {
  if (!isObject(data) || typeof data.isVerified !== 'boolean') return null;
  return { isVerified: data.isVerified, verifiedAt: data.isVerified && isText(data.verifiedAt) ? data.verifiedAt : null };
}

// 시도 응답(계약 08 §2.2) → SDK에 넘길 값. ID는 해석하거나 바꾸지 않고 그대로 쓴다(계약 08 §1). 모양이 다르면 null
export function toAttempt(data) {
  if (!isObject(data) || !isText(data.identityVerificationId) || !isText(data.storeId) || !isText(data.channelKey)) {
    return null;
  }
  return {
    identityVerificationId: data.identityVerificationId,
    storeId: data.storeId,
    channelKey: data.channelKey,
    expiresAt: isText(data.expiresAt) ? data.expiresAt : null,
  };
}

// fetchImpl: 요청 보내는 함수, authHeader: 로그인 출입증 헤더를 돌려주는 함수 (둘 다 테스트에서 바꿔 끼운다)
export function createIdentityVerificationApi({
  fetchImpl = (...args) => fetch(...args),
  authHeader = () => ({}),
  timeoutMs = TIMEOUT_MS,
} = {}) {
  // 요청은 한 번만 보낸다. 실패해도 여기서 다시 보내지 않는다 (다시 보낼지는 사용자가 정함)
  async function request(method, path, shape) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    let response;
    let text;
    try {
      // 요청 본문은 셋 다 없다 (계약 08 §1)
      response = await fetchImpl(path, { method, headers: { ...authHeader() }, signal: controller.signal });
      text = await response.text();
    } catch {
      throw new IdentityVerificationApiError('NETWORK_ERROR');
    } finally {
      clearTimeout(timer);
    }
    const data = parseJson(text);
    if (!response.ok) {
      const code = response.status === 401 ? 'AUTHENTICATION_REQUIRED' : errorCodeOf(data, response.status);
      throw new IdentityVerificationApiError(
        code,
        response.status,
        parseRetryAfter(response.headers?.get('retry-after') ?? undefined),
      );
    }
    const value = shape(data);
    if (value === null) throw new IdentityVerificationApiError('INVALID_RESPONSE', response.status);
    return value;
  }

  return {
    getStatus: () => request('GET', IDENTITY_VERIFICATION_PATH, toStatus),
    startAttempt: () => request('POST', `${IDENTITY_VERIFICATION_PATH}/attempts`, toAttempt),
    // 서버가 준 ID를 그대로 경로에 넣는다. 주소로 돌아온 값일 수 있어 경로 문자만 감싼다
    complete: (identityVerificationId) =>
      request(
        'PUT',
        `${IDENTITY_VERIFICATION_PATH}/attempts/${encodeURIComponent(identityVerificationId)}/completion`,
        toStatus,
      ),
  };
}

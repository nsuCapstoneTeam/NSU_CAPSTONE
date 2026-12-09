// 실명 본인확인 API 창구 테스트 (실행: node --test src/features/identity-verification/identity-verification-api.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  IDENTITY_VERIFICATION_PATH,
  IdentityVerificationApiError,
  createIdentityVerificationApi,
  toAttempt,
  toStatus,
} from './identity-verification-api.js';

// 계약 08 §11 예시
const ID = '01937a5e8c2b7e419a7d4f1c2b3e5d6a';
const ATTEMPT = { identityVerificationId: ID, storeId: 'store-x', channelKey: 'channel-key-x', expiresAt: '2026-11-17T14:18:12+09:00' };
const VERIFIED = { isVerified: true, verifiedAt: '2026-11-17T14:05:40+09:00' };

// 정해 둔 응답을 차례로 돌려주고, 받은 요청을 기록하는 가짜 fetch
function fakeFetch(...responses) {
  const calls = [];
  const fetchImpl = async (path, init) => {
    calls.push({ path, ...init });
    const next = responses.shift();
    if (next instanceof Error) throw next;
    const { status = 200, body, headers = {}, raw } = next;
    return {
      ok: status >= 200 && status < 300,
      status,
      headers: { get: (name) => headers[name.toLowerCase()] ?? null },
      text: async () => raw ?? (body === undefined ? '' : JSON.stringify(body)),
    };
  };
  return { fetchImpl, calls };
}

const api = (fetchImpl) => createIdentityVerificationApi({ fetchImpl, authHeader: () => ({ Authorization: 'Bearer t' }) });

async function rejectsWith(promise, code, extra = {}) {
  await assert.rejects(promise, (error) => {
    assert.ok(error instanceof IdentityVerificationApiError);
    assert.equal(error.code, code);
    for (const [key, value] of Object.entries(extra)) assert.equal(error[key], value);
    return true;
  });
}

describe('요청 (계약 08 §1)', () => {
  it('상태 조회는 GET 한 번, 본문 없이 로그인 헤더만 붙인다', async () => {
    const { fetchImpl, calls } = fakeFetch({ body: { isVerified: false, verifiedAt: null } });
    assert.deepEqual(await api(fetchImpl).getStatus(), { isVerified: false, verifiedAt: null });
    assert.equal(calls.length, 1);
    assert.equal(calls[0].path, '/api/v1/me/identity-verification');
    assert.equal(calls[0].path, IDENTITY_VERIFICATION_PATH);
    assert.equal(calls[0].method, 'GET');
    assert.equal(calls[0].body, undefined);
    assert.deepEqual(calls[0].headers, { Authorization: 'Bearer t' });
  });

  it('시작은 POST …/attempts이고 응답의 ID·storeId·channelKey·expiresAt을 그대로 돌려준다', async () => {
    const { fetchImpl, calls } = fakeFetch({ status: 201, body: ATTEMPT });
    assert.deepEqual(await api(fetchImpl).startAttempt(), ATTEMPT);
    assert.equal(calls[0].method, 'POST');
    assert.equal(calls[0].path, '/api/v1/me/identity-verification/attempts');
    assert.equal(calls[0].body, undefined);
  });

  it('완료는 PUT …/attempts/{ID}/completion이고 ID를 바꾸지 않는다', async () => {
    const { fetchImpl, calls } = fakeFetch({ body: VERIFIED });
    assert.deepEqual(await api(fetchImpl).complete(ID), VERIFIED);
    assert.equal(calls[0].method, 'PUT');
    assert.equal(calls[0].path, `/api/v1/me/identity-verification/attempts/${ID}/completion`);
  });

  it('주소로 돌아온 값에 경로 문자가 있으면 감싸서 다른 경로로 가지 않는다', async () => {
    const { fetchImpl, calls } = fakeFetch({ status: 404, body: { code: 'IDENTITY_VERIFICATION_ATTEMPT_NOT_FOUND' } });
    await rejectsWith(api(fetchImpl).complete('../x?y'), 'IDENTITY_VERIFICATION_ATTEMPT_NOT_FOUND');
    assert.equal(calls[0].path, '/api/v1/me/identity-verification/attempts/..%2Fx%3Fy/completion');
  });
});

describe('실패 (계약 08 §4.1)', () => {
  it('서버의 code와 상태를 그대로 담고, 다시 보내지 않는다', async () => {
    const { fetchImpl, calls } = fakeFetch({ status: 503, body: { code: 'IDENTITY_VERIFICATION_UNAVAILABLE' } });
    await rejectsWith(api(fetchImpl).complete(ID), 'IDENTITY_VERIFICATION_UNAVAILABLE', { status: 503 });
    assert.equal(calls.length, 1);
  });

  it('429는 Retry-After 초를 담는다', async () => {
    const { fetchImpl } = fakeFetch({ status: 429, body: { code: 'TOO_MANY_REQUESTS' }, headers: { 'retry-after': '312' } });
    await rejectsWith(api(fetchImpl).startAttempt(), 'TOO_MANY_REQUESTS', { retryAfterSeconds: 312 });
  });

  it('401은 본문과 관계없이 로그인 필요다', async () => {
    const { fetchImpl } = fakeFetch({ status: 401, raw: '' });
    await rejectsWith(api(fetchImpl).getStatus(), 'AUTHENTICATION_REQUIRED', { status: 401 });
  });

  it('연결 실패는 NETWORK_ERROR, code 없는 5xx도 NETWORK_ERROR다', async () => {
    await rejectsWith(api(fakeFetch(new TypeError('x')).fetchImpl).getStatus(), 'NETWORK_ERROR');
    await rejectsWith(api(fakeFetch({ status: 502, raw: '<html>' }).fetchImpl).getStatus(), 'NETWORK_ERROR');
  });

  it('응답 시간이 지나면 요청을 끊고 NETWORK_ERROR다', async () => {
    const fetchImpl = (path, { signal }) =>
      new Promise((resolve, reject) => signal.addEventListener('abort', () => reject(new Error('aborted'))));
    const slow = createIdentityVerificationApi({ fetchImpl, timeoutMs: 5 });
    await rejectsWith(slow.complete(ID), 'NETWORK_ERROR');
  });

  it('성공 응답의 모양이 다르면 INVALID_RESPONSE다', async () => {
    await rejectsWith(api(fakeFetch({ body: [] }).fetchImpl).getStatus(), 'INVALID_RESPONSE');
    await rejectsWith(api(fakeFetch({ status: 201, body: { identityVerificationId: ID } }).fetchImpl).startAttempt(), 'INVALID_RESPONSE');
    await rejectsWith(api(fakeFetch({ raw: 'not json' }).fetchImpl).complete(ID), 'INVALID_RESPONSE');
  });
});

describe('응답 모양 맞추기 (계약 08 §2)', () => {
  it('isVerified가 불리언이 아니면 읽지 않는다', () => {
    assert.equal(toStatus({ isVerified: 'true' }), null);
    assert.equal(toStatus(null), null);
  });

  it('확인 전이면 verifiedAt을 null로 둔다 (불변식)', () => {
    assert.deepEqual(toStatus({ isVerified: false, verifiedAt: '2026-11-17T14:05:40+09:00' }), { isVerified: false, verifiedAt: null });
  });

  it('expiresAt이 없어도 시도는 쓸 수 있다', () => {
    assert.deepEqual(toAttempt({ ...ATTEMPT, expiresAt: undefined }), { ...ATTEMPT, expiresAt: null });
    assert.equal(toAttempt({ ...ATTEMPT, channelKey: '' }), null);
  });
});

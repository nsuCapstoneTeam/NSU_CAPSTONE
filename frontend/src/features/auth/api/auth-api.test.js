// 회원가입 API 창구 테스트 (실행: node --test src/features/auth/api/auth-api.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  AuthApiError,
  ERROR_MESSAGES,
  REQUIRED_TERM_VERSIONS,
  errorMessageOf,
  createAuthApi,
  demoUserId,
  formatWait,
  messageFor,
  parseRetryAfter,
} from './auth-api.js';

// 필수 약관 4종 동의 (signup-terms.js 버전)
const AGREED = REQUIRED_TERM_VERSIONS;

// 가짜 fetch: 보낸 요청을 기록하고, 정해 둔 응답을 돌려줌 (body가 글자면 그대로, 객체면 JSON으로)
function fakeFetch(status, body = '') {
  const calls = [];
  const fn = async (url, options) => {
    calls.push({ url, method: options.method, body: JSON.parse(options.body) });
    const text = typeof body === 'string' ? body : JSON.stringify(body);
    return { ok: status < 400, status, text: async () => text };
  };
  fn.calls = calls;
  return fn;
}

describe('서버 모드', () => {
  it('세션 생성은 역할별 주소로 이메일·휴대폰과 약관 4종 동의(agreements)를 보낸다', async () => {
    const fetchImpl = fakeFetch(201, { signupSessionId: 'abc' });
    const api = createAuthApi({ mode: 'server', fetchImpl });
    const result = await api.createSession('artist', { email: 'a@b.com', phone: '01012345678', agreements: AGREED });
    assert.deepEqual(result, { signupSessionId: 'abc' });
    assert.deepEqual(fetchImpl.calls[0], {
      url: '/api/v1/auth/signup/artist/session',
      method: 'POST',
      body: {
        email: 'a@b.com',
        phone: '01012345678',
        agreements: [
          { id: 'service', version: 'v1' },
          { id: 'privacy', version: 'v1' },
          { id: 'demo-notice', version: 'v1' },
          { id: 'overseas-transfer', version: 'v1' },
        ],
      },
    });
  });

  it('행사 관계자는 event-partner 주소를 쓰고, 약관 PUT은 없다 (계약 §1.1)', async () => {
    const fetchImpl = fakeFetch(201, { signupSessionId: 'p1' });
    const api = createAuthApi({ mode: 'server', fetchImpl });
    await api.createSession('event-partner', { email: 'a@b.com', phone: '01012345678', agreements: AGREED });
    await api.confirmAdult('event-partner', 'p1', '2000-01-01');
    await api.signUp('event-partner', 'p1', 'abcd1234');
    assert.equal(fetchImpl.calls[0].url, '/api/v1/auth/signup/event-partner/session');
    assert.equal(api.agreeTerms, undefined);
    assert.ok(fetchImpl.calls.every((call) => !call.url.includes('required-terms-agreement')));
  });

  it('실패 응답의 code를 AuthApiError로 바꾸고 한국어 문구를 준다', async () => {
    const api = createAuthApi({
      mode: 'server',
      fetchImpl: fakeFetch(409, { code: 'EMAIL_ALREADY_EXISTS', message: '이미 가입된 이메일입니다.' }),
    });
    await assert.rejects(api.signUp('artist', 's1', 'abcd1234'), (error) => {
      assert.ok(error instanceof AuthApiError);
      assert.equal(error.code, 'EMAIL_ALREADY_EXISTS');
      assert.equal(error.status, 409);
      assert.match(messageFor(error), /이미 가입된 이메일/);
      return true;
    });
  });

  it('서버에 연결하지 못하면 NETWORK_ERROR', async () => {
    const api = createAuthApi({
      mode: 'server',
      fetchImpl: async () => {
        throw new TypeError('Failed to fetch');
      },
    });
    await assert.rejects(api.sendEmailCode('artist', 's1'), { code: 'NETWORK_ERROR' });
  });

  it('JSON이 아닌 오류 응답(HTML)도 SyntaxError 없이 AuthApiError로 바꾼다', async () => {
    const api = createAuthApi({
      mode: 'server',
      fetchImpl: fakeFetch(400, '<html><body>Bad Request</body></html>'),
    });
    await assert.rejects(api.sendEmailCode('artist', 's1'), { name: 'AuthApiError', code: 'UNKNOWN_ERROR' });
  });

  it('백엔드가 꺼져 proxy가 본문 없는 500을 주면 NETWORK_ERROR로 안내한다', async () => {
    const api = createAuthApi({ mode: 'server', fetchImpl: fakeFetch(500, '') });
    await assert.rejects(api.sendEmailCode('artist', 's1'), { code: 'NETWORK_ERROR' });
  });

  it('백엔드가 보낸 500(code 있음)은 그 code를 그대로 쓴다', async () => {
    const api = createAuthApi({
      mode: 'server',
      fetchImpl: fakeFetch(500, { code: 'INTERNAL_SERVER_ERROR', message: '...' }),
    });
    await assert.rejects(api.sendEmailCode('artist', 's1'), { code: 'INTERNAL_SERVER_ERROR' });
  });

  it('간편가입은 아직 서버 API가 없어 준비 중으로 안내한다', async () => {
    const api = createAuthApi({ mode: 'server', fetchImpl: fakeFetch(200) });
    await assert.rejects(api.startOAuth('google'), { code: 'OAUTH_NOT_READY' });
  });
});

describe('로그인 (서버 모드)', () => {
  it('이메일·비밀번호를 로그인 주소로 보내고 토큰 응답을 돌려준다', async () => {
    const body = {
      accessToken: 'jwt',
      tokenType: 'Bearer',
      expiresIn: 3600,
      userId: 'u1',
      role: 'EVENT_PARTNER',
      status: 'ACTIVE',
    };
    const fetchImpl = fakeFetch(200, body);
    const api = createAuthApi({ mode: 'server', fetchImpl });
    assert.deepEqual(await api.login('a@b.com', 'password1'), body);
    assert.deepEqual(fetchImpl.calls[0], {
      url: '/api/v1/auth/login',
      method: 'POST',
      body: { email: 'a@b.com', password: 'password1' },
    });
  });

  it('틀린 이메일·비밀번호(401)는 INVALID_LOGIN_CREDENTIALS 안내로 바꾼다', async () => {
    const api = createAuthApi({
      mode: 'server',
      fetchImpl: fakeFetch(401, { code: 'INVALID_LOGIN_CREDENTIALS', message: '...' }),
    });
    await assert.rejects(api.login('a@b.com', 'wrongpass'), (error) => {
      assert.equal(error.code, 'INVALID_LOGIN_CREDENTIALS');
      assert.equal(error.status, 401);
      assert.equal(messageFor(error), '이메일 또는 비밀번호가 맞지 않아요.');
      return true;
    });
  });
});

describe('데모 모드', () => {
  const demo = () => createAuthApi({ mode: 'demo', delayMs: 0 });

  // 일반가입을 끝까지 진행하는 도우미
  async function signUpAll(api, email) {
    const { signupSessionId: id } = await api.createSession('artist', { email, phone: '01012345678', agreements: AGREED });
    await api.confirmEmailCode('artist', id, '123456');
    await api.confirmPhoneCode('artist', id, '123456');
    await api.confirmAdult('artist', id, '2000-01-01');
    return api.signUp('artist', id, 'abcd1234');
  }

  it('모든 단계를 마치면 ARTIST·ACTIVE 계정이 만들어진다', async () => {
    const user = await signUpAll(demo(), 'new@example.com');
    assert.equal(user.role, 'ARTIST');
    assert.equal(user.status, 'ACTIVE');
  });

  it('taken@example.com 은 마지막 단계에서 중복으로 막힌다', async () => {
    await assert.rejects(signUpAll(demo(), 'taken@example.com'), { code: 'EMAIL_ALREADY_EXISTS' });
  });

  it('인증 없이 가입하면 백엔드처럼 빠진 조건을 알려 준다', async () => {
    const api = demo();
    const { signupSessionId: id } = await api.createSession('artist', { email: 'a@b.com', phone: '010', agreements: AGREED });
    await assert.rejects(api.signUp('artist', id, 'abcd1234'), { code: 'EMAIL_VERIFICATION_REQUIRED' });
  });

  it('인증번호가 숫자 6자리가 아니면 틀린 번호로 처리한다', async () => {
    const api = demo();
    const { signupSessionId: id } = await api.createSession('artist', { email: 'a@b.com', phone: '010', agreements: AGREED });
    await assert.rejects(api.confirmEmailCode('artist', id, '12ab'), { code: 'VERIFICATION_CODE_INVALID' });
  });

  it('미성년자는 만 18세 확인에서 막힌다', async () => {
    const api = demo();
    const { signupSessionId: id } = await api.createSession('artist', { email: 'a@b.com', phone: '010', agreements: AGREED });
    await assert.rejects(api.confirmAdult('artist', id, '2015-01-01'), { code: 'ADULT_REQUIREMENT_NOT_MET' });
  });

  it('간편가입: Google은 인증된 이메일, Kakao는 이메일 없음', async () => {
    const api = demo();
    assert.equal((await api.startOAuth('google')).emailVerified, true);
    assert.deepEqual(await api.startOAuth('kakao'), { provider: 'kakao', email: '', emailVerified: false });
  });
});

describe('로그인 (데모 모드)', () => {
  const api = createAuthApi({ mode: 'demo', delayMs: 0 });

  it('비밀번호가 8자 이상이면 로그인 화면의 역할로 로그인된다', async () => {
    const artist = await api.login('a@b.com', 'password1');
    assert.equal(artist.role, 'ARTIST');
    assert.equal(artist.tokenType, 'Bearer');
    const organizer = await api.login('a@b.com', 'password1', { roleHint: 'organizer' });
    assert.equal(organizer.role, 'EVENT_PARTNER');
  });

  it('8자보다 짧은 비밀번호는 틀린 것으로 처리한다', async () => {
    await assert.rejects(api.login('a@b.com', 'short'), { code: 'INVALID_LOGIN_CREDENTIALS' });
  });

  it('이메일이나 비밀번호가 비어 있으면(null·undefined 포함) 오류 없이 거절한다', async () => {
    for (const [email, password] of [[null, 'password1'], [undefined, 'password1'], ['  ', 'password1'], ['a@b.com', null], ['a@b.com', undefined]]) {
      await assert.rejects(api.login(email, password), { code: 'INVALID_LOGIN_CREDENTIALS' });
    }
  });
});

describe('체험 계정 id (ADR demo_environment/00 §8)', () => {
  const demo = () => createAuthApi({ mode: 'demo', delayMs: 0 });
  async function signUpWith(api, email) {
    const { signupSessionId: id } = await api.createSession('artist', { email, phone: '01012345678', agreements: AGREED });
    await api.confirmEmailCode('artist', id, '123456');
    await api.confirmPhoneCode('artist', id, '123456');
    await api.confirmAdult('artist', id, '2000-01-01');
    return api.signUp('artist', id, 'abcd1234');
  }

  it('같은 이메일(대소문자·앞뒤 공백만 다른 것 포함)은 가입과 로그인이 같은 userId를 받는다', async () => {
    const api = demo();
    const joined = await signUpWith(api, 'Kim@Example.com');
    const logged = await api.login('  kim@example.com ', 'abcd1234');
    assert.equal(joined.userId, logged.userId);
  });
  it('다른 이메일은 userId가 다르다', () => {
    assert.notEqual(demoUserId('kim@example.com'), demoUserId('lee@example.com'));
  });
  it('userId에 이메일 원문이 없다', async () => {
    const logged = await demo().login('kim@example.com', 'abcd1234');
    assert.ok(!logged.userId.includes('kim'));
    assert.ok(!logged.userId.includes('example'));
  });
});

describe('요청 제한 응답의 Retry-After (ADR demo_environment/00 §4)', () => {
  // 실제 Response·Headers로 헤더를 읽음
  const headerOf = (value) => {
    const headers = new Headers();
    if (value !== undefined) headers.set('Retry-After', value);
    return new Response('', { status: 429, headers }).headers.get('Retry-After');
  };

  it('1 이상의 정수만 초로 읽고, 없음·빈 값·0·음수·글자는 null', () => {
    assert.equal(parseRetryAfter(headerOf('30')), 30);
    assert.equal(parseRetryAfter(headerOf(undefined)), null);
    assert.equal(parseRetryAfter(headerOf('')), null);
    assert.equal(parseRetryAfter(headerOf('0')), null);
    assert.equal(parseRetryAfter(headerOf('-1')), null);
    assert.equal(parseRetryAfter(headerOf('soon')), null);
  });

  it('남은 시간은 초, 올린 분, 시간과 분으로 쓴다', () => {
    assert.deepEqual(
      [45, 61, 3600, 3660, 32400].map(formatWait),
      ['45초', '2분', '1시간', '1시간 1분', '9시간'],
    );
  });

  it('code와 Retry-After 유무에 따라 §4 표의 문구를 쓴다', () => {
    const msg = (code, after = null) => new AuthApiError(code, 429, after).message;
    assert.equal(
      msg('VERIFICATION_REQUEST_LIMIT_EXCEEDED', 61),
      '지금은 인증번호를 다시 보낼 수 없어요. 2분 뒤에 받을 수 있어요. 이미 받은 인증번호는 아래에 입력해 확인할 수 있어요.',
    );
    assert.equal(
      msg('VERIFICATION_REQUEST_LIMIT_EXCEEDED'),
      '지금은 인증번호를 다시 보낼 수 없어요. 잠시 후 다시 시도해 주세요. 이미 받은 인증번호는 아래에 입력해 확인할 수 있어요.',
    );
    assert.equal(msg('VERIFICATION_DELIVERY_FAILED', 30), '인증번호를 보내지 못했어요. 30초 뒤에 다시 받아 주세요.');
    assert.equal(msg('VERIFICATION_DELIVERY_FAILED'), '인증번호를 보내지 못했어요. 잠시 후 다시 시도해 주세요.');
    assert.equal(msg('VERIFICATION_ATTEMPT_LIMIT_EXCEEDED', 3660), '오늘 확인 횟수를 다 썼어요. 1시간 1분 뒤에 다시 시도해 주세요.');
    assert.equal(msg('VERIFICATION_ATTEMPT_LIMIT_EXCEEDED'), '확인 횟수(5회)를 넘었어요. 인증번호를 다시 받아 주세요.');
    assert.equal(msg('RATE_LIMIT_UNAVAILABLE', 30), '지금은 처리할 수 없어요. 잠시 후 다시 시도해 주세요.');
    assert.equal(msg('TOO_MANY_REQUESTS', 45), '요청이 너무 많아요. 45초 뒤에 다시 시도해 주세요.');
    assert.equal(msg('TOO_MANY_REQUESTS'), '요청이 너무 많아요. 잠시 뒤에 다시 시도해 주세요.');
    assert.equal(msg('REQUIRED_TERMS_NOT_AGREED'), '약관이 바뀌었어요. 새로고침한 뒤 다시 동의해 주세요.');
  });

  it('서버 모드 실패 응답의 Retry-After를 오류에 담는다', async () => {
    const api = createAuthApi({
      mode: 'server',
      fetchImpl: async () =>
        new Response(JSON.stringify({ code: 'VERIFICATION_REQUEST_LIMIT_EXCEEDED' }), {
          status: 429,
          headers: { 'Retry-After': '120' },
        }),
    });
    await assert.rejects(api.sendPhoneCode('artist', 's1'), (error) => {
      assert.equal(error.retryAfterSeconds, 120);
      assert.match(error.message, /2분 뒤에 받을 수 있어요/);
      return true;
    });
  });
});

describe('데모 세션 생성의 약관 검사 (계약 §1.1)', () => {
  const demo = () => createAuthApi({ mode: 'demo', delayMs: 0 });
  const start = (agreements) => demo().createSession('artist', { email: 'a@b.com', phone: '01012345678', agreements });

  it('약관이 빠지면 REQUIRED_TERMS_NOT_AGREED', async () => {
    await assert.rejects(start(AGREED.slice(1)), { code: 'REQUIRED_TERMS_NOT_AGREED' });
  });
  it('버전이 다르면 REQUIRED_TERMS_NOT_AGREED', async () => {
    await assert.rejects(start([{ id: 'service', version: 'v0' }, ...AGREED.slice(1)]), {
      code: 'REQUIRED_TERMS_NOT_AGREED',
    });
  });
  it('같은 id가 두 번이면 TERMS_AGREEMENT_INVALID', async () => {
    await assert.rejects(start([...AGREED, AGREED[0]]), { code: 'TERMS_AGREEMENT_INVALID' });
  });
  it('모르는 id면 TERMS_AGREEMENT_INVALID', async () => {
    await assert.rejects(start([...AGREED, { id: 'marketing', version: 'v1' }]), { code: 'TERMS_AGREEMENT_INVALID' });
  });
  it('4종을 모두 맞게 보내면 세션을 만든다', async () => {
    const { signupSessionId } = await start(AGREED);
    assert.ok(signupSessionId);
  });
});

// 서버가 바쁠 때 (503 SERVER_BUSY, 백엔드 NSU-226, NSU-261)
describe('SERVER_BUSY와 표에 없는 5xx 안내', () => {
  it('SERVER_BUSY는 잠시 후 다시 시도하라고 안내한다', () => {
    const error = new AuthApiError('SERVER_BUSY', 503, 1);
    assert.equal(error.message, ERROR_MESSAGES.SERVER_BUSY);
    assert.match(error.message, /잠시 후 다시/);
  });
  it('표에 없는 code라도 5xx면 서버 문제 안내, 4xx면 알 수 없는 문제 안내', () => {
    assert.equal(new AuthApiError('SOME_NEW_CODE', 503).message, ERROR_MESSAGES.INTERNAL_SERVER_ERROR);
    assert.equal(new AuthApiError('SOME_NEW_CODE', 400).message, ERROR_MESSAGES.UNKNOWN_ERROR);
    assert.equal(new AuthApiError('SOME_NEW_CODE').message, ERROR_MESSAGES.UNKNOWN_ERROR);
  });
  it('errorMessageOf: 펼쳐 만든 표의 문구를 먼저 쓰고, 객체 기본 속성 이름은 code로 보지 않는다', () => {
    const table = { ...ERROR_MESSAGES, ONLY_HERE: '여기만 있는 문구' };
    assert.equal(errorMessageOf(table, 'ONLY_HERE', 503), '여기만 있는 문구');
    assert.equal(errorMessageOf(table, 'SERVER_BUSY', 503), ERROR_MESSAGES.SERVER_BUSY);
    assert.equal(errorMessageOf(table, 'toString', 500), ERROR_MESSAGES.INTERNAL_SERVER_ERROR);
    assert.equal(errorMessageOf(table, undefined, 0), ERROR_MESSAGES.UNKNOWN_ERROR);
  });
});

import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import {
  CodeVerification,
  LabelText,
  RequiredMark,
  RequiredNote,
  SignupMissingCard,
} from '../components/signup-fields.jsx';
import { focusSignupField } from '../components/focus-signup-field.js';
import { AUTH_API_MODE, DEMO_TAKEN_EMAIL, REQUIRED_TERM_VERSIONS, authApi, messageFor } from '../api/auth-api.js';
import {
  OTP_TTL_SECONDS,
  PASSWORD_MIN,
  RESEND_COOLDOWN_SECONDS,
  applyVerification,
  emptyTerms,
  isOAuth,
  isValidEmail,
  isValidPhone,
  isVerifiedFor,
  missingItems,
  phoneDigits,
  uncheckedTerms,
} from '../signup-rules.js';
import { SIGNUP_TERMS } from '../signup-terms.js';
import './sign-up-pages.css';
import './sign-up-design.css';
import './sign-up-flow.css';

// 공통 회원가입 화면 (NSU-38 아티스트 → 다음에 NSU-67 행사 관계자도 사용)
// 역할(role)만 바꿔 같은 화면을 다시 씁니다. 가입 방법 → 계정 정보·약관 → 인증 → 생년월일 순서로 진행합니다.
// 가입 계약(docs/api/signup-terms-and-send-limits.md, ADR demo_environment/00 §1, NSU-211)
// - 필수 약관 4종은 "인증 시작하기" 앞에서 하나씩 동의하고, 가입 세션을 만들 때 agreements로 보냄 (약관 PUT 없음)
// - 요청 중에는 가입 방법~"이메일·휴대폰 바꾸기"를 잠그고, 세션이 있는 동안 약관 체크를 잠금
// - 인증 완료는 확인한 세션 id로 저장해, 옛 세션의 늦은 응답이 지금 화면을 바꾸지 않게 함
// - 가입 화면을 벗어난 뒤 온 응답은 notify·onComplete를 부르지 않음
// 가입 요청 순서: 생년월일로 만 18세 확인 → 가입 (백엔드 가입 세션에 차례로 기록)

// 역할별 문구
const ROLE_TEXT = {
  artist: {
    eyebrow: 'ARTIST SIGN UP',
    title: '아티스트 회원가입',
    description: '계정을 만든 뒤 마이페이지에서 활동명·장르 같은 프로필을 채울 수 있어요.',
    pageClass: 'signup-page--artist',
  },
  'event-partner': {
    eyebrow: 'ORGANIZER SIGN UP',
    title: '행사 관계자 회원가입',
    description: '계정을 만든 뒤 마이페이지에서 소속과 행사 정보를 채울 수 있어요.',
    pageClass: 'signup-page--organizer',
  },
};

// 가입 방법 4가지 (AUTH-157: 일반가입 + Google·Kakao·Naver 간편가입)
// mark: 동그란 표시 안 글자, demo: 실제 연결 전이라 '체험' 꼬리표 표시
const METHODS = [
  { value: 'email', label: '이메일로 가입', description: '이메일·휴대폰 인증 후 비밀번호를 정해요', mark: '@' },
  { value: 'google', label: 'Google로 가입', description: '구글 계정의 이메일을 가져와요', mark: 'G', demo: true },
  { value: 'kakao', label: '카카오로 가입', description: '카카오 계정으로 시작해요', mark: 'K', demo: true },
  { value: 'naver', label: '네이버로 가입', description: '네이버 계정의 이메일을 가져와요', mark: 'N', demo: true },
];

// 입력값 초기 상태 (가입 방법을 바꾸면 이 상태로 되돌림)
const EMPTY_FORM = {
  email: '',
  phone: '',
  password: '',
  passwordConfirm: '',
  birthDate: '',
  terms: emptyTerms(),
};

const isDemo = AUTH_API_MODE === 'demo';

export default function SignUpFlow({ role, navigate, notify, onComplete }) {
  const text = ROLE_TEXT[role];
  // 고른 가입 방법 (아직 안 고르면 null)
  const [method, setMethod] = useState(null);
  const chosen = METHODS.find((m) => m.value === method);
  // 입력값 묶음 (이메일·휴대폰·비밀번호·생년월일·약관)
  const [form, setForm] = useState(EMPTY_FORM);
  // 간편가입으로 받아온 정보 { provider, email, emailVerified }
  const [oauth, setOauth] = useState(null);
  // 가입 세션 ID: 백엔드가 '이 사람의 가입 진행'을 기억하는 번호 (만들기 전엔 null)
  // sessionRef: 늦게 온 응답이 지금 세션 것인지 비교할 때 쓰는 최신 값
  const [sessionId, setSessionId] = useState(null);
  const sessionRef = useRef(null);
  // 인증을 마친 세션 id (참·거짓이 아니라 세션 id로 저장. 지금 세션과 같을 때만 '인증 완료')
  const [emailVerifiedFor, setEmailVerifiedFor] = useState(null);
  const [phoneVerifiedFor, setPhoneVerifiedFor] = useState(null);
  const emailVerified = isVerifiedFor(emailVerifiedFor, sessionId);
  const phoneVerified = isVerifiedFor(phoneVerifiedFor, sessionId);
  // 화면이 떠 있는지: 가입 화면을 벗어난 뒤 온 응답은 알림·가입 완료를 부르지 않음
  // useLayoutEffect: 화면을 지우는 커밋 안에서 바로 false가 되게 (signup-fields.jsx CodeVerification과 같은 이유)
  const mounted = useRef(false);
  useLayoutEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);
  const safeNotify = (message) => {
    if (mounted.current) notify(message);
  };
  function changeSession(next) {
    sessionRef.current = next;
    setSessionId(next);
  }
  // 서버 응답을 기다리는 중인 일 ('oauth' | 'session' | '')
  const [busy, setBusy] = useState('');
  const [error, setError] = useState('');
  // 응답이 늦게 왔을 때, 그 사이 가입 방법을 바꿨는지 확인하려고 최신 방법을 기억
  const latestMethod = useRef(null);
  // 가입 버튼 관련: 빠진 항목 표시 여부, 안내 카드 열림, 가입 요청 오류, 이미 가입된 이메일
  const [showMissing, setShowMissing] = useState(false);
  const [missingOpen, setMissingOpen] = useState(false);
  const [submitError, setSubmitError] = useState('');
  const [emailTaken, setEmailTaken] = useState(false);
  // 안내 카드를 열 때마다 카드 제목으로 포커스 (화면낭독기가 바로 읽도록)
  const missingTitle = useRef(null);
  const [missingFocusCount, setMissingFocusCount] = useState(0);
  useEffect(() => {
    if (missingFocusCount) missingTitle.current?.focus({ preventScroll: true });
  }, [missingFocusCount]);

  // 빠진 필수 항목: 1단계에서 만든 규칙 함수로 '계산'만 함 (따로 저장하지 않음)
  const missing = missingItems({ method, ...form, emailVerified, phoneVerified });
  const missingIds = new Set(missing.map((m) => m.id));
  const invalid = (id) => showMissing && missingIds.has(id);
  const roleName = role === 'artist' ? '아티스트' : '행사 관계자';

  const update = (key, value) => setForm((prev) => ({ ...prev, [key]: value }));
  const oauthVerified = Boolean(oauth?.emailVerified);
  const provider = METHODS.find((m) => m.value === oauth?.provider)?.label.replace('로 가입', '');

  // 가입 방법 고르기: 모든 진행을 처음으로 되돌리고, 간편가입이면 이메일을 받아 옴
  async function chooseMethod(next) {
    if (next === method) return;
    latestMethod.current = next;
    setMethod(next);
    setForm(EMPTY_FORM);
    setOauth(null);
    changeSession(null);
    setEmailVerifiedFor(null);
    setPhoneVerifiedFor(null);
    setError('');
    setSubmitError('');
    setEmailTaken(false);
    setShowMissing(false);
    setMissingOpen(false);
    if (!isOAuth(next)) return;

    setBusy('oauth');
    try {
      const result = await authApi.startOAuth(next);
      if (latestMethod.current !== next) return; // 기다리는 사이 다른 방법을 골랐으면 무시
      setOauth(result);
      if (result.email) update('email', result.email);
    } catch (e) {
      if (latestMethod.current === next) setError(messageFor(e));
    } finally {
      setBusy('');
    }
  }

  // 인증 시작: 약관 4종 동의를 확인하고, 이메일·휴대폰·동의로 가입 세션을 만든 뒤 인증 칸을 보여 줌
  async function startVerification() {
    setError('');
    const unchecked = uncheckedTerms(form.terms);
    if (unchecked.length) {
      setError('인증을 시작하기 전에 필수 약관 4가지에 모두 동의해 주세요.');
      document.getElementById(`signup-terms-${unchecked[0]}`)?.focus();
      return;
    }
    if (!isValidEmail(form.email)) {
      setError('이메일 주소 형식을 확인해 주세요.');
      document.getElementById('signup-email')?.focus();
      return;
    }
    if (!isValidPhone(form.phone)) {
      setError('010으로 시작하는 휴대폰 번호 11자리를 입력해 주세요.');
      document.getElementById('signup-phone')?.focus();
      return;
    }
    setBusy('session');
    try {
      const { signupSessionId } = await authApi.createSession(role, {
        email: form.email.trim(),
        phone: phoneDigits(form.phone),
        agreements: REQUIRED_TERM_VERSIONS,
        // 간편가입에서 받은 인증된 이메일은 다시 인증하지 않음 (데모 모드만 사용)
        emailVerified: oauthVerified,
      });
      changeSession(signupSessionId);
      setEmailVerifiedFor(oauthVerified ? signupSessionId : null);
      setPhoneVerifiedFor(null);
      safeNotify(oauthVerified ? '휴대폰 인증을 진행해 주세요.' : '이메일과 휴대폰 인증을 진행해 주세요.');
    } catch (e) {
      setError(messageFor(e));
    } finally {
      setBusy('');
    }
  }

  // 이메일·휴대폰을 바꾸려면 세션을 버리고 인증을 처음부터 (약관 체크는 남기고 잠금만 풂)
  function resetSession() {
    changeSession(null);
    setEmailVerifiedFor(null);
    setPhoneVerifiedFor(null);
    setEmailTaken(false);
    setSubmitError('');
    document.getElementById('signup-email')?.focus();
  }

  // 가입하기: 빠진 항목이 있으면 안내 카드, 다 채웠으면 서버에 차례로 요청
  async function submit(event) {
    event.preventDefault();
    if (busy) return;
    setSubmitError('');
    if (missing.length) {
      setShowMissing(true);
      setMissingOpen(true);
      setMissingFocusCount((count) => count + 1);
      focusSignupField(missing[0].id, { focus: false });
      return;
    }
    setMissingOpen(false);
    setBusy('submit');
    try {
      // 하나라도 실패하면 아래 줄은 실행되지 않고 catch로 감 (약관 동의는 세션을 만들 때 이미 보냄)
      await authApi.confirmAdult(role, sessionId, form.birthDate);
      const user = await authApi.signUp(role, sessionId, method === 'email' ? form.password : null);
      // 가입 화면을 벗어났으면 지금 로그인과 프로필을 건드리지 않음 (계정은 서버에 만들어졌으니 그 이메일로 로그인)
      if (mounted.current) onComplete(user);
    } catch (e) {
      setSubmitError(messageFor(e));
      if (e.code === 'EMAIL_ALREADY_EXISTS') setEmailTaken(true);
      // 가입 진행 시간(30분)이 지났으면 인증부터 다시
      if (e.code === 'SIGNUP_SESSION_INVALID') resetSession();
    } finally {
      setBusy('');
    }
  }

  return (
    <section
      className={`signup-page signup-page--designed ${text.pageClass}`}
      aria-labelledby="signup-title"
    >
      <button type="button" className="text-button" onClick={() => navigate('signup-role')}>
        ← 뒤로 가기
      </button>
      <div className="signup-heading">
        <span className="signup-mini-cd" aria-hidden="true" />
        <p className="eyebrow">{text.eyebrow}</p>
        <h1 id="signup-title">{text.title}</h1>
        <p>{text.description}</p>
      </div>

      <form className="signup-form" noValidate onSubmit={submit}>
        <RequiredNote />
        {/* 데모 모드일 때만 안내 (VITE_AUTH_API=server 이면 숨김) */}
        {AUTH_API_MODE === 'demo' && (
          <p className="signup-mode-note">
            체험 모드예요. 인증번호 발송과 회원 저장 없이 흐름만 확인할 수 있어요.
          </p>
        )}

        {/* 요청을 기다리는 동안 가입 방법~"이메일·휴대폰 바꾸기"를 한꺼번에 잠금 (응답 전에 값이 바뀌지 않게) */}
        <fieldset className="signup-lock" disabled={busy !== ''}>
        {/* 01. 가입 방법 */}
        <div className="signup-section">
          <span className="signup-step">01</span>
          <div>
            <h2>가입 방법</h2>
            <p>이메일로 가입하거나, 쓰고 있는 계정으로 간편하게 시작하세요.</p>
          </div>
        </div>
        <MethodPicker value={method} onChange={chooseMethod} />

        {/* 조건부 렌더링: 가입 방법을 고른 뒤에만 다음 칸을 보여 줌 */}
        {chosen && (
          <>
            {/* 02. 계정 정보 */}
            <div className="signup-section">
              <span className="signup-step">02</span>
              <div>
                <h2>계정 정보</h2>
                <p>
                  {method === 'email'
                    ? '로그인에 쓸 이메일과 비밀번호, 인증받을 휴대폰 번호를 입력해 주세요.'
                    : '간편가입도 휴대폰 인증은 꼭 필요해요.'}
                </p>
              </div>
            </div>

            {/* 간편가입 결과 안내 */}
            {busy === 'oauth' && (
              <p className="signup-oauth-note" role="status">
                {chosen.label.replace('로 가입', '')}에서 정보를 가져오는 중…
              </p>
            )}
            {oauth && (
              <p className={`signup-oauth-note ${oauthVerified ? 'is-verified' : ''}`} role="status">
                {oauthVerified
                  ? `✓ ${provider}에서 인증된 이메일을 받았어요. 이메일 인증은 건너뛰어요.`
                  : `${provider}에서 이메일을 받지 못했어요. 이메일을 직접 입력하고 인증해 주세요.`}
              </p>
            )}

            {/* 간편가입은 받아 온 뒤에만 입력칸 표시 (실패하면 오류 문구만) */}
            {(method === 'email' || oauth) && (
              <>
                <label>
                  <LabelText required>이메일</LabelText>
                  <input
                    id="signup-email"
                    type="email"
                    autoComplete="email"
                    value={form.email}
                    readOnly={Boolean(sessionId) || oauthVerified}
                    onChange={(e) => update('email', e.target.value)}
                    placeholder="name@example.com"
                    aria-describedby="signup-email-hint"
                    aria-invalid={invalid('signup-email')}
                  />
                  <small id="signup-email-hint">
                    {method === 'email' ? '로그인 아이디로 쓰여요.' : '알림을 받을 이메일이에요.'}
                    {isDemo && ` 체험: ${DEMO_TAKEN_EMAIL}은 이미 가입된 이메일로 처리돼요.`}
                  </small>
                </label>
                <label>
                  <LabelText required>휴대폰 번호</LabelText>
                  <input
                    id="signup-phone"
                    type="tel"
                    inputMode="tel"
                    autoComplete="tel-national"
                    value={form.phone}
                    readOnly={Boolean(sessionId)}
                    onChange={(e) => update('phone', e.target.value.replace(/[^0-9-]/g, ''))}
                    placeholder="010-1234-5678"
                    aria-invalid={invalid('signup-phone')}
                  />
                </label>

                {/* 비밀번호: 이메일 가입만 (간편가입 계정은 비밀번호 없음) */}
                {method === 'email' && (
                  <div className="signup-two-columns">
                    <label>
                      <LabelText required>비밀번호</LabelText>
                      <input
                        id="signup-password"
                        type="password"
                        autoComplete="new-password"
                        value={form.password}
                        onChange={(e) => update('password', e.target.value)}
                        aria-describedby="signup-password-hint"
                        aria-invalid={invalid('signup-password')}
                      />
                      <small id="signup-password-hint">{PASSWORD_MIN}자 이상 입력해 주세요.</small>
                    </label>
                    <label>
                      <LabelText required>비밀번호 확인</LabelText>
                      <input
                        id="signup-password-confirm"
                        type="password"
                        autoComplete="new-password"
                        value={form.passwordConfirm}
                        onChange={(e) => update('passwordConfirm', e.target.value)}
                        aria-invalid={invalid('signup-password-confirm')}
                      />
                    </label>
                  </div>
                )}

                {/* 필수 약관 4종: "인증 시작하기" 전에 하나씩 동의. 세션이 있는 동안은 잠금 (서버에 남는 동의와 맞게) */}
                <div className="signup-consent" role="group" aria-labelledby="signup-terms-title">
                  <p id="signup-terms-title" className="signup-consent-title">
                    필수 약관 동의
                    <small>인증을 시작하기 전에 4가지 모두 동의해 주세요.</small>
                  </p>
                  {SIGNUP_TERMS.map((term) => (
                    <div key={term.id} className="signup-term">
                      <label>
                        <input
                          id={`signup-terms-${term.id}`}
                          type="checkbox"
                          required
                          checked={form.terms[term.id]}
                          disabled={Boolean(sessionId)}
                          onChange={(e) => update('terms', { ...form.terms, [term.id]: e.target.checked })}
                          aria-invalid={invalid(`signup-terms-${term.id}`)}
                        />{' '}
                        {term.label}
                      </label>
                      <details className="signup-terms">
                        <summary>{term.name} 보기</summary>
                        <TermBody body={term.body} />
                      </details>
                    </div>
                  ))}
                </div>

                {/* 인증 시작 버튼 ↔ 진행 중이면 '바꾸기' */}
                {sessionId ? (
                  <p className="signup-session-row">
                    인증을 진행 중이에요.
                    <button type="button" className="text-button" onClick={resetSession}>
                      이메일·휴대폰 바꾸기
                    </button>
                  </p>
                ) : (
                  <button
                    type="button"
                    className="secondary signup-start-button"
                    onClick={startVerification}
                    disabled={busy === 'session'}
                  >
                    {busy === 'session' ? '준비 중…' : '인증 시작하기'}
                  </button>
                )}
              </>
            )}
          </>
        )}
        </fieldset>

        {chosen && (
          <>
            {/* 오류 안내 (서버 오류 코드를 한국어로 바꾼 문구) */}
            {error && (
              <p className="signup-flow-error error" role="alert">
                {error}
              </p>
            )}

            {/* 03. 인증: 가입 세션을 만든 뒤에만 */}
            {sessionId && (
              <>
                <div className="signup-section">
                  <span className="signup-step">03</span>
                  <div>
                    <h2>{oauthVerified ? '휴대폰 인증' : '이메일·휴대폰 인증'}</h2>
                    <p>
                      인증번호는 {OTP_TTL_SECONDS / 60}분 동안 쓸 수 있고, {RESEND_COOLDOWN_SECONDS}초 뒤에 다시 받을 수
                      있어요.
                    </p>
                  </div>
                </div>
                {/* key={sessionId}: 세션마다 새로 그려 입력한 번호·타이머·진행 상태를 넘기지 않음.
                    setVerified는 이 칸을 만든 세션(sessionId)일 때만 반영하고, 사라진 칸의 늦은 알림은 칸이 스스로 버림 */}
                {!oauthVerified && (
                  <CodeVerification
                    key={`email-${sessionId}`}
                    kind="email"
                    id="signup-email-verify"
                    value={form.email}
                    onValueChange={() => {}}
                    locked
                    verified={emailVerified}
                    setVerified={(ok) =>
                      setEmailVerifiedFor((v) => applyVerification(v, sessionId, sessionRef.current, ok))
                    }
                    notify={safeNotify}
                    onSend={() => authApi.sendEmailCode(role, sessionId)}
                    onConfirm={(code) => authApi.confirmEmailCode(role, sessionId, code)}
                    ttlSeconds={OTP_TTL_SECONDS}
                    resendSeconds={RESEND_COOLDOWN_SECONDS}
                    demo={isDemo}
                  />
                )}
                <CodeVerification
                  key={`phone-${sessionId}`}
                  kind="phone"
                  id="signup-phone-verify"
                  value={form.phone}
                  onValueChange={() => {}}
                  locked
                  verified={phoneVerified}
                  setVerified={(ok) =>
                    setPhoneVerifiedFor((v) => applyVerification(v, sessionId, sessionRef.current, ok))
                  }
                  notify={safeNotify}
                  onSend={() => authApi.sendPhoneCode(role, sessionId)}
                  onConfirm={(code) => authApi.confirmPhoneCode(role, sessionId, code)}
                  ttlSeconds={OTP_TTL_SECONDS}
                  resendSeconds={RESEND_COOLDOWN_SECONDS}
                  demo={isDemo}
                />
              </>
            )}

            {/* 04. 생년월일 (AUTH-006: 만 18세 이상). 약관은 02에서 이미 동의함 */}
            <div className="signup-section">
              <span className="signup-step">{sessionId ? '04' : '03'}</span>
              <div>
                <h2>생년월일</h2>
                <p>만 18세 이상만 가입할 수 있어요.</p>
              </div>
            </div>
            <label>
              <LabelText required>생년월일</LabelText>
              <input
                id="signup-birth"
                type="date"
                autoComplete="bday"
                max={new Date().toISOString().slice(0, 10)}
                value={form.birthDate}
                onChange={(e) => update('birthDate', e.target.value)}
                aria-describedby="signup-birth-hint"
                aria-invalid={invalid('signup-birth')}
              />
              <small id="signup-birth-hint">만 18세 이상인지 확인하는 데만 써요.</small>
            </label>

            {/* 빠진 항목 안내 카드 (가입 버튼을 눌렀는데 빠진 항목이 있을 때만) */}
            {missingOpen && (
              <SignupMissingCard
                idPrefix="signup"
                missing={missing}
                titleRef={missingTitle}
                onClose={() => setMissingOpen(false)}
                onGo={focusSignupField}
                submitId="signup-submit"
              />
            )}

            {/* 가입 요청 실패 안내 (이미 가입된 이메일이면 로그인으로 안내, AUTH-158) */}
            {submitError && (
              <div className="signup-submit-error" role="alert">
                <p className="error">{submitError}</p>
                {emailTaken && (
                  <button
                    type="button"
                    className="text-button"
                    onClick={() => navigate(role === 'artist' ? 'artist-login' : 'organizer-login')}
                  >
                    로그인 화면으로 가기 →
                  </button>
                )}
              </div>
            )}

            <button
              id="signup-submit"
              className="primary full signup-submit"
              type="submit"
              disabled={busy === 'submit'}
            >
              {busy === 'submit' ? '가입하는 중…' : `${roleName} 가입하기`}
            </button>
          </>
        )}
      </form>
    </section>
  );
}

// 가입 방법 카드 4개 (숨긴 라디오 버튼이라 Tab·방향키로도 고를 수 있음)
function MethodPicker({ value, onChange }) {
  return (
    <fieldset className="signup-methods">
      <legend>
        가입 방법 선택
        <RequiredMark />
      </legend>
      {METHODS.map((m, index) => (
        <label key={m.value} className="signup-method">
          <input
            // 첫 번째 카드에만 id: 빠진 항목 안내에서 '가입 방법 선택'을 누르면 여기로 이동
            id={index === 0 ? 'signup-method' : undefined}
            type="radio"
            name="signup-method"
            value={m.value}
            checked={value === m.value}
            onChange={() => onChange(m.value)}
          />
          <span className={`signup-method-mark ${m.value}`} aria-hidden="true">
            {m.mark}
          </span>
          <span className="signup-method-text">
            <strong>{m.label}</strong>
            <small>{m.description}</small>
          </span>
          {m.demo && <span className="signup-method-badge">체험</span>}
        </label>
      ))}
    </fieldset>
  );
}

// 약관 본문 (signup-terms.js의 body 블록: 문단, 번호 목록, 점 목록, 표)
function TermBody({ body }) {
  return (
    <div className="signup-term-body">
      {body.map((block, index) => {
        if (block.type === 'ol' || block.type === 'ul') {
          const List = block.type;
          return (
            <List key={index}>
              {block.items.map((item) => (
                <li key={item}>{item}</li>
              ))}
            </List>
          );
        }
        if (block.type === 'table') {
          return (
            <div key={index} className="signup-term-table">
              <table>
                <thead>
                  <tr>
                    {block.head.map((cell) => (
                      <th key={cell} scope="col">
                        {cell}
                      </th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {block.rows.map((row) => (
                    <tr key={row[0]}>
                      {row.map((cell, i) => (
                        <td key={i}>{cell}</td>
                      ))}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          );
        }
        return <p key={index}>{block.text}</p>;
      })}
    </div>
  );
}

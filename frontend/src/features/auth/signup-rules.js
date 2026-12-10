// 회원가입 규칙 (AUTH-006·008·157, 백엔드 가입 API #99·#101·#103 기준)
// 화면(React)과 상관없이 "지금 상태에서 무엇이 빠졌는지"만 계산하는 순수 함수 모음입니다.
// 같은 입력이면 항상 같은 결과를 돌려주므로 브라우저 없이 테스트할 수 있습니다.
// (실행 테스트: node --test src/features/auth/signup-rules.test.js)
import { SIGNUP_TERMS } from './signup-terms.js';

// 가입 방법: 이메일 일반가입 + 간편가입 3종
export const SIGNUP_METHODS = ['email', 'google', 'kakao', 'naver'];

// 비밀번호 최소 길이 (백엔드도 8자 이상: @Size(min = 8))
export const PASSWORD_MIN = 8;

// 비밀번호 최대 길이: UTF-8 72바이트 (백엔드 @MaxUtf8Bytes(72), bcrypt 한도). 완성형 한글은 한 글자 3바이트라 24자
export const PASSWORD_MAX_BYTES = 72;
const passwordBytes = (password) => new TextEncoder().encode(password || '').length;

// 인증번호 규칙 (백엔드 auth.properties와 같은 값)
export const OTP_TTL_SECONDS = 5 * 60; // 인증번호 유효시간 5분
export const RESEND_COOLDOWN_SECONDS = 60; // 다시 받기는 보통 60초 뒤부터 (요청 제한 응답이 오면 Retry-After를 따름)

// 가입 가능 나이 (AUTH-006)
export const ADULT_AGE = 18;

// 필수 약관 [저장 키, 빠진 항목에 보일 이름] (목록과 문구는 signup-terms.js 한 곳에서 관리)
export const REQUIRED_TERMS = SIGNUP_TERMS.map(({ id, name }) => [id, `${name} 동의`]);

// 약관 동의 상태 { service: false, ... } 의 처음 값
export const emptyTerms = () => Object.fromEntries(REQUIRED_TERMS.map(([key]) => [key, false]));

// 아직 체크하지 않은 약관 id 목록 (화면 순서대로)
export const uncheckedTerms = (terms) => REQUIRED_TERMS.map(([key]) => key).filter((key) => !terms?.[key]);

// 생년월일('YYYY-MM-DD')이 오늘(today) 기준 만 18세 이상인지
// 생일이 지나야 한 살을 더하는 '만 나이'로 계산합니다. today를 받는 이유: 테스트에서 날짜를 고정하기 위해
export function isAdult(birthDate, today = new Date()) {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(birthDate || '');
  if (!match) return false;
  const [, y, m, d] = match.map(Number);
  let age = today.getFullYear() - y;
  const beforeBirthday =
    today.getMonth() + 1 < m || (today.getMonth() + 1 === m && today.getDate() < d);
  if (beforeBirthday) age -= 1;
  return age >= ADULT_AGE;
}

// 이메일 형식 (아이디@도메인.끝)
export const isValidEmail = (email) => /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test((email || '').trim());

// 휴대폰 번호에서 숫자만 남김 ('010-1234-5678' → '01012345678')
export const phoneDigits = (phone) => (phone || '').replace(/\D/g, '');

// 010으로 시작하는 11자리 휴대폰 번호인지 (하이픈은 있어도 됨)
export const isValidPhone = (phone) => /^010\d{8}$/.test(phoneDigits(phone));

// 간편가입(Google·Kakao·Naver)인지
export const isOAuth = (method) => ['google', 'kakao', 'naver'].includes(method);

// 빠진 필수 항목 목록 [{ id, label }]
// id는 화면에서 그 입력칸의 id이기도 해서, 목록을 누르면 해당 칸으로 이동할 수 있습니다.
// state 예: { method, email, emailVerified, password, passwordConfirm, phoneVerified, birthDate, terms: { service, privacy } }
export function missingItems(state, today = new Date()) {
  // 가입 방법을 고르기 전에는 다른 항목을 묻지 않음
  if (!SIGNUP_METHODS.includes(state.method)) {
    return [{ id: 'signup-method', label: '가입 방법 선택' }];
  }

  const missing = [];

  // 이메일: 일반가입·간편가입 모두 필수 (간편가입은 인증된 이메일이면 이미 인증 완료)
  if (!state.email?.trim()) missing.push({ id: 'signup-email', label: '이메일' });
  else if (!state.emailVerified) missing.push({ id: 'signup-email', label: '이메일 인증' });

  // 비밀번호: 일반가입만 (간편가입 계정은 비밀번호 없음, AUTH-157)
  if (state.method === 'email') {
    if ((state.password || '').length < PASSWORD_MIN) {
      missing.push({ id: 'signup-password', label: `비밀번호 (${PASSWORD_MIN}자 이상)` });
    } else if (passwordBytes(state.password) > PASSWORD_MAX_BYTES) {
      missing.push({ id: 'signup-password', label: `비밀번호 (${PASSWORD_MAX_BYTES}바이트 이하)` });
    } else if (state.password !== state.passwordConfirm) {
      missing.push({ id: 'signup-password-confirm', label: '비밀번호 확인 일치' });
    }
  }

  // 필수 약관: 화면 순서대로 비밀번호 뒤, 휴대폰 인증 앞 ("인증 시작하기" 전에 동의)
  for (const [key, label] of REQUIRED_TERMS) {
    if (!state.terms?.[key]) missing.push({ id: `signup-terms-${key}`, label });
  }

  // 휴대폰 인증: 모든 가입에서 필수
  if (!state.phoneVerified) missing.push({ id: 'signup-phone', label: '휴대폰 인증' });

  // 만 18세 이상: 생년월일로 확인 (백엔드도 생년월일로 다시 확인)
  if (!state.birthDate) missing.push({ id: 'signup-birth', label: '생년월일' });
  else if (!isAdult(state.birthDate, today)) {
    missing.push({ id: 'signup-birth', label: `만 ${ADULT_AGE}세 이상만 가입할 수 있어요` });
  }

  return missing;
}

// 인증번호 발송 버튼이 풀리는 시각(ms) 고르기: 이미 잠겨 있으면 새 시각이 더 늦을 때만 바꿈 (ADR demo_environment/00 §4)
// 확인 응답의 Retry-After(다음 자정)가 발송 잠금(다음 09:00)보다 짧을 수 있어, 더 이른 시각으로 풀리지 않게 함
export function laterUnlock(saved, next) {
  if (saved == null) return next;
  if (next == null) return saved;
  return Math.max(saved, next);
}

// 인증 응답 반영 (ADR demo_environment/00 §1): 인증 완료는 참·거짓이 아니라 '확인한 가입 세션 id'로 저장
//   verifiedFor: 지금 저장값(완료한 세션 id 또는 null), requestSession: 요청할 때의 세션 id,
//   currentSession: 지금 세션 id, ok: 성공이면 true, 취소(번호 바꾸기 등)면 false
// 옛 세션의 응답은 완료를 쓰지도 지우지도 않음
export function applyVerification(verifiedFor, requestSession, currentSession, ok) {
  if (requestSession !== currentSession) return verifiedFor;
  return ok ? requestSession : null;
}

// 지금 세션에서 인증을 마쳤는지
export const isVerifiedFor = (verifiedFor, currentSession) =>
  currentSession != null && verifiedFor === currentSession;

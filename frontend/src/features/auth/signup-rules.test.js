// 회원가입 규칙 테스트 (실행: node --test src/features/auth/signup-rules.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  applyVerification,
  emptyTerms,
  isAdult,
  isValidEmail,
  isValidPhone,
  isVerifiedFor,
  laterUnlock,
  missingItems,
  phoneDigits,
  uncheckedTerms,
} from './signup-rules.js';

// 테스트 기준일을 고정 (실행하는 날에 따라 결과가 바뀌지 않게)
const TODAY = new Date(2026, 9, 5); // 2026-10-05 (월은 0부터 시작해서 9 = 10월)

// 모든 조건을 채운 일반가입 상태 (테스트마다 일부만 바꿔서 사용)
const doneEmail = {
  method: 'email',
  email: 'artist@example.com',
  emailVerified: true,
  password: 'abcd1234',
  passwordConfirm: 'abcd1234',
  phoneVerified: true,
  birthDate: '2000-01-01',
  terms: { service: true, privacy: true, 'demo-notice': true, 'overseas-transfer': true },
};

// 라벨만 뽑아서 비교하면 읽기 쉬움
const labels = (state) => missingItems(state, TODAY).map((m) => m.label);

describe('missingItems', () => {
  it('가입 방법을 고르기 전에는 그것만 묻는다', () => {
    assert.deepEqual(labels({}), ['가입 방법 선택']);
  });

  it('모두 채운 일반가입은 빠진 항목이 없다', () => {
    assert.deepEqual(labels(doneEmail), []);
  });

  it('이메일을 입력만 하고 인증하지 않으면 이메일 인증이 빠진다', () => {
    assert.deepEqual(labels({ ...doneEmail, emailVerified: false }), ['이메일 인증']);
  });

  it('비밀번호는 UTF-8 72바이트까지만 허용한다 (영문 72자, 완성형 한글 24자)', () => {
    const withPassword = (password) => labels({ ...doneEmail, password, passwordConfirm: password });
    assert.deepEqual(withPassword('a'.repeat(72)), []);
    assert.deepEqual(withPassword('가'.repeat(24)), []);
    assert.deepEqual(withPassword('a'.repeat(73)), ['비밀번호 (72바이트 이하)']);
    assert.deepEqual(withPassword('가'.repeat(25)), ['비밀번호 (72바이트 이하)']);
  });

  it('비밀번호가 짧거나 확인이 다르면 알려 준다', () => {
    assert.deepEqual(labels({ ...doneEmail, password: 'abc', passwordConfirm: 'abc' }), ['비밀번호 (8자 이상)']);
    assert.deepEqual(labels({ ...doneEmail, passwordConfirm: 'different' }), ['비밀번호 확인 일치']);
  });

  it('간편가입은 비밀번호를 묻지 않지만 약관 4종과 휴대폰 인증은 필수다', () => {
    const oauth = { method: 'google', email: 'g@example.com', emailVerified: true, terms: {} };
    assert.deepEqual(labels(oauth), [
      '서비스 이용약관 동의',
      '개인정보 수집·이용 동의',
      '시연 서버 안내 동의',
      '개인정보 국외 이전 동의',
      '휴대폰 인증',
      '생년월일',
    ]);
  });

  it('아무것도 입력하지 않은 이메일 가입: 약관 4종은 비밀번호 뒤, 휴대폰 인증 앞', () => {
    const ids = missingItems({ method: 'email', terms: emptyTerms() }, TODAY).map((m) => m.id);
    assert.deepEqual(ids, [
      'signup-email',
      'signup-password',
      'signup-terms-service',
      'signup-terms-privacy',
      'signup-terms-demo-notice',
      'signup-terms-overseas-transfer',
      'signup-phone',
      'signup-birth',
    ]);
  });

  it('이메일이 없는 간편가입(Kakao)은 이메일부터 받는다', () => {
    const kakao = { ...doneEmail, method: 'kakao', email: '', emailVerified: false };
    assert.deepEqual(labels(kakao), ['이메일']);
  });
});

describe('isAdult (만 나이)', () => {
  it('18번째 생일 당일부터 가입할 수 있다', () => {
    assert.equal(isAdult('2008-10-05', TODAY), true);
    assert.equal(isAdult('2008-10-06', TODAY), false);
  });
  it('형식이 틀린 날짜는 통과하지 않는다', () => {
    assert.equal(isAdult('2008/10/05', TODAY), false);
    assert.equal(isAdult('', TODAY), false);
  });
  it('미성년자는 빠진 항목에 안내가 나온다', () => {
    assert.deepEqual(labels({ ...doneEmail, birthDate: '2010-01-01' }), ['만 18세 이상만 가입할 수 있어요']);
  });
});

describe('이메일·휴대폰 형식', () => {
  it('이메일은 아이디@도메인.끝 형태여야 한다', () => {
    assert.equal(isValidEmail(' artist@example.com '), true);
    assert.equal(isValidEmail('artist@example'), false);
    assert.equal(isValidEmail('artist example.com'), false);
  });
  it('휴대폰은 하이픈을 빼고 010 + 8자리', () => {
    assert.equal(phoneDigits('010-1234-5678'), '01012345678');
    assert.equal(isValidPhone('010-1234-5678'), true);
    assert.equal(isValidPhone('011-1234-5678'), false);
    assert.equal(isValidPhone('010-123-456'), false);
  });
});

describe('약관 체크 상태', () => {
  it('처음에는 4종 모두 체크 전이고, 빠진 것을 화면 순서대로 돌려준다', () => {
    assert.deepEqual(uncheckedTerms(emptyTerms()), ['service', 'privacy', 'demo-notice', 'overseas-transfer']);
    assert.deepEqual(uncheckedTerms({ ...emptyTerms(), service: true, privacy: true }), [
      'demo-notice',
      'overseas-transfer',
    ]);
  });
});

describe('발송 잠금의 해제 시각 (ADR demo_environment/00 §4)', () => {
  it('저장값 없음 → 새 값, 저장값이 더 늦음 → 저장값, 새 값이 더 늦음 → 새 값', () => {
    assert.equal(laterUnlock(null, 1000), 1000);
    assert.equal(laterUnlock(5000, 1000), 5000);
    assert.equal(laterUnlock(1000, 5000), 5000);
  });
});

describe('인증 응답 반영 (ADR demo_environment/00 §1)', () => {
  it('지금 세션의 성공만 완료가 된다', () => {
    const done = applyVerification(null, 's2', 's2', true);
    assert.equal(isVerifiedFor(done, 's2'), true);
  });
  it('옛 세션의 성공은 완료가 아니다', () => {
    const late = applyVerification(null, 's1', 's2', true);
    assert.equal(isVerifiedFor(late, 's2'), false);
  });
  it('옛 세션의 취소는 지금 완료를 지우지 않는다', () => {
    assert.equal(applyVerification('s2', 's1', 's2', false), 's2');
  });
  it('세션이 없으면 완료가 아니다', () => {
    assert.equal(isVerifiedFor(null, null), false);
  });
});

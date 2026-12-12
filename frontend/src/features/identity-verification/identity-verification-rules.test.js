// 실명 본인확인 문구·판단 규칙 테스트 (실행: node --test src/features/identity-verification/identity-verification-rules.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import {
  BEFORE_WINDOW_NOTE,
  failureAction,
  recheckUntil,
  verifiedLine,
  windowOutcome,
} from './identity-verification-rules.js';

const ID = '01937a5e8c2b7e419a7d4f1c2b3e5d6a';

describe('오류마다 할 일 (계약 08 §4.1)', () => {
  const cases = [
    ['INVALID_IDENTITY_VERIFICATION_ID', 'complete', 'restart'],
    ['IDENTITY_VERIFICATION_ATTEMPT_NOT_FOUND', 'complete', 'restart'],
    ['IDENTITY_ALREADY_VERIFIED', 'start', 'verified'],
    ['IDENTITY_VERIFICATION_ATTEMPT_EXPIRED', 'complete', 'restart'],
    ['IDENTITY_VERIFICATION_NOT_COMPLETED', 'complete', 'recheck'],
    ['IDENTITY_VERIFICATION_FAILED', 'complete', 'restart'],
    ['IDENTITY_VERIFICATION_REJECTED', 'complete', 'stop'],
    ['IDENTITY_VERIFICATION_UNAVAILABLE', 'complete', 'recheck'],
    ['ACCESS_DENIED', 'start', 'stop'],
    ['ACCESS_DENIED', 'complete', 'stop'],
    ['AUTHENTICATION_REQUIRED', 'start', 'stop'],
    ['AUTHENTICATION_REQUIRED', 'complete', 'recheck'],
  ];
  for (const [code, phase, next] of cases) {
    it(`${phase} ${code} → ${next}`, () => {
      assert.equal(failureAction({ code }, phase).next, next);
    });
  }

  it('완료에서 결과를 모르는 실패(한도, 연결, 모르는 code)는 같은 ID로 다시 확인하게 한다', () => {
    for (const code of ['TOO_MANY_REQUESTS', 'RATE_LIMIT_UNAVAILABLE', 'NETWORK_ERROR', 'INVALID_RESPONSE', 'SOMETHING_NEW']) {
      assert.equal(failureAction({ code }, 'complete').next, 'recheck', code);
      assert.equal(failureAction({ code }, 'start').next, 'stop', code);
    }
  });

  it('완료 중 로그인 시간이 지나면 다시 로그인한 뒤 [다시 확인]하라고 알린다 (계약 08 §6)', () => {
    assert.match(failureAction({ code: 'AUTHENTICATION_REQUIRED' }, 'complete').message, /다시 로그인한 뒤.*\[다시 확인\]/);
  });

  it('429는 Retry-After로 남은 시간을 알린다', () => {
    assert.equal(failureAction({ code: 'TOO_MANY_REQUESTS', retryAfterSeconds: 312 }, 'start').message, '요청이 너무 많아요. 6분 뒤에 다시 시도해 주세요.');
    assert.match(failureAction({ code: 'TOO_MANY_REQUESTS' }, 'start').message, /잠시 뒤/);
  });

  it('거절은 다시 해도 같다고 알리고 문의를 안내한다', () => {
    assert.match(failureAction({ code: 'IDENTITY_VERIFICATION_REJECTED' }, 'complete').message, /다시 해도 결과가 같으니.*문의/);
  });

  it('만료는 "시간이 지났어요"로 시작한다', () => {
    assert.match(failureAction({ code: 'IDENTITY_VERIFICATION_ATTEMPT_EXPIRED' }, 'complete').message, /^시간이 지났어요/);
  });
});

describe('창의 결과 (계약 08 §6)', () => {
  it('code가 없을 때만 완료를 부른다', () => {
    assert.deepEqual(windowOutcome({ transactionType: 'IDENTITY_VERIFICATION', identityVerificationId: ID }), { kind: 'complete', identityVerificationId: ID });
    assert.deepEqual(windowOutcome({ identityVerificationId: ID, code: 'IDENTITY_VERIFICATION_CANCELLED', message: 'x' }), { kind: 'closed' });
  });

  it('반환값에 ID가 없으면 시작 응답의 ID를 쓴다', () => {
    assert.deepEqual(windowOutcome({}, ID), { kind: 'complete', identityVerificationId: ID });
    assert.deepEqual(windowOutcome({}), { kind: 'closed' });
  });

  it('반환값이 없으면 모바일에서 페이지가 넘어가는 중이다', () => {
    assert.deepEqual(windowOutcome(undefined, ID), { kind: 'redirecting' });
  });
});

describe('문구', () => {
  it('창을 열기 전 안내는 실제 정보를 넣지 말라고 알린다 (ADR identity_verification/00)', () => {
    assert.equal(BEFORE_WINDOW_NOTE, '테스트 창입니다. 실제 이름, 생년월일, 휴대폰 번호를 넣지 마세요.');
  });

  it('마친 날짜와 다시 확인할 수 있는 시각은 한국 시간으로 보인다', () => {
    assert.equal(verifiedLine('2026-11-17T23:30:00Z'), '2026년 11월 18일에 마쳤어요');
    assert.equal(verifiedLine(null), '');
    assert.equal(recheckUntil('2026-11-17T14:18:12+09:00'), '오후 2:18까지 다시 확인할 수 있어요.');
    assert.equal(recheckUntil(null), '');
  });

  it('본인확인 화면 파일에 "인증된 아티스트"를 쓰지 않는다 (용어집, 계약 08 §6)', () => {
    const dir = fileURLToPath(new URL('.', import.meta.url));
    for (const name of ['identity-verification-rules.js', 'identity-verification-panel.jsx']) {
      assert.doesNotMatch(readFileSync(`${dir}${name}`, 'utf8').replace(/.*"인증된 아티스트"는 쓰지 않는다.*\n/g, ''), /인증된 아티스트/, name);
    }
  });
});

describe('failureAction: 서버가 바쁠 때 (NSU-261)', () => {
  it('시작에서는 안내만, 완료에서는 결과를 모르니 같은 ID로 다시 확인', () => {
    assert.equal(failureAction({ code: 'SERVER_BUSY' }, 'start').next, 'stop');
    assert.equal(failureAction({ code: 'SERVER_BUSY' }, 'complete').next, 'recheck');
    assert.match(failureAction({ code: 'SERVER_BUSY' }, 'start').message, /서버가 바빠/);
  });
});

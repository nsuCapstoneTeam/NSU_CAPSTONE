// 모바일 본인확인 창에서 돌아온 주소 테스트 (실행: node --test src/features/identity-verification/identity-return.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { RETURN_PATH, createIdentityReturn, readReturn, returnUrlOf } from './identity-return.js';

const ID = '01937a5e8c2b7e419a7d4f1c2b3e5d6a';

function fakeWindow(pathname, search = '') {
  const replaced = [];
  return {
    replaced,
    location: { pathname, search },
    history: { state: { page: 'x' }, replaceState: (...args) => replaced.push(args) },
  };
}

describe('돌아온 주소 읽기 (계약 08 §6 모바일)', () => {
  it('돌아올 주소는 프론트 경로다', () => {
    assert.equal(returnUrlOf('https://demo.example'), `https://demo.example${RETURN_PATH}`);
    assert.equal(RETURN_PATH, '/me/identity-verification/return');
  });

  it('쿼리에 code가 없으면 그 ID로 완료한다', () => {
    assert.deepEqual(readReturn(`?identityVerificationId=${ID}&transactionType=IDENTITY_VERIFICATION`), {
      kind: 'complete',
      identityVerificationId: ID,
    });
  });

  it('쿼리에 code가 있거나 ID가 없으면 서버를 부르지 않는다', () => {
    assert.deepEqual(readReturn(`?identityVerificationId=${ID}&code=FAILURE&message=x`), { kind: 'closed' });
    assert.deepEqual(readReturn(''), { kind: 'closed' });
  });
});

describe('앱이 뜰 때 한 번만 꺼내기', () => {
  it('돌아온 주소면 값을 읽고 주소를 /mypage로 바꾼다', () => {
    const win = fakeWindow(RETURN_PATH, `?identityVerificationId=${ID}`);
    const link = createIdentityReturn(win);
    assert.deepEqual(win.replaced, [[{ page: 'x' }, '', '/mypage']]);
    assert.deepEqual(link.claim(), { kind: 'complete', identityVerificationId: ID });
    assert.equal(link.claim(), null);
  });

  it('끝의 /는 무시한다', () => {
    const win = fakeWindow(`${RETURN_PATH}/`, `?identityVerificationId=${ID}`);
    assert.equal(createIdentityReturn(win).claim().kind, 'complete');
  });

  it('다른 주소면 아무것도 하지 않는다', () => {
    const win = fakeWindow('/mypage', `?identityVerificationId=${ID}`);
    assert.equal(createIdentityReturn(win).claim(), null);
    assert.deepEqual(win.replaced, []);
    assert.equal(createIdentityReturn(null).claim(), null);
  });
});

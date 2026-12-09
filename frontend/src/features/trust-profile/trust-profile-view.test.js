// 아티스트 확인 항목 화면 규칙 테스트 (실행: node --test src/features/trust-profile/trust-profile-view.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { ERROR_MESSAGES, TrustProfileApiError, verificationItemsOf } from './trust-profile-api.js';
import { DEMO_ARTISTS, demoTrustProfile, hasCopyright, trustErrorView } from './trust-profile-view.js';

describe('trustErrorView', () => {
  it('404·400·연결 실패는 ERROR_MESSAGES 문구 그대로 (이슈 AC)', () => {
    for (const code of ['ARTIST_NOT_FOUND', 'INVALID_ARTIST_ID', 'NETWORK_ERROR']) {
      assert.equal(trustErrorView(code).message, ERROR_MESSAGES[code], code);
    }
  });

  it('연결 실패·서버 오류·모르는 code는 다시 불러오기, 로그인 만료는 로그인', () => {
    assert.equal(trustErrorView('NETWORK_ERROR').action, 'retry');
    assert.equal(trustErrorView('INTERNAL_SERVER_ERROR').action, 'retry');
    assert.equal(trustErrorView('WHAT').action, 'retry');
    assert.equal(trustErrorView('WHAT').message, ERROR_MESSAGES.UNKNOWN_ERROR);
    assert.equal(trustErrorView('AUTHENTICATION_REQUIRED').action, 'login');
    assert.equal(trustErrorView('ARTIST_NOT_FOUND').action, null);
  });

  it('아티스트가 남의 ID를 열면(403) 이유를 덧붙인다', () => {
    assert.match(trustErrorView('ACCESS_DENIED').hint, /자기 확인 항목만/);
  });
});

describe('체험판 예시', () => {
  it('A는 실명 본인확인, B는 시연용 가상 등록부와 일치도, C는 항목 없음 (이름은 verificationItemsOf가 정함)', async () => {
    const [a, b, c] = await Promise.all(DEMO_ARTISTS.map((x) => demoTrustProfile(x.artistId)));
    assert.deepEqual(verificationItemsOf(a).listItems, ['실명 본인확인']);
    assert.deepEqual(verificationItemsOf(b).listItems, ['실명 본인확인', '시연용 가상 등록부와 일치']);
    assert.deepEqual(verificationItemsOf(c).listItems, []);
    assert.equal(hasCopyright(b), true);
    assert.equal(hasCopyright(a), false);
  });

  it('예시가 아닌 ID는 ARTIST_NOT_FOUND', async () => {
    await assert.rejects(demoTrustProfile('nope'), (e) => e instanceof TrustProfileApiError && e.code === 'ARTIST_NOT_FOUND');
  });
});

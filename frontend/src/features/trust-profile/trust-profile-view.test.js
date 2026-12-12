// 아티스트 확인 항목 화면 규칙 테스트 (실행: node --test src/features/trust-profile/trust-profile-view.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { ERROR_MESSAGES, TrustProfileApiError, verificationItemsOf } from './trust-profile-api.js';
import { DEMO_ARTISTS, copyrightNotes, demoTrustProfile, trustErrorView } from './trust-profile-view.js';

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
    assert.equal(copyrightNotes(b).length, 1);
    assert.deepEqual(copyrightNotes(a), []);
  });

  it('예시가 아닌 ID는 ARTIST_NOT_FOUND', async () => {
    await assert.rejects(demoTrustProfile('nope'), (e) => e instanceof TrustProfileApiError && e.code === 'ARTIST_NOT_FOUND');
  });
});

describe('copyrightNotes (등록부마다 뜻이 다름)', () => {
  const withCopyright = (...providers) => ({ verifications: [{ type: 'IDENTITY', provider: null }, ...providers.map((provider) => ({ type: 'COPYRIGHT', provider }))] });

  it('DEMO는 가상 등록부라 실제 등록·실명 일치가 아니라고 말한다', () => {
    const [note] = copyrightNotes(withCopyright('DEMO'));
    assert.match(note, /팀이 만든 예시 등록부/);
    assert.match(note, /실명 일치를 확인한 것은 아니에요/);
    assert.doesNotMatch(note, /이름과 같다는 뜻/);
  });

  it('한국저작권위원회 등록부는 실명이 저작자·권리자 이름과 같다는 뜻', () => {
    assert.match(copyrightNotes(withCopyright('COPYRIGHT_COMMISSION'))[0], /이름과 같다는 뜻/);
  });

  it('모르는 등록부는 실제 등록으로 보지 말라고 하고, 등록부마다 한 줄씩', () => {
    const notes = copyrightNotes(withCopyright('DEMO', 'NEW_ONE', 'DEMO'));
    assert.equal(notes.length, 2);
    assert.match(notes[1], /보지 말아 주세요/);
  });
});

describe('trustErrorView: 서버가 바쁠 때 (NSU-261)', () => {
  it('SERVER_BUSY는 그 문구와 다시 불러오기를 보인다', () => {
    const view = trustErrorView('SERVER_BUSY');
    assert.equal(view.message, ERROR_MESSAGES.SERVER_BUSY);
    assert.equal(view.action, 'retry');
  });
  it('표에 없는 code라도 5xx면 서버 문제 문구와 다시 불러오기', () => {
    const view = trustErrorView('SOME_NEW_CODE', 503);
    assert.equal(view.message, ERROR_MESSAGES.INTERNAL_SERVER_ERROR);
    assert.equal(view.action, 'retry');
  });
});

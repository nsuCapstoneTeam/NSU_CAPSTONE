// 곡 저작권 등록 정보 규칙 테스트 (실행: node --test src/features/music-copyright/copyright-rules.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  CERTIFICATE_MAX_BYTES,
  certificateProblem,
  copyrightErrorOf,
  findSong,
  formProblems,
  listErrorOf,
  DEMO_MATCH_SCOPE,
  MATCH_SCOPE,
  matchTitle,
  registrationNumberProblem,
  toFormData,
} from './copyright-rules.js';

const file = (name, type, size = 1000) => ({ name, type, size });

describe('registrationNumberProblem', () => {
  it('앞뒤 공백을 지우고 1~30자', () => {
    assert.equal(registrationNumberProblem('   '), '등록번호를 적어 주세요.');
    assert.equal(registrationNumberProblem(' DEMO-2026-0001 '), '');
    assert.equal(registrationNumberProblem('가'.repeat(30)), '');
    assert.match(registrationNumberProblem('가'.repeat(31)), /30자까지/);
  });
});

describe('certificateProblem', () => {
  it('PDF·JPEG·PNG, 5MiB 이하', () => {
    assert.equal(certificateProblem(null), '등록증 파일을 골라 주세요.');
    assert.equal(certificateProblem(file('a.pdf', 'application/pdf')), '');
    assert.equal(certificateProblem(file('a.JPG', 'image/jpeg')), '');
    assert.equal(certificateProblem(file('a.png', '')), '');
    assert.match(certificateProblem(file('a.gif', 'image/gif')), /PDF, JPEG, PNG/);
    assert.equal(certificateProblem(file('a.png', 'image/png', CERTIFICATE_MAX_BYTES)), '');
    assert.match(certificateProblem(file('a.png', 'image/png', CERTIFICATE_MAX_BYTES + 1)), /5MB/);
  });

  it('formProblems는 빠진 것만 모은다', () => {
    assert.equal(formProblems({ registrationNumber: '', certificate: null }).length, 2);
    assert.deepEqual(formProblems({ registrationNumber: 'A-1', certificate: file('a.pdf', 'application/pdf') }), []);
  });
});

describe('toFormData', () => {
  it('파트 이름은 registrationNumber, certificate이고 등록번호는 앞뒤 공백을 지운다', () => {
    class Fake {
      parts = [];
      append(name, value) {
        this.parts.push([name, value]);
      }
    }
    const cert = file('a.png', 'image/png');
    const body = toFormData({ registrationNumber: '  DEMO-1  ', certificate: cert }, Fake);
    assert.deepEqual(body.parts, [
      ['registrationNumber', 'DEMO-1'],
      ['certificate', cert],
    ]);
  });
});

describe('matchTitle', () => {
  it('DEMO는 시연용 가상 등록부, 모르는 값은 이름 없이', () => {
    assert.equal(matchTitle({ registrySource: 'DEMO' }), '시연용 가상 등록부와 일치');
    assert.equal(matchTitle({ registrySource: 'COPYRIGHT_COMMISSION' }), '한국저작권위원회 등록부와 일치');
    assert.equal(matchTitle({ registrySource: 'SOMETHING_NEW' }), '저작권 등록부와 일치');
    assert.equal(matchTitle({ registrySource: null }), '저작권 등록부와 일치');
  });

  it('체험판 결과는 이름을 비교했다고 말하지 않는다', () => {
    assert.match(DEMO_MATCH_SCOPE, /등록번호와 곡 제목만/);
    assert.doesNotMatch(DEMO_MATCH_SCOPE, /검증 완료/);
  });

  it('"검증 완료"라고 쓰지 않는다', () => {
    assert.doesNotMatch(MATCH_SCOPE + matchTitle({ registrySource: 'DEMO' }), /검증 완료/);
  });
});

describe('findSong', () => {
  it('목록에서 musicId로 찾고, 없거나 목록이 아니면 null', () => {
    const items = [{ musicId: 'a', title: '봄비' }];
    assert.equal(findSong(items, 'a').title, '봄비');
    assert.equal(findSong(items, 'b'), null);
    assert.equal(findSong(null, 'a'), null);
  });
});

describe('copyrightErrorOf', () => {
  it('불일치는 결과로, 본인확인 전은 본인확인 안내로', () => {
    assert.equal(copyrightErrorOf({ code: 'COPYRIGHT_REGISTRATION_MISMATCH' }).kind, 'mismatch');
    assert.equal(copyrightErrorOf({ code: 'IDENTITY_VERIFICATION_REQUIRED' }).kind, 'identity');
  });

  it('테스트 채널 이름 없음은 본인확인 안내와 구분한다', () => {
    const { kind, message } = copyrightErrorOf({ code: 'IDENTITY_NAME_UNAVAILABLE' });
    assert.equal(kind, 'stop');
    assert.match(message, /다시 해도 풀리지 않아요/);
  });

  it('429는 Retry-After 시간을 보이고, 없으면 시간 없이', () => {
    assert.match(copyrightErrorOf({ code: 'TOO_MANY_REQUESTS', retryAfterSeconds: 90 }).message, /2분 뒤/);
    assert.equal(copyrightErrorOf({ code: 'TOO_MANY_REQUESTS' }).kind, 'wait');
  });

  it('응답 없음·5xx·모르는 code는 자동으로 다시 보내지 않고 다시 내라고 안내한다', () => {
    for (const code of ['NETWORK_ERROR', 'INTERNAL_SERVER_ERROR', 'COPYRIGHT_REGISTRY_UNAVAILABLE', 'COPYRIGHT_REGISTRATION_BUSY', 'WHAT']) {
      const { kind, message } = copyrightErrorOf({ code });
      assert.equal(kind, 'retry', code);
      assert.match(message, /다시 내 주세요/, code);
    }
  });

  it('시연 서버 쓰기 차단, 이미 쓴 등록번호, 등록증 형식·크기', () => {
    assert.match(copyrightErrorOf({ code: 'DEMO_WRITE_NOT_ALLOWED' }).message, /팀 계정만/);
    assert.match(copyrightErrorOf({ code: 'COPYRIGHT_REGISTRATION_ALREADY_USED' }).message, /곡 하나에만/);
    assert.match(copyrightErrorOf({ code: 'UNSUPPORTED_CERTIFICATE_FORMAT' }).message, /PDF, JPEG, PNG/);
    assert.match(copyrightErrorOf({ code: 'CERTIFICATE_TOO_LARGE' }).message, /5MB/);
  });

  it('문구에 대시와 "검증 완료"가 없다 (DESIGN.md)', () => {
    for (const code of ['COPYRIGHT_REGISTRATION_MISMATCH', 'IDENTITY_NAME_UNAVAILABLE', 'NETWORK_ERROR', 'VALIDATION_ERROR']) {
      assert.doesNotMatch(copyrightErrorOf({ code }).message, /[–—]|검증 완료/);
    }
  });
});

describe('listErrorOf', () => {
  it('목록을 못 읽어도 낼 수 있다고 알린다', () => {
    assert.match(listErrorOf({ code: 'NETWORK_ERROR' }), /등록 정보는 낼 수 있어요/);
  });
});

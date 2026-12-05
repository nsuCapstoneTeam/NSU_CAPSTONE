// 가입 약관 상수 테스트 (실행: node --test src/features/auth/signup-terms.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { REQUIRED_TERM_VERSIONS, SIGNUP_TERMS, TERM_PLACEHOLDERS } from './signup-terms.js';

// 약관 id → { 버전 → 짧은 이름·체크박스 문구·본문을 이어 붙인 값의 SHA-256 } (ADR demo_environment/00 §3)
// 문구를 바꾸면 이 테스트가 실패합니다. 그 약관의 버전을 올리고 새 버전 줄을 더하세요. 이미 있는 줄은 고치지 않습니다.
const TERM_HASHES = {
  service: { v1: '4928f18b6f18f441305e14cc904cad2d938b8bfef67e57eb4a4abc950de136e0' },
  privacy: { v1: '8e7141677fbbd8a2685436f65830d247ea31d5cc9ae096de9fdedfba16c99010' },
  'demo-notice': { v1: '40c16c11f3710c79e2dea6c78fb1e26f439e38dabc4cc6f396168f1c4fbd5835' },
  'overseas-transfer': { v1: '338890ad171096d8206fb712635bfffdd1e9f9551c0e9da4c0cbc913f9135702' },
};

const hashOf = ({ name, label, body }) =>
  createHash('sha256').update([name, label, JSON.stringify(body)].join('\u0000')).digest('hex');

describe('필수 약관 상수', () => {
  it('필수 약관은 계약 §1.1의 4종이다', () => {
    assert.deepEqual(
      SIGNUP_TERMS.map((t) => t.id),
      ['service', 'privacy', 'demo-notice', 'overseas-transfer'],
    );
  });

  it('지금 버전의 문구 해시가 표와 같다 (문구를 바꾸면 버전을 올린다)', () => {
    for (const term of SIGNUP_TERMS) {
      assert.equal(hashOf(term), TERM_HASHES[term.id]?.[term.version], `${term.id} ${term.version}`);
    }
  });

  it('짧은 이름, 체크박스 문구, 본문 중 어느 것을 한 글자 바꿔도 해시가 달라진다', () => {
    const [term] = SIGNUP_TERMS;
    const base = hashOf(term);
    assert.notEqual(hashOf({ ...term, name: `${term.name}.` }), base);
    assert.notEqual(hashOf({ ...term, label: `${term.label}.` }), base);
    assert.notEqual(hashOf({ ...term, body: [...term.body, { type: 'p', text: '.' }] }), base);
  });

  it('세션 생성에 보낼 동의 목록은 약관의 id·버전 그대로다', () => {
    assert.deepEqual(
      REQUIRED_TERM_VERSIONS,
      SIGNUP_TERMS.map(({ id, version }) => ({ id, version })),
    );
  });

  it('본문의 <…> 자리표시자는 모두 정해 둔 목록 안에 있다', () => {
    const text = JSON.stringify(SIGNUP_TERMS);
    for (const found of text.match(/<[^<>]+>/g) ?? []) {
      assert.ok(TERM_PLACEHOLDERS.includes(found), found);
    }
  });
});

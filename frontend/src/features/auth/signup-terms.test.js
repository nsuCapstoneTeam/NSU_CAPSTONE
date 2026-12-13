// 가입 약관 상수 테스트 (실행: node --test src/features/auth/signup-terms.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { REQUIRED_TERM_VERSIONS, SIGNUP_TERMS, TERM_PLACEHOLDERS, privacySections } from './signup-terms.js';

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

describe('개인정보 처리방침 (ADR demo_environment/00 부록 B, NSU-212)', () => {
  const text = (sections) => JSON.stringify(sections);

  it('11개 절이고, 2·5·6번은 가입 약관의 표·위탁 문장을 그대로 쓴다', () => {
    const sections = privacySections();
    assert.equal(sections.length, 11);
    const privacy = SIGNUP_TERMS.find((t) => t.id === 'privacy');
    const overseas = SIGNUP_TERMS.find((t) => t.id === 'overseas-transfer');
    assert.deepEqual(sections[1].body[0], privacy.body.find((b) => b.type === 'table'));
    assert.match(sections[4].body[0].text, /^<SMS 업체 법인명>\(CoolSMS/);
    assert.deepEqual(sections[5].body[0], overseas.body.find((b) => b.type === 'table'));
  });

  it('재생(NSU-87)이 배포에 없으면 재생 주소 발급 기록 행과 원본 재생 주소 문장을 뺀다', () => {
    assert.ok(!text(privacySections(false)).includes('재생 주소'));
    assert.ok(text(privacySections(true)).includes('재생 주소 발급 기록'));
    assert.ok(text(privacySections(true)).includes('원본 재생 주소는'));
  });

  it('재생 주소 발급 기록은 AI 추천을 켠 아티스트 표가 아니라 들은 행사 관계자 표에 있다 (부록 B 2번)', () => {
    const adr = readFileSync(
      new URL('../../../../docs/adr/demo_environment/00_demo_signup_screen_and_notices.md', import.meta.url),
      'utf8',
    );
    const cells = (line) => line.split('|').map((cell) => cell.trim()).filter(Boolean);
    const lines = adr.split('\n');
    const headAt = lines.findIndex((l) => l.includes('| 추천 곡을 들은 행사 관계자 회원의 항목 |'));
    assert.ok(headAt > 0);
    const adrHead = cells(lines[headAt]);
    const adrRow = cells(lines[headAt + 2]);

    const tables = (playback) => privacySections(playback)[1].body.filter((b) => b.type === 'table');
    const ai = tables(true).find((t) => t.head[0] === 'AI 추천을 켠 아티스트의 항목');
    assert.ok(ai.rows.every(([item]) => !item.includes('재생')));
    const listened = tables(true).filter((t) => t.head[0] === adrHead[0]);
    assert.equal(listened.length, 1);
    assert.deepEqual(listened[0].head, adrHead);
    assert.deepEqual(listened[0].rows, [adrRow]);
    assert.ok(!('playback' in listened[0]));
    assert.ok(!tables(false).some((t) => t.head[0] === adrHead[0]));
  });

  it('9번 브라우저 저장 표의 행이 ADR 부록 B와 같다 (서버 모드의 행사는 서버에 저장하므로 빠짐, PR #358)', () => {
    const adr = readFileSync(
      new URL('../../../../docs/adr/demo_environment/00_demo_signup_screen_and_notices.md', import.meta.url),
      'utf8',
    );
    const line = adr.split('\n').find((l) => l.includes('아직 서버에 연결하지 않은 화면('));
    const [item, keep] = line.split('|').map((cell) => cell.trim()).filter(Boolean);
    const rows = privacySections()
      .flatMap((section) => section.body)
      .filter((block) => block.type === 'table')
      .flatMap((table) => table.rows);
    assert.ok(rows.some(([a, b]) => a === item && b === keep), item);
    assert.ok(!item.includes('행사'));
  });

  it('처리방침의 <…> 자리표시자도 정해 둔 목록 안에 있다', () => {
    for (const found of text(privacySections(true)).match(/<[^<>]+>/g) ?? []) {
      assert.ok(TERM_PLACEHOLDERS.includes(found), found);
    }
  });
});

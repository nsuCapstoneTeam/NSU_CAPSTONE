// AI 분석 동의 문구 테스트 (실행: node --test src/features/ai-recommendation/ai-analysis-consent.test.js)
// 화면 문구가 ADR 부록 A(v1)와 같고, 문구를 바꾸면 버전도 바꾸게 한다 (계약 13 §2, ADR 결정 8·10)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import {
  CONSENT_CHECKBOX,
  CONSENT_INTRO,
  CONSENT_NOTES,
  CONSENT_ROWS,
  CONSENT_VERSION,
} from './ai-analysis-consent.js';

const adr = readFileSync(
  new URL('../../../../docs/adr/ai_recommendation_optin/00_ai_recommendation_optin_and_consent.md', import.meta.url),
  'utf8',
);
const appendixA = adr.split('## 부록 A.')[1].split('## 부록 B.')[0];

describe('AI 분석 동의 문구', () => {
  it('버전은 서버 설정과 같은 v1이고 ADR 부록 A 제목의 버전과 같다', () => {
    assert.equal(CONSENT_VERSION, 'v1');
    assert.match(appendixA.split('\n')[0], new RegExp(`ID \`ai-analysis\`, ${CONSENT_VERSION},`));
  });

  it('체크박스, 머리말, 표, 아래 두 줄이 ADR 부록 A와 같다', () => {
    assert.ok(appendixA.includes(`체크박스: **[필수] ${CONSENT_CHECKBOX}**`));
    assert.ok(appendixA.includes(CONSENT_INTRO));
    for (const [term, body] of CONSENT_ROWS) assert.ok(appendixA.includes(`| ${term} | ${body} |`), term);
    const adrRows = appendixA.split('\n').filter((line) => line.startsWith('| ') && !line.startsWith('| 항목'));
    assert.equal(CONSENT_ROWS.length, adrRows.length);
    for (const note of CONSENT_NOTES) assert.ok(appendixA.includes(`- ${note}`), note);
  });

  // 문구를 한 글자라도 바꾸면 실패한다. 바꿀 때는 CONSENT_VERSION과 서버 설정(ai-recommendation.consent-term)을 함께 올리고 이 값을 고친다
  it('문구가 v1 그대로다 (해시)', () => {
    const text = JSON.stringify([CONSENT_VERSION, CONSENT_CHECKBOX, CONSENT_INTRO, CONSENT_ROWS, CONSENT_NOTES]);
    assert.equal(
      createHash('sha256').update(text).digest('hex'),
      'd6280f6f15cdbd9b7643f58165c491b51bd0a8e82371b2ff982ef68a68f64e6d',
    );
  });
});

// 추천 곡 카드 규칙 테스트 (실행: node --test src/features/matching/recommendation-card.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  CONDITION_NAMES,
  availabilityNote,
  cardTags,
  conditionNames,
  orderedReasons,
  similarityText,
  trustSummary,
} from './recommendation-card.js';

describe('추천 이유 (계약 02 §2.4)', () => {
  it('음악 유사도 → 템포 → 리듬 → 필수 조건 순서이고, 모르는 항목은 맨 뒤', () => {
    const reasons = orderedReasons([
      { item: 'ELIGIBILITY', text: 'e' },
      { item: 'NEW_ITEM', text: 'n' },
      { item: 'TEMPO', text: 't' },
      { item: 'MUSIC_SIMILARITY', text: 'm' },
    ]);
    assert.deepEqual(
      reasons.map((r) => [r.item, r.name]),
      [
        ['MUSIC_SIMILARITY', '음악 유사도'],
        ['TEMPO', '템포'],
        ['ELIGIBILITY', '필수 조건'],
        ['NEW_ITEM', '추천 이유'],
      ],
    );
  });
  it('문장이 비었거나 없는 이유는 뺀다', () => {
    assert.deepEqual(orderedReasons([{ item: 'TEMPO', text: '' }, null, { item: 'RHYTHM' }]), []);
  });
});

describe('통과한 필수 조건 (계약 02 §2.3)', () => {
  it('즉시 추천의 두 조건을 계약 순서대로 보인다', () => {
    assert.deepEqual(conditionNames(['COPYRIGHT_SATISFIED', 'ACCOUNT_ACTIVE']), ['활동 중인 계정', '곡 권리 조건 충족']);
  });
  it('계약 §2.3의 조건 값 6개 모두 이름이 있고, 모르는 값은 보이지 않는다', () => {
    assert.deepEqual(
      CONDITION_NAMES.map(([code]) => code),
      [
        'ACCOUNT_ACTIVE',
        'COPYRIGHT_SATISFIED',
        'SCHEDULE_AVAILABLE',
        'REGION_REACHABLE',
        'BUDGET_WITHIN_RANGE',
        'PERFORMANCE_TYPE_MATCHED',
      ],
    );
    assert.deepEqual(conditionNames(['NEW_CONDITION']), []);
  });
  it('용어집이 피하라는 표현을 쓰지 않는다', () => {
    for (const [, name] of CONDITION_NAMES) {
      for (const word of ['인증 완료', '인증된', '권리 인증', '저작권 검증']) assert.ok(!name.includes(word), name);
    }
  });
});

describe('음악 유사도 (계약 02 §2.4)', () => {
  it('% 없이 정수로 보인다', () => {
    assert.equal(similarityText(86), '86');
    assert.equal(similarityText(85.6), '86');
    assert.equal(similarityText(null), null);
  });
});

describe('availability', () => {
  it('AVAILABLE은 안내가 없고, 음원 변경과 모르는 값은 안내한다', () => {
    assert.equal(availabilityNote('AVAILABLE'), null);
    assert.match(availabilityNote('MUSIC_REVISED'), /다른 음원/);
    assert.equal(availabilityNote('SOMETHING_NEW'), '지금은 섭외할 수 없는 곡이에요.');
  });
});

describe('신뢰 정보 요약 (계약 01 §4)', () => {
  it('관측이 적으면(LOW) 이행률 숫자를 보이지 않는다', () => {
    const summary = trustSummary({
      reliability: { confidenceLevel: 'LOW', observationCount: 2, ratePercent: null },
      activityFreshness: { lastPerformedMonth: null, completedCountLast12Months: 0 },
      riskSignals: [],
    });
    assert.equal(summary.reliability, '공연 기록이 적어 이행률을 아직 내지 않았어요 (관측 2건)');
    assert.equal(summary.activity, '이 서비스로 한 공연 기록이 아직 없어요');
    assert.deepEqual(summary.risks, []);
  });
  it('MEDIUM 이상이면 아티스트 귀책 기준 이행률과 최근 활동을 보인다', () => {
    const summary = trustSummary({
      reliability: { confidenceLevel: 'MEDIUM', observationCount: 7, ratePercent: 85 },
      activityFreshness: { lastPerformedMonth: '2026-09', completedCountLast12Months: 4 },
      riskSignals: [{ type: 'RECENT_NO_SHOW', count: 1, windowObservationCount: 7 }, { type: 'NEW_SIGNAL', count: 2 }],
    });
    assert.equal(summary.reliability, '아티스트 귀책 기준 이행률 85% (관측 7건)');
    assert.equal(summary.activity, '최근 12개월 공연 4회, 마지막 공연 2026년 9월');
    assert.deepEqual(summary.risks, ['최근 노쇼: 최근 관측 7건 중 1건', '주의할 기록: 2건']);
  });
  it('Trust Profile이 없어도 깨지지 않는다', () => {
    assert.equal(typeof trustSummary(undefined).reliability, 'string');
  });
});

describe('접힌 카드의 짧은 태그', () => {
  it('응답에 있는 신뢰 정보만 태그로 보인다', () => {
    const tags = cardTags({
      trustProfile: {
        reliability: { confidenceLevel: 'HIGH', observationCount: 12, ratePercent: 92 },
        activityFreshness: { lastPerformedMonth: '2026-10', completedCountLast12Months: 4 },
        riskSignals: [{ type: 'RECENT_NO_SHOW', count: 1 }],
      },
    });
    assert.deepEqual(tags, [
      { text: '아티스트 귀책 기준 이행률 92%', tone: 'plain' },
      { text: '최근 공연 2026년 10월', tone: 'plain' },
      { text: '주의할 기록 1건', tone: 'risk' },
    ]);
  });
  it('관측이 적으면 이행률 숫자 대신 "공연 기록 적음", 공연이 없으면 최근 공연 태그가 없다', () => {
    const tags = cardTags({
      trustProfile: {
        reliability: { confidenceLevel: 'LOW', observationCount: 1, ratePercent: null },
        activityFreshness: { lastPerformedMonth: null, completedCountLast12Months: 0 },
        riskSignals: [],
      },
    });
    assert.deepEqual(tags, [{ text: '공연 기록 적음', tone: 'plain' }]);
  });
  it('곡의 장르·빠르기처럼 응답에 없는 값은 만들지 않는다', () => {
    assert.deepEqual(cardTags({ music: { title: 'x' } }), []);
  });
});

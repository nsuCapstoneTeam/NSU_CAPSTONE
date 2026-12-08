// AI 추천 스위치 규칙 테스트 (실행: node --test src/features/ai-recommendation/ai-recommendation-rules.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  REASON_MESSAGES,
  createResponseOrder,
  UNKNOWN_REASON_MESSAGE,
  followUpAfterFailure,
  formatConsentDate,
  reasonMessages,
} from './ai-recommendation-rules.js';

const on = (reasons, isRecommendationEnabled = reasons.length === 0) => ({
  isTurnedOn: true,
  isRecommendationEnabled,
  notRecommendableReasons: reasons,
});

describe('켜져 있는데 추천되지 않는 이유 안내 (계약 13 §3)', () => {
  it('아는 이유는 이유별 문구를 순서대로 보인다', () => {
    assert.deepEqual(reasonMessages(on(['ACCOUNT_NOT_ACTIVE', 'NO_RECOMMENDABLE_MUSIC'])), [
      REASON_MESSAGES.ACCOUNT_NOT_ACTIVE,
      REASON_MESSAGES.NO_RECOMMENDABLE_MUSIC,
    ]);
  });
  it('모르는 이유는 일반 문구 한 줄로 보인다', () => {
    assert.deepEqual(reasonMessages(on(['NEW_REASON', 'OTHER', 'NO_RECOMMENDABLE_MUSIC'])), [
      REASON_MESSAGES.NO_RECOMMENDABLE_MUSIC,
      UNKNOWN_REASON_MESSAGE,
    ]);
    assert.deepEqual(reasonMessages(on(['constructor'])), [UNKNOWN_REASON_MESSAGE]);
  });
  it('켜져 있는데 이유가 비어 있어도 추천되지 않으면 일반 문구를 보인다', () => {
    assert.deepEqual(reasonMessages(on([], false)), [UNKNOWN_REASON_MESSAGE]);
  });
  it('추천되고 있거나 꺼져 있으면 이유 목록을 보이지 않는다', () => {
    assert.deepEqual(reasonMessages(on([])), []);
    assert.deepEqual(
      reasonMessages({ isTurnedOn: false, isRecommendationEnabled: false, notRecommendableReasons: ['NOT_TURNED_ON'] }),
      [],
    );
    assert.deepEqual(reasonMessages(null), []);
  });
});

describe('실패한 뒤 할 일 (계약 13 §1·§9)', () => {
  it('응답을 받지 못하면 다시 보내지 않고 상태를 다시 읽는다', () => {
    assert.equal(followUpAfterFailure('NETWORK_ERROR'), 'reload');
  });
  it('409(다른 곳에서 바뀜)는 상태를 다시 읽는다', () => {
    assert.equal(followUpAfterFailure('AI_RECOMMENDATION_STATE_CHANGED'), 'reload');
  });
  it('문구 버전, 잠금 대기, 요청 한도, 권한 오류는 안내만 한다', () => {
    for (const code of [
      'REQUIRED_TERMS_NOT_AGREED',
      'AI_RECOMMENDATION_BUSY',
      'TOO_MANY_REQUESTS',
      'ACCESS_DENIED',
      'DEMO_WRITE_NOT_ALLOWED',
    ]) {
      assert.equal(followUpAfterFailure(code), 'none', code);
    }
  });
});

describe('동의 날짜', () => {
  it('한국 시간 날짜로 보인다', () => {
    assert.equal(formatConsentDate('2026-12-10T10:02:03+09:00'), '2026년 12월 10일');
    assert.equal(formatConsentDate('2026-12-09T15:30:00Z'), '2026년 12월 10일');
  });
  it('날짜가 아니면 빈 글자', () => {
    assert.equal(formatConsentDate(undefined), '');
    assert.equal(formatConsentDate('abc'), '');
  });
});

describe('응답 순서 지키기', () => {
  it('화면을 열 때 보낸 GET이 켜기 성공보다 늦게 오면 버린다', () => {
    const order = createResponseOrder();
    const firstGet = order.start();
    const turnOn = order.start();
    assert.equal(order.accept(turnOn), true);
    assert.equal(order.accept(firstGet), false);
  });
  it('순서대로 오면 모두 반영한다', () => {
    const order = createResponseOrder();
    const a = order.start();
    assert.equal(order.accept(a), true);
    const b = order.start();
    assert.equal(order.accept(b), true);
  });
  it('켜기보다 먼저 온 앞 GET은 반영하고, 그 뒤 켜기 결과가 덮는다', () => {
    const order = createResponseOrder();
    const firstGet = order.start();
    const turnOn = order.start();
    assert.equal(order.accept(firstGet), true);
    assert.equal(order.accept(turnOn), true);
  });
});

describe('켜기·끄기 중 사용자의 다시 읽기', () => {
  it('변경이 진행 중이면 다시 읽기를 받지 않고, 끝나면 받는다', () => {
    const order = createResponseOrder();
    assert.equal(order.canUserReload(), true);
    order.beginChange();
    assert.equal(order.canUserReload(), false);
    order.endChange();
    assert.equal(order.canUserReload(), true);
  });

  it('리뷰 지적 순서: 켜기 중 다시 읽기를 막으면 켜기 결과가 버려지지 않는다', () => {
    const order = createResponseOrder();
    const turnOn = order.beginChange();
    // 사용자가 [다시 불러오기]를 눌러도 GET을 시작하지 않는다
    const userGet = order.canUserReload() ? order.start() : null;
    assert.equal(userGet, null);
    assert.equal(order.accept(turnOn), true);
    order.endChange();
  });

  it('막지 않으면 생기는 일(참고): 켜기보다 늦게 시작한 GET이 먼저 반영되면 켜기 결과가 버려진다', () => {
    const order = createResponseOrder();
    const turnOn = order.beginChange();
    const lateGet = order.start();
    assert.equal(order.accept(lateGet), true);
    assert.equal(order.accept(turnOn), false);
  });
});

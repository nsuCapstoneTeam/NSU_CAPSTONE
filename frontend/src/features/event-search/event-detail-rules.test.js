// 행사 상세 문구·판단 규칙 테스트 (실행: node --test src/features/event-search/event-detail-rules.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { DETAIL_ERRORS, detailErrorOf, detailNotes, detailTags, musicConditionsText, siteInfoRows, timeRangeText } from './event-detail-rules.js';

describe('불러오기 실패 안내 (행사 API §4·§9)', () => {
  it('404와 400은 같은 "행사를 찾을 수 없어요"이고 비공개인지 말하지 않는다', () => {
    assert.deepEqual(detailErrorOf('EVENT_NOT_FOUND'), detailErrorOf('INVALID_EVENT_ID'));
    assert.equal(detailErrorOf('EVENT_NOT_FOUND').title, '행사를 찾을 수 없어요.');
    assert.doesNotMatch(JSON.stringify(detailErrorOf('EVENT_NOT_FOUND')), /비공개|본인확인|권한/);
  });

  it('401은 다시 로그인, 그 밖의 실패는 다시 불러오기', () => {
    assert.equal(DETAIL_ERRORS.AUTHENTICATION_REQUIRED.action, 'login');
    for (const code of ['NETWORK_ERROR', 'INTERNAL_SERVER_ERROR', 'UNKNOWN_ERROR', 'SOMETHING_NEW']) {
      assert.equal(detailErrorOf(code).action, 'retry', code);
    }
  });
});

describe('음악 조건 (행사 API §3.3·§3.5)', () => {
  it('고른 것만 분위기·템포·보컬 순서로 보인다', () => {
    assert.equal(musicConditionsText({ mood: 'CALM', tempo: null, vocal: 'INSTRUMENTAL' }), '차분한, 연주곡');
    assert.equal(musicConditionsText({ mood: 'GRAND', tempo: 'SLOW', vocal: 'FEMALE_VOCALS' }), '웅장한, 느림, 여성 보컬');
    assert.equal(musicConditionsText({ mood: null, tempo: null, vocal: null }), '');
  });

  it('모르는 코드는 코드 그대로 보인다', () => {
    assert.equal(musicConditionsText({ mood: 'DREAMY' }), 'DREAMY');
  });
});

describe('꼬리표와 안내', () => {
  const base = { eventType: '결혼식', visibility: 'PUBLIC', status: 'OPEN' };

  it('공개·진행 중 행사는 행사 종류만', () => {
    assert.deepEqual(detailTags(base).map((t) => t.text), ['결혼식']);
    assert.deepEqual(detailNotes(base), []);
  });

  it('비공개와 취소를 꼬리표와 안내로 알린다', () => {
    const event = { ...base, visibility: 'PRIVATE', status: 'CANCELLED' };
    assert.deepEqual(detailTags(event).map((t) => t.text), ['결혼식', '비공개 행사', '취소된 행사']);
    assert.equal(detailNotes(event).length, 2);
  });

  it('모르는 status는 꼬리표를 만들지 않는다 (행사 API §3.6)', () => {
    assert.deepEqual(detailTags({ ...base, status: 'POSTPONED' }).map((t) => t.text), ['결혼식']);
  });
});

describe('현장 정보 (행사 API §3.4, Codex 리뷰)', () => {
  it('적은 글 칸, 제공, 제공 안 함을 내 행사 카드와 같은 이름·순서로 보인다', () => {
    const details = {
      rehearsal: '공연 2시간 전 30분',
      stageSize: '  ',
      microphones: '무선 2개',
      instruments: null,
      isPaProvided: true,
      isWaitingRoomProvided: false,
      isMealProvided: true,
      isTransportationFeeProvided: null,
      isAccommodationProvided: false,
    };
    assert.deepEqual(siteInfoRows(details), [
      ['리허설 시간', '공연 2시간 전 30분'],
      ['마이크', '무선 2개'],
      ['제공', 'PA (음향 장비), 식사'],
      ['제공 안 함', '대기실, 숙박'],
    ]);
  });

  it('아무것도 적지 않았으면 빈 목록이다', () => {
    assert.deepEqual(siteInfoRows({}), []);
    assert.deepEqual(siteInfoRows(undefined), []);
  });
});

describe('비워 둘 시간 (행사 API §3.2, CodeRabbit 리뷰)', () => {
  it('같은 날 끝나면 시각만', () => {
    assert.equal(timeRangeText({ date: '2026-12-18', endDate: '2026-12-18', startTime: '18:00', endTime: '20:00' }), '12월 18일 (금) 18:00~20:00');
  });

  it('다음 날 끝나면 "다음 날"을 붙인다. 24시간짜리(시작과 끝 시각이 같음)도 endDate로 안다', () => {
    assert.equal(timeRangeText({ date: '2026-12-18', endDate: '2026-12-19', startTime: '22:00', endTime: '01:00' }), '12월 18일 (금) 22:00~다음 날 01:00');
    assert.equal(timeRangeText({ date: '2026-12-18', endDate: '2026-12-19', startTime: '18:00', endTime: '18:00' }), '12월 18일 (금) 18:00~다음 날 18:00');
  });

  it('endDate가 없는 체험 행사는 끝 시각이 시작보다 이르면 다음 날', () => {
    assert.equal(timeRangeText({ date: '2026-12-18', startTime: '23:00', endTime: '01:00' }), '12월 18일 (금) 23:00~다음 날 01:00');
    assert.equal(timeRangeText({ date: '2026-12-18', startTime: '14:00', endTime: '15:00' }), '12월 18일 (금) 14:00~15:00');
  });
});

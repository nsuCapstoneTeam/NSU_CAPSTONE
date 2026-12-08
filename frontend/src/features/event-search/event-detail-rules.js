// 행사 상세 화면의 문구와 판단 규칙 (NSU-197, 행사 API docs/api/03_events.md §3.5·§4·§9)
// 화면 없이 값만 다루는 순수 함수 (실행 테스트: node --test src/features/event-search/event-detail-rules.test.js)
import { choiceLabel } from '../matching/music-conditions.js';
import { dayTitle } from '../my-page/availability.js';
import { DETAIL_FLAGS, DETAIL_TEXTS, endsNextDay } from '../my-page/organizer-events.js';

// 불러오기 실패 → 화면 안내 { title, body, action }
//   action: 'login'(다시 로그인) · 'retry'(다시 불러오기) · null
// 404와 400은 같은 문구다. 볼 수 없는 비공개 행사인지, 없는 행사인지 나눠 말하지 않는다 (행사 API §4)
const NOT_FOUND = {
  title: '행사를 찾을 수 없어요.',
  body: '주소가 맞는지 확인해 주세요.',
  action: null,
};
const RETRY = {
  title: '행사를 불러오지 못했어요.',
  body: '잠시 뒤 다시 불러와 주세요.',
  action: 'retry',
};
export const DETAIL_ERRORS = {
  EVENT_NOT_FOUND: NOT_FOUND,
  INVALID_EVENT_ID: NOT_FOUND,
  AUTHENTICATION_REQUIRED: {
    title: '로그인 시간이 지났어요.',
    body: '다시 로그인하면 이 행사로 돌아와요.',
    action: 'login',
  },
};

export const detailErrorOf = (code) => DETAIL_ERRORS[code] ?? RETRY;

// 고른 음악 조건 이름 "차분한, 연주곡". 고르지 않았으면 ''. 모르는 코드는 코드 그대로
export function musicConditionsText(event) {
  return [
    ['mood', event?.mood],
    ['tempo', event?.tempo],
    ['vocal', event?.vocal],
  ]
    .filter(([, code]) => code)
    .map(([key, code]) => choiceLabel(key, code) ?? code)
    .join(', ');
}

// 제목 위 꼬리표: 행사 종류, 비공개 행사, 취소된 행사
// status는 값이 늘 수 있어(행사 API §3.6) 아는 값만 꼬리표로 만든다
export function detailTags(event) {
  return [
    { text: event.eventType, tone: '' },
    ...(event.visibility === 'PRIVATE' ? [{ text: '비공개 행사', tone: 'subtle' }] : []),
    ...(event.status === 'CANCELLED' ? [{ text: '취소된 행사', tone: 'subtle' }] : []),
  ].filter((tag) => tag.text);
}

// 취소·비공개 안내 (제목 아래)
export function detailNotes(event) {
  return [
    ...(event.status === 'CANCELLED' ? ['행사 관계자가 취소한 행사예요. 지원할 수 없어요.'] : []),
    ...(event.visibility === 'PRIVATE'
      ? ['비공개 행사예요. 실명 본인확인을 마친 아티스트 중 일정, 지역, 예산, 장르, 공연 형태가 맞는 아티스트에게만 보여요.']
      : []),
  ];
}

// 현장 정보 (행사 API §3.4 details): 적은 글 칸, 제공, 제공 안 함 순서의 [이름, 값] 줄
// 빈 글과 미정(null) 제공 여부는 빼고, 기타 조건(otherConditions → notes)은 특이사항 칸에서 따로 보인다.
// 마이페이지 '내 행사' 카드와 같은 이름·순서를 쓴다
export function siteInfoRows(details = {}) {
  const texts = DETAIL_TEXTS.filter(([id]) => String(details?.[id] ?? '').trim()).map(([id, label]) => [
    label,
    String(details[id]).trim(),
  ]);
  const pick = (value) => DETAIL_FLAGS.filter(([id]) => details?.[id] === value).map(([, label]) => label);
  const yes = pick(true);
  const no = pick(false);
  return [...texts, ...(yes.length ? [['제공', yes.join(', ')]] : []), ...(no.length ? [['제공 안 함', no.join(', ')]] : [])];
}

// 비워 둘 시간 "12월 18일 (금) 18:00~20:00". 다음 날 끝나면 "18:00~다음 날 18:00" (행사 API §3.2, 마이페이지 '내 행사' 카드와 같은 표현)
// 서버 행사는 endDate로, endDate가 없는 체험 행사는 시각으로 판단한다 (끝이 시작보다 이르면 다음 날)
export function timeRangeText(event) {
  const overnight = event.endDate ? event.endDate !== event.date : endsNextDay(event.startTime, event.endTime);
  return `${dayTitle(event.date)} ${event.startTime}~${overnight ? '다음 날 ' : ''}${event.endTime}`;
}

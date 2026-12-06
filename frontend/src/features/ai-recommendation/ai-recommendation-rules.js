// AI 추천 스위치 화면 규칙 (계약 docs/api/13_ai_recommendation_settings.md §3·§9, NSU-215)
// 화면 문구와 "실패한 뒤 무엇을 할지"를 여기 모아 두고 테스트한다. 요청은 ai-recommendation-api.js에 있다.

// 끄기 확인 문구 (Slack #dev 12-03 김동엽 요청)
export const TURN_OFF_CONFIRM = '끄면 바로 새 추천과 이미 만든 추천 목록에서 빠집니다.';

// notRecommendableReasons 값 → 안내 (계약 13 §3. v1 안에서 값이 늘 수 있다)
export const REASON_MESSAGES = {
  NOT_TURNED_ON: 'AI 추천이 꺼져 있어요.',
  ACCOUNT_NOT_ACTIVE: '계정이 정지되어 추천되지 않아요.',
  NO_RECOMMENDABLE_MUSIC: '추천에 쓸 수 있는 곡이 아직 없어요. 곡을 올려 주세요.',
};
export const UNKNOWN_REASON_MESSAGE = '지금은 추천되지 않아요. 잠시 뒤 다시 확인해 주세요.';

// 켜져 있을 때 보여 줄 안내 목록. 켜져 있으므로 NOT_TURNED_ON은 빼고, 모르는 값은 일반 문구 한 줄로 모은다
export function reasonMessages(status) {
  if (!status?.isTurnedOn || status.isRecommendationEnabled) return [];
  const reasons = (status.notRecommendableReasons ?? []).filter((reason) => reason !== 'NOT_TURNED_ON');
  const known = reasons.filter((reason) => Object.hasOwn(REASON_MESSAGES, reason)).map((r) => REASON_MESSAGES[r]);
  const hasUnknown = reasons.some((reason) => !Object.hasOwn(REASON_MESSAGES, reason));
  // 켜져 있는데 이유가 비어 있는 응답도 추천되지 않는 것이므로 일반 문구를 보인다
  return hasUnknown || known.length === 0 ? [...known, UNKNOWN_REASON_MESSAGE] : known;
}

// 실패한 뒤 할 일: 'reload'면 GET으로 지금 상태를 다시 읽어 보여 준다 (계약 13 §1·§9)
// - 응답을 받지 못한 끄기는 다시 보내지 않는다. 그사이 다른 탭에서 켠 새 동의까지 끌 수 있기 때문이다
// - 응답을 받지 못한 켜기도 실제로 반영됐는지 모르므로 상태를 다시 읽는다
// - 409는 다른 탭·기기에서 상태가 바뀐 것이다. 다시 읽고, 켜려면 다시 누르게 한다
export function followUpAfterFailure(code) {
  return code === 'NETWORK_ERROR' || code === 'AI_RECOMMENDATION_STATE_CHANGED' ? 'reload' : 'none';
}

// 동의 시각 → "2026년 12월 10일" (한국 시간 기준)
export function formatConsentDate(isoText) {
  const date = new Date(isoText);
  if (Number.isNaN(date.getTime())) return '';
  const parts = Object.fromEntries(
    new Intl.DateTimeFormat('en-US', { timeZone: 'Asia/Seoul', year: 'numeric', month: 'numeric', day: 'numeric' })
      .formatToParts(date)
      .map(({ type, value }) => [type, value]),
  );
  return `${parts.year}년 ${parts.month}월 ${parts.day}일`;
}

// 응답 순서 지키기: 요청마다 시작할 때 번호를 받고, 응답을 화면에 반영하기 전에 accept로 묻는다.
// 더 나중에 시작한 요청의 응답을 이미 보였으면, 늦게 도착한 앞 요청의 응답(성공·실패 모두)은 버린다.
// 예: 화면을 열 때 보낸 GET이 켜기(PUT) 성공보다 늦게 와도 꺼짐으로 덮어쓰지 않는다
// 켜기·끄기가 진행 중일 때(beginChange~endChange)는 사용자의 다시 읽기를 받지 않는다(canUserReload).
// 그 GET은 변경보다 나중에 시작해 번호가 크지만 변경 전 상태를 돌려줄 수 있어, 변경 결과를 버리게 만들기 때문이다
export function createResponseOrder() {
  let started = 0;
  let shown = 0;
  let changing = 0;
  const start = () => {
    started += 1;
    return started;
  };
  return {
    start,
    accept: (id) => {
      if (id < shown) return false;
      shown = id;
      return true;
    },
    beginChange: () => {
      changing += 1;
      return start();
    },
    endChange: () => {
      changing = Math.max(0, changing - 1);
    },
    canUserReload: () => changing === 0,
  };
}

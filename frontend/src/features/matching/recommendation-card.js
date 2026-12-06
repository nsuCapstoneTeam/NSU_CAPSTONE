// 추천 곡 카드에 보일 값 (계약 docs/api/02_recommendation_trust_and_new_artist.md §2.1~§2.4, NSU-126·90)
// 즉시 추천과 행사 기준 추천이 같은 원소 모양이라 둘 다 이 규칙을 쓴다. 문장(reasons[].text)은 고치지 않고 그대로 보인다.

// 처음에 보여 줄 곡 수. 더보기는 서버를 다시 부르지 않는다 (계약 §2.1)
export const FIRST_PAGE = 10;

// 추천 이유 항목 → 이름. 순서는 계약 §2.4 고정 순서, 모르는 항목은 맨 뒤 (enum은 늘 수 있음)
export const REASON_ITEMS = [
  ['MUSIC_SIMILARITY', '음악 유사도'],
  ['TEMPO', '템포'],
  ['RHYTHM', '리듬'],
  ['ELIGIBILITY', '필수 조건'],
];
const REASON_ORDER = REASON_ITEMS.map(([item]) => item);
const REASON_NAMES = Object.fromEntries(REASON_ITEMS);

export function orderedReasons(reasons = []) {
  const rankOf = (item) => (REASON_ORDER.includes(item) ? REASON_ORDER.indexOf(item) : REASON_ORDER.length);
  return reasons
    .filter((reason) => reason && typeof reason.text === 'string' && reason.text)
    .map((reason, index) => ({ ...reason, index, name: REASON_NAMES[reason.item] ?? '추천 이유' }))
    .sort((a, b) => rankOf(a.item) - rankOf(b.item) || a.index - b.index);
}

// 통과한 필수 조건 → 이름 (계약 §2.3 순서). 용어집이 피하라는 표현(인증 완료, 권리 인증, 저작권 검증)은 쓰지 않는다
// 첫 조건은 계정이 활동 중(ACTIVE)이라는 뜻이고, 저작권 조건은 권리 보증만 한 곡도 통과한다 (Slack #dev 12-03 NSU-129 요청 5번)
export const CONDITION_NAMES = [
  ['ACCOUNT_ACTIVE', '활동 중인 계정'],
  ['COPYRIGHT_SATISFIED', '곡 권리 조건 충족'],
  ['SCHEDULE_AVAILABLE', '행사 시간 공연 가능'],
  ['REGION_REACHABLE', '행사 지역 이동 가능'],
  ['BUDGET_WITHIN_RANGE', '예산 안'],
  ['PERFORMANCE_TYPE_MATCHED', '공연 형태 일치'],
];
const CONDITION_ORDER = CONDITION_NAMES.map(([code]) => code);
const CONDITION_LABEL = Object.fromEntries(CONDITION_NAMES);

// 모르는 조건 값은 보이지 않는다 (이름 없이 코드를 보이지 않게)
export function conditionNames(passed = []) {
  return CONDITION_ORDER.filter((code) => passed.includes(code)).map((code) => CONDITION_LABEL[code]);
}

// 음악 유사도: % 없이 정수로 (계약 §2.4). 숫자가 아니면 null
export function similarityText(value) {
  return Number.isFinite(value) ? String(Math.round(value)) : null;
}

// availability → 안내 (AVAILABLE이면 null). 모르는 값은 일반 문구
export function availabilityNote(availability) {
  if (!availability || availability === 'AVAILABLE') return null;
  if (availability === 'MUSIC_REVISED') return '추천 당시와 다른 음원이에요. 유사도·BPM은 이전 음원 기준이에요.';
  return '지금은 섭외할 수 없는 곡이에요.';
}

// 'YYYY-MM' → '2026년 9월'
function monthText(value) {
  const match = /^(\d{4})-(\d{2})$/.exec(value ?? '');
  return match ? `${match[1]}년 ${Number(match[2])}월` : null;
}

const RISK_NAMES = {
  RECENT_NO_SHOW: '최근 노쇼',
  LATE_ARTIST_CANCELLATION: '공연 직전 취소',
  REPEATED_ARTIST_CANCELLATION: '반복된 취소',
};

// Trust Profile 요약 (계약 01 §4). 이행률은 "아티스트 귀책 기준 이행률"로, 관측이 적으면(LOW) 숫자 없이
// 반환: { reliability, activity, risks: [문장] }
export function trustSummary(profile) {
  const reliability = profile?.reliability;
  const freshness = profile?.activityFreshness;
  const observed = Number.isInteger(reliability?.observationCount) ? reliability.observationCount : 0;
  const reliabilityText =
    reliability?.confidenceLevel && reliability.confidenceLevel !== 'LOW' && Number.isFinite(reliability.ratePercent)
      ? `아티스트 귀책 기준 이행률 ${reliability.ratePercent}% (관측 ${observed}건)`
      : `공연 기록이 적어 이행률을 아직 내지 않았어요 (관측 ${observed}건)`;
  const last = monthText(freshness?.lastPerformedMonth);
  const count = Number.isInteger(freshness?.completedCountLast12Months) ? freshness.completedCountLast12Months : 0;
  const activityText = last ? `최근 12개월 공연 ${count}회, 마지막 공연 ${last}` : '이 서비스로 한 공연 기록이 아직 없어요';
  const risks = (profile?.riskSignals ?? []).map((signal) => {
    const name = RISK_NAMES[signal?.type] ?? '주의할 기록';
    const window = Number.isInteger(signal?.windowObservationCount) ? `최근 관측 ${signal.windowObservationCount}건 중 ` : '';
    return `${name}: ${window}${signal?.count ?? 1}건`;
  });
  return { reliability: reliabilityText, activity: activityText, risks };
}

// 카드를 접어 두었을 때 유사도 옆에 보일 짧은 태그. 응답에 실제로 있는 값만 쓴다(AI-MATCH-054 임의 평가 금지)
// 곡의 장르·빠르기는 응답에 없다(계약 §2.1은 music.title뿐, §2.2 details는 아직 미정). details가 정해지면 여기에 더한다
// 반환: [{ text, tone: 'plain' | 'risk' }]
export function cardTags(item) {
  const tags = [];
  const reliability = item?.trustProfile?.reliability;
  if (reliability?.confidenceLevel && reliability.confidenceLevel !== 'LOW' && Number.isFinite(reliability.ratePercent)) {
    tags.push({ text: `아티스트 귀책 기준 이행률 ${reliability.ratePercent}%`, tone: 'plain' });
  } else if (item?.trustProfile) {
    tags.push({ text: '공연 기록 적음', tone: 'plain' });
  }
  const last = monthText(item?.trustProfile?.activityFreshness?.lastPerformedMonth);
  if (last) tags.push({ text: `최근 공연 ${last}`, tone: 'plain' });
  const risks = (item?.trustProfile?.riskSignals ?? []).length;
  if (risks > 0) tags.push({ text: `주의할 기록 ${risks}건`, tone: 'risk' });
  return tags;
}

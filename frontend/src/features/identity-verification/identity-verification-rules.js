// 실명 본인확인 화면의 문구와 판단 규칙 (계약 docs/api/08_identity_verification.md §4.1·§6, NSU-149)
// 화면 문구는 "실명 본인확인"으로 쓴다. "인증된 아티스트"는 쓰지 않는다(용어집, 계약 08 §6).
import { formatWait } from '../auth/api/auth-api.js';
import { formatConsentDate } from '../ai-recommendation/ai-recommendation-rules.js';
import { formatRetryAt } from '../matching/instant-recommendation-api.js';

// 창을 열기 전 안내 (ADR identity_verification/00, 계약 08 §6 "안내")
export const BEFORE_WINDOW_NOTE = '테스트 창입니다. 실제 이름, 생년월일, 휴대폰 번호를 넣지 마세요.';
// 테스트 채널에서는 문자가 오지 않는다 (docs/portone/테스트하는법.md §4)
export const TEST_CHANNEL_HINT = '문자 인증을 고르고 아무 6자리 숫자를 넣으면 돼요. 문자는 오지 않아요.';
export const DEMO_NOTE = '체험 모드에서는 실명 본인확인을 받을 수 없어요. 서버에 연결된 화면에서 받을 수 있어요.';

// 다음에 할 일
//   restart: 처음부터 다시 받기 (새 시도)
//   recheck: 같은 ID로 완료를 다시 부르는 [다시 확인]
//   verified: 이미 마침. 상태를 다시 읽어 완료로 보임
//   stop: 안내만
const ACTIONS = {
  INVALID_IDENTITY_VERIFICATION_ID: ['restart', '본인확인 정보가 맞지 않아요. 처음부터 다시 받아 주세요.'],
  AUTHENTICATION_REQUIRED: ['stop', '로그인 시간이 지났어요. 다시 로그인한 뒤 본인확인을 받아 주세요.'],
  ACCESS_DENIED: ['stop', '이 계정은 지금 실명 본인확인을 받을 수 없어요. 활동 중인 아티스트 계정만 받을 수 있어요.'],
  IDENTITY_VERIFICATION_ATTEMPT_NOT_FOUND: ['restart', '본인확인 기록을 찾지 못했어요. 처음부터 다시 받아 주세요.'],
  IDENTITY_ALREADY_VERIFIED: ['verified', '이미 실명 본인확인을 마친 계정이에요.'],
  IDENTITY_VERIFICATION_ATTEMPT_EXPIRED: ['restart', '시간이 지났어요. 처음부터 다시 받아 주세요.'],
  IDENTITY_VERIFICATION_NOT_COMPLETED: [
    'recheck',
    '아직 본인확인이 끝나지 않았어요. 창에서 끝까지 마쳤다면 [다시 확인]을 누르고, 아니면 처음부터 다시 받아 주세요.',
  ],
  IDENTITY_VERIFICATION_FAILED: ['restart', '본인확인이 실패로 끝났어요. 처음부터 다시 받아 주세요.'],
  // 다시 해도 같다 (계약 08 §4.1). 문의 창구는 팀 확정 필요
  IDENTITY_VERIFICATION_REJECTED: ['stop', '지금은 실명 본인확인을 받을 수 없어요. 다시 해도 결과가 같으니 운영팀에 문의해 주세요.'],
  IDENTITY_VERIFICATION_UNAVAILABLE: ['recheck', '지금은 본인확인 결과를 확인할 수 없어요. 잠시 뒤 [다시 확인]을 눌러 주세요.'],
  RATE_LIMIT_UNAVAILABLE: ['stop', '지금은 처리할 수 없어요. 잠시 뒤 다시 시도해 주세요.'],
  TOO_MANY_REQUESTS: ['stop', '요청이 너무 많아요. 잠시 뒤에 다시 시도해 주세요.'],
  NETWORK_ERROR: ['stop', '서버에 연결할 수 없어요. 잠시 뒤 다시 시도해 주세요.'],
  // DB 연결이 꽉 참 (503, 백엔드 NSU-226, NSU-261). 완료 요청이면 결과를 모르니 같은 ID로 [다시 확인]
  SERVER_BUSY: ['stop', '서버가 바빠 처리하지 못했어요. 잠시 뒤 다시 시도해 주세요.'],
  INVALID_RESPONSE: ['stop', '서버 응답을 읽지 못했어요. 잠시 뒤 다시 시도해 주세요.'],
};
const UNKNOWN = ['stop', '알 수 없는 문제가 생겼어요. 잠시 뒤 다시 시도해 주세요.'];

// 완료 요청에서 결과를 모르는 실패. 시도는 열려 있고 완료는 같은 결과를 주므로(계약 08 §5) 같은 ID로 다시 확인하게 한다
const RECHECK_ON_COMPLETE = new Set(['RATE_LIMIT_UNAVAILABLE', 'TOO_MANY_REQUESTS', 'NETWORK_ERROR', 'SERVER_BUSY', 'INVALID_RESPONSE']);

// 창을 여는 동안 로그인 시간이 지난 완료(401). 시도는 만료 전이면 열려 있으므로(계약 08 §6),
// 다시 로그인한 뒤 같은 ID로 완료하게 한다. 공통 재발급(POST /api/v1/auth/refresh)이 생기면 그쪽으로 옮긴다
const COMPLETE_LOGIN_MESSAGE =
  '로그인 시간이 지났어요. 다시 로그인한 뒤 이 화면에서 [다시 확인]을 눌러 주세요. 창에서 마친 본인확인은 그대로 이어져요.';

// 실패 → { next, message }. phase: 'start'(시작) | 'complete'(완료)
// retryAfterSeconds: 429의 Retry-After(초). 있으면 문구에 남은 시간을 넣는다
export function failureAction({ code, retryAfterSeconds = null } = {}, phase) {
  const [baseNext, baseMessage] = ACTIONS[code] ?? UNKNOWN;
  if (phase === 'complete' && code === 'AUTHENTICATION_REQUIRED') return { next: 'recheck', message: COMPLETE_LOGIN_MESSAGE };
  const message =
    code === 'TOO_MANY_REQUESTS' && retryAfterSeconds
      ? `요청이 너무 많아요. ${formatWait(retryAfterSeconds)} 뒤에 다시 시도해 주세요.`
      : baseMessage;
  const next = phase === 'complete' && (RECHECK_ON_COMPLETE.has(code) || !ACTIONS[code]) ? 'recheck' : baseNext;
  // 시작에서 [다시 확인]할 ID는 없다
  return { next: phase === 'start' && next === 'recheck' ? 'stop' : next, message };
}

// 창의 결과 판단은 앱이 처음 뜰 때도 쓰므로(identity-return.js) 의존성 없는 파일에 둔다
export { windowOutcome } from './window-outcome.js';

export const CLOSED_MESSAGE = '본인확인 창을 닫았거나 확인이 끝나지 않았어요. 다시 받으려면 버튼을 눌러 주세요.';
export const WINDOW_FAILED_MESSAGE =
  '본인확인 창을 열지 못했어요. 브라우저가 팝업을 막았다면 이 사이트의 팝업을 허용한 뒤 다시 눌러 주세요.';
export const DONE_MESSAGE = '실명 본인확인을 마쳤어요.';

// "2026년 12월 7일에 마쳤어요". 날짜를 읽지 못하면 빈 문자열
export function verifiedLine(verifiedAt) {
  if (typeof verifiedAt !== 'string' || !verifiedAt) return '';
  const date = formatConsentDate(verifiedAt);
  return date ? `${date}에 마쳤어요` : '';
}

// [다시 확인]을 누를 수 있는 마지막 시각 "오후 3:30까지". 모르면 빈 문자열
export function recheckUntil(expiresAt) {
  if (typeof expiresAt !== 'string' || !expiresAt) return '';
  const date = new Date(expiresAt);
  return Number.isNaN(date.getTime()) ? '' : `${formatRetryAt(date)}까지 다시 확인할 수 있어요.`;
}

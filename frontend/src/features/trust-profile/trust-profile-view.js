// 아티스트 확인 항목 화면의 판단 규칙과 체험판 예시 (NSU-198, 계약 docs/api/01_trust_profile.md)
// 화면 없이 값만 다루는 순수 함수 (실행 테스트: node --test src/features/trust-profile/trust-profile-view.test.js)
// 항목 이름은 verificationItemsOf()(→ ../my-page/verification-badge.js)가 정한다. 여기서 이름을 새로 만들지 않는다
import { errorMessageOf } from '../auth/api/auth-api.js';
import { ERROR_MESSAGES, TrustProfileApiError } from './trust-profile-api.js';

// 실패 → 화면 안내 { message, hint, action }
//   message: ERROR_MESSAGES 문구 그대로 (이슈 AC)
//   hint: 이 화면에서 덧붙이는 한 줄 (없으면 '')
//   action: 'retry'(다시 불러오기) · 'login' · null
// 다시 불러오면 나아질 수 있는 실패. 표에 없는 code와 5xx도 다시 불러오기를 보인다 (SERVER_BUSY는 NSU-261)
const RETRY = new Set(['NETWORK_ERROR', 'INTERNAL_SERVER_ERROR', 'SERVER_BUSY', 'UNKNOWN_ERROR']);
const HINTS = {
  ARTIST_NOT_FOUND: '주소의 아티스트 ID를 확인해 주세요. 활동을 멈춘 계정도 찾을 수 없어요.',
  INVALID_ARTIST_ID: '주소의 아티스트 ID 형식이 맞지 않아요.',
  ACCESS_DENIED: '아티스트 계정은 자기 확인 항목만 볼 수 있어요. 다른 아티스트는 행사 관계자 계정으로 볼 수 있어요.',
};

// status: 응답의 HTTP 상태 (모르면 0). 표에 없는 code의 문구를 고를 때 쓴다
export function trustErrorView(code, status = 0) {
  const retry = RETRY.has(code) || !ERROR_MESSAGES[code] || status >= 500;
  return {
    message: errorMessageOf(ERROR_MESSAGES, code, status),
    hint: HINTS[code] ?? '',
    action: code === 'AUTHENTICATION_REQUIRED' ? 'login' : retry ? 'retry' : null,
  };
}

// 등록부 일치(COPYRIGHT)의 뜻을 등록부(provider)마다 한 줄씩 (계약 01 §4.3, ADR identity_verification/00 표시 원칙)
//   DEMO: 팀이 만든 가상 등록부라 실제 등록·실명 일치가 아님을 밝힌다 (CodeRabbit 리뷰)
//   COPYRIGHT_COMMISSION: 실명이 등록부의 저작자·권리자 이름과 같다는 뜻
//   모르는 등록부: 실제 등록부로 보이게 쓰지 않는다
const COPYRIGHT_NOTES = {
  DEMO: '시연용 가상 등록부와 일치는 팀이 만든 예시 등록부와 비교한 결과예요. 실제 저작권 등록이나 실명 일치를 확인한 것은 아니에요.',
  COPYRIGHT_COMMISSION:
    '등록부와 일치는 실명 본인확인 이름이 저작권 등록부의 저작자·권리자 이름과 같다는 뜻이에요. 올린 음원이 그 저작물인지 확인한 것은 아니에요.',
};
const UNKNOWN_COPYRIGHT_NOTE = '저작권 등록부와 일치는 어느 등록부와 비교했는지 이 화면이 알 수 없는 결과예요. 실제 저작권 등록을 확인한 것으로 보지 말아 주세요.';

export function copyrightNotes(profile) {
  const providers = [...new Set((profile?.verifications ?? []).filter((v) => v?.type === 'COPYRIGHT').map((v) => v.provider ?? ''))];
  return providers.map((provider) => (Object.hasOwn(COPYRIGHT_NOTES, provider) ? COPYRIGHT_NOTES[provider] : UNKNOWN_COPYRIGHT_NOTE));
}

export const DISPLAY_ONLY_NOTE = '확인 항목은 표시만 하고 추천 순위에는 쓰지 않아요.';

// ── 체험판 예시 (이 API에는 체험 모드가 없어 화면 쪽에 둔다). 시연 대본 5단계의 A·B와 같은 모양 ──
const emptyProfile = (artistId, verifications) => ({
  artistId,
  policyVersion: 'reliability-v1',
  verifications,
  reliability: { confidenceLevel: 'LOW', observationCount: 0, ratePercent: null },
  evidence: {
    observations: {
      completedCount: 0,
      artistCancellations: { noticeAtLeast7DaysCount: 0, notice24HoursTo7DaysCount: 0, noticeUnder24HoursCount: 0 },
      noShowCount: 0,
    },
    exclusions: [],
  },
  riskSignals: [],
  activityFreshness: { lastPerformedMonth: null, completedCountLast12Months: 0 },
});

export const DEMO_ARTISTS = [
  { artistId: 'demo-artist-a', name: '예시 아티스트 A', about: '실명 본인확인만 마침', verifications: [{ type: 'IDENTITY', provider: null }] },
  {
    artistId: 'demo-artist-b',
    name: '예시 아티스트 B',
    about: '본인확인과 시연용 가상 등록부 대조까지 통과',
    verifications: [
      { type: 'IDENTITY', provider: null },
      { type: 'COPYRIGHT', provider: 'DEMO' },
    ],
  },
  { artistId: 'demo-artist-new', name: '예시 아티스트 C', about: '확인된 항목 없음', verifications: [] },
];

// 체험판 조회: 예시 아티스트가 아니면 서버처럼 ARTIST_NOT_FOUND
export async function demoTrustProfile(artistId) {
  const artist = DEMO_ARTISTS.find((a) => a.artistId === artistId);
  if (!artist) throw new TrustProfileApiError('ARTIST_NOT_FOUND', 404);
  return emptyProfile(artist.artistId, artist.verifications);
}

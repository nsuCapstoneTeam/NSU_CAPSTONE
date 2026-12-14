// 곡 업로드 화면의 입력 규칙과 문구 (계약 docs/api/04_music.md §2, NSU-200)
// 화면 없이 값만 다루는 순수 함수 (실행 테스트: node --test src/features/music-upload/music-upload-rules.test.js)
// 형식·길이의 최종 판정은 서버가 파일 내용으로 한다. 화면은 보내기 전에 분명히 안 되는 것만 미리 막는다.
import { WARRANTY_VERSION } from './music-rights-warranty.js';

export const AUDIO_MAX_BYTES = 10 * 1024 * 1024; // 10MiB (계약 §2.1)
export const LICENSE_MAX_BYTES = 5 * 1024 * 1024; // 5MiB
export const LICENSE_MAX_COUNT = 5;
export const TITLE_MAX = 100;
export const DURATION_MIN = 56; // 초, 경계 포함 (AI-033)
export const DURATION_MAX = 60;

// 기본값 없이 아티스트가 꼭 고르는 네 질문 (계약 §2.1). blockIf: 이 답이면 MVP에서 받지 않음
export const QUESTIONS = [
  {
    key: 'isCover',
    question: '다른 사람이 먼저 발표한 곡을 다시 부르거나 연주한 곡인가요?',
    help: '보호기간이 끝난 옛 곡을 직접 연주한 것도 포함해요.',
    blockIf: true,
    blocked: '커버곡은 지금 올릴 수 없어요.',
  },
  {
    key: 'isOwnComposition',
    question: '작사, 작곡, 편곡을 모두 직접 했고, 그 권리를 지금도 가지고 있나요?',
    help: '남이 만든 MR이나 비트, 샘플을 썼거나, 권리를 음악출판사에 넘겼거나 독점 계약한 곡은 "아니요"예요.',
    blockIf: false,
    blocked: '작사, 작곡, 편곡을 모두 직접 하고 그 권리를 가진 곡만 지금 올릴 수 있어요.',
  },
  {
    key: 'hasThirdPartyRights',
    question: '나 말고 이 녹음에 권리를 가진 사람이 있나요?',
    help: '함께 연주하거나 노래한 사람, 녹음물을 가진 사람이요. "예"면 그 사람의 이용허락서를 함께 내요.',
    blockIf: null,
    blocked: '',
  },
  {
    key: 'isCollectivelyManaged',
    question: '이 곡의 저작권을 KOMCA, KOSCAP 같은 신탁단체에 맡겼나요?',
    help: '',
    blockIf: true,
    blocked: '신탁단체에 맡긴 곡은 지금 올릴 수 없어요.',
  },
];

// 권리 확인 모달에서 고르는 것: 네 질문의 답과 이용허락서. 모달을 완료하지 않고 나가면 이 값으로 돌아간다
export const EMPTY_RIGHTS = {
  isCover: null,
  isOwnComposition: null,
  hasThirdPartyRights: null,
  isCollectivelyManaged: null,
  licenseFiles: [],
};

export const EMPTY_FORM = {
  file: null,
  title: '',
  ...EMPTY_RIGHTS,
  // 권리 확인 모달에서 [동의하고 완료]를 눌러야 true가 된다
  agreed: false,
};

const extOf = (name = '') => String(name).toLowerCase().split('.').pop();
const MB = (bytes) => `${Math.round(bytes / (1024 * 1024))}MB`;

// 음원 파일: 크기와 MP3인지(이름·종류로 짐작). 문제가 없으면 ''
export function audioFileProblem(file) {
  if (!file) return '';
  if (file.size > AUDIO_MAX_BYTES) return `음원은 ${MB(AUDIO_MAX_BYTES)} 이하만 올릴 수 있어요.`;
  if (extOf(file.name) !== 'mp3' && file.type !== 'audio/mpeg') return 'MP3 파일만 올릴 수 있어요.';
  return '';
}

const LICENSE_TYPES = { pdf: 'application/pdf', jpg: 'image/jpeg', jpeg: 'image/jpeg', png: 'image/png' };

// 이용허락서 목록: 개수, 형식(PDF, JPEG, PNG), 파일당 크기. 문제가 없으면 ''
export function licenseFilesProblem(files = []) {
  if (files.length > LICENSE_MAX_COUNT) return `이용허락서는 ${LICENSE_MAX_COUNT}개까지 낼 수 있어요.`;
  for (const file of files) {
    const known = Object.hasOwn(LICENSE_TYPES, extOf(file.name)) || Object.values(LICENSE_TYPES).includes(file.type);
    if (!known) return `${file.name}: PDF, JPEG, PNG 파일만 낼 수 있어요.`;
    if (file.size > LICENSE_MAX_BYTES) return `${file.name}: 파일 하나는 ${MB(LICENSE_MAX_BYTES)} 이하여야 해요.`;
  }
  return '';
}

// 브라우저가 잰 길이(초) 안내. 모르면 ''. 브라우저 값은 대략이라 막지 않고 알리기만 한다
export function durationNote(seconds) {
  if (!Number.isFinite(seconds) || seconds <= 0) return '';
  const rounded = Math.round(seconds);
  if (seconds >= DURATION_MIN - 0.5 && seconds <= DURATION_MAX + 0.5) return `길이 약 ${rounded}초`;
  return `이 파일은 약 ${rounded}초예요. ${DURATION_MIN}~${DURATION_MAX}초 길이만 올라가요.`;
}

// 고른 답 중 받지 않는 곡이면 그 안내. 없으면 ''
export function blockedAnswer(form) {
  const hit = QUESTIONS.find((q) => q.blockIf !== null && form[q.key] === q.blockIf);
  return hit ? hit.blocked : '';
}

// 권리 확인 모달의 [동의하고 완료]를 누를 수 없는 이유. 없으면 ''
// 네 질문에 모두 답하고, 받지 않는 답이 없고, 제3자 권리가 있으면 이용허락서가 맞아야 한다
export function rightsProblem(rights) {
  if (QUESTIONS.some((q) => rights[q.key] === null)) return '네 질문에 모두 답해 주세요.';
  const blocked = blockedAnswer(rights);
  if (blocked) return blocked;
  if (rights.hasThirdPartyRights === true) {
    if (rights.licenseFiles.length === 0) return '다른 권리자의 이용허락서를 1개 이상 내 주세요.';
    const license = licenseFilesProblem(rights.licenseFiles);
    if (license) return license;
  }
  return '';
}

// 모달을 마친 뒤 곡 올리기 칸에 보일 한 줄 요약 "커버곡 아님, 직접 만든 곡, 다른 권리자 있음(이용허락서 2개), 신탁 안 함"
export function rightsSummary(rights) {
  return [
    rights.isCover ? '커버곡' : '커버곡 아님',
    rights.isOwnComposition ? '직접 만든 곡' : '직접 만들지 않은 곡',
    rights.hasThirdPartyRights ? `다른 권리자 있음(이용허락서 ${rights.licenseFiles.length}개)` : '다른 권리자 없음',
    rights.isCollectivelyManaged ? '신탁함' : '신탁 안 함',
  ].join(', ');
}

// [올리기]를 누를 수 없는 이유 목록 (화면에 그대로 보임). 빈 목록이면 보낼 수 있음
// 권리 질문과 이용허락서는 모달이 완료 전에 막으므로, 동의 전이면 "권리 확인을 마쳐 주세요" 한 줄만 보인다
export function formProblems(form) {
  const problems = [];
  const title = form.title.trim();
  if (!form.file) problems.push('MP3 파일을 골라 주세요.');
  else if (audioFileProblem(form.file)) problems.push(audioFileProblem(form.file));
  if (!title) problems.push('곡 제목을 적어 주세요.');
  else if ([...title].length > TITLE_MAX) problems.push(`곡 제목은 ${TITLE_MAX}자까지예요.`);
  if (!form.agreed) problems.push('권리 확인과 이용 동의를 마쳐 주세요.');
  else if (rightsProblem(form)) problems.push(rightsProblem(form));
  return problems;
}

// 요청 본문 (multipart/form-data). 불리언은 문자열 'true'·'false'로 (계약 §2.1)
// 이용허락서는 제3자 권리가 있을 때만, licenseFiles 이름으로 파일 수만큼 반복한다
export function toFormData(form, FormDataImpl = FormData) {
  const body = new FormDataImpl();
  body.append('file', form.file);
  body.append('title', form.title.trim());
  for (const { key } of QUESTIONS) body.append(key, String(form[key]));
  body.append('isRightsWarranted', 'true');
  body.append('rightsWarrantyVersion', WARRANTY_VERSION);
  if (form.hasThirdPartyRights === true) {
    for (const file of form.licenseFiles) body.append('licenseFiles', file);
  }
  return body;
}

// 실패 → 화면 안내 { message, kind }
//   kind: 'identity'(본인확인 안내) · 'terms'(동의 문구를 다시 보여 줌) · 'wait'(Retry-After 뒤 다시) · 'retry'(다시 올리기) · 'stop'
const ERRORS = {
  IDENTITY_VERIFICATION_REQUIRED: ['identity', '곡은 실명 본인확인을 마친 아티스트만 올릴 수 있어요. 프로필 메뉴의 검증 현황에서 먼저 받아 주세요.'],
  // 이 화면에 실린 문구가 오래됐다는 뜻이라, 새로고침해야 새 문구와 버전을 받는다 (계약 §2.3, CodeRabbit 리뷰)
  REQUIRED_TERMS_NOT_AGREED: [
    'terms',
    '권리 확인 문구가 바뀌었어요. 페이지를 새로고침해 바뀐 문구를 읽고 다시 동의해 주세요. 응답이 끊긴 사이에 곡이 이미 올라갔을 수도 있어요.',
  ],
  VALIDATION_ERROR: ['stop', '서버가 입력 값을 받지 않았어요. 칸을 다시 확인해 주세요.'],
  UNSUPPORTED_AUDIO_FORMAT: ['stop', 'MP3 파일만 올릴 수 있어요. 다른 형식이나 손상된 파일은 MP3로 다시 내보내 주세요.'],
  AUDIO_DURATION_OUT_OF_RANGE: ['stop', `${DURATION_MIN}~${DURATION_MAX}초 길이의 파일만 올릴 수 있어요.`],
  COVER_MUSIC_NOT_ACCEPTED: ['stop', '커버곡은 지금 올릴 수 없어요.'],
  THIRD_PARTY_COMPOSITION_NOT_ACCEPTED: ['stop', '작사, 작곡, 편곡을 모두 직접 하고 그 권리를 가진 곡만 지금 올릴 수 있어요.'],
  COLLECTIVELY_MANAGED_MUSIC_NOT_ACCEPTED: ['stop', '신탁단체에 맡긴 곡은 지금 올릴 수 없어요.'],
  RIGHTS_LICENSE_REQUIRED: ['stop', '다른 권리자의 이용허락서를 1개 이상 내 주세요.'],
  UNSUPPORTED_LICENSE_FORMAT: ['stop', '이용허락서는 PDF, JPEG, PNG 파일만 낼 수 있어요.'],
  LICENSE_TOO_LARGE: ['stop', '이용허락서는 파일 하나에 5MB 이하여야 해요.'],
  FILE_TOO_LARGE: ['stop', '파일이 너무 커요. 음원은 10MB 이하로 올려 주세요.'],
  MUSIC_ALREADY_UPLOADED: ['stop', '이미 올린 곡이에요. 같은 파일을 다른 제목이나 답으로 다시 올릴 수 없어요.'],
  MUSIC_LIMIT_EXCEEDED: ['stop', '곡은 3개까지 올릴 수 있어요.'],
  MUSIC_RIGHTS_SUSPENDED: ['stop', '권리 신고로 중단된 파일이라 올릴 수 없어요.'],
  MUSIC_AUDIO_REJECTED: ['stop', '이 파일은 지금 다시 올릴 수 없어요. 원본에서 다시 내보낸 파일이나 다른 파일을 올려 주세요.'],
  ACCESS_DENIED: ['stop', '이 계정은 곡을 올릴 수 없어요. 활동 중인 아티스트 계정만 올릴 수 있어요.'],
  AUTHENTICATION_REQUIRED: ['stop', '로그인 시간이 지났어요. 다시 로그인한 뒤 올려 주세요. 고른 파일은 다시 골라야 해요.'],
  TOO_MANY_REQUESTS: ['wait', '요청이 너무 많아요. [올리기] 옆의 시간이 지나면 다시 올릴 수 있어요.'],
  ACCOUNT_CHANGED: ['stop', '로그인한 계정이 바뀌어 올리기를 멈췄어요.'],
  INVALID_RESPONSE: ['retry', '서버 응답을 읽지 못했어요. 다시 올리면 같은 곡으로 처리돼요.'],
};
const NETWORK = ['retry', '서버에 연결하지 못했어요. 다시 올리면 같은 파일은 곡이 하나만 생겨요.'];

// 429의 남은 시간은 알림에 고정해 두지 않고 [올리기] 옆에서 1초마다 줄여 보인다 (waitText)
export function uploadErrorOf({ code } = {}) {
  const [kind, message] = ERRORS[code] ?? NETWORK;
  return { kind, message };
}

// 남은 시간을 초 단위까지: "45초", "1분 30초", "2분". 분으로 올리지 않아 1초마다 줄어드는 것이 보인다 (CodeRabbit 리뷰)
export function waitText(seconds) {
  const total = Math.max(0, Math.ceil(seconds));
  const minutes = Math.floor(total / 60);
  const rest = total % 60;
  if (!minutes) return `${rest}초`;
  return rest ? `${minutes}분 ${rest}초` : `${minutes}분`;
}

// 올린 곡 한 줄의 상태 꼬리표 [{ text, tone, live? }] (계약 §1.1, Slack #dev 12-07 김동엽 화면 안내)
//   분석 중은 실패처럼 보이지 않게 'muted'(빨간색·경고 없이). 모르는 audioStatus는 꼬리표를 만들지 않는다
//   tone: 'muted' · 'ok' · 'warn'. live: 실제로 분석이 진행 중이라 소리 막대를 함께 보임 (NSU-268)
const AUDIO_STATUS = {
  PROCESSING: { text: '분석 중', tone: 'muted', live: true },
  ACTIVE: { text: '추천에 쓰이는 곡', tone: 'ok' },
  FAILED: { text: '분석하지 못한 곡이에요. 추천에 나오지 않아요', tone: 'warn' },
};
// 시연 서버에서 나오는 등록부는 DEMO뿐이다. 모르는 등록부는 이름 없이 일치만 알린다
const REGISTRY = { DEMO: '시연용 가상 등록부와 일치' };

// 분석 중(PROCESSING)인 곡 중 서버가 AI 서버로 보낼 수 있는 곡 (계약 §1.1 추천 후보 조건 1·2, §1.2)
//   권리 신고로 중단된 곡과 시연용 곡(DEMO_SEED)은 AI 추천을 켜도 보내지 않는다
export const isAnalyzable = (song) =>
  song?.audioStatus === 'PROCESSING' && song.isSuspended !== true && song.basis !== 'DEMO_SEED';

// PROCESSING 곡의 꼬리표 (NSU-268, 계약 §1.2). aiTurnedOn: AI 추천이 켜져 있는지. null이면 읽지 못해 지금처럼 '분석 중'
//   권리 중단 곡: '재생 중단' 꼬리표만(분석 꼬리표 없음, 시연용 곡이어도 먼저). 시연용 곡: 분석하지 않는다는 이유
//   AI 추천이 꺼짐: '분석 대기'(움직이지 않음). 이유는 목록 아래 안내 상자가 한 번만 보인다
function processingTag(song, aiTurnedOn) {
  if (song.isSuspended === true) return [];
  if (song.basis === 'DEMO_SEED') return [{ text: '시연용 곡이라 분석하지 않아요', tone: 'muted' }];
  if (aiTurnedOn === false) return [{ text: '분석 대기', tone: 'muted' }];
  return [AUDIO_STATUS.PROCESSING];
}

export function songTags(song, { aiTurnedOn = null } = {}) {
  const status = song?.audioStatus ?? '';
  return [
    ...(status === 'PROCESSING' ? processingTag(song, aiTurnedOn) : Object.hasOwn(AUDIO_STATUS, status) ? [AUDIO_STATUS[status]] : []),
    ...(song?.isSuspended ? [{ text: '재생 중단', tone: 'warn' }] : []),
    ...(song?.isRegistrationMatched
      ? [{ text: Object.hasOwn(REGISTRY, song.registrySource ?? '') ? REGISTRY[song.registrySource] : '저작권 등록부와 일치', tone: 'ok' }]
      : []),
  ];
}

// ── 내 곡 목록 (계약 §1.2 "화면이 할 일", NSU-207) ──────────────────────────
export const POLL_INTERVAL_MS = 5000; // 분석 중인 곡이 있으면 5초마다 다시 읽는다
export const POLL_LIMIT_MS = 3 * 60 * 1000; // 3분이 지나면 멈추고 [새로 고침]을 둔다

// 받은 목록과 화면의 곡을 합친다.
//   서버 목록이 기준이다. 목록에 없는 곡은 빼되, 이 화면에서 방금 올려 아직 목록에 안 들어온 곡(pendingIds)은 앞에 남긴다.
//   AI가 거절해 지운 곡(deletedItems)은 방금 올린 곡이어도 뺀다 (Codex 리뷰)
export function mergeMySongs(prev, list, pendingIds = new Set()) {
  const inList = new Set(list.items.map((s) => s.musicId));
  const deleted = new Set((list.deletedItems ?? []).map((d) => d.musicId));
  const pending = prev.filter((s) => pendingIds.has(s.musicId) && !inList.has(s.musicId) && !deleted.has(s.musicId));
  return [...pending, ...list.items];
}

// 자동 갱신할 곡이 있는지: 분석을 보낼 수 있는 PROCESSING 곡이 있고, AI 추천이 꺼져 있지 않음 (NSU-268)
//   aiTurnedOn이 null(읽지 못함)이면 지금처럼 자동 갱신한다
export const hasProcessing = (songs, aiTurnedOn = null) => aiTurnedOn !== false && songs.some(isAnalyzable);
// AI 추천이 꺼져 있어 분석을 기다리는 곡이 있는지. 이때는 자동 갱신하지 않고 이유를 보인다 (계약 §1.2)
export const isWaitingForAi = (songs, aiTurnedOn) => aiTurnedOn === false && songs.some(isAnalyzable);

// 날짜만 "12월 9일" (한국 시간). 읽지 못하면 ''
export function formatDay(isoText) {
  const date = new Date(isoText ?? '');
  if (!isoText || Number.isNaN(date.getTime())) return '';
  const parts = Object.fromEntries(
    new Intl.DateTimeFormat('en-US', { timeZone: 'Asia/Seoul', month: 'numeric', day: 'numeric' })
      .formatToParts(date)
      .map(({ type, value }) => [type, value]),
  );
  return `${parts.month}월 ${parts.day}일`;
}

// AI가 분석하지 못해 지운 곡 한 줄 { title, status, date, guide }. 거절 기간은 적지 않는다 (계약 §1.2)
//   모르는 deletedReason이면 제목, "삭제됨", 지운 날만. 음질을 평가하는 표현은 쓰지 않는다
export function deletedSongView(item) {
  const known = item?.deletedReason === 'AI_INPUT_REJECTED';
  return {
    title: typeof item?.title === 'string' ? item.title : '',
    status: known ? '분석하지 못해 삭제됨' : '삭제됨',
    date: formatDay(item?.deletedAt),
    guide: known ? '원본에서 MP3로 다시 내보내 올리거나 다른 파일을 올려 주세요.' : '',
  };
}

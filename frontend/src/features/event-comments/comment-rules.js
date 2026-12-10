// 공개 행사 댓글의 문구와 판단 규칙 (계약 docs/api/10_event_comments.md, NSU-192)
// 화면 없이 값만 다루는 순수 함수 (실행 테스트: node --test src/features/event-comments/comment-rules.test.js)
import { formatWait } from '../auth/api/auth-api.js';

export const BODY_MAX = 1000; // 코드 포인트 (계약 §3)
export const PAGE_SIZE = 20; // 목록 한 번에 받는 수 (계약 §5.3 기본값)
export const UNKNOWN_AUTHOR = '알 수 없는 사용자';
export const DELETED_TEXT = '삭제된 댓글입니다';

// 보내기 전 확인: 앞뒤 공백을 지우고 1~1000자. 문제가 없으면 ''. 최종 판정은 서버가 한다(§3 정규화)
export function bodyProblem(text) {
  const trimmed = String(text ?? '').trim();
  if (!trimmed) return '내용을 적어 주세요.';
  if ([...trimmed].length > BODY_MAX) return `댓글은 ${BODY_MAX}자까지 쓸 수 있어요.`;
  return '';
}

export const bodyLength = (text) => [...String(text ?? '').trim()].length;

const isObject = (value) => value !== null && typeof value === 'object' && !Array.isArray(value);
const isText = (value) => typeof value === 'string' && value.length > 0;

// 댓글 응답(계약 §4) → 화면 댓글. 모양이 다르면 null (모르는 role도 그대로 둔다)
export function toComment(data) {
  if (!isObject(data) || !isText(data.id)) return null;
  const author = isObject(data.author) ? data.author : null;
  return {
    id: data.id,
    parentId: isText(data.parentId) ? data.parentId : null,
    body: typeof data.body === 'string' ? data.body : null,
    author: author
      ? {
          role: typeof author.role === 'string' ? author.role : null,
          name: typeof author.name === 'string' && author.name ? author.name : null,
          isEventOwner: author.isEventOwner === true,
        }
      : null,
    isMine: data.isMine === true,
    isDeleted: data.isDeleted === true,
    createdAt: typeof data.createdAt === 'string' ? data.createdAt : null,
    editedAt: typeof data.editedAt === 'string' ? data.editedAt : null,
    replyCount: Number.isInteger(data.replyCount) ? data.replyCount : null,
  };
}

// 목록 응답(계약 §5) → { items, nextCursor }. 모양이 다르면 null. cursor는 해석하지 않고 그대로 둔다(§5.3)
export function toPage(data) {
  if (!isObject(data) || !Array.isArray(data.items)) return null;
  const items = data.items.map(toComment);
  if (items.some((item) => item === null)) return null;
  return { items, nextCursor: isText(data.nextCursor) ? data.nextCursor : null };
}

// 다음 페이지를 붙이되 이미 있는 댓글(id)은 빼고 붙인다 (자기가 쓴 댓글을 맨 위에 넣어 둔 경우 등)
export function appendPage(list, items) {
  const seen = new Set(list.map((c) => c.id));
  return [...list, ...items.filter((c) => !seen.has(c.id))];
}

// 작성자 이름. 이름이 없으면(프로필 삭제, 탈퇴) 고정 문구 (계약 §4.1)
export const authorName = (comment) => comment?.author?.name ?? UNKNOWN_AUTHOR;

// 작성자 옆 꼬리표: 주최자(행사 등록자), 역할 이름
export function authorTags(comment) {
  const author = comment?.author;
  if (!author) return [];
  return [
    ...(author.isEventOwner ? ['주최자'] : []),
    ...(author.role === 'ARTIST' ? ['아티스트'] : author.role === 'EVENT_PARTNER' ? ['행사 관계자'] : []),
  ];
}

// 작성자 역할로 거르기 (NSU-192 추가). 댓글 API에 역할 거르기가 없어(§5) 불러온 스레드 안에서 거른다
//   최상위 댓글의 작성자 역할만 본다. 답글은 거르지 않고 그 스레드에 그대로 둔다
//   지운 자리와 작성자를 모르는 댓글은 '전체'에서만 보인다
export const COMMENT_FILTERS = [
  { key: 'ALL', label: '전체' },
  { key: 'ARTIST', label: '아티스트' },
  { key: 'EVENT_PARTNER', label: '행사 관계자' },
];

export function filterThreads(threads, key) {
  if (key === 'ALL') return threads;
  return threads.filter((c) => !c.isDeleted && c.author?.role === key);
}

// 거른 결과가 없을 때 문구. 다음 페이지가 남았으면 더 불러와 보라고 한다
export function emptyFilterText(key, hasMore) {
  const who = COMMENT_FILTERS.find((f) => f.key === key)?.label ?? '';
  return hasMore
    ? `지금까지 불러온 댓글에는 ${who}가 쓴 댓글이 없어요. 아래 [댓글 더 보기]로 더 불러와 보세요.`
    : `${who}가 쓴 댓글이 아직 없어요.`;
}

// 내 댓글 표시 이름 (계약 §4.1): ARTIST는 활동명, EVENT_PARTNER는 소속이 있으면 소속, 없으면 담당자 이름. 없으면 null
export function myDisplayName(role, profile) {
  const pick = (value) => (typeof value === 'string' && value.trim() ? value.trim() : null);
  if (role === 'ARTIST') return pick(profile?.name);
  if (role === 'EVENT_PARTNER') return pick(profile?.organization) ?? pick(profile?.name);
  return null;
}

// 시각 → "12월 7일 오후 3:10" (한국 시간). 읽지 못하면 ''
export function formatCommentTime(isoText) {
  const date = new Date(isoText ?? '');
  if (!isoText || Number.isNaN(date.getTime())) return '';
  const parts = Object.fromEntries(
    new Intl.DateTimeFormat('en-US', {
      timeZone: 'Asia/Seoul',
      month: 'numeric',
      day: 'numeric',
      hour: 'numeric',
      minute: '2-digit',
      hour12: false,
    })
      .formatToParts(date)
      .map(({ type, value }) => [type, value]),
  );
  const hour = Number(parts.hour) % 24;
  return `${parts.month}월 ${parts.day}일 ${hour < 12 ? '오전' : '오후'} ${hour % 12 || 12}:${parts.minute}`;
}

// 긴 댓글은 접어서 보인다 (계약 §3: 줄 수 제한 없음). 다섯 줄이나 250자를 넘으면 접음
export function isLongBody(body) {
  const text = String(body ?? '');
  return text.split('\n').length > 5 || [...text].length > 250;
}

// 접은 댓글에 보일 앞부분: 다섯 줄, 250자까지. 잘렸으면 끝에 … 를 붙인다
export function bodyPreview(body) {
  const text = String(body ?? '');
  if (!isLongBody(text)) return text;
  const lines = text.split('\n').slice(0, 5).join('\n');
  return `${[...lines].slice(0, 250).join('').trimEnd()}…`;
}

// 실패 → 화면 안내 { message, action }
//   action: 'reload'(목록을 새로 불러옴) · 'keep'(입력을 그대로 둠) · 'login' · 'profile' · null
const ERRORS = {
  IDENTITY_VERIFICATION_REQUIRED: [
    'keep',
    '댓글은 실명 본인확인을 마친 아티스트만 쓸 수 있어요. 마이페이지 프로필 메뉴의 검증 현황에서 먼저 받아 주세요.',
  ],
  PROFILE_REQUIRED: ['profile', '프로필을 저장해야 댓글을 쓸 수 있어요. 댓글에는 프로필의 이름이 보여요.'],
  ACCESS_DENIED: ['keep', '이 계정은 지금 댓글을 쓰거나 고칠 수 없어요.'],
  // 시연 서버 쓰기 차단 (00 §8, NSU-158): 허용 목록 밖 계정은 쓰기·답글·수정·삭제가 모두 막힌다
  DEMO_WRITE_NOT_ALLOWED: ['keep', '시연 서버에서는 팀 계정만 댓글을 쓰고 고칠 수 있어요. 댓글은 볼 수 있어요.'],
  EVENT_NOT_FOUND: [null, '볼 수 없는 행사예요. 댓글을 불러오거나 쓸 수 없어요.'],
  COMMENT_NOT_FOUND: ['reload', '볼 수 없는 댓글이에요. 목록을 새로 불러왔어요.'],
  COMMENT_NOT_REPLYABLE: ['reload', '답글을 달 수 없는 댓글이에요. 목록을 새로 불러왔어요.'],
  COMMENT_BUSY: ['keep', '잠시 뒤 다시 시도해 주세요.'],
  VALIDATION_ERROR: ['keep', `댓글은 1~${BODY_MAX}자로 적어 주세요.`],
  INVALID_EVENT_ID: [null, '볼 수 없는 행사예요. 댓글을 불러오거나 쓸 수 없어요.'],
  INVALID_COMMENT_ID: ['reload', '볼 수 없는 댓글이에요. 목록을 새로 불러왔어요.'],
  AUTHENTICATION_REQUIRED: ['login', '로그인 시간이 지났어요. 다시 로그인해 주세요.'],
  TOO_MANY_REQUESTS: ['keep', '요청이 너무 많아요. 잠시 뒤에 다시 보내 주세요.'],
  INVALID_RESPONSE: ['reload', '서버 응답을 읽지 못했어요. 목록을 새로 불러왔어요.'],
};
// 쓰기 요청의 응답을 받지 못함: 다시 보내지 않고 목록을 새로 불러 저장됐는지 확인한다 (계약 §6)
const WRITE_LOST = [
  'reload',
  '응답을 받지 못했어요. 저장됐는지 확인하려고 목록을 새로 불러왔어요. 같은 댓글이 두 번 보이면 하나를 지워 주세요.',
];
const READ_FAILED = [null, '댓글을 불러오지 못했어요. 잠시 뒤 다시 불러와 주세요.'];

// phase: 'read'(목록) · 'write'(쓰기, 답글, 수정, 삭제)
export function commentErrorOf({ code, retryAfterSeconds = null } = {}, phase = 'write') {
  if (code === 'TOO_MANY_REQUESTS' && retryAfterSeconds) {
    return { action: 'keep', message: `요청이 너무 많아요. ${formatWait(retryAfterSeconds)} 뒤에 다시 보낼 수 있어요. 적은 내용은 그대로 있어요.` };
  }
  const known = ERRORS[code];
  if (known) return { action: known[0], message: known[1] };
  const [action, message] = phase === 'read' ? READ_FAILED : WRITE_LOST;
  return { action, message };
}

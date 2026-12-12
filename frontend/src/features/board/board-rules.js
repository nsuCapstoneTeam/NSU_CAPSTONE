// 자유게시판의 값 모양과 판단 규칙 (계약 docs/api/14_board_posts.md, NSU-264)
// 화면 없이 값만 다루는 순수 함수 (실행 테스트: node --test src/features/board/board-rules.test.js)
import { formatWait } from '../auth/api/auth-api.js';

export { myDisplayName } from '../event-comments/comment-rules.js';

export const TITLE_MAX = 100; // 코드 포인트 (계약 §3)
export const BODY_MAX = 3000; // 코드 포인트 (계약 §3)
export const QUERY_MAX = 100; // 검색어 코드 포인트 (계약 §13.4)
export const PAGE_SIZE = 20; // 목록 한 번에 받는 수 (계약 §13.1 기본값)
export const UNKNOWN_AUTHOR = '알 수 없는 사용자';

// 분류 (계약 §3). 서버 값 ↔ 화면 이름
export const CATEGORIES = [
  { key: 'RECRUITMENT', label: '모집' },
  { key: 'FREE', label: '자유' },
];
// 목록 탭: 전체는 category를 보내지 않음
export const CATEGORY_TABS = [{ key: null, label: '전체' }, ...CATEGORIES];
// 모르는 분류가 와도 깨지지 않게 (계약 §4 "분류는 늘어날 수 있다")
export const categoryLabel = (key) => CATEGORIES.find((c) => c.key === key)?.label ?? '기타';

const isObject = (value) => value !== null && typeof value === 'object' && !Array.isArray(value);
const isText = (value) => typeof value === 'string' && value.length > 0;

// 게시글 응답(계약 §4) → 화면 게시글. 모양이 다르면 null
//   editable: 응답에 editedAt 키가 있는지. 없으면(수정 기능 전 서버로 되돌린 동안) [수정]을 숨김 (§14.4)
export function toPost(data) {
  if (!isObject(data) || !isText(data.id) || typeof data.title !== 'string' || typeof data.body !== 'string') return null;
  const author = isObject(data.author) ? data.author : {};
  return {
    id: data.id,
    category: typeof data.category === 'string' ? data.category : null,
    title: data.title,
    body: data.body,
    author: {
      role: typeof author.role === 'string' ? author.role : null,
      name: isText(author.name) ? author.name : null,
    },
    isMine: data.isMine === true,
    createdAt: typeof data.createdAt === 'string' ? data.createdAt : null,
    editedAt: typeof data.editedAt === 'string' ? data.editedAt : null,
    editable: Object.hasOwn(data, 'editedAt'),
  };
}

// 목록 응답(계약 §13.1) → { items, nextCursor }. 모양이 다르면 null. cursor는 해석하지 않음
export function toPage(data) {
  if (!isObject(data) || !Array.isArray(data.items)) return null;
  const items = data.items.map(toPost);
  if (items.some((item) => item === null)) return null;
  return { items, nextCursor: isText(data.nextCursor) ? data.nextCursor : null };
}

// 다음 쪽을 붙이되 이미 있는 글(id)은 빼고 붙임
export function appendPage(list, items) {
  const seen = new Set(list.map((p) => p.id));
  return [...list, ...items.filter((p) => !seen.has(p.id))];
}

// 제어 문자(줄바꿈·탭 포함)와 줄·문단 구분자는 서버가 거절하므로 검색어에서는 빈칸으로 바꿈 (§13.4)
const isBreaking = (ch) => {
  const code = ch.codePointAt(0);
  return code < 0x20 || (code >= 0x7f && code <= 0x9f) || code === 0x2028 || code === 0x2029;
};
// 앞뒤에서 지우는 공백: 일반 공백 + 폭 없는 공백 (계약 05 §2)
const EDGE_SPACE = /^[\s\u200B\u2060\uFEFF]+|[\s\u200B\u2060\uFEFF]+$/g;

// 검색어 정리: 앞뒤 공백을 지우고 100자까지. 비면 null (q를 빼고 보냄, §13.4)
export function searchTerm(text) {
  const cleaned = [...String(text ?? '')].map((ch) => (isBreaking(ch) ? ' ' : ch)).join('').replace(EDGE_SPACE, '');
  if (!cleaned) return null;
  return [...cleaned].slice(0, QUERY_MAX).join('').replace(EDGE_SPACE, '');
}

// 목록 주소 (§13.1·§13.4). 값은 URLSearchParams.set으로 넣어 +, &, % 도 글자로 보냄
export function listPath({ category = null, q = null, cursor = null, size = PAGE_SIZE } = {}) {
  const params = new URLSearchParams();
  params.set('size', String(size));
  if (category) params.set('category', category);
  if (q) params.set('q', q);
  if (cursor) params.set('cursor', cursor);
  return `/api/v1/board-posts?${params}`;
}

// 입력칸 글자 수 제한: 코드포인트로 셈 (HTML maxLength는 UTF-16 단위라 이모지가 든 글을 서버보다 일찍 막음, §3)
export function clipCodePoints(text, max) {
  const value = String(text ?? '');
  if (value.length <= max) return value;
  const points = [...value];
  return points.length <= max ? value : points.slice(0, max).join('');
}

// 보낼 본문: 앞뒤 공백을 지운 세 필드 (최종 정리는 서버, §3)
export const requestBody = ({ category, title, body }) => ({
  category,
  title: String(title ?? '').trim(),
  body: String(body ?? '').trim(),
});

// 보내기 전 확인. 문제가 없으면 ''
export function formProblem({ title, body }) {
  const t = String(title ?? '').trim();
  const b = String(body ?? '').trim();
  if (!t) return '제목을 적어 주세요.';
  if ([...t].length > TITLE_MAX) return `제목은 ${TITLE_MAX}자까지 쓸 수 있어요.`;
  if (!b) return '내용을 적어 주세요.';
  if ([...b].length > BODY_MAX) return `내용은 ${BODY_MAX}자까지 쓸 수 있어요.`;
  return '';
}

// 작성자 이름. 없으면(프로필 삭제, 탈퇴) 고정 문구 (§4.1)
export const authorName = (post) => post?.author?.name ?? UNKNOWN_AUTHOR;
// [수정]은 내 글이고 응답에 editedAt 키가 있을 때만 (§14.4)
export const canEdit = (post) => Boolean(post?.isMine && post.editable);

// 날짜 → "2026-12-07" (한국 날짜). 체험 글은 이미 이 모양. 읽지 못하면 ''
export function postDate(text) {
  if (typeof text !== 'string') return '';
  if (/^\d{4}-\d{2}-\d{2}$/.test(text)) return text;
  const date = new Date(text);
  if (Number.isNaN(date.getTime())) return '';
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit', day: '2-digit' }).format(date);
}

// 응답을 받지 못했거나 서버 오류(5xx): 같은 요청을 다시 보내도 되는 실패 (§5, §6, §14.4)
export const isRetryable = (error) => error?.code === 'NETWORK_ERROR' || (error?.status ?? 0) >= 500;

// 실패 → 화면 안내 { action, message }
//   phase: 'read'(목록) · 'detail'(상세) · 'create'(작성) · 'update'(수정) · 'delete'(삭제)
//   action: 'login' · 'profile'(내 프로필로) · 'identity'(본인확인으로) · 'gone'(목록에서 뺌)
//           · 'settled'(작성 키 확정, 키를 버림) · 'retry'([다시 시도]) · 'keep'(입력을 그대로 둠)
const WRITE_ERRORS = {
  AUTHENTICATION_REQUIRED: ['login', '로그인 시간이 지났어요. 다시 로그인해 주세요.'],
  DEMO_WRITE_NOT_ALLOWED: ['keep', '시연 서버에서는 팀 계정만 글을 쓰고 고칠 수 있어요. 글은 볼 수 있어요.'],
  IDENTITY_VERIFICATION_REQUIRED: [
    'identity',
    '게시글은 실명 본인확인을 마친 아티스트만 쓸 수 있어요. 마이페이지 프로필 메뉴의 검증 현황에서 먼저 받아 주세요.',
  ],
  PROFILE_REQUIRED: ['profile', '프로필을 저장해야 글을 쓸 수 있어요. 게시글에는 프로필의 이름이 보여요.'],
  VALIDATION_ERROR: ['keep', `제목은 1~${TITLE_MAX}자, 내용은 1~${BODY_MAX}자로 적어 주세요. 제목에는 탭이나 줄바꿈을 넣을 수 없어요.`],
  INVALID_BOARD_POST_ID: ['gone', '이미 지운 글이에요.'],
  BOARD_POST_NOT_FOUND: ['gone', '이미 지운 글이에요.'],
  IDEMPOTENCY_KEY_REUSED: ['settled', '이미 저장된 글이 있어요. 필요 없으면 아래에서 그 글을 지워 주세요.'],
  // 기다리는 사이 화면이 닫혔거나 계정이 바뀌어 다시 보내기를 멈춤. 작성은 저장됐을 수 있어 잠근 채로 둠
  STOPPED: ['retry', '보내기를 멈췄어요. 글이 이미 저장됐을 수 있어 내용을 잠갔어요. [다시 시도]를 누르면 같은 글로 확인해요.'],
  TOO_MANY_REQUESTS: ['keep', '요청이 너무 많아요. 잠시 뒤 [다시 시도]를 눌러 주세요. 적은 내용은 그대로 있어요.'],
};
const ACCESS_DENIED = {
  create: '이 계정은 지금 글을 쓸 수 없어요.',
  update: '글을 고칠 수 없어요.',
  delete: '이 글을 지울 수 없어요.',
};
const LOST = {
  create: '응답을 받지 못했어요. 글이 이미 저장됐을 수 있어 내용을 잠갔어요. [다시 시도]를 누르면 같은 글로 확인해요.',
  update: '응답을 받지 못했어요. [다시 시도]를 누르면 같은 내용으로 다시 보내요.',
  delete: '응답을 받지 못했어요. [다시 시도]를 눌러 다시 지워 주세요.',
};

// 작성이 앞선 시도에서 저장됐을 수 있어 잠갔을 때 덧붙이는 문장 (§5)
export const LOCKED_SUFFIX = '앞서 보낸 글이 이미 저장됐을 수 있어 내용을 잠갔어요. [다시 시도]를 누르면 같은 글로 확인해요.';

export function boardErrorOf(error = {}, phase = 'read') {
  const { code, retryAfterSeconds = null } = error;
  if (phase === 'read' || phase === 'detail') {
    if (code === 'AUTHENTICATION_REQUIRED') return { action: 'login', message: WRITE_ERRORS.AUTHENTICATION_REQUIRED[1] };
    if (phase === 'detail' && (code === 'BOARD_POST_NOT_FOUND' || code === 'INVALID_BOARD_POST_ID')) {
      return { action: 'gone', message: '볼 수 없는 글이에요. 지워졌을 수 있어요.' };
    }
    if (phase === 'read' && code === 'VALIDATION_ERROR') return { action: 'keep', message: '검색어를 다시 확인해 주세요.' };
    return { action: 'retry', message: '게시글을 불러오지 못했어요. 잠시 뒤 다시 불러와 주세요.' };
  }
  if (code === 'TOO_MANY_REQUESTS' && retryAfterSeconds) {
    return { action: 'keep', message: `요청이 너무 많아요. ${formatWait(retryAfterSeconds)} 뒤에 [다시 시도]를 눌러 주세요. 적은 내용은 그대로 있어요.` };
  }
  if (code === 'ACCESS_DENIED') return { action: 'keep', message: ACCESS_DENIED[phase] };
  if (phase !== 'create' && code === 'STOPPED') {
    return { action: 'keep', message: '보내기를 멈췄어요. 다시 시도해 주세요.' };
  }
  const known = WRITE_ERRORS[code];
  if (known) return { action: known[0], message: known[1] };
  if (isRetryable(error)) return { action: 'retry', message: LOST[phase] };
  // 이 계약에 없는 응답(서버를 되돌린 동안의 405 등): 다시 보내지 않고 입력을 둠 (§14.4)
  return { action: 'keep', message: phase === 'update' ? '지금은 고칠 수 없어요.' : '지금은 처리할 수 없어요. 잠시 뒤 다시 시도해 주세요.' };
}

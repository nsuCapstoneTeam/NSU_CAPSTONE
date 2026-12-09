// 공개 행사 댓글 API 창구 (계약 docs/api/10_event_comments.md, NSU-192)
// 화면은 이 파일의 함수만 부릅니다. 실패하면 CommentsApiError를 던지고, code로 어떤 실패인지 구분합니다.
// 요청은 한 번만 보냅니다. 쓰기는 멱등 키가 없어 다시 보내면 댓글이 하나 더 생기므로(§6), 여기서 다시 보내지 않습니다.
// 서버 모드는 행사 API처럼 VITE_AUTH_API=server일 때, 체험 모드는 이 탭의 메모리에만 둡니다(새로고침하면 사라짐).
import { errorCodeOf, parseRetryAfter } from '../auth/api/auth-api.js';
import { PAGE_SIZE, myDisplayName, toComment, toPage } from './comment-rules.js';

const TIMEOUT_MS = 15000;

export class CommentsApiError extends Error {
  constructor(code, status = 0, retryAfterSeconds = null) {
    super(code);
    this.name = 'CommentsApiError';
    this.code = code;
    this.status = status;
    this.retryAfterSeconds = retryAfterSeconds;
  }
}

function parseJson(text) {
  if (!text) return null;
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

const enc = encodeURIComponent;
// 목록 주소: 첫 페이지는 cursor 없이. cursor는 받은 값을 그대로 넣는다 (§5.3)
const pageQuery = (cursor) => `?size=${PAGE_SIZE}${cursor ? `&cursor=${enc(cursor)}` : ''}`;

function createServerApi({ fetchImpl, authHeader, timeoutMs }) {
  async function request(method, path, { body, shape } = {}) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    let response;
    let text;
    try {
      response = await fetchImpl(path, {
        method,
        headers: { ...(body === undefined ? {} : { 'Content-Type': 'application/json' }), ...authHeader() },
        body: body === undefined ? undefined : JSON.stringify(body),
        signal: controller.signal,
      });
      text = await response.text();
    } catch {
      throw new CommentsApiError('NETWORK_ERROR');
    } finally {
      clearTimeout(timer);
    }
    const data = parseJson(text);
    if (!response.ok) {
      const code =
        response.status === 401 ? 'AUTHENTICATION_REQUIRED' : response.status === 400 && !data?.code ? 'VALIDATION_ERROR' : errorCodeOf(data, response.status);
      throw new CommentsApiError(code, response.status, parseRetryAfter(response.headers?.get('retry-after') ?? undefined));
    }
    if (!shape) return null;
    const value = shape(data);
    if (value === null) throw new CommentsApiError('INVALID_RESPONSE', response.status);
    return value;
  }

  return {
    mode: 'server',
    listThreads: (eventId, cursor) => request('GET', `/api/v1/events/${enc(eventId)}/comments${pageQuery(cursor)}`, { shape: toPage }),
    listReplies: (commentId, cursor) => request('GET', `/api/v1/comments/${enc(commentId)}/replies${pageQuery(cursor)}`, { shape: toPage }),
    create: (eventId, text) => request('POST', `/api/v1/events/${enc(eventId)}/comments`, { body: { body: text }, shape: toComment }),
    reply: (commentId, text) => request('POST', `/api/v1/comments/${enc(commentId)}/replies`, { body: { body: text }, shape: toComment }),
    update: (commentId, text) => request('PUT', `/api/v1/comments/${enc(commentId)}`, { body: { body: text }, shape: toComment }),
    remove: (commentId) => request('DELETE', `/api/v1/comments/${enc(commentId)}`),
    // 내 프로필(댓글 표시 이름을 만드는 값, §4.1). 프로필이 없으면 이름 칸이 null인 빈 값이 온다(05 §1, 09 §1)
    myProfile: (role) =>
      request('GET', role === 'EVENT_PARTNER' ? '/api/v1/me/event-partner-profile' : '/api/v1/me/artist-profile', {
        shape: (data) => (data !== null && typeof data === 'object' && !Array.isArray(data) ? data : null),
      }),
  };
}

// ── 체험 모드: 이 탭의 메모리에만 둔다. 서버와 같은 정렬·자리 규칙을 흉내 낸다 ──────────
// 예시 댓글은 지어낸 것이다. 행사 찾기의 예시 행사마다 처음 열 때 두 개(하나는 답글 하나)를 만든다
function createDemoApi({ now, newId, myProfile, myRole, myUserId }) {
  const store = new Map(); // eventId → [댓글 행]
  const rowsOf = (eventId) => {
    if (!store.has(eventId)) {
      const at = (minutes) => new Date(now().getTime() - minutes * 60000).toISOString();
      const first = { id: newId(), parentId: null, eventId, body: '리허설은 몇 시부터 할 수 있나요?', author: { role: 'ARTIST', name: '예시 아티스트', isEventOwner: false }, ownerId: null, deleted: false, createdAt: at(90), editedAt: null };
      const reply = { id: newId(), parentId: first.id, eventId, body: '공연 2시간 전부터 30분 동안 할 수 있어요.', author: { role: 'EVENT_PARTNER', name: '예시 주최 단체', isEventOwner: true }, ownerId: null, deleted: false, createdAt: at(60), editedAt: null };
      const second = { id: newId(), parentId: null, eventId, body: '음향 장비는 행사 측에서 준비하나요?', author: { role: 'EVENT_PARTNER', name: '다른 행사 관계자', isEventOwner: false }, ownerId: null, deleted: false, createdAt: at(30), editedAt: null };
      store.set(eventId, [first, reply, second]);
    }
    return store.get(eventId);
  };
  const all = () => [...store.values()].flat();
  const findRow = (id) => {
    const row = all().find((r) => r.id === id);
    if (!row) throw new CommentsApiError('COMMENT_NOT_FOUND', 404);
    return row;
  };
  const liveReplies = (row) => rowsOf(row.eventId).filter((r) => r.parentId === row.id && !r.deleted);
  const view = (row) =>
    toComment({
      id: row.id,
      parentId: row.parentId,
      body: row.deleted ? null : row.body,
      author: row.deleted ? null : row.author,
      isMine: !row.deleted && isMineRow(row),
      isDeleted: row.deleted,
      createdAt: row.createdAt,
      editedAt: row.deleted ? null : row.editedAt,
      replyCount: row.parentId ? null : liveReplies(row).length,
    });
  const page = (rows) => ({ items: rows.map(view), nextCursor: null });
  const write = (text) => {
    const trimmed = String(text ?? '').trim();
    if (!trimmed || [...trimmed].length > 1000) throw new CommentsApiError('VALIDATION_ERROR', 400);
    return trimmed;
  };
  // 내 댓글인지는 작성할 때의 계정으로 정한다. 같은 탭에서 다른 계정으로 들어오면 내 댓글이 아니다
  const isMineRow = (row) => row.ownerId !== null && row.ownerId === myUserId();
  // 작성자 이름은 서버처럼 내 프로필에서 만든다 (§4.1: 행사 관계자는 소속을 먼저)
  const me = () => ({ role: myRole(), name: myDisplayName(myRole(), myProfile()), isEventOwner: false });

  return {
    mode: 'demo',
    async listThreads(eventId) {
      const tops = rowsOf(eventId).filter((r) => !r.parentId && (!r.deleted || liveReplies(r).length > 0));
      return page([...tops].sort((a, b) => b.createdAt.localeCompare(a.createdAt)));
    },
    async listReplies(commentId) {
      const row = findRow(commentId);
      if (row.parentId) return page([]);
      return page(liveReplies(row).sort((a, b) => a.createdAt.localeCompare(b.createdAt)));
    },
    async create(eventId, text) {
      const row = { id: newId(), parentId: null, eventId, body: write(text), author: me(), ownerId: myUserId(), deleted: false, createdAt: now().toISOString(), editedAt: null };
      rowsOf(eventId).push(row);
      return view(row);
    },
    async reply(commentId, text) {
      const parent = findRow(commentId);
      if (parent.parentId || parent.deleted) throw new CommentsApiError('COMMENT_NOT_REPLYABLE', 409);
      const row = { id: newId(), parentId: parent.id, eventId: parent.eventId, body: write(text), author: me(), ownerId: myUserId(), deleted: false, createdAt: now().toISOString(), editedAt: null };
      rowsOf(parent.eventId).push(row);
      return view(row);
    },
    async update(commentId, text) {
      const row = findRow(commentId);
      if (row.deleted) throw new CommentsApiError('COMMENT_NOT_FOUND', 404);
      if (!isMineRow(row)) throw new CommentsApiError('ACCESS_DENIED', 403);
      const next = write(text);
      if (next !== row.body) {
        row.body = next;
        row.editedAt = now().toISOString();
      }
      return view(row);
    },
    async remove(commentId) {
      const row = findRow(commentId);
      if (row.deleted) return null;
      if (!isMineRow(row)) throw new CommentsApiError('ACCESS_DENIED', 403);
      row.deleted = true;
      return null;
    },
    async myProfile() {
      return myProfile();
    },
  };
}

export function createCommentsApi({
  mode = 'demo',
  fetchImpl = (...args) => fetch(...args),
  authHeader = () => ({}),
  timeoutMs = TIMEOUT_MS,
  now = () => new Date(),
  newId = () => crypto.randomUUID(),
  myProfile = () => ({ name: '나', organization: null }),
  myRole = () => 'ARTIST',
  myUserId = () => 'me',
} = {}) {
  return mode === 'server'
    ? createServerApi({ fetchImpl, authHeader, timeoutMs })
    : createDemoApi({ now, newId, myProfile, myRole, myUserId });
}

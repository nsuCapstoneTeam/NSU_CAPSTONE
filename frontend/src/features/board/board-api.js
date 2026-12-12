// 자유게시판 API 창구 (계약 docs/api/14_board_posts.md, NSU-264)
// 화면은 이 파일의 함수만 부릅니다. 실패하면 BoardApiError를 던지고, code로 어떤 실패인지 구분합니다.
//   - server: VITE_AUTH_API=server일 때. 로그인 토큰을 붙이고, 작성에는 작성 키(Idempotency-Key)를 붙임
//   - demo: 체험 모드. 지금처럼 이 브라우저(localStorage)의 글을 씀
// 작성·수정·삭제는 응답을 못 받거나 5xx면 1·2·4초 뒤 3번까지 같은 요청을 다시 보냄 (§5, §6, §14.4)
// 다시 보낸 끝에 실패하면 오류에 uncertain: true를 붙임 (앞선 시도가 응답을 잃었거나 5xx라 저장됐을 수 있음)
import { errorCodeOf, parseRetryAfter } from '../auth/api/auth-api.js';
import { isRetryable, listPath, toPage, toPost } from './board-rules.js';

const TIMEOUT_MS = 15000;

export class BoardApiError extends Error {
  constructor(code, status = 0, { retryAfterSeconds = null, postId = null } = {}) {
    super(code);
    this.name = 'BoardApiError';
    this.code = code;
    this.status = status;
    this.retryAfterSeconds = retryAfterSeconds;
    // 422 IDEMPOTENCY_KEY_REUSED: 같은 키로 이미 저장된 글 (§7.2)
    this.postId = postId;
    // 앞선 시도 가운데 응답을 잃었거나 5xx인 것이 있어, 그 요청이 저장됐을 수 있음
    this.uncertain = false;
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
const postPath = (id) => `/api/v1/board-posts/${enc(id)}`;

function createServerApi({ fetchImpl, authHeader, accountOf, sleep, retryDelays, timeoutMs }) {
  async function request(method, path, { body, headers = {} } = {}) {
    const auth = authHeader();
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    let response;
    let text;
    try {
      response = await fetchImpl(path, {
        method,
        headers: { ...auth, ...(body === undefined ? {} : { 'Content-Type': 'application/json' }), ...headers },
        body: body === undefined ? undefined : JSON.stringify(body),
        signal: controller.signal,
      });
    } catch {
      clearTimeout(timer);
      throw new BoardApiError('NETWORK_ERROR');
    }
    // 상태는 받았는데 본문을 읽다 끊기면 본문 없이 상태로 판정 (4xx를 응답 없음으로 바꿔 다시 보내지 않게)
    try {
      text = await response.text();
    } catch {
      text = '';
    } finally {
      clearTimeout(timer);
    }
    const data = parseJson(text);
    if (!response.ok) {
      // code 없는 400(Spring ProblemDetail)은 입력 오류, 401은 로그인 만료, 429는 요청 한도
      const code =
        response.status === 401
          ? 'AUTHENTICATION_REQUIRED'
          : response.status === 400 && !data?.code
            ? 'VALIDATION_ERROR'
            : response.status === 429 && !data?.code
              ? 'TOO_MANY_REQUESTS'
              : errorCodeOf(data, response.status);
      throw new BoardApiError(code, response.status, {
        retryAfterSeconds: parseRetryAfter(response.headers?.get('retry-after') ?? undefined),
        postId: typeof data?.postId === 'string' && data.postId ? data.postId : null,
      });
    }
    return data;
  }

  // 응답을 못 받거나 5xx면 간격을 늘려 다시 보냄
  // onRetry(n, total): n번째로 다시 보낼 때 (화면 표시용)
  // 기다린 뒤 다시 보내기 직전에 멈춤 → STOPPED
  //   - shouldContinue()가 false: 화면이 닫힘
  //   - 지금 토큰의 계정(accountOf)이 처음 보낼 때와 다름: 다른 계정의 토큰으로 보내지 않음
  //   토큰만 새로 받은 같은 계정은 계속 보냄. 보낼 때마다 지금 로그인 헤더를 씀
  async function withRetry(send, { onRetry = () => {}, shouldContinue = () => true } = {}) {
    let uncertain = false;
    const owner = accountOf();
    for (let attempt = 0; ; attempt += 1) {
      try {
        return await send();
      } catch (error) {
        if (isRetryable(error)) uncertain = true;
        if (!isRetryable(error) || attempt >= retryDelays.length) {
          if (error instanceof BoardApiError) error.uncertain = uncertain;
          throw error;
        }
        onRetry(attempt + 1, retryDelays.length);
        await sleep(retryDelays[attempt]);
        if (!shouldContinue() || accountOf() !== owner) {
          const stopped = new BoardApiError('STOPPED');
          stopped.uncertain = true;
          throw stopped;
        }
      }
    }
  }

  const readPost = (data) => {
    const post = toPost(data);
    if (!post) throw new BoardApiError('INVALID_RESPONSE');
    return post;
  };

  return {
    mode: 'server',
    // 목록·검색 (§13.1·§13.4): category·q는 첫 쪽과 다음 쪽이 같아야 함
    async list({ category = null, q = null, cursor = null } = {}) {
      const page = toPage(await request('GET', listPath({ category, q, cursor })));
      if (!page) throw new BoardApiError('INVALID_RESPONSE');
      return page;
    },
    async detail(id) {
      return readPost(await request('GET', postPath(id)));
    },
    // 작성: 201이면 글 (모양이 달라도 저장은 됐으므로 post: null로 성공)
    async create(body, { key, onRetry, shouldContinue } = {}) {
      const data = await withRetry(() => request('POST', '/api/v1/board-posts', { body, headers: { 'Idempotency-Key': key } }), {
        onRetry,
        shouldContinue,
      });
      return { post: toPost(data), saved: true };
    },
    // 수정 (§14): 같은 본문을 다시 보내도 결과가 같음
    async update(id, body, { onRetry, shouldContinue } = {}) {
      const data = await withRetry(() => request('PUT', postPath(id), { body }), { onRetry, shouldContinue });
      return { post: toPost(data), saved: true };
    },
    // 삭제 (§6): 다시 지워도 204
    async remove(id, { onRetry, shouldContinue } = {}) {
      await withRetry(() => request('DELETE', postPath(id)), { onRetry, shouldContinue });
      return { saved: true };
    },
    // 내 프로필(게시글 표시 이름을 만드는 값, §4.1)
    myProfile: (role) =>
      request('GET', role === 'EVENT_PARTNER' ? '/api/v1/me/event-partner-profile' : '/api/v1/me/artist-profile'),
  };
}

// ── 체험 모드: 이 브라우저의 글(app.jsx의 posts)을 서버 응답 모양으로 보여 줌 ──────────
// 체험 글 모양: { id, type: '모집'|'자유', title, body, author, owner, date, editedAt? }
//   posts(): 지금 글 목록, setPosts(next): 저장 (브라우저 저장에 성공하면 true)
//   me(): { id, name } 지금 체험 프로필
const DEMO_TYPE = { RECRUITMENT: '모집', FREE: '자유' };
const demoCategory = (type) => (type === '자유' ? 'FREE' : 'RECRUITMENT');

export function createDemoBoardApi({ posts, setPosts, me, now = () => new Date() }) {
  const view = (p) =>
    toPost({
      id: p.id,
      category: demoCategory(p.type),
      title: p.title,
      body: p.body,
      author: { role: null, name: p.author || null },
      isMine: p.owner === me().id,
      createdAt: p.date ?? null,
      editedAt: p.editedAt ?? null,
    });
  const find = (id) => {
    const post = posts().find((p) => p.id === id);
    if (!post) throw new BoardApiError('BOARD_POST_NOT_FOUND', 404);
    return post;
  };
  return {
    mode: 'demo',
    // 분류와 검색어(제목·내용·작성자, 대소문자 무시)로 거름. 한 번에 모두 줌
    async list({ category = null, q = null } = {}) {
      const term = (q ?? '').toLowerCase();
      const items = posts()
        .filter((p) => !category || demoCategory(p.type) === category)
        .filter((p) => `${p.title} ${p.body} ${p.author}`.toLowerCase().includes(term))
        .map(view);
      return { items, nextCursor: null };
    },
    async detail(id) {
      return view(find(id));
    },
    async create(body) {
      const { id, name } = me();
      const post = {
        id: crypto.randomUUID(),
        type: DEMO_TYPE[body.category] ?? '모집',
        title: body.title,
        body: body.body,
        owner: id,
        author: name,
        date: now().toISOString().slice(0, 10),
      };
      const saved = setPosts([post, ...posts()]);
      return { post: view(post), saved };
    },
    async update(postId, body) {
      const current = find(postId);
      if (current.owner !== me().id) throw new BoardApiError('ACCESS_DENIED', 403);
      const type = DEMO_TYPE[body.category] ?? current.type;
      const changed = type !== current.type || body.title !== current.title || body.body !== current.body;
      const next = changed ? { ...current, type, title: body.title, body: body.body, editedAt: now().toISOString() } : current;
      const saved = setPosts(posts().map((p) => (p.id === postId ? next : p)));
      return { post: view(next), saved };
    },
    async remove(postId) {
      const current = posts().find((p) => p.id === postId);
      if (!current) return { saved: true };
      if (current.owner !== me().id) throw new BoardApiError('ACCESS_DENIED', 403);
      return { saved: setPosts(posts().filter((p) => p.id !== postId)) };
    },
    async myProfile() {
      return { name: me().name, organization: null };
    },
  };
}

export function createBoardApi({
  fetchImpl = (...args) => fetch(...args),
  authHeader = () => ({}),
  // 지금 로그인 토큰의 계정 ID (다시 보내기 전에 비교, 모르면 null)
  accountOf = () => null,
  sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms)),
  retryDelays = [1000, 2000, 4000],
  timeoutMs = TIMEOUT_MS,
} = {}) {
  return createServerApi({ fetchImpl, authHeader, accountOf, sleep, retryDelays, timeoutMs });
}

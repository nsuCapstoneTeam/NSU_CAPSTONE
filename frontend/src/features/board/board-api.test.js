// 자유게시판 API 창구 테스트 (실행: node --test src/features/board/board-api.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { BoardApiError, createBoardApi, createDemoBoardApi } from './board-api.js';

const ID = '01a24ee2-6a98-7c4e-9b21-3f6d8a0e5c17';
const KEY = '3b9d6f2a-8c41-4e57-a0d3-7e2f19c4b685';
const POST = {
  id: ID,
  category: 'FREE',
  title: '제목',
  body: '내용',
  author: { role: 'ARTIST', name: '밴드 봄비' },
  isMine: true,
  createdAt: '2026-12-07T14:03:11+09:00',
  editedAt: null,
};
const BODY = { category: 'FREE', title: '제목', body: '내용' };

function fakeFetch(...responses) {
  const calls = [];
  const fetchImpl = async (path, init) => {
    calls.push({ path, ...init, body: init.body === undefined ? undefined : JSON.parse(init.body) });
    const next = responses.shift();
    if (next instanceof Error) throw next;
    const { status = 200, body, headers = {} } = next;
    return {
      ok: status >= 200 && status < 300,
      status,
      headers: { get: (name) => headers[name.toLowerCase()] ?? null },
      text: async () => (body === undefined ? '' : JSON.stringify(body)),
    };
  };
  return { fetchImpl, calls };
}
let token = 'Bearer t';
function api(fetchImpl, waits = []) {
  return createBoardApi({
    fetchImpl,
    authHeader: () => ({ Authorization: token }),
    sleep: async (ms) => waits.push(ms),
  });
}
async function rejectsWith(promise, code, extra = {}) {
  await assert.rejects(promise, (error) => {
    assert.ok(error instanceof BoardApiError);
    assert.equal(error.code, code);
    for (const [k, v] of Object.entries(extra)) assert.equal(error[k], v);
    return true;
  });
}

describe('서버 창구: 목록·상세', () => {
  it('분류·검색어·cursor를 주소에 넣고 쪽을 돌려준다', async () => {
    const { fetchImpl, calls } = fakeFetch({ body: { items: [POST], nextCursor: 'n1' } });
    const page = await api(fetchImpl).list({ category: 'FREE', q: '봄비', cursor: 'c1' });
    const url = new URL(calls[0].path, 'http://x');
    assert.equal(url.searchParams.get('q'), '봄비');
    assert.equal(url.searchParams.get('cursor'), 'c1');
    assert.equal(calls[0].headers.Authorization, 'Bearer t');
    assert.equal(page.items[0].id, ID);
    assert.equal(page.nextCursor, 'n1');
  });
  it('모양이 다르면 INVALID_RESPONSE', async () => {
    const { fetchImpl } = fakeFetch({ body: { items: 'x' } });
    await rejectsWith(api(fetchImpl).list(), 'INVALID_RESPONSE');
  });
  it('code 없는 400은 VALIDATION_ERROR, 401은 AUTHENTICATION_REQUIRED', async () => {
    const { fetchImpl } = fakeFetch({ status: 400, body: { title: 'Bad Request' } }, { status: 401 });
    const board = api(fetchImpl);
    await rejectsWith(board.list({ q: 'x' }), 'VALIDATION_ERROR', { status: 400 });
    await rejectsWith(board.detail(ID), 'AUTHENTICATION_REQUIRED', { status: 401 });
  });
  it('상세는 경로를 감싸 보낸다', async () => {
    const { fetchImpl, calls } = fakeFetch({ status: 404, body: { code: 'BOARD_POST_NOT_FOUND' } });
    await rejectsWith(api(fetchImpl).detail('a/b'), 'BOARD_POST_NOT_FOUND', { status: 404 });
    assert.equal(calls[0].path, '/api/v1/board-posts/a%2Fb');
  });
});

describe('서버 창구: 작성', () => {
  it('작성 키를 붙여 보내고 201의 글을 돌려준다', async () => {
    const { fetchImpl, calls } = fakeFetch({ status: 201, body: POST });
    const result = await api(fetchImpl).create(BODY, { key: KEY });
    assert.equal(calls[0].method, 'POST');
    assert.equal(calls[0].headers['Idempotency-Key'], KEY);
    assert.deepEqual(calls[0].body, BODY);
    assert.equal(result.post.id, ID);
  });
  it('응답을 못 받거나 5xx면 1·2·4초 뒤 같은 키·같은 본문으로 3번까지 다시 보낸다', async () => {
    const waits = [];
    const retries = [];
    const { fetchImpl, calls } = fakeFetch(
      new TypeError('offline'),
      { status: 503, body: { code: 'BOARD_POST_BUSY' } },
      { status: 500, body: { code: 'INTERNAL_SERVER_ERROR' } },
      { status: 201, body: POST },
    );
    await api(fetchImpl, waits).create(BODY, { key: KEY, onRetry: (n, total) => retries.push(`${n}/${total}`) });
    assert.deepEqual(waits, [1000, 2000, 4000]);
    assert.deepEqual(retries, ['1/3', '2/3', '3/3']);
    assert.equal(calls.length, 4);
    assert.ok(calls.every((c) => c.headers['Idempotency-Key'] === KEY && c.body.title === '제목'));
  });
  it('세 번 다시 보내도 안 되면 마지막 실패를 던진다', async () => {
    const busy = { status: 503, body: { code: 'BOARD_POST_BUSY' } };
    const { fetchImpl, calls } = fakeFetch(busy, busy, busy, busy);
    await rejectsWith(api(fetchImpl).create(BODY, { key: KEY }), 'BOARD_POST_BUSY', { status: 503 });
    assert.equal(calls.length, 4);
  });
  it('429·403·400·422는 다시 보내지 않는다', async () => {
    for (const response of [
      { status: 429, body: { code: 'TOO_MANY_REQUESTS' }, headers: { 'retry-after': '120' } },
      { status: 403, body: { code: 'PROFILE_REQUIRED' } },
      { status: 400, body: { code: 'VALIDATION_ERROR' } },
    ]) {
      const { fetchImpl, calls } = fakeFetch(response);
      await assert.rejects(api(fetchImpl).create(BODY, { key: KEY }));
      assert.equal(calls.length, 1);
    }
    const { fetchImpl } = fakeFetch({ status: 429, body: { code: 'TOO_MANY_REQUESTS' }, headers: { 'retry-after': '120' } });
    await rejectsWith(api(fetchImpl).create(BODY, { key: KEY }), 'TOO_MANY_REQUESTS', { retryAfterSeconds: 120 });
  });
  it('422는 저장된 글의 postId를 함께 준다', async () => {
    const { fetchImpl } = fakeFetch({ status: 422, body: { code: 'IDEMPOTENCY_KEY_REUSED', message: 'x', postId: ID } });
    await rejectsWith(api(fetchImpl).create(BODY, { key: KEY }), 'IDEMPOTENCY_KEY_REUSED', { postId: ID });
  });
  it('기다리는 사이 화면이 닫히거나 계정이 바뀌면(shouldContinue false) 멈추고, 저장됐을 수 있다고 알린다', async () => {
    const { fetchImpl, calls } = fakeFetch(new TypeError('offline'), { status: 201, body: POST });
    await rejectsWith(api(fetchImpl).create(BODY, { key: KEY, shouldContinue: () => false }), 'STOPPED', { uncertain: true });
    assert.equal(calls.length, 1);
  });
  it('기다리는 사이 토큰이 다른 계정으로 바뀌면(화면이 아직 열려 있어도) 보내지 않고 멈춘다', async () => {
    let account = 'u1';
    const { fetchImpl, calls } = fakeFetch(new TypeError('offline'), { status: 201, body: POST });
    const board = createBoardApi({
      fetchImpl,
      authHeader: () => ({ Authorization: `Bearer ${account}` }),
      accountOf: () => account,
      sleep: async () => {
        account = 'u2';
      },
    });
    await rejectsWith(board.create(BODY, { key: KEY, shouldContinue: () => true }), 'STOPPED', { uncertain: true });
    assert.equal(calls.length, 1);
    assert.equal(calls[0].headers.Authorization, 'Bearer u1');
  });
  it('같은 계정이 토큰만 새로 받으면 새 헤더로 계속 보낸다', async () => {
    token = 'Bearer t';
    const { fetchImpl, calls } = fakeFetch(new TypeError('offline'), { status: 201, body: POST });
    const board = createBoardApi({
      fetchImpl,
      authHeader: () => ({ Authorization: token }),
      accountOf: () => 'u1',
      sleep: async () => {
        token = 'Bearer refreshed';
      },
    });
    const result = await board.create(BODY, { key: KEY });
    assert.equal(result.post.id, ID);
    assert.deepEqual(
      calls.map((c) => c.headers.Authorization),
      ['Bearer t', 'Bearer refreshed'],
    );
    token = 'Bearer t';
  });
  it('응답을 잃은 뒤 다시 보낸 시도가 429면 멈추고, 앞 시도가 저장됐을 수 있다고(uncertain) 알린다', async () => {
    const { fetchImpl, calls } = fakeFetch(new TypeError('offline'), {
      status: 429,
      body: { code: 'TOO_MANY_REQUESTS' },
      headers: { 'retry-after': '120' },
    });
    await rejectsWith(api(fetchImpl).create(BODY, { key: KEY }), 'TOO_MANY_REQUESTS', { uncertain: true, retryAfterSeconds: 120 });
    assert.equal(calls.length, 2);
  });
  it('첫 시도의 429는 저장되지 않은 것이다 (uncertain false)', async () => {
    const { fetchImpl } = fakeFetch({ status: 429, body: { code: 'TOO_MANY_REQUESTS' } });
    await rejectsWith(api(fetchImpl).create(BODY, { key: KEY }), 'TOO_MANY_REQUESTS', { uncertain: false });
  });
  it('상태를 받은 뒤 본문 읽기가 끊기면 상태로 판정한다 (4xx는 다시 보내지 않음)', async () => {
    const calls = [];
    const broken = (status) => ({
      ok: false,
      status,
      headers: { get: (name) => (name.toLowerCase() === 'retry-after' ? '30' : null) },
      text: async () => {
        throw new TypeError('body lost');
      },
    });
    const fetchImpl = async (path, init) => {
      calls.push({ path, ...init });
      return broken(429);
    };
    await rejectsWith(api(fetchImpl).create(BODY, { key: KEY }), 'TOO_MANY_REQUESTS', { status: 429, retryAfterSeconds: 30 });
    assert.equal(calls.length, 1);
  });
});

describe('서버 창구: 수정·삭제', () => {
  it('수정은 PUT, 5xx면 같은 본문으로 다시 보낸다', async () => {
    const edited = { ...POST, editedAt: '2026-12-08T10:00:00+09:00' };
    const { fetchImpl, calls } = fakeFetch({ status: 503, body: { code: 'BOARD_POST_BUSY' } }, { body: edited });
    const result = await api(fetchImpl).update(ID, BODY);
    assert.equal(calls[1].method, 'PUT');
    assert.deepEqual(calls[1].body, BODY);
    assert.equal(calls[1].headers['Idempotency-Key'], undefined);
    assert.equal(result.post.editedAt, edited.editedAt);
  });
  it('삭제는 204, 응답을 못 받으면 같은 DELETE를 다시 보낸다', async () => {
    const { fetchImpl, calls } = fakeFetch(new TypeError('offline'), { status: 204 });
    assert.deepEqual(await api(fetchImpl).remove(ID), { saved: true });
    assert.deepEqual(
      calls.map((c) => `${c.method} ${c.path}`),
      [`DELETE /api/v1/board-posts/${ID}`, `DELETE /api/v1/board-posts/${ID}`],
    );
  });
  it('수정 404는 다시 보내지 않는다', async () => {
    const { fetchImpl, calls } = fakeFetch({ status: 404, body: { code: 'BOARD_POST_NOT_FOUND' } });
    await rejectsWith(api(fetchImpl).update(ID, BODY), 'BOARD_POST_NOT_FOUND');
    assert.equal(calls.length, 1);
  });
});

describe('체험 창구', () => {
  function demo() {
    let stored = [
      { id: 'p1', owner: 'me', author: '나', type: '자유', title: '내 글', body: '봄비 이야기', date: '2026-12-01' },
      { id: 'p2', owner: 'seed', author: '캠퍼스 기획팀', type: '모집', title: '밴드 모집', body: '축제', date: '2026-11-01' },
    ];
    const board = createDemoBoardApi({
      posts: () => stored,
      setPosts: (next) => {
        stored = next;
        return true;
      },
      me: () => ({ id: 'me', name: '나' }),
      now: () => new Date('2026-12-12T00:00:00Z'),
    });
    return { board, stored: () => stored };
  }
  it('분류와 검색어(작성자 포함)로 거른다', async () => {
    const { board } = demo();
    assert.deepEqual((await board.list({ category: 'RECRUITMENT' })).items.map((p) => p.id), ['p2']);
    assert.deepEqual((await board.list({ q: '캠퍼스' })).items.map((p) => p.id), ['p2']);
    const mine = (await board.list({ q: '봄비' })).items[0];
    assert.equal(mine.isMine, true);
    assert.equal(mine.category, 'FREE');
    assert.equal(mine.editable, true);
  });
  it('쓰면 맨 앞에 저장하고, 고치면 수정됨이 붙는다', async () => {
    const { board, stored } = demo();
    const { post } = await board.create({ category: 'RECRUITMENT', title: '새 글', body: '본문' });
    assert.equal(stored()[0].id, post.id);
    assert.equal(stored()[0].type, '모집');
    assert.equal(stored()[0].date, '2026-12-12');
    const same = await board.update('p1', { category: 'FREE', title: '내 글', body: '봄비 이야기' });
    assert.equal(same.post.editedAt, null);
    const edited = await board.update('p1', { category: 'FREE', title: '고친 글', body: '봄비 이야기' });
    assert.ok(edited.post.editedAt);
  });
  it('남의 글은 고치거나 지울 수 없고, 없는 글 삭제는 성공', async () => {
    const { board } = demo();
    await rejectsWith(board.update('p2', BODY), 'ACCESS_DENIED');
    await rejectsWith(board.remove('p2'), 'ACCESS_DENIED');
    assert.deepEqual(await board.remove('nope'), { saved: true });
    await rejectsWith(board.detail('nope'), 'BOARD_POST_NOT_FOUND');
  });
});

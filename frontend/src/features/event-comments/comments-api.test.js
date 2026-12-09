// 공개 행사 댓글 API 창구 테스트 (실행: node --test src/features/event-comments/comments-api.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { CommentsApiError, createCommentsApi } from './comments-api.js';

const EVENT = '01937a5e-8c2b-7e41-9a7d-4f1c2b3e5d6a';
const C = '01a201e0-32c0-7b10-9a77-2f4c1d0e8b52';
const COMMENT = {
  id: C,
  parentId: null,
  body: '리허설은 몇 시부터인가요?',
  author: { role: 'ARTIST', name: '밴드 봄비', isEventOwner: false },
  isMine: true,
  isDeleted: false,
  createdAt: '2026-12-08T13:00:00+09:00',
  editedAt: null,
  replyCount: 0,
};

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
const api = (fetchImpl) => createCommentsApi({ mode: 'server', fetchImpl, authHeader: () => ({ Authorization: 'Bearer t' }) });
async function rejectsWith(promise, code, extra = {}) {
  await assert.rejects(promise, (error) => {
    assert.ok(error instanceof CommentsApiError);
    assert.equal(error.code, code);
    for (const [k, v] of Object.entries(extra)) assert.equal(error[k], v);
    return true;
  });
}

describe('경로와 메서드 (계약 §1)', () => {
  it('스레드 목록: 첫 페이지는 cursor 없이, 다음은 받은 cursor를 그대로', async () => {
    const { fetchImpl, calls } = fakeFetch({ body: { items: [COMMENT], nextCursor: 'djE6a+b/=' } }, { body: { items: [], nextCursor: null } });
    const first = await api(fetchImpl).listThreads(EVENT);
    await api(fetchImpl).listThreads(EVENT, first.nextCursor);
    assert.equal(calls[0].path, `/api/v1/events/${EVENT}/comments?size=20`);
    assert.equal(calls[1].path, `/api/v1/events/${EVENT}/comments?size=20&cursor=djE6a%2Bb%2F%3D`);
    assert.equal(calls[0].method, 'GET');
    assert.equal(calls[0].headers.Authorization, 'Bearer t');
  });

  it('답글 목록, 쓰기, 답글, 수정, 삭제', async () => {
    const { fetchImpl, calls } = fakeFetch(
      { body: { items: [], nextCursor: null } },
      { status: 201, body: COMMENT },
      { status: 201, body: { ...COMMENT, parentId: C, replyCount: null } },
      { body: { ...COMMENT, editedAt: '2026-12-08T13:05:00+09:00' } },
      { status: 204 },
    );
    const a = api(fetchImpl);
    await a.listReplies(C);
    await a.create(EVENT, '리허설은 몇 시부터인가요?');
    await a.reply(C, '답글');
    await a.update(C, '고친 글');
    assert.equal(await a.remove(C), null);
    assert.deepEqual(
      calls.map((c) => `${c.method} ${c.path}`),
      [
        `GET /api/v1/comments/${C}/replies?size=20`,
        `POST /api/v1/events/${EVENT}/comments`,
        `POST /api/v1/comments/${C}/replies`,
        `PUT /api/v1/comments/${C}`,
        `DELETE /api/v1/comments/${C}`,
      ],
    );
    assert.deepEqual(calls[1].body, { body: '리허설은 몇 시부터인가요?' });
    assert.equal(calls[1].headers['Content-Type'], 'application/json');
  });

  it('내 프로필은 역할에 맞는 경로로 읽는다', async () => {
    const { fetchImpl, calls } = fakeFetch({ body: { name: '밴드 봄비' } }, { body: { name: '김담당', organization: '재단' } });
    await api(fetchImpl).myProfile('ARTIST');
    await api(fetchImpl).myProfile('EVENT_PARTNER');
    assert.deepEqual(calls.map((c) => c.path), ['/api/v1/me/artist-profile', '/api/v1/me/event-partner-profile']);
  });
});

describe('실패 (계약 §6·§7)', () => {
  it('쓰기는 응답이 없어도 다시 보내지 않는다 (멱등 키 없음)', async () => {
    const { fetchImpl, calls } = fakeFetch(new TypeError('offline'));
    await rejectsWith(api(fetchImpl).create(EVENT, 'x'), 'NETWORK_ERROR');
    assert.equal(calls.length, 1);
  });

  it('code와 상태, 429의 Retry-After를 담는다', async () => {
    await rejectsWith(api(fakeFetch({ status: 403, body: { code: 'PROFILE_REQUIRED' } }).fetchImpl).create(EVENT, 'x'), 'PROFILE_REQUIRED', { status: 403 });
    await rejectsWith(
      api(fakeFetch({ status: 429, body: { code: 'TOO_MANY_REQUESTS' }, headers: { 'retry-after': '45' } }).fetchImpl).reply(C, 'x'),
      'TOO_MANY_REQUESTS',
      { retryAfterSeconds: 45 },
    );
    await rejectsWith(api(fakeFetch({ status: 401 }).fetchImpl).listThreads(EVENT), 'AUTHENTICATION_REQUIRED');
  });

  it('성공 응답의 모양이 다르면 INVALID_RESPONSE', async () => {
    await rejectsWith(api(fakeFetch({ body: { items: 'x' } }).fetchImpl).listThreads(EVENT), 'INVALID_RESPONSE');
  });
});

describe('체험 모드', () => {
  let n = 0;
  const demo = (options = {}) =>
    createCommentsApi({ mode: 'demo', newId: () => `id-${(n += 1)}`, myProfile: () => ({ name: '나의 이름', organization: null }), ...options });

  it('처음 열면 예시 댓글이 최신순이고, 지운 최상위 댓글은 답글이 있으면 자리로 남는다', async () => {
    const a = demo();
    const { items } = await a.listThreads('e1');
    assert.equal(items.length, 2);
    assert.ok(items[0].createdAt > items[1].createdAt);
    const withReply = items.find((c) => c.replyCount === 1);
    const replies = await a.listReplies(withReply.id);
    assert.equal(replies.items[0].author.isEventOwner, true);
  });

  it('내가 쓴 댓글만 고치고 지운다. 답글이 있는 내 댓글을 지우면 자리로 남는다', async () => {
    const a = demo();
    const mine = await a.create('e2', '  내 댓글  ');
    assert.equal(mine.body, '내 댓글');
    assert.equal(mine.isMine, true);
    assert.equal(mine.author.name, '나의 이름');
    await a.reply(mine.id, '내 답글');
    const edited = await a.update(mine.id, '고친 댓글');
    assert.ok(edited.editedAt);
    await a.remove(mine.id);
    const after = (await a.listThreads('e2')).items.find((c) => c.id === mine.id);
    assert.equal(after.isDeleted, true);
    assert.equal(after.body, null);
    await rejectsWith(a.reply(mine.id, 'x'), 'COMMENT_NOT_REPLYABLE');
    const other = (await a.listThreads('e2')).items.find((c) => !c.isMine && !c.isDeleted);
    await rejectsWith(a.update(other.id, 'x'), 'ACCESS_DENIED');
  });

  it('내 댓글은 작성한 계정으로 정한다. 같은 탭에서 다른 계정으로 들어오면 고치거나 지울 수 없다', async () => {
    let user = 'artist-1';
    let role = 'ARTIST';
    const a = demo({ myUserId: () => user, myRole: () => role });
    const mine = await a.create('e3', '아티스트가 쓴 댓글');
    assert.equal(mine.isMine, true);
    user = 'partner-1';
    role = 'EVENT_PARTNER';
    const seen = (await a.listThreads('e3')).items.find((c) => c.id === mine.id);
    assert.equal(seen.isMine, false);
    await rejectsWith(a.update(mine.id, 'x'), 'ACCESS_DENIED');
    await rejectsWith(a.remove(mine.id), 'ACCESS_DENIED');
    user = 'artist-1';
    assert.equal((await a.update(mine.id, '고친 댓글')).isMine, true);
  });

  it('행사 관계자의 작성자 이름은 소속을 먼저 쓴다 (§4.1)', async () => {
    const a = demo({ myRole: () => 'EVENT_PARTNER', myProfile: () => ({ name: '김담당', organization: 'NSU 축제팀' }) });
    assert.equal((await a.create('e4', '안녕하세요')).author.name, 'NSU 축제팀');
    const b = demo({ myRole: () => 'EVENT_PARTNER', myProfile: () => ({ name: '김담당', organization: '' }) });
    assert.equal((await b.create('e5', '안녕하세요')).author.name, '김담당');
  });
});

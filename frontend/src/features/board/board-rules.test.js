// 자유게시판 규칙 테스트 (실행: node --test src/features/board/board-rules.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  appendPage,
  authorName,
  clipCodePoints,
  boardErrorOf,
  canEdit,
  categoryLabel,
  formProblem,
  listPath,
  postDate,
  requestBody,
  searchTerm,
  toPage,
  toPost,
} from './board-rules.js';

const POST = {
  id: '01a24ee2-6a98-7c4e-9b21-3f6d8a0e5c17',
  category: 'RECRUITMENT',
  title: '송년회 듀오 찾습니다',
  body: '30분 공연',
  author: { role: 'EVENT_PARTNER', name: '남서울문화재단' },
  isMine: true,
  createdAt: '2026-12-07T14:03:11+09:00',
  editedAt: null,
};

describe('toPost', () => {
  it('응답을 화면 글로 바꾸고 editedAt 키가 있으면 고칠 수 있다', () => {
    const post = toPost(POST);
    assert.equal(post.editable, true);
    assert.equal(post.editedAt, null);
    assert.equal(canEdit(post), true);
  });
  it('editedAt 키가 없으면(수정 기능 전 서버) [수정]을 숨긴다', () => {
    const { editedAt, ...old } = POST;
    void editedAt;
    assert.equal(canEdit(toPost(old)), false);
  });
  it('남의 글은 고칠 수 없다', () => {
    assert.equal(canEdit(toPost({ ...POST, isMine: false })), false);
  });
  it('이름이 null이면 고정 문구', () => {
    assert.equal(authorName(toPost({ ...POST, author: { role: 'ARTIST', name: null } })), '알 수 없는 사용자');
  });
  it('모양이 다르면 null', () => {
    assert.equal(toPost({ ...POST, id: '' }), null);
    assert.equal(toPost({ ...POST, title: 3 }), null);
    assert.equal(toPost(null), null);
  });
  it('모르는 분류도 깨지지 않는다', () => {
    assert.equal(categoryLabel(toPost({ ...POST, category: 'NEWS' }).category), '기타');
  });
});

describe('toPage · appendPage', () => {
  it('nextCursor는 그대로, 항목 하나라도 틀리면 null', () => {
    assert.deepEqual(toPage({ items: [POST], nextCursor: 'abc' }).nextCursor, 'abc');
    assert.equal(toPage({ items: [POST], nextCursor: null }).nextCursor, null);
    assert.equal(toPage({ items: [{}] }), null);
  });
  it('이미 있는 글은 다시 붙이지 않는다', () => {
    const a = toPost(POST);
    const b = toPost({ ...POST, id: 'b' });
    assert.deepEqual(appendPage([a], [a, b]).map((p) => p.id), [a.id, 'b']);
  });
});

describe('searchTerm', () => {
  it('앞뒤 공백(폭 없는 공백 포함)을 지운다', () => {
    assert.equal(searchTerm('  \u200B밴드 모집\u00A0 '), '밴드 모집');
  });
  it('비거나 공백뿐이면 null (q를 뺌)', () => {
    assert.equal(searchTerm(''), null);
    assert.equal(searchTerm(' \u3000\uFEFF'), null);
    assert.equal(searchTerm(null), null);
  });
  it('탭·줄바꿈·구분자는 빈칸으로 바꾼다', () => {
    assert.equal(searchTerm('공연\t모집\u2028'), '공연 모집');
  });
  it('100자(코드포인트)까지 자른다', () => {
    const term = searchTerm('😀'.repeat(120));
    assert.equal([...term].length, 100);
  });
});

describe('listPath', () => {
  it('검색어를 URLSearchParams로 넣어 +와 %도 글자로 보낸다', () => {
    const path = listPath({ category: 'FREE', q: 'a+b %&c', cursor: 'x/y=' });
    const url = new URL(path, 'http://x');
    assert.equal(url.pathname, '/api/v1/board-posts');
    assert.equal(url.searchParams.get('q'), 'a+b %&c');
    assert.equal(url.searchParams.get('category'), 'FREE');
    assert.equal(url.searchParams.get('cursor'), 'x/y=');
    assert.equal(url.searchParams.get('size'), '20');
    assert.ok(!path.includes('a+b'));
  });
  it('전체·검색 없음·첫 쪽은 그 값을 보내지 않는다', () => {
    assert.equal(listPath(), '/api/v1/board-posts?size=20');
  });
});

describe('formProblem · requestBody', () => {
  it('앞뒤 공백을 지운 값으로 본다', () => {
    assert.equal(formProblem({ title: '  ', body: 'a' }), '제목을 적어 주세요.');
    assert.equal(formProblem({ title: 'a', body: '\n ' }), '내용을 적어 주세요.');
    assert.equal(formProblem({ title: 'a', body: 'b' }), '');
    assert.deepEqual(requestBody({ category: 'FREE', title: ' t ', body: ' b\n' }), { category: 'FREE', title: 't', body: 'b' });
  });
  it('길이는 코드포인트로 센다', () => {
    assert.equal(formProblem({ title: '😀'.repeat(100), body: 'b' }), '');
    assert.match(formProblem({ title: 'a'.repeat(101), body: 'b' }), /100자/);
    assert.match(formProblem({ title: 'a', body: 'b'.repeat(3001) }), /3000자/);
  });
});

describe('clipCodePoints', () => {
  it('코드포인트로 세어 자른다 (이모지 하나 = 1자)', () => {
    assert.equal(clipCodePoints('😀'.repeat(51), 100), '😀'.repeat(51));
    assert.equal([...clipCodePoints('😀'.repeat(120), 100)].length, 100);
    assert.equal(clipCodePoints('가나다라', 3), '가나다');
    assert.equal(clipCodePoints(null, 3), '');
  });
});

describe('postDate', () => {
  it('한국 날짜로 보인다', () => {
    assert.equal(postDate('2026-12-07T23:30:00Z'), '2026-12-08');
    assert.equal(postDate('2026-09-19'), '2026-09-19');
    assert.equal(postDate('nope'), '');
    assert.equal(postDate(null), '');
  });
});

describe('boardErrorOf', () => {
  it('작성: 응답을 못 받거나 5xx면 다시 시도(잠금)', () => {
    assert.equal(boardErrorOf({ code: 'NETWORK_ERROR' }, 'create').action, 'retry');
    assert.equal(boardErrorOf({ code: 'BOARD_POST_BUSY', status: 503 }, 'create').action, 'retry');
    assert.equal(boardErrorOf({ code: 'SERVER_BUSY', status: 503 }, 'create').action, 'retry');
  });
  it('작성: 422·계정 바뀜은 확정, 404는 지운 글', () => {
    assert.equal(boardErrorOf({ code: 'IDEMPOTENCY_KEY_REUSED', status: 422 }, 'create').action, 'settled');
    assert.equal(boardErrorOf({ code: 'STOPPED' }, 'create').action, 'retry');
    assert.equal(boardErrorOf({ code: 'STOPPED' }, 'update').action, 'keep');
    assert.deepEqual(boardErrorOf({ code: 'BOARD_POST_NOT_FOUND', status: 404 }, 'create'), {
      action: 'gone',
      message: '이미 지운 글이에요.',
    });
  });
  it('429는 남은 시간을 알리고 자동으로 보내지 않는다', () => {
    const { action, message } = boardErrorOf({ code: 'TOO_MANY_REQUESTS', status: 429, retryAfterSeconds: 120 }, 'create');
    assert.equal(action, 'keep');
    assert.match(message, /2분 뒤/);
  });
  it('쓰기 자격과 로그인', () => {
    assert.equal(boardErrorOf({ code: 'PROFILE_REQUIRED', status: 403 }, 'create').action, 'profile');
    assert.equal(boardErrorOf({ code: 'IDENTITY_VERIFICATION_REQUIRED', status: 403 }, 'update').action, 'identity');
    assert.equal(boardErrorOf({ code: 'AUTHENTICATION_REQUIRED', status: 401 }, 'delete').action, 'login');
    assert.equal(boardErrorOf({ code: 'ACCESS_DENIED', status: 403 }, 'update').message, '글을 고칠 수 없어요.');
  });
  it('수정: 계약에 없는 응답(405)은 다시 보내지 않는다', () => {
    assert.deepEqual(boardErrorOf({ code: 'UNKNOWN_ERROR', status: 405 }, 'update'), { action: 'keep', message: '지금은 고칠 수 없어요.' });
  });
  it('읽기: 지운 글, 검색어 오류, 그 밖의 실패', () => {
    assert.equal(boardErrorOf({ code: 'BOARD_POST_NOT_FOUND', status: 404 }, 'detail').action, 'gone');
    assert.equal(boardErrorOf({ code: 'VALIDATION_ERROR', status: 400 }, 'read').message, '검색어를 다시 확인해 주세요.');
    assert.equal(boardErrorOf({ code: 'NETWORK_ERROR' }, 'read').action, 'retry');
  });
});

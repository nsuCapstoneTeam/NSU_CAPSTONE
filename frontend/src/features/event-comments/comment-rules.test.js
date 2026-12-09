// 공개 행사 댓글 규칙 테스트 (실행: node --test src/features/event-comments/comment-rules.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  BODY_MAX,
  UNKNOWN_AUTHOR,
  appendPage,
  authorName,
  authorTags,
  bodyPreview,
  bodyProblem,
  commentErrorOf,
  emptyFilterText,
  filterThreads,
  formatCommentTime,
  isLongBody,
  myDisplayName,
  toComment,
  toPage,
} from './comment-rules.js';

// 계약 10 §4 예시
const COMMENT = {
  id: '01a201e0-32c0-7b10-9a77-2f4c1d0e8b52',
  parentId: null,
  body: '주차 가능한가요?',
  author: { role: 'EVENT_PARTNER', name: '남서울문화재단', isEventOwner: true },
  isMine: false,
  isDeleted: false,
  createdAt: '2026-11-22T15:10:00+09:00',
  editedAt: '2026-11-22T15:12:40+09:00',
  replyCount: 2,
};
const DELETED = { ...COMMENT, id: 'd1', body: null, author: null, isDeleted: true, editedAt: null, replyCount: 1 };

describe('응답 읽기 (계약 §4·§5)', () => {
  it('댓글을 그대로 읽는다', () => {
    assert.deepEqual(toComment(COMMENT), COMMENT);
  });

  it('지운 자리(isDeleted)는 본문·작성자 없이 읽는다', () => {
    const c = toComment(DELETED);
    assert.equal(c.isDeleted, true);
    assert.equal(c.body, null);
    assert.equal(c.author, null);
  });

  it('목록은 items와 nextCursor. cursor는 해석하지 않고 그대로, 끝이면 null', () => {
    assert.deepEqual(toPage({ items: [COMMENT], nextCursor: 'djE6abc==' }).nextCursor, 'djE6abc==');
    assert.equal(toPage({ items: [], nextCursor: null }).nextCursor, null);
    assert.equal(toPage({ items: [{ nope: 1 }], nextCursor: null }), null);
    assert.equal(toPage([]), null);
  });

  it('다음 페이지를 붙일 때 이미 있는 댓글은 빼고 붙인다', () => {
    const list = [toComment(COMMENT)];
    assert.equal(appendPage(list, [toComment(COMMENT), toComment(DELETED)]).length, 2);
  });
});

describe('작성자 표시 (계약 §4.1)', () => {
  it('이름이 없으면 "알 수 없는 사용자"', () => {
    assert.equal(authorName(toComment({ ...COMMENT, author: { ...COMMENT.author, name: null } })), UNKNOWN_AUTHOR);
    assert.equal(authorName(toComment(DELETED)), UNKNOWN_AUTHOR);
    assert.equal(authorName(toComment(COMMENT)), '남서울문화재단');
  });

  it('행사 등록자면 "주최자"를 붙이고 역할을 보인다', () => {
    assert.deepEqual(authorTags(toComment(COMMENT)), ['주최자', '행사 관계자']);
    assert.deepEqual(authorTags(toComment({ ...COMMENT, author: { role: 'ARTIST', name: 'x', isEventOwner: false } })), ['아티스트']);
  });

  it('내 표시 이름: 아티스트는 활동명, 행사 관계자는 소속이 있으면 소속, 없으면 담당자 이름', () => {
    assert.equal(myDisplayName('ARTIST', { name: ' 밴드 봄비 ' }), '밴드 봄비');
    assert.equal(myDisplayName('EVENT_PARTNER', { name: '김담당', organization: '남서울문화재단' }), '남서울문화재단');
    assert.equal(myDisplayName('EVENT_PARTNER', { name: '김담당', organization: '  ' }), '김담당');
    assert.equal(myDisplayName('ARTIST', { name: null }), null);
  });
});

describe('본문 (계약 §3)', () => {
  it('앞뒤 공백을 지우고 1~1000자(코드 포인트)', () => {
    assert.match(bodyProblem('   \n '), /적어/);
    assert.equal(bodyProblem('가'.repeat(BODY_MAX)), '');
    assert.equal(bodyProblem('🎵'.repeat(BODY_MAX)), '');
    assert.match(bodyProblem('가'.repeat(BODY_MAX + 1)), /1000자/);
  });

  it('다섯 줄이나 250자를 넘는 댓글은 접는다', () => {
    assert.equal(isLongBody('짧은 댓글'), false);
    assert.equal(isLongBody('1\n2\n3\n4\n5\n6'), true);
    assert.equal(isLongBody('가'.repeat(251)), true);
  });

  it('시각은 한국 시간 "12월 7일 오후 3:10"', () => {
    assert.equal(formatCommentTime('2026-11-22T15:10:00+09:00'), '11월 22일 오후 3:10');
    assert.equal(formatCommentTime('2026-11-22T00:05:00Z'), '11월 22일 오전 9:05');
    assert.equal(formatCommentTime(null), '');
  });
});

describe('오류 안내 (계약 §7)', () => {
  const action = (code, phase) => commentErrorOf({ code }, phase).action;

  it('쓰기 자격: 본인확인, 프로필, 계정 상태', () => {
    assert.match(commentErrorOf({ code: 'IDENTITY_VERIFICATION_REQUIRED' }).message, /실명 본인확인/);
    assert.equal(action('PROFILE_REQUIRED'), 'profile');
    assert.match(commentErrorOf({ code: 'ACCESS_DENIED' }).message, /계정/);
  });

  it('볼 수 없는 행사·댓글, 답글을 달 수 없는 댓글', () => {
    assert.match(commentErrorOf({ code: 'EVENT_NOT_FOUND' }).message, /볼 수 없는 행사/);
    assert.equal(action('COMMENT_NOT_FOUND'), 'reload');
    assert.equal(action('COMMENT_NOT_REPLYABLE'), 'reload');
    assert.match(commentErrorOf({ code: 'COMMENT_NOT_REPLYABLE' }).message, /답글을 달 수 없는 댓글/);
  });

  it('429는 입력을 그대로 두고 남은 시간을 보인다', () => {
    const e = commentErrorOf({ code: 'TOO_MANY_REQUESTS', retryAfterSeconds: 45 });
    assert.equal(e.action, 'keep');
    assert.match(e.message, /45초 뒤/);
    assert.equal(action('COMMENT_BUSY'), 'keep');
  });

  it('쓰기 응답을 받지 못하면 다시 보내지 않고 목록을 새로 불러온다 (계약 §6)', () => {
    assert.equal(action('NETWORK_ERROR', 'write'), 'reload');
    assert.equal(action('INTERNAL_SERVER_ERROR', 'write'), 'reload');
    assert.match(commentErrorOf({ code: 'NETWORK_ERROR' }, 'write').message, /두 번 보이면/);
  });

  it('목록을 못 불러오면 다시 불러오기 안내', () => {
    assert.match(commentErrorOf({ code: 'NETWORK_ERROR' }, 'read').message, /불러오지 못했어요/);
  });
});

describe('bodyPreview', () => {
  it('짧으면 그대로, 길면 다섯 줄과 250자로 자르고 … 를 붙인다', () => {
    assert.equal(bodyPreview('짧은 댓글'), '짧은 댓글');
    assert.equal(bodyPreview('1\n2\n3\n4\n5\n6\n7'), '1\n2\n3\n4\n5…');
    const long = '가'.repeat(300);
    assert.equal([...bodyPreview(long)].length, 251);
    assert.ok(bodyPreview(long).endsWith('…'));
  });
});

describe('filterThreads', () => {
  const artist = { id: 'a', isDeleted: false, author: { role: 'ARTIST', name: '가', isEventOwner: false } };
  const partner = { id: 'p', isDeleted: false, author: { role: 'EVENT_PARTNER', name: '나', isEventOwner: true } };
  const deleted = { id: 'd', isDeleted: true, author: null };
  const unknown = { id: 'u', isDeleted: false, author: null };
  const list = [artist, partner, deleted, unknown];

  it('전체는 그대로 둔다', () => {
    assert.deepEqual(filterThreads(list, 'ALL'), list);
  });

  it('역할이 같은 최상위 댓글만 남기고, 지운 자리와 작성자를 모르는 댓글은 뺀다', () => {
    assert.deepEqual(filterThreads(list, 'ARTIST'), [artist]);
    assert.deepEqual(filterThreads(list, 'EVENT_PARTNER'), [partner]);
  });

  it('없을 때 문구: 더 불러올 게 있으면 [댓글 더 보기]를 안내한다', () => {
    assert.equal(emptyFilterText('ARTIST', false), '아티스트가 쓴 댓글이 아직 없어요.');
    assert.match(emptyFilterText('EVENT_PARTNER', true), /행사 관계자가 쓴 댓글이 없어요\. 아래 \[댓글 더 보기\]/);
  });
});

describe('시연 서버 쓰기 차단', () => {
  it('403 DEMO_WRITE_NOT_ALLOWED는 입력을 그대로 두고 팀 계정만 쓸 수 있다고 안내한다', () => {
    const { action, message } = commentErrorOf({ code: 'DEMO_WRITE_NOT_ALLOWED' }, 'write');
    assert.equal(action, 'keep');
    assert.match(message, /시연 서버에서는 팀 계정만/);
  });
});

import { useEffect, useLayoutEffect, useRef } from 'react';
import Icon from '../../components/common/icon.jsx';
import PageHeading from '../../components/common/page-heading.jsx';
import Tag from '../../components/common/tag.jsx';
import { AUTH_API_MODE } from '../auth/api/auth-api.js';
import { tokenStore } from '../auth/api/auth-token.js';
import { createBoardApi, createDemoBoardApi } from './board-api.js';
import { boardDraft } from './board-draft.js';
import { CATEGORY_TABS, QUERY_MAX, authorName, categoryLabel, clipCodePoints, postDate } from './board-rules.js';
import ActionNotice from './components/action-notice.jsx';
import PostDetail from './components/post-detail.jsx';
import PostEditor from './components/post-editor.jsx';
import { useBoard } from './use-board.js';
import './board.css';

// 서버 모드 창구 (계약 docs/api/14_board_posts.md, NSU-264)
const serverApi = createBoardApi({
  authHeader: () => tokenStore.authHeader(),
  accountOf: () => tokenStore.read()?.userId ?? null,
});

// 체험 모드 창구: 이 브라우저의 글(app.jsx의 posts)을 씀. 화면을 그린 뒤마다 지금 값으로 바꿔 둠
// 저장할 때도 바로 바꿔, 저장 직후 목록을 다시 읽어도 새 글이 보이게 함
let demoState = { posts: [], setPosts: () => false, profile: null };
const demoApi = createDemoBoardApi({
  posts: () => demoState.posts,
  setPosts: (next) => {
    demoState = { ...demoState, posts: next };
    return demoState.setPosts(next);
  },
  me: () => ({ id: demoState.profile?.id, name: demoState.profile?.name || '나' }),
});

// 자유게시판: 목록(분류·검색) ↔ 상세 화면, 글쓰기·수정·삭제
//   서버 모드: 게시판 API. 로그인한 사람만 이 화면에 옴 (app.jsx가 확인)
//   체험 모드: 지금처럼 이 브라우저(posts)에만 저장. 본인(profile.id)이 쓴 글만 수정·삭제
//   session: 지금 로그인 { role, userId }, onLogin: 로그인 화면으로, onProfile: 마이페이지로
export default function Board({ posts, setPosts, profile, notify, session, onLogin, onProfile }) {
  // 자식(목록)의 첫 요청보다 먼저 지금 값을 넣으려고 layout effect에서 바꿈
  useLayoutEffect(() => {
    demoState = { posts, setPosts, profile };
  });
  const isServer = AUTH_API_MODE === 'server';
  const userId = String(session?.userId ?? session?.role ?? profile?.id ?? 'demo');
  return (
    <BoardScreen
      // 계정이 바뀌면 목록·편집기를 처음부터 (다른 계정의 작성 키로 보내지 않게)
      key={userId}
      api={isServer ? serverApi : demoApi}
      draft={isServer ? boardDraft : null}
      userId={userId}
      role={session?.role === 'organizer' ? 'EVENT_PARTNER' : 'ARTIST'}
      demoName={profile?.name}
      notify={notify}
      onLogin={onLogin}
      onProfile={onProfile}
    />
  );
}

function BoardScreen({ api, draft, userId, role, demoName, notify, onLogin, onProfile }) {
  const board = useBoard({ api, draft, userId, role, demoName, notify });
  const { isServer, list, detail, editor } = board;
  // 상세에서 목록으로 돌아올 때 포커스를 옮길 글 (없으면 검색칸)
  const returnFocus = useRef(undefined);

  // 목록이 다시 그려진 뒤 포커스 옮기기: 보던 글이 목록에 있으면 그 제목 버튼, 없으면 검색칸
  useEffect(() => {
    if (detail || returnFocus.current === undefined) return;
    const id = returnFocus.current;
    returnFocus.current = undefined;
    const button = id && document.querySelector(`[data-post-id="${CSS.escape(id)}"]`);
    if (button) {
      button.scrollIntoView({ block: 'center' });
      button.focus({ preventScroll: true });
    } else {
      document.getElementById('board-search')?.focus();
    }
  }, [detail]);

  function closeDetail() {
    returnFocus.current = detail?.id ?? null;
    board.closeDetail();
  }
  function onAction(action) {
    if (action === 'login') onLogin();
    else if (action === 'profile' || action === 'identity') onProfile();
  }

  const editorForm = editor && (
    <PostEditor
      editor={editor}
      myName={board.myName}
      nameFailed={board.nameFailed}
      onRetryName={board.loadMyName}
      onChange={board.changeForm}
      onSubmit={board.submit}
      onCancel={board.cancelEditor}
      onRemoveSaved={board.removeSavedPost}
      onAction={onAction}
    />
  );

  // 상세 화면: 수정 중이면 편집기, 아니면 글 내용
  if (detail) {
    return editor?.mode === 'edit' ? (
      editorForm
    ) : (
      <PostDetail
        detail={detail}
        isDemo={!isServer}
        onBack={closeDetail}
        onEdit={() => board.openEdit(detail.post)}
        onDelete={() => {
          returnFocus.current = null;
          board.removePost(detail.id);
        }}
        onAction={onAction}
      />
    );
  }

  const searching = board.query.trim() !== '';
  return (
    <>
      <PageHeading
        eyebrow="COMMUNITY"
        title="무대 밖에서도, 함께."
        description="공연 모집부터 준비 경험까지. 자유롭게 이야기를 나누는 공간입니다."
      />
      {/* 상단 도구: 분류 탭 · 검색 · 글쓰기 */}
      <div className="board-toolbar">
        <div className="tab-buttons">
          {CATEGORY_TABS.map((t) => (
            <button
              key={t.label}
              className={board.category === t.key ? 'chosen' : ''}
              aria-pressed={board.category === t.key}
              onClick={() => board.changeCategory(t.key)}
            >
              {t.label}
            </button>
          ))}
        </div>
        <form
          role="search"
          className="search-input"
          onSubmit={(e) => {
            e.preventDefault();
            board.changeQuery(board.query, true);
          }}
        >
          <Icon
            name="search"
            size={18}
          />
          <input
            id="board-search"
            type="search"
            aria-label="게시글 검색"
            placeholder="제목, 내용, 작성자 검색"
            value={board.query}
            onChange={(e) => board.changeQuery(clipCodePoints(e.target.value, QUERY_MAX))}
          />
        </form>
        <button
          className="primary"
          onClick={board.openCreate}
          disabled={board.sendingCreate}
        >
          글쓰기 ＋
        </button>
      </div>
      {!isServer && (
        <p className="field-note">
          같은 브라우저에서 사용하는 체험 게시판입니다. 모집 글의 행사·작성자 검증이나 실제 전송은 제공하지 않습니다.
        </p>
      )}
      {/* 새 글 작성 편집기 */}
      {editor?.mode === 'create' && editorForm}
      {/* 게시글 목록: 제목을 누르면 상세 화면으로 이동 */}
      <div
        className="board-list"
        aria-busy={list.status === 'loading'}
      >
        {list.items.map((p) => (
          <article
            key={p.id}
            className="post-item"
          >
            <button
              className="post-toggle"
              data-post-id={p.id}
              onClick={() => board.openDetail(p)}
            >
              <Tag tone={p.category === 'RECRUITMENT' ? '' : 'subtle'}>{categoryLabel(p.category)}</Tag>
              <div>
                <h3>{p.title}</h3>
                <p>
                  {authorName(p)}
                  {postDate(p.createdAt) && ` · ${postDate(p.createdAt)}`}
                  {p.editedAt && <span className="post-flag">수정됨</span>}
                  {!isServer && !p.isMine && <span className="post-flag">샘플 게시글</span>}
                </p>
              </div>
              <span aria-hidden="true">↗</span>
            </button>
          </article>
        ))}
        {list.status === 'loading' && !list.items.length && (
          <p
            className="board-note board-list-state"
            role="status"
          >
            게시글을 불러오는 중이에요.
          </p>
        )}
        {list.status === 'error' && (
          <div className="board-list-state">
            <ActionNotice
              message={list.error.message}
              action={list.error.action}
              onAction={onAction}
              alert
            />
            {list.error.action === 'retry' && (
              <button
                type="button"
                className="secondary"
                onClick={board.reload}
              >
                다시 불러오기
              </button>
            )}
          </div>
        )}
        {/* 결과가 없을 때 */}
        {list.status === 'ready' && !list.items.length && (
          <div className="empty-state">
            <h3>{searching ? '검색 결과가 없어요.' : '표시할 게시글이 없어요.'}</h3>
            <p>{searching ? '다른 검색어로 찾거나 분류를 바꿔 보세요.' : '분류를 바꾸거나 첫 글을 작성해 보세요.'}</p>
          </div>
        )}
      </div>
      {/* 다음 쪽: 같은 분류·검색어로 (§13.1) */}
      {list.status === 'ready' && list.nextCursor && (
        <div className="board-more">
          <button
            type="button"
            className="secondary"
            onClick={board.loadMore}
            disabled={list.loadingMore}
          >
            {list.loadingMore ? '불러오는 중…' : '더 보기'}
          </button>
          {list.moreError && (
            <p
              className="board-note"
              role="alert"
            >
              {list.moreError}
            </p>
          )}
        </div>
      )}
    </>
  );
}

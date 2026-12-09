import { useState } from 'react';
import { COMMENT_FILTERS, emptyFilterText, filterThreads } from '../comment-rules.js';
import { useEventComments } from '../use-event-comments.js';
import CommentForm from './comment-form.jsx';
import CommentItem from './comment-item.jsx';
import './event-comments.css';

// 공개 행사 댓글 칸 (NSU-192, 계약 docs/api/10_event_comments.md)
// 행사 상세 본문 맨 아래에 붙는다. 공개 행사에만 그린다 (부르는 쪽이 판단)
//   eventId: 행사
//   role: 'ARTIST' | 'EVENT_PARTNER' (내 표시 이름을 읽을 프로필)
//   demoProfile: 체험 모드의 내 프로필 { name, organization } (댓글 이름은 서버처럼 여기서 만든다)
//   demoUserId: 체험 모드의 내 계정 (내 댓글인지 정할 때 씀)
//   onLogin: 로그인 시간이 지났을 때 로그인 화면으로
export default function EventComments({ eventId, role, demoProfile, demoUserId, onLogin, api }) {
  const comments = useEventComments({ eventId, role, demoProfile, demoUserId, ...(api ? { api } : {}) });
  const { status, threads, nextCursor, loadingMore, notice, busy, myName, nameFailed } = comments;
  const canWrite = typeof myName === 'string';
  // 작성자 역할로 거르기: 'ALL' | 'ARTIST' | 'EVENT_PARTNER'. 불러온 스레드 안에서만 거른다
  const [filter, setFilter] = useState('ALL');
  const shown = filterThreads(threads, filter);
  // 첫 페이지를 읽지 못했어도 그 뒤에 쓴 내 댓글은 보인다 (목록은 [다시 불러오기]로 채운다)
  const listShown = status !== 'loading';

  // 새 댓글을 썼는데 지금 거르기에 내 역할이 빠져 있으면, 방금 쓴 댓글이 보이도록 '전체'로 돌린다
  async function create(text) {
    const ok = await comments.create(text);
    if (ok && filter !== 'ALL' && filter !== role) setFilter('ALL');
    return ok;
  }

  // 안내를 둘 자리: 그 댓글이 지금 목록에 보이지 않으면(거르기, 목록에서 빠짐) 위쪽에 보인다
  const noticeTarget = notice && notice.target !== 'top' && !shown.some((c) => c.id === notice.target) ? 'top' : notice?.target;

  function renderNotice(target) {
    if (!notice || noticeTarget !== target) return null;
    return (
      <div
        className={`ec-notice${notice.tone === 'error' ? ' is-error' : ''}`}
        role="alert"
      >
        <p>{notice.text}</p>
        {notice.action === 'refresh' && (
          <button
            type="button"
            className="text-button ec-link"
            disabled={Boolean(busy)}
            onClick={comments.reload}
          >
            목록 새로 불러오기
          </button>
        )}
        {notice.action === 'login' && (
          <button
            type="button"
            className="text-button ec-link"
            onClick={onLogin}
          >
            다시 로그인
          </button>
        )}
        <button
          type="button"
          className="text-button ec-link"
          aria-label="안내 닫기"
          onClick={comments.clearNotice}
        >
          닫기
        </button>
      </div>
    );
  }

  return (
    <section
      className="panel es-card ec"
      aria-labelledby="ec-title"
    >
      <h2 id="ec-title">
        댓글 <small>이 행사를 볼 수 있는 회원 모두에게 보여요</small>
      </h2>

      {myName === null ? (
        <p className="es-none">
          댓글에 보일 이름이 아직 없어요. 프로필을 저장하면 댓글을 쓸 수 있어요.
        </p>
      ) : (
        <>
          {/* 내 댓글에 보일 이름 (계약 §4.1): 입력 칸 위에 보인다 */}
          <p className="ec-who">
            {canWrite ? (
              <>
                댓글에 <strong>{myName}</strong> 이름으로 보여요.
              </>
            ) : nameFailed ? (
              <>
                댓글에 보일 내 이름을 불러오지 못했어요.{' '}
                <button
                  type="button"
                  className="text-button ec-link"
                  onClick={comments.retryName}
                >
                  다시 불러오기
                </button>
              </>
            ) : (
              '댓글에 보일 내 이름을 확인하는 중이에요.'
            )}
          </p>
          <CommentForm
            label="댓글 쓰기"
            placeholder="행사에 궁금한 점이나 하고 싶은 말을 적어 주세요."
            busy={busy === 'create'}
            locked={(Boolean(busy) && busy !== 'create') || comments.listLoading}
            disabled={!canWrite}
            onSubmit={create}
          />
        </>
      )}

      {renderNotice('top')}

      {status === 'loading' && <p className="ec-loading">댓글을 불러오는 중이에요.</p>}

      {status === 'error' && (
        <button
          type="button"
          className="secondary ec-small"
          disabled={Boolean(busy)}
          onClick={comments.reload}
        >
          다시 불러오기
        </button>
      )}

      {status === 'ready' && threads.length === 0 && (
        <p className="es-none">아직 댓글이 없어요. 행사에 궁금한 점을 처음으로 남겨 보세요.</p>
      )}

      {listShown && threads.length > 0 && (
        <div
          className="ec-filter"
          role="group"
          aria-label="작성자로 댓글 거르기"
        >
          {COMMENT_FILTERS.map(({ key, label }) => (
            <button
              key={key}
              type="button"
              className={`ec-chip${filter === key ? ' is-on' : ''}`}
              aria-pressed={filter === key}
              onClick={() => setFilter(key)}
            >
              {label}
            </button>
          ))}
        </div>
      )}

      {listShown && threads.length > 0 && shown.length === 0 && (
        <p
          className="es-none ec-filter-empty"
          role="status"
        >
          {emptyFilterText(filter, Boolean(nextCursor))}
        </p>
      )}

      {listShown && shown.length > 0 && (
        <ul className="ec-list">
          {shown.map((comment) => (
            <CommentItem
              key={comment.id}
              comment={comment}
              comments={comments}
              canWrite={canWrite}
              renderNotice={renderNotice}
            />
          ))}
        </ul>
      )}

      {status === 'ready' && nextCursor && (
        <button
          type="button"
          className="secondary ec-small ec-more"
          disabled={loadingMore}
          onClick={comments.loadMore}
        >
          {loadingMore ? '불러오는 중' : '댓글 더 보기'}
        </button>
      )}

      {comments.isDemo && <p className="es-card-note">체험판 댓글은 이 탭에만 저장돼요. 새로고침하면 처음 예시로 돌아가요.</p>}
    </section>
  );
}

import { useEffect, useRef, useState } from 'react';
import Tag from '../../../components/common/tag.jsx';
import { authorName, canEdit, categoryLabel, postDate } from '../board-rules.js';
import ActionNotice from './action-notice.jsx';
import './post-detail.css';

// 게시글 상세 화면 (NSU-55, 서버 연결 NSU-264)
//   detail: use-board의 상세 상태 { post, status, deleting, retrying, error }
//   isDemo: 체험 모드면 남의 글에 '샘플 게시글'을 붙임
//   onBack: 목록으로, onEdit: 수정 편집기 열기, onDelete: 삭제 (실패 뒤 다시 누르면 같은 삭제를 다시 보냄)
//   onAction: 안내의 버튼 ('login' 등)
export default function PostDetail({ detail, isDemo, onBack, onEdit, onDelete, onAction }) {
  const { post, status, deleting, retrying, error } = detail;
  // 삭제 확인 중인지 (한 번 더 눌러야 삭제)
  const [confirmingDelete, setConfirmingDelete] = useState(false);
  // 상세 화면이 열리면 제목으로 포커스 이동 (화면낭독기가 바로 제목을 읽도록)
  const titleRef = useRef(null);
  const postId = post?.id;

  useEffect(() => {
    window.scrollTo({ top: 0, behavior: 'instant' });
    titleRef.current?.focus({ preventScroll: true });
  }, [postId]);

  // 지워졌거나 잘못된 글을 열었을 때
  if (!post || status === 'gone') {
    return (
      <section
        className="post-detail"
        aria-labelledby="post-detail-title"
      >
        <button
          type="button"
          className="text-button post-detail-back"
          onClick={onBack}
        >
          ← 목록으로
        </button>
        <div className="empty-state">
          <h2
            id="post-detail-title"
            ref={titleRef}
            tabIndex={-1}
          >
            게시글을 찾을 수 없어요.
          </h2>
          <p>삭제되었거나 볼 수 없는 글이에요.</p>
        </div>
      </section>
    );
  }

  const date = postDate(post.createdAt);
  return (
    <article
      className="post-detail"
      aria-labelledby="post-detail-title"
    >
      <button
        type="button"
        className="text-button post-detail-back"
        onClick={onBack}
      >
        ← 목록으로
      </button>

      {/* 머리: 분류 · 제목 · 작성자/날짜 */}
      <header className="post-detail-header">
        <Tag tone={post.category === 'RECRUITMENT' ? '' : 'subtle'}>{categoryLabel(post.category)}</Tag>
        <h1
          id="post-detail-title"
          ref={titleRef}
          tabIndex={-1}
        >
          {post.title}
        </h1>
        <p className="post-detail-meta">
          <span>{authorName(post)}</span>
          {date && (
            <>
              <span aria-hidden="true">·</span>
              <time dateTime={post.createdAt}>{date}</time>
            </>
          )}
          {post.editedAt && <span className="post-flag">수정됨</span>}
          {isDemo && !post.isMine && <span className="post-flag">샘플 게시글</span>}
        </p>
      </header>

      {/* 본문: 줄바꿈 그대로, 텍스트로만 넣음 (계약 §3) */}
      <div className="post-detail-body">
        <p>{post.body}</p>
      </div>

      {error && (
        <ActionNotice
          message={error.message}
          action={error.action}
          onAction={onAction}
          alert
        />
      )}

      {/* 내 글일 때만 수정·삭제. [수정]은 서버가 수정 기능을 줄 때만 (§14.4) */}
      {post.isMine && (
        <footer className="post-detail-actions">
          <div className="button-row">
            {canEdit(post) && (
              <button
                type="button"
                className="secondary"
                onClick={onEdit}
                disabled={deleting}
              >
                수정
              </button>
            )}
            <button
              type="button"
              className="text-button danger"
              onClick={() => setConfirmingDelete(true)}
              disabled={deleting}
            >
              삭제
            </button>
          </div>
          {(confirmingDelete || deleting) && (
            <div
              className="delete-confirm"
              role="alert"
            >
              <span>{retrying ? `응답이 없어 다시 지우는 중이에요. ${retrying.total}번 가운데 ${retrying.n}번째예요.` : '이 게시글을 삭제할까요?'}</span>
              <button
                type="button"
                className="secondary"
                onClick={onDelete}
                disabled={deleting}
              >
                {deleting ? '지우는 중…' : error?.action === 'retry' ? '다시 시도' : '삭제 확인'}
              </button>
              <button
                type="button"
                className="text-button"
                onClick={() => setConfirmingDelete(false)}
                disabled={deleting}
              >
                취소
              </button>
            </div>
          )}
        </footer>
      )}
    </article>
  );
}

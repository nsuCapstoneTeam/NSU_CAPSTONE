import { useState } from 'react';
import {
  DELETED_TEXT,
  appendPage,
  authorName,
  authorTags,
  bodyPreview,
  formatCommentTime,
  isLongBody,
} from '../comment-rules.js';
import CommentForm from './comment-form.jsx';

// 댓글 하나 (NSU-192): 작성자, 시각, 본문(길면 접음), 내 댓글이면 수정·삭제
//   comments: useEventComments 결과. 답글이 아닌 댓글이면 답글 목록과 답글 쓰기도 여기서 그린다
//   canWrite: 내 이름이 있어 쓸 수 있음
//   renderNotice(target): 이 댓글 근처에 보일 안내
export default function CommentItem({ comment, comments, canWrite, renderNotice }) {
  const [expanded, setExpanded] = useState(false);
  // 저장하지 못한 수정 글이 있으면 수정 칸을 연 채로 시작한다 (목록을 새로 불러 이 칸이 다시 그려진 경우)
  const draft = comments.editDrafts?.[comment.id];
  const [editing, setEditing] = useState(draft !== undefined);
  const [confirming, setConfirming] = useState(false);
  const [replying, setReplying] = useState(false);
  const { busy } = comments;
  const isReply = Boolean(comment.parentId);
  const long = !comment.isDeleted && isLongBody(comment.body);
  const time = formatCommentTime(comment.createdAt);
  const thread = isReply ? null : comments.replies[comment.id];
  const replyCount = comment.replyCount ?? 0;
  // 받은 답글 뒤에, 아직 받지 않은 페이지 뒤에 올 내 새 답글을 붙여 보인다
  const replyItems = thread ? appendPage(thread.items, thread.extra ?? []) : [];

  async function saveEdit(text) {
    const ok = await comments.update(comment, text);
    if (ok) setEditing(false);
    return ok;
  }

  async function sendReply(text) {
    const ok = await comments.reply(comment.id, text);
    if (ok) setReplying(false);
    return ok;
  }

  return (
    <li className={`ec-item${isReply ? ' is-reply' : ''}`}>
      <article
        className={`ec-comment${comment.isDeleted ? ' is-deleted' : ''}`}
        aria-label={comment.isDeleted ? DELETED_TEXT : `${authorName(comment)}의 ${isReply ? '답글' : '댓글'}`}
      >
        {comment.isDeleted ? (
          <p className="ec-deleted">{DELETED_TEXT}</p>
        ) : (
          <>
            <header className="ec-meta">
              <strong className="ec-author">{authorName(comment)}</strong>
              {authorTags(comment).map((tag) => (
                <span
                  key={tag}
                  className={`ec-tag${tag === '주최자' ? ' is-owner' : ''}`}
                >
                  {tag}
                </span>
              ))}
              {comment.isMine && <span className="ec-tag is-mine">내 {isReply ? '답글' : '댓글'}</span>}
              {time && (
                <time
                  className="ec-time"
                  dateTime={comment.createdAt}
                >
                  {time}
                </time>
              )}
              {comment.editedAt && <span className="ec-time">수정됨</span>}
            </header>

            {editing ? (
              <CommentForm
                label={`${isReply ? '답글' : '댓글'} 고치기`}
                initial={comment.body ?? ''}
                startText={draft}
                submitLabel="저장"
                busy={busy === `edit:${comment.id}`}
                locked={Boolean(busy) && busy !== `edit:${comment.id}`}
                autoFocus
                onSubmit={saveEdit}
                onCancel={() => {
                  setEditing(false);
                  comments.clearDraft(comment.id);
                }}
              />
            ) : (
              <>
                <p className="ec-body">{long && !expanded ? bodyPreview(comment.body) : comment.body}</p>
                {long && (
                  <button
                    type="button"
                    className="text-button ec-link"
                    aria-expanded={expanded}
                    onClick={() => setExpanded((open) => !open)}
                  >
                    {expanded ? '접기' : '더 보기'}
                  </button>
                )}
              </>
            )}

            {!editing && (
              <div className="ec-actions">
                {!isReply && canWrite && (
                  <button
                    type="button"
                    className="text-button ec-link"
                    aria-expanded={replying}
                    onClick={() => setReplying((open) => !open)}
                  >
                    답글 달기
                  </button>
                )}
                {comment.isMine && !confirming && (
                  <>
                    <button
                      type="button"
                      className="text-button ec-link"
                      disabled={Boolean(busy)}
                      onClick={() => {
                        setEditing(true);
                        setConfirming(false);
                      }}
                    >
                      수정
                    </button>
                    <button
                      type="button"
                      className="text-button ec-link danger"
                      disabled={Boolean(busy)}
                      onClick={() => setConfirming(true)}
                    >
                      삭제
                    </button>
                  </>
                )}
              </div>
            )}

            {confirming && (
              <div
                className="ec-confirm"
                role="group"
                aria-label="삭제 확인"
              >
                <p>
                  {isReply
                    ? '이 답글을 지울까요? 지우면 되돌릴 수 없어요.'
                    : replyCount
                      ? `이 댓글을 지울까요? 답글 ${replyCount}개는 남고, 이 자리에는 '${DELETED_TEXT}' 문구만 보여요.`
                      : '이 댓글을 지울까요? 지우면 되돌릴 수 없어요.'}
                </p>
                <div className="button-row">
                  <button
                    type="button"
                    className="secondary ec-small"
                    onClick={() => setConfirming(false)}
                  >
                    취소
                  </button>
                  <button
                    type="button"
                    className="primary ec-small ec-danger"
                    disabled={Boolean(busy)}
                    onClick={async () => {
                      const ok = await comments.remove(comment);
                      if (!ok) setConfirming(false);
                    }}
                  >
                    {busy === `delete:${comment.id}` ? '지우는 중' : '지우기'}
                  </button>
                </div>
              </div>
            )}
          </>
        )}
      </article>

      {!isReply && renderNotice(comment.id)}

      {!isReply && (replyCount > 0 || replying || replyItems.length > 0) && (
        <div className="ec-thread">
          {replyCount > 0 && (
            <button
              type="button"
              className="text-button ec-link ec-toggle"
              aria-expanded={Boolean(thread?.open)}
              onClick={() => comments.toggleReplies(comment.id)}
            >
              {thread?.open ? '답글 숨기기' : `답글 ${replyCount}개 보기`}
            </button>
          )}
          {thread?.open && (
            <>
              {replyItems.length > 0 && (
                <ul className="ec-list ec-replies">
                  {replyItems.map((item) => (
                    <CommentItem
                      key={item.id}
                      comment={item}
                      comments={comments}
                      canWrite={canWrite}
                      renderNotice={renderNotice}
                    />
                  ))}
                </ul>
              )}
              {thread.loading && <p className="ec-loading">답글을 불러오는 중이에요.</p>}
              {!thread.loading && thread.nextCursor && (
                <button
                  type="button"
                  className="text-button ec-link"
                  onClick={() => comments.loadMoreReplies(comment.id)}
                >
                  답글 더 보기
                </button>
              )}
            </>
          )}
          {replying && (
            <CommentForm
              label={`${authorName(comment)}에게 답글`}
              placeholder="답글을 적어 주세요."
              submitLabel="답글 등록"
              busy={busy === `reply:${comment.id}`}
              locked={Boolean(busy) && busy !== `reply:${comment.id}`}
              autoFocus
              onSubmit={sendReply}
              onCancel={() => setReplying(false)}
            />
          )}
        </div>
      )}
    </li>
  );
}

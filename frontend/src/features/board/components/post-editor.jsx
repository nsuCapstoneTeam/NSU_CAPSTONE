import Select from '../../../components/common/select.jsx';
import { BODY_MAX, CATEGORIES, TITLE_MAX, categoryLabel, clipCodePoints } from '../board-rules.js';
import ActionNotice from './action-notice.jsx';

// 글쓰기·수정 편집기 (NSU-264)
//   editor: use-board의 편집기 상태, myName: 내 표시 이름 (undefined면 읽는 중), nameFailed: 이름을 읽지 못함
//   onAction(action): 안내의 버튼 ('login'·'profile'·'identity'), onRetryName: 이름 다시 읽기
// 글자 수는 서버처럼 코드포인트로 셈 (maxLength는 UTF-16 단위라 쓰지 않음, 계약 §3)
export default function PostEditor({ editor, myName, nameFailed = false, onChange, onSubmit, onCancel, onRemoveSaved, onAction, onRetryName }) {
  const { mode, form, status, locked, retrying, error, savedPostId } = editor;
  const sending = status === 'sending';
  const loading = status === 'loading';
  // 응답을 못 받은 작성은 입력을 잠그고 같은 글로만 다시 보냄 (§5)
  const retryNext = locked || (mode === 'edit' && error?.action === 'retry');
  // 새 글은 게시글에 보일 이름을 확인한 뒤에만 보냄 (잠긴 작성의 결과 확인은 이름과 상관없이 보냄)
  const waitingName = mode === 'create' && !locked && typeof myName !== 'string';
  const submitLabel = sending ? '보내는 중…' : retryNext ? '다시 시도' : mode === 'edit' ? '수정 저장' : '게시글 저장';

  function submit(e) {
    e.preventDefault();
    onSubmit();
  }

  return (
    <form
      className="panel post-editor stacked-form"
      onSubmit={submit}
      aria-busy={sending || loading}
    >
      <h2>{mode === 'edit' ? '게시글 수정' : '새 게시글'}</h2>
      {loading && <p className="board-note">지금 내용을 불러오는 중이에요.</p>}
      <fieldset
        className="post-editor-fields"
        disabled={locked || sending || loading}
      >
        <Select
          label="분류"
          value={categoryLabel(form.category)}
          options={CATEGORIES.map((c) => c.label)}
          onChange={(label) => onChange({ category: CATEGORIES.find((c) => c.label === label)?.key ?? form.category })}
        />
        <label>
          제목
          <input
            required
            value={form.title}
            onChange={(e) => onChange({ title: clipCodePoints(e.target.value, TITLE_MAX) })}
          />
        </label>
        <label>
          내용
          <textarea
            required
            rows={6}
            value={form.body}
            onChange={(e) => onChange({ body: clipCodePoints(e.target.value, BODY_MAX) })}
          />
        </label>
      </fieldset>
      {/* 쓰기 전에 표시 이름 확인 (계약 §4.1) */}
      {mode === 'create' && typeof myName === 'string' && (
        <p className="board-note">게시글에 &lsquo;{myName}&rsquo;로 표시됩니다.</p>
      )}
      {waitingName && myName === undefined && !nameFailed && (
        <p
          className="board-note"
          role="status"
        >
          게시글에 보일 이름을 확인하는 중이에요.
        </p>
      )}
      {waitingName && myName === undefined && nameFailed && (
        <div className="board-notice">
          <p>게시글에 보일 이름을 확인하지 못했어요. 이름을 확인한 뒤에 올릴 수 있어요.</p>
          <button
            type="button"
            className="text-button"
            onClick={onRetryName}
          >
            다시 확인
          </button>
        </div>
      )}
      {mode === 'create' && myName === null && (
        <ActionNotice
          message="프로필에 표시 이름이 없어 글을 쓸 수 없어요. 마이페이지에서 프로필을 먼저 저장해 주세요."
          action="profile"
          onAction={onAction}
        />
      )}
      {retrying && (
        <p
          className="board-note"
          role="status"
        >
          응답이 없어 다시 보내는 중이에요. {retrying.total}번 가운데 {retrying.n}번째예요.
        </p>
      )}
      {error && (
        <ActionNotice
          message={error.message}
          action={error.action}
          onAction={onAction}
          alert
        />
      )}
      {savedPostId && (
        <button
          type="button"
          className="secondary"
          onClick={onRemoveSaved}
          disabled={sending}
        >
          이미 저장된 글 지우기
        </button>
      )}
      <div className="button-row">
        <button
          className="primary"
          type="submit"
          disabled={sending || loading || waitingName}
        >
          {submitLabel}
        </button>
        <button
          className="secondary"
          type="button"
          onClick={onCancel}
          disabled={sending}
        >
          {mode === 'create' && locked ? '작성 취소' : '취소'}
        </button>
      </div>
    </form>
  );
}

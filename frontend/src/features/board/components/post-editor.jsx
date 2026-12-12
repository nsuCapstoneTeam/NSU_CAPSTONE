import Select from '../../../components/common/select.jsx';
import { BODY_MAX, CATEGORIES, TITLE_MAX, categoryLabel } from '../board-rules.js';
import ActionNotice from './action-notice.jsx';

// 글쓰기·수정 편집기 (NSU-264)
//   editor: use-board의 편집기 상태, myName: 내 표시 이름 (undefined면 읽는 중)
//   onAction(action): 안내의 버튼 ('login'·'profile'·'identity')
export default function PostEditor({ editor, myName, onChange, onSubmit, onCancel, onRemoveSaved, onAction }) {
  const { mode, form, status, locked, retrying, error, savedPostId } = editor;
  const sending = status === 'sending';
  const loading = status === 'loading';
  // 응답을 못 받은 작성은 입력을 잠그고 같은 글로만 다시 보냄 (§5)
  const retryNext = locked || (mode === 'edit' && error?.action === 'retry');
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
            maxLength={TITLE_MAX}
            value={form.title}
            onChange={(e) => onChange({ title: e.target.value })}
          />
        </label>
        <label>
          내용
          <textarea
            required
            maxLength={BODY_MAX}
            rows={6}
            value={form.body}
            onChange={(e) => onChange({ body: e.target.value })}
          />
        </label>
      </fieldset>
      {/* 쓰기 전에 표시 이름 확인 (계약 §4.1) */}
      {mode === 'create' && typeof myName === 'string' && (
        <p className="board-note">게시글에 &lsquo;{myName}&rsquo;로 표시됩니다.</p>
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
          disabled={sending || loading}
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

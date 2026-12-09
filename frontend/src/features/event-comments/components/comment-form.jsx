import { useId, useState } from 'react';
import { BODY_MAX, bodyLength, bodyProblem } from '../comment-rules.js';

// 댓글·답글·수정 입력 칸 (NSU-192)
//   initial: 고치기 전 글 (수정할 때). 바뀐 게 없으면 [저장]을 끈다
//   startText: 칸에 처음 넣을 글. 없으면 initial (저장하지 못한 수정 글을 이어 쓸 때)
//   submitLabel: 보내기 버튼 글자
//   busy: 이 칸의 요청을 보내는 중. 그동안 글을 고칠 수 없다(보낸 글과 칸의 글이 달라지지 않게)
//   locked: 다른 요청을 보내는 중이라 잠시 못 보냄
//   disabled: 쓸 수 없음 (이름이 없을 때 등)
//   onSubmit(text): 성공하면 true를 돌려준다. 성공하면 칸을 비우고, 실패하면 글을 그대로 둔다
//   onCancel: 있으면 [취소] 버튼을 그린다
export default function CommentForm({
  label,
  initial = '',
  startText,
  placeholder,
  submitLabel = '등록',
  busy = false,
  locked = false,
  disabled = false,
  autoFocus = false,
  onSubmit,
  onCancel,
  children,
}) {
  const [text, setText] = useState(startText ?? initial);
  // 보내기를 누른 뒤에만 문제를 보인다
  const [tried, setTried] = useState(false);
  const id = useId();
  const problem = bodyProblem(text);
  const count = bodyLength(text);
  const unchanged = initial !== '' && text.trim() === initial.trim();

  async function submit(event) {
    event.preventDefault();
    setTried(true);
    if (problem || busy || locked || disabled || unchanged) return;
    const ok = await onSubmit(text);
    if (ok && !initial) {
      setText('');
      setTried(false);
    }
  }

  return (
    <form
      className="ec-form"
      onSubmit={submit}
      noValidate
    >
      <label
        className="ec-sr-only"
        htmlFor={id}
      >
        {label}
      </label>
      <textarea
        id={id}
        value={text}
        rows={initial ? 4 : 3}
        maxLength={BODY_MAX * 2}
        placeholder={placeholder}
        disabled={disabled}
        readOnly={busy}
        aria-busy={busy}
        autoFocus={autoFocus}
        aria-invalid={tried && Boolean(problem)}
        aria-describedby={`${id}-foot`}
        onChange={(event) => setText(event.target.value)}
      />
      <div
        className="ec-form-foot"
        id={`${id}-foot`}
      >
        <span className="ec-form-note">
          {tried && problem ? <span className="ec-error">{problem}</span> : children}
        </span>
        <span className={`ec-count${count > BODY_MAX ? ' is-over' : ''}`}>
          {count}/{BODY_MAX}
        </span>
        {onCancel && (
          <button
            type="button"
            className="secondary ec-small"
            onClick={onCancel}
          >
            취소
          </button>
        )}
        <button
          type="submit"
          className="primary ec-small"
          disabled={busy || locked || disabled || unchanged}
        >
          {busy ? '보내는 중' : submitLabel}
        </button>
      </div>
    </form>
  );
}

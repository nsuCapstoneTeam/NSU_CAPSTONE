import { useEffect, useId, useRef, useState } from 'react';
import Icon from '../../components/common/icon.jsx';
import { WARRANTY_CHECKBOX, WARRANTY_INTRO, WARRANTY_ROWS } from './music-rights-warranty.js';
import { LICENSE_MAX_COUNT, QUESTIONS, blockedAnswer, licenseFilesProblem, rightsProblem } from './music-upload-rules.js';

// 권리 확인과 이용 동의 모달 (NSU-200, 계약 docs/api/04_music.md §2.1)
// 네 질문, (다른 권리자가 있으면) 이용허락서, 동의 문구를 한 번에 보고 [동의하고 완료]를 누르면 onConfirm(답)을 부른다.
// 완료하지 않고 나가면(✕, 취소, Esc) onDismiss를 부르고, 부른 쪽이 고른 답과 동의를 처음 상태로 돌린다.
// 바깥(어두운 곳)을 눌러서는 닫히지 않는다. 실수로 눌러 답이 지워지지 않게 하기 위해서다.
//   open: 열림 여부, initial: 처음 보일 답(다시 확인할 때는 마친 답), disabled: 올리는 중
export default function RightsDialog({ open, initial, disabled, onConfirm, onDismiss }) {
  const ref = useRef(null);
  // 열려 있다고 알고 있는지. 완료로 닫을 때 close 이벤트를 '나가기'로 잘못 보지 않게 한다
  const openRef = useRef(false);
  const [draft, setDraft] = useState(initial);
  const ids = useId();

  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    openRef.current = open;
    if (open && !dialog.open) dialog.showModal();
    if (!open && dialog.open) dialog.close();
  }, [open]);

  const update = (key, value) => setDraft((prev) => ({ ...prev, [key]: value }));
  const problem = rightsProblem(draft);
  const blocked = blockedAnswer(draft);

  return (
    <dialog
      ref={ref}
      className="mu-dialog"
      aria-labelledby={`${ids}-title`}
      onCancel={(e) => {
        // Esc: 브라우저가 닫기 전에 나가기로 처리한다
        e.preventDefault();
        onDismiss();
      }}
      onClose={() => {
        // 다른 방법으로 닫혔는데 아직 열려 있다고 알고 있으면 나가기로 본다
        if (openRef.current) onDismiss();
      }}
    >
      <div className="mu-dialog-head">
        <h3 id={`${ids}-title`}>권리 확인과 이용 동의</h3>
        <button
          type="button"
          className="icon-button"
          aria-label="닫기 (고른 답이 지워져요)"
          onClick={onDismiss}
        >
          <Icon
            name="close"
            size={18}
          />
        </button>
      </div>
      <p className="mu-hint">
        네 질문에 답하고 아래 내용을 확인한 뒤 [동의하고 완료]를 눌러 주세요. 완료하지 않고 닫으면 고른 답이 지워져요.
      </p>

      <div className="mu-dialog-body">
        {QUESTIONS.map(({ key, question, help }) => (
          <fieldset
            key={key}
            className="mu-question"
            disabled={disabled}
          >
            <legend>{question}</legend>
            {help && <p className="mu-hint">{help}</p>}
            <div className="mu-choices">
              {[
                [true, '예'],
                [false, '아니요'],
              ].map(([value, label]) => (
                <label key={label}>
                  <input
                    type="radio"
                    name={`${ids}-${key}`}
                    checked={draft[key] === value}
                    onChange={() => update(key, value)}
                  />
                  {label}
                </label>
              ))}
            </div>
          </fieldset>
        ))}
        {blocked && (
          <p
            className="mu-gate"
            role="status"
          >
            {blocked}
          </p>
        )}

        {draft.hasThirdPartyRights === true && (
          <div className="mu-field">
            <span
              className="mu-label"
              id={`${ids}-license-label`}
            >
              이용허락서 <small>PDF, JPEG, PNG, 파일당 5MB 이하, {LICENSE_MAX_COUNT}개까지</small>
            </span>
            <label className="upload-box mu-file">
              <Icon
                name="file"
                size={22}
              />
              <span>권리자별 이용허락서 고르기</span>
              <input
                type="file"
                multiple
                accept=".pdf,.jpg,.jpeg,.png,application/pdf,image/jpeg,image/png"
                aria-labelledby={`${ids}-license-label`}
                disabled={disabled}
                onChange={(e) => {
                  update('licenseFiles', [...draft.licenseFiles, ...e.target.files]);
                  e.target.value = '';
                }}
              />
            </label>
            {draft.licenseFiles.length > 0 && (
              <ul className="mu-licenses">
                {draft.licenseFiles.map((file, index) => (
                  <li key={`${file.name}-${index}`}>
                    <span>{file.name}</span>
                    <button
                      type="button"
                      className="text-button"
                      disabled={disabled}
                      onClick={() =>
                        update(
                          'licenseFiles',
                          draft.licenseFiles.filter((_, i) => i !== index),
                        )
                      }
                    >
                      빼기
                    </button>
                  </li>
                ))}
              </ul>
            )}
            {licenseFilesProblem(draft.licenseFiles) && <p className="error">{licenseFilesProblem(draft.licenseFiles)}</p>}
          </div>
        )}

        <div className="mu-terms">
          <p>{WARRANTY_INTRO}</p>
          <dl>
            {WARRANTY_ROWS.map(([term, body]) => (
              <div key={term}>
                <dt>{term}</dt>
                <dd>{body}</dd>
              </div>
            ))}
          </dl>
          <p className="mu-consent">
            <strong>[필수]</strong> {WARRANTY_CHECKBOX}
          </p>
        </div>
      </div>

      <div className="mu-dialog-foot">
        {problem && !blocked && (
          <span
            className="mu-hint"
            id={`${ids}-why`}
          >
            {problem}
          </span>
        )}
        <button
          type="button"
          className="secondary"
          onClick={onDismiss}
        >
          취소
        </button>
        <button
          type="button"
          className="primary"
          disabled={disabled || Boolean(problem)}
          aria-describedby={problem && !blocked ? `${ids}-why` : undefined}
          onClick={() => onConfirm(draft)}
        >
          동의하고 완료
        </button>
      </div>
    </dialog>
  );
}

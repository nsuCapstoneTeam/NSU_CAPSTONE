import { useEffect, useId, useRef, useState } from 'react';
import Icon from '../../components/common/icon.jsx';
import { WARRANTY_CHECKBOX, WARRANTY_INTRO, WARRANTY_ROWS } from './music-rights-warranty.js';
import {
  EMPTY_FORM,
  LICENSE_MAX_COUNT,
  QUESTIONS,
  TITLE_MAX,
  audioFileProblem,
  blockedAnswer,
  durationNote,
  formProblems,
  licenseFilesProblem,
  songTags,
} from './music-upload-rules.js';
import { useMusicUpload } from './use-music-upload.js';
import './music-upload.css';

// 마이페이지 '작업물' 메뉴의 곡 올리기 칸 (NSU-200, 계약 docs/api/04_music.md §2)
// 곡 파일, 제목, 기본값 없는 권리 질문 네 개, (있으면) 이용허락서, 권리 확인·이용 동의를 받아 올린다.
// 상태와 요청은 use-music-upload.js, 입력 규칙과 문구는 music-upload-rules.js에 있다.
// api, identity: 테스트에서 바꿔 끼운다 (화면에서는 넘기지 않음)
export default function MusicUploadPanel({ isDemo, active, api, identity }) {
  const upload = useMusicUpload({ isDemo, ...(api ? { api } : {}), ...(identity ? { identity } : {}) });
  const { identityState, busy, retry, notice, waitUntil, songs, termsChanged } = upload;
  const [form, setForm] = useState(EMPTY_FORM);
  // 브라우저가 잰 길이(초). 모르면 null
  const [duration, setDuration] = useState(null);
  // [올리기]를 눌렀는데 빠진 것이 있으면 이유 목록을 보인다
  const [showProblems, setShowProblems] = useState(false);
  const audioRef = useRef(null);
  const fileInputRef = useRef(null);
  const termsRef = useRef(null);
  const ids = useId();

  const update = (key, value) => setForm((prev) => ({ ...prev, [key]: value }));

  // 고른 파일을 브라우저 임시 주소로 미리 듣기 (서버에 보내기 전)
  useEffect(() => {
    if (!form.file || !audioRef.current) return undefined;
    const url = URL.createObjectURL(form.file);
    audioRef.current.src = url;
    return () => URL.revokeObjectURL(url);
  }, [form.file]);

  // 다른 메뉴로 가면 미리 듣기를 멈춤
  useEffect(() => {
    if (!active) audioRef.current?.pause();
  }, [active]);

  // 서버가 동의 문구가 바뀌었다고 하면 동의를 풀고 문구로 이동 (계약 §2.3 "화면이 할 일")
  const [seenTerms, setSeenTerms] = useState(termsChanged);
  if (seenTerms !== termsChanged) {
    setSeenTerms(termsChanged);
    setForm((prev) => ({ ...prev, agreed: false }));
  }
  useEffect(() => {
    if (termsChanged) termsRef.current?.scrollIntoView({ block: 'center' });
  }, [termsChanged]);

  const problems = formProblems(form);
  const blocked = blockedAnswer(form);
  const identityBlocked = identityState === 'unverified';
  const waiting = Boolean(waitUntil);
  const canSubmit = !busy && !identityBlocked && !waiting && identityState !== 'checking';

  function chooseFile(file) {
    setDuration(null);
    update('file', file ?? null);
  }

  async function submit(event) {
    event.preventDefault();
    if (problems.length) {
      setShowProblems(true);
      return;
    }
    setShowProblems(false);
    const ok = await upload.submit(form);
    if (ok) {
      // 다음 곡을 위해 비움. 같은 파일을 다시 고를 수 있게 입력 칸도 비움
      setForm(EMPTY_FORM);
      setDuration(null);
      if (fileInputRef.current) fileInputRef.current.value = '';
    }
  }

  return (
    <section
      className="panel mu-panel"
      aria-labelledby={`${ids}-title`}
    >
      <h2 id={`${ids}-title`}>곡 올리기</h2>
      <p className="mu-lead">
        추천에 쓸 곡을 올려요. 56~60초 길이의 MP3 파일 하나(10MB 이하)를 올리고, 곡은 3개까지 올릴 수 있어요.
      </p>
      {isDemo && <p className="mu-hint">체험 모드예요. 올리기를 눌러도 서버에 보내지 않아요.</p>}

      {identityState === 'checking' && (
        <p
          className="mu-hint"
          role="status"
        >
          실명 본인확인 상태를 확인하고 있어요.
        </p>
      )}
      {identityBlocked && (
        <p
          className="mu-gate"
          role="status"
        >
          곡은 실명 본인확인을 마친 아티스트만 올릴 수 있어요. 프로필 메뉴의 검증 현황에서 먼저 받아 주세요.
        </p>
      )}

      <form
        className="mu-form"
        noValidate
        onSubmit={submit}
      >
        <div className="mu-field">
          <span
            className="mu-label"
            id={`${ids}-file-label`}
          >
            곡 파일
          </span>
          <label className="upload-box mu-file">
            <Icon
              name="music"
              size={24}
            />
            <span>{form.file ? '다른 파일 고르기' : 'MP3 파일 고르기'}</span>
            <input
              ref={fileInputRef}
              type="file"
              accept=".mp3,audio/mpeg"
              aria-labelledby={`${ids}-file-label`}
              disabled={busy}
              onChange={(e) => chooseFile(e.target.files[0])}
            />
          </label>
          {form.file && (
            <div className="mu-file-picked">
              <p className="file-name">{form.file.name}</p>
              {audioFileProblem(form.file) ? (
                <p className="error">{audioFileProblem(form.file)}</p>
              ) : (
                <>
                  <audio
                    ref={audioRef}
                    controls
                    onLoadedMetadata={(e) => setDuration(e.currentTarget.duration)}
                  />
                  {durationNote(duration) && <small>{durationNote(duration)}</small>}
                </>
              )}
            </div>
          )}
        </div>

        <label className="mu-field">
          <span className="mu-label">곡 제목</span>
          <input
            value={form.title}
            maxLength={TITLE_MAX + 20}
            disabled={busy}
            onChange={(e) => update('title', e.target.value)}
            placeholder="행사 관계자에게 보일 제목"
          />
        </label>

        {QUESTIONS.map(({ key, question, help }) => (
          <fieldset
            key={key}
            className="mu-question"
            disabled={busy}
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
                    checked={form[key] === value}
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

        {form.hasThirdPartyRights === true && (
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
                disabled={busy}
                onChange={(e) => {
                  update('licenseFiles', [...form.licenseFiles, ...e.target.files]);
                  e.target.value = '';
                }}
              />
            </label>
            {form.licenseFiles.length > 0 && (
              <ul className="mu-licenses">
                {form.licenseFiles.map((file, index) => (
                  <li key={`${file.name}-${index}`}>
                    <span>{file.name}</span>
                    <button
                      type="button"
                      className="text-button"
                      disabled={busy}
                      onClick={() =>
                        update(
                          'licenseFiles',
                          form.licenseFiles.filter((_, i) => i !== index),
                        )
                      }
                    >
                      빼기
                    </button>
                  </li>
                ))}
              </ul>
            )}
            {licenseFilesProblem(form.licenseFiles) && <p className="error">{licenseFilesProblem(form.licenseFiles)}</p>}
          </div>
        )}

        <div
          ref={termsRef}
          className="mu-terms"
        >
          <h3>권리 확인과 이용 동의</h3>
          <p>{WARRANTY_INTRO}</p>
          <dl>
            {WARRANTY_ROWS.map(([term, body]) => (
              <div key={term}>
                <dt>{term}</dt>
                <dd>{body}</dd>
              </div>
            ))}
          </dl>
          <label className="mu-agree">
            <input
              type="checkbox"
              checked={form.agreed}
              disabled={busy}
              onChange={(e) => update('agreed', e.target.checked)}
            />
            <span>
              <strong>[필수]</strong> {WARRANTY_CHECKBOX}
            </span>
          </label>
        </div>

        {showProblems && problems.length > 0 && (
          <ul
            className="mu-problems error"
            role="alert"
          >
            {problems.map((text) => (
              <li key={text}>{text}</li>
            ))}
          </ul>
        )}

        {notice && (
          <p
            className={`mu-notice ${notice.tone === 'error' ? 'error' : 'ok'}`}
            role={notice.tone === 'error' ? 'alert' : 'status'}
          >
            {notice.text}
          </p>
        )}

        <div className="mu-actions">
          <button
            type="submit"
            className="primary"
            disabled={!canSubmit}
          >
            {busy ? '올리는 중' : '올리기'}
          </button>
          {busy && (
            <span
              className="mu-hint"
              role="status"
            >
              {retry ? `연결이 끊겨 같은 파일로 다시 보내고 있어요 (${retry.n}/${retry.total})` : '파일 크기에 따라 시간이 걸릴 수 있어요.'}
            </span>
          )}
          {waiting && !busy && <span className="mu-hint">기다린 뒤 다시 누를 수 있어요.</span>}
        </div>
      </form>

      {songs.length > 0 && (
        <div className="mu-songs">
          <h3>이번에 올린 곡</h3>
          <ul>
            {songs.map((song) => (
              <li key={song.musicId}>
                <strong>{song.title}</strong>
                <span className="mu-tags">
                  {songTags(song).map((tag) => (
                    <span
                      key={tag.text}
                      className={`mu-tag is-${tag.tone}`}
                    >
                      {tag.text}
                    </span>
                  ))}
                </span>
              </li>
            ))}
          </ul>
          <p className="mu-hint">곡 목록은 아직 서버에서 불러오지 않아, 이 화면에서 올린 곡만 보여요.</p>
        </div>
      )}
    </section>
  );
}

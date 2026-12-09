import { useEffect, useId, useRef, useState } from 'react';
import Icon from '../../components/common/icon.jsx';
import { DEMO_REGISTRY } from '../music-upload/demo-music-store.js';
import { songTags, waitText } from '../music-upload/music-upload-rules.js';
import {
  CERTIFICATE_ACCEPT,
  DEMO_MATCH_SCOPE,
  DEMO_SCOPE,
  MATCH_SCOPE,
  REGISTRATION_NUMBER_MAX,
  certificateProblem,
  formProblems,
  matchTitle,
  registrationNumberProblem,
} from './copyright-rules.js';
import { useCopyrightRegistration } from './use-copyright-registration.js';
import './copyright.css';

// 곡 저작권 등록 정보 제출·대조 결과 (NSU-199, 계약 docs/api/04_music.md §3, 시연 4단계)
// 주소 /mypage/music/{musicId}/copyright로 연다. 곡 제목은 내 곡 목록에서 찾는다(§1.2)
//   onBack: 마이페이지 작업물로, onLogin: 로그인 시간이 지났을 때, onIdentity: 본인확인하러(마이페이지 프로필)
const formatBytes = (bytes) => (bytes < 1024 * 1024 ? `${Math.max(1, Math.round(bytes / 1024))}KB` : `${(bytes / (1024 * 1024)).toFixed(1)}MB`);

// role: 로그인한 역할. 곡을 올린 아티스트만 낼 수 있어 행사 관계자에게는 안내만 보인다 (계약 §3.2 검사 2)
export default function CopyrightPage({ role = 'artist', onBack, ...props }) {
  if (role !== 'artist') {
    return (
      <section
        className="cr-page"
        aria-labelledby="cr-only-artist"
      >
        <div className="panel cr-only-artist">
          <h1
            id="cr-only-artist"
            tabIndex={-1}
          >
            아티스트 계정만 쓸 수 있는 화면이에요.
          </h1>
          <p>곡 저작권 등록 정보는 그 곡을 올린 아티스트가 내요.</p>
          <button
            type="button"
            className="secondary"
            onClick={onBack}
          >
            마이페이지로 가기
          </button>
        </div>
      </section>
    );
  }
  return (
    <CopyrightForm
      onBack={onBack}
      {...props}
    />
  );
}

function CopyrightForm({ musicId, onBack, onLogin, onIdentity, api }) {
  const state = useCopyrightRegistration({ musicId, ...(api ? { api } : {}) });
  const { listStatus, listMessage, song, busy, result, notice, waitSeconds, isDemo } = state;
  const [registrationNumber, setRegistrationNumber] = useState('');
  const [certificate, setCertificate] = useState(null);
  // 제출을 누른 뒤에만 빠진 것을 보인다
  const [tried, setTried] = useState(false);
  const ids = useId();
  const problems = formProblems({ registrationNumber, certificate });
  const waiting = waitSeconds > 0;
  // 결과가 나오면 결과 칸이 보이게 한다 (입력 칸 아래에 있어 화면 밖일 수 있음). 부드럽게 움직이지 않는다
  const resultRef = useRef(null);
  useEffect(() => {
    if (result) resultRef.current?.scrollIntoView({ block: 'nearest' });
  }, [result]);

  async function submit(event) {
    event.preventDefault();
    setTried(true);
    if (problems.length || busy || waiting) return;
    await state.submit({ registrationNumber, certificate });
  }

  return (
    <section
      className="cr-page"
      aria-labelledby={`${ids}-title`}
    >
      <button
        type="button"
        className="text-button cr-back"
        onClick={onBack}
      >
        <Icon
          name="chevron-left"
          size={16}
        />
        마이페이지 작업물로 돌아가기
      </button>

      <header className="cr-head">
        <h1
          id={`${ids}-title`}
          tabIndex={-1}
        >
          저작권 등록 정보 내기
        </h1>
        <p>저작권 등록번호와 등록증을 내면, 등록부의 번호, 분류, 제호, 저작자 이름과 대조해 결과를 보여 줘요.</p>
      </header>

      <div className="cr-layout">
        <section
          className="panel cr-song"
          aria-labelledby={`${ids}-song`}
        >
          <h2 id={`${ids}-song`}>대조할 곡</h2>
          {listStatus === 'loading' && <p className="cr-muted">내 곡 목록을 불러오는 중이에요.</p>}
          {listStatus === 'ready' && song && (
            <>
              <strong className="cr-song-title">{song.title}</strong>
              {songTags(song).length > 0 && (
                <span className="cr-tags">
                  {songTags(song).map((tag) => (
                    <span
                      key={tag.text}
                      className={`cr-tag is-${tag.tone}`}
                    >
                      {tag.text}
                    </span>
                  ))}
                </span>
              )}
              {song.isRegistrationMatched && result?.type !== 'match' && (
                <p className="cr-muted">이미 일치한 곡이에요. 다른 등록번호를 내면 새로 대조하고, 맞지 않으면 지금 결과가 그대로 남아요.</p>
              )}
              <p className="cr-muted">곡 제목이 등록부의 제호와 같아야 일치해요.</p>
            </>
          )}
          {listStatus === 'ready' && !song && (
            <p className="cr-muted">내 곡 목록에서 이 곡을 찾지 못했어요. 지운 곡이거나 주소의 곡 ID가 다를 수 있어요. 낼 수는 있고, 결과는 서버가 알려 줘요.</p>
          )}
          {listStatus === 'error' && (
            <div className="cr-muted">
              <p>{listMessage}</p>
              <button
                type="button"
                className="text-button cr-link"
                onClick={state.reloadList}
              >
                다시 불러오기
              </button>
            </div>
          )}
          <p className="cr-id">
            곡 ID <code>{musicId}</code>
          </p>
        </section>

        <form
          className="panel cr-form"
          onSubmit={submit}
          noValidate
          aria-labelledby={`${ids}-form`}
        >
          <h2 id={`${ids}-form`}>등록 정보</h2>
          <label>
            저작권 등록번호
            <input
              value={registrationNumber}
              maxLength={REGISTRATION_NUMBER_MAX * 2}
              autoComplete="off"
              spellCheck={false}
              disabled={busy}
              aria-invalid={tried && Boolean(registrationNumberProblem(registrationNumber))}
              aria-describedby={`${ids}-number-note`}
              onChange={(e) => {
                setRegistrationNumber(e.target.value);
                state.clearNotice();
              }}
            />
            <small
              id={`${ids}-number-note`}
              className="cr-note"
            >
              한국저작권위원회 저작권 등록번호, {REGISTRATION_NUMBER_MAX}자까지
            </small>
          </label>

          <div className="cr-field">
            <span
              className="cr-label"
              id={`${ids}-cert`}
            >
              등록증
            </span>
            <label className="upload-box cr-file">
              <Icon
                name="file"
                size={22}
              />
              <span>{certificate ? '다른 파일 고르기' : '등록증 파일 고르기'}</span>
              <input
                type="file"
                accept={CERTIFICATE_ACCEPT}
                disabled={busy}
                aria-labelledby={`${ids}-cert`}
                aria-describedby={`${ids}-cert-note`}
                onChange={(e) => {
                  setCertificate(e.target.files[0] ?? null);
                  state.clearNotice();
                }}
              />
            </label>
            {certificate ? (
              <p className="cr-picked">
                {certificate.name} <small>{formatBytes(certificate.size)}</small>
                {certificateProblem(certificate) && <span className="cr-error">{certificateProblem(certificate)}</span>}
              </p>
            ) : null}
            <small
              id={`${ids}-cert-note`}
              className="cr-note"
            >
              PDF, JPEG, PNG 파일 하나, 5MB 이하. 등록증은 보관만 하고 다른 사람에게 보이지 않아요.
            </small>
          </div>

          {tried && problems.length > 0 && (
            <ul
              className="cr-problems"
              role="alert"
            >
              {problems.map((p) => (
                <li key={p}>{p}</li>
              ))}
            </ul>
          )}

          {notice && (
            <div
              className="cr-notice"
              role="alert"
            >
              <p>{notice.message}</p>
              {notice.kind === 'login' && (
                <button
                  type="button"
                  className="text-button cr-link"
                  onClick={onLogin}
                >
                  다시 로그인
                </button>
              )}
              {notice.kind === 'identity' && (
                <button
                  type="button"
                  className="text-button cr-link"
                  onClick={onIdentity}
                >
                  본인확인하러 가기
                </button>
              )}
            </div>
          )}

          <div className="cr-actions">
            <button
              type="submit"
              className="primary"
              disabled={busy || waiting}
            >
              {busy ? '대조하는 중' : '등록부와 대조하기'}
            </button>
            {waiting && <span className="cr-wait">{waitText(waitSeconds)} 뒤에 다시 낼 수 있어요</span>}
          </div>
          <p className="cr-note">응답을 받지 못하면 자동으로 다시 보내지 않아요. 다시 내도 곡의 결과는 같아요.</p>
        </form>
      </div>

      <div
        ref={resultRef}
        aria-live="polite"
      >
        {result?.type === 'match' && song && (
          <section className="panel cr-result is-match">
            <span className="cr-result-mark">
              <Icon
                name="check"
                size={18}
              />
            </span>
            <div>
              <h2>{matchTitle(song)}</h2>
              {/* 체험판은 등록번호와 곡 제목만 비교한다(본인확인 이름이 없음). 서버 결과만 이름 비교를 말한다 */}
              <p>{isDemo ? DEMO_MATCH_SCOPE : MATCH_SCOPE}</p>
              {song.registrySource === 'DEMO' && <p className="cr-muted">{DEMO_SCOPE}</p>}
            </div>
          </section>
        )}
        {result?.type === 'mismatch' && (
          <section className="panel cr-result is-mismatch">
            <div>
              <h2>등록부와 맞지 않아요</h2>
              <p>{result.message}</p>
              <p className="cr-muted">곡은 바뀌지 않았고, 일치 표시도 생기지 않아요.</p>
            </div>
          </section>
        )}
      </div>

      {isDemo && (
        <p className="cr-demo">
          체험판에서는 서버에 보내지 않아요. 예시 등록번호 <code>{DEMO_REGISTRY.registrationNumber}</code>: 제목이 &lsquo;{DEMO_REGISTRY.title}&rsquo;인 곡에
          내면 일치하고, 다른 곡에 내면 맞지 않아요. 등록증은 아무 PDF, JPEG, PNG 파일이나 골라도 돼요.
        </p>
      )}
    </section>
  );
}

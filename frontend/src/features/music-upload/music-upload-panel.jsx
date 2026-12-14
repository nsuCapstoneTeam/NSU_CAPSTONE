import { useEffect, useId, useRef, useState } from 'react';
import Icon from '../../components/common/icon.jsx';
import SoundWave from '../../components/common/sound-wave.jsx';
import { musicCopyrightPath, openInApp } from '../../routes.js';
import {
  EMPTY_FORM,
  EMPTY_RIGHTS,
  TITLE_MAX,
  audioFileProblem,
  durationNote,
  formProblems,
  deletedSongView,
  rightsSummary,
  songTags,
  waitText,
} from './music-upload-rules.js';
import RightsDialog from './rights-dialog.jsx';
import { useMusicUpload } from './use-music-upload.js';
import './music-upload.css';

// 마이페이지 '작업물' 메뉴의 곡 올리기 칸 (NSU-200, 계약 docs/api/04_music.md §2)
// 곡 파일과 제목을 받고, 권리 질문 네 개·이용허락서·동의는 권리 확인 모달(rights-dialog.jsx)에서 한 번에 받는다.
// 상태와 요청은 use-music-upload.js, 입력 규칙과 문구는 music-upload-rules.js에 있다.

// aiTurnedOn: AI 추천이 켜져 있는지 (같은 메뉴 맨 위 AI 추천 칸의 상태, null이면 모름). onGoToAi: [AI 추천 켜러 가기] (NSU-268)
// api, identity: 테스트에서 바꿔 끼운다 (화면에서는 넘기지 않음)
export default function MusicUploadPanel({ isDemo, active, aiTurnedOn = null, onGoToAi, api, identity }) {
  const upload = useMusicUpload({ isDemo, active, aiTurnedOn, ...(api ? { api } : {}), ...(identity ? { identity } : {}) });
  const {
    identityState,
    busy,
    retry,
    notice,
    waitUntil,
    waitSeconds,
    songs,
    listFailed,
    deletedSongs,
    processing,
    waitingForAi,
    pollStopped,
    termsChanged,
    termsStale,
  } = upload;
  const [form, setForm] = useState(EMPTY_FORM);
  // 브라우저가 잰 길이(초). 모르면 null
  const [duration, setDuration] = useState(null);
  // [올리기]를 눌렀는데 빠진 것이 있으면 이유 목록을 보인다
  const [showProblems, setShowProblems] = useState(false);
  // 권리 확인 모달: 열림 여부와, 열 때마다 새로 그리기 위한 번호
  const [rightsOpen, setRightsOpen] = useState(false);
  const [rightsKey, setRightsKey] = useState(0);
  const audioRef = useRef(null);
  const fileInputRef = useRef(null);
  const rightsButtonRef = useRef(null);
  const ids = useId();

  const update = (key, value) => setForm((prev) => ({ ...prev, [key]: value }));
  // 권리 답과 동의를 처음 상태로 (모달을 완료하지 않고 나감, 체크를 끔, 동의 문구가 바뀜)
  const resetRights = () => setForm((prev) => ({ ...prev, ...EMPTY_RIGHTS, agreed: false }));

  function openRights() {
    setRightsKey((n) => n + 1);
    setRightsOpen(true);
  }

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
    setForm((prev) => ({ ...prev, ...EMPTY_RIGHTS, agreed: false }));
  }
  useEffect(() => {
    if (termsChanged) rightsButtonRef.current?.scrollIntoView({ block: 'center' });
  }, [termsChanged]);

  const problems = formProblems(form);
  const identityBlocked = identityState === 'unverified';
  const waiting = Boolean(waitUntil);
  const canSubmit = !busy && !identityBlocked && !waiting && !termsStale && identityState !== 'checking';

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
          {/* 100자 검사는 코드 포인트로 한다(formProblems). maxLength는 UTF-16 단위라 이모지 100자도 들어가게 두 배로 둔다 */}
          <input
            value={form.title}
            maxLength={TITLE_MAX * 2}
            disabled={busy}
            onChange={(e) => update('title', e.target.value)}
            placeholder="행사 관계자에게 보일 제목"
          />
        </label>

        <div className="mu-rights">
          <span className="mu-label">권리 확인과 이용 동의</span>
          <label className="mu-agree">
            <input
              type="checkbox"
              checked={form.agreed}
              disabled={busy || termsStale}
              onChange={(e) => {
                // 체크를 켜려면 모달에서 답하고 동의해야 한다. 끄면 고른 답도 지운다
                if (e.target.checked) openRights();
                else resetRights();
              }}
            />
            <span>
              <strong>[필수]</strong>{' '}
              {form.agreed ? '권리 질문에 답하고 이용 동의를 마쳤어요.' : '권리 질문 네 개에 답하고 이용 동의를 해 주세요.'}
            </span>
          </label>
          {form.agreed && <p className="mu-hint mu-summary">{rightsSummary(form)}</p>}
          <div>
            <button
              ref={rightsButtonRef}
              type="button"
              className="secondary small"
              disabled={busy || termsStale}
              onClick={openRights}
            >
              {form.agreed ? '다시 확인하기' : '권리 확인하기'}
            </button>
          </div>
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
        {termsStale && (
          <div>
            <button
              type="button"
              className="secondary small"
              onClick={() => window.location.reload()}
            >
              페이지 새로고침
            </button>
          </div>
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
          {waiting && !busy && (
            <span className="mu-hint">
              {waitSeconds > 0 ? `${waitText(waitSeconds)} 뒤에 다시 누를 수 있어요.` : '잠시 뒤 다시 누를 수 있어요.'}
            </span>
          )}
        </div>
      </form>

      <RightsDialog
        key={rightsKey}
        open={rightsOpen}
        initial={
          form.agreed
            ? Object.fromEntries(Object.keys(EMPTY_RIGHTS).map((key) => [key, form[key]]))
            : EMPTY_RIGHTS
        }
        disabled={busy}
        onConfirm={(rights) => {
          setForm((prev) => ({ ...prev, ...rights, agreed: true }));
          setRightsOpen(false);
        }}
        onDismiss={() => {
          resetRights();
          setRightsOpen(false);
        }}
      />

      {/* 목록을 읽지 못했을 때도 보여 안내와 [목록 다시 불러오기]를 쓸 수 있게 한다 (Codex 리뷰) */}
      {(songs.length > 0 || deletedSongs.length > 0 || listFailed) && (
        <div className="mu-songs">
          <h3>내 곡</h3>
          <ul>
            {songs.map((song) => (
              <li key={song.musicId}>
                <strong>{song.title}</strong>
                <span className="mu-tags">
                  {songTags(song, { aiTurnedOn }).map((tag) => (
                    <span
                      key={tag.text}
                      className={`mu-tag is-${tag.tone}`}
                    >
                      {/* 분석 중: 소리 막대. 자동 새로 읽기를 멈추면 막대도 멈춘 모양 (NSU-268) */}
                      {tag.live && <SoundWave className={pollStopped ? 'is-still' : ''} />}
                      {tag.text}
                    </span>
                  ))}
                </span>
                {/* 저작권 등록 정보 내기 (NSU-199): 주소로 여는 화면이라 링크로 둔다(새 탭으로도 열림) */}
                <a
                  className="mu-song-link"
                  href={musicCopyrightPath(song.musicId)}
                  onClick={(event) => openInApp(event, musicCopyrightPath(song.musicId))}
                >
                  저작권 등록 정보 내기
                </a>
              </li>
            ))}
          </ul>
          {listFailed && (
            <p className="mu-hint">
              {songs.length > 0 ? '내 곡 목록을 불러오지 못해, 이 화면에서 올린 곡만 보여요.' : '내 곡 목록을 불러오지 못했어요.'}
            </p>
          )}
          {/* AI 추천이 꺼져 있어 분석을 기다리는 곡 (NSU-268, 계약 §1.2): 이유를 한 번만 보이고 자동 갱신은 하지 않는다.
              끄기 전에 나간 분석이 끝났을 수 있어 [새로 고침]으로 직접 다시 읽게 둔다 */}
          {waitingForAi && (
            <div className="mu-waiting">
              <strong>AI 추천이 꺼져 있어 분석을 기다리고 있어요.</strong>
              <p className="mu-hint">위쪽 AI 추천에서 켜면 분석을 시작해요. 켠 뒤에는 상태를 자동으로 새로 읽어요.</p>
              <div className="mu-waiting-actions">
                {onGoToAi && (
                  <button
                    type="button"
                    className="text-button"
                    onClick={onGoToAi}
                  >
                    AI 추천 켜러 가기
                  </button>
                )}
                <button
                  type="button"
                  className="text-button"
                  onClick={upload.refreshList}
                >
                  새로 고침
                </button>
              </div>
            </div>
          )}
          {/* 분석 중 자동 갱신 (계약 §1.2): 5초마다 읽고, 3분이 지나거나 탭이 가려지면 멈추고 [새로 고침]을 둔다 */}
          {processing && (
            <p
              className="mu-hint mu-refresh"
              aria-live="polite"
            >
              {pollStopped ? '자동으로 새로 읽기를 멈췄어요. 분석 결과를 보려면 새로 고침해 주세요.' : '분석 중인 곡이 있어 5초마다 상태를 새로 읽어요.'}
              {pollStopped && (
                <button
                  type="button"
                  className="text-button"
                  onClick={upload.refreshList}
                >
                  새로 고침
                </button>
              )}
            </p>
          )}
          {listFailed && (
            <button
              type="button"
              className="text-button mu-refresh-button"
              onClick={upload.refreshList}
            >
              목록 다시 불러오기
            </button>
          )}
          {deletedSongs.length > 0 && (
            <div className="mu-deleted">
              <h4>분석하지 못해 지운 곡</h4>
              <ul>
                {deletedSongs.map((item) => {
                  const view = deletedSongView(item);
                  return (
                    <li key={item.musicId}>
                      <strong>{view.title}</strong>
                      <span className="mu-tag is-warn">{view.status}</span>
                      {view.date && <small>{view.date}</small>}
                      {view.guide && <p className="mu-hint">{view.guide}</p>}
                    </li>
                  );
                })}
              </ul>
            </div>
          )}
        </div>
      )}
    </section>
  );
}

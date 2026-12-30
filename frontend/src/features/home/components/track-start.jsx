import { useEffect, useRef, useState } from 'react';
import artistVideo from '../../../assets/home-start/01-artist-guitar.mp4';
import artistPoster from '../../../assets/home-start/01-artist-guitar-poster.webp';
import organizerVideo from '../../../assets/home-start/02-organizer-planning.mp4';
import organizerPoster from '../../../assets/home-start/02-organizer-planning-poster.webp';
import artistSteps from '../../../assets/home-start/03-artist-steps.mp4';
import artistStepsPoster from '../../../assets/home-start/03-artist-steps-poster.webp';
import organizerSteps from '../../../assets/home-start/04-organizer-steps.mp4';
import organizerStepsPoster from '../../../assets/home-start/04-organizer-steps-poster.webp';
import { DWELL_MS, ROLES, STEPS, previewMode, resumeAt, stepAt } from '../start-pieces.js';
import './track-start.css';

// 역할마다 글과 영상 (영상 출처는 assets/home-start/CREDITS.md)
const PIECES = {
  artist: {
    title: '아티스트',
    // 손글씨로 크게 보이는 영어 이름 (꾸밈 글자, 화면 읽기 프로그램은 한글 이름만 읽음)
    en: 'Artist',
    lines: ['나의 음악을 소개하고', '함께할 새로운 무대를 찾아요.'],
    cta: '아티스트로 가입하기',
    page: 'artist-signup',
    video: artistVideo,
    poster: artistPoster,
    steps: artistSteps,
    stepsPoster: artistStepsPoster,
    // 테두리 선: 조각 모양과 같은 꼭짓점 (track-start.css의 --clip과 맞춤, 0~100 비율)
    edge: '0,0 55.6,0 43.2,100 0,100',
  },
  organizer: {
    title: '행사 관계자',
    en: 'Organizer',
    lines: ['행사에 어울리는 아티스트를 만나고', '기억에 남을 공연을 준비해요.'],
    cta: '행사 관계자로 가입하기',
    page: 'organizer-signup',
    video: organizerVideo,
    poster: organizerPoster,
    steps: organizerSteps,
    stepsPoster: organizerStepsPoster,
    edge: '56.8,0 100,0 100,100 44.4,100',
  },
};

// 역할 이름: 손글씨 영어(평소 흰색, 조각에 마우스나 초점이 오면 역할 색) + 한글 이름
// 색은 직접 바꾸지 않고 흰 글자와 색 글자 두 겹을 opacity로 바꿈 (DESIGN.md 10.6)
function RoleName({ piece }) {
  return (
    <>
      <span
        className="start-role-en"
        lang="en"
        aria-hidden="true"
      >
        <span className="start-role-en-white">{piece.en}</span>
        <span className="start-role-en-color">{piece.en}</span>
      </span>
      <span className="start-role-ko">{piece.title}</span>
    </>
  );
}

// 넓은 화면(조각 두 장이 나란히)과 움직임 줄이기는 그때그때 확인 (track-start.css의 760px와 맞춤)
function isWide() {
  return window.matchMedia?.('(min-width: 761px)').matches ?? true;
}
function prefersReduce() {
  return window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false;
}

function playVideo(video) {
  video?.play().catch(() => {});
}

// 마지막 구간: 아티스트와 행사 관계자 사진 두 조각 중 하나를 골라 가입으로 이어 줍니다. (NSU-274)
// Figma '홈 04 시작하기 · 사진 반반 시안'의 수정안(R1~R5)과 '5초 머물면 펼쳐지기'(E1~E4, 시간은 3초로 정함)
// - 조각: 사진 윗면 + 아래로 내린 옆면(두께). 행사 찾기 지도의 조각 효과와 같은 방식
// - 마우스를 올리면 조각이 떠오르며 커지고 영상이 재생됨. 다른 조각은 어두워짐
// - 3초 머물면 진행 선이 다 차고 그 역할 화면이 사각형으로 펼쳐짐. 마우스를 치우거나 Esc를 누르면 돌아감
// - 펼친 화면: 배경 영상은 조각에서 보던 장면부터 이어서 재생(조금 어둡게)되고, 카드 안에서 '가입하면 이어지는 3단계' 영상(체험 모드 실제 화면 녹화)이 반복됨
// - 구간이 처음 보일 때 조각이 위에서 차례로 내려앉음 (한 번만)
// - 움직임은 transform과 opacity만. 움직임 줄이기에서는 테두리만 밝아짐. 좁은 화면은 위아래 두 조각
export default function TrackStart({ sectionProps, navigate }) {
  const piecesRef = useRef(null);
  const videoRefs = useRef({});
  const openVideoRef = useRef(null);
  const stepsVideoRef = useRef(null);
  // 펼친 화면의 3단계 영상에서 지금 단계 (0~2)
  const [step, setStep] = useState(0);
  // 마우스나 키보드 초점이 올라간 조각: { role, lift, video, dwell } 또는 null
  const [hover, setHover] = useState(null);
  // 펼친 역할과 닫히는 중인지
  const [open, setOpen] = useState(null);
  const [closing, setClosing] = useState(false);
  // 처음 내려앉기: 'wait'(아직 안 보임) → 'on'(내려앉는 중) / 'off'(바로 보임)
  const [drop, setDrop] = useState(() =>
    'IntersectionObserver' in window && !prefersReduce() ? 'wait' : 'off',
  );

  useEffect(() => {
    const pieces = piecesRef.current;
    if (drop !== 'wait' || !pieces) return undefined;
    const observer = new IntersectionObserver(
      ([entry]) => {
        if (entry.isIntersecting) setDrop('on');
      },
      { threshold: 0.3 },
    );
    observer.observe(pieces);
    return () => observer.disconnect();
  }, [drop]);

  useEffect(() => {
    if (!open) return undefined;
    // 배경은 조각 영상이 있던 장면에서 이어 재생, 카드에서는 3단계 영상 재생
    const from = videoRefs.current[open];
    const video = openVideoRef.current;
    if (video) {
      video.currentTime = resumeAt({ time: from?.currentTime, duration: from?.duration });
      playVideo(video);
    }
    playVideo(stepsVideoRef.current);
    const onKey = (event) => {
      if (event.key === 'Escape') setClosing(true);
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [open]);

  function enter(role, input) {
    const mode = previewMode({ input, wide: isWide(), reduce: prefersReduce() });
    if (!mode.active) return;
    setHover({ role, ...mode });
    if (mode.video) playVideo(videoRefs.current[role]);
  }

  function leave(role) {
    setHover((now) => (now?.role === role ? null : now));
    videoRefs.current[role]?.pause();
  }

  function closeDone() {
    setOpen(null);
    setClosing(false);
  }

  return (
    <section
      {...sectionProps}
      className="stage-track stage-track-start"
      aria-labelledby="home-track-start-title"
    >
      <div className="start-inner">
        <h2
          id="home-track-start-title"
          className="start-title"
        >
          어떤 무대를 꿈꾸고 있나요?
        </h2>
        <p className="start-login">
          이미 계정이 있나요?{' '}
          <button
            className="start-login-button"
            onClick={() => navigate('artist-login')}
          >
            로그인하기
          </button>
        </p>

        <div
          ref={piecesRef}
          className="start-pieces"
          data-drop={drop}
          data-active={hover?.role}
          data-open={open ?? undefined}
        >
          {ROLES.map((role) => {
            const piece = PIECES[role];
            const on = hover?.role === role;
            return (
              <div
                key={role}
                className={`start-piece is-${role}${on ? ' is-active' : ''}${on && hover.lift ? ' is-lift' : ''}`}
                onPointerEnter={(event) => enter(role, event.pointerType)}
                onPointerLeave={() => leave(role)}
              >
                <span
                  className="start-shadow"
                  aria-hidden="true"
                />
                <span
                  className="start-side"
                  aria-hidden="true"
                />
                <div className="start-lift">
                  {/* 사진 어디를 눌러도 가입으로. 키보드는 아래 버튼으로 (같은 곳이라 사진은 초점을 받지 않음) */}
                  <div
                    className="start-top"
                    onClick={() => navigate(piece.page)}
                    aria-hidden="true"
                  >
                    <img
                      className="start-media"
                      src={piece.poster}
                      alt=""
                    />
                    <video
                      ref={(node) => {
                        videoRefs.current[role] = node;
                      }}
                      className="start-media"
                      src={piece.video}
                      poster={piece.poster}
                      preload="none"
                      muted
                      loop
                      playsInline
                    />
                    <span className="start-shade" />
                  </div>
                  <svg
                    className="start-edge"
                    viewBox="0 0 100 100"
                    preserveAspectRatio="none"
                    aria-hidden="true"
                  >
                    <polygon
                      points={piece.edge}
                      vectorEffect="non-scaling-stroke"
                    />
                  </svg>
                  <div className="start-copy">
                    <h3 className="start-role">
                      <RoleName piece={piece} />
                    </h3>
                    <p>
                      {piece.lines[0]}
                      <br />
                      {piece.lines[1]}
                    </p>
                    <button
                      className="start-cta"
                      onClick={() => navigate(piece.page)}
                      onFocus={() => enter(role, 'keyboard')}
                      onBlur={() => leave(role)}
                    >
                      {piece.cta}
                    </button>
                  </div>
                  {on && hover.dwell ? (
                    <div
                      className="start-dwell"
                      aria-hidden="true"
                    >
                      <span className="start-hint">그대로 두면 영상이 크게 펼쳐져요</span>
                      <span className="start-progress">
                        <span
                          className="start-progress-fill"
                          style={{ '--dwell': `${DWELL_MS}ms` }}
                          onAnimationEnd={() => {
                            setClosing(false);
                            setStep(0);
                            setOpen(role);
                          }}
                        />
                      </span>
                    </div>
                  ) : null}
                </div>
              </div>
            );
          })}

          {open ? (
            <div
              className={`start-open is-${open}${closing ? ' is-closing' : ''}`}
              onPointerLeave={() => setClosing(true)}
              onAnimationEnd={(event) => {
                if (closing && event.target === event.currentTarget) closeDone();
              }}
            >
              <img
                className="start-media"
                src={PIECES[open].poster}
                alt=""
              />
              <video
                ref={openVideoRef}
                className="start-media"
                src={PIECES[open].video}
                poster={PIECES[open].poster}
                muted
                loop
                playsInline
                aria-hidden="true"
              />
              <span
                className="start-shade"
                aria-hidden="true"
              />
              <div className="start-copy">
                <p className="start-role start-open-title">
                  <RoleName piece={PIECES[open]} />
                </p>
                <p>
                  {PIECES[open].lines[0]}
                  <br />
                  {PIECES[open].lines[1]}
                </p>
                <button
                  className="start-cta"
                  onClick={() => navigate(PIECES[open].page)}
                >
                  {PIECES[open].cta}
                </button>
              </div>
              <div className="start-steps">
                <video
                  ref={stepsVideoRef}
                  className="start-steps-video"
                  src={PIECES[open].steps}
                  poster={PIECES[open].stepsPoster}
                  muted
                  loop
                  playsInline
                  aria-hidden="true"
                  onTimeUpdate={(event) => setStep(stepAt(event.currentTarget.currentTime))}
                />
                <div
                  className="start-step-bars"
                  aria-hidden="true"
                >
                  {STEPS[open].map((text, index) => (
                    <span
                      key={text}
                      className={index === step ? 'is-now' : index < step ? 'is-done' : undefined}
                    />
                  ))}
                </div>
                <p
                  className="start-step-now"
                  aria-hidden="true"
                >
                  <b>{step + 1}</b> {STEPS[open][step]}
                </p>
                {/* 화면 읽기 프로그램에는 세 단계를 한 번에 */}
                <ol className="start-sr-only">
                  {STEPS[open].map((text) => (
                    <li key={text}>{text}</li>
                  ))}
                </ol>
              </div>
              <p className="start-back">마우스를 치우면 이전 화면으로 돌아갑니다</p>
            </div>
          ) : null}
        </div>
      </div>
    </section>
  );
}

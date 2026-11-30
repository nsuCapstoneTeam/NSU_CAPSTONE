import { useEffect, useEffectEvent, useRef, useState } from 'react';
import Icon from '../../../components/common/icon.jsx';
import photoMatching from '../../../assets/home-features/01-ai-matching.webp';
import photoChat from '../../../assets/home-features/02-chat.webp';
import photoInfo from '../../../assets/home-features/03-info.webp';
import { INTRO_FEATURES, splitEmphasis, tabIndexForKey } from '../intro-features.js';
import { waveBars } from '../intro-wave.js';
import './track-intro.css';

// 기능 id → 오른쪽 사선 사진
const PHOTOS = { matching: photoMatching, chat: photoChat, info: photoInfo };

// 사용자가 '동작 줄이기'를 켜 두었는지 확인
function prefersReducedMotion() {
  return window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
}

// 둘째 구간: CLAP SOUND가 하는 일 (NSU-183, Figma '02 · 탭 장면 1~3 (사선 사진)')
// 화면을 세 조각으로 나눠 움직입니다.
//   ① 왼쪽 조각(바탕·조명·제목·설명)이 왼쪽에서 먼저, ② 오른쪽 사진이 오른쪽에서 이어서 들어와 맞물리고,
//   ③ 탭은 처음 들어올 때 아래에서 올라옵니다.
//   ①② 사이 사선 위에는 소리 막대(음파 그림, intro-wave.js)가 놓여 화면에 보이는 동안 계속 출렁입니다.
// - 탭: 누르면 ①②가 양옆으로 빠졌다가 그 기능으로 다시 맞물림 (phase: out → in). 스크롤로는 바뀌지 않음
//   고른 탭만 Tab 키로 들어가고 탭 사이는 방향키로 이동
// - 움직임 줄이기 설정이면 조각이 움직이지 않고 내용만 바로 바뀜

// 조각이 양옆으로 빠지는 시간 (track-intro.css의 piece-out과 맞춤)
const OUT_MS = 320;

export default function TrackIntro({ sectionProps }) {
  // 지금 고른 기능 (탭 표시). 화면에 보이는 내용(shown)은 조각이 빠진 뒤에 바뀜
  const [current, setCurrent] = useState(0);
  const [shown, setShown] = useState(0);
  // 'wait' 아직 안 보임 → 'enter' 처음 맞물림 → 'out' 빠지는 중 → 'in' 다시 맞물림
  // 관찰 기능이 없는 브라우저는 바로 보여 줌
  const [phase, setPhase] = useState(() => ('IntersectionObserver' in window ? 'wait' : 'enter'));
  const currentRef = useRef(0);
  const phaseRef = useRef(phase);
  const timerRef = useRef(null);
  const sectionRef = useRef(null);
  const stageRef = useRef(null);
  // 무대 크기 (음파 막대 계산용). 좁은 화면(960px 이하)에서는 위아래로 쌓아서 막대를 쓰지 않음
  const [stage, setStage] = useState(null);
  // 화면에 조금이라도 보이는지: 안 보이면 막대 움직임을 멈춤
  const [playing, setPlaying] = useState(false);
  // 구간 윗부분이 화면 아래 30% 선을 넘었는지: 넘으면 조각이 들어오고, 뒤쪽 유리 CD를 미리 숨김(home-stage.css)
  const [near, setNear] = useState(false);
  const tabRefs = useRef([]);
  const feature = INTRO_FEATURES[shown];

  function changePhase(next) {
    phaseRef.current = next;
    setPhase(next);
  }

  function show(index) {
    if (index === currentRef.current) return;
    currentRef.current = index;
    setCurrent(index);
    clearTimeout(timerRef.current);
    // 아직 화면에 안 들어왔거나 움직임 줄이기면 내용만 바로 바꿈
    // 빠지는 중(out)에 여기로 오면(빠지는 도중 움직임 줄이기를 켠 경우) 조각을 다시 맞물린 상태로 돌려 놓음
    if (phaseRef.current === 'wait' || prefersReducedMotion()) {
      setShown(index);
      if (phaseRef.current === 'out') changePhase('in');
      return;
    }
    changePhase('out');
    timerRef.current = setTimeout(() => {
      setShown(currentRef.current);
      changePhase('in');
    }, OUT_MS);
  }

  const onEnter = useEffectEvent(() => {
    if (phaseRef.current === 'wait') changePhase('enter');
  });

  useEffect(() => {
    const section = sectionRef.current;
    if (!section || !('IntersectionObserver' in window)) return undefined;
    // 구간 윗부분이 화면 아래 30% 선을 넘으면 '들어옴' (처음 한 번 조각이 들어옴, near는 계속 따라감)
    const enterObserver = new IntersectionObserver(
      ([entry]) => {
        setNear(entry.isIntersecting);
        if (entry.isIntersecting) onEnter();
      },
      { rootMargin: '0px 0px -30% 0px' },
    );
    enterObserver.observe(section);
    const playObserver = new IntersectionObserver(([entry]) => setPlaying(entry.isIntersecting));
    playObserver.observe(section);
    return () => {
      enterObserver.disconnect();
      playObserver.disconnect();
      clearTimeout(timerRef.current);
    };
  }, []);

  useEffect(() => {
    const el = stageRef.current;
    if (!el || !('ResizeObserver' in window)) return undefined;
    const observer = new ResizeObserver(([entry]) => {
      const { width, height } = entry.contentRect;
      setStage({
        width: Math.round(width),
        height: Math.round(height),
        wide: window.matchMedia('(min-width: 961px)').matches,
      });
    });
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  // 음파 막대. 크기를 재기 전이나 좁은 화면이면 null
  const wave = stage?.wide ? waveBars(stage.width, stage.height) : null;

  // 탭을 고르면 그 기능을 보여 줌 (키보드로 옮겼으면 포커스도 그 탭으로)
  function choose(index, { focus = false } = {}) {
    show(index);
    if (focus) tabRefs.current[index]?.focus();
  }

  function onTabKeyDown(e, index) {
    const target = tabIndexForKey(e.key, index, INTRO_FEATURES.length);
    if (target === null) return;
    e.preventDefault();
    choose(target, { focus: true });
  }

  return (
    <section
      {...sectionProps}
      ref={sectionRef}
      className="stage-track stage-track-intro"
      data-phase={phase}
      data-playing={playing || undefined}
      data-near={near || undefined}
      aria-labelledby="home-track-intro-title"
    >
      {/* 무대: 세 조각이 들어오는 자리 */}
      <div
        ref={stageRef}
        className="intro-stage"
      >
        {/* ① 왼쪽 조각의 바탕: 사선까지 잘린 바탕 + 하늘색 빛 번짐·빛줄기·조명기구 (장식) */}
        <div
          className="intro-left"
          aria-hidden="true"
        >
          <span className="intro-haze" />
          <span className="intro-beam" />
          <span className="intro-lamp" />
        </div>

        {/* ② 오른쪽 조각: 사선으로 자른 사진 + 사선 위 음파 막대 (장식이라 화면 낭독기에서는 숨김) */}
        <div
          className="intro-visual"
          aria-hidden="true"
        >
          <div className="intro-photo">
            <div className="intro-photo-frame">
              {INTRO_FEATURES.map((item, index) => (
                <img
                  key={item.id}
                  src={PHOTOS[item.id]}
                  alt=""
                  className={index === shown ? 'is-on' : undefined}
                  style={{ objectPosition: item.focus }}
                  loading="lazy"
                  decoding="async"
                />
              ))}
            </div>
          </div>
          {wave && (
            <svg
              className="intro-bars"
              viewBox={`0 0 ${stage.width} ${stage.height}`}
              preserveAspectRatio="none"
            >
              <g transform={`translate(${wave.x} 0) rotate(${wave.angle})`}>
                {wave.bars.map((bar) => (
                  <rect
                    key={bar.y}
                    x={-bar.length / 2}
                    y={bar.y - 2}
                    width={bar.length}
                    height="4"
                    rx="2"
                    style={{
                      '--bar-duration': `${bar.duration}s`,
                      '--bar-delay': `${bar.delay}s`,
                      '--bar-low': bar.low,
                    }}
                  />
                ))}
              </g>
            </svg>
          )}
        </div>

        <div className="intro-copy">
          {/* ① 왼쪽 조각의 글: 바탕과 같이 움직임 */}
          <div className="intro-text">
            <div className="intro-head">
              <h2
                id="home-track-intro-title"
                className="intro-label"
              >
                CLAP SOUND는
              </h2>
              {!feature.ready && <span className="intro-badge">준비 중</span>}
            </div>

            {/* 세 패널을 같은 자리에 겹쳐 두어, 제목 줄 수가 달라도 탭 위치가 움직이지 않음 */}
            <div className="intro-panels">
              {INTRO_FEATURES.map((item, index) => (
                <div
                  key={item.id}
                  id={`home-feature-panel-${item.id}`}
                  role="tabpanel"
                  aria-labelledby={`home-feature-tab-${item.id}`}
                  className={`intro-panel${index === shown ? ' is-on' : ''}`}
                >
                  <h3 className="intro-title">
                    {item.title.map((line, i) => {
                      const [before, em, after] = splitEmphasis(line, item.em);
                      return (
                        <span key={line}>
                          {i > 0 && <br />}
                          {before}
                          {em && <em>{em}</em>}
                          {after}
                        </span>
                      );
                    })}
                  </h3>
                  <p className="intro-desc">{item.body}</p>
                </div>
              ))}
            </div>
          </div>

          {/* ③ 탭 */}
          <div
            className="intro-tabs"
            role="tablist"
            aria-label="CLAP SOUND 기능"
          >
            {INTRO_FEATURES.map((item, index) => (
              <button
                key={item.id}
                ref={(el) => {
                  tabRefs.current[index] = el;
                }}
                id={`home-feature-tab-${item.id}`}
                type="button"
                role="tab"
                aria-selected={index === current}
                aria-controls={`home-feature-panel-${item.id}`}
                tabIndex={index === current ? 0 : -1}
                className="intro-tab"
                onClick={() => choose(index)}
                onKeyDown={(e) => onTabKeyDown(e, index)}
              >
                <Icon
                  name={item.icon}
                  size={20}
                />
                {item.label}
              </button>
            ))}
          </div>
        </div>
      </div>
    </section>
  );
}

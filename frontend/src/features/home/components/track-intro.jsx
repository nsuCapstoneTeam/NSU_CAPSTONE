import { useEffect, useEffectEvent, useRef, useState } from 'react';
import Icon from '../../../components/common/icon.jsx';
import photoMatching from '../../../assets/home-features/01-ai-matching.webp';
import photoChat from '../../../assets/home-features/02-chat.webp';
import photoInfo from '../../../assets/home-features/03-info.webp';
import { INTRO_FEATURES, splitEmphasis, tabIndexForKey } from '../intro-features.js';
import './track-intro.css';

// 기능 id → 오른쪽 사선 사진
const PHOTOS = { matching: photoMatching, chat: photoChat, info: photoInfo };

// 사용자가 '동작 줄이기'를 켜 두었는지 확인
function prefersReducedMotion() {
  return window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
}

// 둘째 구간: CLAP SOUND가 하는 일 (NSU-183, Figma '02 · 탭 장면 1~3 (사선 사진)')
// 왼쪽 큰 제목·설명·탭 3개, 오른쪽 사선으로 자른 사진.
// - 처음 보일 때: 왼쪽 글이 왼쪽에서, 이어서 사진이 오른쪽에서 들어옴
// - 스크롤: 구간이 화면에 붙어 있는 동안 스크롤을 내리면 다음 기능(매칭 → 대화 → 정보)으로 바뀜
//   스크롤 위치는 IntersectionObserver로 봄 (스크롤 이벤트는 쓰지 않음, DESIGN.md 10.6)
// - 탭: 누르면 그 기능의 스크롤 위치로 이동. 고른 탭만 Tab 키로 들어가고 탭 사이는 방향키로 이동
export default function TrackIntro({ sectionProps }) {
  const [current, setCurrent] = useState(0);
  // 바로 전 사진: 새 사진이 오른쪽에서 들어오는 동안 밑에 남겨 둠
  const [previous, setPrevious] = useState(null);
  // 화면에 한 번이라도 들어왔는지 (들어올 때 등장 움직임). 관찰 기능이 없는 브라우저는 바로 보여 줌
  const [entered, setEntered] = useState(() => !('IntersectionObserver' in window));
  const currentRef = useRef(0);
  const sectionRef = useRef(null);
  const stepRefs = useRef([]);
  const tabRefs = useRef([]);
  const feature = INTRO_FEATURES[current];

  function show(index) {
    if (index === currentRef.current) return;
    setPrevious(currentRef.current);
    currentRef.current = index;
    setCurrent(index);
  }

  const onStep = useEffectEvent((index) => show(index));
  const onEnter = useEffectEvent(() => setEntered(true));

  useEffect(() => {
    const section = sectionRef.current;
    if (!section || !('IntersectionObserver' in window)) return undefined;
    // 구간 윗부분이 화면 아래 30% 선을 넘으면 '들어옴'
    const enterObserver = new IntersectionObserver(
      (entries) => {
        if (entries.some((entry) => entry.isIntersecting)) {
          onEnter();
          enterObserver.disconnect();
        }
      },
      { rootMargin: '0px 0px -30% 0px' },
    );
    enterObserver.observe(section);
    // 화면 세로 가운데 선에 걸린 단계 = 지금 기능
    const stepObserver = new IntersectionObserver(
      (entries) => {
        entries.forEach((entry) => {
          if (entry.isIntersecting) onStep(Number(entry.target.dataset.step));
        });
      },
      { rootMargin: '-49.5% 0px -49.5% 0px' },
    );
    stepRefs.current.forEach((step) => step && stepObserver.observe(step));
    return () => {
      enterObserver.disconnect();
      stepObserver.disconnect();
    };
  }, []);

  // 탭을 고르면 그 기능을 보여 주고, 넓은 화면이면 그 기능의 스크롤 위치로 이동
  function choose(index, { focus = false } = {}) {
    show(index);
    const step = stepRefs.current[index];
    // 좁은 화면에서는 단계 요소를 숨김(display: none) → 이동하지 않음
    if (step && step.offsetParent !== null) {
      step.scrollIntoView({ behavior: prefersReducedMotion() ? 'auto' : 'smooth', block: 'center' });
    }
    if (focus) tabRefs.current[index]?.focus({ preventScroll: true });
  }

  function onTabKeyDown(e, index) {
    const target = tabIndexForKey(e.key, index, INTRO_FEATURES.length);
    if (target === null) return;
    e.preventDefault();
    choose(target, { focus: true });
  }

  function photoClass(index) {
    if (index === current) return 'is-on';
    if (index === previous) return 'is-prev';
    return undefined;
  }

  return (
    <section
      {...sectionProps}
      ref={sectionRef}
      className={`stage-track stage-track-intro${entered ? ' is-entered' : ''}`}
      aria-labelledby="home-track-intro-title"
    >
      {/* 스크롤 단계 3개: 구간 높이를 나눠 가짐 (보이지 않음) */}
      <div
        className="intro-steps"
        aria-hidden="true"
      >
        {INTRO_FEATURES.map((item, index) => (
          <div
            key={item.id}
            ref={(el) => {
              stepRefs.current[index] = el;
            }}
            data-step={index}
            className="intro-step"
          />
        ))}
      </div>

      {/* 스크롤하는 동안 화면에 붙어 있는 무대 */}
      <div className="intro-stage">
        {/* 장식: 하늘색 빛 번짐, 조명기구, 조명 빛줄기 */}
        <div
          className="intro-lights"
          aria-hidden="true"
        >
          <span className="intro-haze" />
          <span className="intro-beam" />
          <span className="intro-lamp is-1" />
          <span className="intro-lamp is-2" />
          <span className="intro-lamp is-3" />
        </div>

        {/* 오른쪽 사선 사진 + 사선의 하늘색 조명선 (장식이라 화면 낭독기에서는 숨김) */}
        <div
          className="intro-visual"
          aria-hidden="true"
        >
          <div className="intro-photo">
            {INTRO_FEATURES.map((item, index) => (
              <img
                key={item.id}
                src={PHOTOS[item.id]}
                alt=""
                className={photoClass(index)}
                style={{ objectPosition: item.focus }}
                loading="lazy"
                decoding="async"
              />
            ))}
          </div>
          <div className="intro-edge">
            <svg
              viewBox="0 0 100 100"
              preserveAspectRatio="none"
            >
              <line
                x1="22.7"
                y1="0"
                x2="0"
                y2="100"
                vectorEffect="non-scaling-stroke"
              />
            </svg>
          </div>
        </div>

        <div className="intro-copy">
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
                className={`intro-panel${index === current ? ' is-on' : ''}`}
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

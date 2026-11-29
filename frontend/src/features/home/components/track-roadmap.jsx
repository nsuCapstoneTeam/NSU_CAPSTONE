import { useEffect, useRef, useState } from 'react';
import stagePhoto from '../../../assets/login-bg/01-confetti-crowd.webp';
import guitarVideo from '../../../assets/home-roadmap/01-guitar.mp4';
import guitarPoster from '../../../assets/home-roadmap/01-guitar-poster.webp';
import tabletVideo from '../../../assets/home-roadmap/02-tablet.mp4';
import tabletPoster from '../../../assets/home-roadmap/02-tablet-poster.webp';
import handshakeVideo from '../../../assets/home-roadmap/03-handshake.mp4';
import handshakePoster from '../../../assets/home-roadmap/03-handshake-poster.webp';
import {
  CARD_SPOTS,
  DRAW_MS,
  arriveDelay,
  arrowHead,
  cardSpotPercent,
  drawThreshold,
  lineDelay,
  linePath,
  readyToDraw,
  roadmapLines,
} from '../roadmap-lines.js';
import './track-roadmap.css';

// 카드 3개: 누가 무엇을 하는지 순서대로 (영상 출처는 assets/home-roadmap/CREDITS.md)
const STEPS = [
  {
    step: '01 아티스트',
    title: '곡과 공연 가능한 날을 올려요',
    desc: '프로필, 1분 하이라이트 음원, 공연 일정',
    video: guitarVideo,
    poster: guitarPoster,
  },
  {
    step: '02 행사 관계자',
    title: '행사와 음악 조건을 골라요',
    desc: '날짜, 지역, 예산, 행사 종류, 장르, 분위기, 템포',
    video: tabletVideo,
    poster: tabletPoster,
  },
  {
    step: '03 CLAP → 행사 관계자',
    title: '추천 곡을 듣고 아티스트를 골라요',
    desc: '필수 조건을 통과한 곡 중 조건에 가까운 순서로',
    video: handshakeVideo,
    poster: handshakePoster,
  },
];

// 로드맵 구간 (NSU-187, Figma '홈 로드맵 + 03 스크롤' 로드맵 프레임)
// 아티스트가 곡과 일정을 올리고 → 행사 관계자가 조건을 고르고 → CLAP이 추천한 곡을 듣고 고르는 순서를
// 소리 없는 짧은 영상 카드 3개로 보여 줍니다. 카드 자리는 Figma 1440×1040 프레임의 비율을 따르고,
// 글자 크기는 줄이지 않습니다. 선은 그려진 카드 상자를 재서 테두리끼리 잇습니다(roadmap-lines.js).
// - 선: 구간이 처음 보일 때 한 번만 01→02→03→01 순서로 한 줄씩 그려짐 (CSS 애니메이션, data-drawn)
// - 영상: 구간이 보일 때만 재생하고, 안 보이면 멈춤. 처음에는 불러오지 않음(preload="none")
// - 선: 구간의 40%가 보이거나(구간이 화면보다 크면 화면의 60%를 채우면) 그리기 시작
// - 움직임 줄이기: 영상은 첫 장면(poster)에서 멈추고 선은 처음부터 다 그려 둠
// - 960px 이하: 카드를 세로로 쌓고 선은 숨김 (track-roadmap.css)
export default function TrackRoadmap({ sectionProps, onShowMatching }) {
  const sectionRef = useRef(null);
  const stageRef = useRef(null);
  const videoRefs = useRef([]);
  // 관찰 기능이 없는 브라우저는 선을 바로 다 그려 둠
  const [drawn, setDrawn] = useState(() => !('IntersectionObserver' in window));
  // 카드를 잇는 선과 무대 크기 (카드 상자를 잰 뒤에 정해짐)
  const [lines, setLines] = useState(null);
  const [size, setSize] = useState(null);

  useEffect(() => {
    const section = sectionRef.current;
    if (drawn || !section || !('IntersectionObserver' in window)) return undefined;
    // 구간이 충분히 보이면 선을 그리기 시작 (한 번만, roadmap-lines.js drawThreshold, readyToDraw)
    // 관찰 기준은 구간과 화면 높이로 계산하고, 크기가 바뀌면 다시 만듦
    let observer = null;
    let threshold = null;
    const watch = () => {
      const next = drawThreshold({ section: section.offsetHeight, view: window.innerHeight });
      if (next === threshold) return;
      threshold = next;
      observer?.disconnect();
      observer = null;
      if (next === null) return;
      observer = new IntersectionObserver(
        ([entry]) => {
          const ready = readyToDraw({
            visible: entry.intersectionRect.height,
            section: entry.boundingClientRect.height,
            view: entry.rootBounds?.height ?? window.innerHeight,
          });
          if (ready) setDrawn(true);
        },
        { threshold: next },
      );
      observer.observe(section);
    };
    watch();
    const resize = 'ResizeObserver' in window ? new ResizeObserver(watch) : null;
    resize?.observe(section);
    window.addEventListener('resize', watch);
    return () => {
      observer?.disconnect();
      resize?.disconnect();
      window.removeEventListener('resize', watch);
    };
  }, [drawn]);

  useEffect(() => {
    const section = sectionRef.current;
    if (!section || !('IntersectionObserver' in window)) return undefined;
    // 영상: 구간이 조금이라도 보이고 움직임 줄이기가 꺼져 있을 때만 재생
    const motion = window.matchMedia?.('(prefers-reduced-motion: reduce)');
    let visible = false;
    const sync = () => {
      const play = visible && !motion?.matches;
      videoRefs.current.forEach((video) => {
        if (!video) return;
        if (play) {
          video.play().catch(() => {});
        } else {
          video.pause();
        }
      });
    };
    const playObserver = new IntersectionObserver(([entry]) => {
      visible = entry.isIntersecting;
      sync();
    });
    playObserver.observe(section);
    // 보는 중에 움직임 줄이기 설정을 바꿔도 바로 멈추거나 다시 재생
    motion?.addEventListener('change', sync);
    return () => {
      playObserver.disconnect();
      motion?.removeEventListener('change', sync);
    };
  }, []);

  useEffect(() => {
    const stage = stageRef.current;
    if (!stage || !('ResizeObserver' in window)) return undefined;
    const cards = [...stage.querySelectorAll('.roadmap-card')];
    // 카드 상자는 무대(.roadmap-stage) 기준 위치로 잼
    const measure = () => {
      const boxes = cards.map((card) => ({
        x: card.offsetLeft,
        y: card.offsetTop,
        width: card.offsetWidth,
        height: card.offsetHeight,
      }));
      setSize({ width: stage.clientWidth, height: stage.clientHeight });
      setLines(roadmapLines(boxes));
    };
    const observer = new ResizeObserver(measure);
    observer.observe(stage);
    cards.forEach((card) => observer.observe(card));
    return () => observer.disconnect();
  }, []);

  return (
    <section
      {...sectionProps}
      ref={sectionRef}
      className="stage-track stage-track-roadmap"
      data-drawn={drawn || undefined}
      aria-labelledby="home-track-roadmap-title"
    >
      <div
        className="roadmap-bg"
        style={{ backgroundImage: `url(${stagePhoto})` }}
        aria-hidden="true"
      />
      <div
        ref={stageRef}
        className="roadmap-stage"
      >
        {lines && size && (
          <svg
            className="roadmap-lines"
            viewBox={`0 0 ${size.width} ${size.height}`}
            aria-hidden="true"
          >
            {lines.map((line) => (
              <path
                key={`base-${line.card}`}
                className="roadmap-line-base"
                d={linePath(line)}
              />
            ))}
            {lines.map((line, i) => (
              <g
                key={`draw-${line.card}`}
                style={{ '--line-delay': `${lineDelay(i)}ms`, '--line-ms': `${DRAW_MS}ms` }}
              >
                <path
                  className="roadmap-line"
                  d={linePath(line)}
                  pathLength="1"
                />
                <polygon
                  className="roadmap-arrow"
                  points={arrowHead(line.from, line.to)}
                />
              </g>
            ))}
          </svg>
        )}
        {lines?.map((line, i) => (
          <span
            key={`dot-${line.card}`}
            className="roadmap-dot"
            style={{
              offsetPath: `path('${linePath(line)}')`,
              '--line-delay': `${lineDelay(i)}ms`,
              '--line-ms': `${DRAW_MS}ms`,
            }}
            aria-hidden="true"
          />
        ))}

        <div className="roadmap-center">
          <h2
            id="home-track-roadmap-title"
            className="roadmap-title"
          >
            곡과 일정이
            <br />
            무대가 되기까지
          </h2>
          <p className="roadmap-lead">
            아티스트가 곡과 공연 가능한 날을 올리면,
            <br />
            행사 관계자가 그걸 보고 아티스트를 골라요.
          </p>
          <button
            type="button"
            className="stage-button roadmap-button"
            onClick={onShowMatching}
          >
            어떻게 고르는지 보기
          </button>
        </div>

        <ol className="roadmap-cards">
          {STEPS.map((item, i) => {
            const spot = cardSpotPercent(CARD_SPOTS[i]);
            return (
              <li
                key={item.step}
                className="roadmap-card"
                style={{
                  '--card-left': `${spot.left}%`,
                  '--card-top': `${spot.top}%`,
                  // 이 카드에 선이 도착하는 때 (테두리가 잠깐 밝아짐)
                  '--hit-delay': `${arriveDelay(i)}ms`,
                }}
              >
                <video
                  ref={(el) => {
                    videoRefs.current[i] = el;
                  }}
                  className="roadmap-video"
                  src={item.video}
                  poster={item.poster}
                  muted
                  loop
                  playsInline
                  preload="none"
                  aria-hidden="true"
                />
                <h3 className="roadmap-card-title">
                  <span className="roadmap-step">{item.step}</span>
                  {item.title}
                </h3>
                <p className="roadmap-card-desc">{item.desc}</p>
              </li>
            );
          })}
        </ol>
      </div>
    </section>
  );
}

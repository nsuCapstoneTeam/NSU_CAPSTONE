import { useId, useRef } from 'react';
import { CD_CENTER, CD_RADIUS, CD_SIZE, cdBars, currentArc } from '../glass-cd.js';
import useCdMotion from '../use-cd-motion.js';

// 유리 CD 둘레 파형 (NSU-277). 꾸밈이라 화면 읽기에서 숨기고, 진행과 고른 것은 글자로 따로 알린다.
// zones: 칸마다 색 목록 (condition-style.js zoneColors), step: 지금 질문 번호(1~5), 다 골랐으면 0
// fresh: 막 고른 색 { zone, slot } → 그 막대만 안쪽에서 솟는다 (transform scaleY)
// spin: 찾는 중처럼 천천히 돈다, progress: 라벨 둘레 재생 위치 0~1 (없으면 그리지 않음)
// breathe: 고른 색 막대가 제자리에서 천천히 위아래로 늘었다 줄었다 한다 (조건 고르기, 찾는 중)
// playing·level: 결과에서 곡을 듣는 동안 고른 색 막대가 소리 크기(level())를 따라 움직인다 (use-cd-motion.js)
// children: 가운데 라벨 안에 놓을 글자나 아이콘
export default function GlassCd({
  zones,
  step = 0,
  fresh = null,
  spin = false,
  progress = null,
  breathe = false,
  playing = false,
  level = null,
  className = '',
  children,
}) {
  const id = useId().replace(/[^a-zA-Z0-9_-]/g, '');
  const discRef = useRef(null);
  useCdMotion({ playing, level, discRef });
  const bars = cdBars(zones, step);
  const arc = currentArc(step);
  const c = CD_CENTER;
  const ring = 0.25 * c + 11;
  const circumference = 2 * Math.PI * ring;

  return (
    <div className={`match-cd${spin ? ' is-spinning' : ''}${breathe ? ' is-breathing' : ''} ${className}`.trim()}>
      <svg
        className="match-cd-art"
        viewBox={`0 0 ${CD_SIZE} ${CD_SIZE}`}
        aria-hidden="true"
        focusable="false"
      >
        <defs>
          <radialGradient
            id={`${id}-face`}
            cx="38%"
            cy="32%"
            r="72%"
          >
            <stop
              offset="0"
              className="match-cd-face-0"
            />
            <stop
              offset="0.6"
              className="match-cd-face-1"
            />
            <stop
              offset="1"
              className="match-cd-face-2"
            />
          </radialGradient>
          <linearGradient
            id={`${id}-sheen`}
            x1="0"
            y1="0"
            x2="1"
            y2="1"
          >
            <stop
              offset="0.3"
              stopColor="#fff"
              stopOpacity="0"
            />
            <stop
              offset="0.42"
              className="match-cd-sheen"
            />
            <stop
              offset="0.48"
              stopColor="#fff"
              stopOpacity="0"
            />
          </linearGradient>
        </defs>
        <g
          ref={discRef}
          className="match-cd-disc"
        >
          <circle
            className="match-cd-face"
            cx={c}
            cy={c}
            r={CD_RADIUS}
            fill={`url(#${id}-face)`}
          />
          <circle
            className="match-cd-groove"
            cx={c}
            cy={c}
            r={0.5 * c}
          />
          <circle
            className="match-cd-groove"
            cx={c}
            cy={c}
            r={0.4 * c}
          />
          <circle
            cx={c}
            cy={c}
            r={CD_RADIUS}
            fill={`url(#${id}-sheen)`}
          />
          {bars.map((bar) => (
            <g
              key={bar.index}
              transform={`rotate(${bar.angle} ${c} ${c}) translate(${c} ${c - CD_RADIUS - 4})`}
            >
              {bar.kind === 'skipped' ? (
                <circle
                  className="match-cd-dot"
                  cx="0"
                  cy="-4"
                  r="3.6"
                />
              ) : (
                <line
                  className={`match-cd-bar is-${bar.kind}${fresh && fresh.zone === bar.zone && fresh.slot === bar.slot && bar.kind === 'chosen' ? ' is-fresh' : ''}`}
                  x1="0"
                  y1="0"
                  x2="0"
                  y2={-bar.length}
                  data-index={bar.index}
                  style={
                    bar.color
                      ? { stroke: bar.color, '--delay': `${-((bar.index * 0.37) % 2.2).toFixed(2)}s` }
                      : undefined
                  }
                />
              )}
            </g>
          ))}
        </g>
        {arc && (
          <path
            className="match-cd-arc"
            d={arc}
          />
        )}
        <circle
          className="match-cd-label"
          cx={c}
          cy={c}
          r={0.25 * c}
        />
        {progress !== null && (
          <>
            <circle
              className="match-cd-progress-track"
              cx={c}
              cy={c}
              r={ring}
            />
            <circle
              className="match-cd-progress"
              cx={c}
              cy={c}
              r={ring}
              strokeDasharray={circumference}
              strokeDashoffset={circumference * (1 - Math.min(1, Math.max(0, progress)))}
              transform={`rotate(-90 ${c} ${c})`}
            />
          </>
        )}
      </svg>
      <div className="match-cd-center">{children}</div>
    </div>
  );
}

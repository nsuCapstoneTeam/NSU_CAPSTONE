import { useId } from 'react';
import {
  GROOVE_RADII,
  HOLO_CENTER,
  HOLO_PLANE,
  HOLO_RADIUS,
  WAVE_LAG_MS,
  WAVE_MS,
  lampPoints,
} from '../condition-hologram-steps.js';

const [CX, CY] = HOLO_CENTER;
const PLANE = `matrix(${HOLO_PLANE.join(' ')})`;
// 파형이 지나가는 선: 테두리를 뺀 5줄, 안쪽부터
const WAVE_RADII = GROOVE_RADII.slice(1).reverse();
// 빛기둥 (그림 좌표): 홈 가운데에서 위로 BEAM_H만큼, 아래 폭 → 위 폭으로 넓어짐.
// 아래쪽은 빔 바닥 타원처럼 둥글게 닫고, 가장자리는 흐리게(feGaussianBlur) 해서 빛처럼 보이게 함
// 바깥 빔(넓고 흐림) 위에 가운데 빔(좁고 밝음)을 겹침
const BEAM_H = 150;
function beamPath(bottom, top, height = BEAM_H) {
  return `M${CX - bottom} ${CY}L${CX - top} ${CY - height}L${CX + top} ${CY - height}L${CX + bottom} ${CY}A${bottom} ${bottom * 0.2} 0 0 1 ${CX - bottom} ${CY}Z`;
}
const BEAM_OUTER = beamPath(46, 84);
const BEAM_CORE = beamPath(22, 40, BEAM_H * 0.85);
// 빛기둥 안에서 떠오르는 빛 알갱이 [x, y, 늦게 시작(ms)]
const SPARKS = [
  [-58, -112, 0],
  [62, -96, 700],
  [-50, -64, 1400],
  [54, -40, 300],
  [-38, -128, 1000],
  [44, -132, 1800],
  [-62, -34, 2200],
  [66, -70, 1500],
];
// 빔 위 아이콘과 조건 이름 자리 (그림 좌표)
const ICON_Y = CY - 84;
const LABEL_Y = CY - 46;

// 조건별 아이콘 (Figma '홈 03 필수 조건' 드로잉 0~4 그대로). box: [가운데 x, 가운데 y, 큰 변 길이] (드로잉 좌표)
// fill: 면으로 칠하는 그림 (드로잉 0의 두 플랫폼 로고), 나머지는 선 그림
const ICONS = {
  ACCOUNT_ACTIVE: {
    box: [91.3, 82.9, 162.6],
    fill: true,
    paths: [
      'M92.713 30.6197C92.2357 28.9173 91.2945 27.3635 89.9836 26.114C88.6727 24.8644 87.0381 23.9629 85.2435 23.4997C78.6576 21.8164 52.24 21.8164 52.24 21.8164C52.24 21.8164 25.8224 21.8164 19.233 23.4997C17.4392 23.9637 15.8055 24.8655 14.4953 26.115C13.1851 27.3645 12.2443 28.9179 11.767 30.6197C10 36.8997 10 49.9997 10 49.9997C10 49.9997 10 63.0997 11.767 69.3797C12.2443 71.0821 13.1855 72.636 14.4964 73.8855C15.8073 75.1351 17.4419 76.0366 19.2365 76.4997C25.8224 78.1831 52.24 78.1831 52.24 78.1831C52.24 78.1831 78.6576 78.1831 85.247 76.4997C87.0418 76.0369 88.6765 75.1355 89.9875 73.8859C91.2984 72.6363 92.2395 71.0823 92.7165 69.3797C94.48 63.0997 94.48 49.9997 94.48 49.9997C94.48 49.9997 94.48 36.8997 92.713 30.6197ZM43.5984 61.8931V38.1064L65.6794 49.9997L43.5984 61.8931Z',
      'M136.72 76C116.973 76 100.816 91.3 100.816 110C100.816 128.7 116.973 144 136.72 144C156.467 144 172.624 128.7 172.624 110C172.624 91.3 156.647 76 136.72 76ZM153.239 125.13C152.521 126.147 151.264 126.49 150.184 125.81C141.746 120.88 131.155 119.857 118.585 122.577C117.335 122.923 116.255 122.07 115.896 121.05C115.537 119.857 116.434 118.84 117.511 118.5C131.155 115.607 143.003 116.8 152.338 122.24C153.595 122.75 153.771 124.107 153.239 125.13ZM157.547 115.78C156.647 116.97 155.031 117.48 153.771 116.63C144.08 111.02 129.36 109.32 118.05 112.72C116.617 113.06 114.998 112.38 114.639 111.02C114.28 109.66 114.998 108.127 116.434 107.787C129.539 104.05 145.696 105.923 156.826 112.38C157.906 112.893 158.442 114.59 157.547 115.78ZM157.906 106.26C146.414 99.8 127.205 99.12 116.255 102.353C114.459 102.86 112.664 101.84 112.126 100.31C111.587 98.6072 112.664 96.91 114.28 96.3972C127.026 92.8272 148.03 93.5072 161.317 100.99C162.93 101.84 163.468 103.88 162.571 105.41C161.676 106.603 159.519 107.107 157.906 106.26Z',
    ],
  },
  COPYRIGHT_SATISFIED: {
    box: [52.8, 52.8, 105.6],
    paths: [
      'M44.55 67.3375V40.9375L66 35.9875V60.7375M44.55 67.3375C44.55 77.2375 29.7 77.2375 31.35 68.9875C32.45 65.6875 36.85 65.1375 44.55 67.3375ZM66 60.7375C66 70.6375 51.15 70.6375 52.8 62.3875C53.9 59.0875 58.3 58.5375 66 60.7375ZM52.8 12.8875L89.1 26.0875V57.4375C86.9 75.0375 74.8 89.3375 52.8 100.338C30.8 89.3375 18.7 75.0375 16.5 57.4375V26.0875L52.8 12.8875Z',
    ],
  },
  BUDGET_WITHIN_RANGE: {
    box: [52.8, 52.8, 105.6],
    paths: [
      'M68.6057 36.8C62.0654 28.8 36.9939 28.8 36.9939 41.8C36.9939 54.8 69.6958 47.8 69.6958 62.8C69.6958 75.8 43.5343 76.8 35.9038 67.8M52.7998 24.8V80.8',
    ],
  },
  SCHEDULE_AVAILABLE: {
    box: [52.8, 52.8, 105.6],
    paths: [
      'M13.2002 44.55H92.4002M31.3502 14.85V34.65M74.2502 14.85V34.65M36.3002 66L47.8502 77.55L70.9502 54.45M13.2002 26.4H92.4002V90.75H13.2002V26.4Z',
    ],
  },
  REGION_REACHABLE: {
    box: [52.8, 52.8, 105.6],
    paths: [
      'M52.7998 99.5125C42.8998 87.9625 19.7998 66.5125 19.7998 45.0625C19.7998 2.16251 85.7998 2.16251 85.7998 45.0625C85.7998 66.5125 62.6998 87.9625 52.7998 99.5125ZM52.7998 31.8625C70.9498 31.8625 70.9498 58.2625 52.7998 58.2625C34.6498 58.2625 34.6498 31.8625 52.7998 31.8625Z',
    ],
  },
};
// 빔 위 아이콘 크기 (그림 좌표). 선 그림은 105.6 상자를 이 크기로, 로고 두 개는 큰 변을 ICON_WIDE로
const ICON_ART = 58;
const ICON_WIDE = 66;

function ConditionIcon({ code }) {
  const icon = ICONS[code];
  if (!icon) {
    return (
      <g className="tt-holo-icon-art">
        <Check size={14} />
      </g>
    );
  }
  const [cx, cy, size] = icon.box;
  const scale = (icon.fill ? ICON_WIDE : ICON_ART) / size;
  return (
    <g
      className={`tt-holo-icon-art${icon.fill ? ' is-fill' : ''}`}
      transform={`scale(${scale.toFixed(4)}) translate(${-cx} ${-cy})`}
    >
      {icon.paths.map((d) => (
        <path
          key={d}
          d={d}
        />
      ))}
    </g>
  );
}

function Check({ size }) {
  return (
    <path
      className="tt-holo-check"
      d={`M${-size} 0L${-size * 0.35} ${size * 0.62}L${size} ${-size * 0.62}`}
    />
  );
}

// 홈 03 '필수 조건' 장면의 홀로그램 조건판 (NSU-271, Figma '홈 03 필수 조건 · 홀로그램 구성 (자동 재생)')
// 바닥판 층(turntable-layer.jsx) 안에 그림과 같은 좌표(500×700)로 겹쳐 그려, 바닥판이 뜨고 내리는 움직임을 같이 따라감
// - 바닥판 홈 가운데 한 점(HOLO_CENTER)을 기준으로 원 6겹, 빛 웅덩이, 빛기둥, 아이콘, 조건 이름을 그림
// - 조건마다 확인 중(아이콘이 흐리고 램프가 깜빡임) → 통과(하늘색 체크 배지, 램프·칩 켜짐) → 다음 조건
// - 모두 통과하면 빛, 램프, 'n / n'이 하늘색에서 핫핑크로 바뀜
// - 원 선 5줄에는 안쪽부터 민트 빛이 퍼지는 파형이 돌고, 조건이 통과할 때마다 한 번 더 세게 퍼짐
// - 판 앞쪽 램프와 글 블록의 칩이 같은 순서로 켜짐 (use-condition-hologram.js)
// - 움직임은 transform과 opacity만 씀 (track-matching.css). 그림이라 화면 읽기에서 숨기고, 조건은 글 블록 목록으로 읽힘
// frame: useConditionHologram 결과, codes: 조건 코드(아이콘), names: 조건 이름 (codes와 같은 순서)
// 빛 한 벌 (홈 밝힘, 원 선 파형, 빛 웅덩이, 빛기둥, 빛 알갱이). 색은 감싼 묶음의 --holo를 따름
// 확인하는 동안은 하늘색 벌, 모두 통과하면 핫핑크 벌이 opacity로 겹쳐 바뀜 (색 값 자체는 움직이지 않음)
// 그라데이션 색은 정의된 자리의 --holo를 쓰므로, 벌마다 defs를 따로 둠 (id: tone)
function HoloLight({ id, frame }) {
  const url = (name) => `url(#${id}-${name})`;
  return (
    <>
      <defs>
        <radialGradient id={`${id}-glow`}>
          <stop
            offset="0"
            className="tt-holo-stop"
            stopOpacity="0.22"
          />
          <stop
            offset="0.55"
            className="tt-holo-stop"
            stopOpacity="0.08"
          />
          <stop
            offset="1"
            className="tt-holo-stop"
            stopOpacity="0"
          />
        </radialGradient>
        <radialGradient id={`${id}-pool`}>
          <stop
            offset="0"
            className="tt-holo-stop"
            stopOpacity="0.75"
          />
          <stop
            offset="0.35"
            className="tt-holo-stop"
            stopOpacity="0.35"
          />
          <stop
            offset="1"
            className="tt-holo-stop"
            stopOpacity="0"
          />
        </radialGradient>
        <linearGradient
          id={`${id}-beam`}
          x1="0"
          y1="1"
          x2="0"
          y2="0"
        >
          <stop
            offset="0"
            className="tt-holo-stop"
            stopOpacity="0.46"
          />
          <stop
            offset="0.6"
            className="tt-holo-stop"
            stopOpacity="0.18"
          />
          <stop
            offset="1"
            className="tt-holo-stop"
            stopOpacity="0"
          />
        </linearGradient>
        <linearGradient
          id={`${id}-core`}
          x1="0"
          y1="1"
          x2="0"
          y2="0"
        >
          <stop
            offset="0"
            className="tt-holo-stop"
            stopOpacity="0.68"
          />
          <stop
            offset="0.5"
            className="tt-holo-stop"
            stopOpacity="0.24"
          />
          <stop
            offset="1"
            className="tt-holo-stop"
            stopOpacity="0"
          />
        </linearGradient>
        <filter
          id={`${id}-soft`}
          x="-30%"
          y="-10%"
          width="160%"
          height="120%"
        >
          <feGaussianBlur stdDeviation="5" />
        </filter>
        <filter
          id={`${id}-softer`}
          x="-40%"
          y="-10%"
          width="180%"
          height="120%"
        >
          <feGaussianBlur stdDeviation="3" />
        </filter>
      </defs>
      <g transform={PLANE}>
        <circle
          r={HOLO_RADIUS}
          fill={url('glow')}
        />
        {/* 파형: 안쪽 줄부터 늦게 켜져 빛이 바깥으로 퍼짐 */}
        {WAVE_RADII.map((r, i) => (
          <circle
            key={r}
            className="tt-holo-wave"
            r={r}
            style={{ animationDelay: `${i * WAVE_LAG_MS}ms` }}
          />
        ))}
        {/* 조건이 통과할 때와 모두 통과했을 때 한 번 더 세게 (key가 바뀌면 처음부터) */}
        {frame.playing && frame.lit > 0 && (
          <g key={`${frame.lit}-${frame.done}`}>
            {WAVE_RADII.map((r, i) => (
              <circle
                key={r}
                className="tt-holo-wave is-burst"
                r={r}
                style={{ animationDelay: `${i * WAVE_LAG_MS}ms` }}
              />
            ))}
          </g>
        )}
      </g>
      <ellipse
        cx={CX}
        cy={CY + 2}
        rx="92"
        ry="24"
        fill={url('pool')}
      />
      <path
        d={BEAM_OUTER}
        fill={url('beam')}
        filter={url('soft')}
      />
      <path
        className="tt-holo-core"
        d={BEAM_CORE}
        fill={url('core')}
        filter={url('softer')}
      />
      <ellipse
        className="tt-holo-base"
        cx={CX}
        cy={CY + 1}
        rx="46"
        ry="9"
        fill={url('pool')}
      />
      {SPARKS.map(([dx, dy, delay]) => (
        <rect
          key={`${dx}:${dy}`}
          className="tt-holo-spark"
          x={CX + dx}
          y={CY + dy}
          width="1.4"
          height="3"
          style={{ animationDelay: `${delay}ms` }}
        />
      ))}
    </>
  );
}

export default function ConditionHologram({ frame, codes, names }) {
  const id = useId();
  const lamps = lampPoints(names.length);
  const className = ['tt-art', 'tt-holo', frame.on && 'is-on', frame.done && 'is-done'].filter(Boolean).join(' ');
  return (
    <svg
      className={className}
      viewBox="0 0 500 700"
      style={{ '--holo-wave-ms': `${WAVE_MS}ms` }}
      aria-hidden="true"
    >
      {/* 바닥판 홈 위의 원 6겹: 맨 바깥 테두리와 레코드 홈 같은 선 */}
      <g transform={PLANE}>
        {GROOVE_RADII.map((r, i) => (
          <circle
            key={r}
            className={i === 0 ? 'tt-holo-rim' : 'tt-holo-groove'}
            r={r}
          />
        ))}
      </g>

      <g className="tt-holo-light">
        <g className="tt-holo-tone is-sky">
          <HoloLight
            id={`${id}-sky`}
            frame={frame}
          />
        </g>
        <g className="tt-holo-tone is-pink">
          <HoloLight
            id={`${id}-pink`}
            frame={frame}
          />
        </g>

        {names.map((name, i) => (
          <g
            key={name}
            className={`tt-holo-item${frame.current === i ? ` is-on is-${frame.phase}` : ''}`}
          >
            <g transform={`translate(${CX} ${ICON_Y})`}>
              <ConditionIcon code={codes[i]} />
              {/* 통과 표시: 아이콘 오른쪽 아래 하늘색 체크 배지 */}
              <g transform={`translate(${ICONS[codes[i]]?.fill ? 40 : 26} 15)`}>
                <g className="tt-holo-badge">
                  <circle
                    className="tt-holo-badge-dot"
                    r="9"
                  />
                  <Check size={4.4} />
                </g>
              </g>
            </g>
            <text
              className="tt-holo-text tt-holo-label"
              x={CX}
              y={LABEL_Y}
            >
              {name}
            </text>
          </g>
        ))}
        <g className={`tt-holo-item${frame.done ? ' is-on' : ''}`}>
          <text
            className="tt-holo-text tt-holo-count"
            x={CX}
            y={ICON_Y + 12}
          >
            {names.length} / {names.length}
          </text>
          <text
            className="tt-holo-text tt-holo-label"
            x={CX}
            y={LABEL_Y - 8}
          >
            조건 {names.length}개 모두 통과
          </text>
        </g>
      </g>

      {/* 조건 램프: 통과한 조건은 하늘색 원과 체크, 모두 통과하면 핫핑크로 겹쳐 바뀜 */}
      {lamps.map(([x, y], i) => (
        <g
          key={`${x}:${y}`}
          className={`tt-holo-lamp${i < frame.lit ? ' is-lit' : ''}${
            frame.current === i && frame.phase === 'check' ? ' is-checking' : ''
          }`}
          transform={`translate(${x} ${y})`}
        >
          <circle
            className="tt-holo-lamp-ring"
            r="11"
          />
          <circle
            className="tt-holo-lamp-pulse"
            r="11"
          />
          <circle
            className="tt-holo-lamp-dot"
            r="8.5"
          />
          <g className="tt-holo-lamp-on">
            <circle
              className="tt-holo-lamp-ring is-on"
              r="11"
            />
            <circle
              className="tt-holo-lamp-lit"
              r="8.5"
            />
            <Check size={4} />
          </g>
          <g className="tt-holo-lamp-on is-done">
            <circle
              className="tt-holo-lamp-ring is-on"
              r="11"
            />
            <circle
              className="tt-holo-lamp-lit"
              r="8.5"
            />
            <Check size={4} />
          </g>
        </g>
      ))}
    </svg>
  );
}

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
// 빛기둥 (그림 좌표): 홈 가운데에서 위로 BEAM_H만큼, 아래 폭 → 위 폭으로 넓어짐
const BEAM_H = 150;
const BEAM_PATH = `M${CX - 44} ${CY}L${CX - 80} ${CY - BEAM_H}L${CX + 80} ${CY - BEAM_H}L${CX + 44} ${CY}Z`;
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
// - 원 선 5줄에는 안쪽부터 민트 빛이 퍼지는 파형이 돌고, 조건이 하나 켜질 때마다 한 번 더 세게 퍼짐
// - 판 앞쪽 램프와 글 블록의 칩이 같은 순서로 켜짐 (use-condition-hologram.js)
// - 움직임은 transform과 opacity만 씀 (track-matching.css). 그림이라 화면 읽기에서 숨기고, 조건은 글 블록 목록으로 읽힘
// frame: useConditionHologram 결과, names: 조건 이름
export default function ConditionHologram({ frame, names }) {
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
            stopOpacity="0.34"
          />
          <stop
            offset="0.6"
            className="tt-holo-stop"
            stopOpacity="0.12"
          />
          <stop
            offset="1"
            className="tt-holo-stop"
            stopOpacity="0"
          />
        </linearGradient>
      </defs>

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
        <g transform={PLANE}>
          <circle
            r={HOLO_RADIUS}
            fill={`url(#${id}-glow)`}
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
          {/* 조건이 켜질 때마다 한 번 더 세게 (key가 바뀌면 처음부터) */}
          {frame.playing && frame.lit > 0 && (
            <g key={frame.lit}>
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
          fill={`url(#${id}-pool)`}
        />
        <path
          d={BEAM_PATH}
          fill={`url(#${id}-beam)`}
        />
        <ellipse
          className="tt-holo-base"
          cx={CX}
          cy={CY + 1}
          rx="46"
          ry="9"
          fill={`url(#${id}-pool)`}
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

        {names.map((name, i) => (
          <g
            key={name}
            className={`tt-holo-item${frame.current === i ? ' is-on' : ''}`}
          >
            <g transform={`translate(${CX} ${ICON_Y})`}>
              <circle
                className="tt-holo-icon"
                r="24"
              />
              <Check size={11} />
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

      {/* 조건 램프: 켜진 조건은 민트 원과 체크 */}
      {lamps.map(([x, y], i) => (
        <g
          key={`${x}:${y}`}
          className={`tt-holo-lamp${i < frame.lit ? ' is-lit' : ''}`}
          transform={`translate(${x} ${y})`}
        >
          <circle
            className="tt-holo-lamp-ring"
            r="11"
          />
          <circle
            className="tt-holo-lamp-dot"
            r="8.5"
          />
          <g className="tt-holo-lamp-on">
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

import { ARM_LINE, ARM_PARTS, TICK_COLORS } from '../arm-parts.js';
import {
  ART_MATRIX,
  BOWL_PATH,
  GRAPH,
  GRID_VALUES,
  NOW_LABEL,
  PEN_GLOW,
  PEN_OFFSET,
  PIVOT,
  RANK_COLORS,
  RANK_STEPS,
  RANK_TOTAL_MS,
  RANK_VALUES,
  REST_POSE,
  TICKS,
  TICK_ANGLE,
  TICK_WIDTH,
  WAVE_WIDTH,
  curvePieces,
  rankBase,
  rankFrame,
  rankPoint,
  segment,
  valueY,
} from '../rank-arm.js';
import { CAMERA_MS, STAGE_HEIGHT, STAGE_WIDTH } from '../turntable-scenes.js';
import { useRef } from 'react';
import useNeedle from './use-needle.js';

// 홈 03 '순위' 장면 (NSU-188, Figma '홈 03 순위 지진계').
// 카메라가 톤암에 다가간 뒤, 톤암이 후보 곡의 음악 유사도를 하나씩 재며 순위 그래프(막대 10개와 선)를 그립니다.
// 막대는 둥근 바닥에서 세로로 솟고, 점을 잇는 선은 부드러운 곡선입니다.
// 재는 동안 자의 눈금이 음파 막대로 바뀌고 눈금 블록이 그 값 자리로 미끄러집니다. 10위까지 그리면 왔던 길을 빠르게
// 되돌아가 제자리(1위 점)에 멈추고, 눈금이 다시 눈금으로 돌아온 뒤 순위 숫자와 '1위 86'이 나타납니다.
// - 무대(1440×900) 좌표, 카메라 밖. 쉬는 자세가 원래 톤암 그림과 겹쳐서, 카메라가 도착하면 원래 톤암과 바꿔 보여 줌
// - 팔·헤드·균형추·눈금 블록은 requestAnimationFrame으로 transform만 바꿈(use-needle.js). 막대·점·눈금은 CSS transition
// - 꺼져 있거나 움직임 줄이기면 처음부터 다 그린 모습. 그림 설명은 글 블록에 있어 화면 읽기에서 숨김 (.tt-view aria-hidden)
const LAST = RANK_STEPS.length - 1;
// 카메라가 톤암에 다가간 뒤 조금 쉬었다가 시작
const START_MS = CAMERA_MS + 500;
const MOTION = { frame: rankFrame, duration: RANK_TOTAL_MS };
const ART = `matrix(${ART_MATRIX.join(' ')})`;
const LINE_W = ARM_LINE.width * ART_MATRIX[0];
const POINTS = RANK_VALUES.map((_, i) => rankPoint(i + 1));
const BASES = RANK_VALUES.map((_, i) => rankBase(i + 1));
const CURVE = curvePieces(POINTS);
// 순위 숫자: 막대 아래 끝(둥근 바닥) 바로 밑
const RANK_LABELS = BASES.map(([x, y]) => [x, y + 20]);

const at = ([x, y]) => `translate(${x.toFixed(2)} ${y.toFixed(2)})`;
const moved = (p, rest) => at([p[0] - rest[0], p[1] - rest[1]]);
const line = (from, to) => {
  const s = segment(from, to);
  return `translate(${s.x.toFixed(2)} ${s.y.toFixed(2)}) rotate(${s.angle.toFixed(2)}) scale(${s.length.toFixed(2)} 1)`;
};

// 자세와 그 장의 상태를 그림에 맞춤 (프레임마다 부름)
function placeArm(svg, { index, pose }) {
  const { elbow, head, weight, gauge } = pose;
  svg.querySelector('.ra-line-1').setAttribute('transform', line(PIVOT, elbow));
  svg.querySelector('.ra-line-2').setAttribute('transform', line(elbow, head));
  svg.querySelector('.ra-line-w').setAttribute('transform', line(PIVOT, weight));
  svg.querySelector('.ra-joint-e').setAttribute('transform', at(elbow));
  svg.querySelector('.ra-joint-h').setAttribute('transform', at(head));
  svg.querySelector('.ra-joint-w').setAttribute('transform', at(weight));
  svg.querySelector('.ra-head').setAttribute('transform', moved(head, REST_POSE.head));
  svg.querySelector('.ra-weight').setAttribute('transform', moved(weight, REST_POSE.weight));
  svg.querySelector('.ra-gauge').setAttribute('transform', at(gauge));
  svg.querySelector('.ra-now').setAttribute('transform', at([NOW_LABEL[0] + gauge[0], NOW_LABEL[1] + gauge[1]]));
  if (svg.dataset.step === String(index)) return;
  svg.dataset.step = String(index);
  const state = RANK_STEPS[index];
  svg.classList.toggle('is-wave', state.wave);
  svg.classList.toggle('is-pen', state.pen);
  svg.classList.toggle('is-measuring', index > 0);
  svg.classList.toggle('is-labeled', state.labels);
  svg.classList.toggle('is-top', state.top);
  svg.querySelectorAll('[data-rank]').forEach((el) => {
    el.classList.toggle('is-on', state.drawn >= Number(el.dataset.rank));
  });
  const now = svg.querySelector('.ra-now');
  now.textContent = state.now ? String(RANK_VALUES[state.now - 1]) : '';
}

// 톤암 부품 하나 (라이트·다크 색은 CSS 변수로 고름)
function Part({ shapes }) {
  return (
    <g transform={ART}>
      {shapes.map(([d, fill, stroke, width]) => (
        <path
          key={d}
          d={d}
          strokeWidth={width || undefined}
          style={{
            '--fl': fill?.[0],
            '--fd': fill?.[1],
            '--sl': stroke?.[0],
            '--sd': stroke?.[1],
          }}
        />
      ))}
    </g>
  );
}

// shift: 화면이 좁아 무대 왼쪽이 잘릴 때 그림을 오른쪽으로 옮기는 거리 (무대 px, 카메라와 같은 값)
export default function RankArm({ active = false, shift = 0 }) {
  const svgRef = useRef(null);
  useNeedle(svgRef, active, START_MS, placeArm, MOTION);
  const end = rankFrame(RANK_TOTAL_MS).pose;

  return (
    <svg
      ref={svgRef}
      className="ra-arm is-settled is-measuring is-labeled is-top"
      data-step={LAST}
      viewBox={`0 0 ${STAGE_WIDTH} ${STAGE_HEIGHT}`}
      width={STAGE_WIDTH}
      height={STAGE_HEIGHT}
      style={{
        '--arm-l': ARM_LINE.color[0],
        '--arm-d': ARM_LINE.color[1],
        '--tick-short-l': TICK_COLORS.short[0],
        '--tick-short-d': TICK_COLORS.short[1],
        '--tick-long-l': TICK_COLORS.long[0],
        '--tick-long-d': TICK_COLORS.long[1],
        transform: shift ? `translateX(${shift}px)` : undefined,
      }}
    >
      <g className="ra-part">
        <Part shapes={ARM_PARTS.fixed} />
      </g>

      {/* 자: 쉬는 동안 사선 눈금, 재는 동안 세운 음파 막대 */}
      <g className="ra-ticks">
        {TICKS.map(({ tick, wave }) => (
          <rect
            key={`${tick.x}-${tick.y}`}
            className={`ra-tick${tick.kind ? ` is-${tick.kind}` : ''}`}
            x="-0.5"
            y="-0.5"
            width="1"
            height="1"
            style={{
              '--tick': `translate(${tick.x}px, ${tick.y}px) rotate(${TICK_ANGLE}deg) scale(${tick.length}, ${TICK_WIDTH})`,
              '--wave': `translate(${wave.x}px, ${wave.y}px) rotate(0deg) scale(${WAVE_WIDTH}, ${wave.height})`,
              '--wave-c': wave.color,
            }}
          />
        ))}
      </g>

      <g
        className="ra-part ra-gauge"
        transform={at([0, 0])}
      >
        <Part shapes={ARM_PARTS.gauge} />
      </g>

      {/* 순위 그래프: 눈금선은 가로, 막대는 세로로 둥근 바닥에서 점까지, 점을 잇는 선은 부드러운 곡선 */}
      {/* 처음에는 다 그린 마지막 장(data-step=LAST)과 맞게 is-on을 붙여 둠. 움직임 줄이기면 placeArm이 이 장을 건너뛰어도 그래프가 보임 */}
      <g className="ra-graph">
        {GRID_VALUES.map((value) => (
          <g
            key={value}
            className="ra-grid"
          >
            <path d={`M${GRAPH.left} ${valueY(value)}H${GRAPH.right}`} />
            <text
              x={GRAPH.right + 8}
              y={valueY(value) + 4.5}
            >
              {value}
            </text>
          </g>
        ))}
        <path
          className="ra-baseline"
          d={BOWL_PATH}
        />
        {POINTS.map(([x, y], i) => (
          <line
            key={`bar-${x}`}
            className="ra-bar is-on"
            data-rank={i + 1}
            x1={BASES[i][0]}
            y1={BASES[i][1]}
            x2={x}
            y2={y}
            pathLength="1"
            stroke={RANK_COLORS[i]}
          />
        ))}
        {CURVE.map((d, i) => (
          <path
            key={d}
            className="ra-seg is-on"
            data-rank={i + 2}
            d={d}
            pathLength="1"
          />
        ))}
        {POINTS.map(([x, y], i) => (
          <circle
            key={`dot-${x}`}
            className="ra-dot is-on"
            data-rank={i + 1}
            cx={x}
            cy={y}
            r={i === 0 ? 8.75 : 6.65}
            fill={RANK_COLORS[i]}
          />
        ))}
      </g>

      <g className="ra-part ra-weight-group">
        <rect
          className="ra-line ra-line-w"
          x="0"
          y={-LINE_W / 2}
          width="1"
          height={LINE_W}
          transform={line(PIVOT, end.weight)}
        />
        <circle
          className="ra-joint ra-joint-w"
          r={LINE_W / 2}
          transform={at(end.weight)}
        />
        <g
          className="ra-weight"
          transform={at([0, 0])}
        >
          <Part shapes={ARM_PARTS.weight} />
        </g>
      </g>

      <g className="ra-part">
        <circle
          className="ra-joint"
          r={LINE_W / 2}
          transform={at(PIVOT)}
        />
        <rect
          className="ra-line ra-line-1"
          x="0"
          y={-LINE_W / 2}
          width="1"
          height={LINE_W}
          transform={line(PIVOT, end.elbow)}
        />
        <circle
          className="ra-joint ra-joint-e"
          r={LINE_W / 2}
          transform={at(end.elbow)}
        />
        <rect
          className="ra-line ra-line-2"
          x="0"
          y={-LINE_W / 2}
          width="1"
          height={LINE_W}
          transform={line(end.elbow, end.head)}
        />
        <circle
          className="ra-joint ra-joint-h"
          r={LINE_W / 2}
          transform={at(end.head)}
        />
        <g
          className="ra-head"
          transform={at([0, 0])}
        >
          <Part shapes={ARM_PARTS.head} />
          <circle
            className="ra-pen-glow"
            cx={REST_POSE.head[0] + PEN_GLOW.offset[0]}
            cy={REST_POSE.head[1] + PEN_GLOW.offset[1]}
            r={PEN_GLOW.radius}
          />
          <circle
            className="ra-pen"
            cx={REST_POSE.head[0] + PEN_OFFSET[0]}
            cy={REST_POSE.head[1] + PEN_OFFSET[1]}
            r={PEN_GLOW.tip}
          />
        </g>
      </g>

      {/* 표시: 지금 재는 값(눈금 블록 옆), 순위 숫자, 1위 값 */}
      <text
        className="ra-now"
        transform={at(NOW_LABEL)}
        dy="15"
      />
      <g className="ra-labels">
        {RANK_LABELS.map(([x, y], i) => (
          <text
            key={x}
            x={x}
            y={y + 5}
          >
            {i + 1}
          </text>
        ))}
      </g>
      <text
        className="ra-top"
        x={POINTS[0][0] - 20}
        y={POINTS[0][1] + 6}
      >
        1위 {RANK_VALUES[0]}
      </text>
    </svg>
  );
}

import { useEffect, useRef } from 'react';
import { MATCHING_SAMPLE as SAMPLE } from '../matching-sample.js';
import { barMs, beatX, wavePath } from '../matching-charts.js';
import {
  CELLS,
  MARK_T,
  UNROLL_CENTER,
  cellMiddle,
  cellPath,
  ballAt,
  ballHitAt,
  chartLayout,
  chartWavePoint,
  glowAfter,
  needleHitAt,
  needleTip,
  nextUnroll,
  stripPoint,
  unrollAt,
  unrollPoint,
  unrollTimeline,
} from '../platter-unroll.js';

// 리듬 장면에 들어오면 한 번: 바늘이 한 바퀴 돌며 칸을 짚고 → 플래터가 16칸 띠로 풀려 직사각형이 되고
// → 직사각형이 커지며 안에 리듬 그래프가 나타남. 그래프를 보여 주는 동안 공이 한 마디(샘플 곡 BPM 98)마다 물결을 타고 지나감.
// 장면을 떠나면 그래프가 사라지고 작아져 다시 원으로 감김 (platter-unroll.js)
const BAR_MS = barMs(SAMPLE.bpm);
const TIMELINE = unrollTimeline(BAR_MS);
const BEATS = SAMPLE.beats.map((b) => b === 1);
const CELL_IDS = Array.from({ length: CELLS }, (_, i) => i);
const BEAT_IDS = CELL_IDS.filter((i) => BEATS[i]);
const CHART = chartLayout();

function prefersReducedMotion() {
  return window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
}

const fmt = (v) => Math.round(v * 10) / 10;

// 리듬 장면의 플래터 16칸 (NSU-188). 플래터 그림 위에 겹쳐 그리고, 풀려 있는 동안만 플래터 그림을 숨깁니다.
// 모양이 바뀌는 칸(path d)과 점 자리는 requestAnimationFrame으로 바꿉니다. playing: 리듬 장면에 들어와 있는지.
// 움직임 줄이기면 들어올 때 그래프를 바로 보여 주고, 나갈 때 바로 원으로 돌아갑니다(바늘·공 없음).
export default function PlatterUnroll({ playing }) {
  const svgRef = useRef(null);

  // 나아간 정도(밀리초). 장면을 오가도 이어지도록 ref에 둠
  const progress = useRef(0);

  useEffect(() => {
    const svg = svgRef.current;
    if (!svg) return undefined;
    const layer = svg.parentElement;
    const cells = [...svg.querySelectorAll('.tt-unroll-cell')];
    const marks = [...svg.querySelectorAll('.tt-unroll-mark')];
    const markGroup = svg.querySelector('.tt-unroll-marks');
    const chart = svg.querySelector('.tt-unroll-chart');
    const hits = [...svg.querySelectorAll('.tt-unroll-hit')];
    const spindle = svg.querySelector('.tt-unroll-spindle');
    const needle = svg.querySelector('.tt-unroll-needle');
    const ball = svg.querySelector('.tt-unroll-ball');
    let lastShape = '';
    let ballStart = null;

    const draw = (x, now, moving) => {
      const state = unrollAt(x, TIMELINE, playing);
      svg.classList.toggle('is-open', state.open);
      layer?.classList.toggle('is-unrolled', state.open);
      const shape = `${state.k} ${state.z}`;
      if (shape !== lastShape) {
        lastShape = shape;
        cells.forEach((cell, i) => cell.setAttribute('d', cellPath(i, state.k, state.z)));
        marks.forEach((mark, i) => {
          const [mx, my] = stripPoint(cellMiddle(i), MARK_T, state.k, state.z);
          mark.setAttribute('transform', `translate(${fmt(mx)} ${fmt(my)})`);
        });
        const [sx, sy] = stripPoint(0, 0, state.k, state.z);
        spindle.setAttribute('transform', `translate(${fmt(sx)} ${fmt(sy)})`);
        markGroup.setAttribute('opacity', fmt(1 - state.chart));
        chart.setAttribute('opacity', fmt(state.chart));
      }
      if (state.needle === null || !moving) {
        needle.setAttribute('opacity', '0');
      } else {
        const [nx, ny] = needleTip(state.needle);
        needle.setAttribute('x2', fmt(nx));
        needle.setAttribute('y2', fmt(ny));
        needle.setAttribute('opacity', '1');
      }
      // 공: 그래프가 다 보인 뒤에만, 한 마디마다 되풀이
      const showBall = moving && playing && x >= TIMELINE.end;
      if (showBall && ballStart === null) ballStart = now;
      if (!showBall) ballStart = null;
      const ballMs = showBall ? (now - ballStart) % BAR_MS : null;
      if (ballMs === null) {
        ball.setAttribute('opacity', '0');
      } else {
        const [bx, by] = chartWavePoint(ballAt(ballMs, BAR_MS));
        ball.setAttribute('transform', `translate(${fmt(bx)} ${fmt(by)})`);
        ball.setAttribute('opacity', '1');
      }
      hits.forEach((hit) => {
        const i = Number(hit.dataset.cell);
        let glow = 0;
        if (hit.dataset.by === 'needle' && state.needle !== null && moving) glow = glowAfter(x - needleHitAt(i, TIMELINE));
        if (hit.dataset.by === 'ball' && ballMs !== null) glow = glowAfter(ballMs - ballHitAt(i, BAR_MS));
        hit.setAttribute('opacity', fmt(glow));
      });
    };

    // 움직임 줄이기: 들어오면 그래프를 바로 보여 주고, 나가면 바로 원으로 (바늘·공 없음)
    if (prefersReducedMotion()) {
      progress.current = playing ? TIMELINE.end : 0;
      draw(progress.current, 0, false);
      return undefined;
    }
    if (!playing && progress.current === 0) {
      draw(0, 0, false);
      return undefined;
    }

    let frame = 0;
    let last = 0;
    const tick = (now) => {
      const dt = last ? Math.min(64, now - last) : 0;
      last = now;
      progress.current = nextUnroll(progress.current, dt, playing, TIMELINE);
      draw(progress.current, now, true);
      // 다 감기면 멈춤. 들어와 있는 동안은 공 때문에 계속 그림
      if (!playing && progress.current === 0) return;
      frame = requestAnimationFrame(tick);
    };
    frame = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(frame);
  }, [playing]);

  const [cx, cy] = UNROLL_CENTER;
  const { left, right, top, bottom, axis, amp, numberY } = CHART;
  const cellWidth = (right - left) / CELLS;
  return (
    <svg
      ref={svgRef}
      className="tt-art tt-unroll"
      viewBox="0 0 500 700"
    >
      <g className="tt-unroll-shape">
        {CELL_IDS.map((i) => (
          <path
            key={i}
            className="tt-unroll-cell"
            d={cellPath(i, 1)}
          />
        ))}
        <g className="tt-unroll-marks">
          {CELL_IDS.map((i) => (
            <circle
              key={i}
              className={BEATS[i] ? 'tt-unroll-mark is-beat' : 'tt-unroll-mark'}
              r={BEATS[i] ? 2.4 : 1.2}
            />
          ))}
        </g>
        <circle
          className="tt-unroll-spindle"
          r="3"
        />
        {/* 커진 직사각형 안의 리듬 그래프: 왼쪽 '왜?' 상자의 그래프와 같은 모양 (4칸마다 기본 박, 물결, 박 있는 칸) */}
        <g
          className="tt-unroll-chart"
          opacity="0"
        >
          {[1, 5, 9, 13].map((p) => (
            <rect
              key={p}
              className="tt-unroll-band"
              x={beatX(p, left, right) - cellWidth / 2}
              y={top}
              width={cellWidth}
              height={bottom - top}
            />
          ))}
          <path
            className="tt-unroll-axis"
            d={`M${left} ${axis}H${right}`}
          />
          <path
            className="tt-unroll-wave"
            d={wavePath(left, right, axis, amp)}
          />
          {BEAT_IDS.map((i) => (
            <circle
              key={i}
              className="tt-unroll-note"
              cx={beatX(i + 1, left, right)}
              cy={axis}
              r={i % 4 === 0 ? 4.2 : 3}
            />
          ))}
          {CELL_IDS.map((i) => (
            <text
              key={i}
              className="tt-unroll-number"
              x={beatX(i + 1, left, right)}
              y={numberY}
              textAnchor="middle"
            >
              {i + 1}
            </text>
          ))}
        </g>
      </g>
      <line
        className="tt-unroll-needle"
        x1={cx}
        y1={cy}
        x2={cx}
        y2={cy}
        opacity="0"
      />
      {BEAT_IDS.map((i) => {
        const [x, y] = unrollPoint(cellMiddle(i), MARK_T, 1);
        return (
          <circle
            key={`needle-${i}`}
            className="tt-unroll-hit"
            data-by="needle"
            data-cell={i}
            cx={fmt(x)}
            cy={fmt(y)}
            r="2.6"
            opacity="0"
          />
        );
      })}
      {BEAT_IDS.map((i) => (
        <circle
          key={`ball-${i}`}
          className="tt-unroll-hit"
          data-by="ball"
          data-cell={i}
          cx={beatX(i + 1, left, right)}
          cy={axis}
          r={i % 4 === 0 ? 4.2 : 3}
          opacity="0"
        />
      ))}
      <circle
        className="tt-unroll-ball"
        r="4.2"
        opacity="0"
      />
    </svg>
  );
}

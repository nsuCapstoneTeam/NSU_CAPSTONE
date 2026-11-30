import { useEffect, useRef } from 'react';
import { MATCHING_SAMPLE as SAMPLE } from '../matching-sample.js';
import { barMs } from '../matching-charts.js';
import {
  CELLS,
  MARK_T,
  UNROLL_CENTER,
  cellMiddle,
  cellPath,
  hitGlow,
  needleTip,
  unrollPoint,
  unrollState,
} from '../platter-unroll.js';

// 4마디(샘플 곡 BPM 98)마다 한 번: 바늘이 한 바퀴 돌며 칸을 짚고 → 플래터가 16칸 띠로 풀려 직사각형이 되고
// → 공이 띠를 지나가고 → 다시 원으로 감김 (platter-unroll.js)
const CYCLE_MS = barMs(SAMPLE.bpm) * 4;
const BEATS = SAMPLE.beats.map((b) => b === 1);
const CELL_IDS = Array.from({ length: CELLS }, (_, i) => i);

function prefersReducedMotion() {
  return window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
}

const fmt = (v) => Math.round(v * 10) / 10;

// 리듬 장면의 플래터 16칸 (NSU-188). 플래터 그림 위에 겹쳐 그리고, 풀려 있는 동안만 플래터 그림을 숨깁니다.
// 모양이 바뀌는 칸(path d)과 점 자리는 requestAnimationFrame으로 바꿉니다. playing이 아니거나 움직임 줄이기면 아무것도 보이지 않습니다.
export default function PlatterUnroll({ playing }) {
  const svgRef = useRef(null);

  useEffect(() => {
    const svg = svgRef.current;
    if (!svg || !playing || prefersReducedMotion()) return undefined;
    const layer = svg.parentElement;
    const cells = [...svg.querySelectorAll('.tt-unroll-cell')];
    const marks = [...svg.querySelectorAll('.tt-unroll-mark')];
    const hits = [...svg.querySelectorAll('.tt-unroll-hit')];
    const spindle = svg.querySelector('.tt-unroll-spindle');
    const needle = svg.querySelector('.tt-unroll-needle');
    const ball = svg.querySelector('.tt-unroll-ball');
    let frame = 0;
    let start = 0;
    let open = null;
    let lastK = null;

    const tick = (now) => {
      if (!start) start = now;
      const phase = ((now - start) % CYCLE_MS) / CYCLE_MS;
      const state = unrollState(phase);
      if (state.open !== open) {
        open = state.open;
        svg.classList.toggle('is-open', open);
        layer?.classList.toggle('is-unrolled', open);
      }
      if (state.k !== lastK) {
        lastK = state.k;
        cells.forEach((cell, i) => cell.setAttribute('d', cellPath(i, state.k)));
        marks.forEach((mark, i) => {
          const [x, y] = unrollPoint(cellMiddle(i), MARK_T, state.k);
          mark.setAttribute('transform', `translate(${fmt(x)} ${fmt(y)})`);
        });
        const [sx, sy] = unrollPoint(0, 0, state.k);
        spindle.setAttribute('transform', `translate(${fmt(sx)} ${fmt(sy)})`);
      }
      hits.forEach((hit) => {
        const i = Number(hit.dataset.cell);
        const [x, y] = unrollPoint(cellMiddle(i), MARK_T, state.k);
        const glow = hitGlow(phase, i, CYCLE_MS);
        hit.setAttribute('transform', `translate(${fmt(x)} ${fmt(y)}) scale(${fmt(1 + glow * 0.8)})`);
        hit.setAttribute('opacity', fmt(glow));
      });
      if (state.needle === null) {
        needle.setAttribute('opacity', '0');
      } else {
        const [x, y] = needleTip(state.needle);
        needle.setAttribute('x2', fmt(x));
        needle.setAttribute('y2', fmt(y));
        needle.setAttribute('opacity', '1');
      }
      if (state.ball === null) {
        ball.setAttribute('opacity', '0');
      } else {
        const [x, y] = unrollPoint(state.ball, MARK_T, 0);
        ball.setAttribute('transform', `translate(${fmt(x)} ${fmt(y)})`);
        ball.setAttribute('opacity', '1');
      }
      frame = requestAnimationFrame(tick);
    };
    frame = requestAnimationFrame(tick);
    return () => {
      cancelAnimationFrame(frame);
      svg.classList.remove('is-open');
      layer?.classList.remove('is-unrolled');
      needle.setAttribute('opacity', '0');
      ball.setAttribute('opacity', '0');
      hits.forEach((hit) => hit.setAttribute('opacity', '0'));
    };
  }, [playing]);

  const [cx, cy] = UNROLL_CENTER;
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
        {CELL_IDS.map((i) => (
          <circle
            key={i}
            className={BEATS[i] ? 'tt-unroll-mark is-beat' : 'tt-unroll-mark'}
            r={BEATS[i] ? 2.4 : 1.2}
          />
        ))}
        <circle
          className="tt-unroll-spindle"
          r="3"
        />
      </g>
      <line
        className="tt-unroll-needle"
        x1={cx}
        y1={cy}
        x2={cx}
        y2={cy}
        opacity="0"
      />
      {CELL_IDS.filter((i) => BEATS[i]).map((i) => (
        <circle
          key={i}
          className="tt-unroll-hit"
          data-cell={i}
          r="2.6"
          opacity="0"
        />
      ))}
      <circle
        className="tt-unroll-ball"
        r="3.4"
        opacity="0"
      />
    </svg>
  );
}

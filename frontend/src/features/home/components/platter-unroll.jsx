import { useEffect, useRef } from 'react';
import { MATCHING_SAMPLE as SAMPLE } from '../matching-sample.js';
import { barMs, beatX } from '../matching-charts.js';
import {
  CELLS,
  axisStripPath,
  ballAt,
  ballHitAt,
  cellPath,
  chartLayout,
  glowAfter,
  nextUnroll,
  notePoint,
  stripPoint,
  unrollAt,
  unrollTimeline,
  wavePoint,
  waveStripPath,
} from '../platter-unroll.js';

// 리듬 장면에 들어오면: 플래터 위에 리듬 그래프(1칸마다 출렁이는 원형 물결, 박 동그라미)가 나타나고 공이 한 바퀴 돌며 박을 짚음
// → 플래터가 그래프를 얹은 채 16칸 띠로 풀리고 → 띠가 커지며 물결이 4칸마다 한 번(기본 박)으로 바뀜.
// 장면에 있는 동안 공은 한 마디(샘플 곡 BPM 98)마다 물결을 타고 지나감. 떠나면 그래프를 얹은 채 다시 원으로 감김 (platter-unroll.js)
const BAR_MS = barMs(SAMPLE.bpm);
const TIMELINE = unrollTimeline(BAR_MS);
const BEATS = SAMPLE.beats.map((b) => b === 1);
const CELL_IDS = Array.from({ length: CELLS }, (_, i) => i);
const BEAT_IDS = CELL_IDS.filter((i) => BEATS[i]);
// 4칸마다 오는 기본 박 칸(1, 5, 9, 13칸)
const BASE_IDS = [0, 4, 8, 12];
const CHART = chartLayout();

function prefersReducedMotion() {
  return window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
}

const fmt = (v) => Math.round(v * 10) / 10;

// 리듬 장면의 플래터 그래프 (NSU-188). 플래터 그림 위에 겹쳐 그리고, 보이는 동안 플래터 그림을 숨깁니다.
// 모양이 바뀌는 칸·물결(path d)과 점 자리는 requestAnimationFrame으로 바꿉니다. playing: 리듬 장면에 들어와 있는지.
// 움직임 줄이기면 들어올 때 펼쳐진 그래프를 바로 보여 주고, 나갈 때 바로 원래 플래터로 돌아갑니다(공 없음).
export default function PlatterUnroll({ playing }) {
  const svgRef = useRef(null);
  // 나아간 정도(밀리초). 장면을 오가도 이어지도록 ref에 둠
  const progress = useRef(0);

  useEffect(() => {
    const svg = svgRef.current;
    if (!svg) return undefined;
    const layer = svg.parentElement;
    const cells = [...svg.querySelectorAll('.tt-unroll-cell')];
    const bands = [...svg.querySelectorAll('.tt-unroll-band')];
    const notes = [...svg.querySelectorAll('.tt-unroll-note')];
    const hits = [...svg.querySelectorAll('.tt-unroll-hit')];
    const wave = svg.querySelector('.tt-unroll-wave');
    const axis = svg.querySelector('.tt-unroll-axis');
    const numbers = svg.querySelector('.tt-unroll-numbers');
    const spindle = svg.querySelector('.tt-unroll-spindle');
    const ball = svg.querySelector('.tt-unroll-ball');
    let lastShape = '';
    let ballStart = null;

    const draw = (x, now, moving) => {
      const visible = playing || x > 0;
      svg.classList.toggle('is-open', visible);
      layer?.classList.toggle('is-unrolled', visible);
      const { k, z, numbers: shown } = unrollAt(x, TIMELINE);
      const shape = `${k} ${z}`;
      if (shape !== lastShape) {
        lastShape = shape;
        cells.forEach((cell, i) => cell.setAttribute('d', cellPath(i, k, z)));
        bands.forEach((band) => band.setAttribute('d', cellPath(Number(band.dataset.cell), k, z)));
        wave.setAttribute('d', waveStripPath(k, z));
        axis.setAttribute('d', axisStripPath(k, z));
        [...notes, ...hits].forEach((el) => {
          const [nx, ny] = notePoint(Number(el.dataset.cell) + 1, k, z);
          el.setAttribute('cx', fmt(nx));
          el.setAttribute('cy', fmt(ny));
        });
        const [sx, sy] = stripPoint(0, 0, k, z);
        spindle.setAttribute('transform', `translate(${fmt(sx)} ${fmt(sy)})`);
        numbers.setAttribute('opacity', fmt(shown));
      }
      // 공: 장면에 있는 동안 한 마디마다 물결을 타고 지나감
      const showBall = moving && playing;
      if (showBall && ballStart === null) ballStart = now;
      if (!showBall) ballStart = null;
      const ballMs = showBall ? (now - ballStart) % BAR_MS : null;
      if (ballMs === null) {
        ball.setAttribute('opacity', '0');
      } else {
        const [bx, by] = wavePoint(ballAt(ballMs, BAR_MS), k, z);
        ball.setAttribute('transform', `translate(${fmt(bx)} ${fmt(by)})`);
        ball.setAttribute('opacity', '1');
      }
      hits.forEach((hit) => {
        const glow = ballMs === null ? 0 : glowAfter(ballMs - ballHitAt(Number(hit.dataset.cell), BAR_MS));
        hit.setAttribute('opacity', fmt(glow));
      });
    };

    // 움직임 줄이기: 들어오면 펼쳐진 그래프를 바로, 나가면 바로 원래 플래터로 (공 없음)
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

  const { left, right, numberY } = CHART;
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
        {BASE_IDS.map((i) => (
          <path
            key={i}
            className="tt-unroll-band"
            data-cell={i}
            d={cellPath(i, 1)}
          />
        ))}
        <path
          className="tt-unroll-axis"
          d={axisStripPath(1, 0)}
        />
        <path
          className="tt-unroll-wave"
          d={waveStripPath(1, 0)}
        />
        {BEAT_IDS.map((i) => {
          const [nx, ny] = notePoint(i + 1, 1, 0);
          return (
            <circle
              key={i}
              className="tt-unroll-note"
              data-cell={i}
              cx={fmt(nx)}
              cy={fmt(ny)}
              r={i % 4 === 0 ? 4.2 : 3}
            />
          );
        })}
        {BEAT_IDS.map((i) => {
          const [nx, ny] = notePoint(i + 1, 1, 0);
          return (
            <circle
              key={`hit-${i}`}
              className="tt-unroll-hit"
              data-cell={i}
              cx={fmt(nx)}
              cy={fmt(ny)}
              r={i % 4 === 0 ? 4.2 : 3}
              opacity="0"
            />
          );
        })}
        <circle
          className="tt-unroll-spindle"
          r="3"
        />
        {/* 칸 번호: 띠가 다 커졌을 때만 */}
        <g
          className="tt-unroll-numbers"
          opacity="0"
        >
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
        <circle
          className="tt-unroll-ball"
          r="4.2"
          opacity="0"
        />
      </g>
    </svg>
  );
}

import { useEffect, useRef } from 'react';
import { MATCHING_SAMPLE as SAMPLE } from '../matching-sample.js';
import {
  CONDITION_ANGLE,
  SONG_OFFSETS,
  barMs,
  beatCells,
  beatX,
  polar,
  polyline,
  scaleY,
  waveY,
  wavePath,
} from '../matching-charts.js';
import { buildSongResults } from '../../matching/song-results.js';

// 홈 03 구간(NSU-188) '왜?' 상자의 그래프 세 개. 색은 track-matching.css의 .mc-* 클래스가 정합니다
// (파랑 = 곡·음악 유사도, 핫핑크 = 고른 조건·BPM, DESIGN.md 10.3 홈 예외). 글자는 모두 12px 이상.

// 상위 10곡 (추천 결과 체험 데이터와 같은 값)
const TOP10 = buildSongResults(new Date(0)).items.slice(0, 10);

// 사용자가 '동작 줄이기'를 켜 두었는지 확인
function prefersReducedMotion() {
  return window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
}

// ── 음악 유사도: 고른 조건과 곡을 숫자 묶음으로 바꿔 방향을 비교 (평면에 줄여 그린 예시) ──
const ORIGIN = [176, 236];
const RADIUS = 196;
// 숫자 묶음 칸 7개 (가운데는 …)
const CELLS = [0, 1, 2, 3, 4, 5, 6];

function Cells({ x, y, kind }) {
  return CELLS.map((k) =>
    k === 3 ? (
      <text
        key={k}
        x={x + k * 12 + 6}
        y={y + 12}
        textAnchor="middle"
        className={`mc-${kind}-text`}
      >
        …
      </text>
    ) : (
      <rect
        key={k}
        x={x + k * 12}
        y={y}
        width="12"
        height="16"
        className={`mc-cell mc-${kind}-cell is-${k % 3}`}
      />
    ),
  );
}

// 곡 소리 모양 (그림용, 정해진 모양)
function soundPath(left, right, axis) {
  const points = [];
  for (let i = 0; i <= 180; i += 1) {
    const x = left + ((right - left) * i) / 180;
    const env = 0.5 + 0.5 * Math.abs(Math.sin((i / 180) * Math.PI * 3.2));
    const a = (0.25 + 0.75 * Math.abs(Math.sin(i * 1.7) * Math.cos(i * 0.31))) * 14 * env;
    points.push([Math.round(x * 10) / 10, Math.round((i % 2 ? axis + a : axis - a) * 10) / 10]);
  }
  return polyline(points);
}

export function SimilarityChart() {
  const [ox, oy] = ORIGIN;
  const kinds = SAMPLE.event.filter(([label]) => label !== '설명').map(([, value]) => value);
  const conditionEnd = polar(ORIGIN, CONDITION_ANGLE, RADIUS);
  const top = polar(ORIGIN, CONDITION_ANGLE + SONG_OFFSETS[0], RADIUS);
  const arcFrom = polar(ORIGIN, CONDITION_ANGLE, 58);
  const arcTo = polar(ORIGIN, CONDITION_ANGLE + SONG_OFFSETS[0], 58);
  const theta = polar(ORIGIN, CONDITION_ANGLE + SONG_OFFSETS[0] / 2, 70);
  const guideFrom = polar(ORIGIN, 8, RADIUS);
  const guideTo = polar(ORIGIN, 88, RADIUS);
  const label = polar(ORIGIN, CONDITION_ANGLE + SONG_OFFSETS[0] + 9, RADIUS * 0.62);
  const grid = [];
  for (let x = ox; x < 452; x += 28) for (let y = 24; y <= oy; y += 28) grid.push([x, y]);
  // 화살촉
  const rad = (CONDITION_ANGLE * Math.PI) / 180;
  const [ex, ey] = conditionEnd;
  const bx = ex - 10 * Math.cos(rad);
  const by = ey + 10 * Math.sin(rad);
  const head = `${ex},${ey} ${bx + 5 * Math.sin(rad)},${by + 5 * Math.cos(rad)} ${bx - 5 * Math.sin(rad)},${by - 5 * Math.cos(rad)}`;

  return (
    <svg
      className="mc-chart"
      viewBox="0 0 460 396"
      role="img"
      aria-label={`고른 조건과 1위 곡 ${SAMPLE.song.title}을 숫자 묶음으로 바꿔 방향을 비교한 그림. 방향이 가까울수록 음악 유사도가 높아요.`}
    >
      {grid.map(([x, y]) => (
        <rect
          key={`${x}-${y}`}
          x={x - 1.5}
          y={y - 1.5}
          width="3"
          height="3"
          className="mc-grid"
        />
      ))}
      <path
        d={`M${ox} ${oy}H452M${ox} ${oy}V18`}
        className="mc-axis"
      />
      <path
        d={`M${guideFrom[0]} ${guideFrom[1]} A${RADIUS} ${RADIUS} 0 0 0 ${guideTo[0]} ${guideTo[1]}`}
        className="mc-guide"
      />
      {SONG_OFFSETS.slice(1).map((offset, i) => {
        const [x, y] = polar(ORIGIN, CONDITION_ANGLE + offset, RADIUS);
        const [lx, ly] = polar(ORIGIN, CONDITION_ANGLE + offset, RADIUS + 14);
        const item = TOP10[i + 1];
        return (
          <g key={offset}>
            <rect
              x={x - 4}
              y={y - 4}
              width="8"
              height="8"
              className="mc-song-other"
            >
              <title>{`${item.rank}위 ${item.music.title} 음악 유사도 ${item.musicSimilarity}`}</title>
            </rect>
            <text
              x={lx}
              y={ly + 4}
              textAnchor="middle"
              className="mc-muted"
            >
              {item.rank}
            </text>
          </g>
        );
      })}
      <path
        d={`M${ox} ${oy}L${ex} ${ey}`}
        className="mc-condition-line"
      />
      <polygon
        points={head}
        className="mc-condition-fill"
      />
      <text
        x={ex + 8}
        y={ey + 20}
        className="mc-condition-text is-bold"
      >
        고른 조건
      </text>
      <path
        d={`M${ox} ${oy}L${top[0]} ${top[1]}`}
        className="mc-song-line"
      />
      <rect
        x={top[0] - 6}
        y={top[1] - 6}
        width="12"
        height="12"
        className="mc-song-top"
      />
      <text
        x={label[0]}
        y={label[1]}
        textAnchor="end"
        className="mc-song-text is-bold"
      >
        1위
      </text>
      <text
        x={label[0]}
        y={label[1] + 16}
        textAnchor="end"
        className="mc-ink is-bold"
      >
        {SAMPLE.song.title} {SAMPLE.similarity}
      </text>
      <path
        d={`M${arcFrom[0]} ${arcFrom[1]} A58 58 0 0 0 ${arcTo[0]} ${arcTo[1]}`}
        className="mc-arc"
      />
      <text
        x={theta[0]}
        y={theta[1] + 4}
        textAnchor="middle"
        className="mc-ink is-bold is-13"
      >
        θ
      </text>
      <text
        x="448"
        y="34"
        textAnchor="end"
        className="mc-ink is-bold"
      >
        θ가 작을수록
      </text>
      <text
        x="448"
        y="50"
        textAnchor="end"
        className="mc-ink is-bold"
      >
        음악 유사도가 높아요
      </text>
      <circle
        cx={ox}
        cy={oy}
        r="3"
        className="mc-dot"
      />

      {/* 왼쪽: 고른 조건 → 영어 문구 → 숫자 묶음 */}
      <text
        x="14"
        y="140"
        textAnchor="middle"
        transform="rotate(-90 14 140)"
        className="mc-ink is-bold"
      >
        &lt; 고른 조건 &gt;
      </text>
      {kinds.map((kind, i) => (
        <g key={kind}>
          <rect
            x="28"
            y={60 + i * 34}
            width="110"
            height="26"
            className="mc-chip"
          />
          <text
            x="83"
            y={77 + i * 34}
            textAnchor="middle"
            className="mc-ink"
          >
            {kind}
          </text>
        </g>
      ))}
      <path
        d="M83 122V134"
        className="mc-axis"
      />
      <path
        d="M83 138l-4 -6h8z"
        className="mc-axis-fill"
      />
      <rect
        x="28"
        y="142"
        width="110"
        height="40"
        className="mc-phrase"
      />
      <text
        x="83"
        y="159"
        textAnchor="middle"
        className="mc-condition-text is-bold"
      >
        영어 문구로
      </text>
      <text
        x="83"
        y="175"
        textAnchor="middle"
        className="mc-condition-text is-bold"
      >
        바꿔요
      </text>
      <path
        d="M83 186V200"
        className="mc-axis"
      />
      <path
        d="M83 204l-4 -6h8z"
        className="mc-axis-fill"
      />
      <Cells
        x={40}
        y={210}
        kind="condition"
      />
      <path
        d={`M126 218H${ox - 8}`}
        className="mc-condition-dash"
      />

      {/* 아래: 1위 곡의 1분 하이라이트 → 숫자 묶음 */}
      <path
        d={soundPath(ox, 452, 318)}
        className="mc-sound"
      />
      {Array.from({ length: 11 }, (_, k) => {
        const x = Math.round((ox + ((452 - ox) * (k + 1)) / 12) * 10) / 10;
        return (
          <path
            key={x}
            d={`M${x} 298V338`}
            className="mc-frame"
          />
        );
      })}
      <text
        x="314"
        y="356"
        textAnchor="middle"
        className="mc-ink is-bold"
      >
        &lt; 1위 곡의 1분 하이라이트 &gt;
      </text>
      <path
        d="M314 294V282"
        className="mc-axis"
      />
      <path
        d="M314 277l-4 6h8z"
        className="mc-axis-fill"
      />
      <Cells
        x={272}
        y={258}
        kind="song"
      />
      <path
        d={`M314 256L${top[0]} ${top[1] + 8}`}
        className="mc-song-dash"
      />

      {/* 범례 */}
      <rect
        x="0.5"
        y="368.5"
        width="459"
        height="26"
        className="mc-chip"
      />
      {[12, 24, 48].map((x) => (
        <rect
          key={x}
          x={x}
          y="374"
          width="12"
          height="14"
          className="mc-legend-cell"
        />
      ))}
      <text
        x="42"
        y="386"
        textAnchor="middle"
        className="mc-ink"
      >
        …
      </text>
      <text
        x="66"
        y="386"
        className="mc-ink"
      >
        = 조건이나 곡 하나를 요약한 숫자 묶음 (CLAP이 만들어요)
      </text>
    </svg>
  );
}

// ── 리듬: 한 마디 16칸 물결과 박. 공이 곡의 빠르기(BPM)로 물결을 타고 지나감 ──
const R_LEFT = 28;
const R_RIGHT = 420;
const R_AXIS = 150;
const R_AMP = 52;
// 박이 있는 칸 번호 (홈 예시 곡)
const NOTE_CELLS = beatCells(SAMPLE.beats);

// active: 이 장면이 화면에 보이는지 (보일 때만 공이 움직임)
export function RhythmChart({ active }) {
  const ballRef = useRef(null);
  const noteRefs = useRef([]);
  const cells = NOTE_CELLS;

  useEffect(() => {
    const ball = ballRef.current;
    if (!ball) return undefined;
    // 공 자리: 1칸 꼭대기에서 시작
    const place = (p) => {
      ball.setAttribute('transform', `translate(${beatX(p, R_LEFT, R_RIGHT)} ${waveY(p, R_AXIS, R_AMP)})`);
    };
    place(1);
    if (!active || prefersReducedMotion()) return undefined;
    const bar = barMs(SAMPLE.bpm);
    let frame = 0;
    let start = 0;
    let last = 0.5;
    const tick = (now) => {
      if (!start) start = now;
      const p = 0.5 + 16 * (((now - start) % bar) / bar);
      place(p);
      // 지나간 박은 잠깐 빛남
      NOTE_CELLS.forEach((cell, i) => {
        const passed = last <= cell && p >= cell;
        if (passed) {
          const note = noteRefs.current[i];
          note?.classList.add('is-hit');
          setTimeout(() => note?.classList.remove('is-hit'), 180);
        }
      });
      last = p;
      frame = requestAnimationFrame(tick);
    };
    frame = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(frame);
  }, [active]);

  return (
    <svg
      className="mc-chart"
      viewBox="0 0 440 276"
      role="img"
      aria-label={`한 마디 16칸 중 이 곡에서 박이 나오는 칸 ${cells.length}곳: ${cells.join(', ')}번째 칸`}
    >
      <rect
        x="0"
        y="0"
        width="440"
        height="276"
        rx="12"
        className="mc-panel"
      />
      {[1, 5, 9, 13].map((p) => (
        <rect
          key={p}
          x={beatX(p, R_LEFT, R_RIGHT) - 12}
          y="64"
          width="24"
          height="140"
          className="mc-band"
        />
      ))}
      <path
        d={`M${R_LEFT - 6} ${R_AXIS}H${R_RIGHT + 6}`}
        className="mc-axis"
      />
      {Array.from({ length: 16 }, (_, i) => i + 1).map((p) => (
        <g key={p}>
          <path
            d={`M${beatX(p, R_LEFT, R_RIGHT)} ${R_AXIS - 4}V${R_AXIS + 4}`}
            className="mc-axis"
          />
          <text
            x={beatX(p, R_LEFT, R_RIGHT)}
            y={R_AXIS + R_AMP + 20}
            textAnchor="middle"
            className="mc-muted"
          >
            {p}
          </text>
        </g>
      ))}
      <text
        x={(R_LEFT + R_RIGHT) / 2}
        y={R_AXIS + R_AMP + 38}
        textAnchor="middle"
        className="mc-ink is-bold"
      >
        한 마디 16칸
      </text>
      <path
        d={wavePath(R_LEFT, R_RIGHT, R_AXIS, R_AMP)}
        className="mc-wave"
      />
      {cells.map((p, i) => {
        const down = (p - 1) % 4 === 0;
        return (
          <circle
            key={p}
            ref={(el) => {
              noteRefs.current[i] = el;
            }}
            cx={beatX(p, R_LEFT, R_RIGHT)}
            cy={R_AXIS}
            r={down ? 7 : 5}
            className="mc-note"
          />
        );
      })}
      <circle
        ref={ballRef}
        r="7"
        className="mc-ball"
      />
      <text
        x="14"
        y="26"
        className="mc-ink is-bold is-14"
      >
        박 {cells.length}번
      </text>
      <text
        x="14"
        y="44"
        className="mc-muted"
      >
        16칸 중
      </text>
      <text
        x="426"
        y="26"
        textAnchor="end"
        className="mc-ink is-bold is-14"
      >
        BPM {SAMPLE.bpm}
      </text>
      <text
        x="426"
        y="44"
        textAnchor="end"
        className="mc-muted"
      >
        한 마디 약 {(barMs(SAMPLE.bpm) / 1000).toFixed(1)}초
      </text>
      <circle
        cx="20"
        cy="258"
        r="5"
        className="mc-note"
      />
      <text
        x="32"
        y="262"
        className="mc-ink"
      >
        이 곡에서 박이 나오는 칸
      </text>
      <path
        d="M232 258h22"
        className="mc-wave"
      />
      <text
        x="260"
        y="262"
        className="mc-ink"
      >
        꼭대기 = 4칸마다 오는 기본 박
      </text>
    </svg>
  );
}

// ── 템포: 순위별 음악 유사도(파랑)와 BPM(핫핑크) 두 선 ──
const T_LEFT = 52;
const T_RIGHT = 388;
const T_TOP = 92;
const T_BOTTOM = 236;
const tx = (rank) => Math.round((T_LEFT + ((T_RIGHT - T_LEFT) * (rank - 1)) / 9) * 10) / 10;
const sy = (v) => scaleY(v, 60, 90, T_TOP, T_BOTTOM);
const by = (v) => scaleY(v, 80, 170, T_TOP, T_BOTTOM);

export function TempoChart() {
  const wanted = SAMPLE.wantedTempo;
  const simPoints = TOP10.map((item) => [tx(item.rank), sy(item.musicSimilarity)]);
  const bpmPoints = TOP10.map((item) => [tx(item.rank), by(item.music.bpm)]);
  return (
    <svg
      className="mc-chart"
      viewBox="0 0 440 300"
      role="img"
      aria-label={`상위 10곡의 음악 유사도와 BPM. 음악 유사도는 순위대로 ${TOP10[0].musicSimilarity}에서 ${TOP10[9].musicSimilarity}로 내려가고, BPM은 ${Math.min(...TOP10.map((i) => i.music.bpm))}~${Math.max(...TOP10.map((i) => i.music.bpm))} 사이를 오가요.`}
    >
      <rect
        x="0"
        y="0"
        width="440"
        height="300"
        rx="12"
        className="mc-panel"
      />
      <text
        x="16"
        y="26"
        className="mc-ink is-bold is-14"
      >
        순위가 내려가면 유사도는 줄고, BPM은 따로 움직여요
      </text>
      <text
        x="16"
        y="44"
        className="mc-muted"
      >
        상위 10곡의 음악 유사도와 BPM (예시 데이터)
      </text>
      <path
        d="M16 64h18"
        className="mc-sim-line"
      />
      <text
        x="40"
        y="68"
        className="mc-ink"
      >
        음악 유사도 (왼쪽 축)
      </text>
      <path
        d="M190 64h18"
        className="mc-bpm-line"
      />
      <text
        x="214"
        y="68"
        className="mc-bpm-text"
      >
        BPM (오른쪽 축)
      </text>
      <rect
        x={T_LEFT}
        y={by(wanted.to)}
        width={T_RIGHT - T_LEFT}
        height={by(wanted.from) - by(wanted.to)}
        className="mc-bpm-band"
      />
      <text
        x={T_RIGHT - 6}
        y={by(wanted.to) + 15}
        textAnchor="end"
        className="mc-bpm-text is-bold"
      >
        고른 템포 {wanted.from}~{wanted.to}
      </text>
      {[60, 70, 80, 90].map((v) => (
        <g key={v}>
          <path
            d={`M${T_LEFT} ${sy(v)}H${T_RIGHT}`}
            className="mc-gridline"
          />
          <text
            x={T_LEFT - 8}
            y={sy(v) + 4}
            textAnchor="end"
            className="mc-muted"
          >
            {v}
          </text>
        </g>
      ))}
      {[80, 110, 140, 170].map((v) => (
        <text
          key={v}
          x={T_RIGHT + 8}
          y={by(v) + 4}
          className="mc-bpm-text"
        >
          {v}
        </text>
      ))}
      {TOP10.map((item) => (
        <text
          key={item.rank}
          x={tx(item.rank)}
          y={T_BOTTOM + 18}
          textAnchor="middle"
          className="mc-muted"
        >
          {item.rank}
        </text>
      ))}
      <text
        x={(T_LEFT + T_RIGHT) / 2}
        y={T_BOTTOM + 38}
        textAnchor="middle"
        className="mc-ink is-bold"
      >
        순위
      </text>
      <path
        d={polyline(bpmPoints)}
        pathLength="1"
        className="mc-bpm-line mc-draw"
      />
      <path
        d={polyline(simPoints)}
        pathLength="1"
        className="mc-sim-line mc-draw"
      />
      {TOP10.map((item, i) => (
        <g key={item.rank}>
          <circle
            cx={bpmPoints[i][0]}
            cy={bpmPoints[i][1]}
            r={i === 0 ? 5 : 3}
            className="mc-bpm-dot"
          >
            <title>{`${item.rank}위 ${item.music.title} BPM ${item.music.bpm}`}</title>
          </circle>
          <circle
            cx={simPoints[i][0]}
            cy={simPoints[i][1]}
            r={i === 0 ? 5 : 3}
            className="mc-sim-dot"
          >
            <title>{`${item.rank}위 ${item.music.title} 음악 유사도 ${item.musicSimilarity}`}</title>
          </circle>
        </g>
      ))}
      <text
        x={simPoints[0][0] + 10}
        y={simPoints[0][1] - 8}
        className="mc-sim-text is-bold"
      >
        1위 {TOP10[0].musicSimilarity}
      </text>
      <text
        x={bpmPoints[0][0] + 10}
        y={bpmPoints[0][1] + 16}
        className="mc-bpm-text is-bold"
      >
        1위 BPM {TOP10[0].music.bpm}
      </text>
    </svg>
  );
}

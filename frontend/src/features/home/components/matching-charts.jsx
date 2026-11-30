import { useEffect, useRef } from 'react';
import { MATCHING_SAMPLE as SAMPLE } from '../matching-sample.js';
import {
  CONDITION_ANGLE,
  NEEDLE_MS,
  NEEDLE_START,
  SONG_OFFSETS,
  needleAngle,
  polar,
  polyline,
  scaleY,
  wrapWords,
} from '../matching-charts.js';
import { buildSongResults } from '../../matching/song-results.js';

// 홈 03 구간(NSU-188) '왜?' 상자의 그래프 두 개(음악 유사도, 순위). 색은 track-matching.css의 .mc-* 클래스가 정합니다
// (파랑 = 곡·음악 유사도, 핫핑크 = 고른 조건·BPM, DESIGN.md 10.3 홈 예외). 글자는 모두 12px 이상.

// 상위 10곡 (추천 결과 체험 데이터와 같은 값)
const TOP10 = buildSongResults(new Date(0)).items.slice(0, 10);

// ── 음악 유사도: 영어 문구와 곡 소리가 CLAP의 글 인코더·소리 인코더를 거쳐 같은 공간의 화살표가 되고, 둘 사이 각도(θ)를 봄 ──
// (평면에 줄여 그린 예시. Figma '홈 03 음악 유사도 그림 시안')
const ORIGIN = [200, 340];
const RADIUS = 222;
const NEEDLE_END = CONDITION_ANGLE + SONG_OFFSETS[0];
const NEEDLE_DELAY_MS = 300;
const PHRASE_LINES = wrapWords(SAMPLE.keyphrase, 16, 3);

// 곡 1분 하이라이트 파형 (세로 막대)
function soundBars(left, right, axis) {
  let d = '';
  for (let i = 0; i <= 70; i += 1) {
    const x = Math.round((left + ((right - left) * i) / 70) * 10) / 10;
    const env = 0.5 + 0.5 * Math.abs(Math.sin((i / 70) * Math.PI * 3.2));
    const a = Math.round((0.25 + 0.75 * Math.abs(Math.sin(i * 1.7) * Math.cos(i * 0.31))) * 11 * env * 10) / 10;
    d += `M${x} ${axis - a}V${axis + a}`;
  }
  return d;
}

// 사용자가 '동작 줄이기'를 켜 두었는지 확인
function prefersReducedMotion() {
  return window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
}

// 1위 곡 화살표(바늘)가 각도 angle을 가리킬 때의 자리들
function needleParts(angle) {
  return {
    top: polar(ORIGIN, angle, RADIUS),
    label: polar(ORIGIN, angle + 9, RADIUS * 0.62),
    arcTo: polar(ORIGIN, angle, 62),
    theta: polar(ORIGIN, (CONDITION_ANGLE + angle) / 2, 78),
  };
}

// active: 음악 유사도 장면에 들어와 있는지. 들어올 때마다 1위 화살표가 계기판 바늘처럼 위에서 내려와 멈추고,
// 멈춘 뒤에 곡 이름과 음악 유사도가 나타남. 움직임 줄이기면 처음부터 멈춘 모습
export function SimilarityChart({ active = false }) {
  const svgRef = useRef(null);
  const [ox, oy] = ORIGIN;

  useEffect(() => {
    const svg = svgRef.current;
    if (!svg) return undefined;
    const line = svg.querySelector('.mc-song-line');
    const head = svg.querySelector('.mc-song-top');
    const rank = svg.querySelector('.mc-needle-rank');
    const value = svg.querySelector('.mc-needle-value');
    const arc = svg.querySelector('.mc-arc');
    const thetaText = svg.querySelector('.mc-needle-theta');
    const arcFrom = polar(ORIGIN, CONDITION_ANGLE, 62);
    const place = (angle) => {
      const { top, label, arcTo, theta } = needleParts(angle);
      line.setAttribute('d', `M${ox} ${oy}L${top[0]} ${top[1]}`);
      head.setAttribute('x', top[0] - 6);
      head.setAttribute('y', top[1] - 6);
      rank.setAttribute('x', label[0]);
      rank.setAttribute('y', label[1]);
      value.setAttribute('x', label[0]);
      value.setAttribute('y', label[1] + 16);
      arc.setAttribute('d', `M${arcFrom[0]} ${arcFrom[1]} A62 62 0 0 0 ${arcTo[0]} ${arcTo[1]}`);
      thetaText.setAttribute('x', theta[0]);
      thetaText.setAttribute('y', theta[1] + 4);
    };
    if (!active || prefersReducedMotion()) {
      place(NEEDLE_END);
      svg.classList.add('is-settled');
      return undefined;
    }
    svg.classList.remove('is-settled');
    place(NEEDLE_START);
    let frame = 0;
    let start = 0;
    const tick = (now) => {
      if (!start) start = now;
      const t = now - start - NEEDLE_DELAY_MS;
      place(needleAngle(t));
      if (t >= NEEDLE_MS) {
        svg.classList.add('is-settled');
        return;
      }
      frame = requestAnimationFrame(tick);
    };
    frame = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(frame);
  }, [active, ox, oy]);

  const kinds = SAMPLE.conditions.slice(0, 2).map(([, value]) => value);
  const conditionEnd = polar(ORIGIN, CONDITION_ANGLE, RADIUS);
  const { top, arcTo, theta, label } = needleParts(NEEDLE_END);
  const arcFrom = polar(ORIGIN, CONDITION_ANGLE, 62);
  const guideFrom = polar(ORIGIN, 4, RADIUS);
  const guideTo = polar(ORIGIN, 86, RADIUS);
  const grid = [];
  for (let x = ox; x < 440; x += 26) for (let y = 40; y <= oy; y += 26) grid.push([x, y]);
  // 화살촉
  const rad = (CONDITION_ANGLE * Math.PI) / 180;
  const [ex, ey] = conditionEnd;
  const bx = ex - 11 * Math.cos(rad);
  const by = ey + 11 * Math.sin(rad);
  const arrowHead = `${ex},${ey} ${bx + 5 * Math.sin(rad)},${by + 5 * Math.cos(rad)} ${bx - 5 * Math.sin(rad)},${by - 5 * Math.cos(rad)}`;
  const down = (x, y1, y2) => (
    <>
      <path
        d={`M${x} ${y1}V${y2 - 4}`}
        className="mc-axis"
      />
      <path
        d={`M${x} ${y2}l-4 -6h8z`}
        className="mc-axis-fill"
      />
    </>
  );

  return (
    <svg
      ref={svgRef}
      className="mc-chart is-settled"
      viewBox="0 0 460 420"
      role="img"
      aria-label={`고른 조건으로 만든 영어 문구와 1위 곡 ${SAMPLE.song.title}의 1분 하이라이트를 CLAP의 글 인코더와 소리 인코더가 같은 공간의 방향으로 바꿔 비교한 그림. 방향 사이 각도가 작을수록 음악 유사도가 높아요.`}
    >
      {/* 오른쪽: 같은 공간 */}
      <rect
        x="176"
        y="20"
        width="270"
        height="356"
        rx="14"
        className="mc-space"
      />
      {grid.map(([x, y]) => (
        <rect
          key={`${x}-${y}`}
          x={x - 1}
          y={y - 1}
          width="2"
          height="2"
          className="mc-grid"
        />
      ))}
      <path
        d={`M${ox} ${oy}H436M${ox} ${oy}V44`}
        className="mc-axis"
      />
      <path
        d={`M${guideFrom[0]} ${guideFrom[1]} A${RADIUS} ${RADIUS} 0 0 0 ${guideTo[0]} ${guideTo[1]}`}
        className="mc-guide"
      />
      {SONG_OFFSETS.slice(1).map((offset, i) => {
        const [x, y] = polar(ORIGIN, CONDITION_ANGLE + offset, RADIUS);
        const [lx, ly] = polar(ORIGIN, CONDITION_ANGLE + offset, RADIUS + 13);
        const item = TOP10[i + 1];
        return (
          <g key={offset}>
            <rect
              x={x - 3.5}
              y={y - 3.5}
              width="7"
              height="7"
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
        points={arrowHead}
        className="mc-condition-fill"
      />
      <text
        x={ex + 8}
        y={ey + 16}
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
        className="mc-song-text is-bold mc-needle-rank"
      >
        1위
      </text>
      <text
        x={label[0]}
        y={label[1] + 16}
        textAnchor="end"
        className="mc-ink is-bold mc-needle-value"
      >
        {SAMPLE.song.title} {SAMPLE.similarity}
      </text>
      <path
        d={`M${arcFrom[0]} ${arcFrom[1]} A62 62 0 0 0 ${arcTo[0]} ${arcTo[1]}`}
        className="mc-arc"
      />
      <text
        x={theta[0]}
        y={theta[1] + 4}
        textAnchor="middle"
        className="mc-ink is-bold is-13 mc-needle-theta"
      >
        θ
      </text>
      <circle
        cx={ox}
        cy={oy}
        r="3.5"
        className="mc-dot"
      />
      <text
        x="436"
        y="42"
        textAnchor="end"
        className="mc-ink is-bold"
      >
        θ가 작을수록
      </text>
      <text
        x="436"
        y="59"
        textAnchor="end"
        className="mc-ink is-bold"
      >
        음악 유사도가 높아요
      </text>
      <text
        x="436"
        y="366"
        textAnchor="end"
        className="mc-muted is-bold"
      >
        같은 공간
      </text>

      {/* 왼쪽 위: 고른 조건 → 영어 문구 → 글 인코더 */}
      <text
        x="16"
        y="30"
        className="mc-muted is-bold"
      >
        &lt; 고른 조건 &gt;
      </text>
      {kinds.map((kind, i) => (
        <g key={kind}>
          <rect
            x="16"
            y={38 + i * 30}
            width="140"
            height="26"
            rx="6"
            className="mc-chip"
          />
          <text
            x="86"
            y={55 + i * 30}
            textAnchor="middle"
            className="mc-ink"
          >
            {kind}
          </text>
        </g>
      ))}
      {down(86, 98, 113)}
      <rect
        x="16"
        y="116"
        width="140"
        height="56"
        rx="8"
        className="mc-phrase"
      />
      <g
        className="mc-icon is-condition"
        transform="translate(22 122) scale(0.6667)"
      >
        <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
        <path d="M14 2v6h6M8 13h8M8 17h6" />
      </g>
      <text
        lang="en"
        className="mc-condition-text is-phrase"
      >
        {PHRASE_LINES.map((text, i) => (
          <tspan
            key={text}
            x="42"
            y={132 + i * 15}
          >
            {text}
          </tspan>
        ))}
      </text>
      {down(86, 176, 191)}
      <rect
        x="26"
        y="188"
        width="120"
        height="146"
        rx="10"
        className="mc-clap-box"
      />
      <path
        d="M38 196H134L118 226H54Z"
        className="mc-encoder is-condition"
      />
      <text
        x="86"
        y="215"
        textAnchor="middle"
        className="mc-encoder-text is-condition"
      >
        글 인코더
      </text>
      <text
        x="86"
        y="266"
        textAnchor="middle"
        className="mc-ink is-bold is-13"
      >
        CLAP
      </text>
      <path
        d="M54 296H118L134 326H38Z"
        className="mc-encoder is-song"
      />
      <text
        x="86"
        y="315"
        textAnchor="middle"
        className="mc-encoder-text is-song"
      >
        소리 인코더
      </text>
      <path
        d={`M136 211C160 211 170 300 ${ox - 6} ${oy - 4}`}
        className="mc-condition-dash"
      />
      <path
        d={`M136 311C160 311 170 336 ${ox - 6} ${oy}`}
        className="mc-song-dash"
      />

      {/* 왼쪽 아래: 1위 곡의 1분 하이라이트 → 소리 인코더 */}
      <path
        d="M86 352V338"
        className="mc-axis"
      />
      <path
        d="M86 333l-4 6h8z"
        className="mc-axis-fill"
      />
      <g
        className="mc-icon is-song"
        transform="translate(2 364) scale(0.6667)"
      >
        <path d="M9 18V5l12-2v13" />
        <circle
          cx="6"
          cy="18"
          r="3"
        />
        <circle
          cx="18"
          cy="16"
          r="3"
        />
      </g>
      <path
        d={soundBars(24, 156, 372)}
        className="mc-sound"
      />
      <text
        x="86"
        y="404"
        textAnchor="middle"
        className="mc-ink is-bold"
      >
        &lt; 1위 곡의 1분 하이라이트 &gt;
      </text>
    </svg>
  );
}

// ── 순위: 순위별 음악 유사도. 후보 곡마다 같은 비교를 해서 높은 순서로 줄 세움 ──
const T_LEFT = 52;
const T_RIGHT = 400;
const T_TOP = 76;
const T_BOTTOM = 220;
const tx = (rank) => Math.round((T_LEFT + ((T_RIGHT - T_LEFT) * (rank - 1)) / 9) * 10) / 10;
const sy = (v) => scaleY(v, 60, 90, T_TOP, T_BOTTOM);

export function RankChart() {
  const points = TOP10.map((item) => [tx(item.rank), sy(item.musicSimilarity)]);
  return (
    <svg
      className="mc-chart"
      viewBox="0 0 440 276"
      role="img"
      aria-label={`상위 10곡의 음악 유사도. 1위 ${TOP10[0].musicSimilarity}에서 10위 ${TOP10[9].musicSimilarity}까지 순위가 내려갈수록 낮아요.`}
    >
      <rect
        x="0"
        y="0"
        width="440"
        height="276"
        rx="12"
        className="mc-panel"
      />
      <text
        x="16"
        y="26"
        className="mc-ink is-bold is-14"
      >
        음악 유사도가 높은 곡부터 1위
      </text>
      <text
        x="16"
        y="44"
        className="mc-muted"
      >
        상위 10곡의 음악 유사도 (예시 데이터)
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
        d={polyline(points)}
        pathLength="1"
        className="mc-sim-line mc-draw"
      />
      {TOP10.map((item, i) => (
        <circle
          key={item.rank}
          cx={points[i][0]}
          cy={points[i][1]}
          r={i === 0 ? 5 : 3}
          className="mc-sim-dot"
        >
          <title>{`${item.rank}위 ${item.music.title} 음악 유사도 ${item.musicSimilarity}`}</title>
        </circle>
      ))}
      <text
        x={points[0][0] + 10}
        y={points[0][1] - 8}
        className="mc-sim-text is-bold"
      >
        1위 {TOP10[0].musicSimilarity}
      </text>
    </svg>
  );
}

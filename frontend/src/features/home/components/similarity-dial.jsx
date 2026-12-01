import { useRef } from 'react';
import { MATCHING_SAMPLE as SAMPLE } from '../matching-sample.js';
import { CONDITION_ANGLE, TOUR_MS, needleTour, polar, soundBars } from '../matching-charts.js';
import { buildSongResults } from '../../matching/song-results.js';
import {
  AUDIO_SIGN_Y,
  CHIP_H,
  DIAL_HUB_RADIUS,
  DIAL_NEEDLE_END,
  DIAL_RADIUS,
  DIAL_THETA_RADIUS,
  SIGN_H,
  SIGN_W,
  SIGN_X,
  TEXT_SIGN_Y,
  arrowHead,
  dialNeedle,
  keywordChips,
  rankTicks,
} from '../similarity-dial.js';
import { DIAL_CAMERA_MS, DIAL_CENTER, STAGE_HEIGHT, STAGE_WIDTH } from '../turntable-scenes.js';
import useNeedle from './use-needle.js';

// 홈 03 음악 유사도 장면의 계기판 그림 (NSU-188, Figma '홈 03 음악 유사도 그림 시안' 제안 2).
// 카메라가 선 유리 CD를 크게 키운 뒤, 그 CD를 '같은 공간'으로 삼아 고른 조건 화살표와 1위 곡 화살표를 겹쳐 그립니다.
// 왼쪽에는 화살표를 만드는 CLAP의 두 인코더를 네온 간판으로 그립니다. 무대(1440×900) 좌표, 카메라 밖에 고정.
// 그림 설명은 글 블록(track-matching.jsx)에 있어 이 그림은 화면 읽기에서 숨김 (.tt-view aria-hidden)
const [CX, CY] = DIAL_CENTER;
const CHIPS = keywordChips(SAMPLE.keywords);
const TICKS = rankTicks();
const CONDITION_END = polar(DIAL_CENTER, CONDITION_ANGLE, DIAL_RADIUS);
// 고른 조건 이름: 분홍 화살표 아래, 눈금 원 안쪽
const CONDITION_LABEL = polar(DIAL_CENTER, CONDITION_ANGLE - 6, DIAL_RADIUS - 70);
const ARC_FROM = polar(DIAL_CENTER, CONDITION_ANGLE, DIAL_THETA_RADIUS);
const GUIDE_FROM = polar(DIAL_CENTER, 4, DIAL_RADIUS);
const GUIDE_TO = polar(DIAL_CENTER, 86, DIAL_RADIUS);
// 그림이 나타나고(카메라가 거의 다 키운 2초 뒤) 조금 뒤, 바늘이 5위부터 2위까지 들렀다 1위에 멈춤
const NEEDLE_DELAY_MS = DIAL_CAMERA_MS - 300;
const NEEDLE_MOTION = { frame: needleTour, duration: TOUR_MS };
// 바늘이 들르는 1~5위 곡 (추천 결과 체험 데이터와 같은 값. 1위는 MATCHING_SAMPLE.song과 같음)
const TOP5 = buildSongResults(new Date(0)).items.slice(0, 5);
const SIGN_RIGHT = SIGN_X + SIGN_W / 2;
const HUB_TOP = [CX - 12, CY - DIAL_HUB_RADIUS - 2];
const HUB_LEFT = [CX - DIAL_HUB_RADIUS - 2, CY];
const WAVE_Y = 762;

// 바늘과 곡 이름, 값, θ 자리를 state({ angle, rank })에 맞춤 (useNeedle이 프레임마다 부름)
// 바늘이 어느 순위 자리에 멈춰 있으면 그 곡 이름과 음악 유사도를 보여 줌 (is-holding)
function placeNeedle(svg, { angle, rank }) {
  const { top, label, anchor, arcTo, arcSweep, theta } = dialNeedle(angle);
  svg.querySelector('.sd-song-line').setAttribute('d', `M${CX} ${CY}L${top[0]} ${top[1]}`);
  const head = svg.querySelector('.sd-song-top');
  head.setAttribute('x', top[0] - 11);
  head.setAttribute('y', top[1] - 11);
  const names = svg.querySelector('.sd-needle-value');
  names.setAttribute('transform', `translate(${label[0]} ${label[1]})`);
  names.setAttribute('text-anchor', anchor);
  if (rank && names.dataset.rank !== String(rank)) {
    const item = TOP5[rank - 1];
    names.dataset.rank = String(rank);
    names.querySelector('.sd-song-text').textContent = `${rank}위`;
    names.querySelector('.sd-ink').textContent = `${item.music.title} ${item.musicSimilarity}`;
  }
  svg.classList.toggle('is-holding', Boolean(rank));
  svg
    .querySelector('.sd-arc')
    .setAttribute(
      'd',
      `M${ARC_FROM[0]} ${ARC_FROM[1]} A${DIAL_THETA_RADIUS} ${DIAL_THETA_RADIUS} 0 0 ${arcSweep} ${arcTo[0]} ${arcTo[1]}`,
    );
  const thetaText = svg.querySelector('.sd-theta');
  thetaText.setAttribute('x', theta[0]);
  thetaText.setAttribute('y', theta[1] + 7);
}

// 네온 간판: 둥근 사각형과 손글씨 이름
function Sign({ y, kind, children }) {
  return (
    <g className={`sd-sign is-${kind}`}>
      <rect
        className="sd-sign-box"
        x={SIGN_X - SIGN_W / 2}
        y={y - SIGN_H / 2}
        width={SIGN_W}
        height={SIGN_H}
        rx="15"
      />
      <text
        className="sd-sign-text"
        x={SIGN_X}
        y={y}
        lang="en"
      >
        {children}
      </text>
    </g>
  );
}

export default function SimilarityDial({ active = false }) {
  const svgRef = useRef(null);
  useNeedle(svgRef, active, NEEDLE_DELAY_MS, placeNeedle, NEEDLE_MOTION);
  const { top, label, anchor, arcTo, theta } = dialNeedle(DIAL_NEEDLE_END);

  return (
    <svg
      ref={svgRef}
      className="sd-dial is-settled"
      viewBox={`0 0 ${STAGE_WIDTH} ${STAGE_HEIGHT}`}
      width={STAGE_WIDTH}
      height={STAGE_HEIGHT}
    >
      <defs>
        <linearGradient
          id="sd-scrim"
          x1="0"
          y1="0"
          x2="1"
          y2="0"
        >
          <stop
            offset="0"
            className="sd-scrim-stop is-full"
          />
          <stop
            offset="0.55"
            className="sd-scrim-stop is-mid"
          />
          <stop
            offset="1"
            className="sd-scrim-stop is-clear"
          />
        </linearGradient>
      </defs>
      {/* 왼쪽 글 블록이 CD 위에서도 읽히도록 무대 왼쪽을 배경색으로 흐림 */}
      <rect
        x="-400"
        y="0"
        width="960"
        height={STAGE_HEIGHT}
        fill="url(#sd-scrim)"
      />

      {/* CD 라벨 자리에 크게 비치는 CLAP */}
      <text
        className="sd-clap"
        x={CX}
        y={CY}
        lang="en"
      >
        CLAP
      </text>

      {/* 같은 공간: 1~10위 눈금 (1위 칸은 바늘이 멈추면 바늘 끝에 덮임) */}
      <path
        className="sd-guide"
        d={`M${GUIDE_FROM[0]} ${GUIDE_FROM[1]} A${DIAL_RADIUS} ${DIAL_RADIUS} 0 0 0 ${GUIDE_TO[0]} ${GUIDE_TO[1]}`}
      />
      {TICKS.map(({ rank, dot, label: at }) => (
        <g key={rank}>
          <rect
            className="sd-tick"
            x={dot[0] - 6}
            y={dot[1] - 6}
            width="12"
            height="12"
          />
          <text
            className="sd-muted sd-small"
            x={at[0]}
            y={at[1] + 5}
            textAnchor="middle"
          >
            {rank}
          </text>
        </g>
      ))}

      {/* 고른 조건 화살표 */}
      <path
        className="sd-condition-line"
        d={`M${CX} ${CY}L${CONDITION_END[0]} ${CONDITION_END[1]}`}
      />
      <polygon
        className="sd-condition-fill"
        points={arrowHead(CONDITION_END, [CONDITION_END[0] - CX, CONDITION_END[1] - CY], 10)}
      />
      <text
        className="sd-condition-text sd-label"
        x={CONDITION_LABEL[0]}
        y={CONDITION_LABEL[1]}
        textAnchor="middle"
      >
        고른 조건
      </text>

      {/* 1위 곡 화살표 (바늘). 자리는 useNeedle이 바꿈 */}
      <path
        className="sd-song-line"
        d={`M${CX} ${CY}L${top[0]} ${top[1]}`}
      />
      <rect
        className="sd-song-top"
        x={top[0] - 11}
        y={top[1] - 11}
        width="22"
        height="22"
      />
      <path
        className="sd-arc"
        d={`M${ARC_FROM[0]} ${ARC_FROM[1]} A${DIAL_THETA_RADIUS} ${DIAL_THETA_RADIUS} 0 0 0 ${arcTo[0]} ${arcTo[1]}`}
      />
      <text
        className="sd-theta"
        x={theta[0]}
        y={theta[1] + 7}
        textAnchor="middle"
      >
        θ
      </text>
      <g
        className="sd-needle-value"
        transform={`translate(${label[0]} ${label[1]})`}
        textAnchor={anchor}
        data-rank="1"
      >
        <text
          className="sd-song-text sd-label"
          y="-8"
        >
          1위
        </text>
        <text
          className="sd-ink sd-label"
          y="16"
        >
          {SAMPLE.song.title} {SAMPLE.similarity}
        </text>
      </g>

      {/* 가운데 축 */}
      <circle
        className="sd-hub"
        cx={CX}
        cy={CY}
        r={DIAL_HUB_RADIUS}
      />

      {/* 고른 키워드 → Text Encoder */}
      <text
        className="sd-muted sd-small"
        x={SIGN_X}
        y={CHIPS[0].y - 14}
        textAnchor="middle"
      >
        고른 키워드
      </text>
      {CHIPS.map(({ text, x, y, w }) => (
        <g key={text}>
          <rect
            className="sd-chip"
            x={x}
            y={y}
            width={w}
            height={CHIP_H}
            rx={CHIP_H / 2}
          />
          <text
            className="sd-chip-text"
            x={x + w / 2}
            y={y + CHIP_H / 2 + 5}
            textAnchor="middle"
          >
            {text}
          </text>
        </g>
      ))}
      <path
        className="sd-flow"
        d={`M${SIGN_X} ${CHIPS.at(-1).y + CHIP_H + 6}V${TEXT_SIGN_Y - SIGN_H / 2 - 10}`}
      />
      <polygon
        className="sd-flow-fill"
        points={arrowHead([SIGN_X, TEXT_SIGN_Y - SIGN_H / 2 - 4], [0, 1], 5)}
      />

      {/* 두 인코더에서 CD 가운데로 */}
      <path
        className="sd-condition-flow"
        d={`M${SIGN_RIGHT} ${TEXT_SIGN_Y}C${SIGN_RIGHT + 80} ${TEXT_SIGN_Y} ${HUB_TOP[0] + 2} ${CY - 160} ${HUB_TOP[0]} ${HUB_TOP[1] - 10}`}
      />
      <polygon
        className="sd-condition-fill"
        points={arrowHead(HUB_TOP, [0, 1], 7)}
      />
      <path
        className="sd-song-flow"
        d={`M${SIGN_RIGHT} ${AUDIO_SIGN_Y}C${SIGN_RIGHT + 45} ${AUDIO_SIGN_Y} ${HUB_LEFT[0] - 60} ${CY} ${HUB_LEFT[0] - 10} ${CY}`}
      />
      <polygon
        className="sd-song-fill"
        points={arrowHead(HUB_LEFT, [1, 0], 7)}
      />

      <Sign
        y={TEXT_SIGN_Y}
        kind="condition"
      >
        Text Encoder
      </Sign>
      <Sign
        y={AUDIO_SIGN_Y}
        kind="song"
      >
        Audio Encoder
      </Sign>

      {/* 1위 곡의 1분 하이라이트 → Audio Encoder */}
      <path
        className="sd-flow"
        d={`M${SIGN_X} ${WAVE_Y - 28}V${AUDIO_SIGN_Y + SIGN_H / 2 + 10}`}
      />
      <polygon
        className="sd-flow-fill"
        points={arrowHead([SIGN_X, AUDIO_SIGN_Y + SIGN_H / 2 + 4], [0, -1], 5)}
      />
      <path
        className="sd-sound"
        d={soundBars(SIGN_X - 90, SIGN_X + 90, WAVE_Y, 18)}
      />
      <text
        className="sd-ink sd-small is-bold"
        x={SIGN_X}
        y={WAVE_Y + 46}
        textAnchor="middle"
      >
        1위 곡의 1분 하이라이트
      </text>

      {/* 오른쪽 위 읽는 법, 오른쪽 아래 공간 이름 */}
      <text
        className="sd-ink sd-label"
        x="1400"
        y="92"
        textAnchor="end"
      >
        <tspan
          x="1400"
          dy="0"
        >
          θ가 작을수록
        </tspan>
        <tspan
          x="1400"
          dy="24"
        >
          음악 유사도가 높아요
        </tspan>
      </text>
      <text
        className="sd-muted sd-small is-bold"
        x="1400"
        y="800"
        textAnchor="end"
      >
        같은 공간
      </text>
    </svg>
  );
}

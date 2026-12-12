import { FLOOR_PLANE, floorGridPath } from '../turntable-scenes.js';

const GRID = floorGridPath();

// 홈 03 무대 바닥 (NSU-188). 위에서 내려오는 빛줄기, 바닥에 고인 빛, 빛이 닿는 곳에만 보이는 바닥 격자, 턴테이블 그림자
// 주 메뉴 스포트라이트와 같은 빛입니다 (DESIGN.md 10.3). 색은 track-matching.css의 .tt-floor 변수로 테마마다 바꿉니다.
// 카메라 층 안에 있어 카메라와 함께 움직이고, 스스로는 움직이지 않습니다.
// 좌표는 턴테이블 그림(500×700) 기준이고 그림 밖으로 넓게 그립니다. 무대에 하나만 있어 id를 고정합니다.
export default function TurntableFloor() {
  return (
    <svg
      className="tt-floor"
      viewBox="-700 -900 1900 2100"
      aria-hidden="true"
    >
      <defs>
        <linearGradient
          id="tt-floor-beam"
          x1="0"
          y1="0"
          x2="0"
          y2="1"
        >
          <stop
            offset="0"
            className="tt-floor-beam-top"
          />
          <stop
            offset="1"
            className="tt-floor-beam-end"
          />
        </linearGradient>
        <radialGradient id="tt-floor-pool">
          <stop
            offset="0"
            className="tt-floor-pool-in"
          />
          <stop
            offset="0.6"
            className="tt-floor-pool-mid"
          />
          <stop
            offset="1"
            className="tt-floor-pool-out"
          />
        </radialGradient>
        <radialGradient id="tt-floor-fade">
          <stop
            offset="0"
            stopColor="#ffffff"
          />
          <stop
            offset="0.55"
            stopColor="#ffffff"
            stopOpacity="0.8"
          />
          <stop
            offset="1"
            stopColor="#ffffff"
            stopOpacity="0"
          />
        </radialGradient>
        <mask
          id="tt-floor-mask"
          maskUnits="userSpaceOnUse"
          x="-300"
          y="-300"
          width="600"
          height="600"
        >
          <circle
            r="150"
            fill="url(#tt-floor-fade)"
          />
        </mask>
        <radialGradient id="tt-floor-shadow">
          <stop
            offset="0"
            className="tt-floor-shadow-in"
          />
          <stop
            offset="1"
            className="tt-floor-shadow-out"
          />
        </radialGradient>
      </defs>
      <path
        d="M190 -900L310 -900L550 560L-50 560Z"
        fill="url(#tt-floor-beam)"
      />
      <g transform={`matrix(${FLOOR_PLANE.join(' ')})`}>
        <circle
          r="170"
          fill="url(#tt-floor-pool)"
        />
        <path
          className="tt-floor-grid"
          d={GRID}
          mask="url(#tt-floor-mask)"
        />
        <ellipse
          rx="100"
          ry="85"
          fill="url(#tt-floor-shadow)"
        />
      </g>
    </svg>
  );
}

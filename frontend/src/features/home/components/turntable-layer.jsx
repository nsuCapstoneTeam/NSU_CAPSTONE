import armDark from '../../../assets/home-turntable/arm-dark.svg';
import armDarkOn from '../../../assets/home-turntable/arm-dark-on.svg';
import armLight from '../../../assets/home-turntable/arm-light.svg';
import armLightOn from '../../../assets/home-turntable/arm-light-on.svg';
import baseDark from '../../../assets/home-turntable/base-dark.svg';
import baseDarkOn from '../../../assets/home-turntable/base-dark-on.svg';
import baseLight from '../../../assets/home-turntable/base-light.svg';
import baseLightOn from '../../../assets/home-turntable/base-light-on.svg';
import plateDark from '../../../assets/home-turntable/plate-dark.svg';
import plateDarkOn from '../../../assets/home-turntable/plate-dark-on.svg';
import plateLight from '../../../assets/home-turntable/plate-light.svg';
import plateLightOn from '../../../assets/home-turntable/plate-light-on.svg';
import platterDark from '../../../assets/home-turntable/platter-dark.svg';
import platterDarkOn from '../../../assets/home-turntable/platter-dark-on.svg';
import platterLight from '../../../assets/home-turntable/platter-light.svg';
import platterLightOn from '../../../assets/home-turntable/platter-light-on.svg';
import recordDark from '../../../assets/home-turntable/record-dark.svg';
import recordDarkOn from '../../../assets/home-turntable/record-dark-on.svg';
import recordLight from '../../../assets/home-turntable/record-light.svg';
import recordLightOn from '../../../assets/home-turntable/record-light-on.svg';
import { CD_PLANE, CD_UPRIGHT_SCALE, CD_WAVE_INNER, PART_CENTERS, cdWaveBars } from '../turntable-scenes.js';

// 부품 그림 (Figma 턴테이블 생성기에서 부품마다 뽑은 SVG, 500×700). on = 강조색 그림
const ART = {
  base: { light: baseLight, lightOn: baseLightOn, dark: baseDark, darkOn: baseDarkOn },
  plate: { light: plateLight, lightOn: plateLightOn, dark: plateDark, darkOn: plateDarkOn },
  arm: { light: armLight, lightOn: armLightOn, dark: armDark, darkOn: armDarkOn },
  platter: { light: platterLight, lightOn: platterLightOn, dark: platterDark, darkOn: platterDarkOn },
  record: { light: recordLight, lightOn: recordLightOn, dark: recordDark, darkOn: recordDarkOn },
};

// 유리 CD 위 원형 파형. 유리 CD 장면에서 물결 4개가 2.4초마다 1/4바퀴씩 돌아감
// 막대 색은 CD 유리 무늬 색을 둥글게 돌아가며 섞음 (turntable-scenes.js waveColor, 색 값은 track-matching.css --wave-0~4)
// 유리 CD 장면에서 CD가 정면으로 서는 동안 파형 묶음이 한 바퀴 돌고(turn), 선 뒤에는 천천히 계속 돎(drift)
// 마지막 장면(다시 조립)에서는 레코드처럼 1분에 33⅓바퀴 돌아감(spin)
// 막대는 원판 좌표로 그리고 CD_PLANE으로 기울여 그림 위에 겹침. 움직임은 transform만 씀
const WAVE = cdWaveBars();
const WAVE_PEAKS = 4;
const WAVE_MS = 2400;
const SPIN_MS = 1800;
const DRIFT_MS = 12000;

function CdWave() {
  return (
    <svg
      className="tt-art tt-wave"
      viewBox="0 0 500 700"
      style={{ '--wave-ms': `${WAVE_MS}ms`, '--spin-ms': `${SPIN_MS}ms`, '--drift-ms': `${DRIFT_MS}ms` }}
    >
      <g transform={`matrix(${CD_PLANE.join(' ')})`}>
        <g className="tt-wave-turn">
          <g className="tt-wave-drift">
            <g className="tt-wave-spin">
              {WAVE.map(({ angle, length, color }, i) => (
                <g
                  key={angle}
                  transform={`rotate(${angle}) translate(${CD_WAVE_INNER} 0)`}
                >
                  <g className="tt-wave-thin">
                    <line
                      className="tt-wave-bar"
                      x2={length}
                      style={{
                        animationDelay: `${-Math.round((((i / WAVE.length) * WAVE_PEAKS) % 1) * WAVE_MS)}ms`,
                        stroke: `color-mix(in srgb, var(--wave-${color.from}) ${100 - color.mix}%, var(--wave-${color.to}))`,
                      }}
                    />
                  </g>
                </g>
              ))}
            </g>
          </g>
        </g>
      </g>
    </svg>
  );
}

// 턴테이블 부품 한 층 (NSU-188). 라이트·다크 그림과 강조 그림을 겹쳐 두고 CSS로 하나만 보여 줍니다.
// lift: 위로 띄우는 높이(px), on: 강조, dim: 흐리게, hidden: 숨김 (톤암은 세 자리 중 하나만 보임)
// upright: 정면으로 세움 (레코드판만. CD 가운데를 축으로 세로로 CD_UPRIGHT_SCALE배)
// still: 좁은 화면에서 글 블록 위에 작게 놓는 그림 (카메라 없음)
// dark: 테마와 상관없이 어두운 그림으로 (필수 조건 장면의 바닥판, NSU-271). children: 그림 위에 겹칠 것 (홀로그램)
// tint: 그림과 파형 사이에 겹칠 것 (추천 결과 장면의 장르 색 원판, NSU-272)
export default function TurntableLayer({
  part,
  lift = 0,
  on = false,
  dim = false,
  hidden = false,
  still = false,
  upright = false,
  dark = false,
  tint,
  className: extra,
  children,
}) {
  const art = ART[part];
  const className = [
    still ? 'tt-still' : 'tt-layer',
    on && 'is-on',
    dim && 'is-dim',
    hidden && 'is-hidden',
    dark && 'is-dark-art',
    extra,
  ]
    .filter(Boolean)
    .join(' ');
  return (
    <div
      className={className}
      data-part={part}
      style={
        still
          ? { '--part-x': `${PART_CENTERS[part][0]}px`, '--part-y': `${PART_CENTERS[part][1]}px` }
          : {
              '--lift': `${-lift}px`,
              '--stand': upright ? CD_UPRIGHT_SCALE : 1,
              transformOrigin: part === 'record' ? `${CD_PLANE[4]}px ${CD_PLANE[5]}px` : undefined,
            }
      }
      aria-hidden="true"
    >
      <img
        className="tt-art is-light"
        src={art.light}
        alt=""
        loading="lazy"
        decoding="async"
      />
      <img
        className="tt-art is-light is-accent"
        src={art.lightOn}
        alt=""
        loading="lazy"
        decoding="async"
      />
      <img
        className="tt-art is-dark"
        src={art.dark}
        alt=""
        loading="lazy"
        decoding="async"
      />
      <img
        className="tt-art is-dark is-accent"
        src={art.darkOn}
        alt=""
        loading="lazy"
        decoding="async"
      />
      {tint}
      {part === 'record' && <CdWave />}
      {children}
    </div>
  );
}

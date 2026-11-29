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
import { PART_CENTERS } from '../turntable-scenes.js';

// 부품 그림 (Figma 턴테이블 생성기에서 부품마다 뽑은 SVG, 500×700). on = 강조색 그림
const ART = {
  base: { light: baseLight, lightOn: baseLightOn, dark: baseDark, darkOn: baseDarkOn },
  plate: { light: plateLight, lightOn: plateLightOn, dark: plateDark, darkOn: plateDarkOn },
  arm: { light: armLight, lightOn: armLightOn, dark: armDark, darkOn: armDarkOn },
  platter: { light: platterLight, lightOn: platterLightOn, dark: platterDark, darkOn: platterDarkOn },
  record: { light: recordLight, lightOn: recordLightOn, dark: recordDark, darkOn: recordDarkOn },
};

// 턴테이블 부품 한 층 (NSU-188). 라이트·다크 그림과 강조 그림을 겹쳐 두고 CSS로 하나만 보여 줍니다.
// lift: 위로 띄우는 높이(px), on: 강조, dim: 흐리게, hidden: 숨김 (톤암은 세 자리 중 하나만 보임)
// still: 좁은 화면에서 글 블록 위에 작게 놓는 그림 (카메라 없음)
export default function TurntableLayer({ part, lift = 0, on = false, dim = false, hidden = false, still = false }) {
  const art = ART[part];
  const className = [
    still ? 'tt-still' : 'tt-layer',
    on && 'is-on',
    dim && 'is-dim',
    hidden && 'is-hidden',
  ]
    .filter(Boolean)
    .join(' ');
  return (
    <div
      className={className}
      style={
        still
          ? { '--part-x': `${PART_CENTERS[part][0]}px`, '--part-y': `${PART_CENTERS[part][1]}px` }
          : { '--lift': `${-lift}px` }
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
    </div>
  );
}

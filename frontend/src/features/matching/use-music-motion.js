import { useEffect, useSyncExternalStore } from 'react';
import { barScale, followLevel, rippleLag } from './music-motion.js';

// 듣는 카드의 몸통 음파를 재생에 맞춰 움직인다 (NSU-90. 서버 모드의 실제 음원은 재생 위치로 만든 박자 모양, NSU-269)
// - barsRef: 카드 몸통의 음파 막대들(자식 span, style --h에 막대 모양 높이)
// level(): 지금 들리는 소리 크기 0~1 (use-track-player.js). 매 프레임 transform만 바꾸고 React 상태는 건드리지 않는다
// 움직임 줄이기 설정이면 움직이지 않는다 (막대는 CSS에서 멈춘 모양으로 보인다). 듣는 중에 설정을 바꿔도 바로 따른다
const HISTORY = 32; // 바깥 막대가 늦게 따라오도록 기억해 두는 프레임 수
const GAIN = 2.6; // 박자 소리가 작아서 화면에서는 크게 보이게

// 움직임 줄이기 설정 (바뀌면 다시 그린다)
const REDUCED_MOTION = '(prefers-reduced-motion: reduce)';
function subscribeReducedMotion(onChange) {
  const query = window.matchMedia?.(REDUCED_MOTION);
  query?.addEventListener?.('change', onChange);
  return () => query?.removeEventListener?.('change', onChange);
}
const reducedMotionNow = () => Boolean(window.matchMedia?.(REDUCED_MOTION).matches);
const reducedMotionOnServer = () => false;

// 움직임 줄이기 설정 (설정을 바꾸면 다시 그린다). 유리 CD 둘레 막대도 같이 쓴다 (use-cd-motion.js, NSU-277)
export function useReducedMotion() {
  return useSyncExternalStore(subscribeReducedMotion, reducedMotionNow, reducedMotionOnServer);
}

export default function useMusicMotion({ playing, level, barsRef }) {
  const reduce = useReducedMotion();
  useEffect(() => {
    const bars = barsRef.current ? Array.from(barsRef.current.children) : [];
    const reset = () => {
      bars.forEach((el) => {
        el.style.transform = '';
      });
    };
    if (!playing || typeof level !== 'function' || reduce) {
      reset();
      return undefined;
    }
    const heights = bars.map((el) => Number.parseFloat(el.style.getPropertyValue('--h')) || 0.5);
    const lags = bars.map((_, i) => Math.min(HISTORY - 1, rippleLag(i, bars.length)));
    const history = new Float32Array(HISTORY);
    let head = 0;
    let shown = 0;
    let frame = 0;
    const draw = () => {
      shown = followLevel(shown, level() * GAIN, 0.9);
      head = (head + 1) % HISTORY;
      history[head] = shown;
      bars.forEach((el, i) => {
        const value = history[(head - lags[i] + HISTORY) % HISTORY];
        el.style.transform = `scaleY(${barScale(value, heights[i]).toFixed(3)})`;
      });
      frame = requestAnimationFrame(draw);
    };
    frame = requestAnimationFrame(draw);
    return () => {
      cancelAnimationFrame(frame);
      reset();
    };
  }, [playing, level, barsRef, reduce]);
}

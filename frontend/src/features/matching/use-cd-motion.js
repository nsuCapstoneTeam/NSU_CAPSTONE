import { useEffect } from 'react';
import { CD_BARS } from './glass-cd.js';
import { cdBarScale, followLevel, ringLag } from './music-motion.js';
import { useReducedMotion } from './use-music-motion.js';

// 결과 턴테이블에서 곡을 듣는 동안 유리 CD 둘레의 고른 색 막대를 소리에 맞춰 움직인다 (NSU-277)
// discRef: CD 그림의 막대 묶음(<g>). 고른 칸의 막대(.match-cd-bar.is-chosen)만 움직인다
// level(): 지금 들리는 소리 크기 0~1 (use-track-player.js). 매 프레임 transform만 바꾸고 React 상태는 건드리지 않는다
// 움직임 줄이기 설정이면 움직이지 않는다
const HISTORY = 32;
const GAIN = 2.6; // use-music-motion.js와 같은 배율

export default function useCdMotion({ playing, level, discRef }) {
  const reduce = useReducedMotion();
  useEffect(() => {
    const bars = discRef.current ? Array.from(discRef.current.querySelectorAll('.match-cd-bar.is-chosen')) : [];
    const reset = () => {
      bars.forEach((el) => {
        el.style.transform = '';
      });
    };
    if (!playing || typeof level !== 'function' || reduce || bars.length === 0) {
      reset();
      return undefined;
    }
    const indexes = bars.map((el) => Number(el.dataset.index) || 0);
    const lags = indexes.map((index) => Math.min(HISTORY - 1, ringLag(index, CD_BARS)));
    const heights = indexes.map((index) => 0.35 + 0.65 * Math.abs(Math.sin(index * 1.3)));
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
        el.style.transform = `scaleY(${cdBarScale(value, heights[i]).toFixed(3)})`;
      });
      frame = requestAnimationFrame(draw);
    };
    frame = requestAnimationFrame(draw);
    return () => {
      cancelAnimationFrame(frame);
      reset();
    };
  }, [playing, level, discRef, reduce]);
}

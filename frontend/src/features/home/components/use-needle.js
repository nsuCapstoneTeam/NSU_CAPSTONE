import { useEffect } from 'react';
import { NEEDLE_MS, needleAngle } from '../matching-charts.js';

// 사용자가 '동작 줄이기'를 켜 두었는지 확인
function prefersReducedMotion() {
  return window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
}

// 홈 03 음악 유사도 그림의 1위 화살표를 계기판 바늘처럼 움직입니다 (NSU-188).
// active가 켜질 때마다 delayMs 뒤 위에서 내려와 제자리에 멈추고(needleAngle), 멈추면 SVG에 is-settled 클래스를 붙임.
// 꺼져 있거나 움직임 줄이기면 처음부터 멈춘 모습. 움직임은 requestAnimationFrame으로 바늘 좌표만 바꿈 (DESIGN.md 10.6)
// place(svg, angle): 바늘과 딸린 글자 자리를 바꾸는 함수 (모듈에 고정된 함수를 넘김)
export default function useNeedle(ref, active, delayMs, place) {
  useEffect(() => {
    const svg = ref.current;
    if (!svg) return undefined;
    if (!active || prefersReducedMotion()) {
      place(svg, needleAngle(NEEDLE_MS));
      svg.classList.add('is-settled');
      return undefined;
    }
    svg.classList.remove('is-settled');
    place(svg, needleAngle(0));
    let frame = 0;
    let start = 0;
    const tick = (now) => {
      if (!start) start = now;
      const t = now - start - delayMs;
      place(svg, needleAngle(t));
      if (t >= NEEDLE_MS) {
        svg.classList.add('is-settled');
        return;
      }
      frame = requestAnimationFrame(tick);
    };
    frame = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(frame);
  }, [ref, active, delayMs, place]);
}

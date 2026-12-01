import { useEffect } from 'react';

// 사용자가 '동작 줄이기'를 켜 두었는지 확인
function prefersReducedMotion() {
  return window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
}

// 홈 03 음악 유사도 그림의 1위 화살표를 계기판 바늘처럼 움직입니다 (NSU-188).
// active가 켜질 때마다 delayMs 뒤 motion.frame(t)를 따라 움직이고, motion.duration이 지나면 마지막 모습에서 멈추며
// SVG에 is-settled 클래스를 붙임. 꺼져 있거나 움직임 줄이기면 처음부터 마지막 모습.
// 움직임은 requestAnimationFrame으로 바늘 좌표만 바꿈 (DESIGN.md 10.6)
// place(svg, state): 바늘과 딸린 글자 자리를 바꾸는 함수, motion: { frame, duration } (둘 다 모듈에 고정된 값을 넘김)
export default function useNeedle(ref, active, delayMs, place, motion) {
  useEffect(() => {
    const svg = ref.current;
    if (!svg) return undefined;
    const end = motion.frame(motion.duration);
    if (!active || prefersReducedMotion()) {
      place(svg, end);
      svg.classList.add('is-settled');
      return undefined;
    }
    svg.classList.remove('is-settled');
    place(svg, motion.frame(0));
    let frame = 0;
    let start = 0;
    const tick = (now) => {
      if (!start) start = now;
      const t = now - start - delayMs;
      if (t >= motion.duration) {
        place(svg, end);
        svg.classList.add('is-settled');
        return;
      }
      place(svg, motion.frame(t));
      frame = requestAnimationFrame(tick);
    };
    frame = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(frame);
  }, [ref, active, delayMs, place, motion]);
}

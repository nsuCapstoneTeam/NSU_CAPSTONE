import { useEffect, useState } from 'react';
import useReducedMotion from '../../hooks/use-reduced-motion.js';
import { holoDoneStep, holoFrame, holoTimes } from './condition-hologram-steps.js';

// 필수 조건 장면의 홀로그램 순서 (NSU-271). 무대 홀로그램과 글 블록의 조건 칩이 같은 순서로 켜지게 한 곳에서 셈
// - 장면이 켜질 때마다 처음부터 다시. 꺼져 있으면 꺼진 모습
// - 움직임 줄이기면 바로 모두 통과 모습
export default function useConditionHologram(active, count) {
  const [step, setStep] = useState(0);
  const reduce = useReducedMotion();
  const playing = active && !reduce;

  useEffect(() => {
    if (!playing) return undefined;
    const timers = holoTimes(count).map((t, i) => setTimeout(() => setStep(i + 1), t));
    return () => {
      timers.forEach(clearTimeout);
      setStep(0);
    };
  }, [playing, count]);

  if (!active) return { ...holoFrame(0, count), playing: false };
  return { ...holoFrame(playing ? step : holoDoneStep(count), count), playing };
}

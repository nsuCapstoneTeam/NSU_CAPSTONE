import { useEffect, useState } from 'react';
import useReducedMotion from '../../hooks/use-reduced-motion.js';
import { HOLO_ON_MS, holoDoneStep, holoFrame, holoTimes } from './condition-hologram-steps.js';

// 필수 조건 장면의 홀로그램 순서 (NSU-271). 무대 홀로그램과 글 블록의 조건 칩이 같은 순서로 켜지게 한 곳에서 셈
// - 장면이 켜질 때마다 처음부터 다시. 꺼져 있으면 꺼진 모습
// - 움직임 줄이기면 바로 모두 통과 모습
// startMs: 카메라가 이 장면에 다 다가가는 시간. 그 뒤에 홀로그램을 켬 (음악 유사도 장면에서 바로 오면 더 김)
export default function useConditionHologram(active, count, startMs = HOLO_ON_MS) {
  const [step, setStep] = useState(0);
  const reduce = useReducedMotion();
  const playing = active && !reduce;

  useEffect(() => {
    if (!playing) return undefined;
    const timers = holoTimes(count, startMs).map((t, i) => setTimeout(() => setStep(i + 1), t));
    return () => {
      timers.forEach(clearTimeout);
      setStep(0);
    };
  }, [playing, count, startMs]);

  if (!active) return { ...holoFrame(0, count), playing: false };
  return { ...holoFrame(playing ? step : holoDoneStep(count), count), playing };
}

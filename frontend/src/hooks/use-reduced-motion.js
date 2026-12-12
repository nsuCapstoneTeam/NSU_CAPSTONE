import { useSyncExternalStore } from 'react';

// 사용자가 '움직임 줄이기'를 켜 두었는지. 화면을 보는 중에 설정을 바꿔도 바로 다시 그린다 (NSU-188)
// 움직임을 JS(타이머, requestAnimationFrame, Web Animations)로 하는 곳에서 씀. CSS만 쓰는 곳은 @media로 충분
const QUERY = '(prefers-reduced-motion: reduce)';

function subscribe(onChange) {
  const media = window.matchMedia?.(QUERY);
  media?.addEventListener?.('change', onChange);
  return () => media?.removeEventListener?.('change', onChange);
}
const now = () => Boolean(window.matchMedia?.(QUERY).matches);
const onServer = () => false;

export default function useReducedMotion() {
  return useSyncExternalStore(subscribe, now, onServer);
}

// 홈 03 매칭 단계 표시 (scene-rail.jsx, NSU-275). 지금 몇 번째 장면인지와 남은 장면을 알려 줍니다.
// 장면 번호는 track-matching.jsx가 이미 쓰는 SCENES 순서(0은 제목 장면)를 그대로 씁니다.
import { SCENES } from './turntable-scenes.js';

// 장면 이름 (track-matching.jsx 글 블록의 제목과 같음)
const NAMES = {
  similarity: '음악 유사도',
  music: '고른 음악 조건',
  ranking: '순위',
  conditions: '필수 조건',
  results: '추천 결과',
};

// 점으로 보여 줄 장면: 제목 장면(0)을 뺀 나머지. step은 1부터 세는 단계 번호
export const RAIL_STEPS = SCENES.slice(1).map((s, i) => ({
  step: i + 1,
  scene: i + 1,
  key: s.key,
  name: NAMES[s.key] ?? s.key,
}));

// 제목 장면에서는 숨기고, 첫 단계부터 보여 줌
export function railVisible(scene) {
  return scene >= 1 && scene <= RAIL_STEPS.length;
}

// 점 하나의 상태: 지난 장면, 지금 장면, 남은 장면
export function railStatus(step, scene) {
  if (step < scene) return 'past';
  if (step === scene) return 'now';
  return 'next';
}

// "2 / 5". 제목 장면에서는 빈 문자열
export function railCount(scene) {
  return railVisible(scene) ? `${scene} / ${RAIL_STEPS.length}` : '';
}

// 화면 읽기 이름: "2단계 고른 음악 조건"
export function railLabel(step) {
  const item = RAIL_STEPS.find((s) => s.step === step);
  return item ? `${item.step}단계 ${item.name}` : '';
}

// 지나온 선의 길이 비율 (0~1). 첫 단계는 0, 마지막 단계는 1
export function railProgress(scene) {
  if (!railVisible(scene)) return 0;
  return (scene - 1) / (RAIL_STEPS.length - 1);
}

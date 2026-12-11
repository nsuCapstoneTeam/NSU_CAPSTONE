// 홈 03 '고른 음악 조건' 조건판의 자동 시연 순서 (NSU-188, Figma '날아가기' 흐름)
// 칩마다 네 단계: 마우스가 칩 위로(move) → 누름, 낱말 조각이 떠오르고 문장에 자리가 벌어짐(lift)
// → 낱말이 곡선으로 날아감(fly) → 자기 자리에 꽂힘(land). 다섯 칩을 다 고르면 끝(done)
import { SAMPLE_PICKS } from './matching-sample.js';

export const BOARD_PHASES = ['move', 'lift', 'fly', 'land'];
// 단계마다 머무는 시간 (ms). fly는 condition-board.jsx의 날아가는 시간과 같음
export const PHASE_MS = { move: 600, lift: 260, fly: 560, land: 480 };
export const BOARD_STEPS = SAMPLE_PICKS.length * BOARD_PHASES.length;

// step 0: 아무것도 안 고름, 1~BOARD_STEPS: 진행 중, 그 뒤: 다 고름
// 반환: { count: 체크된 칩 수, pick: 지금 다루는 칩 번호(없으면 null), phase }
export function boardFrame(step) {
  if (step <= 0) return { count: 0, pick: null, phase: 'idle' };
  if (step > BOARD_STEPS) return { count: SAMPLE_PICKS.length, pick: null, phase: 'done' };
  const pick = Math.floor((step - 1) / BOARD_PHASES.length);
  const phase = BOARD_PHASES[(step - 1) % BOARD_PHASES.length];
  return { count: phase === 'move' ? pick : pick + 1, pick, phase };
}

// 문장 속 낱말 칸의 상태: 지금 들어오는 칸은 lift·fly 동안 빈 자리(pending), land에서 막 꽂힘(landed)
export function slotState(frame, slot) {
  if (frame.pick !== slot) return 'set';
  if (frame.phase === 'lift' || frame.phase === 'fly') return 'pending';
  if (frame.phase === 'land') return 'landed';
  return 'set';
}

// step 1~BOARD_STEPS+1로 넘어가는 시각 (시작 뒤 ms). startMs: 첫 마우스 움직임 전 기다림
export function boardTimes(startMs) {
  const times = [];
  let t = startMs;
  for (let step = 1; step <= BOARD_STEPS + 1; step += 1) {
    times.push(t);
    const { phase } = boardFrame(step);
    t += PHASE_MS[phase] ?? 0;
  }
  return times;
}

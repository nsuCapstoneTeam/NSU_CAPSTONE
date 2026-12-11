// 홈 03 '고른 음악 조건' 조건판의 자동 시연 순서 (NSU-188, Figma '음표 모아 돌리기' 흐름)
// 칩마다 네 단계: 마우스가 칩 위로(move) → 누름, 음표가 떠오르고 오선의 음표들이 자리를 비켜 줌(lift)
// → 음표가 오선으로 날아감(fly) → 내려앉음(land). 다 고르면 음표가 함께 돌며 가운데로 모이고(gather)
// 그 자리에서 문장이 나와 아래 자리로 내려감(reveal). 끝(done)
import { SAMPLE_PICKS } from './matching-sample.js';

export const BOARD_PHASES = ['move', 'lift', 'fly', 'land'];
// 단계마다 머무는 시간 (ms). fly·gather·reveal은 condition-board.jsx의 움직임 시간과 같음
export const PHASE_MS = { move: 560, lift: 240, fly: 420, land: 220, gather: 1000, reveal: 1400 };
export const BOARD_STEPS = SAMPLE_PICKS.length * BOARD_PHASES.length;
const GATHER_STEP = BOARD_STEPS + 1;
const REVEAL_STEP = BOARD_STEPS + 2;

// step 0: 아무것도 안 고름, 1~BOARD_STEPS: 고르는 중, 그다음 gather, reveal, 그 뒤: 끝
// 반환: { count: 체크된 칩 수, pick: 지금 다루는 칩 번호(없으면 null), phase }
export function boardFrame(step) {
  const all = SAMPLE_PICKS.length;
  if (step <= 0) return { count: 0, pick: null, phase: 'idle' };
  if (step === GATHER_STEP) return { count: all, pick: null, phase: 'gather' };
  if (step === REVEAL_STEP) return { count: all, pick: null, phase: 'reveal' };
  if (step > REVEAL_STEP) return { count: all, pick: null, phase: 'done' };
  const pick = Math.floor((step - 1) / BOARD_PHASES.length);
  const phase = BOARD_PHASES[(step - 1) % BOARD_PHASES.length];
  return { count: phase === 'move' ? pick : pick + 1, pick, phase };
}

// 오선 위 음표 배치: 이미 내려앉은 음표 수(onStaff)와 간격을 나눌 개수(spread)
// 누르는 순간(lift)부터 새 음표 자리까지 셈해, 오선의 음표들이 먼저 비켜 섬
export function staffCount(frame) {
  if (frame.pick === null) return { onStaff: 0, spread: 0 };
  if (frame.phase === 'move') return { onStaff: frame.pick, spread: frame.pick };
  if (frame.phase === 'land') return { onStaff: frame.pick + 1, spread: frame.pick + 1 };
  return { onStaff: frame.pick, spread: frame.pick + 1 };
}

// 오선 가운데에서 k번째 음표까지의 가로 거리. 간격 = 오선 너비를 개수로 나눈 값(양 끝 여백 30px), 최대 96px
// 고를 수 있는 조건이 늘어도(최대 7개) 간격만 좁아지고 음표 크기는 그대로
export const NOTE_MAX_STEP = 96;
export function staffOffset(k, spread, width) {
  if (spread <= 1) return 0;
  const step = Math.min(NOTE_MAX_STEP, (width - 60) / (spread - 1));
  return step * k - (step * (spread - 1)) / 2;
}

// step 1~REVEAL_STEP+1로 넘어가는 시각 (시작 뒤 ms). startMs: 첫 마우스 움직임 전 기다림
export function boardTimes(startMs) {
  const times = [];
  let t = startMs;
  for (let step = 1; step <= REVEAL_STEP + 1; step += 1) {
    times.push(t);
    t += PHASE_MS[boardFrame(step).phase] ?? 0;
  }
  return times;
}

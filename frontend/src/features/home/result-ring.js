// 홈 03 '추천 결과' 장면의 CD 고리 (NSU-272, Figma '홈 03 추천 결과 · CD 카드 시안')
// 다시 조립된 턴테이블 둘레의 기울어진 고리에 상위 곡을 장르 색 CD로 놓는다(가운데 라벨에 순위, 아래 이름표에 곡 이름과 점수).
// 앞에 온 곡은 둥근 틀 카드로 열린다: CD가 앞자리에 오면 커지며 카드 왼쪽 끝으로 가고, 틀을 열며 오른쪽 끝까지 굴러간 뒤 글이 나타난다.
// 카드가 DWELL_MS 보인 뒤 다음 곡으로 넘어감(닫힘 → 고리 회전 → 열림). CD를 누르면 그 곡으로 바로 넘어간다.
import { MACHINE_X, MACHINE_Y, PART_CENTERS, STAGE_HEIGHT, STAGE_WIDTH } from './turntable-scenes.js';

export const RING_COUNT = 6;
// 카드가 다 열린 뒤 다음 곡으로 넘어가기까지
export const DWELL_MS = 2500;
// 앞 카드가 닫히는 시간(글이 먼저 사라지고 틀이 닫힘), 고리가 한 칸 도는 시간, 새 카드가 열리는 시간
export const CLOSE_MS = 300;
export const TURN_MS = 500;
export const OPEN_MS = 1100;
// 고리 가로 반지름 (무대 px, 화면이 좁으면 줄임)과 세로/가로 비율. 비율은 턴테이블 그림의 바닥 기울기(CD_PLANE의 세로/가로 = 0.5)와 같게
// 해서 고리가 턴테이블 둘레 바닥에 놓인 궤도로 보이게 함 (Figma 'CD 배치 대안' A)
export const RING_RX = 330;
export const RING_TILT = 0.5;
// CD는 궤도 위에 이만큼 떠 있음(바닥에 그림자). 가까울수록 크고 멀수록 작음: 맨 앞 FRONT_SCALE배 ~ 맨 뒤 BACK_SCALE배,
// 맨 뒤 CD는 BACK_OPACITY만큼만 보임 (앞으로 올수록 1)
export const CD_STAND = 10;
export const FRONT_SCALE = 1.15;
export const BACK_SCALE = 0.5;
export const BACK_OPACITY = 0.6;
// 이름표와 CD 순위 글자의 가장 작은 크기 (화면 px, DESIGN.md 12px 이상)
export const MIN_TEXT = 12;
// CD 지름 (고리 위), 카드 높이와 너비 (화면 px). 카드 안 CD 지름
export const CD_SIZE = 68;
export const CARD_HEIGHT = 150;
export const CARD_WIDTH = 480;
export const CARD_CD = 126;
// 카드 가운데를 고리 맨 앞 점보다 이만큼 아래에 둠 (양옆 앞 CD의 이름표와 겹치지 않게). CD는 열리면서 함께 내려옴
export const CARD_DROP = 44;
// 카드에 열린 CD가 오른쪽(시계 방향)으로 도는 빠르기 (도/초). 굴러간 방향 그대로 이어서 돎
export const CARD_SPIN = 120;
// 누른 CD가 커지는 정도
export const PICK_GROW = 0.4;
// 이름표의 반 너비 어림값 (옆 CD가 글 블록과 화면 끝에 닿지 않게 반지름을 잴 때 씀)
const LABEL_HALF = 80;
const SIDE_GAP = 16;
const MIN_RX = 160;
// 카드 아래 멈춤 버튼 자리 (track-matching.css .tt-ring-stop: 카드 아래 18px, 높이 32px)와 화면 아래 여백
const STOP_GAP = 18;
const STOP_HEIGHT = 32;
const BOTTOM_GAP = 16;

const round3 = (v) => Math.round(v * 1000) / 1000;
const mod = (v, n) => ((v % n) + n) % n;
const clamp01 = (v) => Math.min(1, Math.max(0, v));

// 고리 위 자리. angle: 앞에 온 곡 번호 (소수면 도는 중, 1 늘면 다음 순위가 앞으로)
// 반환: x, y (-1~1, y가 1이면 앞), depth (0 뒤 ~ 1 앞), off (앞에서 떨어진 각도, 도)
// 곡 index는 앞에서 오른쪽(시계 반대)으로 놓여서, 한 칸 돌면 앞 곡은 왼쪽으로 빠지고 오른쪽 앞 곡이 앞으로 온다
export function ringSlot(index, angle, count = RING_COUNT) {
  const turn = (index - angle) / count;
  const theta = Math.PI / 2 - turn * 2 * Math.PI;
  const y = Math.sin(theta);
  return {
    x: round3(Math.cos(theta)),
    y: round3(y),
    depth: round3((y + 1) / 2),
    off: round3(Math.abs(mod(turn * 360 + 180, 360) - 180)),
  };
}

// 고리 위 깊이(0 뒤 ~ 1 앞)에 따른 CD 크기 배율과 불투명도
export function depthLook(depth) {
  const d = clamp01(depth);
  return { scale: round3(BACK_SCALE + (FRONT_SCALE - BACK_SCALE) * d), opacity: round3(BACK_OPACITY + (1 - BACK_OPACITY) * d) };
}

// 지금 앞에 있는 곡 번호
export function frontIndex(angle, count = RING_COUNT) {
  return mod(Math.round(angle), count);
}

// angle에서 target 곡을 앞으로 가져오는 가장 짧은 회전 (칸 수, 음수면 반대로)
export function shortestTurn(angle, target, count = RING_COUNT) {
  let delta = mod(target - angle, count);
  if (delta > count / 2) delta -= count;
  return round3(delta);
}

// 멈춤 버튼이나 포커스가 바뀔 때 기다림을 다시 셀 시각. 넘어가는 중(닫힘, 회전, 열림)이면 그 단계의 시작 시각을 그대로 둠
// (진행률과 고리 각도를 그 시각으로 계산하므로, 바꾸면 움직임이 처음으로 되돌아감)
export function dwellStart(phase, t0, now) {
  return phase === 'rest' ? now : t0;
}

// 천천히 출발해 천천히 멈춤
export function easeInOut(t) {
  const p = clamp01(t);
  return p < 0.5 ? 4 * p * p * p : 1 - (-2 * p + 2) ** 3 / 2;
}

// 고리가 delta 칸 도는 시간: 한 칸 TURN_MS, 멀수록 조금씩 더 김
export function turnDuration(delta) {
  return Math.round(TURN_MS * Math.max(1, Math.abs(delta) * 0.7));
}

// 넘어가는 한 단계의 모습. phase: 'rest' | 'closing' | 'turning' | 'opening', p: 그 단계의 진행(0~1)
// 반환: open (CD가 카드 크기로 커져 카드 자리에 온 정도. 틀 왼쪽 끝은 -open만큼), roll (CD가 틀 왼쪽 끝에서 오른쪽 끝으로
// 굴러간 정도, CD와 틀 오른쪽 끝은 -open + 2·roll만큼), text (글 보임), turn (고리가 돈 정도), boost (누른 CD가 커진 정도)
// - 닫힘: 글이 먼저 사라지고(앞 40%) 틀이 가운데로 닫힘(뒤 60%, open과 roll이 함께 줆). 누른 CD는 이때 커짐
// - 회전: 틀은 닫힌 채 고리가 돎. 누른 CD는 커진 채로 앞자리로 옴
// - 열림: CD가 커지며 카드 왼쪽 끝으로 가고(앞 27%), 틀을 열며 오른쪽 끝까지 굴러간 뒤(27~75%), 글이 나타남(뒤 25%)
//   누른 CD는 카드 안 크기로 이어짐
export function switchFrame(phase, p, picked = false) {
  const t = clamp01(p);
  if (phase === 'closing') {
    const open = round3(1 - easeInOut((t - 0.4) / 0.6));
    return {
      open,
      roll: open,
      text: round3(1 - clamp01(t / 0.4)),
      turn: 0,
      boost: picked ? round3(easeInOut(t)) : 0,
    };
  }
  if (phase === 'turning') return { open: 0, roll: 0, text: 0, turn: round3(easeInOut(t)), boost: picked ? 1 : 0 };
  if (phase === 'opening') {
    return {
      open: round3(easeInOut(t / 0.27)),
      roll: round3(easeInOut((t - 0.27) / 0.48)),
      text: round3(clamp01((t - 0.75) / 0.25)),
      turn: 1,
      boost: picked ? round3(1 - easeInOut(t)) : 0,
    };
  }
  return { open: 1, roll: 1, text: 1, turn: 0, boost: 0 };
}

// 화면에서 고리의 가운데와 반지름 (화면 px)
// 가운데는 추천 결과 장면 카메라로 본 턴테이블 바닥판 가운데. 반지름은 무대 배율을 따르되,
// 옆 CD 이름표가 왼쪽 글 블록(8vw + min(500px, 40vw))과 화면 오른쪽 끝에 닿지 않게 줄임
// 앞자리(고리 맨 앞)에 카드 가운데가 옴. 세로로는 카드와 그 아래 멈춤 버튼이 화면 안에 들어오게 반지름을 줄임
// 카드가 글 블록과 화면 오른쪽 끝 사이에 들어가지 않거나, 세로로 고리를 그릴 자리가 없으면 null (그때는 고리 대신 목록)
// view: 화면 크기, fit: 무대 배율, camera: cameraTransform(추천 결과 장면)
export function ringPlace(view, fit, camera) {
  if (!view || !fit || !camera) return null;
  const [px, py] = PART_CENTERS.plate;
  const sx = camera.x + (MACHINE_X + px) * camera.zoom;
  const sy = camera.y + (MACHINE_Y + py) * camera.zoom;
  const cx = view.width / 2 + (sx - STAGE_WIDTH / 2) * fit;
  const cy = view.height / 2 + (sy - STAGE_HEIGHT / 2) * fit;
  const textRight = view.width * 0.08 + Math.min(500, view.width * 0.4);
  if (cx - CARD_WIDTH / 2 < textRight + SIDE_GAP || cx + CARD_WIDTH / 2 > view.width - SIDE_GAP) return null;
  const below = CARD_DROP + CARD_HEIGHT / 2 + STOP_GAP + STOP_HEIGHT + BOTTOM_GAP;
  const tallest = (view.height - cy - below) / RING_TILT;
  if (tallest < MIN_RX) return null;
  const rx = Math.max(
    MIN_RX,
    Math.min(
      RING_RX * fit,
      tallest,
      cx - textRight - LABEL_HALF - SIDE_GAP,
      view.width - cx - LABEL_HALF - SIDE_GAP,
    ),
  );
  return { cx: Math.round(cx), cy: Math.round(cy), rx: Math.round(rx), ry: Math.round(rx * RING_TILT) };
}

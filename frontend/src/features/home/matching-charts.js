// 홈 03 구간(NSU-188) '왜?' 상자 그래프의 좌표 계산. 그리는 일은 components/matching-charts.jsx가 합니다.

const round1 = (v) => Math.round(v * 10) / 10;

// ── 음악 유사도: 고른 조건과 곡이 가리키는 방향 (평면에 줄여 그린 예시) ──
// 원점에서 각도(도)·길이만큼 간 점. 화면 좌표라 위쪽이 -y
export function polar([ox, oy], degrees, length) {
  const rad = (degrees * Math.PI) / 180;
  return [round1(ox + length * Math.cos(rad)), round1(oy - length * Math.sin(rad))];
}

// 고른 조건 화살표 각도와, 순위별 곡이 조건에서 벌어진 각도(1위부터).
// 순서만 보여 주는 예시 값이며 실제 각도가 아닙니다. (음악 유사도 0~100 변환은 NSUAI-12에서 정함)
export const CONDITION_ANGLE = 40;
export const SONG_OFFSETS = [8, -11, 14, -17, 20, -23, 26, -29, 32, -35];

// 긴 문구를 그림 상자 안에 줄여 넣기: 낱말 단위로 한 줄 maxChars 글자까지, 최대 maxLines 줄.
// 다 못 넣으면 마지막 줄 끝에 '…'를 붙임
export function wrapWords(text, maxChars, maxLines) {
  const lines = [];
  let line = '';
  const words = text.split(' ');
  let used = 0;
  for (const word of words) {
    const next = line ? `${line} ${word}` : word;
    if (next.length <= maxChars || !line) {
      line = next;
      used += 1;
      continue;
    }
    lines.push(line);
    if (lines.length === maxLines) break;
    line = word;
    used += 1;
  }
  if (lines.length < maxLines && line) lines.push(line);
  if (used < words.length || lines.length > maxLines) {
    lines.length = maxLines;
    lines[maxLines - 1] = `${lines[maxLines - 1]} …`;
  }
  return lines;
}

// 곡 1분 하이라이트 파형 (세로 막대 71개, SVG path d). left~right 사이, axis를 가운데로 위아래 최대 amp
// 실제 음원 값이 아닌 예시 그림
export function soundBars(left, right, axis, amp = 11) {
  let d = '';
  for (let i = 0; i <= 70; i += 1) {
    const x = round1(left + ((right - left) * i) / 70);
    const env = 0.5 + 0.5 * Math.abs(Math.sin((i / 70) * Math.PI * 3.2));
    const a = round1((0.25 + 0.75 * Math.abs(Math.sin(i * 1.7) * Math.cos(i * 0.31))) * amp * env);
    d += `M${x} ${round1(axis - a)}V${round1(axis + a)}`;
  }
  return d;
}

// 계기판 바늘처럼 1위 곡 화살표가 위(NEEDLE_START도)에서 내려와 제자리(조건 화살표에서 SONG_OFFSETS[0]도)에 멈춤.
// 끝에서 조금 지나쳤다 돌아옴(easeOutBack). t: 시작한 뒤 지난 밀리초
export const NEEDLE_START = 88;
export const NEEDLE_MS = 1400;

// 끝에서 조금 지나쳤다 돌아오는 곡선, 천천히 출발해 천천히 멈추는 곡선 (p: 0~1)
function easeOutBack(p) {
  const c = 1.70158;
  return 1 + (c + 1) * (p - 1) ** 3 + c * (p - 1) ** 2;
}
function easeInOut(p) {
  return p < 0.5 ? 4 * p ** 3 : 1 - (-2 * p + 2) ** 3 / 2;
}

export function needleAngle(t) {
  const end = CONDITION_ANGLE + SONG_OFFSETS[0];
  const p = Math.min(1, Math.max(0, t / NEEDLE_MS));
  return round1(NEEDLE_START + (end - NEEDLE_START) * easeOutBack(p));
}

// rank위 곡 화살표의 각도
export function rankAngle(rank) {
  return CONDITION_ANGLE + SONG_OFFSETS[rank - 1];
}

// 무대 계기판의 바늘 둘러보기: 위에서 내려와 5위 → 4위 → 3위 → 2위 자리에 잠깐씩 멈춘 뒤 1위에 멈춤.
// 조건 화살표 양쪽을 오가며 점점 가까워져, 조건과 가장 가까운 곡이 1위라는 것을 보여 줌.
// t: 시작한 뒤 지난 밀리초. 반환: { angle, rank } (rank는 멈춰 있는 동안의 순위, 움직이는 동안 null)
export const TOUR_RANKS = [5, 4, 3, 2, 1];
export const TOUR_MOVE_MS = 400;
export const TOUR_HOLD_MS = 650;
export const TOUR_MS = TOUR_RANKS.length * TOUR_MOVE_MS + (TOUR_RANKS.length - 1) * TOUR_HOLD_MS;
export function needleTour(t) {
  let from = NEEDLE_START;
  let at = Math.max(0, t);
  for (let i = 0; i < TOUR_RANKS.length; i += 1) {
    const rank = TOUR_RANKS[i];
    const to = rankAngle(rank);
    const last = i === TOUR_RANKS.length - 1;
    if (at < TOUR_MOVE_MS) {
      const p = at / TOUR_MOVE_MS;
      return { angle: round1(from + (to - from) * (last ? easeOutBack(p) : easeInOut(p))), rank: null };
    }
    at -= TOUR_MOVE_MS;
    if (last || at < TOUR_HOLD_MS) return { angle: to, rank };
    at -= TOUR_HOLD_MS;
    from = to;
  }
  return { angle: rankAngle(1), rank: 1 };
}

// ── 순위: 순위별 음악 유사도 선 ──
// 값 v를 [lo, hi] 범위에서 top~bottom 세로 위치로 (값이 크면 위)
export function scaleY(v, lo, hi, top, bottom) {
  return round1(bottom - ((bottom - top) * (v - lo)) / (hi - lo));
}

// 점들을 잇는 꺾은선 경로 (SVG path d)
export function polyline(points) {
  return `M${points.map(([x, y]) => `${x} ${y}`).join(' L')}`;
}

// 조건 고르기와 결과 화면의 유리 CD 둘레 파형 (NSU-277, Figma '매칭 조건 고르기 · 최종 시안')
// CD 둘레를 위에서부터 시계 방향으로 5칸(질문 순서)으로 나누고, 칸마다 막대 14개를 둔다.
// - 고른 칸: 고른 선택지 색. 여러 색(장르)이면 막대마다 차례로 번갈아 쓰고 색마다 파형이 다르다
// - 지금 질문 칸: 회색 중간 막대 + 안쪽 파란 선
// - 지금 질문보다 앞인데 고르지 않은(건너뛴) 칸: 점
// - 그 밖(아직 오지 않은 칸): 회색 짧은 막대
// 좌표는 viewBox 0 0 540 540 기준이다. 막대 길이는 같은 입력이면 늘 같다.

export const CD_SIZE = 540;
export const CD_CENTER = CD_SIZE / 2;
export const CD_RADIUS = 0.6 * CD_CENTER; // 유리 면 반지름
export const CD_BARS = 70;
export const CD_ZONES = 5;
const PER_ZONE = CD_BARS / CD_ZONES;
const STEP_DEG = 360 / CD_BARS;

const round = (n) => Math.round(n * 10) / 10;
const shapeOf = (bar) => 0.45 + 0.55 * Math.abs(Math.sin(bar * 1.7) * Math.cos(bar * 0.6));
const mixedShapeOf = (bar, slot) =>
  0.35 + 0.65 * Math.abs(Math.sin(bar * 1.7 + slot * 2.3) * Math.cos(bar * 0.6 + slot * 1.1));

// 막대 목록. zones: 칸마다 색 목록 (condition-style.js zoneColors), step: 지금 질문 번호(1~5), 다 골랐으면 0
// 반환: [{ index, zone, slot, angle, kind: 'chosen' | 'current' | 'skipped' | 'empty', color, length }]
//   slot: 고른 칸에서 그 막대가 맡은 색의 순번 (새로 고른 색의 막대만 솟게 할 때 쓴다)
export function cdBars(zones = [], step = 0) {
  const c = CD_CENTER;
  return Array.from({ length: CD_BARS }, (_, index) => {
    const zone = Math.floor(index / PER_ZONE);
    const colors = zones[zone] ?? [];
    const angle = round(index * STEP_DEG + 2.5);
    const shape = shapeOf(index);
    if (colors.length) {
      const slot = (index % PER_ZONE) % colors.length;
      const height = colors.length > 1 ? mixedShapeOf(index, slot) : shape;
      return {
        index,
        zone,
        slot,
        angle,
        kind: 'chosen',
        color: colors[slot],
        length: round(0.26 * c * height + 0.05 * c),
      };
    }
    const number = zone + 1;
    if (number === step)
      return { index, zone, slot: 0, angle, kind: 'current', color: null, length: round(0.17 * c * shape + 0.05 * c) };
    if (step && number < step) return { index, zone, slot: 0, angle, kind: 'skipped', color: null, length: 0 };
    return { index, zone, slot: 0, angle, kind: 'empty', color: null, length: round(0.1 * c * shape + 0.03 * c) };
  });
}

// 지금 질문 칸 안쪽의 파란 호 (SVG path d). 다 골랐으면(step 0) null
export function currentArc(step) {
  if (!step || step > CD_ZONES) return null;
  const c = CD_CENTER;
  const r = CD_RADIUS - 14;
  const from = (step - 1) * PER_ZONE * STEP_DEG + 1;
  const to = ((step - 1) * PER_ZONE + PER_ZONE - 1) * STEP_DEG + 4;
  const point = (deg) => {
    const t = ((deg - 90) * Math.PI) / 180;
    return `${round(c + r * Math.cos(t))} ${round(c + r * Math.sin(t))}`;
  };
  return `M${point(from)} A${r} ${r} 0 0 1 ${point(to)}`;
}

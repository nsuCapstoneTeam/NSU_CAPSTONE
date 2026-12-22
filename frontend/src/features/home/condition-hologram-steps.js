// 홈 03 '필수 조건' 장면의 홀로그램 조건판 (NSU-271, Figma '홈 03 필수 조건 · 홀로그램 구성 (자동 재생)')
// 장면에 들어오면 바닥판 홈에서 홀로그램이 켜지고, 1위 곡이 통과한 조건이 하나씩 켜진 뒤 'n / n'에서 멈춤
// 그림 좌표는 턴테이블 그림(500×700) 기준이고, 바닥판 층 안에 겹쳐 그려 띄운 높이를 같이 따라감

// 홀로그램이 켜지는 때: 카메라가 다 다가간 뒤. 기본은 turntable-scenes.js CAMERA_MS와 같고,
// 음악 유사도 장면에서 바로 넘어오면 카메라가 더 오래 움직이므로(DIAL_CAMERA_MS) 그 시간을 startMs로 받음
export const HOLO_ON_MS = 900;
// 조건 하나: 확인 중(check) → 통과(pass) → 다음 조건으로. pass 시간에는 다음 조건으로 넘어가는 0.2초가 들어 있음
export const PHASE_MS = { check: 700, pass: 800 };
const PHASES = ['check', 'pass'];

// 장면 시작 뒤 step 1~(조건 수 × 2 + 1)로 넘어가는 시각. 마지막 step: 'n / n'
// startMs: 홀로그램이 켜지는 때 (카메라가 움직이는 시간)
export function holoTimes(count, startMs = HOLO_ON_MS) {
  const times = [];
  let t = startMs;
  for (let step = 1; step <= count * PHASES.length + 1; step += 1) {
    times.push(t);
    t += PHASE_MS[PHASES[(step - 1) % PHASES.length]];
  }
  return times;
}

// 모두 통과 모습의 step (움직임 줄이기에서 바로 보여 줌)
export function holoDoneStep(count) {
  return count * PHASES.length + 1;
}

// step 0: 꺼짐, 1~count×2: 조건마다 확인 중, 통과, 그 뒤: 모두 통과
// 반환: { on: 홀로그램 켜짐, lit: 통과한 조건 수, current: 빔 위에 보여 줄 조건 번호(없으면 null),
//        phase: 'check' | 'pass' | null, done }
export function holoFrame(step, count) {
  if (step <= 0) return { on: false, lit: 0, current: null, phase: null, done: false };
  if (step > count * PHASES.length) return { on: true, lit: count, current: null, phase: null, done: true };
  const current = Math.floor((step - 1) / PHASES.length);
  const phase = PHASES[(step - 1) % PHASES.length];
  return { on: true, lit: phase === 'pass' ? current + 1 : current, current, phase, done: false };
}

// 바닥판 그림의 둥근 홈 가운데 (plate-*.svg의 홈 모양 path 27~34). 홀로그램은 이 한 점을 기준으로 그림
export const HOLO_CENTER = [240, 484.5];
// 바닥판 윗면 좌표계 (CD_PLANE과 같은 기울기, 원점은 홈 가운데). 이 좌표의 원은 바닥판 위 타원이 됨
export const HOLO_PLANE = [1.679, 0.839, -1.679, 0.839, ...HOLO_CENTER];
// 홈 반지름 (윗면 좌표). 홈 안의 원 6겹: 맨 바깥은 테두리, 안쪽 5줄은 파형이 지나가는 선 (바깥 → 안쪽)
export const HOLO_RADIUS = 50;
export const GROOVE_RADII = [48.1, 46.2, 44.3, 42.4, 40.4, 38.5];
// 파형: WAVE_MS마다 안쪽 줄부터 WAVE_LAG_MS씩 늦게 빛이 퍼짐
export const WAVE_MS = 1200;
export const WAVE_LAG_MS = 120;

// 윗면 좌표 (u, v) → 그림 좌표
export function planePoint(u, v) {
  const [a, b, c, d, e, f] = HOLO_PLANE;
  return [Math.round((a * u + c * v + e) * 10) / 10, Math.round((b * u + d * v + f) * 10) / 10];
}

// 조건 램프 자리: 홈과 오른쪽 앞 홈줄 사이(u = LAMP_U)에 앞에서 뒤로 한 줄 (첫 조건이 앞쪽)
// 가운데 손잡이(그림 273~285, 585~606)와 뒤쪽 작은 상자(431~464, 485~510)를 비켜 v ±36 안에 둠
export const LAMP_U = 69.7;
export const LAMP_SPAN = 36;
export function lampPoints(count) {
  if (count <= 1) return [planePoint(LAMP_U, 0)];
  const step = (LAMP_SPAN * 2) / (count - 1);
  return Array.from({ length: count }, (_, i) => planePoint(LAMP_U, LAMP_SPAN - i * step));
}

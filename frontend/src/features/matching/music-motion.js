// 듣는 카드의 움직임 계산 (NSU-90). 화면 그리기와 떨어진 순수 함수만 둔다 (use-music-motion.js가 씀)
// - 음파 막대: 들리는 소리 크기(level)를 따라 커지고, 소리가 그치면 천천히 줄어든다
//   가운데 막대가 먼저 움직이고 바깥 막대가 조금 늦게 따라와서 소리가 퍼져 나가는 것처럼 보인다

// 소리 크기를 화면에 보일 값으로: 커질 때는 바로, 작아질 때는 decay 비율로 천천히
export function followLevel(prev, target, decay = 0.9) {
  const next = Math.max(Number(target) || 0, (Number(prev) || 0) * decay);
  return Math.min(1, Math.max(0, next));
}

// 막대 index가 가운데에서 몇 프레임 늦게 따라오는지
export function rippleLag(index, count, spread = 0.6) {
  if (count <= 1) return 0;
  return Math.round(Math.abs(index - (count - 1) / 2) * spread);
}

// 실제 음원을 재생할 때의 움직임 (NSU-269). 다른 주소(S3)의 음원은 브라우저가 분석을 막아(CORS) 소리 크기를 잴 수 없다.
// 그래서 재생 위치(초)로 박자 모양의 크기를 만든다: 박마다 솟았다가 줄어들고, 마디의 첫 박이 가장 크다.
// 실제 소리의 리듬이 아니라 '재생 중'을 보이는 꾸밈이다. 값은 use-music-motion.js의 배율(GAIN)을 곱해 0~1이 된다
export const PULSE_BPM = 120;
export function playbackPulse(seconds, bpm = PULSE_BPM) {
  if (!Number.isFinite(seconds) || seconds < 0 || !(bpm > 0)) return 0;
  const beat = 60 / bpm;
  const n = Math.floor(seconds / beat);
  const phase = (seconds - n * beat) / beat; // 박 안의 위치 0~1
  const accent = n % 4 === 0 ? 1 : n % 2 === 0 ? 0.75 : 0.6;
  return 0.06 + 0.32 * accent * Math.exp(-phase * 5);
}

// 막대 하나의 세로 비율 (0.08~1). height: 막대 모양 높이(waveBars 0.25~1)
export const BAR_REST = 0.08;
export function barScale(level, height) {
  const value = BAR_REST + (Number(level) || 0) * (Number(height) || 0) * (1 - BAR_REST);
  return Math.min(1, Math.max(BAR_REST, value));
}

// 결과 턴테이블의 유리 CD 둘레 막대 (NSU-277). 듣는 동안 막대가 소리 크기를 따라 위아래로 늘었다 줄었다 한다
// 둘레를 따라 조금씩 늦게 따라와서 소리가 CD를 한 바퀴 도는 것처럼 보인다
// ringLag: 막대 index(둘레 시계 방향 순서)가 첫 막대보다 몇 프레임 늦게 따라오는지 (0~maxLag)
export function ringLag(index, count, maxLag = 24) {
  if (count <= 1) return 0;
  return Math.round((Math.min(Math.max(0, index), count - 1) / (count - 1)) * maxLag);
}

// 막대 하나의 세로 비율 (0.7~1.35). 멈춘 모양(1)보다 작게도 크게도 된다. height: 막대마다 정한 흔들림 크기 0~1
export const CD_BAR_MIN = 0.7;
export const CD_BAR_MAX = 1.35;
export function cdBarScale(level, height) {
  const value = CD_BAR_MIN + (Number(level) || 0) * (0.4 + 0.6 * (Number(height) || 0)) * (CD_BAR_MAX - CD_BAR_MIN);
  return Math.min(CD_BAR_MAX, Math.max(CD_BAR_MIN, value));
}

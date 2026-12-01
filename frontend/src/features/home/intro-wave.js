// 홈 02 구간의 음파 경계 (NSU-183, track-intro.jsx)
// 왼쪽 조각과 오른쪽 사진 사이의 사선 위에 소리 막대(음파 그림)를 늘어놓습니다.
// 막대는 사선에 수직으로 놓이고, 가운데가 길고 위·아래 끝은 짧은 점처럼 줄어듭니다.
// 좌표는 무대(.intro-stage)의 픽셀 기준이라, 무대 크기가 바뀌면 다시 계산합니다(ResizeObserver).

// 사진 틀의 왼쪽 끝: 화면 폭의 38.9%(1440px에서 560px), 좁아도 540px보다 왼쪽으로 가지 않음
// track-intro.css의 --intro-photo-left와 같은 값
export function photoLeft(width) {
  return Math.max(width * 0.389, 540);
}

// 막대마다 다르지만 매번 같은 값 (0 이상 1 미만). 새로고침해도 음파 모양이 그대로이게 Math.random을 쓰지 않음
function noise(i, seed) {
  const v = Math.sin(i * 12.9898 + seed * 78.233) * 43758.5453;
  return v - Math.floor(v);
}

const round = (n) => Math.round(n * 10) / 10;

// 사선(위: 사진 틀 폭의 22.7% 지점 → 아래: 사진 틀 왼쪽 끝)과 그 위의 막대들
// - angle: 막대 묶음을 사선 방향으로 돌리는 각도(도). 묶음 안에서는 y축이 사선을 따라 내려감
// - bars[i].y: 사선을 따라 내려간 거리, length: 막대 길이(사선에 수직)
// - bars[i].duration·delay·low: 움직임(길이가 low배까지 줄었다 늘어남)이 막대마다 어긋나게
export function waveBars(width, height, { gap = 11, maxRatio = 0.13 } = {}) {
  const bottom = photoLeft(width);
  const top = bottom + (width - bottom) * 0.227;
  const length = Math.hypot(top - bottom, height);
  const angle = (Math.atan2(top - bottom, height) * 180) / Math.PI;
  const maxLength = height * maxRatio;
  const count = Math.floor(length / gap);
  const bars = [];
  for (let i = 0; i <= count; i += 1) {
    const t = i / count;
    // 끝으로 갈수록 짧게 (위·아래 끝은 점처럼)
    const taper = Math.sin(Math.PI * t) ** 0.6;
    // 큰 덩어리 몇 개가 이어지는 모양
    const swell = 0.45 + 0.55 * Math.abs(Math.sin(2 * Math.PI * 2.3 * t + 0.8));
    const jitter = 0.55 + 0.45 * noise(i, 1);
    bars.push({
      y: round(i * gap),
      length: round(Math.max(4, maxLength * taper * swell * jitter)),
      duration: round(0.9 + 0.9 * noise(i, 2)),
      delay: round(-1.5 * noise(i, 3)),
      low: round(0.3 + 0.35 * noise(i, 4)),
    });
  }
  return { x: round(top), angle: round(angle), length: round(length), bars };
}

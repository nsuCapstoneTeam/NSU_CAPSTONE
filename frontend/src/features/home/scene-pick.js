// 홈 03 매칭에서 지금 장면을 고르는 규칙 (NSU-275)
// 글 블록(.tt-step-body)의 윗변이 화면의 SCENE_LINE 선을 넘은 것 중 마지막 장면을 지금 장면으로 봅니다.
// 글이 화면에 들어온 뒤에 그림이 바뀌고, 빠르게 내려 중간 장면을 건너뛰어도 지금 위치로 바로 맞춰집니다.

// 화면 위에서부터 60% 선
export const SCENE_LINE = 0.6;

// tops: 장면 순서대로 글 블록 윗변의 화면 위치(px), line: 기준선 위치(px)
// 기준선을 넘은 블록이 없으면 첫 장면(0)
export function pickScene(tops, line) {
  let scene = 0;
  tops.forEach((top, i) => {
    if (Number.isFinite(top) && top <= line) scene = i;
  });
  return scene;
}

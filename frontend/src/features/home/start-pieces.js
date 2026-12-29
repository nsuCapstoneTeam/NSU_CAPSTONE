// 홈 04 시작하기 (NSU-274): 사진 두 조각을 고를 때의 규칙
// 화면 그리기와 나눠 두어 node --test로 확인합니다. (start-pieces.test.js)

// 마우스를 이만큼 올려 두면 그 역할 화면이 사각형으로 펼쳐짐 (진행 선도 같은 시간 동안 차오름)
export const DWELL_MS = 3000;

// 두 역할. 아티스트가 왼쪽, 행사 관계자가 오른쪽
export const ROLES = ['artist', 'organizer'];

const NONE = { active: false, lift: false, video: false, dwell: false };

// 조각에 마우스를 올리거나 버튼에 키보드 초점이 왔을 때 무엇을 할지
// - input: 'mouse' | 'keyboard' | 'touch' | 'pen'
// - wide: 넓은 화면(조각 두 장이 나란히 놓일 때)
// - reduce: 움직임 줄이기 설정
// 반환값
// - active: 테두리를 밝히고 다른 조각을 어둡게 함
// - lift: 조각이 떠오르며 커짐
// - video: 영상 재생
// - dwell: 진행 선이 차오르고 다 차면 펼쳐짐 (마우스만. 키보드 초점은 저절로 펼치지 않음)
export function previewMode({ input, wide, reduce }) {
  if (!wide || input === 'touch' || input === 'pen') return NONE;
  if (reduce) return { ...NONE, active: true };
  return { active: true, lift: true, video: true, dwell: input === 'mouse' };
}

// 펼친 화면의 영상을 조각 영상과 같은 장면에서 이어 가기 위한 시작 시각(초)
// 조각 영상을 아직 불러오지 않았거나 길이를 모르면 처음부터
export function resumeAt({ time, duration }) {
  if (!Number.isFinite(time) || !Number.isFinite(duration) || duration <= 0) return 0;
  return Math.min(Math.max(time, 0), duration) % duration;
}

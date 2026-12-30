// 홈 04 시작하기 (NSU-274): 사진 두 조각을 고를 때의 규칙
// 화면 그리기와 나눠 두어 node --test로 확인합니다. (start-pieces.test.js)

// 마우스를 이만큼 올려 두면 그 역할 화면이 사각형으로 펼쳐짐 (진행 선도 같은 시간 동안 차오름)
export const DWELL_MS = 3000;

// 두 역할. 아티스트가 왼쪽, 행사 관계자가 오른쪽
export const ROLES = ['artist', 'organizer'];

// 펼친 화면의 '가입하면 이어지는 3단계' 영상 (assets/home-start/03, 04). 체험 모드의 실제 화면을 녹화함
// 영상은 장면마다 3초씩(마지막 장면은 3.25초) 이어 붙였고, 아래 글은 영상의 지금 장면과 맞춰 바뀜
export const STEP_SECONDS = 3;
export const STEPS = {
  artist: ['곡과 공연 가능한 날을 올려요', '조건이 맞는 행사에 추천돼요', '섭외 요청을 받아요'],
  organizer: ['원하는 음악 조건을 골라요', '추천 곡을 듣고 비교해요', '섭외 요청을 보내요'],
};

// 영상 재생 시각(초) → 지금 단계 번호(0~2). 모르는 값이면 첫 단계
export function stepAt(time) {
  if (!Number.isFinite(time) || time < 0) return 0;
  return Math.min(2, Math.floor(time / STEP_SECONDS));
}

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

// 펼친 화면을 열 수 있는지: 넓은 화면이고 움직임 줄이기가 꺼져 있을 때만 (track-start.css가 그 밖에서는 펼친 화면을 숨김)
// 화면 폭이나 움직임 줄이기 설정이 바뀌어 false가 되면 열려 있던 화면도 닫음
export function canExpand({ wide, reduce }) {
  return Boolean(wide) && !reduce;
}

// 펼친 화면 아래 안내: 마우스로 열었으면 마우스, 키보드로 열었으면 Esc
export function backHint(openedBy) {
  return openedBy === 'keyboard' ? 'Esc를 누르면 이전 화면으로 돌아갑니다' : '마우스를 치우면 이전 화면으로 돌아갑니다';
}

// 펼친 화면의 영상을 조각 영상과 같은 장면에서 이어 가기 위한 시작 시각(초)
// 조각 영상을 아직 불러오지 않았거나 길이를 모르면 처음부터
export function resumeAt({ time, duration }) {
  if (!Number.isFinite(time) || !Number.isFinite(duration) || duration <= 0) return 0;
  return Math.min(Math.max(time, 0), duration) % duration;
}

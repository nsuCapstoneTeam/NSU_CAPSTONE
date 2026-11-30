// 홈 화면의 다섯 구간. Figma "할래말래 홈 v3"의 01 HOME · 02 소개 · 03 매칭 · 04 시작하기에
// 로드맵 구간(NSU-187, Figma '홈 로드맵 + 03 스크롤')을 02와 03 사이에 넣었습니다.
// id: 각 구간 section의 id
// key: 지금 구간을 CSS에 알려 주는 이름 (.stage-home[data-active-track='…'], home-stage.css).
//      구간이 늘어도 번호가 밀리지 않게 이름으로 씁니다.
// photo: 이 구간에서 뒤쪽 무대에 보일 사진 번호 (stage-photo-list.js)
export const TRACKS = [
  { id: 'home-track-home', key: 'home', photo: 0 },
  { id: 'home-track-intro', key: 'intro', photo: 1 },
  { id: 'home-track-roadmap', key: 'roadmap', photo: 0 },
  { id: 'home-track-matching', key: 'matching', photo: 2 },
  { id: 'home-track-start', key: 'start', photo: 3 },
];

// 구간 이름 → 번호 (없으면 -1)
export function trackIndex(key) {
  return TRACKS.findIndex((track) => track.key === key);
}

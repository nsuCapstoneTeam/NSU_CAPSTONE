// 체험 모드의 내 곡 (이 탭의 메모리, 새로고침하면 처음으로). 곡 올리기(NSU-200)와 저작권 등록 정보 화면(NSU-199)이 같이 쓴다
// 값은 서버 응답 모양(계약 docs/api/04_music.md §1.1) 그대로 둔다. 예시 곡과 예시 등록부는 지어낸 것이다
const at = (minutesAgo) => new Date(Date.now() - minutesAgo * 60000).toISOString();
const seed = (musicId, title, minutesAgo) => ({
  musicId,
  title,
  isCover: false,
  isOwnComposition: true,
  hasThirdPartyRights: false,
  isCollectivelyManaged: false,
  rights: { basis: 'DECLARED', isRegistrationMatched: false, registrySource: null, isSuspended: false },
  audioStatus: 'ACTIVE',
  createdAt: at(minutesAgo),
});

const songs = new Map([
  ['demo-music-1', seed('demo-music-1', '봄비', 120)],
  ['demo-music-2', seed('demo-music-2', '여름밤', 60)],
]);

// 체험판 예시 등록부: 등록번호 한 건. 제호가 '봄비'인 곡에 내면 일치, 다른 곡에 내면 불일치
export const DEMO_REGISTRY = { registrationNumber: 'DEMO-2026-0001', title: '봄비' };

// 내 곡 (최근에 올린 순)
export const demoSongs = () => [...songs.values()].sort((a, b) => b.createdAt.localeCompare(a.createdAt));
export const demoSong = (musicId) => songs.get(musicId) ?? null;
export function saveDemoSong(song) {
  songs.set(song.musicId, song);
  return song;
}

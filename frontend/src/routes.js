// 화면 이름 ↔ 주소 (NSU-119)
// 화면 전환은 app.jsx의 page 상태로 하되, 화면마다 주소를 붙여서
// 브라우저 뒤로 가기·앞으로 가기·새로고침·주소 공유가 되게 합니다. (라우터 라이브러리 없이 History API만 씀)
// 배포 서버는 모든 주소에 index.html을 돌려줘야 합니다 (Vercel: frontend/vercel.json).

// 화면 이름 → 주소
export const ROUTES = {
  home: '/',
  match: '/match',
  events: '/events',
  board: '/board',
  mypage: '/mypage',
  'artist-login': '/login',
  'organizer-login': '/login/organizer',
  'auth-required': '/login-required',
  'signup-role': '/signup',
  'artist-signup': '/signup/artist',
  'organizer-signup': '/signup/organizer',
  'signup-complete': '/signup/complete',
  // 개인정보 처리방침 (NSU-212): 로그인 없이 열림. 시연 배너와 가입 화면이 새 탭으로 엶
  privacy: '/privacy',
};

// 브라우저 탭·방문 기록에 보일 화면 이름
const TITLES = {
  match: '아티스트 매칭',
  events: '행사 찾기',
  board: '자유게시판',
  mypage: '마이페이지',
  'artist-login': '아티스트 로그인',
  'organizer-login': '행사 관계자 로그인',
  'auth-required': '로그인 필요',
  'signup-role': '회원가입',
  'artist-signup': '아티스트 회원가입',
  'organizer-signup': '행사 관계자 회원가입',
  'signup-complete': '가입 완료',
  privacy: '개인정보 처리방침',
  'event-detail': '행사 상세',
  'music-copyright': '저작권 등록 정보',
  'artist-trust': '아티스트 확인 항목',
};

// 행사 상세 (NSU-197): /events/{eventId}. 행사 목록 API가 아직 없어(NSU-191) 주소에 담은 ID로 엽니다.
// 화면 이름은 'event-detail'이고, 주소는 ID가 있어야 만들 수 있어 ROUTES 표 밖에 둡니다.
const EVENT_DETAIL = /^\/events\/([^/]+)\/?$/;

// 주소에서 ID 한 칸을 꺼냄. 그 화면의 주소가 아니면 null. ID는 해석하지 않고 그대로 넘깁니다(형식은 서버가 400으로 판정)
function idOf(pattern, pathname) {
  const match = pattern.exec(`/${String(pathname).split(/[?#]/)[0].replace(/^\/+/, '')}`);
  if (!match) return null;
  try {
    return decodeURIComponent(match[1]) || null;
  } catch {
    return match[1];
  }
}

// 주소 → 행사 ID. 행사 상세 주소가 아니면 null
export const eventIdOf = (pathname = '') => idOf(EVENT_DETAIL, pathname);

// 행사 ID → 행사 상세 주소
export const eventDetailPath = (eventId) => `/events/${encodeURIComponent(eventId)}`;

// 곡 저작권 등록 정보 (NSU-199): /mypage/music/{musicId}/copyright. 시연 대본처럼 주소에 담은 곡 ID로 엽니다
const MUSIC_COPYRIGHT = /^\/mypage\/music\/([^/]+)\/copyright\/?$/;

// 주소 → 곡 ID. 저작권 등록 정보 주소가 아니면 null
export const musicIdOf = (pathname = '') => idOf(MUSIC_COPYRIGHT, pathname);

// 곡 ID → 저작권 등록 정보 주소
export const musicCopyrightPath = (musicId) => `/mypage/music/${encodeURIComponent(musicId)}/copyright`;

// 아티스트 확인 항목 (NSU-198): /artists/{artistId}/trust. 아티스트를 찾는 화면용 API가 없어 주소에 담은 ID로 엽니다
const ARTIST_TRUST = /^\/artists\/([^/]+)\/trust\/?$/;

// 주소 → 아티스트 ID. 아티스트 확인 항목 주소가 아니면 null
export const artistIdOf = (pathname = '') => idOf(ARTIST_TRUST, pathname);

// 아티스트 ID → 아티스트 확인 항목 주소
export const artistTrustPath = (artistId) => `/artists/${encodeURIComponent(artistId)}/trust`;

// 주소에 ID가 들어가는 화면. 화면 이름 → { 주소 모양, ID → 주소 }
const ID_PAGES = {
  'event-detail': { pattern: EVENT_DETAIL, path: eventDetailPath },
  'music-copyright': { pattern: MUSIC_COPYRIGHT, path: musicCopyrightPath },
  'artist-trust': { pattern: ARTIST_TRUST, path: artistTrustPath },
};
export const hasRouteId = (page) => Object.hasOwn(ID_PAGES, page);

// 그 화면의 주소에서 ID를 꺼냄. ID가 없는 화면이거나 주소가 다르면 null
export const routeIdOf = (page, pathname = '') => (hasRouteId(page) ? idOf(ID_PAGES[page].pattern, pathname) : null);

// 화면 이름과 ID → 주소. ID가 없는 화면이거나 ID가 비었으면 보통 주소
export const pathWithId = (page, id) => (hasRouteId(page) && id ? ID_PAGES[page].path(id) : pathOf(page));

// 주메뉴에서 강조할 메뉴: 메뉴에 없는 화면은 속한 메뉴로 (행사 상세 → 행사 찾기, 저작권 등록 정보 → 마이페이지, 아티스트 확인 항목 → 아티스트 매칭)
const NAV_PARENT = { 'event-detail': 'events', 'music-copyright': 'mypage', 'artist-trust': 'match' };
export const navPageOf = (page) => (Object.hasOwn(NAV_PARENT, page) ? NAV_PARENT[page] : page);

// 주소를 직접 열거나 새로고침했을 때 바로 보여 주지 않는 화면 (가입 직후에만 의미가 있음) → 홈으로
const NOT_ON_LOAD = new Set(['signup-complete']);

// 표에 직접 적힌 이름인지 ('toString'처럼 객체가 물려받은 이름은 아님)
const has = (table, key) => Object.hasOwn(table, key);

// 화면 이름 → 주소. 모르는 이름이면 '/'
export const pathOf = (page) => (has(ROUTES, page) ? ROUTES[page] : '/');

// 주소 → 화면 이름. 끝의 '/'와 대소문자는 무시하고, 모르는 주소면 'home'
// onLoad: 처음 열거나 새로고침한 경우 (가입 완료처럼 흐름 중간 화면은 홈으로)
export function pageOf(pathname = '/', { onLoad = false } = {}) {
  const idPage = Object.keys(ID_PAGES).find((name) => routeIdOf(name, pathname));
  if (idPage) return idPage;
  const path = `/${String(pathname).toLowerCase().split(/[?#]/)[0].replace(/^\/+|\/+$/g, '')}`;
  const page = Object.keys(ROUTES).find((key) => ROUTES[key] === path) ?? 'home';
  return onLoad && NOT_ON_LOAD.has(page) ? 'home' : page;
}

// 브라우저 탭 제목: '행사 찾기 · CLAP SOUND', 홈은 'CLAP SOUND'
export const titleOf = (page) => (has(TITLES, page) ? `${TITLES[page]} · CLAP SOUND` : 'CLAP SOUND');

// 앱 안의 다른 주소로 이동 (링크 클릭용): 주소를 바꾸고 app.jsx의 뒤로 가기 처리(popstate)가 그 화면을 보이게 한다.
// 새 탭·새 창(가운데 클릭, Ctrl·Cmd 클릭)은 브라우저에 맡긴다
export function openInApp(event, path) {
  if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
  event.preventDefault();
  window.history.pushState({}, '', path);
  window.dispatchEvent(new PopStateEvent('popstate'));
}

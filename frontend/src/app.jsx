import { lazy, Suspense, useEffect, useEffectEvent, useRef, useState } from 'react';
import brandMark from './assets/clap-sound-mark.svg';
import brandMarkDark from './assets/clap-sound-mark-dark.svg';
import teamLogo from './assets/hallaemallae-logo.png';
import { INITIAL_PROFILE, INITIAL_POSTS } from './data/demo-data.js';
import useStoredState from './hooks/use-stored-state.js';
import { hasRouteId, navPageOf, pageOf, pathWithId, routeIdOf, titleOf } from './routes.js';
import { startupLink } from './features/external-accounts/startup-link.js';
import { boardDraft } from './features/board/board-draft.js';
// 모바일 본인확인 창에서 돌아온 주소를 첫 화면을 정하기 전에 /mypage로 바꿈 (NSU-149)
import './features/identity-verification/identity-return.js';
import './app.css';
import useAuthSession from './features/auth/use-auth-session.js';
import { authSession, pageAfterLogin, profileForSession, quickLoginUserId } from './features/auth/auth-session.js';

import Icon from './components/common/icon.jsx';
import MainNav from './components/common/main-nav.jsx';
import PageLoading from './components/common/page-loading.jsx';
import PageLoadBoundary from './components/common/page-load-boundary.jsx';
import DemoBanner from './components/common/demo-banner.jsx';
import Home from './features/home/home-page.jsx';
import SignUpComplete from './features/auth/pages/sign-up-complete-page.jsx';
import { STATUS_VALUES as SCHEDULE_STATUSES } from './features/my-page/availability.js';
import useMyEvents from './features/events/use-my-events.js';
import { AUTH_API_MODE } from './features/auth/api/auth-api.js';
import { isSavedArtistList } from './features/my-page/saved-artists.js';
import { useSavedArtists } from './features/my-page/use-saved-artists.js';

// 저장소에서 읽은 값이 올바른 형식인지 확인하는 함수들 (형식이 틀리면 초기값 사용)
const arrayValue = (value) => Array.isArray(value);
const profileValue = (value) =>
  value &&
  typeof value.name === 'string' &&
  ['artist', 'organizer'].includes(value.role);

// 로그인·가입 진행 중인 화면. 이 화면들 사이를 오가는 동안에는
// 로그인 후 돌아갈 화면(returnTo)을 기억합니다.
const LOGIN_FLOW_PAGES = [
  'auth-required',
  'artist-login',
  'organizer-login',
  'signup-role',
  'artist-signup',
  'organizer-signup',
  'signup-complete',
];

// 앱 전체: 현재 화면(page) 전환, 공유 상태(테마·프로필·로그인·게시글·일정·관심 목록), 공통 헤더·푸터
// 화면별로 나눠 불러오기 (NSU-182): 홈은 첫 화면이라 바로 넣고, 나머지는 처음 열 때 코드를 받아 옴
// 가입 완료(SignUpComplete)는 바로 넣음: 새로고침하면 홈으로 가는 화면이라(routes.js NOT_ON_LOAD)
// 코드를 받지 못했을 때 [다시 시도]로 돌아올 수 없음
const Matching = lazy(() => import('./features/matching/matching-page.jsx'));
const EventSearch = lazy(() => import('./features/event-search/event-search-page.jsx'));
const EventDetailPage = lazy(() => import('./features/event-search/event-detail-page.jsx'));
const CopyrightPage = lazy(() => import('./features/music-copyright/copyright-page.jsx'));
const TrustProfilePage = lazy(() => import('./features/trust-profile/trust-profile-page.jsx'));
const Board = lazy(() => import('./features/board/board-page.jsx'));
const MyPage = lazy(() => import('./features/my-page/my-page.jsx'));
// 두 역할 로그인 화면은 한 묶음으로 불러옴. 동전 뒤집기로 역할을 바꿀 때 불러오는 중 표시가 끼지 않게 (login-page.jsx, NSU-276)
const LoginPage = lazy(() => import('./features/auth/components/login-page.jsx'));
const SignupRoleSelect = lazy(() => import('./features/auth/components/signup-role-select.jsx'));
const ArtistSignUp = lazy(() => import('./features/auth/pages/artist-sign-up-page.jsx'));
const OrganizerSignUp = lazy(() => import('./features/auth/pages/organizer-sign-up-page.jsx'));
const AuthRequired = lazy(() => import('./features/auth/pages/auth-required-page.jsx'));
const PrivacyPage = lazy(() => import('./features/auth/pages/privacy-page.jsx'));

// 주 메뉴 [화면 key, 이름]
const NAV_ITEMS = [
  ['home', '홈'],
  ['match', '아티스트 매칭'],
  ['events', '행사 찾기'],
  ['board', '자유게시판'],
  ['mypage', '마이페이지'],
];

export default function App() {
  // 현재 화면 이름 (라우터 라이브러리 대신 상태로 전환)
  // 처음에는 주소로 정함 (/events로 열면 행사 찾기). 이후에는 navigate()가 화면과 주소를 함께 바꿈 (NSU-119)
  const [page, setPage] = useState(() => pageOf(window.location.pathname, { onLoad: true }));
  // 주소에 ID가 들어가는 화면의 ID, 화면마다 따로 (routes.js ID_PAGES)
  //   행사 상세 /events/{eventId} (NSU-197), 저작권 등록 정보 /mypage/music/{musicId}/copyright (NSU-199),
  //   아티스트 확인 항목 /artists/{artistId}/trust (NSU-198)
  const [routeIds, setRouteIds] = useState(() => {
    const first = pageOf(window.location.pathname);
    const id = routeIdOf(first, window.location.pathname);
    return id ? { [first]: id } : {};
  });
  const eventId = routeIds['event-detail'] ?? null;
  const musicId = routeIds['music-copyright'] ?? null;
  const artistId = routeIds['artist-trust'] ?? null;
  // 브라우저에 저장되는 상태들. 세 번째 값은 저장 실패 여부
  const [theme, setTheme, themeError] = useStoredState(
    'hallaemallae-theme',
    'light',
    (v) => ['light', 'dark'].includes(v),
  );
  // 체험 프로필 저장값. 만든 계정의 userId를 함께 둠 (ADR demo_environment/00 §8)
  const [storedProfile, setStoredProfile, profileError] = useStoredState(
    'hm-mvp-profile-v1',
    INITIAL_PROFILE,
    profileValue,
  );
  // 로그인 세션 (NSU-94): 토큰 보관·만료·역할 이름은 auth-session.js가 맡음
  const { session, login, logout: endSession, startDemo, cancelPendingLogin, storageError: sessionError } =
    useAuthSession();
  // 화면에 넘기는 프로필: 저장값이 지금 계정 것일 때만 저장값, 아니면 초기값.
  // 같은 브라우저에서 다음 계정이 앞 사람의 이름·프로필을 보지 않게 함
  const profile = profileForSession(session, storedProfile, INITIAL_PROFILE);
  // 마이페이지에서 프로필을 고침: 지금 보이는 프로필을 바탕으로 고치고 지금 계정의 userId를 붙여 저장
  function setProfile(next) {
    return setStoredProfile((current) => {
      const shown = profileForSession(session, current, INITIAL_PROFILE);
      const value = typeof next === 'function' ? next(shown) : next;
      return { ...value, userId: session?.userId };
    });
  }
  const [posts, setPosts, postsError] = useStoredState(
    'hm-mvp-posts-v1',
    INITIAL_POSTS,
    (v) =>
      arrayValue(v) &&
      v.every(
        (p) => p && typeof p.title === 'string' && typeof p.body === 'string',
      ),
  );
  const [schedules, setSchedules, scheduleError] = useStoredState(
    'hm-mvp-schedules-v1',
    [],
    (v) =>
      arrayValue(v) &&
      v.every(
        (s) =>
          s &&
          typeof s.date === 'string' &&
          typeof s.start === 'string' &&
          typeof s.end === 'string' &&
          // 상태(ART-029)는 예전 일정에 없을 수 있으므로 있을 때만 확인
          (s.status === undefined || SCHEDULE_STATUSES.includes(s.status)),
      ),
  );
  // 행사 관계자 '내 행사' 목록 (NSU-56·NSU-125): 서버 모드는 행사 API, 체험 모드는 이 브라우저.
  // 서버 모드에서는 로그인한 행사 관계자일 때만 불러오고, 계정이 바뀌면 다시 불러옴
  const myEvents = useMyEvents({
    enabled: AUTH_API_MODE !== 'server' || session?.role === 'organizer',
    owner: session?.userId ?? session?.role ?? null,
  });
  // 관심 아티스트 id 목록 (추천 결과에만 있는 아티스트도 저장되므로 형식만 확인, NSU-139)
  const [saved, setSaved, savedError] = useStoredState('hm-mvp-saved-v1', [], isSavedArtistList);
  // search: 즉시 추천 상태(고르던 조건·진행 중 검색·마지막 결과, 계정별, NSU-126), notice: 화면 위 알림 문구
  const [search, setSearch] = useState(null);
  // 즉시 추천의 로그인 세션 번호: 로그인·로그아웃마다 올려 앞 세션의 조건·결과·늦은 응답을 쓰지 않게 함 (NSU-126)
  const [searchSession, setSearchSession] = useState(0);
  function resetSearch() {
    setSearch(null);
    setSearchSession((n) => n + 1);
  }
  // 마이페이지를 열 때 처음 보여 줄 탭 (보통 프로필). 외부 계정 연결에서 돌아왔으면 작업물
  const [myPageTab, setMyPageTab] = useState(() => startupLink.peek()?.tab ?? 'profile');
  const [notice, setNotice] = useState('');
  // 관심 아티스트 (NSU-260): 서버 모드는 관심 아티스트 API(행사 관계자만), 체험 모드는 브라우저 값(hm-mvp-saved-v1)
  const savedArtists = useSavedArtists({
    enabled: session?.role === 'organizer',
    account: session?.userId ?? null,
    demoSaved: saved,
    setDemoSaved: setSaved,
    notify: setNotice,
  });
  // 로그인이 필요한 화면에서 로그인하러 갔다면, 로그인 후 그 화면으로 돌아감
  const [returnTo, setReturnTo] = useState(null);
  // 화면 전환 시 포커스를 옮길 본문 영역
  const mainRef = useRef(null);
  // 테마를 <html data-theme>에 반영해 CSS 색상 변수 전환
  useEffect(() => {
    document.documentElement.dataset.theme = theme;
  }, [theme]);
  // 상단 메뉴를 숨기는 로그인 화면
  const isLoginScreen = page === 'artist-login' || page === 'organizer-login';
  // 탭 제목을 화면에 맞춤 (브라우저 방문 기록에도 화면 이름이 보임)
  useEffect(() => {
    document.title = titleOf(page);
  }, [page]);
  // 로그아웃하거나 로그인이 끝나면 보내던 게시글의 작성 키를 버림 (게시판 계약 §5, NSU-264)
  const signedIn = Boolean(session);
  useEffect(() => {
    if (!signedIn) boardDraft.discard();
  }, [signedIn]);
  // 화면만 바꿈: 로그인 흐름 밖으로 나가면 돌아갈 화면을 잊고, 맨 위로 스크롤 후 본문에 포커스
  function showPage(next) {
    if (!LOGIN_FLOW_PAGES.includes(next)) setReturnTo(null);
    // 화면이 바뀌면 아직 오지 않은 로그인 응답은 버림 (auth-session.js 로그인 세대).
    // 로그인 화면끼리 이동(브라우저 뒤로 가기로 다른 역할 로그인 화면)도 포함. 성공한 로그인은 이동 전에 이미 저장됨
    cancelPendingLogin();
    setMyPageTab('profile');
    setPage(next);
    setNotice('');
    window.scrollTo({ top: 0, behavior: 'instant' });
    // preventScroll: 포커스를 옮겨도 화면이 헤더 아래로 밀려 내려가지 않게 함 (무대 배경 화면에서 발생)
    setTimeout(() => mainRef.current?.focus({ preventScroll: true }), 0);
  }
  // 화면 전환: 화면을 바꾸고 주소도 함께 바꿈 (브라우저 방문 기록에 한 칸 추가)
  // replace: 지금 기록을 바꿔 끼움 (로그인을 마친 뒤 뒤로 가기로 로그인 폼에 돌아가지 않게)
  // 화면만 바꾸고 로그인 상태는 건드리지 않음 (가입을 마치면 그때 예전 로그인이 끝남: profileAfterSignUp)
  function navigate(next, { replace = false } = {}) {
    showPage(next);
    // ID가 들어가는 화면은 그 화면의 ID로 주소를 만듦 (로그인을 마치고 돌아올 때도 같은 행사·곡·아티스트)
    const path = pathWithId(next, routeIds[next]);
    // 같은 화면을 다시 누르면 기록을 늘리지 않음
    if (replace || window.location.pathname === path) window.history.replaceState({ page: next }, '', path);
    else window.history.pushState({ page: next }, '', path);
  }
  // 마이페이지의 한 탭으로 (행사 상세 [지원하기] 칸의 본인확인·프로필·섭외 요청 안내, NSU-265)
  // navigate가 탭을 프로필로 되돌리므로 그 뒤에 고름
  function openMyPageTab(tab) {
    navigate('mypage');
    setMyPageTab(tab);
  }
  // 브라우저 뒤로·앞으로 가기: 바뀐 주소의 화면을 보여 줌
  // 기록을 따라 움직이는 것뿐이라 로그아웃 같은 부수 효과는 없음 (가입 화면으로 돌아가도 로그인 유지)
  const onHistoryMove = useEffectEvent(() => {
    const next = pageOf(window.location.pathname);
    // ID가 들어가는 화면끼리 오가면 화면 이름은 같아도 ID가 바뀜 (다른 행사·곡·아티스트). ID가 실제로 바뀔 때만 화면을 새로 보임
    const nextId = routeIdOf(next, window.location.pathname);
    const idChanged = hasRouteId(next) && next === page && nextId !== routeIds[next];
    if (nextId) setRouteIds((ids) => ({ ...ids, [next]: nextId }));
    // 같은 화면 안의 이동(본문 바로가기 링크 #main-content 등)은 무시
    if (next !== page || idChanged) showPage(next);
  });
  useEffect(() => {
    // 처음 연 주소를 정리 (모르는 주소·가입 완료는 홈 주소로)
    const first = pageOf(window.location.pathname, { onLoad: true });
    const firstPath = pathWithId(first, routeIdOf(first, window.location.pathname));
    window.history.replaceState({ page: first }, '', firstPath + window.location.hash);
    // 화면이 바뀔 때 직접 맨 위로 올리므로, 브라우저가 예전 스크롤 위치로 옮기지 않게 함
    window.history.scrollRestoration = 'manual';
    window.addEventListener('popstate', onHistoryMove);
    return () => window.removeEventListener('popstate', onHistoryMove);
  }, []);
  // 로그인을 마친 뒤: 프로필에 이름·역할 반영 → 돌아갈 화면(없으면 마이페이지)으로 이동
  // roleChanged: 로그인한 화면과 계정 역할이 달라 계정 역할로 들어감 (NSU-94 결정 2026-10-08)
  function finishLogin(nextSession, { roleChanged = false } = {}) {
    resetSearch();
    // 같은 계정이면 저장한 프로필을 이어 쓰고, 다른 계정이면 그 계정의 초기 프로필로 시작
    setStoredProfile((current) => {
      const shown = profileForSession(nextSession, current, INITIAL_PROFILE);
      return { ...shown, name: nextSession.name || shown.name, role: nextSession.role, userId: nextSession.userId };
    });
    navigate(pageAfterLogin(returnTo, nextSession.role), { replace: true });
    // 환영 알림은 띄우지 않음. 로그인한 화면과 계정 역할이 다를 때만 어느 역할로 들어갔는지 알림
    if (roleChanged) {
      const roleName = nextSession.role === 'organizer' ? '행사 관계자' : '아티스트';
      setNotice(`${roleName} 계정이라 ${roleName}로 로그인했어요.`);
    }
  }
  // 이메일 로그인 (로그인 화면의 폼). 실패하면 오류를 던져 폼이 문구를 보여 줌
  async function loginWithEmail(email, password, roleHint) {
    // 표시 이름은 저장값이 이 계정 것일 때만 씀 (auth-session.js displayName)
    const result = await login(email, password, { roleHint, profile: storedProfile });
    finishLogin(result.session, { roleChanged: result.roleChanged });
  }
  // 개발용 빠른 로그인 (체험 모드에서만). 역할별 고정 userId라 앞 계정의 프로필이 나오지 않음
  function quickLogin(next) {
    const demo = { ...next, userId: quickLoginUserId(next.role) };
    if (startDemo(demo)) finishLogin(demo);
  }
  // 가입 성공: 프로필이 새 계정 값으로 바뀌므로 예전 로그인을 같이 끝냄.
  // (세션과 프로필이 다른 계정을 가리키지 않게. 가입 화면은 프로필만 바꾸고 가입 완료 화면으로 감)
  // 가입 화면은 앞 프로필을 이어받지 않고 초기값에서 만든 프로필(가입 응답의 userId 포함)을 넘김
  function profileAfterSignUp(next) {
    endSession();
    resetSearch();
    setStoredProfile(next);
  }
  // 가입 완료 → '프로필 채우러 가기': 새 계정으로 시작
  // 체험 모드는 바로 시작, 서버 모드는 가입한 이메일로 로그인해야 토큰을 받으므로 로그인 화면으로
  function startAfterSignUp() {
    // 가입 직후라 세션이 없으므로 저장값(방금 가입한 계정)을 씀
    const next = { role: storedProfile.role, name: storedProfile.name, userId: storedProfile.userId };
    if (startDemo(next)) {
      finishLogin(next);
      return;
    }
    endSession();
    navigate(next.role === 'organizer' ? 'organizer-login' : 'artist-login');
    setReturnTo('mypage');
    setNotice('가입한 이메일과 비밀번호로 로그인해 주세요.');
  }
  // 로그아웃: 토큰과 세션을 지우고 홈으로 (프로필은 유지)
  function logout() {
    endSession();
    resetSearch();
    navigate('home');
    setNotice('로그아웃했습니다.');
  }
  return (
    <>
      {/* 키보드 사용자를 위한 본문 바로가기 링크 */}
      <a
        className="skip-link"
        href="#main-content"
      >
        본문으로 이동
      </a>
      {/* 시연 환경 배너 (NSU-212): 로그인 화면을 포함한 모든 화면에 늘 보임 */}
      <DemoBanner />
      {/* 로그인 화면은 사진 배경을 화면 맨 위까지 채우기 위해 상단 메뉴·체험판 안내를 숨김 */}
      {!isLoginScreen && (
        <>
          {/* 상단 메뉴: 로고 · 주 메뉴 · 테마 전환 · 로그인/계정 */}
          <header className="site-header">
            <div className="header-inner">
              {/* 서비스 로고: 글자가 레코드판 둘레를 채운 CLAP SOUND 마크
                  라이트 테마는 남색 원판 + 무지개빛 글자, 다크 테마는 흰 원판 + 검정 글자 (app.css) */}
              <button
                className="brand"
                onClick={() => navigate('home')}
                aria-label="CLAP SOUND 홈으로"
              >
                <img
                  className="brand-mark is-light"
                  src={brandMark}
                  alt=""
                />
                <img
                  className="brand-mark is-dark"
                  src={brandMarkDark}
                  alt=""
                />
              </button>
              {/* 주 메뉴 + 스포트라이트 (NSU-181). 비로그인 상태로 마이페이지를 누르면 로그인 안내로 이동 */}
              <MainNav
                items={NAV_ITEMS}
                current={navPageOf(page)}
                onSelect={(key) => {
                  if (key === 'mypage' && !session) {
                    navigate('auth-required');
                    setReturnTo('mypage');
                  } else {
                    navigate(key);
                  }
                }}
              />
              {/* 테마 전환 + 로그인 상태에 따라 계정 버튼 또는 로그인 버튼 */}
              <div className="header-actions">
                <button
                  className="icon-button"
                  aria-label="다크 모드"
                  aria-pressed={theme === 'dark'}
                  title={
                    theme === 'dark' ? '라이트 모드로 전환' : '다크 모드로 전환'
                  }
                  onClick={() => setTheme(theme === 'dark' ? 'light' : 'dark')}
                >
                  <Icon name={theme === 'dark' ? 'sun' : 'moon'} />
                </button>
                {session ? (
                  <div className="header-account">
                    <button className="account-chip" onClick={() => navigate('mypage')}>
                      <Icon name="user" size={17} />
                      <span>{session.name}</span>
                    </button>
                    <button className="text-button header-logout" onClick={logout}>로그아웃</button>
                  </div>
                ) : (
                  <button
                    className="primary small"
                    onClick={() => {
                      // 아티스트 확인 항목은 행사 관계자가 보는 화면이라 행사 관계자 로그인으로 (본문 로그인 버튼과 같게, CodeRabbit 리뷰)
                      navigate(page === 'artist-trust' ? 'organizer-login' : 'artist-login');
                      // 주소로 연 화면(행사 상세 등)에서 로그인하면 그 화면으로 돌아감 (위쪽 로그인 버튼도 같게, Codex 리뷰)
                      if (hasRouteId(page)) setReturnTo(page);
                    }}
                  >
                    로그인
                  </button>
                )}
              </div>
            </div>
          </header>
        </>
      )}
      {/* 저장소 사용이 막혔을 때(시크릿 모드 등) 경고 */}
      {(themeError ||
        profileError ||
        postsError ||
        scheduleError ||
        savedError ||
        sessionError) && (
        <div
          className="storage-error"
          role="alert"
        >
          브라우저 저장이 제한되어 현재 변경 내용은 새로고침하면 사라질 수
          있습니다.
        </div>
      )}
      {/* 알림 메시지 (닫기 가능) */}
      {notice && (
        <div
          className="toast"
          role="status"
        >
          <Icon
            name="check"
            size={18}
          />
          <span>{notice}</span>
          <button
            aria-label="알림 닫기"
            onClick={() => setNotice('')}
          >
            ×
          </button>
        </div>
      )}
      {/* 본문: page 값에 해당하는 화면 하나만 표시 */}
      <main
        id="main-content"
        tabIndex={-1}
        ref={mainRef}
        className={`page-container${
          page === 'home' || (page === 'match' && session?.role === 'organizer') ? ' is-stage' : ''
        }`}
      >
        {/* 화면 코드를 받는 동안 로딩 표시, 받지 못하면 다시 시도 안내 (NSU-182). 화면이 바뀌면 안내 상자를 새로 만듦 */}
        <PageLoadBoundary key={page}>
          <Suspense fallback={<PageLoading />}>
            {page === 'home' && <Home navigate={navigate} />}{' '}
            {/* 아티스트 매칭·출연료 열람은 행사 관계자(EVENT_PARTNER) 기능 (EVT-041, ART-028) */}
            {page === 'match' && session?.role === 'organizer' && (
              <Matching
                search={search}
                setSearch={setSearch}
                savedArtists={savedArtists}
                offer={{ myEvents, notify: setNotice, onAddEvent: () => openMyPageTab('events') }}
                sessionKey={`${session?.userId ?? ''}#${searchSession}`}
              />
            )}{' '}
            {/* 아티스트이거나 비로그인이면 행사 관계자 로그인 안내 */}
            {page === 'match' && session?.role !== 'organizer' && (
              <AuthRequired
                navigate={(next) => {
                  navigate(next);
                  setReturnTo('match');
                }}
                loginPage="organizer-login"
                title="행사 관계자 전용 화면이에요."
                description={
                  session
                    ? '아티스트 매칭과 출연료 정보는 행사 관계자 계정에서만 볼 수 있어요. 행사 관계자로 다시 로그인해 주세요.'
                    : '아티스트 매칭과 출연료 정보는 행사 관계자 계정에서만 볼 수 있어요. 행사 관계자로 로그인해 주세요.'
                }
              />
            )}{' '}
            {/* 회원가입 역할 선택 */}
            {page === 'signup-role' && (
              <SignupRoleSelect
                onSelect={(role) => {
                  navigate(role === 'artist' ? 'artist-signup' : 'organizer-signup');
                }}
                onBack={() => navigate('artist-login')}
                onLogin={() => navigate('artist-login')}
              />
            )}{' '}
            {/* 역할별 로그인 화면 (CD를 누르면 서로 전환) */}
            {page === 'artist-login' && (
              <LoginPage
                role="artist"
                onBack={() => navigate('home')}
                onChangeRole={(role) =>
                  navigate(role === 'organizer' ? 'organizer-login' : 'artist-login')
                }
                onSignUp={() => navigate('signup-role')}
                onLogin={loginWithEmail}
                onQuickLogin={authSession.canStartWithoutLogin ? quickLogin : undefined}
              />
            )}{' '}
            {page === 'organizer-login' && (
              <LoginPage
                role="organizer"
                onBack={() => navigate('home')}
                onChangeRole={(role) =>
                  navigate(role === 'organizer' ? 'organizer-login' : 'artist-login')
                }
                onSignUp={() => navigate('signup-role')}
                onLogin={loginWithEmail}
                onQuickLogin={authSession.canStartWithoutLogin ? quickLogin : undefined}
              />
            )}{' '}
            {/* 역할별 회원가입 → 가입 완료 */}
            {page === 'artist-signup' && (
              <ArtistSignUp
                setProfile={profileAfterSignUp}
                notify={setNotice}
                navigate={navigate}
              />
            )}{' '}
            {page === 'organizer-signup' && (
              <OrganizerSignUp
                setProfile={profileAfterSignUp}
                notify={setNotice}
                navigate={navigate}
              />
            )}{' '}
            {page === 'signup-complete' && (
              <SignUpComplete
                profile={storedProfile}
                onStart={startAfterSignUp}
                navigate={navigate}
              />
            )}{' '}
            {/* 로그인 필요 안내 (로그인 후 마이페이지로 복귀) */}
            {page === 'auth-required' && (
              <AuthRequired
                navigate={(next) => {
                  navigate(next);
                  setReturnTo('mypage');
                }}
              />
            )}{' '}
            {/* 마이페이지: 로그인했을 때만 표시 */}
            {page === 'mypage' && session && (
              <MyPage
                profile={profile}
                setProfile={setProfile}
                schedules={schedules}
                setSchedules={setSchedules}
                myEvents={myEvents}
                initialTab={myPageTab}
                savedArtists={savedArtists}
                notify={setNotice}
              />
            )}{' '}
            {page === 'mypage' && !session && (
              <AuthRequired
                navigate={(next) => {
                  navigate(next);
                  setReturnTo('mypage');
                }}
              />
            )}{' '}
            {/* 행사 찾기 (NSU-116): 공개 행사를 지역별로 보기. 지금은 누구나 볼 수 있음 (로그인 필요 여부는 팀 확정 필요) */}
            {page === 'events' && (
              <EventSearch
                notify={setNotice}
                role={session?.role ?? null}
                onLogin={() => navigate('artist-login')}
                onMyPage={openMyPageTab}
              />
            )}{' '}
            {/* 주소로 연 행사 상세 (NSU-197): 행사 API가 로그인을 요구함 (행사 API §4) */}
            {page === 'event-detail' && session && (
              <EventDetailPage
                key={eventId}
                eventId={eventId}
                notify={setNotice}
                role={session.role}
                myProfile={{ name: profile.name || session.name, organization: profile.organization ?? null }}
                userId={session.userId ?? session.role}
                onBack={() => navigate('events')}
                onMyPage={openMyPageTab}
                onLogin={() => {
                  navigate('artist-login');
                  setReturnTo('event-detail');
                }}
              />
            )}{' '}
            {page === 'event-detail' && !session && (
              <AuthRequired
                navigate={(next) => {
                  navigate(next);
                  setReturnTo('event-detail');
                }}
                title="로그인하면 행사를 볼 수 있어요."
                description="행사 상세는 로그인한 회원만 볼 수 있어요. 로그인하면 이 행사로 돌아와요."
              />
            )}{' '}
            {/* 곡 저작권 등록 정보 (NSU-199): 주소에 담은 곡 ID로 엶. 곡을 올린 아티스트만 낼 수 있음 (곡 API §3) */}
            {page === 'music-copyright' && session && (
              <CopyrightPage
                key={musicId}
                musicId={musicId}
                role={session.role}
                onBack={() => {
                  navigate('mypage');
                  setMyPageTab('works');
                }}
                onIdentity={() => navigate('mypage')}
                onLogin={() => {
                  navigate('artist-login');
                  setReturnTo('music-copyright');
                }}
              />
            )}{' '}
            {page === 'music-copyright' && !session && (
              <AuthRequired
                navigate={(next) => {
                  navigate(next);
                  setReturnTo('music-copyright');
                }}
                title="로그인하면 저작권 등록 정보를 낼 수 있어요."
                description="곡을 올린 아티스트 계정으로 로그인해 주세요. 로그인하면 이 화면으로 돌아와요."
              />
            )}{' '}
            {/* 아티스트 확인 항목 (NSU-198): 주소에 담은 아티스트 ID로 엶. Trust Profile API가 로그인을 요구함 (01 §2) */}
            {page === 'artist-trust' && session && (
              <TrustProfilePage
                key={artistId}
                artistId={artistId}
                onBack={() => navigate('match')}
                onLogin={() => {
                  navigate('organizer-login');
                  setReturnTo('artist-trust');
                }}
              />
            )}{' '}
            {page === 'artist-trust' && !session && (
              <AuthRequired
                navigate={(next) => {
                  navigate(next);
                  setReturnTo('artist-trust');
                }}
                loginPage="organizer-login"
                title="로그인하면 아티스트 확인 항목을 볼 수 있어요."
                description="행사 관계자 계정으로 로그인해 주세요. 로그인하면 이 화면으로 돌아와요."
              />
            )}{' '}
            {/* 개인정보 처리방침 (NSU-212): 로그인 없이 누구나 봄 */}
            {page === 'privacy' && <PrivacyPage />}{' '}
            {/* 자유게시판 (NSU-264): 서버 모드는 게시판 API가 로그인을 요구함 (게시판 계약 §2) */}
            {page === 'board' && (AUTH_API_MODE !== 'server' || session) && (
              <Board
                posts={posts}
                setPosts={setPosts}
                profile={profile}
                notify={setNotice}
                session={session}
                onLogin={() => {
                  navigate(session?.role === 'organizer' ? 'organizer-login' : 'artist-login');
                  setReturnTo('board');
                }}
                onProfile={() => {
                  navigate('mypage');
                  setMyPageTab('profile');
                }}
              />
            )}{' '}
            {page === 'board' && AUTH_API_MODE === 'server' && !session && (
              <AuthRequired
                navigate={(next) => {
                  navigate(next);
                  setReturnTo('board');
                }}
                title="로그인하면 자유게시판을 볼 수 있어요."
                description="자유게시판은 로그인한 회원만 볼 수 있어요. 로그인하면 이 화면으로 돌아와요."
              />
            )}
          </Suspense>
        </PageLoadBoundary>
      </main>
      {/* 공통 푸터 */}
      <footer className="site-footer">
        <div>
          <strong>CLAP SOUND</strong>
          <p>음악과 무대, 서로에게 맞는 연결.</p>
        </div>
        <div className="site-footer-meta">
          {/* 만든 팀: 할래말래 (예전 서비스 로고는 팀 로고로 사용) */}
          <p className="site-footer-team">
            만든 팀
            <img
              src={teamLogo}
              alt="할래말래"
            />
          </p>
          <span>
            졸업 작품 MVP · 결제·정산 미제공
            <br />
            {/* 서버 모드는 가입 정보 등이 시연 서버에 저장되므로 처리방침과 맞게 (ADR demo_environment/00 §2) */}
            {AUTH_API_MODE === 'server'
              ? '가입 정보처럼 서버에 연결한 내용은 시연 서버에 저장되고, 나머지 화면의 내용은 이 브라우저에만 저장됩니다.'
              : '데이터는 이 브라우저에만 저장됩니다.'}
          </span>
        </div>
      </footer>
    </>
  );
}


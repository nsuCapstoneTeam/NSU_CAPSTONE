// 로그인 세션을 한 곳에서 다룹니다 (NSU-94).
// 화면은 이 파일의 함수(또는 use-auth-session.js 훅)만 부르고,
// 토큰 보관(auth-token.js)과 서버/체험 로그인(auth-api.js)은 여기서만 만집니다.
//   - 세션 {name, role, userId}: 화면 표시용. 브라우저 체험 저장소(localStorage, 'hm-mvp-session-v1')
//   - 토큰: sessionStorage(auth-token.js). 서버 모드에서는 토큰이 없거나 만료되면 세션도 없는 것으로 봅니다
//   - 역할 이름: 화면은 'artist' | 'organizer'. 백엔드 'ARTIST' | 'EVENT_PARTNER', 가입 API 'event-partner'도 여기서 맞춤
// Refresh Token·서버 로그아웃(docs/api/07_auth_tokens.md)은 보관 위치를 팀이 정한 뒤 따로 연결합니다.
// (실행 테스트: node --test src/features/auth/auth-session.test.js)
import { AUTH_API_MODE, AuthApiError, authApi } from './api/auth-api.js';
import { tokenStore } from './api/auth-token.js';

export const SESSION_KEY = 'hm-mvp-session-v1';

// 여러 이름으로 쓰이던 역할 → 화면 역할. 모르는 값이면 null
const ROLE_NAMES = {
  artist: 'artist',
  ARTIST: 'artist',
  organizer: 'organizer',
  'event-partner': 'organizer',
  EVENT_PARTNER: 'organizer',
};
export const normalizeRole = (role) =>
  typeof role === 'string' && Object.hasOwn(ROLE_NAMES, role) ? ROLE_NAMES[role] : null;

// 저장된 세션이 올바른 모양인지 (null은 로그아웃 상태)
export const isSession = (value) =>
  value === null ||
  Boolean(value && typeof value.name === 'string' && ['artist', 'organizer'].includes(value.role));

// 계정 id가 있는지 (빈 문자열·숫자가 아닌 값은 없는 것으로 봄)
const hasUserId = (value) => typeof value?.userId === 'string' && value.userId !== '';

// 로그인 뒤 갈 화면: 돌아갈 화면이 있으면 그곳, 없으면 마이페이지.
// 아티스트 매칭은 행사 관계자만 볼 수 있으므로 아티스트는 마이페이지로
export function pageAfterLogin(returnTo, role) {
  if (returnTo === 'match' && role !== 'organizer') return 'mypage';
  return returnTo || 'mypage';
}

// 표시 이름: 내 정보 조회 API가 아직 없어, 이 계정(userId)이 같은 역할로 쓰던 프로필 이름이 있으면 그 이름,
// 없으면 이메일 앞부분. 다른 계정이 이 브라우저에 남긴 이름은 쓰지 않음 (ADR demo_environment/00 §8)
export function displayName(email, profile, role, userId) {
  const mine = hasUserId(profile) && profile.userId === userId;
  const saved = mine && profile.role === role && typeof profile.name === 'string' ? profile.name.trim() : '';
  return saved || String(email).split('@')[0];
}

// 화면에 넘기는 체험 프로필 (ADR demo_environment/00 §8). 저장한 프로필은 만든 계정에만 씀
//   세션 없음(비로그인·로그아웃·토큰 만료) → 초기값
//   세션과 저장값의 userId가 같음 → 저장값
//   다르거나 어느 한쪽에 userId가 없음(옛 값, 다른 탭의 다른 계정 포함) → 그 세션의 초기 프로필
export function profileForSession(session, saved, initial) {
  if (!session) return initial;
  if (hasUserId(session) && hasUserId(saved) && saved.userId === session.userId) return saved;
  return { ...initial, name: session.name || initial.name, role: session.role, userId: session.userId };
}

// 개발용 빠른 체험 로그인의 계정 id: 역할마다 고정. 체험 계정 id('demo-user-…')와 겹치지 않음
// 그래서 빠른 로그인에는 앞 계정의 프로필이 나오지 않고, 같은 역할의 빠른 로그인끼리는 입력이 남음
export const quickLoginUserId = (role) => `demo-quick-${role}`;

// api·토큰 보관함·모드를 바꿔 끼울 수 있게 만든 공장 함수 (테스트에서 사용)
export function createAuthSession({ api = authApi, tokens = tokenStore, mode = AUTH_API_MODE } = {}) {
  // 로그인 세대: 로그인 시작·로그아웃·로그인 화면 이탈 때 올림.
  // 응답이 오기 전에 세대가 바뀌었으면 그 응답은 버림 (늦게 온 예전 로그인이 지금 상태를 덮어쓰지 않게)
  let generation = 0;
  return {
    mode,
    // 이메일 로그인. 성공하면 { session, roleChanged }
    //   roleChanged: 로그인한 화면의 역할(roleHint)과 계정 역할이 달라 계정 역할로 들어갔는지 (화면에서 안내)
    // 실패하면 AuthApiError(오류 문구는 error.message)를 던지고, 토큰·세션을 남기지 않음
    async login(email, password, { roleHint, profile } = {}) {
      const mine = ++generation;
      tokens.clear();
      const result = await api.login(email, password, { roleHint });
      if (mine !== generation) throw new AuthApiError('LOGIN_CANCELLED');
      const role = normalizeRole(result?.role);
      if (!role) throw new AuthApiError('UNKNOWN_ERROR');
      // 서버 모드는 계정 확인(restore)에 userId가 필요하므로, 없으면 로그인하지 않음
      if (mode === 'server' && !hasUserId(result)) throw new AuthApiError('UNKNOWN_ERROR');
      // 서버 모드는 토큰이 있어야 API를 부를 수 있으므로, 저장하지 못하면 로그인하지 않음
      if (!tokens.save(result) && mode === 'server') {
        tokens.clear();
        throw new AuthApiError('SESSION_STORAGE_FAILED');
      }
      const session = { name: displayName(email, profile, role, result.userId), role, userId: result.userId };
      return { session, roleChanged: Boolean(roleHint) && normalizeRole(roleHint) !== role };
    },
    // 저장된 세션을 쓸 수 있는지 확인.
    // 서버 모드: 토큰이 없거나 만료됐으면 null. 세션은 탭끼리 같이 쓰는 localStorage, 토큰은 탭마다 따로인
    // sessionStorage라서, 다른 탭에서 다른 계정으로 로그인했으면 이 탭의 토큰과 계정이 다를 수 있음 → 다르면 null
    restore(saved) {
      if (!isSession(saved) || saved === null) return null;
      // userId가 없는 옛 세션은 어느 계정인지 알 수 없어 복원하지 않음 (체험 모드도 다시 로그인).
      // 복원하면 프로필을 고쳐도 userId 없이 저장돼 다음 화면에서 사라짐 (profileForSession)
      if (!hasUserId(saved)) return null;
      if (mode !== 'server') return saved;
      const token = tokens.read();
      // 토큰에 userId가 없으면 같은 계정인지 알 수 없으므로 복원하지 않음
      if (!token || !hasUserId(token)) return null;
      if (token.userId !== saved.userId || normalizeRole(token.role) !== saved.role) return null;
      return saved;
    },
    // 로그아웃: 토큰을 지우고, 진행 중인 로그인 응답은 버림 (세션은 화면 상태라 훅에서 지움)
    logout() {
      generation += 1;
      tokens.clear();
    },
    // 로그인 화면을 벗어남: 진행 중인 로그인 응답은 버림
    cancelPendingLogin() {
      generation += 1;
    },
    // 토큰 없이 들어가는 체험 세션(개발용 빠른 로그인·가입 완료 뒤 바로 시작)은 체험 모드에서만 허용
    canStartWithoutLogin: mode !== 'server',
  };
}

// 화면에서 쓰는 기본 세션
export const authSession = createAuthSession();

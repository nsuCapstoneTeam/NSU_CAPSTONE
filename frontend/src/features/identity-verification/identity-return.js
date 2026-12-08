// 모바일 본인확인 창에서 돌아온 주소를 앱이 처음 뜰 때 한 번만 꺼내는 곳 (계약 08 §6, NSU-149)
// 모바일은 창이 끝나면 PortOne이 redirectUrl?identityVerificationId=…(실패하면 &code=…)로 페이지를 다시 엽니다.
// 돌아온 값을 읽은 뒤 주소를 /mypage로 바꿔, 마이페이지 프로필 메뉴에서 완료를 이어 갑니다.
// 마이페이지는 나중에 불러오므로(lazy) app.jsx가 이 파일을 먼저 불러와 첫 화면을 정하기 전에 주소를 바꿉니다.
// 페이지가 다시 로드되지만 로그인 출입증은 같은 탭의 sessionStorage에 남아 있어 로그인 상태가 이어집니다.
import { ROUTES } from '../../routes.js';
import { windowOutcome } from './window-outcome.js';

export const RETURN_PATH = '/me/identity-verification/return';

// 창이 돌아올 주소. 서버는 이 값을 정하거나 검사하지 않는다 (계약 08 §6)
export const returnUrlOf = (origin) => `${origin}${RETURN_PATH}`;

const samePath = (pathname) => `/${String(pathname).replace(/^\/+|\/+$/g, '')}`.toLowerCase() === RETURN_PATH;

// 쿼리 → windowOutcome 결과({ kind: 'complete', identityVerificationId } | { kind: 'closed' })
export function readReturn(search = '') {
  const params = new URLSearchParams(search);
  return windowOutcome({
    identityVerificationId: params.get('identityVerificationId') ?? undefined,
    code: params.get('code') ?? undefined,
  });
}

// win: { location, history }. 만든 순간 주소에서 값을 읽고 주소를 /mypage로 바꾼다.
//   claim(): 읽은 값을 처음 부른 쪽에만 주고 그 뒤에는 null
export function createIdentityReturn(win) {
  if (!win || !samePath(win.location.pathname)) return { claim: () => null };
  const outcome = readReturn(win.location.search);
  win.history.replaceState(win.history.state, '', ROUTES.mypage);
  let claimed = false;
  return {
    claim() {
      if (claimed) return null;
      claimed = true;
      return outcome;
    },
  };
}

// 화면이 쓰는 하나뿐인 인스턴스. 모듈을 처음 불러올 때(첫 렌더 전에) 한 번 만들어진다
export const identityReturn = createIdentityReturn(typeof window === 'undefined' ? null : window);

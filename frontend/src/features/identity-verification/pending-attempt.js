// 다시 확인할 본인확인 시도를 로그인 계정별로 잠시 보관하는 곳 (계약 08 §4.1·§6, NSU-149)
// 창을 여는 동안 로그인 시간이 지나 완료가 401이면, 다시 로그인한 뒤에도 같은 ID로 완료할 수 있어야 한다.
// 같은 탭의 sessionStorage에 { userId, id, expiresAt } 하나만 둔다. 다른 계정에는 보이지 않는다.
// 시도 ID는 서버가 소유자를 다시 확인하는 값이라(계약 08 §3) 비밀값이 아니다. 개인정보는 넣지 않는다.

export const PENDING_KEY = 'hm-identity-pending-v1';

const isText = (value) => typeof value === 'string' && value.length > 0;

// getStorage: 저장소를 돌려주는 함수, now: 현재 시각(ms) (둘 다 테스트에서 바꿔 끼운다)
export function createPendingAttempt(getStorage, now = () => Date.now()) {
  const storage = () => {
    try {
      return getStorage();
    } catch {
      return null;
    }
  };

  function clear() {
    try {
      storage()?.removeItem(PENDING_KEY);
    } catch {
      // 지울 수 없으면 그냥 둔다 (다른 계정에는 보이지 않고, 만료되면 무시된다)
    }
  }

  // 시도 { userId, id, expiresAt } 저장. userId는 시도를 시작할 때의 계정이다.
  // 창을 여는 동안 출입증이 만료돼도 저장할 수 있게, 저장하는 순간의 로그인 상태를 읽지 않는다. 계정을 모르면 저장하지 않는다
  function save(attempt) {
    if (!isText(attempt?.userId) || !isText(attempt?.id)) return;
    try {
      storage()?.setItem(
        PENDING_KEY,
        JSON.stringify({
          userId: attempt.userId,
          id: attempt.id,
          expiresAt: isText(attempt.expiresAt) ? attempt.expiresAt : null,
        }),
      );
    } catch {
      // 저장하지 못해도 지금 화면의 [다시 확인]은 그대로 쓸 수 있다
    }
  }

  // 그 계정의 시도. 다른 계정의 것이거나, 깨졌거나, expiresAt이 지났으면 null
  function read(userId) {
    if (!isText(userId)) return null;
    let value;
    try {
      value = JSON.parse(storage()?.getItem(PENDING_KEY) ?? 'null');
    } catch {
      value = null;
    }
    if (!value || value.userId !== userId || !isText(value.id)) return null;
    const expiresAt = isText(value.expiresAt) ? value.expiresAt : null;
    if (expiresAt && new Date(expiresAt).getTime() <= now()) {
      clear();
      return null;
    }
    return { userId, id: value.id, expiresAt };
  }

  return { save, read, clear };
}

export const pendingAttempt = createPendingAttempt(() => window.sessionStorage);

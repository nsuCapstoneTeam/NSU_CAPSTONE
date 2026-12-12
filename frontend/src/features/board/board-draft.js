// 게시글 작성 키 (Idempotency-Key, 계약 docs/api/14_board_posts.md §5, NSU-264)
// 키는 보낸 계정(userId)과 재전송 본문에 묶어 sessionStorage에 둡니다. 새로고침 뒤에도 같은 키로 이어 보냅니다.
//   - 보내기 직전에 재전송 본문을 지금 보낼 본문으로 바꾸고 잠금. 응답 전에 새로고침해도 잠긴 채로 되살아남
//     (잠긴 키는 본문을 바꾸지 않고, 저장된 본문 그대로 다시 보냄)
//   - 저장되지 않았음이 확정된 응답(400, 403, 첫 시도의 429 등)이면 잠금을 풂 (unlock)
//   - 결과가 확정되면(201·422·404, 작성 취소, 로그아웃) 키를 버림 (discard)
//   - lock·unlock·discard에 계정과 키를 주면, 지금 초안이 그 요청의 것일 때만 바꿈
//     (A 계정의 늦은 응답이 B 계정의 초안을 지우거나 잠그지 않게)
// 이 탭 안에서는 메모리 값이 기준이고, 저장소는 새로고침 뒤 되살릴 때만 읽음
//   (저장소 쓰기·지우기가 실패해도 이 탭은 최신 값을 씀)
// (실행 테스트: node --test src/features/board/board-draft.test.js)
export const DRAFT_KEY = 'hm-board-create-v1';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

const isBody = (value) =>
  value !== null &&
  typeof value === 'object' &&
  typeof value.category === 'string' &&
  typeof value.title === 'string' &&
  typeof value.body === 'string';
const isDraft = (value) =>
  value !== null &&
  typeof value === 'object' &&
  typeof value.key === 'string' &&
  UUID.test(value.key) &&
  typeof value.userId === 'string' &&
  isBody(value.body) &&
  typeof value.locked === 'boolean';

export function createDraftStore(getStorage, newId = () => crypto.randomUUID()) {
  const storage = () => {
    try {
      return getStorage();
    } catch {
      return null;
    }
  };
  let loaded = false;
  let memory = null;
  // 저장소에 남은 초안이 있는지 모름 (처음 읽을 때 저장소에 닿지 못했거나, 지우기에 실패함). 지우기에 성공하면 풀림
  let unknown = false;
  // 지금 초안. 이 탭에서 처음 읽을 때만 저장소를 봄
  function current() {
    if (!loaded) {
      loaded = true;
      const target = storage();
      if (!target) {
        unknown = true;
        memory = null;
      } else {
        try {
          const raw = target.getItem(DRAFT_KEY);
          const value = raw ? JSON.parse(raw) : null;
          memory = isDraft(value) ? value : null;
        } catch (error) {
          // 읽기 자체가 막혔으면 남은 초안이 있는지 모름. 값이 깨진 것(JSON 오류)은 없는 것으로 봄
          unknown = !(error instanceof SyntaxError);
          memory = null;
        }
      }
    }
    return memory;
  }
  function save(draft) {
    memory = draft;
    loaded = true;
    try {
      storage()?.setItem(DRAFT_KEY, JSON.stringify(draft));
    } catch {
      // 기억하지 못해도 이 탭에서는 memory로 이어 감
    }
    return draft;
  }
  // 버림. 저장소에 닿지 못했거나 지우지 못했으면 false (새로고침하면 다시 열릴 수 있음)
  // 실패하면 저장소에 남은 초안이 있는지 모른다고 기억함 (읽기 전에 지우기가 실패한 경우 포함)
  function clear() {
    memory = null;
    loaded = true;
    const target = storage();
    if (!target) {
      unknown = true;
      return false;
    }
    try {
      target.removeItem(DRAFT_KEY);
      unknown = false;
      return true;
    } catch {
      unknown = true;
      return false;
    }
  }
  const owns = (draft, userId, key) => Boolean(draft && draft.userId === String(userId) && draft.key === key);

  // 이 계정의 남은 작성. 다른 계정 것이면 버림 (다른 계정으로 보내면 그 계정의 새 글이 되므로)
  function restore(userId) {
    const draft = current();
    if (!draft) return null;
    if (draft.userId !== String(userId)) {
      clear();
      return null;
    }
    return draft;
  }

  return {
    restore,
    // 보내기 직전: 키(없으면 새로)와 재전송 본문을 정하고 잠가서 돌려줌. 잠긴 키면 저장된 본문 그대로
    prepare(userId, body) {
      const draft = restore(userId);
      if (draft?.locked) return draft;
      return save({ key: draft?.key ?? String(newId()).toLowerCase(), userId: String(userId), body, locked: true });
    },
    // 결과를 모름(응답을 잃었거나 5xx): 잠근 채로 둠
    lock(userId, key) {
      const draft = current();
      if (owns(draft, userId, key) && !draft.locked) save({ ...draft, locked: true });
    },
    // 저장되지 않았음이 확정됨: 입력을 고쳐 같은 키로 다시 보낼 수 있게 풂
    unlock(userId, key) {
      const draft = current();
      if (owns(draft, userId, key) && draft.locked) save({ ...draft, locked: false });
    },
    // 저장소에 남은 초안이 있는지 모르는지 (저장소를 읽거나 지우지 못했고, 그 뒤 지우기에 성공하지 못함)
    unknown: () => unknown,
    // 결과가 확정됨. 계정·키를 주면 그 요청의 초안일 때만, 주지 않으면(작성 취소, 로그아웃) 무엇이든 버림
    discard(userId, key) {
      if (userId === undefined) return clear();
      return owns(current(), userId, key) ? clear() : true;
    },
  };
}

export const boardDraft = createDraftStore(() => window.sessionStorage);

// 게시글 작성 키 (Idempotency-Key, 계약 docs/api/14_board_posts.md §5, NSU-264)
// 키는 보낸 계정(userId)과 재전송 본문에 묶어 sessionStorage에 둡니다. 새로고침 뒤에도 같은 키로 이어 보냅니다.
//   - 보내기 직전에 재전송 본문을 지금 보낼 본문으로 바꿈 (잠긴 키는 바꾸지 않음)
//   - 응답을 받지 못했거나 5xx면 잠금: 글이 저장됐을 수 있어 같은 본문으로만 다시 보냄
//   - 결과가 확정되면(201·422·404, 계정 바뀜, 작성 취소) 키를 버림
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
  // 저장소를 못 쓸 때도 이 탭에서는 같은 키를 쓰게
  let memory = null;
  const read = () => {
    try {
      const raw = storage()?.getItem(DRAFT_KEY);
      if (raw) {
        const value = JSON.parse(raw);
        if (isDraft(value)) return value;
      }
    } catch {
      // 읽지 못하면 memory를 씀
    }
    return memory;
  };
  const write = (draft) => {
    memory = draft;
    try {
      storage()?.setItem(DRAFT_KEY, JSON.stringify(draft));
    } catch {
      // 기억하지 못해도 이 탭에서는 memory로 이어 감
    }
    return draft;
  };
  function discard() {
    memory = null;
    try {
      storage()?.removeItem(DRAFT_KEY);
    } catch {
      // 지울 수 없으면 다음 restore가 다른 계정 것을 버림
    }
  }
  // 이 계정의 남은 작성. 다른 계정 것이면 버림 (다른 계정으로 보내면 그 계정의 새 글이 되므로)
  function restore(userId) {
    const draft = read();
    if (!draft) return null;
    if (draft.userId !== String(userId)) {
      discard();
      return null;
    }
    return draft;
  }
  return {
    restore,
    discard,
    // 보내기 직전: 키(없으면 새로)와 재전송 본문을 정해 돌려줌. 잠긴 키면 저장된 본문 그대로
    prepare(userId, body) {
      const draft = restore(userId);
      if (draft?.locked) return draft;
      return write({ key: draft?.key ?? String(newId()).toLowerCase(), userId: String(userId), body, locked: false });
    },
    // 응답을 받지 못했거나 5xx: 결과가 확정될 때까지 본문을 잠금
    lock() {
      const draft = read();
      return draft ? write({ ...draft, locked: true }) : null;
    },
  };
}

export const boardDraft = createDraftStore(() => window.sessionStorage);

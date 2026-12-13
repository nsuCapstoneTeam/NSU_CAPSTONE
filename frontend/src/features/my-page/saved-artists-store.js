// 관심 아티스트 서버 상태 (계약 docs/api/18_saved_artists.md §9, NSU-260)
// React 밖의 저장소라 node --test로 순서를 확인할 수 있습니다. 화면은 use-saved-artists.js가 이 값을 구독합니다.
//   - refresh(ctx): 저장 목록을 읽어 저장한 아티스트 집합을 만듦 (매칭 화면과 마이페이지 관심 탭에 들어올 때)
//   - toggle(ctx, artistId): 저장·해제. 같은 아티스트의 다음 요청은 앞 응답 뒤에 (§6.3)
//   - setContext(ctx): 계정이 바뀌면, 화면이 읽어 달라고 한 적이 있을 때 새 계정으로 다시 읽음
//   ctx = { account, enabled }: 부르는 쪽이 지금 그린 값으로 넘김. 자식 화면의 effect가 부모의 setContext보다
//   먼저 돌아도(로그인 직후 매칭 화면) 그 값으로 바로 읽기 위해서다
// 규칙
//   - 진행 중인 쓰기는 계정별로 셈(saved-writes.js). 지금 계정의 쓰기가 진행 중이면 목록은 끝난 뒤에 읽고,
//     쓰기와 겹친 목록 응답은 쓰지 않음. 저장에 성공하거나 응답을 못 받으면 쓰기가 끝난 뒤 다시 읽음
//   - 응답은 보낸 로그인 세대가 지금 세대일 때만 반영함. 계정이 바뀔 때마다(로그아웃 포함) 세대를 올리므로
//     A → B → A로 돌아와도 처음 A 때 보낸 요청의 응답은 안내·반영하지 않음. 지금 계정에 미뤄 둔 읽기가 있으면 실행함
//   - 진행 중인 쓰기는 실제 계정으로 셈. A → B → A로 돌아왔을 때 앞서 보낸 A의 쓰기는 A의 서버 목록을 바꾸므로,
//     그 쓰기가 끝난 뒤에 목록을 읽음
//   - 같은 계정이면 다시 읽는 동안·실패한 뒤에도 앞서 받은 카드와 ID를 둠
// (실행 테스트: node --test src/features/my-page/saved-artists-store.test.js)
import { savedErrorOf } from './saved-artists.js';
import { createWriteTracker } from './saved-writes.js';

export const SAVED_TEXT = '관심 아티스트에 저장했습니다. 마이페이지에서 확인하세요.';
export const REMOVED_TEXT = '관심 아티스트에서 해제했습니다.';

const EMPTY = { status: 'idle', account: null, items: [], ids: [] };

// api: saved-artists-api.js의 서버 창구 { list, save, remove }
export function createSavedArtistsStore(api) {
  // 지금 계정과 행사 관계자 여부 (부르는 쪽이 넘긴 가장 최근 값)
  let current = null;
  let enabled = false;
  // 로그인 세대: 계정이나 행사 관계자 여부가 바뀔 때마다 올림. 응답을 반영할지 정할 때 계정 대신 이 값을 비교함
  let generation = 0;
  // 마지막으로 읽은 목록: { status: 'idle' | 'loading' | 'ready' | 'error', account, gen, items, ids }
  let list = EMPTY;
  // 진행 중인 쓰기 [[아티스트 ID, 계정]] (버튼을 막을 때)
  let pending = [];
  const writing = createWriteTracker();
  // 쓰기를 보낼 때와 응답을 받을 때 올림. 목록을 읽는 사이 바뀌었으면 그 목록은 쓰지 않음
  let writes = 0;
  let loadSeq = 0;
  // 쓰기가 끝난 뒤 다시 읽어야 하는지
  let reloadAfterWrites = false;
  // 화면이 한 번이라도 읽어 달라고 했는지와, 마지막으로 읽기 시작한 세대
  let wanted = false;
  let requestedGen = -1;
  let handlers = { notify: () => {}, onLoaded: () => {} };
  const listeners = new Set();
  let snapshot = { list, pending };

  function emit() {
    snapshot = { list, pending };
    for (const listener of listeners) listener();
  }
  function setList(change) {
    list = change(list);
    emit();
  }
  function applyContext(ctx) {
    const account = ctx.account ?? null;
    const on = Boolean(ctx.enabled);
    const changed = account !== current || on !== enabled;
    current = account;
    enabled = on;
    if (!changed) return;
    // 새 세대: 앞 세대에 읽은 목록은 버림 (같은 계정으로 돌아와도 다시 읽음)
    generation += 1;
    list = { status: 'idle', account, gen: generation, items: [], ids: [] };
    emit();
  }

  function refresh(ctx) {
    if (ctx) applyContext(ctx);
    if (!enabled) return Promise.resolve();
    const forAccount = current;
    const gen = generation;
    wanted = true;
    requestedGen = gen;
    if (writing.busyFor(forAccount)) {
      reloadAfterWrites = true;
      return Promise.resolve();
    }
    const seq = (loadSeq += 1);
    const writesAtStart = writes;
    // 같은 세대면 앞서 받은 카드와 ID는 둔 채로 읽음
    setList((s) =>
      s.gen === gen
        ? { ...s, status: s.status === 'ready' ? 'ready' : 'loading' }
        : { status: 'loading', account: forAccount, gen, items: [], ids: [] },
    );
    return api.list().then(
      (items) => {
        if (seq !== loadSeq || gen !== generation) return undefined;
        if (writes !== writesAtStart || writing.busyFor(forAccount)) {
          reloadAfterWrites = true;
          return writing.busyFor(forAccount) ? undefined : refresh();
        }
        setList(() => ({ status: 'ready', account: forAccount, gen, items, ids: items.map((item) => item.artistId) }));
        handlers.onLoaded();
        return undefined;
      },
      () => {
        if (seq !== loadSeq || gen !== generation) return;
        setList((s) => (s.gen === gen ? { ...s, status: 'error' } : s));
      },
    );
  }

  async function toggle(ctx, artistId) {
    if (ctx) applyContext(ctx);
    if (!enabled || !artistId) return;
    const forAccount = current;
    const gen = generation;
    const wasSaved = list.gen === gen && list.ids.includes(artistId);
    if (!writing.start(forAccount, artistId)) return;
    writes += 1;
    pending = writing.snapshot();
    emit();
    let failure = null;
    try {
      if (wasSaved) await api.remove(artistId);
      else await api.save(artistId);
    } catch (error) {
      failure = error;
    }
    writes += 1;
    writing.finish(forAccount, artistId);
    pending = writing.snapshot();
    emit();
    // 응답은 보낸 세대가 지금 세대일 때만 반영 (계정이 바뀌었으면, 같은 계정으로 돌아왔어도 목록·안내를 건드리지 않음)
    if (gen === generation) {
      const update = (change) => setList((s) => (s.gen === gen ? change(s) : s));
      const drop = () =>
        update((s) => ({ ...s, items: s.items.filter((item) => item.artistId !== artistId), ids: s.ids.filter((id) => id !== artistId) }));
      if (!failure) {
        if (wasSaved) drop();
        else {
          update((s) => (s.ids.includes(artistId) ? s : { ...s, ids: [...s.ids, artistId] }));
          // 새 카드(이름·사진·확인 항목)는 목록에만 있으므로 다시 읽어 맞춤
          reloadAfterWrites = true;
        }
        handlers.notify(wasSaved ? REMOVED_TEXT : SAVED_TEXT);
      } else {
        const { action, message } = savedErrorOf(failure);
        if (action === 'drop') drop();
        // 응답을 못 받았거나 5xx: 저장됐는지 몰라 목록을 다시 읽음
        if (action === 'reload') reloadAfterWrites = true;
        handlers.notify(message);
      }
    }
    // 지금 계정의 쓰기가 모두 끝났고 미뤄 둔 읽기가 있으면 지금 계정으로 읽음 (앞 계정의 요청이 끝난 경우 포함)
    if (reloadAfterWrites && !writing.busyFor(current)) {
      reloadAfterWrites = false;
      await refresh();
    }
  }

  return {
    refresh,
    toggle,
    // 계정이 바뀌면(같은 화면에 머문 채 로그인한 경우 포함) 화면이 읽어 달라고 한 적이 있을 때 새 계정으로 다시 읽음
    // 이 세대에 이미 읽기 시작했으면 다시 보내지 않음
    setContext(ctx) {
      applyContext(ctx);
      if (enabled && wanted && requestedGen !== generation) refresh();
    },
    setHandlers(next) {
      handlers = { ...handlers, ...next };
    },
    subscribe(listener) {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    getSnapshot: () => snapshot,
  };
}

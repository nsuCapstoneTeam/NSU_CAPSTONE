// 공개 행사 댓글 상태와 요청 (계약 docs/api/10_event_comments.md, NSU-192)
// 스레드 목록(최신순)과 [더 보기], 답글 목록(오래된순), 쓰기·답글·수정·삭제를 맡는다.
// 쓰기는 한 번에 하나만 보내고(busy), 응답을 받지 못하면 다시 보내지 않고 목록을 새로 불러온다(§6).
import { useEffect, useEffectEvent, useRef, useState } from 'react';
import { AUTH_API_MODE } from '../auth/api/auth-api.js';
import { tokenStore } from '../auth/api/auth-token.js';
import { createCommentsApi } from './comments-api.js';
import { appendPage, commentErrorOf, myDisplayName } from './comment-rules.js';

// 체험 모드의 내 프로필·역할·계정은 화면이 넘겨 준 값을 쓴다 (서버 모드는 내 프로필 API와 서버 판정)
let demoIdentity = { profile: { name: '나', organization: null }, role: 'ARTIST', userId: null };
const defaultApi = createCommentsApi({
  mode: AUTH_API_MODE,
  authHeader: () => tokenStore.authHeader(),
  myProfile: () => demoIdentity.profile,
  myRole: () => demoIdentity.role,
  myUserId: () => demoIdentity.userId,
});

// 답글 칸 하나의 상태
//   items: 받은 페이지들(오래된순). loaded: 첫 페이지를 받았는지. nextCursor: 다음 페이지
//   extra: 아직 받지 않은 페이지 뒤에 올 내 새 답글. 받은 페이지에 들어오면 뺀다
const EMPTY_THREAD = { open: false, loading: false, loaded: false, items: [], extra: [], nextCursor: null };
const withoutIds = (list, items) => list.filter((c) => !items.some((i) => i.id === c.id));

// eventId: 행사, role: 'ARTIST' | 'EVENT_PARTNER'
// demoProfile: 체험 모드의 내 프로필 { name, organization }, demoUserId: 체험 모드의 내 계정
export function useEventComments({ eventId, role, demoProfile, demoUserId, api = defaultApi }) {
  // status: 'loading' | 'ready' | 'error'
  const [status, setStatus] = useState('loading');
  const [threads, setThreads] = useState([]);
  const [nextCursor, setNextCursor] = useState(null);
  const [loadingMore, setLoadingMore] = useState(false);
  // replies: { [댓글 id]: EMPTY_THREAD 모양 }
  const [replies, setReplies] = useState({});
  // notice: { tone: 'ok' | 'error', text, target: 'top' | 댓글 id, action }
  const [notice, setNotice] = useState(null);
  // busy: 지금 보내는 쓰기 ('create', 'reply:<id>', 'edit:<id>', 'delete:<id>'). 하나만 보낸다
  const [busy, setBusy] = useState(null);
  // 내 댓글 표시 이름: undefined(읽는 중) · null(프로필에 이름 없음) · 문자열
  const [myName, setMyName] = useState(undefined);
  // 내 프로필을 읽지 못함 (이름이 없는 것과 다름). 다시 읽을 수 있다
  const [nameFailed, setNameFailed] = useState(false);
  // 목록을 처음부터 다시 부를 때마다 올린다. 앞 세대의 응답(첫 페이지, 더 보기, 답글)은 버린다
  const loadSeq = useRef(0);
  // 첫 페이지를 읽는 중인 요청 수. 읽는 동안에는 쓰기를 막아, 늦게 온 첫 페이지가 쓰기 결과를 덮지 않게 한다
  const listFetching = useRef(0);
  // 지금 보내는 쓰기. 쓰는 동안에는 첫 페이지를 새로 읽기 시작하지 않는다(busy 상태보다 먼저 바뀌는 값)
  const writing = useRef(false);
  // 답글 칸마다 지금 진행 중인 답글 요청 표시. 같은 칸에는 하나만 보내고, 마지막 요청의 응답만 쓴다
  const replyRequests = useRef({});
  // 답글 첫 페이지를 받은 칸. 오래된 화면 상태(클로저) 대신 이것으로 판단한다
  const repliesLoaded = useRef({});
  // 이 화면에서 지운 답글 id. 지우기 전에 보낸 조회의 응답이 늦게 와도 다시 넣지 않는다
  const removedIds = useRef(new Set());
  // 이 화면에서 지운 최상위 댓글 id. 답글이 남으면 서버가 "삭제된 댓글" 자리로 주므로 그 자리는 받고,
  // 지우기 전에 읽은 옛 댓글이 오면 자리로 바꾸거나(답글이 있으면) 뺀다
  const removedThreads = useRef(new Set());
  // 이 화면에서 고쳐 저장한 댓글·답글 { [id]: 수정 응답 }. 고치기 전에 보낸 조회의 응답이 늦게 와도 옛 글로 되돌리지 않는다
  const editedComments = useRef({});
  // 받은 페이지를 이 화면이 아는 최신 상태로 맞춘다: 지운 것은 빼고, 고친 것은 서버 값이 더 새롭지 않으면 고친 값을 쓴다
  const reconcile = (items) =>
    items
      .filter((c) => !removedIds.current.has(c.id))
      .flatMap((c) => {
        if (!removedThreads.current.has(c.id) || c.isDeleted) return [c];
        if (!c.replyCount) return [];
        return [{ ...c, body: null, author: null, isMine: false, isDeleted: true, editedAt: null }];
      })
      .map((c) => {
        const mine = editedComments.current[c.id];
        // 지운 자리에는 고친 글을 덮지 않는다 (지우기가 고치기보다 나중)
        if (!mine || c.isDeleted) return c;
        const serverIsNewer = c.editedAt && mine.editedAt && c.editedAt > mine.editedAt;
        return serverIsNewer ? c : { ...mine, replyCount: c.replyCount ?? mine.replyCount };
      });
  // 저장하지 못한 수정 글 { [댓글 id]: 글 }. 실패 뒤 목록을 새로 불러 수정 칸이 사라져도 다시 열 때 이어 쓴다
  const [editDrafts, setEditDrafts] = useState({});
  const alive = useRef(true);

  if (api.mode !== 'server') {
    demoIdentity = { profile: demoProfile ?? { name: '나', organization: null }, role, userId: demoUserId ?? null };
  }

  useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
    };
  }, []);

  const messageOf = (error, phase) => {
    const { action, message } = commentErrorOf(error, phase);
    return { action, text: message };
  };

  // 첫 페이지 불러오기. 답글은 닫힌 상태로 돌아간다. 성공하면 받은 댓글 목록을, 실패하면 null을 돌려준다
  // 읽는 동안 쓰기는 막힌다(write). 쓰기 실패 뒤 다시 읽을 때는 그 쓰기가 busy로 다른 쓰기를 막고 있다
  function fetchFirst() {
    const seq = (loadSeq.current += 1);
    listFetching.current += 1;
    return api
      .listThreads(eventId)
      .then(
        (page) => {
          if (!alive.current || seq !== loadSeq.current) return null;
          replyRequests.current = {};
          repliesLoaded.current = {};
          setThreads(page.items);
          setNextCursor(page.nextCursor);
          setReplies({});
          setStatus('ready');
          return page.items;
        },
        (error) => {
          if (alive.current && seq === loadSeq.current) {
            // 새로 읽기를 시작하며 버린 답글 요청의 "불러오는 중"을 푼다. 답글 칸에서 다시 [답글 더 보기]를 누를 수 있게
            replyRequests.current = {};
            setReplies((all) =>
              Object.fromEntries(Object.entries(all).map(([id, thread]) => [id, thread.loading ? { ...thread, loading: false } : thread])),
            );
            setStatus('error');
            setNotice({ tone: 'error', target: 'top', ...messageOf(error, 'read') });
          }
          return null;
        },
      )
      .finally(() => {
        listFetching.current -= 1;
      });
  }

  function loadMyName() {
    api.myProfile(role).then(
      (profile) => {
        if (!alive.current) return;
        setMyName(myDisplayName(role, profile));
        setNameFailed(false);
      },
      () => alive.current && setNameFailed(true),
    );
  }

  // [다시 불러오기]: 쓰기를 보내는 중이면 시작하지 않는다. 그 쓰기보다 먼저 읽은 목록이 결과를 덮지 않게
  function reload() {
    if (writing.current) return Promise.resolve(null);
    setStatus('loading');
    setNotice(null);
    if (nameFailed) retryName();
    return fetchFirst();
  }

  function retryName() {
    setNameFailed(false);
    setMyName(undefined);
    loadMyName();
  }

  const onFirstLoad = useEffectEvent(() => {
    fetchFirst();
    loadMyName();
  });
  useEffect(() => {
    onFirstLoad();
  }, [eventId]);

  // 다음 페이지: 받은 nextCursor를 그대로 넣는다. null이면 끝 (§5.3)
  async function loadMore() {
    if (!nextCursor || loadingMore) return;
    const seq = loadSeq.current;
    setLoadingMore(true);
    try {
      const page = await api.listThreads(eventId, nextCursor);
      // 그사이 목록을 처음부터 다시 불렀으면 이 페이지와 cursor는 버린다
      if (!alive.current || seq !== loadSeq.current) return;
      setThreads((list) => appendPage(list, reconcile(page.items)));
      setNextCursor(page.nextCursor);
    } catch (error) {
      if (alive.current && seq === loadSeq.current) setNotice({ tone: 'error', target: 'top', ...messageOf(error, 'read') });
    } finally {
      if (alive.current) setLoadingMore(false);
    }
  }

  // 답글 열기·닫기. 첫 페이지를 받은 적이 없으면(처음이거나 지난번에 실패) 부른다
  function toggleReplies(commentId) {
    const current = replies[commentId];
    if (current?.open) {
      setReplies((all) => ({ ...all, [commentId]: { ...all[commentId], open: false } }));
      return;
    }
    if (repliesLoaded.current[commentId]) {
      setReplies((all) => ({ ...all, [commentId]: { ...all[commentId], open: true } }));
      return;
    }
    loadReplies(commentId, null);
  }

  // 답글 페이지 불러오기. 같은 칸에 진행 중인 요청이 있으면 새로 보내지 않고 칸만 연다
  async function loadReplies(commentId, cursor) {
    if (replyRequests.current[commentId]) {
      setReplies((all) => ({ ...all, [commentId]: { ...EMPTY_THREAD, ...all[commentId], open: true } }));
      return;
    }
    const seq = loadSeq.current;
    const request = {};
    replyRequests.current[commentId] = request;
    const isLatest = () => alive.current && seq === loadSeq.current && replyRequests.current[commentId] === request;
    setReplies((all) => ({ ...all, [commentId]: { ...EMPTY_THREAD, ...all[commentId], open: true, loading: true } }));
    try {
      const page = await api.listReplies(commentId, cursor);
      if (!isLatest()) return;
      repliesLoaded.current[commentId] = true;
      setReplies((all) => {
        const prev = { ...EMPTY_THREAD, ...all[commentId] };
        const fresh = reconcile(page.items);
        const items = cursor ? appendPage(prev.items, fresh) : fresh;
        return {
          ...all,
          [commentId]: { ...prev, loading: false, loaded: true, items, extra: withoutIds(prev.extra, items), nextCursor: page.nextCursor },
        };
      });
    } catch (error) {
      if (!isLatest()) return;
      setReplies((all) => ({ ...all, [commentId]: { ...EMPTY_THREAD, ...all[commentId], loading: false } }));
      setNotice({ tone: 'error', target: commentId, ...messageOf(error, 'read') });
    } finally {
      if (replyRequests.current[commentId] === request) delete replyRequests.current[commentId];
    }
  }

  // 쓰기 공통: 하나만 보내고, 실패하면 안내를 target 근처에 보인다. 성공하면 true
  async function write(key, target, run) {
    // 다른 쓰기를 보내는 중이거나, 첫 페이지를 읽는 중이면 보내지 않는다
    if (writing.current || listFetching.current > 0) return false;
    writing.current = true;
    setBusy(key);
    setNotice(null);
    try {
      await run();
      return true;
    } catch (error) {
      if (!alive.current) return false;
      const { action, text } = messageOf(error, 'write');
      let where = target;
      if (action === 'reload') {
        const items = await fetchFirst();
        // 새로 부른 첫 페이지에 그 댓글이 없으면 안내를 볼 자리가 없으니 위쪽에 보인다
        if (target !== 'top' && !(items ?? []).some((c) => c.id === target)) where = 'top';
      }
      if (alive.current) setNotice({ tone: 'error', target: where, action, text });
      return false;
    } finally {
      writing.current = false;
      if (alive.current) setBusy(null);
    }
  }

  // 답글 칸의 받은 목록과 새 답글 목록에 같은 변경을 한다
  const editThread = (all, parentId, change) => {
    const prev = all[parentId];
    return prev ? { ...all, [parentId]: { ...prev, items: change(prev.items), extra: change(prev.extra ?? []) } } : all;
  };

  // 최상위 댓글 쓰기: 작성 응답을 목록 맨 위에 넣는다 (§5.3)
  const create = (text) =>
    write('create', 'top', async () => {
      const comment = await api.create(eventId, text.trim());
      if (!alive.current) return;
      setThreads((list) => [comment, ...list.filter((c) => c.id !== comment.id)]);
    });

  // 답글 쓰기: 답글 수를 1 올리고 답글 칸을 연다
  //   모든 페이지를 받았으면 받은 목록 끝에 붙이고, 아니면 받지 않은 페이지 뒤에 오도록 따로 둔다(오래된순 유지)
  //   첫 페이지를 받은 적이 없으면 지금 부른다
  const reply = (parentId, text) =>
    write(`reply:${parentId}`, parentId, async () => {
      const comment = await api.reply(parentId, text.trim());
      if (!alive.current) return;
      setReplies((all) => {
        const prev = { ...EMPTY_THREAD, ...all[parentId], open: true };
        return prev.loaded && !prev.nextCursor
          ? { ...all, [parentId]: { ...prev, items: appendPage(prev.items, [comment]) } }
          : { ...all, [parentId]: { ...prev, extra: appendPage(prev.extra, [comment]) } };
      });
      setThreads((list) => list.map((c) => (c.id === parentId ? { ...c, replyCount: (c.replyCount ?? 0) + 1 } : c)));
      // 첫 페이지를 받은 적이 없으면 부른다. 이미 부르는 중이면 loadReplies가 다시 보내지 않는다
      if (!repliesLoaded.current[parentId]) loadReplies(parentId, null);
    });

  // 수정: 응답으로 그 댓글을 바꾼다 (최상위·답글 모두). 답글 수도 응답의 최신 값을 쓴다
  //   실패하면 고친 글을 editDrafts에 남긴다. 목록을 새로 불러 답글 칸이 닫혔으면 그 칸을 다시 열어, 수정 칸이 그 글로 다시 열린다
  async function update(comment, text) {
    const ok = await write(`edit:${comment.id}`, comment.parentId ?? comment.id, async () => {
      const next = await api.update(comment.id, text.trim());
      if (!alive.current) return;
      editedComments.current[next.id] = next;
      if (next.parentId) {
        setReplies((all) => editThread(all, next.parentId, (list) => list.map((c) => (c.id === next.id ? next : c))));
      } else {
        setThreads((list) => list.map((c) => (c.id === next.id ? { ...next, replyCount: next.replyCount ?? c.replyCount } : c)));
      }
    });
    if (!alive.current) return ok;
    if (ok) {
      clearDraft(comment.id);
      return true;
    }
    setEditDrafts((all) => ({ ...all, [comment.id]: text }));
    if (comment.parentId && !repliesLoaded.current[comment.parentId]) loadReplies(comment.parentId, null);
    return false;
  }

  function clearDraft(commentId) {
    setEditDrafts((all) => {
      if (!(commentId in all)) return all;
      const next = { ...all };
      delete next[commentId];
      return next;
    });
  }

  // 삭제 (§5.1, §6)
  //   답글: 빼고 부모의 답글 수를 1 줄인다. 지운 자리였던 부모에 답글이 남지 않으면 그 자리도 뺀다
  //   최상위 댓글: 서버에 남은 답글을 다시 확인해, 있으면 "삭제된 댓글" 자리로 두고 없으면 뺀다.
  //   확인하지 못하면 자리를 남기고 [목록 새로 불러오기]를 안내한다
  const remove = (comment) =>
    write(`delete:${comment.id}`, comment.parentId ?? comment.id, async () => {
      await api.remove(comment.id);
      if (!alive.current) return;
      (comment.parentId ? removedIds : removedThreads).current.add(comment.id);
      delete editedComments.current[comment.id];
      clearDraft(comment.id);
      if (comment.parentId) {
          setReplies((all) => editThread(all, comment.parentId, (list) => list.filter((c) => c.id !== comment.id)));
        setThreads((list) =>
          list
            .map((c) => (c.id === comment.parentId ? { ...c, replyCount: Math.max(0, (c.replyCount ?? 1) - 1) } : c))
            // 지운 답글의 부모만 본다. 부모가 지운 자리이고 남은 답글이 0이면 뺀다(답글 수를 확인하지 못한 자리는 둔다)
            .filter((c) => !(c.id === comment.parentId && c.isDeleted && c.replyCount === 0 && !c.replyCountUnknown)),
        );
        return;
      }
      let rest = null;
      try {
        rest = await api.listReplies(comment.id);
      } catch {
        rest = null;
      }
      if (!alive.current) return;
      setThreads((list) =>
        list.flatMap((c) => {
          if (c.id !== comment.id) return [c];
          const known = c.replyCount ?? 0;
          const count = rest ? (rest.nextCursor ? Math.max(rest.items.length, known) : rest.items.length) : known;
          // 남은 답글이 없다고 확인했을 때만 뺀다. 확인하지 못하면 그사이 달린 답글이 있을 수 있어 자리를 둔다
          if (rest && !count) return [];
          // 확인하지 못한 자리는 replyCountUnknown으로 표시해, 목록을 새로 부르기 전까지 빼지 않는다
          return [{ ...c, body: null, author: null, isMine: false, isDeleted: true, editedAt: null, replyCount: count, replyCountUnknown: !rest }];
        }),
      );
      if (!rest) {
        setNotice({
          tone: 'ok',
          target: comment.id,
          action: 'refresh',
          text: '댓글을 지웠어요. 남은 답글이 있는지 확인하지 못해 자리를 남겨 뒀어요. 목록을 새로 불러오면 정리돼요.',
        });
      }
      if (rest) {
        // 서버에서 다시 읽은 답글을 이 칸의 목록으로 둔다. 그 전에 보낸 답글 요청의 응답은 버린다
        delete replyRequests.current[comment.id];
        repliesLoaded.current[comment.id] = true;
        setReplies((all) => ({
          ...all,
          [comment.id]: { ...EMPTY_THREAD, ...all[comment.id], loading: false, loaded: true, items: rest.items, extra: [], nextCursor: rest.nextCursor },
        }));
      }
    });

  return {
    status,
    threads,
    nextCursor,
    loadingMore,
    replies,
    notice,
    busy,
    myName,
    nameFailed,
    // 첫 페이지를 읽는 중이라 쓰기를 잠시 막음
    listLoading: status === 'loading',
    isDemo: api.mode !== 'server',
    reload,
    retryName,
    loadMore,
    toggleReplies,
    loadMoreReplies: (commentId) => loadReplies(commentId, replies[commentId]?.nextCursor ?? null),
    create,
    reply,
    update,
    remove,
    clearNotice: () => setNotice(null),
    editDrafts,
    clearDraft,
  };
}

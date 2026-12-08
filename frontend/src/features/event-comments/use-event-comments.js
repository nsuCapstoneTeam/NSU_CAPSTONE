// 공개 행사 댓글 상태와 요청 (계약 docs/api/10_event_comments.md, NSU-192)
// 스레드 목록(최신순)과 [더 보기], 답글 목록(오래된순), 쓰기·답글·수정·삭제를 맡는다.
// 쓰기는 한 번에 하나만 보내고(busy), 응답을 받지 못하면 다시 보내지 않고 목록을 새로 불러온다(§6).
import { useEffect, useEffectEvent, useRef, useState } from 'react';
import { AUTH_API_MODE } from '../auth/api/auth-api.js';
import { tokenStore } from '../auth/api/auth-token.js';
import { createCommentsApi } from './comments-api.js';
import { appendPage, commentErrorOf, myDisplayName } from './comment-rules.js';

// 체험 모드의 내 이름은 화면이 넘겨 준 값을 쓴다 (서버 모드는 내 프로필 API)
let demoIdentity = { name: '나', role: 'ARTIST' };
const defaultApi = createCommentsApi({
  mode: AUTH_API_MODE,
  authHeader: () => tokenStore.authHeader(),
  myName: () => demoIdentity.name,
  myRole: () => demoIdentity.role,
});

// eventId: 행사, role: 'ARTIST' | 'EVENT_PARTNER', demoName: 체험 모드에서 댓글에 보일 내 이름
export function useEventComments({ eventId, role, demoName, api = defaultApi }) {
  // status: 'loading' | 'ready' | 'error'
  const [status, setStatus] = useState('loading');
  const [threads, setThreads] = useState([]);
  const [nextCursor, setNextCursor] = useState(null);
  const [loadingMore, setLoadingMore] = useState(false);
  // replies: { [댓글 id]: { open, items, nextCursor, loading } }
  const [replies, setReplies] = useState({});
  // notice: { tone: 'ok' | 'error', text, target: 'top' | 댓글 id, action }
  const [notice, setNotice] = useState(null);
  // busy: 지금 보내는 쓰기 ('create', 'reply:<id>', 'edit:<id>', 'delete:<id>'). 하나만 보낸다
  const [busy, setBusy] = useState(null);
  // 내 댓글 표시 이름: undefined(읽는 중) · null(프로필 없음) · 문자열
  const [myName, setMyName] = useState(undefined);
  // 목록을 새로 부를 때마다 올려, 늦게 온 앞 응답을 버린다
  const loadSeq = useRef(0);
  const alive = useRef(true);

  if (api.mode !== 'server') demoIdentity = { name: demoName || '나', role };

  useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
    };
  }, []);

  // 첫 페이지 불러오기. 답글은 닫힌 상태로 돌아간다
  function fetchFirst() {
    const seq = (loadSeq.current += 1);
    return api.listThreads(eventId).then(
      (page) => {
        if (!alive.current || seq !== loadSeq.current) return;
        setThreads(page.items);
        setNextCursor(page.nextCursor);
        setReplies({});
        setStatus('ready');
      },
      (error) => {
        if (!alive.current || seq !== loadSeq.current) return;
        setStatus('error');
        setNotice({ tone: 'error', target: 'top', ...messageOf(error, 'read') });
      },
    );
  }

  function reload() {
    setStatus('loading');
    setNotice(null);
    return fetchFirst();
  }

  const onFirstLoad = useEffectEvent(() => {
    fetchFirst();
    api.myProfile(role).then(
      (profile) => alive.current && setMyName(myDisplayName(role, profile)),
      () => alive.current && setMyName(null),
    );
  });
  useEffect(() => {
    onFirstLoad();
  }, [eventId]);

  // 다음 페이지: 받은 nextCursor를 그대로 넣는다. null이면 끝 (§5.3)
  async function loadMore() {
    if (!nextCursor || loadingMore) return;
    setLoadingMore(true);
    try {
      const page = await api.listThreads(eventId, nextCursor);
      if (!alive.current) return;
      setThreads((list) => appendPage(list, page.items));
      setNextCursor(page.nextCursor);
    } catch (error) {
      if (alive.current) setNotice({ tone: 'error', target: 'top', ...messageOf(error, 'read') });
    } finally {
      if (alive.current) setLoadingMore(false);
    }
  }

  // 답글 열기·닫기. 처음 열 때 첫 페이지를 부른다
  async function toggleReplies(commentId) {
    const current = replies[commentId];
    if (current?.open) {
      setReplies((all) => ({ ...all, [commentId]: { ...current, open: false } }));
      return;
    }
    if (current?.items) {
      setReplies((all) => ({ ...all, [commentId]: { ...current, open: true } }));
      return;
    }
    await loadReplies(commentId, null);
  }

  async function loadReplies(commentId, cursor) {
    setReplies((all) => ({ ...all, [commentId]: { items: [], nextCursor: null, ...all[commentId], open: true, loading: true } }));
    try {
      const page = await api.listReplies(commentId, cursor);
      if (!alive.current) return;
      setReplies((all) => {
        const prev = all[commentId] ?? { items: [] };
        return {
          ...all,
          [commentId]: { open: true, loading: false, items: cursor ? appendPage(prev.items, page.items) : page.items, nextCursor: page.nextCursor },
        };
      });
    } catch (error) {
      if (!alive.current) return;
      setReplies((all) => ({ ...all, [commentId]: { ...all[commentId], loading: false } }));
      setNotice({ tone: 'error', target: commentId, ...messageOf(error, 'read') });
    }
  }

  function messageOf(error, phase) {
    const { action, message } = commentErrorOf(error, phase);
    return { action, text: message };
  }

  // 쓰기 공통: 하나만 보내고, 실패하면 안내를 target 근처에 보인다. 성공하면 true
  async function write(key, target, run) {
    if (busy) return false;
    setBusy(key);
    setNotice(null);
    try {
      await run();
      return true;
    } catch (error) {
      if (!alive.current) return false;
      const { action, text } = messageOf(error, 'write');
      if (action === 'reload') await fetchFirst();
      if (alive.current) setNotice({ tone: 'error', target, action, text });
      return false;
    } finally {
      if (alive.current) setBusy(null);
    }
  }

  // 최상위 댓글 쓰기: 작성 응답을 목록 맨 위에 넣는다 (§5.3)
  const create = (text) =>
    write('create', 'top', async () => {
      const comment = await api.create(eventId, text.trim());
      if (alive.current) setThreads((list) => [comment, ...list.filter((c) => c.id !== comment.id)]);
    });

  // 답글 쓰기: 답글 목록 끝에 붙이고 답글 수를 1 올린다
  const reply = (parentId, text) =>
    write(`reply:${parentId}`, parentId, async () => {
      const comment = await api.reply(parentId, text.trim());
      if (!alive.current) return;
      setReplies((all) => {
        const prev = all[parentId] ?? { items: [], nextCursor: null };
        return { ...all, [parentId]: { ...prev, open: true, loading: false, items: appendPage(prev.items, [comment]) } };
      });
      setThreads((list) => list.map((c) => (c.id === parentId ? { ...c, replyCount: (c.replyCount ?? 0) + 1 } : c)));
    });

  // 수정: 응답으로 그 댓글을 바꾼다 (최상위·답글 모두)
  const update = (comment, text) =>
    write(`edit:${comment.id}`, comment.parentId ?? comment.id, async () => {
      const next = await api.update(comment.id, text.trim());
      if (!alive.current) return;
      if (next.parentId) {
        setReplies((all) => {
          const prev = all[next.parentId];
          return prev ? { ...all, [next.parentId]: { ...prev, items: prev.items.map((c) => (c.id === next.id ? next : c)) } } : all;
        });
      } else {
        setThreads((list) => list.map((c) => (c.id === next.id ? { ...next, replyCount: c.replyCount } : c)));
      }
    });

  // 삭제: 답글은 빼고 부모의 답글 수를 1 줄인다. 최상위 댓글은 답글이 있으면 "삭제된 댓글" 자리로, 없으면 뺀다 (§5.1)
  const remove = (comment) =>
    write(`delete:${comment.id}`, comment.parentId ?? comment.id, async () => {
      await api.remove(comment.id);
      if (!alive.current) return;
      if (comment.parentId) {
        setReplies((all) => {
          const prev = all[comment.parentId];
          return prev ? { ...all, [comment.parentId]: { ...prev, items: prev.items.filter((c) => c.id !== comment.id) } } : all;
        });
        setThreads((list) =>
          list
            .map((c) => (c.id === comment.parentId ? { ...c, replyCount: Math.max(0, (c.replyCount ?? 1) - 1) } : c))
            .filter((c) => !(c.isDeleted && c.replyCount === 0)),
        );
      } else {
        setThreads((list) =>
          list.flatMap((c) => {
            if (c.id !== comment.id) return [c];
            if (!c.replyCount) return [];
            return [{ ...c, body: null, author: null, isMine: false, isDeleted: true, editedAt: null }];
          }),
        );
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
    isDemo: api.mode !== 'server',
    reload,
    loadMore,
    toggleReplies,
    loadMoreReplies: (commentId) => loadReplies(commentId, replies[commentId]?.nextCursor ?? null),
    create,
    reply,
    update,
    remove,
    clearNotice: () => setNotice(null),
  };
}

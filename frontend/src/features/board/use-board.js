// 자유게시판 상태와 요청 (계약 docs/api/14_board_posts.md, NSU-264)
// 목록(분류·검색·[더 보기]), 상세, 작성·수정 편집기, 삭제를 맡습니다.
//   - 목록을 처음부터 다시 부를 때마다 seq를 올리고, 앞 요청의 늦은 응답은 버림 (§13.4)
//   - 상세·수정 폼 조회도 세대(detailSeq·editSeq)를 두어, 늦게 온 응답이 그 뒤의 저장·화면을 덮지 않게 함
//   - 작성이 201이면 첫 쪽을 다시 부름. 받은 글을 목록에 끼워 넣지 않음 (§13.1)
//   - 작성 키는 draft(board-draft.js)가 계정·재전송 본문과 함께 sessionStorage에 둠 (서버 모드만, §5)
//     완료 처리는 보낼 때의 계정·키에만 적용함 (그사이 다른 계정의 초안을 건드리지 않게)
import { useEffect, useRef, useState } from 'react';
import {
  LOCKED_SUFFIX,
  appendPage,
  boardErrorOf,
  formProblem,
  isRetryable,
  myDisplayName,
  requestBody,
  searchTerm,
} from './board-rules.js';

const SEARCH_DELAY_MS = 300;
const LOCKED_NOTE = '앞서 보낸 글의 결과를 아직 몰라요. [다시 시도]를 누르면 같은 글로 확인해요.';

// 새로고침 전에 보내던 글이 있으면 그 내용으로 편집기를 엶 (서버 모드)
function restoredEditor(draft, userId) {
  const saved = draft?.restore(userId);
  if (!saved) return null;
  return {
    mode: 'create',
    form: { ...saved.body },
    status: 'editing',
    locked: saved.locked,
    retrying: null,
    error: saved.locked ? { message: LOCKED_NOTE, action: 'retry' } : null,
    savedPostId: null,
  };
}

// api: 서버 또는 체험 창구 (board-api.js), draft: 작성 키 저장소 (서버 모드만)
// userId: 지금 계정, role: 'ARTIST' | 'EVENT_PARTNER', demoName: 체험 모드의 내 표시 이름
// notify: 화면 위 안내
export function useBoard({ api, draft = null, userId, role, demoName, notify }) {
  const isServer = api.mode === 'server';
  const keys = isServer ? draft : null;
  // 목록을 거르는 값. 입력칸(query)과 실제로 보낸 검색어(q)를 따로 둠
  const [category, setCategory] = useState(null);
  const [query, setQuery] = useState('');
  const filters = useRef({ category: null, q: null });
  // list: { status: 'loading'|'ready'|'error', items, nextCursor, loadingMore, error, moreError }
  const [list, setList] = useState({ status: 'loading', items: [], nextCursor: null, loadingMore: false, error: null, moreError: null });
  // detail: { id, post, status: 'loading'|'ready'|'gone', deleting, retrying, error } | null
  const [detail, setDetail] = useState(null);
  // editor: { mode: 'create'|'edit', postId, form, status: 'loading'|'editing'|'sending', locked, retrying, error, savedPostId } | null
  const [editor, setEditor] = useState(() => restoredEditor(keys, userId));
  // 내 표시 이름: undefined(읽는 중) · null(프로필에 이름 없음) · 문자열. nameFailed: 읽지 못함
  const [myName, setMyName] = useState(isServer ? undefined : demoName || '나');
  const [nameFailed, setNameFailed] = useState(false);
  const seq = useRef(0);
  // 상세 조회 세대: 수정 저장이나 다른 글 열기로 올림. 그 전에 시작한 상세 응답은 버림
  const detailSeq = useRef(0);
  // 편집기 세대: 편집기를 열고 닫을 때마다 올림. 그 전에 시작한 수정 폼 조회의 응답은 버림
  const editSeq = useRef(0);
  // 작성 요청이 진행 중인지 (편집기 상태와 따로, 보내는 동안 다시 열거나 보내지 않게)
  const creating = useRef(false);
  const searchTimer = useRef(null);
  const alive = useRef(true);
  const stillHere = () => alive.current;

  // 첫 쪽 불러오기. 앞서 보낸 목록 요청(첫 쪽·[더 보기])의 응답은 버림
  function fetchFirst() {
    const id = (seq.current += 1);
    const { category: cat, q } = filters.current;
    return api.list({ category: cat, q }).then(
      (page) => {
        if (!alive.current || id !== seq.current) return;
        setList({ status: 'ready', items: page.items, nextCursor: page.nextCursor, loadingMore: false, error: null, moreError: null });
      },
      (error) => {
        if (!alive.current || id !== seq.current) return;
        const { action, message } = boardErrorOf(error, 'read');
        setList((l) => ({ ...l, status: 'error', loadingMore: false, error: { message, action } }));
      },
    );
  }
  function reload() {
    setList((l) => ({ ...l, status: 'loading', loadingMore: false, error: null, moreError: null }));
    return fetchFirst();
  }

  function loadMyName() {
    setNameFailed(false);
    api.myProfile(role).then(
      (profile) => alive.current && setMyName(myDisplayName(role, profile)),
      () => alive.current && setNameFailed(true),
    );
  }

  useEffect(() => {
    alive.current = true;
    fetchFirst();
    if (isServer) loadMyName();
    return () => {
      alive.current = false;
      clearTimeout(searchTimer.current);
    };
    // 계정이 바뀌면 부르는 쪽이 key로 새로 그림
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  function changeCategory(key) {
    if (key === filters.current.category) return;
    filters.current = { ...filters.current, category: key };
    setCategory(key);
    reload();
  }
  // 검색어: 입력이 멈추면(0.3초) 보냄. Enter는 바로 (now)
  function changeQuery(text, now = false) {
    setQuery(text);
    clearTimeout(searchTimer.current);
    const apply = () => {
      const q = searchTerm(text);
      if (q === filters.current.q) return;
      filters.current = { ...filters.current, q };
      reload();
    };
    if (now) apply();
    else searchTimer.current = setTimeout(apply, SEARCH_DELAY_MS);
  }

  // [더 보기]: 같은 분류·검색어로 다음 쪽. 빈 쪽이 오면 버튼을 숨김 (§13.1)
  function loadMore() {
    if (!list.nextCursor || list.loadingMore) return;
    const id = seq.current;
    const { category: cat, q } = filters.current;
    setList((l) => ({ ...l, loadingMore: true, moreError: null }));
    api.list({ category: cat, q, cursor: list.nextCursor }).then(
      (page) => {
        if (!alive.current || id !== seq.current) return;
        setList((l) => ({
          ...l,
          items: appendPage(l.items, page.items),
          nextCursor: page.items.length ? page.nextCursor : null,
          loadingMore: false,
        }));
      },
      (error) => {
        if (!alive.current || id !== seq.current) return;
        setList((l) => ({ ...l, loadingMore: false, moreError: boardErrorOf(error, 'read').message }));
      },
    );
  }

  const removeFromList = (id) => setList((l) => ({ ...l, items: l.items.filter((p) => p.id !== id) }));
  // 고친 글로 바꿈. 지금 분류와 맞지 않게 되었으면 뺌 (§14.4)
  const replaceInList = (post) =>
    setList((l) => ({
      ...l,
      items:
        filters.current.category && post.category !== filters.current.category
          ? l.items.filter((p) => p.id !== post.id)
          : l.items.map((p) => (p.id === post.id ? post : p)),
    }));
  // 상세·편집기를 그 글일 때만 닫음
  const closeIfShowing = (id) => {
    setDetail((d) => (d?.id === id ? null : d));
    setEditor((e) => (e?.mode === 'edit' && e.postId === id ? null : e));
  };

  // ── 상세 ──
  function refreshDetail(id) {
    const token = (detailSeq.current += 1);
    api.detail(id).then(
      (post) => {
        if (!alive.current || token !== detailSeq.current) return;
        setDetail((d) => (d?.id === id ? { ...d, post, status: 'ready' } : d));
        replaceInList(post);
      },
      (error) => {
        if (!alive.current || token !== detailSeq.current) return;
        const { action, message } = boardErrorOf(error, 'detail');
        if (action === 'gone') {
          setDetail((d) => (d?.id === id ? { ...d, post: null, status: 'gone' } : d));
          removeFromList(id);
          return;
        }
        // 목록에서 받은 내용은 그대로 보이고 안내만 더함
        setDetail((d) => (d?.id === id ? { ...d, status: 'ready', error: { message, action } } : d));
      },
    );
  }
  function openDetail(post) {
    editSeq.current += 1;
    setEditor((e) => (e?.mode === 'edit' ? null : e));
    setDetail({ id: post.id, post, status: 'loading', deleting: false, retrying: null, error: null });
    refreshDetail(post.id);
  }
  function closeDetail() {
    detailSeq.current += 1;
    editSeq.current += 1;
    setEditor((e) => (e?.mode === 'edit' ? null : e));
    setDetail(null);
  }

  // ── 삭제 (§6): 응답을 못 받거나 5xx면 다시 보냄. 404는 이미 지운 것 ──
  // 진행·오류·닫기는 이 글의 상세에만 적용하고, 지운 뒤에는 목록을 다시 불러 지우기 전 목록 응답을 버림
  async function removePost(id) {
    const onThis = (change) => setDetail((d) => (d?.id === id ? change(d) : d));
    onThis((d) => ({ ...d, deleting: true, retrying: null, error: null }));
    try {
      const { saved } = await api.remove(id, {
        onRetry: (n, total) => alive.current && onThis((d) => ({ ...d, retrying: { n, total } })),
        shouldContinue: stillHere,
      });
      if (!alive.current) return;
      removeFromList(id);
      closeIfShowing(id);
      reload();
      notify(
        saved
          ? '게시글을 삭제했습니다.'
          : '게시글이 화면에서는 삭제됐지만 브라우저 저장에 실패했습니다. 새로고침하면 다시 보일 수 있습니다.',
      );
    } catch (error) {
      if (!alive.current) return;
      const { action, message } = boardErrorOf(error, 'delete');
      if (action === 'gone') {
        removeFromList(id);
        closeIfShowing(id);
        reload();
        notify(message);
        return;
      }
      onThis((d) => ({ ...d, deleting: false, retrying: null, error: { message, action } }));
    }
  }

  // ── 편집기 ──
  // 새 글: 보내는 중이면 다시 열지 않음 (편집기 상태와 따로 creating으로 봄)
  function openCreate() {
    if (creating.current) return;
    editSeq.current += 1;
    detailSeq.current += 1;
    const restored = restoredEditor(keys, userId);
    setDetail(null);
    setEditor(
      restored ?? {
        mode: 'create',
        form: { category: filters.current.category ?? 'RECRUITMENT', title: '', body: '' },
        status: 'editing',
        locked: false,
        retrying: null,
        error: null,
        savedPostId: null,
      },
    );
  }
  // 수정 폼을 열 때 상세를 다시 불러 지금 내용으로 채움 (§14.4)
  function openEdit(post) {
    const token = (editSeq.current += 1);
    // 열기 전에 시작한 상세 조회는 이 폼의 내용을 덮지 않게 버림
    detailSeq.current += 1;
    const form = { category: post.category ?? 'RECRUITMENT', title: post.title, body: post.body };
    setEditor({ mode: 'edit', postId: post.id, form, status: 'loading', locked: false, retrying: null, error: null, savedPostId: null });
    api.detail(post.id).then(
      (fresh) => {
        if (!alive.current || token !== editSeq.current) return;
        setEditor((e) =>
          e?.postId === post.id && e.status === 'loading'
            ? { ...e, status: 'editing', form: { category: fresh.category ?? form.category, title: fresh.title, body: fresh.body } }
            : e,
        );
        setDetail((d) => (d?.id === post.id ? { ...d, post: fresh, status: 'ready' } : d));
        replaceInList(fresh);
      },
      (error) => {
        if (!alive.current) return;
        const { action, message } = boardErrorOf(error, 'detail');
        if (action === 'gone') {
          // 지운 글은 목록에서 빼고, 이 폼이 아직 열려 있을 때만 화면을 닫음
          removeFromList(post.id);
          if (token !== editSeq.current) return;
          closeIfShowing(post.id);
          notify('이미 지운 글이에요.');
          return;
        }
        if (token !== editSeq.current) return;
        setEditor((e) =>
          e?.postId === post.id
            ? {
                ...e,
                status: 'editing',
                // 로그인 만료는 [로그인하기]를 그대로 보임
                error: action === 'login' ? { message, action } : { message: `${message} 지금 보이는 내용은 앞서 받은 내용이에요.`, action: 'keep' },
              }
            : e,
        );
      },
    );
  }
  function changeForm(patch) {
    setEditor((e) => (e && !e.locked && e.status === 'editing' ? { ...e, form: { ...e.form, ...patch }, error: null } : e));
  }
  // [취소]·[작성 취소]: 잠긴 작성이면 이미 저장됐을 수 있다고 알리고 키를 버림 (§5)
  // 남은 초안을 저장소에서 지우지 못했으면 잠금과 상관없이 새로고침하면 다시 열릴 수 있다고 알림
  // (초안이 있었거나, 저장소를 읽지 못해 남은 초안이 있는지 모를 때)
  function cancelEditor() {
    if (editor?.status === 'sending') return;
    editSeq.current += 1;
    if (editor?.mode === 'create') {
      const mayRemain = Boolean(keys?.restore(userId)) || Boolean(keys?.unknown());
      const removed = keys ? keys.discard() : true;
      const storageNote = mayRemain && !removed ? ' 브라우저 저장소를 지우지 못해 새로고침하면 앞서 쓰던 글이 다시 열릴 수 있어요.' : '';
      if (editor.locked) {
        notify(`글이 이미 저장됐을 수 있어요. 목록에서 확인해 주세요.${storageNote}`);
        reload();
      } else if (storageNote) {
        notify(`작성을 취소했어요.${storageNote}`);
      }
    }
    setEditor(null);
  }
  const onRetry = (n, total) => alive.current && setEditor((e) => e && { ...e, retrying: { n, total } });

  async function submitCreate() {
    let body = requestBody(editor.form);
    let key = null;
    const wasLocked = editor.locked;
    if (keys) {
      const prepared = keys.prepare(userId, body);
      key = prepared.key;
      body = prepared.body;
    }
    creating.current = true;
    setEditor((e) => ({ ...e, status: 'sending', locked: Boolean(keys), form: { ...body }, retrying: null, error: null, savedPostId: null }));
    try {
      const { saved } = await api.create(body, { key, onRetry, shouldContinue: stillHere });
      // 화면이 닫혔어도 이 요청의 초안이면 결과를 적용
      keys?.discard(userId, key);
      if (!alive.current) return;
      setEditor(null);
      notify(
        !isServer && !saved
          ? '게시글이 화면에는 반영됐지만 브라우저 저장에 실패했습니다. 새로고침하면 사라질 수 있습니다.'
          : isServer
            ? '게시글을 등록했습니다.'
            : '게시글을 이 브라우저에 저장했습니다.',
      );
      // 지금 분류의 첫 쪽을 다시 부름. 새 글이 보이게 검색어는 비움
      clearTimeout(searchTimer.current);
      setQuery('');
      filters.current = { ...filters.current, q: null };
      reload();
    } catch (error) {
      const { action, message } = boardErrorOf(error, 'create');
      const settled = action === 'settled' || action === 'gone';
      // 이번 시도나 앞선 시도가 응답을 잃었거나 5xx면 저장됐을 수 있음: 잠근 채로 둠
      const maybeSaved = !settled && (wasLocked || error.uncertain || isRetryable(error) || error.code === 'STOPPED');
      if (settled) keys?.discard(userId, key);
      else if (maybeSaved) keys?.lock(userId, key);
      else keys?.unlock(userId, key);
      if (!alive.current) return;
      setEditor((e) =>
        e && {
          ...e,
          status: 'editing',
          retrying: null,
          locked: Boolean(keys) && maybeSaved,
          error: { message: maybeSaved && action !== 'retry' ? `${message} ${LOCKED_SUFFIX}` : message, action },
          savedPostId: error.postId ?? null,
        },
      );
    } finally {
      creating.current = false;
    }
  }

  async function submitEdit() {
    const id = editor.postId;
    const body = requestBody(editor.form);
    setEditor((e) => ({ ...e, status: 'sending', form: { ...body }, retrying: null, error: null }));
    try {
      const { post, saved } = await api.update(id, body, { onRetry, shouldContinue: stillHere });
      if (!alive.current) return;
      // 저장 전에 시작한 상세 조회의 응답은 버림
      detailSeq.current += 1;
      if (post) setDetail((d) => (d?.id === id ? { ...d, post, status: 'ready', error: null } : d));
      else refreshDetail(id);
      // 검색 중이면 고친 글이 검색어에 맞는지 서버가 다시 정하게 첫 쪽을 다시 부름
      if (filters.current.q) reload();
      else if (post) replaceInList(post);
      setEditor((e) => (e?.mode === 'edit' && e.postId === id ? null : e));
      notify(
        !isServer && !saved
          ? '게시글이 화면에는 반영됐지만 브라우저 저장에 실패했습니다. 새로고침하면 사라질 수 있습니다.'
          : isServer
            ? '게시글을 수정했습니다.'
            : '게시글을 이 브라우저에 저장했습니다.',
      );
    } catch (error) {
      if (!alive.current) return;
      const { action, message } = boardErrorOf(error, 'update');
      if (action === 'gone') {
        removeFromList(id);
        closeIfShowing(id);
        notify(message);
        return;
      }
      setEditor((e) => (e?.postId === id ? { ...e, status: 'editing', retrying: null, error: { message, action } } : e));
    }
  }

  // [게시글 저장]·[수정 저장]·[다시 시도]. 보내는 동안에는 다시 보내지 않음
  function submit() {
    if (!editor || editor.status !== 'editing' || creating.current) return;
    if (!editor.locked) {
      const problem = formProblem(editor.form);
      if (problem) {
        setEditor((e) => ({ ...e, error: { message: problem, action: 'keep' } }));
        return;
      }
      // 새 글은 게시글에 보일 이름을 확인한 뒤에만 보냄 (§4.1)
      if (editor.mode === 'create' && typeof myName !== 'string') return;
    }
    if (editor.mode === 'create') submitCreate();
    else submitEdit();
  }

  // 422로 알려 준 이미 저장된 글 지우기 (§5)
  async function removeSavedPost() {
    const id = editor?.savedPostId;
    if (!id) return;
    setEditor((e) => ({ ...e, status: 'sending', error: null }));
    try {
      await api.remove(id, { onRetry, shouldContinue: stillHere });
      if (!alive.current) return;
      setEditor((e) => e && { ...e, status: 'editing', retrying: null, savedPostId: null, error: null });
      notify('이미 저장된 글을 지웠습니다.');
      reload();
    } catch (error) {
      if (!alive.current) return;
      const { action, message } = boardErrorOf(error, 'delete');
      if (action === 'gone') {
        setEditor((e) => e && { ...e, status: 'editing', retrying: null, savedPostId: null, error: null });
        notify(message);
        return;
      }
      setEditor((e) => e && { ...e, status: 'editing', retrying: null, error: { message, action } });
    }
  }

  return {
    isServer,
    category,
    query,
    list,
    detail,
    editor,
    myName,
    nameFailed,
    sendingCreate: editor?.mode === 'create' && editor.status === 'sending',
    changeCategory,
    changeQuery,
    loadMore,
    reload,
    openDetail,
    closeDetail,
    removePost,
    openCreate,
    openEdit,
    changeForm,
    cancelEditor,
    submit,
    removeSavedPost,
    loadMyName,
  };
}

// 자유게시판 상태와 요청 (계약 docs/api/14_board_posts.md, NSU-264)
// 목록(분류·검색·[더 보기]), 상세, 작성·수정 편집기, 삭제를 맡습니다.
//   - 목록을 처음부터 다시 부를 때마다 seq를 올리고, 앞 요청의 늦은 응답은 버림 (§13.4)
//   - 작성이 201이면 첫 쪽을 다시 부름. 받은 글을 목록에 끼워 넣지 않음 (§13.1)
//   - 작성 키는 draft(board-draft.js)가 계정·재전송 본문과 함께 sessionStorage에 둠 (서버 모드만, §5)
import { useEffect, useRef, useState } from 'react';
import { appendPage, boardErrorOf, formProblem, myDisplayName, requestBody, searchTerm } from './board-rules.js';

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
  // 내 표시 이름: undefined(읽는 중·못 읽음) · null(프로필에 이름 없음) · 문자열
  const [myName, setMyName] = useState(isServer ? undefined : demoName || '나');
  const seq = useRef(0);
  const searchTimer = useRef(null);
  const alive = useRef(true);

  // 첫 쪽 불러오기. 앞서 보낸 목록 요청의 응답은 버림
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
    setList((l) => ({ ...l, status: 'loading', error: null, moreError: null }));
    return fetchFirst();
  }

  useEffect(() => {
    alive.current = true;
    fetchFirst();
    if (isServer) {
      api.myProfile(role).then(
        (profile) => alive.current && setMyName(myDisplayName(role, profile)),
        () => {},
      );
    }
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

  // ── 상세 ──
  function refreshDetail(id) {
    api.detail(id).then(
      (post) => {
        if (!alive.current) return;
        setDetail((d) => (d?.id === id ? { ...d, post, status: 'ready' } : d));
        replaceInList(post);
      },
      (error) => {
        if (!alive.current) return;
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
    setEditor(null);
    setDetail({ id: post.id, post, status: 'loading', deleting: false, retrying: null, error: null });
    refreshDetail(post.id);
  }
  function closeDetail() {
    setEditor((e) => (e?.mode === 'edit' ? null : e));
    setDetail(null);
  }

  // ── 삭제 (§6): 응답을 못 받거나 5xx면 다시 보냄. 404는 이미 지운 것 ──
  async function removePost(id) {
    setDetail((d) => d && { ...d, deleting: true, retrying: null, error: null });
    try {
      const { saved } = await api.remove(id, {
        onRetry: (n, total) => alive.current && setDetail((d) => d && { ...d, retrying: { n, total } }),
      });
      if (!alive.current) return;
      removeFromList(id);
      setDetail(null);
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
        setDetail(null);
        notify(message);
        return;
      }
      setDetail((d) => d && { ...d, deleting: false, retrying: null, error: { message, action } });
    }
  }

  // ── 편집기 ──
  function openCreate() {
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
    const form = { category: post.category ?? 'RECRUITMENT', title: post.title, body: post.body };
    setEditor({ mode: 'edit', postId: post.id, form, status: 'loading', locked: false, retrying: null, error: null, savedPostId: null });
    api.detail(post.id).then(
      (fresh) => {
        if (!alive.current) return;
        setEditor((e) =>
          e?.postId === post.id && e.status === 'loading'
            ? { ...e, status: 'editing', form: { category: fresh.category ?? form.category, title: fresh.title, body: fresh.body } }
            : e,
        );
        setDetail((d) => (d?.id === post.id ? { ...d, post: fresh } : d));
      },
      (error) => {
        if (!alive.current) return;
        const { action, message } = boardErrorOf(error, 'detail');
        if (action === 'gone') {
          setEditor(null);
          setDetail(null);
          removeFromList(post.id);
          notify('이미 지운 글이에요.');
          return;
        }
        setEditor((e) =>
          e?.postId === post.id
            ? { ...e, status: 'editing', error: { message: `${message} 지금 보이는 내용은 앞서 받은 내용이에요.`, action: 'keep' } }
            : e,
        );
      },
    );
  }
  function changeForm(patch) {
    setEditor((e) => (e && !e.locked && e.status === 'editing' ? { ...e, form: { ...e.form, ...patch }, error: null } : e));
  }
  // [취소]·[작성 취소]: 잠긴 작성이면 이미 저장됐을 수 있다고 알리고 키를 버림 (§5)
  function cancelEditor() {
    if (editor?.mode === 'create') {
      keys?.discard();
      if (editor.locked) {
        notify('글이 이미 저장됐을 수 있어요. 목록에서 확인해 주세요.');
        reload();
      }
    }
    setEditor(null);
  }
  const onRetry = (n, total) => alive.current && setEditor((e) => e && { ...e, retrying: { n, total } });

  async function submitCreate() {
    let body = requestBody(editor.form);
    let key = null;
    if (keys) {
      const prepared = keys.prepare(userId, body);
      key = prepared.key;
      body = prepared.body;
    }
    setEditor((e) => ({ ...e, status: 'sending', form: { ...body }, retrying: null, error: null, savedPostId: null }));
    try {
      const { saved } = await api.create(body, { key, onRetry });
      keys?.discard();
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
      if (action === 'retry') keys?.lock();
      if (action === 'settled' || action === 'gone') keys?.discard();
      if (!alive.current) return;
      setEditor((e) =>
        e && {
          ...e,
          status: 'editing',
          retrying: null,
          locked: action === 'retry' ? true : action === 'settled' || action === 'gone' ? false : e.locked,
          error: { message, action },
          savedPostId: error.postId ?? null,
        },
      );
    }
  }

  async function submitEdit() {
    const id = editor.postId;
    const body = requestBody(editor.form);
    setEditor((e) => ({ ...e, status: 'sending', form: { ...body }, retrying: null, error: null }));
    try {
      const { post, saved } = await api.update(id, body, { onRetry });
      if (!alive.current) return;
      if (post) {
        replaceInList(post);
        setDetail((d) => (d?.id === id ? { ...d, post, status: 'ready', error: null } : d));
      } else {
        refreshDetail(id);
      }
      setEditor(null);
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
        setEditor(null);
        setDetail(null);
        removeFromList(id);
        notify(message);
        return;
      }
      setEditor((e) => e && { ...e, status: 'editing', retrying: null, error: { message, action } });
    }
  }

  // [게시글 저장]·[수정 저장]·[다시 시도]. 보내는 동안에는 다시 보내지 않음
  function submit() {
    if (!editor || editor.status !== 'editing') return;
    if (!editor.locked) {
      const problem = formProblem(editor.form);
      if (problem) {
        setEditor((e) => ({ ...e, error: { message: problem, action: 'keep' } }));
        return;
      }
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
      await api.remove(id, { onRetry });
      if (!alive.current) return;
      setEditor((e) => e && { ...e, status: 'editing', retrying: null, savedPostId: null, error: { message: '이미 저장된 글을 지웠어요.', action: 'keep' } });
      reload();
    } catch (error) {
      if (!alive.current) return;
      const { action, message } = boardErrorOf(error, 'delete');
      setEditor((e) =>
        e && {
          ...e,
          status: 'editing',
          retrying: null,
          savedPostId: action === 'gone' ? null : e.savedPostId,
          error: { message, action: action === 'gone' ? 'keep' : action },
        },
      );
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
  };
}

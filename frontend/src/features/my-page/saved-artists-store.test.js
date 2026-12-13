// 관심 아티스트 서버 상태의 순서 규칙 (NSU-260)
// 실행: node --test src/features/my-page/saved-artists-store.test.js
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { SAVED_TEXT, createSavedArtistsStore } from './saved-artists-store.js';

// 응답을 테스트가 직접 끝내는 가짜 서버 창구
function fakeApi() {
  const calls = { list: [], save: [], remove: [] };
  function later(kind, arg) {
    let resolve;
    let reject;
    const promise = new Promise((res, rej) => {
      resolve = res;
      reject = rej;
    });
    calls[kind].push({ arg, resolve, reject });
    return promise;
  }
  return {
    calls,
    api: {
      mode: 'server',
      list: () => later('list'),
      save: (id) => later('save', id),
      remove: (id) => later('remove', id),
    },
  };
}
const item = (artistId) => ({ artistId, name: artistId });
const flush = () => new Promise((resolve) => setTimeout(resolve, 0));
const A = { account: 'user-a', enabled: true };
const B = { account: 'user-b', enabled: true };

function setup() {
  const { api, calls } = fakeApi();
  const store = createSavedArtistsStore(api);
  const notices = [];
  store.setHandlers({ notify: (text) => notices.push(text) });
  return { store, calls, notices };
}

test('계정을 바꾸면 앞 계정의 저장 응답은 버리고, 새 계정의 목록을 읽는다', async () => {
  const { store, calls, notices } = setup();
  store.setContext(A);
  store.refresh(A);
  calls.list[0].resolve([]);
  await flush();

  const saving = store.toggle(A, 'art-1');
  store.setContext(B);
  assert.equal(calls.list.length, 2, '새 계정으로 목록을 다시 읽음');
  calls.list[1].resolve([item('art-9')]);
  await flush();

  calls.save[0].resolve();
  await saving;
  await flush();
  const { list, pending } = store.getSnapshot();
  assert.equal(list.account, 'user-b');
  assert.deepEqual(list.ids, ['art-9'], '앞 계정의 저장이 새 계정 목록에 들어가지 않음');
  assert.deepEqual(notices, [], '앞 계정의 안내를 띄우지 않음');
  assert.deepEqual(pending, []);
  assert.equal(calls.list.length, 2, '앞 계정의 응답 때문에 다시 읽지 않음');
});

test('계정을 바꾼 뒤 끝난 앞 계정의 목록 응답은 쓰지 않는다', async () => {
  const { store, calls } = setup();
  store.setContext(A);
  store.refresh(A);
  store.setContext(B);
  calls.list[0].resolve([item('art-1')]);
  await flush();
  assert.notEqual(store.getSnapshot().list.account, 'user-a');
  calls.list[1].resolve([]);
  await flush();
  const { list } = store.getSnapshot();
  assert.equal(list.status, 'ready');
  assert.equal(list.account, 'user-b');
  assert.deepEqual(list.ids, []);
});

test('지금 계정의 저장 중에 미룬 목록 읽기는 저장이 끝난 뒤 한 번 실행한다', async () => {
  const { store, calls, notices } = setup();
  store.setContext(B);
  store.refresh(B);
  calls.list[0].resolve([]);
  await flush();

  const saving = store.toggle(B, 'art-2');
  store.refresh(B);
  assert.equal(calls.list.length, 1, '저장 중에는 읽지 않고 미룸');

  calls.save[0].resolve();
  await flush();
  assert.equal(calls.list.length, 2, '저장이 끝난 뒤 한 번 읽음');
  calls.list[1].resolve([item('art-2')]);
  await saving;
  await flush();
  assert.deepEqual(store.getSnapshot().list.ids, ['art-2']);
  assert.deepEqual(notices, [SAVED_TEXT]);
});

test('앞 계정의 저장이 남아 있어도 지금 계정의 쓰기가 끝나면 지금 계정으로 다시 읽는다', async () => {
  const { store, calls } = setup();
  store.setContext(A);
  const savingA = store.toggle(A, 'art-1');
  store.setContext(B);
  const savingB = store.toggle(B, 'art-2');
  // B의 저장이 먼저 끝났지만 B의 다시 읽기는 B의 쓰기가 남아 있지 않을 때 실행
  calls.save[1].resolve();
  await flush();
  assert.equal(calls.list.length, 1, 'B의 쓰기가 끝나 B로 읽음');
  calls.list[0].resolve([item('art-2')]);
  await savingB;
  calls.save[0].resolve();
  await savingA;
  await flush();
  assert.equal(store.getSnapshot().list.account, 'user-b');
  assert.deepEqual(store.getSnapshot().list.ids, ['art-2']);
});

test('자식 화면이 계정 설정보다 먼저 읽어도 넘긴 계정으로 읽고, 같은 계정이면 다시 보내지 않는다', async () => {
  const { store, calls } = setup();
  store.refresh(A);
  assert.equal(calls.list.length, 1);
  store.setContext(A);
  assert.equal(calls.list.length, 1, '이미 그 계정으로 읽기 시작함');
  calls.list[0].resolve([item('art-1')]);
  await flush();
  assert.deepEqual(store.getSnapshot().list.ids, ['art-1']);
});

test('다시 읽기에 실패해도 같은 계정의 카드는 남긴다', async () => {
  const { store, calls } = setup();
  store.refresh(A);
  calls.list[0].resolve([item('art-1')]);
  await flush();
  store.refresh(A);
  assert.equal(store.getSnapshot().list.status, 'ready', '읽는 동안 카드를 둠');
  calls.list[1].reject(new Error('offline'));
  await flush();
  const { list } = store.getSnapshot();
  assert.equal(list.status, 'error');
  assert.deepEqual(list.ids, ['art-1']);
});

test('행사 관계자가 아니면 읽지도 쓰지도 않는다', async () => {
  const { store, calls } = setup();
  const off = { account: 'user-c', enabled: false };
  store.setContext(off);
  await store.refresh(off);
  await store.toggle(off, 'art-1');
  assert.equal(calls.list.length + calls.save.length, 0);
});

test('A → B → A로 돌아와도 처음 A 때 보낸 저장 응답은 안내·반영하지 않고, 지금 A의 미룬 읽기는 실행한다', async () => {
  const { store, calls, notices } = setup();
  store.setContext(A);
  store.refresh(A);
  calls.list[0].resolve([]);
  await flush();

  const oldSave = store.toggle(A, 'art-1');
  store.setContext(B);
  store.setContext(A);
  // 돌아온 A의 목록 읽기는 앞서 보낸 A의 쓰기가 서버 목록을 바꾸므로 그 뒤로 미룸
  const listCalls = calls.list.length;
  store.refresh(A);
  assert.equal(calls.list.length, listCalls, 'A의 쓰기가 끝날 때까지 미룸');
  assert.deepEqual(store.getSnapshot().list.ids, [], '앞 세대 목록을 보이지 않음');

  calls.save[0].resolve();
  await flush();
  assert.deepEqual(notices, [], '앞 세대의 저장 안내를 띄우지 않음');
  assert.equal(calls.list.length, listCalls + 1, '쓰기가 끝난 뒤 지금 A로 읽음');
  calls.list.at(-1).resolve([item('art-1')]);
  await oldSave;
  await flush();
  const { list } = store.getSnapshot();
  assert.equal(list.account, 'user-a');
  assert.deepEqual(list.ids, ['art-1'], '서버 목록 그대로');
});

test('A → B → A의 앞 세대 목록 응답은 쓰지 않는다', async () => {
  const { store, calls } = setup();
  store.setContext(A);
  store.refresh(A);
  store.setContext(B);
  store.setContext(A);
  const fresh = calls.list.length - 1;
  calls.list[0].resolve([item('old')]);
  await flush();
  assert.deepEqual(store.getSnapshot().list.ids, []);
  calls.list[fresh].resolve([item('new')]);
  await flush();
  assert.deepEqual(store.getSnapshot().list.ids, ['new']);
});

test('같은 아티스트라도 다른 계정의 쓰기 중에 지금 계정의 저장을 보낸다', async () => {
  const { store, calls, notices } = setup();
  store.setContext(A);
  const savingA = store.toggle(A, 'art-1');
  store.setContext(B);
  const savingB = store.toggle(B, 'art-1');
  assert.equal(calls.save.length, 2, 'B의 저장도 보냄');
  assert.deepEqual(store.getSnapshot().pending, [['art-1', 'user-a'], ['art-1', 'user-b']]);
  calls.save[1].resolve();
  await flush();
  assert.deepEqual(notices, [SAVED_TEXT]);
  calls.list.at(-1).resolve([item('art-1')]);
  await savingB;
  calls.save[0].resolve();
  await savingA;
  assert.deepEqual(store.getSnapshot().pending, []);
});

// 즉시 추천 화면의 상태를 App이 보관하는 규칙 (NSU-126)
// 화면을 나갔다 와도 고르던 조건, 진행 중인 검색, 마지막 결과가 남고, 로그인 세션이 바뀌면 앞 세션의 것을 보이지 않는다.
// accountKey 자리에는 App이 만든 세션 키(계정 + 로그인 세션 번호)를 넣는다
// state 모양: { accountKey, draft: 고르는 중인 조건, pending: { id } | null, failure: { code, text } | null,
//              last: { selection, body, results, searchedAt } | null }

// 지금 계정의 상태 (다른 계정의 상태면 없는 것으로 본다)
export function stateFor(state, accountKey) {
  return state && state.accountKey === accountKey ? state : null;
}

const baseFor = (prev, accountKey) => stateFor(prev, accountKey) ?? { accountKey, draft: null, pending: null, failure: null, last: null };

// 고르는 중인 조건 저장 (검색하지 않아도 남는다)
export function saveDraft(prev, accountKey, draft) {
  return { ...baseFor(prev, accountKey), draft };
}

// 검색 시작: 진행 중 표시. 이미 진행 중이면 그대로 둔다(같은 계정의 두 번째 요청은 429이고 한도를 쓴다)
export function startSearch(prev, accountKey, id) {
  const base = baseFor(prev, accountKey);
  if (base.pending) return prev;
  return { ...base, pending: { id }, failure: null };
}

// 검색 끝: 시작한 계정과 요청이 지금 상태와 같을 때만 반영한다 (늦게 온 앞 계정의 응답은 버림)
// patch: { last } 또는 { failure }
export function finishSearch(prev, accountKey, id, patch) {
  const base = stateFor(prev, accountKey);
  if (!base || base.pending?.id !== id) return prev;
  return { ...base, pending: null, ...patch };
}

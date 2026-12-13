// 관심 아티스트 쓰기(저장·해제) 진행 상태를 계정과 아티스트별로 셈 (NSU-260)
// 계정이 바뀐 뒤에도 앞 계정의 요청이 남아 있을 수 있으므로, 지금 계정의 쓰기만 지금 계정의 목록 읽기를 미룸
// 같은 아티스트라도 계정이 다르면 따로 셈 (계약 §6.3의 순서는 한 사람 안에서)
// 화면 없이 값만 다루는 모듈 (실행 테스트: node --test src/features/my-page/saved-writes.test.js)
export function createWriteTracker() {
  // [계정, 아티스트 ID] 목록
  let busy = [];
  const has = (account, artistId) => busy.some(([owner, id]) => owner === account && id === artistId);
  return {
    // 이 계정에서 같은 아티스트의 쓰기가 진행 중이면 false (다음 요청은 앞 응답 뒤에, 계약 §6.3)
    start(account, artistId) {
      if (has(account, artistId)) return false;
      busy = [...busy, [account, artistId]];
      return true;
    },
    finish(account, artistId) {
      busy = busy.filter(([owner, id]) => !(owner === account && id === artistId));
    },
    // 이 계정의 쓰기가 하나라도 진행 중인지
    busyFor(account) {
      return busy.some(([owner]) => owner === account);
    },
    // 이 계정에서 이 아티스트의 쓰기가 진행 중인지 (버튼을 막을 때. start가 false를 낼 때와 같음)
    pendingFor: has,
    // 화면 상태로 쓸 복사본 [[아티스트 ID, 계정]]
    snapshot() {
      return busy.map(([owner, id]) => [id, owner]);
    },
  };
}

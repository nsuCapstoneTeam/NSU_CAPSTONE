// 관심 아티스트 쓰기(저장·해제) 진행 상태를 계정별로 셈 (NSU-260)
// 계정이 바뀐 뒤에도 앞 계정의 요청이 남아 있을 수 있으므로, 지금 계정의 쓰기만 지금 계정의 목록 읽기를 미룸
// 화면 없이 값만 다루는 모듈 (실행 테스트: node --test src/features/my-page/saved-writes.test.js)
export function createWriteTracker() {
  // 아티스트 ID → 그 쓰기를 보낸 계정
  const busy = new Map();
  return {
    // 같은 아티스트의 쓰기가 진행 중이면 false (다음 요청은 앞 응답 뒤에, 계약 §6.3)
    start(account, artistId) {
      if (busy.has(artistId)) return false;
      busy.set(artistId, account);
      return true;
    },
    finish(artistId) {
      busy.delete(artistId);
    },
    // 이 계정의 쓰기가 하나라도 진행 중인지
    busyFor(account) {
      for (const owner of busy.values()) if (owner === account) return true;
      return false;
    },
    // 이 계정에서 이 아티스트의 쓰기가 진행 중인지 (버튼을 막을 때)
    pendingFor(account, artistId) {
      return busy.has(artistId) && busy.get(artistId) === account;
    },
    // 화면 상태로 쓸 복사본 [[아티스트 ID, 계정]]
    snapshot() {
      return [...busy.entries()];
    },
  };
}

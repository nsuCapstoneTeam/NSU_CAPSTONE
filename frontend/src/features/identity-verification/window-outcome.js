// 실명 본인확인 창의 결과 판단 (계약 08 §6, NSU-149)
// 앱이 처음 뜰 때 불리는 identity-return.js도 쓰므로 다른 파일을 불러오지 않는다.

// 창의 결과(데스크톱은 SDK 반환값, 모바일은 돌아온 주소의 쿼리) → 할 일
//   { kind: 'complete', identityVerificationId } : code가 없을 때만 완료를 부른다 (계약 08 §6)
//   { kind: 'closed' } : 창을 닫았거나 실패함. 서버를 부르지 않고 안내
//   { kind: 'redirecting' } : 모바일에서 페이지가 넘어가는 중 (SDK가 아무것도 돌려주지 않음)
// fallbackId: 반환값에 ID가 없을 때 쓸, 시작 응답의 ID
export function windowOutcome(result, fallbackId = null) {
  if (result === undefined || result === null) return { kind: 'redirecting' };
  if (result.code !== undefined && result.code !== null && result.code !== '') return { kind: 'closed' };
  const id = typeof result.identityVerificationId === 'string' && result.identityVerificationId ? result.identityVerificationId : fallbackId;
  return id ? { kind: 'complete', identityVerificationId: id } : { kind: 'closed' };
}

# 회원 탈퇴 API

로그인한 회원이 본인 확인을 다시 한 뒤 계정을 탈퇴하는 API다. 탈퇴가 커밋되면 개인정보를 바로 파기하고, 그 계정의 토큰은 더 쓸 수 없다. 되돌릴 수 없다.

- 구현 이슈: NSU-167
- 요구사항: SSOT 초안 `AUTH-162`(회원 탈퇴와 개인정보 파기), `AUTH-156`·`AI-038`
- 결정 기록: [authentication/02 회원 탈퇴와 개인정보 파기](../adr/authentication/02_account_withdrawal.md)
- 운영자가 대신 처리하는 절차: [운영자 탈퇴 runbook](../runbook/account_withdrawal.md)
- 관련 계약: [07 토큰](./07_auth_tokens.md), [가입 인증 발송 한도](./signup-terms-and-send-limits.md)
- 공통 규칙: [00_conventions.md](./00_conventions.md). Scalar 태그 이름은 `회원 탈퇴`다

## 1. 엔드포인트

| 동작 | 메서드·경로 | 호출 주체 | 성공 |
|---|---|---|---|
| 인증번호 발송 | `POST /api/v1/me/withdrawal/phone-verification/send` | `ACTIVE`인 소셜 가입 회원 | `204` |
| 탈퇴 | `POST /api/v1/me/withdrawal` | `ACTIVE` 회원 | `204` |

- 모든 요청에 `Authorization: Bearer {accessToken}`이 필요하다.
- 시연 서버의 쓰기 차단(00 §8)을 받지 않는다. 허용 목록 밖 계정도 자기 정보를 지울 수 있어야 한다.
- 발송은 요청 본문이 없다. 인증번호는 계정에 등록된 휴대폰으로 간다.

## 2. 본인 확인

가입 방식에 따라 하나만 쓴다. 비밀번호가 있는 계정은 비밀번호로, 없는 계정(소셜 가입)은 휴대폰 인증번호로 확인한다.

```json
{ "password": "현재 비밀번호" }
```

```json
{ "verificationCode": "123456" }
```

- 둘 다 보내거나 둘 다 없으면(빈 문자열 포함) `400 VALIDATION_ERROR`다.
- 틀린 비밀번호는 로그인과 같은 실패 한도로 센다. 한도를 넘으면 맞는 비밀번호도 `429 TOO_MANY_REQUESTS`다.
- 인증번호의 유효 시간, 재전송 대기, 발송·오답 한도는 가입 인증과 같고 같은 카운터를 쓴다. 서버 전체 SMS 한도에 함께 들어간다.
- 인증번호는 그 계정의 탈퇴에만 쓸 수 있고 한 번 맞으면 사라진다. 맞은 뒤 탈퇴 처리가 `503`으로 끝나면 인증번호를 다시 받아야 한다.
- 비밀번호와 인증번호는 로그에 남기지 않는다.

## 3. 오류와 검사 순서

위에서부터 먼저 걸리는 것으로 답한다.

| HTTP | `code` | 상황 |
|---|---|---|
| 401 | `AUTHENTICATION_REQUIRED` | 토큰이 없거나 만료됐거나, 이미 탈퇴한 계정이다 |
| 400 | (ProblemDetail) | JSON 문법·타입 오류 |
| 429 | `TOO_MANY_REQUESTS` | 계정별 요청 한도 `WITHDRAWAL`(연달아 5건, 그 뒤 5분마다 1건. 두 경로가 함께 쓴다) |
| 400 | `VALIDATION_ERROR` | 탈퇴: 본인 확인 값이 없거나 둘 다 있다 |
| 403 | `ACCESS_DENIED` | `ACTIVE`가 아니다. 정지된 회원의 탈퇴는 개인정보 창구에서 처리한다 |
| 409 | `WITHDRAWAL_METHOD_MISMATCH` | 가입 방식과 다른 확인 방법이다(비밀번호 계정의 인증번호 발송 포함) |
| 429 | `TOO_MANY_REQUESTS` | 비밀번호 실패 한도(로그인과 같은 카운터)를 넘음. 비밀번호를 확인하기 전에 걸린다 |
| 400 | `WITHDRAWAL_PASSWORD_INVALID` | 비밀번호가 틀렸다 |
| 400 | `VERIFICATION_CODE_INVALID`, `VERIFICATION_CODE_EXPIRED` | 인증번호가 틀렸거나, 만료됐거나, 보낸 적이 없다 |
| 429 | `VERIFICATION_REQUEST_LIMIT_EXCEEDED`, `VERIFICATION_ATTEMPT_LIMIT_EXCEEDED`, `TOO_MANY_REQUESTS` | 발송·확인·비밀번호 실패 한도. `Retry-After`가 있으면 그 뒤에 다시 한다 |
| 503 | `VERIFICATION_DELIVERY_FAILED`, `RATE_LIMIT_UNAVAILABLE` | 문자를 보내지 못했거나 한도를 확인할 수 없다 |
| 503 | `WITHDRAWAL_BUSY` | 다른 작업과 겹쳐 시간 안에 처리하지 못했다. 아무것도 바뀌지 않았다 |

`204`가 아니어도 `500`이거나 위 표에 없는 응답(프록시의 `502`·`504` 포함)은 탈퇴가 커밋된 뒤 응답을 잃은 경우일 수 있다. 위 표의 오류 응답(`WITHDRAWAL_BUSY` 포함)은 앱이 `code`를 붙여 돌려준 롤백이 확인된 것이라 계정과 데이터가 그대로다. 응답을 받지 못했거나 `500`·표에 없는 응답을 받았으면 아직 만료되지 않은 같은 토큰으로 인증이 필요한 요청(예: `GET /api/v1/me/events`)을 보내 본다. `401`이면 탈퇴된 것이다. 토큰이 만료됐다면 로그인을 시도해 본다.

## 4. 탈퇴하면 일어나는 일

한 트랜잭션에서 처리한다. 일부만 지워진 상태는 없다. 무엇을 지우는지는 [ADR authentication/02](../adr/authentication/02_account_withdrawal.md) D4의 표가 기준이다.

- 계정은 `WITHDRAWN`이 되고 이메일·휴대폰·비밀번호·소셜 연결이 사라진다. 같은 이메일·휴대폰·소셜 계정으로 다시 가입할 수 있고, 새 계정은 이전 데이터를 이어받지 않는다.
- 그 계정의 Access Token으로 새로 시작한 인증 필요 요청은 `401`이고, Refresh Token 재발급도 거절된다.
- 곡은 바로 추천과 재생에서 빠지고 파일은 서버의 정리 작업이 지운다. 곡 행(제목·등록번호 등)과 권리 서류 행은 남는다. 보관 기준은 NSU-104·NSU-185가 정한다.
- 등록한 행사, 댓글, 게시글은 보이지 않게 되고 내용이 비워진다.

## 5. 화면이 할 일

- 탈퇴 전에 되돌릴 수 없다는 확인을 받는다.
- `204`를 받으면 보관한 두 토큰을 지우고 첫 화면으로 간다.
- 소셜 가입 회원에게는 비밀번호 대신 인증번호 받기를 보인다. `409 WITHDRAWAL_METHOD_MISMATCH`가 오면 다른 방법으로 바꾼다.
- 인증번호를 받을 수 없는 회원에게는 개인정보 창구를 안내한다.

## 6. 하지 않는 것

- AI 서버의 음원 임베딩 삭제 연동(NSU-242)
- 탈퇴한 댓글·게시글을 숨긴 채 일정 기간 보관하기. 지금은 바로 비운다

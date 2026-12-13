# API 공통 규칙

Spring Boot 서비스 API 전체에 적용하는 규칙이다. 개별 API 문서는 이 문서의 규칙을 따르고, 예외가 있으면 해당 문서에 이유와 함께 적는다.

> 상태: Trust Profile API(NSU-70) 설계에서 처음 정했다. §1 경로와 버전, §7 인증과 호출 주체는 이 문서가 들어간 PR #127의 리뷰에서 다른 Spring 담당자(Seokyun Kang)가 확인했다(2026-10-12). §8 에러 형식은 먼저 구현된 ADR-007과 달라 ADR-007에 맞췄다(2026-10-14 결정). §10 API 문서화와 프론트 전달은 NSU-102 설계에서 정했고 PR 리뷰에서 확정한다(2026-10-20). §11 요청 ID는 NSU-146 설계에서 정했고 PR 리뷰에서 확정한다(2026-11-11). §8의 서블릿 오류 처리 예외와 `400`·`401` 행의 인증 전 거절 문장은 NSU-217 설계에서 정했고 PR 리뷰에서 확정한다(2026-12-07).

---

## 1. 경로와 버전

```text
/api/v1/{자원}
```

- API 버전은 URL 경로 접두사(`/api/v1`)로 표기한다. 헤더나 미디어 타입 버전은 쓰지 않는다.
- v1 안에서는 필드 추가처럼 기존 클라이언트를 깨지 않는 변경만 한다. 필드 삭제, 타입 변경, 의미 변경이 필요하면 `/api/v2`를 연다.
- 도메인 정책 버전(예: `reliability-v1`)은 API 버전과 독립적이다. 정책 버전이 바뀌어도 API 버전은 유지하고, 응답 본문의 필드로 정책 버전을 알린다.
- 관리자 기능은 일반 사용자 API와 분리한다(SSOT `ADMIN-094`). 관리자 API의 포트·경로·인증, 공개 포트의 본문 없는 `404`, 공개 API 문서 제외는 별도 계약으로 정한다. 이 문서의 §7·§8·§10과 다르면 그 계약을 따른다([12 §1](./12_admin_artist_view.md), ADR [admin_system/00](../adr/admin_system/00_admin_authentication_and_artist_view.md)).
- `/api/v1/me/{자원}`은 토큰의 `sub` 사용자, 즉 호출자 자신의 자원을 가리킨다(예: `GET /api/v1/me/events`). 다른 사용자의 같은 자원을 가리키는 경로는 필요해질 때 따로 설계한다.

## 2. 명명

| 대상 | 규칙 | 예 |
|---|---|---|
| 경로 | 소문자 kebab-case, 동사 금지 | `/api/v1/artists/{artistId}/trust-profile` |
| 컬렉션 자원 | 복수형 명사 | `artists` |
| 1:1 하위 자원 | 단수형 명사 | `trust-profile` |
| JSON 필드, 쿼리 파라미터 | camelCase | `policyVersion`, `artistId` |
| 불리언 JSON 필드 | `is`·`has`·`can`으로 시작하는 camelCase | `isNewArtist`, `isPaProvided` |
| enum 값 | UPPER_SNAKE_CASE 문자열 | `RECENT_NO_SHOW` |

- CRUD로 표현하기 어려운 상태 전이는 동사 경로 대신 단수형 명사의 1:1 하위 자원에 `PUT`으로 둔다(예: `PUT /api/v1/events/{eventId}/cancellation`). 같은 요청을 다시 보내도 결과가 같다.
- 예외: 지역 코드는 UPPER_SNAKE가 아니라 행정안전부 법정동코드의 숫자 문자열이다(예: `11680`). 공인 코드를 써야 시·도와 시·군·구의 포함 관계를 코드 앞자리로 알 수 있다([03 §7](./03_events.md#7-지역-목록)).
- 불리언 필드는 무엇이 참인지 이름으로 알 수 있게 접두사를 붙인다. [03 선택정보](./03_events.md#34-선택정보-details)에서 정했다(2026-10-18). 그 전에 구현된 Auth API의 `emailVerified`는 화면이 이미 쓰고 있어 바꾸지 않는다.

## 3. 응답 형태

- **필드는 생략하지 않는다.** 값이 없거나 숨겨야 하면 키를 두고 `null`을 넣는다. 조건에 따라 키가 사라지는 응답은 클라이언트가 "값 없음"과 "구버전 응답"을 구분할 수 없게 만든다.
- **`null`이 되는 조건은 문서에 불변식으로 적는다.** 예: `confidenceLevel = LOW ⇔ ratePercent = null`.
- **목록은 비어 있으면 `[]`다.** `null`을 쓰지 않는다.
- **enum 값은 v1 안에서 추가될 수 있다.** 클라이언트는 모르는 enum 값을 받아도 실패하지 않아야 한다(일반 문구로 표시하거나 무시). enum 값의 삭제와 의미 변경은 breaking change다.
- **문서에 적힌 타입이 계약이다.** 특정 시점에 항상 같은 값이 나오더라도(예: MVP에서 항상 `LOW`) 클라이언트는 문서에 적힌 모든 값을 처리해야 한다.

## 4. 날짜와 시간

| 형식 | 표기 | 기준 |
|---|---|---|
| 월 | `YYYY-MM` 문자열 | `Asia/Seoul` |
| 시각 | ISO-8601 `YYYY-MM-DDTHH:mm:ss+09:00` 문자열. 초 단위이며 소수 초는 쓰지 않는다 | `Asia/Seoul` (오프셋 `+09:00`을 항상 붙인다) |
| 날짜 | `YYYY-MM-DD` 문자열 | `Asia/Seoul` 달력 날짜 |
| 시:분 | `HH:mm` 문자열. 24시간제이며 분 단위다 | `Asia/Seoul` 벽시계 값. 오프셋을 붙이지 않는다 |

- 시각은 [02 추천 응답](./02_recommendation_trust_and_new_artist.md)의 `createdAt`에서 처음 정했다(2026-10-07).
- 날짜와 시:분은 [03 행사 API](./03_events.md)에서 처음 정했다(2026-10-18). 행사 시간처럼 그 장소의 벽시계 값을 나타낼 때 쓴다. 일이 일어난 시점(`createdAt` 등)은 시각 형식을 쓴다.
- 다른 형식은 처음 필요한 API에서 정하고 이 표에 추가한다.

## 5. 페이지네이션

크기가 정책으로 고정된 응답(Trust Profile, 추천 결과)과 행정구역이 개편될 때만 바뀌는 지역 목록([03 §7](./03_events.md#7-지역-목록), 시·군·구 230개)은 페이지네이션하지 않는다. 크기가 늘어나는 목록은 offset 방식을 쓴다. [03 내 행사 목록](./03_events.md#6-내-행사-목록)에서 처음 정했다(2026-10-18).

| 항목 | 규칙 |
|---|---|
| 요청 파라미터 | `page`(0부터 시작, 기본 `0`), `size`(기본 `20`, 최대 `100`) |
| 응답 | `{"items": [...], "page": 0, "size": 20, "totalElements": 35, "totalPages": 2}` |
| 범위를 벗어난 값 | `page < 0`, `size < 1`, `size > 100`이면 `400 VALIDATION_ERROR` |
| 마지막 페이지를 넘긴 `page` | `200`, `items: []` |
| 정렬 | 목록마다 API 문서에 정한다. 정렬 값이 같으면 식별자로 순서를 고정한다 |

- 뒤쪽 페이지가 느려지지 않도록 필터·정렬과 같은 순서의 인덱스를 둔다. offset은 건너뛰는 행을 모두 읽기 때문이다.
- 페이지를 넘기는 사이에 앞쪽 항목이 추가·삭제되면 같은 항목이 두 번 보이거나 빠질 수 있다. 이것이 문제가 되는 목록, 항목이 많아 깊은 페이지가 생기는 목록, 무한 스크롤로 넘기는 목록(DM, 댓글 등)은 아래 cursor 방식을 쓴다.

### 5.1 cursor 방식

[10 행사 댓글](./10_event_comments.md#53-cursor-규칙)에서 처음 정했다(2026-11-22, NSU-128).

| 항목 | 규칙 |
|---|---|
| 요청 파라미터 | `cursor`(선택, 문자열), `size`(선택, 기본 `20`, 최대 `100`) |
| 응답 | `{"items": [...], "nextCursor": "..."}`. `items`는 `size`개 이하다 |
| 다음 페이지 | 받은 `nextCursor`를 같은 목록 요청의 `cursor`에 그대로 넣는다. 첫 페이지는 `cursor` 없이 부른다 |
| 끝 | `nextCursor = null`이면 더 볼 항목이 없다 |
| 범위를 벗어난 값 | `size`가 정수가 아니거나 1보다 작거나 100보다 크면 `400 VALIDATION_ERROR`. 형식이 틀린 `cursor`도 `400 VALIDATION_ERROR` |
| 전체 수 | 주지 않는다(`totalElements` 없음) |
| 정렬 | 목록마다 API 문서에 정한다. 정렬 값이 같으면 식별자로 순서를 고정한다 |

- `cursor`는 불투명 문자열이다. 클라이언트는 해석하거나 만들지 않는다. 형식은 예고 없이 바뀔 수 있다.
- `cursor`는 그것을 준 목록에서만 쓴다.
- `cursor`는 마지막 항목의 위치(정렬 값과 식별자)만 담는다. 그래서 넘기는 사이에 앞쪽 항목이 지워져도 다음 페이지가 밀리거나 겹치지 않는다.
- `nextCursor`가 있어도 다음 페이지가 빌 수 있다. 그사이 남은 항목이 지워진 경우다.
- 정렬 값과 식별자 순서의 인덱스를 둔다. 그러면 깊은 페이지도 앞쪽 행을 건너뛰며 읽지 않는다.

## 6. 식별자

- 사용자 식별자는 `users.id`(UUIDv7)다. 다른 도메인도 `users.id`를 연결 기준으로 쓴다(SSOT `AUTH`).
- `artistId`는 `role = ARTIST`인 사용자의 `users.id`다. 별도의 아티스트 프로필 식별자를 API에 노출하지 않는다.
- JSON과 경로에서 UUID는 소문자 하이픈 표기 문자열(`0192f3a4-...`)로 쓴다.
- UUID 형식이 아닌 식별자는 `400`으로 거절한다.

## 7. 인증과 호출 주체

`users` 테이블, 회원가입, 로그인, 토큰 발급은 Auth/User 도메인이 소유한다. 다른 API는 아래를 전제로 한다.

- `Authorization: Bearer {accessToken}` (JWT)
- `sub` = `users.id`(UUIDv7), `role` claim = `ARTIST` 또는 `EVENT_PARTNER`
- 계정 상태(`ACTIVE`, `SUSPENDED`, `WITHDRAWN`)에 따른 로그인 허용 여부는 Auth/User 도메인이 정한다.
- Access Token 만료 뒤 재발급과 로그아웃은 Refresh Token으로 한다([07 토큰 API](./07_auth_tokens.md)).
- 관리자 API(`/api/admin/v1`)의 인증과 호출 주체는 이 절이 아니라 [12 §1](./12_admin_artist_view.md)을 따른다.

## 8. 에러 형식

애플리케이션 오류 응답은 [ADR-007](../adr/ADR-007-spring-backend-global-exception-handling.md)의 `{code, message}` 형식이다(2026-10-14 결정). 이 문서는 처음에 RFC 9457 Problem Details를 정했지만, 먼저 구현되어 프론트가 쓰고 있는 ADR-007에 맞췄다.

- 대상: `BusinessException`, 요청 DTO 검증 실패, `401`·`403`, 예상하지 못한 `500`. Spring MVC가 5xx로 처리하는 표준 예외(`HttpMessageNotWritableException`, `MissingPathVariableException` 등)도 `500 INTERNAL_SERVER_ERROR`로 답한다([logging/01](../adr/logging/01_server_error_exception_log.md) Decision 5).
- 예외: 잘못된 JSON, Spring MVC가 읽는 쿼리·폼 파라미터의 잘못된 퍼센트 인코딩(아래 한정), 지원하지 않는 HTTP method처럼 Spring MVC가 직접 처리하는 표준 4xx는 프레임워크의 기존 응답(`ProblemDetail`)을 그대로 쓴다(ADR-007 §4.4). 클라이언트는 이 경우 HTTP 상태 코드로 분기한다.
  - 퍼센트 인코딩 `400`의 범위: 쿼리 문자열과 `POST` 폼 본문이다. Tomcat이 파라미터로 파싱하다 내는 오류를 Spring MVC가 받는다([ADR request_body_limit/00](../adr/request_body_limit/00_request_body_size_limit.md) Decision 4).
  - `PUT`·`PATCH`·`DELETE`의 폼 본문은 이 범위 밖이다. 이 형식의 본문을 받는 API는 없고, 서버는 multipart가 아닌 다른 지원하지 않는 `Content-Type`과 똑같이 다룬다([ADR request_body_limit/01](../adr/request_body_limit/01_disable_form_content_filter.md)). 인증 전에 읽지 않으므로 잘못 인코딩해도 응답이 달라지지 않고 ERROR 로그도 남지 않는다. 토큰이 필요한 사용자 API에 토큰 없이 보내면 `401`이다. `/api/admin/**`은 [12](./12_admin_artist_view.md) §1을 따른다(공개 포트는 본문 없는 `404`). 본문을 읽기 전의 검사(§12)를 지난 요청은, 본문을 받는 API면 `415`(`ProblemDetail`)이고 본문을 받지 않는 API면 본문을 무시하고 판정·처리한다.
- 예외: 앱의 오류 처리기(`GlobalExceptionHandler`, `JsonAuthenticationEntryPoint`·`JsonAccessDeniedHandler`)를 거치지 않고 서블릿 오류 처리(`/error`)로 넘어간 응답은 실제 상태와 Spring Boot 기본 오류 본문을 쓴다. JSON 본문은 `timestamp`, `status`, `error`, `path`이고, `Accept: text/html`이면 Boot 기본 HTML 화면이다. 상태 코드만 계약이고 본문은 계약이 아니다. 클라이언트는 상태 코드로 분기한다([ADR authentication/03](../adr/authentication/03_error_dispatch_real_status.md), NSU-217).
  - 앱이 처리하기 전에 거절된 요청이 여기에 든다. 토큰을 보냈는지와 상관없다. 예: Spring Security 방화벽이 거절한 경로(`;` 등)·비표준 HTTP 메서드·보안 처리가 읽는 헤더의 허용하지 않는 문자는 `400`, `TRACE`는 `405`, 인증 전에 읽힌 쿼리의 잘못된 퍼센트 인코딩 가운데 Tomcat이 상태를 정한 것(OAuth callback 등)은 `400`, 인증 전 필터에서 난 서버 오류는 `500`이다. 보안 처리가 상태를 직접 정한 거절은 그 상태다(예: OAuth 로그인 시작 주소의 잘못된 퍼센트 인코딩 쿼리는 Spring Security가 `500`으로 끝낸다). 정상 화면 흐름의 요청은 이런 `4xx`를 받지 않는다.
  - 오류 응답을 만들다 실패하면(예: 경로 매개변수 `;x=%ZZ`처럼 디코딩할 수 없는 원래 주소, `Accept`의 제어 문자) 본문 없이 상태만 돌려준다. 상태는 원래 상태 그대로다(예: `TRACE`는 `405`). 앱의 오류 처리기가 이미 본문을 써서 내보낸 뒤의 실패는 그 본문이 남지만, 이때도 상태는 원래 상태다.
  - 토큰이 필요한 경로에 토큰 없이 보낸 정상 형식의 요청은 그대로 `401 AUTHENTICATION_REQUIRED`다. 없는 경로도 토큰이 없으면 `401`이다.

```json
{
  "code": "ARTIST_NOT_FOUND",
  "message": "아티스트를 찾을 수 없습니다."
}
```

| 필드 | 계약 여부 | 설명 |
|---|---|---|
| `code` | 계약 | 클라이언트 분기 기준. UPPER_SNAKE_CASE |
| `message` | 계약 아님 | 사람이 읽는 문장. 문구가 바뀔 수 있으므로 파싱하지 않는다 |

- HTTP 상태 코드는 응답 상태로만 알린다. 본문에 따로 넣지 않는다.
- 오류 본문에는 `code`·`message` 밖에 그 `code`에만 쓰는 필드를 더할 수 있다. 더한 필드와 뜻은 그 API의 계약 문서가 정하고, 클라이언트는 모르는 필드를 무시한다(첫 사례: [14 §7.2](./14_board_posts.md#72-오류-표) `422 IDEMPOTENCY_KEY_REUSED`의 `postId`).

공통 `code`:

| HTTP | `code` | 상황 |
|---|---|---|
| 400 | `VALIDATION_ERROR` | 요청 본문·파라미터 검증 실패 (ADR-007). MVC가 요청 인자로 읽는 헤더(예: `Idempotency-Key`)에 허용하지 않는 문자(제어 문자 등)가 있어 서버가 읽기를 거절한 경우도 같다. `Authorization`처럼 보안 처리에서 먼저 읽는 헤더는 보안 처리(방화벽)가 거절한다. 상태는 같은 `400`이지만 본문은 이 형식이 아니다(위 서블릿 오류 처리 예외, [ADR logging/00](../adr/logging/00_structured_logs_and_request_id.md) Decision 7). NSU-217 전에는 `401`이었다. 파일 업로드 API(04, 16)의 multipart 본문을 읽을 수 없는 경우(경계 오류, 파트 수·파트 머리말·텍스트 파트 합계 상한 초과, 파일 이름의 제어 문자)도 같다([ADR music_upload/04](../adr/music_upload/04_music_upload_write_path.md) §7.4) |
| 400 | `INVALID_{대상}` | 경로 값의 형식 오류 (예: `INVALID_ARTIST_ID`) |
| 401 | `AUTHENTICATION_REQUIRED` | 토큰 없음, 만료, 서명 오류, 탈퇴했거나 없는 계정의 토큰(공개 경로 제외, [ADR authentication/02](../adr/authentication/02_account_withdrawal.md) D3. 계정 조회가 DB 오류로 실패하면 `401`이 아니라 `500`이고, DB 연결 대기 실패면 `503 SERVER_BUSY`다). 인증 전에 주소·메서드·헤더·쿼리 형식 오류로 거절된 요청은 토큰과 상관없이 `401`이 아니라 실제 상태다(위 서블릿 오류 처리 예외, NSU-217). Tomcat이 앱에 넘기기 전에 거절하는 요청(예: 인코딩하지 않은 `\|`가 든 쿼리)은 Tomcat의 `400`이고 `X-Request-Id`도 없다(§11) |
| 401 | `REFRESH_TOKEN_INVALID` | 재발급에 쓴 Refresh Token이 없거나, 만료·사용·로그아웃됐거나, 사용자가 `ACTIVE`가 아님. 다시 로그인한다([07 §4](./07_auth_tokens.md#4-재발급)) |
| 403 | `ACCESS_DENIED` | 인증은 됐지만 호출 주체에게 허용되지 않은 요청 |
| 403 | `DEMO_WRITE_NOT_ALLOWED` | 시연 서버(`DEMO`)에서 허용 목록 밖 계정이 상태를 바꾸는 요청(`POST`·`PUT`·`PATCH`·`DELETE`)을 보냄. 인증(`401`) 바로 다음, 역할·본문 검사를 포함한 다른 모든 판정보다 먼저 검사한다. 요청 본문 크기 초과(`413`)와 파일 업로드 API 밖의 `multipart/*` 요청(`415`)은 예외다. 어느 `413`·`415`가 이 검사보다 먼저인지는 §12와 04 §2.2가 정한다. 가입·로그인·로그아웃·토큰 재발급·실명 본인확인·검색창 즉시 추천·회원 탈퇴(탈퇴 인증번호 발송 포함)는 제외한다([identity_verification/00](../adr/identity_verification/00_mvp_sandbox_identity_verification.md)) |
| 404 | `{대상}_NOT_FOUND` | 대상이 없거나 호출 주체에게 존재를 드러내지 않는 대상 |
| 413 | `REQUEST_BODY_TOO_LARGE` | 요청 본문이 상한(64KiB)을 넘음. 앱은 본문을 끝까지 읽지 않고 거절한다. 판정 순서와 프록시가 거절한 `413`은 §12에 있다 |
| 422 | `IDEMPOTENCY_KEY_REUSED` | 같은 `Idempotency-Key`로 먼저 처리한 요청과 다른 본문을 보냄 |
| 429 | `TOO_MANY_REQUESTS` | 요청 제한을 넘음. `Retry-After` 헤더에 다시 시도할 수 있을 때까지 남은 초를 준다. 이미 있는 기능별 code(예: `VERIFICATION_REQUEST_LIMIT_EXCEEDED`)는 그대로 쓴다 |
| 500 | `INTERNAL_SERVER_ERROR` | 서버 오류. 예외 메시지·스택 트레이스 등 내부 정보를 담지 않는다 |
| 503 | 기능별 `code` | 그 기능의 저장소나 처리 자원을 쓸 수 없음. `code`와 `Retry-After` 여부는 기능 계약에 있다(예: [16](./16_profile_image.md) §4의 `PROFILE_IMAGE_UNAVAILABLE`·`PROFILE_IMAGE_BUSY`) |
| 503 | `RATE_LIMIT_UNAVAILABLE` | 요청 제한 카운터(Redis)를 쓸 수 없어 요청을 막음(fail-closed). `Retry-After`는 붙이지 않는다. 어느 경로가 막는지는 [signup-terms-and-send-limits §1.6](./signup-terms-and-send-limits.md#16-redis를-쓸-수-없을-때)에 있다 |
| 503 | `SERVER_BUSY` | DB 연결을 서버 전체의 연결 대기 상한(약 1초) 안에 빌리지 못함. 경로·단계와 상관없이(보안 필터의 탈퇴 확인 계정 조회 포함) 이 code이고 `Retry-After: 1`을 붙인다. 실패 전에 이미 반영된 것이 있는 경로(추천 결과 저장, Refresh Token 재발급 등)는 다시 보냈을 때의 응답을 그 계약에 적는다. 기능별 `503`은 자기 원인(잠금·처리 자리 대기 등)에만 쓴다. 문장·응답 대기 상한 초과는 이 code가 아니다. 자기 code가 없는 경로는 `500`이고, 이미 자기 code로 바꾸는 경로(행사 등록, 본인확인 확정)는 그 code다. 브라우저를 옮기는 OAuth 콜백은 이 규칙 밖이다([ADR db_timeouts/03](../adr/db_timeouts/03_connection_wait_response.md)) |

- `503 SERVER_BUSY`는 아무것도 반영되지 않았다는 뜻이 아니다. 저장을 커밋한 뒤 응답을 만들다 실패할 수 있다. `Retry-After`는 다시 보낼 수 있는 때이지, 같은 요청을 반복해도 안전하다는 보장이 아니다. 같은 요청을 다시 보내도 되는지는 그 API의 규칙을 따른다. 멱등 키를 받는 요청은 같은 키로 다시 보낸다. 일회용 값(OAuth 결과 코드, Refresh Token 등)을 쓰는 요청은 그 계약이 적은 대로 다시 보내고, 이미 쓰였다는 응답(`400`·`401`)이면 처음부터 시작한다. 전체를 바꾸는 요청(`PUT`)은 지금 상태를 다시 읽은 뒤 보낸다. 다른 탭이 그사이 바꾼 값을 이전 요청으로 덮어쓰지 않기 위해서다.
- 멱등 키(`Idempotency-Key` 헤더)는 [03 행사 등록 §5.3.1](./03_events.md#531-멱등-키)에서 처음 정했다(2026-10-18). 값은 따옴표 없는 소문자 하이픈 표기 UUID이고, 키는 호출자마다 따로다. 다른 생성 API가 멱등 키를 받게 되면 같은 헤더·값 형식과 `400 VALIDATION_ERROR`·`422 IDEMPOTENCY_KEY_REUSED` 규칙을 따른다.
- 로그인한 사용자가 상태를 바꾸는 요청(`POST`·`PUT`·`PATCH`·`DELETE`)은 계정마다 요청 한도를 받는다([ADR user_request_limit/00](../adr/user_request_limit/00_per_account_request_limits.md), 2026-11-28). 요청마다 외부 비용이 드는 조회(외부 계정 작업물 후보)도 받는다. 한도를 넘으면 `429 TOO_MANY_REQUESTS`이고, `Retry-After`는 1건을 다시 보낼 수 있을 때까지 남은 초다.
  - 세는 시점은 모든 API에서 같다. 토큰 `401`, 시연 서버 `403`, 역할 `403`, JSON 문법·타입 `400`(`ProblemDetail`) 다음이고, 경로·헤더·본문 검증 `400`과 업무 판정(`404`·`403`·`409`·`422`·`503`) 전이다.
  - 앞의 거절은 세지 않고, 뒤의 거절은 1회로 센다. `429`로 거절된 요청은 세지 않는다.
  - JSON 문법·타입 오류는 Spring MVC가 본문을 메서드 인자로 바꾸지 못한 `ProblemDetail` `400`이다. JSON 문법 오류, 필드 타입으로 바꿀 수 없는 값, 빈 본문이 들어간다. 지원하지 않는 `Content-Type`의 `415`도 같은 단계라 세지 않는다.
  - 서버가 읽지 못하는 헤더도 같은 단계라 세지 않는다. 허용하지 않는 문자가 든 헤더를 MVC가 메서드 인자로 읽는 순간 보안 방화벽이 거절하고, 응답은 `400 VALIDATION_ERROR`다(첫 사례: [14 §7.1](./14_board_posts.md#71-검사-순서)의 `Idempotency-Key`).
  - 역할 `403`과 JSON 문법·타입 `400`의 순서는 역할 검사 방식에 따라 다르다. URL 규칙·모듈 인터셉터는 JSON보다 먼저이고, `@PreAuthorize`는 JSON 다음이다.
  - 한도와 API별 검사 순서는 각 계약 문서에 있다. Redis를 쓸 수 없을 때 한도마다 서버 메모리로 세거나 `503 RATE_LIMIT_UNAVAILABLE`로 막는다([signup-terms-and-send-limits §1.6](./signup-terms-and-send-limits.md#16-redis를-쓸-수-없을-때)).
- 무대 도면([20](./20_event_stage_plan.md) §6)의 기능별 `code`: `UNSUPPORTED_STAGE_PLAN_FORMAT`·`STAGE_PLAN_DIMENSIONS_OUT_OF_RANGE`(`400`), `STAGE_PLAN_UNAVAILABLE`·`STAGE_PLAN_BUSY`(`503`, `Retry-After` 없음). multipart 본문을 읽을 수 없으면 04·16과 같이 `400 VALIDATION_ERROR`다.

구현 메모:

- 응답은 `global/exception`의 `ErrorCode`·`ErrorResponse`·`GlobalExceptionHandler`가 만든다(ADR-007). 새 `code`는 `ErrorCode`에 추가한다.
- 경로 값 형식 오류를 `INVALID_{대상}`으로 내려면, 컨트롤러가 값을 문자열로 받아 직접 검사하고 `BusinessException`을 던진다. 경로 변수를 `UUID` 타입으로 받으면 변환 실패가 Spring MVC 표준 400(`ProblemDetail`)이 된다.
- 계정별 요청 한도는 컨트롤러 메서드에 `@UserRequestLimit(RequestBudget.X)`를 달아 건다. 익명으로 부를 수 없는 쓰기 매핑에 빠지면 `UserRequestLimitCoverageIntegrationTest`가 실패한다. 역할 검사는 URL 규칙·`@PreAuthorize`·모듈 인터셉터에 둔다. 서비스 코드에서 역할을 검사하면 그 거절도 한도를 쓴다.
- `401`·`403`은 Spring Security 필터 체인에서 만들어지므로 `JsonAuthenticationEntryPoint`·`JsonAccessDeniedHandler`가 같은 형식을 낸다.
- 사용자 보안 체인은 서블릿 오류 처리(`ERROR` 디스패치)에 인증을 요구하지 않는다. 클라이언트가 `/error`를 직접 부르는 요청은 그대로 인증을 요구한다([ADR authentication/03](../adr/authentication/03_error_dispatch_real_status.md)).
- 공개 경로(로그인, 토큰 재발급·로그아웃, 가입, OAuth, 외부 계정 연결의 Google 콜백 `GET /api/v1/external-accounts/oauth/callback/youtube`, API 문서)를 뺀 경로에서 토큰 없는 요청은 HTTP 메서드와 관계없이 `401`이다. 인증 전에 주소·메서드·헤더 형식 오류로 거절된 요청은 예외다(위 §8 서블릿 오류 처리 예외. 예: `;` 경로 `400`, `TRACE` `405`). 서버는 Bearer 토큰으로만 인증하므로 CSRF 보호를 쓰지 않는다([ADR authentication/00](../adr/authentication/00_csrf_protection_for_bearer_api.md)).

## 9. 아직 정하지 않은 규칙

아래 규칙은 처음 필요한 API를 설계할 때 정하고 해당 절에 추가한다. 그 전까지 다른 API는 이 항목을 임의로 정하지 않는다.

지금 남은 항목은 없다. cursor 방식 페이지네이션은 §5.1에 정했다(NSU-128).

## 10. API 문서화와 프론트 전달

구현된 API는 springdoc-openapi가 코드에서 만든 Scalar 화면으로 프론트에 전달한다(2026-10-20, NSU-102). 결정 근거는 [ADR api_documentation/00](../adr/api_documentation/00_scalar_api_reference.md)에 있다.

| 문서 | 역할 |
|---|---|
| `docs/api/*.md` | 구현 전에 쓰는 설계 계약. 불변식, null 조건, 결정 근거, 에러 표를 담는다 |
| Scalar(`/scalar`) | 구현된 API의 실제 요청·응답 모양과 직접 호출해 보는 화면 |

- Scalar에 보이는 내용이 md와 다르면 계약 위반이다. 구현을 고치거나, 계약을 바꾸는 PR에서 md와 코드를 함께 고친다.
- 화면은 `/scalar`, OpenAPI JSON은 `/v3/api-docs`다. 로컬 기본 설정에서는 하위 경로(`/scalar/**`, `/v3/api-docs/**`)까지 로그인 없이 열린다. 링크는 `http://localhost:8080/scalar`다. 시연 배포 서버는 `SPRINGDOC_API_DOCS_ENABLED=false`로 문서를 끈다([ADR api_documentation/01](../adr/api_documentation/01_disable_api_docs_on_deploy.md)).

### 10.1 컨트롤러에 다는 것

API를 새로 만들거나 바꿀 때 아래를 지킨다.

| 항목 | 규칙 |
|---|---|
| 인증 표시 | bearer JWT가 전역으로 걸려 있다. `SecurityConfig`에서 `permitAll`인 API의 컨트롤러에만 빈 `@SecurityRequirements`를 단다 |
| 태그 | 컨트롤러마다 한글 `@Tag(name = "...")`를 단다. 같은 기능의 컨트롤러는 같은 이름을 쓴다 |
| 에러 응답 | md 에러 표의 상태마다 `@ApiResponse`를 단다. 설명에는 그 상태로 오는 `code`를 쉼표로 나열하고, `content`에 `ErrorResponse` 스키마를 반드시 적는다. `content`를 빠뜨리면 springdoc가 메서드 반환 타입(예: `EventResponse`)을 에러 본문으로 적는다. §8의 추가 필드를 담는 오류는 `ErrorResponse` 대신 그 필드를 포함한 스키마를 `content`에 적는다(예: [14 §7.2](./14_board_posts.md#72-오류-표) `422 IDEMPOTENCY_KEY_REUSED`의 `BoardPostKeyReusedResponse`) |
| `401` | 인증이 필요한 컨트롤러에 클래스 단위로 한 번 단다 |
| `429`와 요청 한도의 `503` | 손으로 달지 않는다. `@UserRequestLimit`을 읽어 문서가 `429`(`Retry-After` 헤더 포함)와, Redis 장애 때 막는 한도의 `503 RATE_LIMIT_UNAVAILABLE`을 만든다([ADR user_request_limit/00](../adr/user_request_limit/00_per_account_request_limits.md) 10번) |
| `500` | 달지 않는다. 문서 첫 화면 설명에 "모든 API는 `500 INTERNAL_SERVER_ERROR`가 날 수 있다"고 적혀 있다 |
| `503 SERVER_BUSY` | 달지 않는다. `500`과 같이 문서 첫 화면 설명에 적는다 |
| Spring 표준 `400` | 잘못된 JSON처럼 `ProblemDetail`로 끝나는 경우(§8)는 `400` 설명에 한 줄로 적는다 |
| 성공 응답 | 에러 `@ApiResponse`(클래스 단위 `401` 포함)가 걸린 메서드는 성공 상태도 `@ApiResponse`로 적는다. springdoc는 명시한 응답이 있으면 `@ResponseStatus`가 없는 메서드의 `200`을 만들지 않는다. 성공 `@ApiResponse`에는 `content`를 적지 않는다. 그러면 반환 타입에서 스키마를 만든다 |
| 입력 보정 | 코드가 계약과 다르게 받는 입력은 문서 어노테이션으로 필수 여부, 정수 타입, 허용 값을 보정한다. 코드의 선언은 그대로 둔다. 예: `required = false`로 받는 필수 헤더에 `@Parameter(required = true)`, 직접 검사하는 필수 필드에 `@Schema(requiredMode = REQUIRED)`, `BigDecimal`로 받는 정수에 `@Schema(types = "integer")`, 문자열로 받는 코드값에 `@Schema(implementation = 도메인Enum.class)`(배열 원소는 `@ArraySchema(schema = @Schema(...))`, 쿼리는 `@Parameter(schema = @Schema(...))`). 문서는 OpenAPI 3.1이라 `type`이 아니라 `types`를 쓴다. `type`을 쓰면 문자열로 나온다. 허용 값은 enum을 가리키고 문자열로 다시 나열하지 않는다. Bean Validation으로 검사하는 입력은 자동으로 나오므로 보정하지 않는다 |
| 설명 | `@Operation` 요약과 DTO 필드의 `@Schema` 설명(description)은 달지 않는다. 설명은 md에 둔다. 입력 보정용 `@Schema` 제약은 단다 |

```java
@ApiResponse(
    responseCode = "409",
    description = "EVENT_ALREADY_STARTED, EVENT_CANCELLED",
    content = @Content(schema = @Schema(implementation = ErrorResponse.class))
)
```

지금 쓰는 태그 이름: 로그인, OAuth, 아티스트 가입, EVENT_PARTNER 가입, 행사, 지역, EVENT_PARTNER 프로필, Trust Profile, 외부 계정, 실명 본인확인, 아티스트 프로필, 공연 가능 일정, 댓글, 곡, AI 추천 설정, 게시판, 관심 아티스트, 회원 탈퇴, 행사 무대 도면, 증빙 확인 희망 항목, 섭외, 공연 영상 링크

- 계약을 바꾸는 PR은 md 에러 표와 `@ApiResponse`를 함께 고친다. 둘이 같은지 검사하는 테스트는 일부 API에만 있다(`OpenApiDocsIntegrationTest`의 `documentsErrorResponsesFromContract`, `documentsTokenResponsesFromContract`). 나머지는 PR 리뷰에서 확인한다.
- 2026-10-20 기준 identity API(가입·로그인·OAuth)는 `@ApiResponse`가 없다. 병합 뒤 identity 담당자에게 handoff로 넘긴다. 나중에 만든 토큰 재발급·로그아웃(NSU-74)에는 달았다.

### 10.2 프론트 공지

API를 구현하거나 바꾼 PR이 병합되면 Slack `#dev`에서 프론트 담당을 멘션해 알린다. 공지에는 아래 두 가지를 넣는다.

- Scalar 링크와 볼 곳(태그·API 이름)
- "바뀐 이유"가 적힌 `docs/api` 절의 링크

## 11. 요청 ID (`X-Request-Id`)

서버는 요청마다 요청 ID를 만들어 응답의 `X-Request-Id` 헤더로 돌려준다. 결정 근거는 [ADR logging/00](../adr/logging/00_structured_logs_and_request_id.md)에 있다(NSU-146).

- Spring 서버가 처리한 응답에는 성공, 오류(`{code, message}`, Spring 표준 `ProblemDetail`, Spring Boot 기본 오류 본문), 리다이렉트(`302`)를 가리지 않고 있다.
- 서버에 닿기 전에 끝난 응답에는 없다. 예: Tomcat이 앱에 넘기기 전에 거절한 요청, 서버가 꺼져 nginx가 직접 만든 `502`. 클라이언트는 헤더가 없을 수 있다고 보고 처리한다.
- 값은 요청마다 다른 문자열이다. 지금은 UUID(§6의 소문자 하이픈 표기)지만 클라이언트는 형식에 기대지 않고 그대로 다룬다.
- 요청에 `X-Request-Id`나 `traceparent` 헤더를 보내도 서버는 쓰지 않고 새로 만든다.
- 에러 본문(§8)에는 넣지 않는다. 본문은 `{code, message}` 그대로다.
- 같은 값이 서버 로그의 `requestId` 필드에 남는다. 문의를 받으면 이 값으로 그 요청의 로그를 찾는다.
- 화면에 "문의 코드"로 보여 줄지와 사용자가 알릴 곳은 정하지 않았다. 문의 창구를 설계할 때 정한다. 예외: 로그인(OAuth) 결과 화면은 문의 코드를 보여 준다(2026-11-18 사람 결정, 아래 OAuth 항목).
- 화면과 API가 같은 출처라(로컬 Vite 프록시, 배포 nginx) `fetch` 응답에서 `response.headers.get('X-Request-Id')`로 읽을 수 있다. 다른 출처에서 부르게 되면 `Access-Control-Expose-Headers: X-Request-Id`를 함께 설정한다.
- 브라우저가 페이지 이동으로 받은 응답(OAuth `302` 등)의 헤더는 화면 코드가 읽을 수 없다. 개발자도구에서만 보인다. 그래서 OAuth 결과 화면으로 보내는 리다이렉트는 같은 값을 `requestId` 쿼리로도 싣는다([artist-oauth-signup.md](./artist-oauth-signup.md) "결과 화면 주소의 요청 ID", NSU-160).
- 서버가 AI 서버를 부를 때도 같은 값을 `X-Request-Id`로 보낸다(Linear 서버 협의 017). AI client를 만드는 NSU-63부터 적용한다.

## 12. 요청 본문 크기

모든 API는 요청 본문을 64KiB(65,536바이트)까지 받는다. 넘으면 `413 REQUEST_BODY_TOO_LARGE`(`{code, message}`, §8)다. 결정 근거는 [ADR request_body_limit/00](../adr/request_body_limit/00_request_body_size_limit.md)에 있다(NSU-174).

- 본문 형식(JSON, 폼)과 HTTP 메서드를 가리지 않는다. 정확히 65,536바이트는 받는다. `413`은 요청의 `Accept`와 상관없이 `Content-Type: application/json`이다.
- `Content-Length`가 상한보다 크면 서버는 본문을 읽지 않고 거절한다. 앱에 닿은 요청에서는 인증(`401`)을 포함한 다른 모든 판정보다 먼저다. Tomcat이 앱에 넘기기 전에 거절하는 요청(§8의 `401` 행)은 그 거절이 먼저다.
  - 이 절의 `Content-Length`와 chunked는 앱이 받은 요청의 형식이다. 배포 nginx 권장 구성(`proxy_request_buffering on`)은 본문을 다 받은 뒤 `Content-Length`를 붙여 넘긴다. 그래서 그런 nginx를 거친 요청은 chunked로 보내도 `Content-Length` 규칙을 따른다. 예: chunked 65,537바이트를 실은 `DELETE`는 인증 전에 `413`이고 처리되지 않는다.
- `Content-Length` 없이 나눠 보낸 본문(chunked)은 서버가 읽다가 상한을 넘을 때 거절한다. 잘못된 JSON의 `400`과 같은 단계다. 그래서 본문을 읽기 전의 검사가 먼저다.
  - 인증(`401`), 시연 서버 쓰기 차단(`403 DEMO_WRITE_NOT_ALLOWED`), URL 규칙과 모듈 인터셉터의 역할 검사(`403`).
  - 외부 계정 API(06 §2)의 요청 한도도 계정별 요청 한도(NSU-100)로 옮겨 가 본문을 읽은 뒤에 센다. 그래서 chunked `413`은 어느 API에서도 한도를 쓰지 않는다.
  - `PUT`·`PATCH`·`DELETE`의 폼 본문도 위 순서를 따른다. 이 형식의 본문을 받는 API가 없어 서버는 이 본문을 인증 전에 읽지 않고, 상한까지 읽지도 않는다. 그래서 앱에 chunked로 도착해 상한을 넘어도 `413`이 아니라 그 API의 응답(토큰이 없으면 `401`, 본문을 받는 API면 `415`, 본문을 받지 않는 API면 본문을 무시하고 처리한 결과)이 나간다([ADR request_body_limit/01](../adr/request_body_limit/01_disable_form_content_filter.md)).
- 본문을 받지 않는 API(예: `@RequestBody`가 없는 `DELETE`)도 `Content-Length`가 상한보다 크면 위 규칙대로 `413`이다. 그 API의 응답이 그대로 나가는 경우는 길이를 미리 알 수 없고(chunked) 앱이 본문을 읽지 않는 요청뿐이다. 이때 남은 본문은 서버가 응답 뒤 읽어 버리고 메모리에 쌓지 않는다.
- 두 경우 모두 `413`은 본문을 요청 값으로 바꾸기 전에 난다. `@PreAuthorize` 역할 검사, 요청 값 검증, 업무 판정과 그 뒤에 세는 요청 한도에 닿지 않는다.
- API 문서의 검사 순서에는 `413`을 따로 적지 않는다. `413`의 자리는 이 절이 정한다.
- `413`을 받은 요청은 처리되지 않았다. 멱등 키(03 §5.3.1)도 기록되지 않는다. 같은 본문으로 다시 보내도 결과가 같으므로 자동으로 다시 보내지 않는다.
- 앞단 프록시(nginx)가 더 큰 본문(권장값 1MiB 초과, 곡 업로드 두 경로는 37MiB 초과, 프로필 이미지 경로는 11MiB 초과)을 먼저 거절하면, 응답은 `413`이지만 본문이 `{code, message}`가 아니고 `X-Request-Id`도 없다(§11). 클라이언트는 `413`을 상태 코드로 분기한다.
- 파일 업로드 API(04 §1의 두 경로와 [16](./16_profile_image.md)의 `PUT /api/v1/me/profile-image`)의 multipart 요청에는 64KiB 상한과 위 판정 순서가 걸리지 않는다. 상한(파일 10MiB, 요청 36MiB)과 `413`의 형식·자리는 04 §2.2와 16 §2.2를 따른다.
- 파일 업로드 API(위 세 업로드 매핑) 밖의 요청이 `Content-Type: multipart/*`이면(같은 주소의 `DELETE` 포함), 서버는 본문을 읽지 않고 `415`(Spring 표준 `ProblemDetail`)로 거절한다. 메서드(`GET` 포함)와 상관없고, 인증(`401`)을 포함한 다른 판정보다 먼저다. 다만 `Content-Length`가 64KiB를 넘으면 위 `413`이 먼저다. 그 경로가 multipart를 받지 않기 때문이다([ADR music_upload/04](../adr/music_upload/04_music_upload_write_path.md) §7.2, NSU-89).
- 무대 도면 `PUT /api/v1/events/{eventId}/stage-plan`([20](./20_event_stage_plan.md))도 파일 업로드 API다(네 번째 업로드 매핑). 위의 64KiB 예외와 `415` 예외는 이 매핑에도 같고, 상한(파일 10MiB, 요청 36MiB)과 `413`의 자리는 20 §2.2를 따른다. 앞단 nginx 권장값은 이 경로도 11MiB 초과 거절이다. 같은 주소의 `GET`·`DELETE`에 multipart 본문을 보내면 위 규칙대로 `415`다.
- 64KiB보다 큰 본문이 필요한 API를 만들면 그 API 계약과 위 ADR에 예외를 적는다.

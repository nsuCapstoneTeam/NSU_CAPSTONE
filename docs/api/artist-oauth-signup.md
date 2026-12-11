# ARTIST OAuth 최종 가입 API

- 작업: Linear **NSU-83**, GitHub **#100** (두 번호는 별개)
- 기준: SSOT AUTH-006, AUTH-008, AUTH-157~160
- Provider 인증/callback과 기존 계정 로그인은 NSU-75의 구현을 사용한다.

이 문서는 API 계약과 Backend 내부 처리 방식을 설명한다. 2026-11-11 보완한 가입 인증 재발송·Redis 확인 장애 계약은 PR #219의 `b817690`에 구현·로컬 자동 검증 반영했으며 통합 배포 전이다. SSOT `AUTH-006`·`SEC-118` v1.21 초안(팀 확인 전)에 연결되며 기존 요구의 승인 상태를 변경하지 않는다.
제품 요구사항의 기준 원문은 Linear SSOT이며, Spring Boot–AI 서버 간 공통협의 문서가 아니다.

## API 계약

기존 `POST /api/v1/auth/oauth/result`의 `SIGNUP_REQUIRED` 응답에서 받은
`oauthSignupSessionId`를 사용한다. 결과 코드는 일회용이며 최종 가입에 재사용하지 않는다.

### OAuth 브라우저 결합

OAuth 콜백과 결과 교환은 OAuth를 시작한 브라우저에서만 성공한다([ADR authentication/01](../adr/authentication/01_oauth_browser_binding.md), NSU-142). 다른 사람이 시작한 흐름을 이어받는 login CSRF와 가입 탈취를 막기 위해서다.

| 단계 | 동작 |
|---|---|
| `GET /api/v1/auth/oauth/authorization/{provider}` | Provider로 `302`. 응답에 결합 쿠키 `__Host-NSU_OAUTH_BINDING`(`HttpOnly; Secure; SameSite=Lax; Path=/`, `Domain` 없음, 7분)을 내린다. 쿠키를 쓰는 응답은 이것뿐이다 |
| `GET /api/v1/auth/oauth/callback/{registrationId}` | 쿠키 nonce가 그 흐름의 것과 맞을 때만 처리한다. 맞으면 결과 코드(성공, 또는 결합 확인 뒤의 오류)를 그 흐름에 묶어 `?code=`로 프런트에 보낸다. 맞지 않거나 쿠키가 없거나 인가 요청이 없으면, 인가 요청을 소비하지 않고 결과 코드 없이 `?error=OAUTH_AUTHENTICATION_FAILED`로 보낸다. 어느 경우든 `requestId`를 함께 싣는다(아래 "결과 화면 주소의 요청 ID") |
| `POST /api/v1/auth/oauth/result` | 결과 코드를 읽어 쿠키 nonce가 맞는지 확인하고, 결과 종류별 조회(`LOGIN`은 계정, `SIGNUP_REQUIRED`는 가입 세션)를 마친 뒤 꺼낸다(일회용). 쿠키 nonce가 맞을 때만 응답한다. 요청 본문의 `code`가 없거나 공백이면 `400 VALIDATION_ERROR`다. 보낸 코드에 맞는 저장 결과가 없으면(만료·이미 사용 포함) `400 OAUTH_RESULT_INVALID`다. 쿠키 nonce가 맞지 않거나 쿠키가 없을 때도 같은 `400 OAUTH_RESULT_INVALID`다. 콜백 뒤 교환 전에 계정이 없어지거나 활성 상태가 아니게 된 `LOGIN` 결과도 `400 OAUTH_RESULT_INVALID`다(NSU-160). 거절한 결과(쿠키 불일치 포함)는 지운다. 계정·가입 세션 조회가 실패하면 결과가 남아 같은 코드로 다시 교환할 수 있다([ADR db_timeouts/02](../adr/db_timeouts/02_connection_wait_failure_state_cleanup.md)). 쿠키 nonce가 맞는 요청이 조회하는 동안 같은 코드를 쿠키 nonce가 맞지 않는 요청이 보내 결과가 지워지면, 두 요청 모두 `400 OAUTH_RESULT_INVALID`이고 토큰은 발급되지 않는다. 사용자는 OAuth를 처음부터 다시 한다. 콜백에서 저장한 실패 결과는 저장한 오류 코드 그대로 돌려준다. 결합 쿠키를 쓰거나 지우지 않는다(`Set-Cookie` 없음). 쿠키는 7분 뒤 만료된다. 늦게 도착한 응답이 같은 브라우저에서 새로 시작한 흐름의 쿠키를 지우지 못하게 하기 위해서다 |

- 프런트가 할 일은 없다. 프런트와 API가 같은 출처라서 브라우저가 쿠키를 자동으로 보낸다(`fetch` 기본값). `credentials: 'include'`를 쓸 필요가 없다.
- 배포 전제: nginx가 `https://<도메인>/`에서 React를, `/api/`에서 Spring을 제공한다(같은 출처, HTTPS, HTTP→HTTPS 전환과 HSTS). 프록시는 `X-Forwarded-Proto`·`X-Forwarded-Host`를 넘기고 Spring은 `server.forward-headers-strategy=framework`를 쓴다. 이 설정은 신뢰 프록시에서만 요청을 받는 환경에 한정한다. nginx가 외부 `Forwarded`를 제거하고 `X-Forwarded-For`를 `$remote_addr`로 덮어쓰며 host·proto·port를 직접 설정한다. 전달 헤더를 덧붙이는 설정은 사용하지 않는다. 백엔드 포트의 외부 직접 접근을 차단한다. 구체적인 설정·배포 점검은 [backend README](../../backend/README.md#프록시-ip-신뢰-경계)를 따른다. 로컬 개발은 Vite 프록시로 같은 출처를 만들고, HTTP 개발에서만 `auth.oauth.binding-cookie-secure=false`로 개발용 쿠키 이름 `NSU_OAUTH_BINDING_DEV`를 쓴다.
- **결과 화면 주소의 요청 ID**(NSU-160): 서버가 OAuth 결과 화면(`auth.oauth.frontend-redirect-uri`)으로 보내는 모든 리다이렉트에 `requestId` 쿼리를 싣는다. 성공(`?code=`), 결합 미확인(`?error=OAUTH_AUTHENTICATION_FAILED`), 요청 한도(`?error=TOO_MANY_REQUESTS&retryAfter=…`, `?error=RATE_LIMIT_UNAVAILABLE`, 인가 시작과 콜백 모두)가 대상이다.
  - 값은 그 리다이렉트 응답의 `X-Request-Id`와 같고, 서버 로그의 `requestId`로 그 요청의 실패 줄을 찾는다([00_conventions.md §11](./00_conventions.md#11-요청-id-x-request-id)). 브라우저 화면 코드는 `302` 응답의 헤더를 읽을 수 없어서 주소로 넘긴다.
  - 프런트는 로그인 실패를 보여 줄 때만 이 값을 문의 코드로 쓴다. `?code=`는 결과 교환(`POST /api/v1/auth/oauth/result`) 뒤에 실패인지 알 수 있으므로, 교환 응답 본문의 `code`로 어느 ID를 보여 줄지 고른다. HTTP 상태로 먼저 나누지 않는다(`OAUTH_PROVIDER_UNAVAILABLE`도 `503`이다).
    - `OAUTH_AUTHENTICATION_FAILED`, `OAUTH_PROVIDER_UNAVAILABLE`, `EMAIL_ALREADY_EXISTS`: 콜백에서 저장한 실패다. 결과 교환은 이 코드를 직접 만들지 않는다. 주소의 `requestId`를 보여 준다.
    - `code`가 위 셋이 아닌 실패(`OAUTH_RESULT_INVALID`, `VALIDATION_ERROR`, `INTERNAL_SERVER_ERROR` 등): 교환 요청에서 생긴 실패다. `OAUTH_RESULT_INVALID`에는 보낸 코드에 맞는 저장 결과 없음(만료·이미 사용 포함), 결합 불일치, 교환 시점의 계정 없음·비활성이 들어간다. 요청 본문의 `code`가 없거나 공백이면 `VALIDATION_ERROR`다. 교환 응답의 `X-Request-Id`를 보여 준다. 이 값은 교환 요청 자신의 ID라서 주소에 `requestId`가 없어도 보여 준다. 응답이 없거나(네트워크 오류) 응답에 `X-Request-Id`가 없으면 문의 코드를 숨긴다.
  - 주소에 `requestId` 쿼리가 없을 수 있다(서버 요청 처리 밖에서 만든 리다이렉트). 위 규칙에서 보여 줄 값이 주소의 `requestId`인데(`?error=…`, 또는 교환 응답의 `code`가 위 세 코드) 쿼리가 없으면 문의 코드를 숨긴다. 교환 응답의 `X-Request-Id`를 보여 줄 경우에는 이 쿼리와 상관없다. 어느 값이든 형식에 기대지 않는다(§11).
  - 서버는 실패 리다이렉트마다 결과 오류 코드와 경로(결합 미확인·결과 저장·저장소 장애·요청 한도)를 담은 로그 한 줄을 남긴다. 결과 코드·`state`·nonce는 로그에 남기지 않는다([ADR logging/00](../adr/logging/00_structured_logs_and_request_id.md) Decision 7).
- 같은 브라우저에서 OAuth를 두 탭으로 동시에 시작하면 먼저 시작한 쪽은 실패한다. 다시 시작하면 된다.
- 결합 쿠키는 인증 수단이 아니다. API 인증은 계속 `Authorization: Bearer` 헤더만 쓴다.

### 가입 준비

`POST /api/v1/auth/signup/artist/oauth/session`

```json
{"oauthSignupSessionId":"<server-issued opaque ID>","phone":"01012345678","email":"artist@example.com","agreements":[{"id":"service","version":"v1"},{"id":"privacy","version":"v1"},{"id":"demo-notice","version":"v1"},{"id":"overseas-transfer","version":"v1"}]}
```

- ID·phone·agreements는 필수다. 필수 약관이 빠지면 `400 REQUIRED_TERMS_NOT_AGREED`다. `agreements`는 [signup-terms-and-send-limits.md](./signup-terms-and-send-limits.md) §1.1의 약관 ID·버전을 쓴다(위 예시는 `DEMO` 기준). 이 필드는 백엔드에 구현됐으며 프론트 NSU-129와 같은 배포로 반영한다. 약관 PUT은 제거됐다. email은 Provider 이메일이 없거나 미검증이면 필수다.
- 검증된 Provider 이메일은 생략하거나 동일 값만 보낼 수 있다.
- 서버는 ARTIST/OAUTH를 고정한다. Provider 식별정보·role·인증 완료 boolean은 입력으로 사용하지 않는다.
- 최초 생성은 201, 같은 입력의 재요청은 200이다. 응답은 아래 세 필드다.

```json
{"signupSessionId":"<same OAuth session ID>","email":"artist@example.com","emailVerified":true}
```

재요청은 이메일·휴대폰·역할·동의 내용·동의 시각·인증 상태·OTP 실패 횟수·cooldown을 바꾸거나 초기화하지 않는다. 같은 ID·버전 목록은 순서와 관계없이 같은 동의로 취급하고, 다른 유효한 동의 목록이면 `400 VALIDATION_ERROR`다. 누락·모르는 ID·버전 오류는 약관 검증 오류로 거절한다.
미검증 이메일은 준비 단계에서 고정한 주소에 기존 서비스 이메일 인증을 수행한다.
입력 변경 API는 제공하지 않는다.

필수 약관 동의는 이 준비 요청의 `agreements`로 받는다([signup-terms-and-send-limits.md](./signup-terms-and-send-limits.md) §1.1, 2026-11-05, SSOT `AUTH-006` v1.18 초안 ⑤ 팀 확인 전). 휴대폰 인증·성인 확인 및 필요한 이메일 인증은 기존
`/api/v1/auth/signup/artist/session` 아래 API를 그대로 사용한다.
약관은 서버 설정의 ID·버전 목록을 검증하고, 성인 확인은 생년월일로 만 18세 이상을 확인한다.
필수 약관 설정에는 서비스 이용약관(`service`)과 개인정보 수집·이용(`privacy`)의 실제 버전이 모두 포함되어야 한다. 시연 서버는 `demo-notice`·`overseas-transfer`도 포함한다([signup-terms-and-send-limits.md](./signup-terms-and-send-limits.md) §1.1).

### 최종 가입

`POST /api/v1/auth/signup/artist/oauth`

```json
{"oauthSignupSessionId":"<server-issued opaque ID>"}
```

성공은 201과 기존 `ArtistSignupResponse`다.

```json
{"userId":"<server-generated UUIDv7>","email":"artist@example.com","role":"ARTIST","status":"ACTIVE"}
```

토큰은 발급하지 않는다. 가입 후 기존 OAuth 로그인을 시작한다.
일반가입의 password 필수·최소 8자 계약은 유지하며 일반가입 최종 API는 LOCAL 세션만 허용한다.

### 일반가입 비밀번호

`POST /api/v1/auth/signup/artist`와 `POST /api/v1/auth/signup/event-partner`의 `password`는 필수이고 8자 이상, UTF-8 72바이트 이하다. 72바이트는 BCrypt가 해싱에 쓰는 한도다. ASCII는 72자, 완성형 한글만 쓰면 24자까지 받는다.

- 8자는 UTF-16 코드 단위로 센다(`😀` 한 개는 2로 센다).
- 72바이트를 넘으면 해싱 전에 `400 VALIDATION_ERROR`이고, 가입 세션과 계정은 바뀌지 않는다. 같은 세션에서 비밀번호를 고쳐 다시 제출할 수 있다.
- 두 가입 화면은 같은 상한을 안내하고 제출 전에 막는다.
- 로그인 검증은 이번 계약에 포함하지 않는다(NSU-216).
- OpenAPI 스키마에는 바이트 상한 키워드가 없어 Scalar에서는 `password` 설명으로 안내한다.

### 오류 응답

애플리케이션 오류 응답은 [ADR-007](../adr/ADR-007-spring-backend-global-exception-handling.md)의 `{code,message}` 형식이다.
아래 표는 OAuth 최종 가입과 그 준비 API의 오류다. 일반가입 비밀번호 오류는 [일반가입 비밀번호](#일반가입-비밀번호)를 본다.

| 조건 | code | HTTP |
|---|---|---:|
| 세션·연결·역할·가입 방식 불일치/만료 | SIGNUP_SESSION_INVALID | 400 |
| 잘못된 준비 입력(숫자 정규형이 아닌 `phone` 포함) | VALIDATION_ERROR | 400 |
| 준비 요청에 필수 약관이 빠지거나 버전이 다름 | REQUIRED_TERMS_NOT_AGREED | 400 |
| 같은 약관 `id`가 두 번 오거나 모르는 `id` | TERMS_AGREEMENT_INVALID | 400 |
| 필수조건 미완료 | 기존 가입 필수조건 코드 | 400 |
| 준비 요청이 가입 세션 생성 한도를 넘음([signup-terms-and-send-limits.md](./signup-terms-and-send-limits.md) §1.4) | TOO_MANY_REQUESTS(`Retry-After`) | 429 |
| 한도 카운터(Redis)를 쓸 수 없음(같은 문서 §1.6) | RATE_LIMIT_UNAVAILABLE | 503 |
| 이메일 중복 | EMAIL_ALREADY_EXISTS | 409 |
| Provider 식별자 중복 | OAUTH_ACCOUNT_ALREADY_EXISTS | 409 |
| 같은 세션 처리 중 | OAUTH_SIGNUP_IN_PROGRESS | 409 |

이메일 중복은 기존 로그인 사용을 안내하며 자동 병합·연결·신규 User 생성은 하지 않는다.
새 두 API는 정확한 POST 경로만 공개한다. 서버는 CSRF 보호를 쓰지 않는다([ADR authentication/00](../adr/authentication/00_csrf_protection_for_bearer_api.md)).
Profile/Trust, 외부 음악 플랫폼 연결, Refresh Token은 이번 범위에 포함하지 않는다.

### 가입 순서와 재시도

1. 브라우저에서 OAuth 인증을 완료하고 일회용 결과 코드를 `/api/v1/auth/oauth/result`에서 교환한다.
2. `SIGNUP_REQUIRED` 응답의 `oauthSignupSessionId`로 가입 준비 API를 호출한다.
3. 준비 요청에서 필수 약관 동의(`agreements`)를 함께 보낸다. 준비 응답의 `signupSessionId`로 기존 인증·성인 확인 API를 호출한다. 두 세션 ID는 같은 값이다.
4. 필수조건 완료 후 `oauthSignupSessionId`로 최종 가입 API를 호출한다.
5. 가입 후 같은 Provider 계정으로 기존 OAuth 로그인 흐름을 진행하여 토큰을 발급받는다.

메일·휴대폰 인증의 시간·한도·교체·환불·Redis 장애 응답은 [가입 API 계약](./signup-terms-and-send-limits.md) §1.2·§1.6을 따른다. 재발송 요청만으로 기존 코드를 폐기하지 않는다. 같은 정규화 수신처·채널에 결과 미정 코드가 있으면 OAuth 준비·가입 세션을 새로 만들어도 재발송은 `429 VERIFICATION_REQUEST_LIMIT_EXCEEDED`이며 새 코드·차감·제공자 호출이 없다. 결과 정리 또는 원래 코드 만료 등 공통 계약의 해제 조건을 따르며 확인은 원래 발급 세션에서 한다. `Retry-After`는 다른 제한과 함께 가장 늦은 해제 시각까지다. 인증 확인 중 Redis 장애에서는 `503 RATE_LIMIT_UNAVAILABLE`로 막고 인증 완료로 전환하지 않는다.

같은 입력의 준비 재요청은 인증 상태를 초기화하지 않는다. 최종 가입 성공 응답이 유실되면
가입 요청으로 동일 응답을 재현하지 않고 기존 OAuth 로그인으로 복구한다.

## 구현 참고

### 서버 상태와 만료

`auth:oauth:signup:{id}`와 `signup:session:{id}`를 동일 ID/hash tag로 Lua에서 원자적으로 연결한다.
OAuth hash는 Provider 원본과 연결된 역할·이메일·휴대폰을 보관하고,
Signup hash는 `signupMethod=OAUTH`, OAuth 연결 ID와 기존 필수조건 상태를 보관한다.
기존 일반가입의 가입 방식 필드가 없는 Redis 상태는 LOCAL로 읽는다.

조건 세션의 절대 만료시각은 OAuth 세션과 같다. 기본 OAuth 세션 TTL은 30분이다.
준비·인증·최종 claim은 만료시각을 연장하지 않는다. 연결된 세션이 사라져도 재생성하지 않는다.
OTP는 기존 6자리/HMAC, 5분 TTL, 실패 제한 5회 정책을 사용하며
challenge는 조건 세션의 남은 TTL을 넘지 않는다. 발송 Provider는 발송만 담당한다.
60초 cooldown과 발송 한도는 세션이 아니라 받는 곳 단위이고, 세션 TTL과 관계없다([signup-terms-and-send-limits.md](./signup-terms-and-send-limits.md) §1.2).
이 Lua들은 단독 Redis(클러스터 아님)를 전제로 한다. 받는 곳 단위 키는 세션 ID hash tag를 쓰지 않기 때문이다.

최종 검증과 claim 획득은 한 Lua 실행에서 수행한다.
연결·역할·가입 방식·필수조건·양쪽 TTL을 확인하고 확보한 서버 snapshot만 DB 저장에 사용한다.
`auth:oauth:signup:{id}:claim`은 무작위 소유자 토큰을 보관한다.
lease는 `auth.oauth.signup-claim-lease`로 설정하며 기본 30초이고 양쪽 남은 TTL로 제한한다.
공통 Redis 연결·claim 기반은 서버의 expectedRole을 받아 NSU-84에서 재사용할 수 있다.
이번에는 EVENT_PARTNER OAuth API를 제공하지 않는다.

### 저장·경합·실패 복구

별도 Spring Bean의 REQUIRES_NEW 트랜잭션에서 User와 OAuthAccount를 함께 생성한다.
User는 UUIDv7, ARTIST/ACTIVE, password_hash=NULL이다. 기존 schema를 변경하지 않는다.
사전 중복 조회와 함께 `uk_users_email`, `uk_oauth_accounts_provider_user_id`가 경합을 방어한다.
OAuthAccount 삽입 실패는 User 삽입도 롤백한다. 실패한 트랜잭션에서 조회·저장을 계속하지 않는다.
알려진 두 UNIQUE 제약의 SQLSTATE 23505만 중복 오류로 변환한다.

- 확정 rollback 완료 통지를 받으면 해당 소유자의 claim을 해제한다. 가입 인증 상태는 남겨 TTL 내 재시도한다.
- 가입 트랜잭션을 시작하지 못하면(`CannotCreateTransactionException`, 예: DB 연결 대기 초과) 쓴 것이 없으므로 바로 해당 소유자의 claim을 해제하고 원래 오류로 응답한다. 가입 인증 상태는 남아 바로 재시도할 수 있다([ADR db_timeouts/02](../adr/db_timeouts/02_connection_wait_failure_state_cleanup.md)).
- commit 결과 UNKNOWN 또는 완료 통지 없는 그 밖의 예외에서는 즉시 해제하지 않고 유한 lease를 유지한다.
- commit 이후 현재 소유자가 OAuth/Signup 상태, 두 채널 challenge, claim을 원자적으로 삭제한다. 받는 곳 단위 cooldown과 한도 카운터는 지우지 않고 TTL로 사라진다.
- 이전 소유자는 교체된 claim의 상태를 해제·삭제할 수 없다. 반복 정리는 안전하다.
- Redis 정리 실패나 소유권 만료는 DB 성공을 취소하지 않는다. 남은 상태는 기존 TTL로 만료된다.
  정리 실패 로그에는 세션 ID·소유자·이메일·전화번호·Provider ID·원본 예외 메시지를 남기지 않는다.
- lease 만료 이후의 중복 요청이나 다른 세션의 경합은 DB UNIQUE로 방어한다.
- 성공 응답 유실은 기존 OAuth 로그인으로 복구한다. 동일 성공 응답 재현을 위한 DB 완료 기록은 없다.

## 검증

단위 테스트와 PostgreSQL·Redis Testcontainers 통합 테스트를 사용한다.
최종 가입 통합 테스트는 테스트 트랜잭션으로 감싸지 않아 실제 commit·rollback 후 DB 상태를 확인한다.
OAuth Provider는 기존 로컬 fake Provider를 사용하고 SMS·이메일 실제 발송을 호출하지 않는다.

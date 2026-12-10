# ADR: 인증 전에 거절된 요청에 실제 상태 돌려주기 (`/error` 디스패치)

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-07** (NSU-217 설계 세션, 김동엽). 인증·인가 설정을 바꾸므로 위험도는 HIGH다. Linear priority가 Low라 설계 후보 경쟁(architect)은 생략했다(지휘 세션 확인). 여는 방식은 아래 비교표로 정했다
- 요구사항: SSOT(최종 승인 v1.17.1, 현재 리비전 v1.31 초안)에 이 동작을 직접 정한 요구사항은 없다. 관련 요구사항은 `SEC-118`(Access Control, Backend Authorization)과 `SEC-120`(개인정보 최소화)이다. 이 결정은 둘을 그대로 지킨다(Rationale "익명에게 열어도 되는 이유")
- 설계 리뷰: grill 사이클 `20261207T013549Z-b49f4293`
- 관련: [00 공통 규칙 §8·§11](../../api/00_conventions.md), [12 관리자 API §1.4](../../api/12_admin_artist_view.md), [ADR admin_system/00](../admin_system/00_admin_authentication_and_artist_view.md)(관리자 포트 체인의 같은 규칙), [ADR logging/00](../logging/00_structured_logs_and_request_id.md) Decision 6·7, [ADR request_body_limit/00](../request_body_limit/00_request_body_size_limit.md) Decision 3, [ADR request_body_limit/01](../request_body_limit/01_disable_form_content_filter.md), [ADR user_request_limit/00](../user_request_limit/00_per_account_request_limits.md) 테스트 기준 1·3, [ADR authentication/00](00_csrf_protection_for_bearer_api.md)
- 이슈: NSU-217. NSU-189 실측(2026-12-05)에서 유효한 토큰을 보내도 `401`인 것이 드러났다. 이 동작을 다룬다고 적혔던 NSU-147은 `/actuator/health`만 고치고 닫혔다(PR #297)
- 확인한 버전: Spring Boot 4.1.1, Spring Framework 7.0.9, Spring Security 7.1.1, Tomcat 11.0.24. 동작은 실제 Tomcat(`RANDOM_PORT`) 측정, Context7의 Spring Security·Spring Boot 문서, 이 버전 jar의 바이트코드(`javap`)로 확인했다

---

## Decision

1. **사용자 체인은 서블릿 오류 처리(`ERROR` 디스패치)에 인증을 요구하지 않는다.**
   - `SecurityConfig`의 권한 규칙 맨 앞에 "`ERROR` 디스패치면 허용"을 둔다. 관리자 포트 체인의 규칙(`AdminSecurityConfig`, [admin_system/00](../admin_system/00_admin_authentication_and_artist_view.md)의 체인 표)과 효과가 같다. 관리자 체인은 `dispatcherTypeMatchers(DispatcherType.ERROR)`를 쓰지만, 체인을 고르는 `AdminPortRequestMatcher`가 권한 평가기의 가짜 요청(아래)을 먼저 거른다. Spring Security 문서("All Dispatches Are Authorized")도 `ERROR` 디스패치 전체를 허용하는 규칙을 예로 든다.
   - 맨 앞에 두는 이유: 규칙은 위에서부터 처음 맞는 하나가 정한다. 다른 규칙의 경로 판정이 `ERROR` 디스패치에서 어떤 경로를 보는지에 기대지 않게 한다.
   - `ERROR` 디스패치인지는 `HttpServletRequest#getDispatcherType()`으로 판정한다. 이 값은 서블릿 컨테이너가 정하고 클라이언트가 바꿀 수 없다.
   - Spring Security 권한 평가기(`WebInvocationPrivilegeEvaluator`)가 만드는 가짜 요청은 `getDispatcherType()`을 지원하지 않는다(`UnsupportedOperationException`). 이 요청은 `ERROR` 디스패치가 아닌 것으로 보고 나머지 규칙으로 판정한다. 판정할 수 없으면 닫히는 쪽이다. `AdminPortRequestMatcher`가 같은 가짜 요청을 같은 방식으로 다룬다.
   - 코드는 `SecurityConfig`의 기존 방식대로 주석을 단 `RequestMatcher` 상수 하나와 규칙 한 줄이다. `SecurityConfig`는 강석윤 님 파일이라 PR에서 알린다.
2. **고치는 곳은 사용자 체인 하나다.**
   - 관리자 포트 체인은 이미 같은 규칙이 있어 바꾸지 않는다.
   - 공개 포트의 `/api/admin/**` 체인도 바꾸지 않는다. 공개 포트의 관리자 경로에 온 요청도 관리자 경로가 아닌 같은 요청과 같은 실제 상태를 받는다(측정: `;` 경로 `400`, `TRACE` `405`. [12](../../api/12_admin_artist_view.md) §1.4·§6과 맞다).
3. **응답 본문은 Spring Boot 기본 오류 본문이다.**
   - JSON은 `timestamp`, `status`, `error`, `path` 네 키다. `path`는 요청자가 보낸 주소(디코딩하지 않은 값, 쿼리 제외)다. `Accept: text/html`이면 Boot 기본 HTML 화면(whitelabel)이다.
   - 예외 메시지, 스택 트레이스, 바인딩 오류, 예외 클래스는 넣지 않는다. `spring.web.error.include-message`·`include-stacktrace`·`include-binding-errors`가 `never`이고([logging/00](../logging/00_structured_logs_and_request_id.md) Decision 7, `LoggingConfigTest`가 설정 파일 값을 고정), `include-exception`은 Boot 기본값(`false`)이다.
   - 이 네 값은 기동할 때 검사하고, 다른 값이면 기동이 실패한다(Verification 22). 이 결정으로 인증 전에 거절된 익명 요청도 이 본문을 받으므로, 환경 변수 하나로 익명 응답에 스택 트레이스나 예외 메시지가 실리지 않게 한다.
   - 이 본문은 `{code, message}`(00 §8)가 아니다. 상태 코드만 계약이고 본문은 계약이 아니다. 12 §1.4의 "컨테이너가 보안 필터 전에 거절하는 요청"과 같은 원칙이다.
   - 인증 뒤에 서블릿 오류 처리로 넘어간 요청은 지금도 이 본문이다(예: [request_body_limit/01](../request_body_limit/01_disable_form_content_filter.md) Consequences의 잘못된 chunk). 이 결정은 같은 본문을 인증 전에 거절된 요청에도 쓴다.
   - 예외: 오류 응답을 만들다 실패하면(예: 원래 주소를 디코딩할 수 없음) 본문 없이 상태만 돌려준다(Decision 7). 뒤 처리기가 본문을 쓰고 응답을 커밋한 뒤의 실패는 그 본문이 남는다(Decision 7).
4. **바뀌지 않는 응답.**
   - 토큰이 필요한 경로에 토큰 없이 보낸 정상 형식의 요청은 `401 AUTHENTICATION_REQUIRED`(`{code, message}`)다.
   - 없는 경로도 토큰이 없으면 `401`이다. 경로가 있는지 드러내지 않는다.
   - 클라이언트가 `/error`를 직접 부르면 `REQUEST` 디스패치라 토큰 없이는 `401`이다.
   - 잘못된 토큰은 `401`이다. 보안 처리기가 응답을 바로 쓰고 `/error`를 거치지 않는다.
   - 인증 뒤에 실패한 요청은 지금처럼 실제 상태다(예: 컨트롤러의 `sendError(418)`은 `418`).
   - `FORWARD`·`INCLUDE`·`ASYNC` 디스패치는 지금처럼 나머지 규칙을 따른다. 앱은 forward·include를 쓰지 않으므로 열지 않는다.
5. **열어도 되는 전제를 테스트로 고정한다.**
   - Tomcat의 오류 페이지는 `/error` 하나다.
   - `/error`는 Spring Boot `BasicErrorController`가 처리한다. 앱은 `ErrorController`를 만들지 않는다.
   - 둘 중 하나를 바꾸는 변경은 이 테스트를 고쳐야 한다. 그때 새 처리기가 익명에게 무엇을 보이는지 이 ADR로 다시 판단한다.
6. 외부 데이터·서비스를 쓰지 않으므로 `public-api-scout`은 해당 없다.
7. **`ERROR` 디스패치의 최종 상태는 원래 상태다.**
   - 장치: `ERROR` 디스패치에서만 도는 앱 필터 하나를 `RequestIdFilter` 다음, 보안 필터 앞에 둔다. 원래 상태는 `jakarta.servlet.error.status_code`이고, 없으면 `500`이다.
   - 상태 고정: 이 필터는 뒤 체인에 넘기는 응답을 감싼다. 원래 상태와 다른 `setStatus`, 모든 `sendError`와 `sendRedirect`(Servlet 6.1의 네 오버로드)는 원래 상태로 바뀐다. 그런 시도가 있었거나 예외가 빠져나왔고 응답이 아직 커밋되지 않았으면, 본문을 비우고 원래 상태로 끝낸다. 뒤 체인이 본문을 쓰고 응답을 커밋한 뒤면 본문은 비울 수 없고 상태만 원래 값이다(예: `ErrorAttributes`가 실패해 `GlobalExceptionHandler`가 `{code, message}` 본문을 쓴 경우). 뒤 체인이 `reset()`으로 상태를 되돌린 뒤 `flushBuffer()`로 응답을 커밋하면 상태도 지킬 수 없다(커밋 전의 `reset()`은 체인이 끝난 뒤 상태를 비교해 바로잡는다). 앱 코드(`backend/src/main`)에는 `reset()`·`flushBuffer()` 호출이 없다. 두 경우 모두 서버 코드가 고장 나야 생기고 클라이언트 입력으로 일으키는 길은 찾지 못했다. 상태만 계약이므로(Decision 3) 본문을 잡아 두는 래퍼는 두지 않는다. 모든 오류 응답의 쓰기 경로에 버퍼 복사를 더하기 때문이다. 빠져나온 예외는 응답이 아직 커밋되지 않았을 때만 이 필터가 삼키고 ERROR로 한 번 남긴다. 연결 끊김 예외는 ERROR로 남기지 않는다(`RequestIdFilter`와 같은 기준). 응답이 이미 커밋됐으면 상태를 바꿀 수 없으므로 예외를 다시 던진다. 원인을 가리지 않고 "최종 상태 = 원래 상태"를 지키는 장치는 이것 하나다.
   - 알려진 원인의 미리 확인: 원래 요청 주소 전체(`UrlPathHelper.rawPathInstance.getOriginatingRequestUri`)를 Spring MVC가 본문을 쓸 때 쓰는 디코더(`UrlPathHelper.defaultInstance.decodeRequestString`)로 디코딩해 본다. 실패하면 뒤 체인을 부르지 않고 원래 상태만 쓴다(본문 없음). 상태 고정만으로도 상태는 지켜지지만, 그때는 `GlobalExceptionHandler`의 ERROR, `ExceptionHandlerExceptionResolver`의 WARN, 이 필터의 ERROR가 더 남는다(측정). 클라이언트가 마음대로 만들 수 있는 입력이라 미리 막는다.
   - 측정한 원인 두 가지(오류 응답을 만들며 원래 요청 값을 다시 해석하다 실패):
     - 주소 디코딩: Spring MVC 7.0.9는 메시지 변환기로 본문을 쓰기 직전(`AbstractMessageConverterMethodProcessor#addContentDispositionHeader`)에 원래 주소의 마지막 경로 조각을 다시 디코딩한다. `;x=%ZZ`가 있으면 `IllegalArgumentException`이 나고 `GlobalExceptionHandler`도 같은 이유로 실패한다. 필터가 없으면 `TRACE /api/v1/me/events;x=%ZZ`가 `405` 대신 `500`이고, ERROR 두 줄과 WARN 한 줄이 더 남는다.
     - 헤더 재거절: `BasicErrorController`를 고르며 원래 `Accept`를 다시 읽는다. 값에 C1 제어 문자가 있으면 방화벽이 `RequestRejectedException`을 던지고 기본 거절 처리기가 `sendError(400)`을 부른다. 필터가 없으면 `TRACE`+`Accept` C1이 `405` 대신 `400`, 인증 전 필터 예외+`Accept` C1이 `500` 대신 `400`이다. 이 경로는 Spring Security가 DEBUG로만 남기므로 미리 확인하지 않고 상태 고정에 맡긴다.
   - 일반화 기록: 설계 리뷰 1회차(주소 디코딩)와 2회차(헤더 재거절)가 같은 종류의 지적이라, 원인마다 미리 확인을 늘리지 않고 상태 고정으로 일반화했다. Verification 20이 원인과 상관없이 장치를 검증한다.
   - 정상 오류 응답은 그대로다. 원래 상태로 본문을 쓴 경우 필터는 아무것도 바꾸지 않는다(측정: 위 표의 다른 사례는 상태와 본문이 같다).
   - 본문을 비워도 되는 근거는 Decision 3이다(상태만 계약). 이 필터는 본문만 비우고(`resetBuffer`) 헤더는 지우지 않으므로 응답에 `X-Request-Id`가 남는다. 뒤 체인이 `reset()`을 부르면 헤더까지 지워지고 이 필터는 상태만 되돌린다. 운영 코드는 `reset()`을 부르지 않는다(`RequestBodyLimitFilter`도 `resetBuffer`를 쓴다). Verification 20의 `reset()` 주입은 상태만 확인한다.
   - Decision 1과 함께 있어야 한다. 필터만 두고 규칙을 빼면 상태는 원래 값이 되지만, 보안 처리기가 이미 쓴 `{code: AUTHENTICATION_REQUIRED}` 본문이 그 상태와 함께 나간다(측정: `;` 경로가 `400`과 `AUTHENTICATION_REQUIRED` 본문).
   - 새 파일은 `global/web` 아래 필터 하나다. 이 저장소 규칙대로 Lombok 검사 목록(`lombok-style-files.txt`)에 더한다.

## Context

### 증상

- 앱에 닿은 요청이 인증 전에 거절되면, 클라이언트는 실제 상태 대신 `401 AUTHENTICATION_REQUIRED`를 받는다. 유효한 토큰을 보내도 같다.
- 최소 재현: `GET /api/v1/me/events;x=1`. 기대는 `400`이고 실제는 `401`이다. 토큰을 보내도 `401`이다.
- `401`은 토큰 문제를 뜻한다(00 §8). 프론트 행사 화면은 `401 AUTHENTICATION_REQUIRED`에 "로그인 시간이 지났어요. 다시 로그인해 주세요."를 보인다(`frontend/src/features/events/events-api.js`). 요청 형식 문제를 로그인 문제로 안내하게 된다.

### 원인

1. **익명 `ERROR` 디스패치가 인증 규칙에 걸린다.**
   - Tomcat은 `sendError`로 끝났거나 예외가 빠져나온 요청을 오류 페이지 `/error`로 다시 보낸다(`ERROR` 디스패치).
   - Spring Security 7은 모든 디스패치에 권한 규칙을 적용하고, Boot는 보안 필터를 모든 디스패치 유형에 등록한다.
   - 사용자 체인의 마지막 규칙 `anyRequest().authenticated()`가 익명 `ERROR` 디스패치를 거절하고, `JsonAuthenticationEntryPoint`가 `401`을 쓴다.
   - 완료 줄은 `REQUEST` 디스패치가 `400`, `ERROR` 디스패치가 `GET UNMATCHED -> 401`이다.
2. **토큰을 보내도 익명이다.**
   - Bearer 토큰 필터(`BearerTokenAuthenticationFilter`)는 `OncePerRequestFilter`이고 `shouldNotFilterErrorDispatch`를 재정의하지 않는다(Security 7.1.1, `javap`). 그래서 `ERROR` 디스패치에서는 돌지 않는다.
   - 인증 결과는 `REQUEST` 디스패치가 요청 속성에 남긴 것으로만 `ERROR` 디스패치에 이어진다.
   - 인증 전에 거절된 요청은 토큰 필터에 닿지 못했으므로 `ERROR` 디스패치에서 익명이다. 인증 뒤에 실패한 요청은 실제 상태를 받는다(컨트롤러의 `sendError(418)` → `418`).

### 버린 가설

- Boot가 오류 페이지 전용 보안 필터를 둔다: Boot 4.1에는 이런 필터(`ErrorPageSecurityFilter`)가 없다. 권한 규칙 하나를 바꾸자 결과가 뒤집혔다.
- `401`이 `REQUEST` 디스패치에서 난다: 완료 줄에서 `REQUEST` 디스패치는 `400`이고 `ERROR` 디스패치가 `401`이었다.

### 측정: 바뀌는 응답과 그대로인 응답

2026-12-07에 실제 Tomcat(`RANDOM_PORT`)의 사용자 포트로 보냈다. "고친 뒤"는 Decision 1을 적용한 사본이다. "인증 전 필터"는 Spring Security보다 앞 순서에 둔 테스트용 필터다.

| 요청 | 토큰 | 지금 | 고친 뒤 |
|---|---|---|---|
| 경로에 `;`(방화벽 거절), 예: `GET /api/v1/me/events;x=1` | 없음·유효 | `401` | `400` |
| 공개 경로(로그인)에 `;` | 없음 | `401` | `400` |
| 비표준 메서드 `FOO`(방화벽 거절) | 없음·유효 | `401` | `400` |
| `Authorization`의 C1 제어 문자(방화벽 거절) | 헤더 자체 | `401` | `400` |
| `TRACE`(Tomcat 거절) | 없음·유효 | `401` | `405` |
| 인증 전 필터가 읽은 잘못된 퍼센트 인코딩 쿼리(Tomcat `400`) | 없음·유효 | `401` | `400` |
| 인증 전 필터의 예외(`RequestIdFilter`가 `500`으로 바꿈) | 없음·유효 | `401` | `500` |
| 경로 매개변수의 잘못된 퍼센트 인코딩, 예: `GET /api/v1/me/events;x=%ZZ`(Spring 경로 해석 예외) | 없음·유효 | `401` | `500`, 본문 없음(Decision 7) |
| 같은 주소로 `TRACE` | 없음 | `401`(측정하지 않음, 원인 1과 같은 경로) | `405`, 본문 없음(Decision 7. 없으면 `500`) |
| `TRACE`, `Accept`에 C1 제어 문자 | 없음 | `401`(측정하지 않음, 원인 1과 같은 경로) | `405`, 본문 없음(Decision 7. 없으면 `400`) |
| 인증 전 필터의 예외, `Accept`에 C1 제어 문자 | 없음 | `401`(측정하지 않음, 원인 1과 같은 경로) | `500`, 본문 없음(Decision 7. 없으면 `400`) |
| OAuth 로그인 시작 주소의 잘못된 퍼센트 인코딩 쿼리(Spring Security 처리기가 `500`) | 없음 | `401`(측정하지 않음, 원인 1과 같은 경로) | `500` |
| OAuth callback의 잘못된 퍼센트 인코딩 쿼리(Tomcat `400`) | 없음 | `401`(측정하지 않음, 원인 1과 같은 경로) | `400` |
| 공개 포트의 관리자 경로에 `;`·`TRACE` | 없음 | `401` | `400`·`405` |
| 토큰 없이 보호 경로 | 없음 | `401` | `401` |
| 토큰 없이 없는 경로 | 없음 | `401` | `401` |
| 토큰 없이 `GET /error`를 직접 | 없음 | `401` | `401` |
| 토큰 없이 보호 경로의 컨트롤러(`sendError`) | 없음 | `401` | `401` |
| 인증 뒤 컨트롤러의 `sendError(418)` | 유효 | `418` | `418` |
| 토큰을 보내 `GET /error`를 직접 | 유효 | `500`(본문 `status` 999) | 같음(남은 일) |

- 고친 뒤 본문은 Boot 기본 오류 본문이고, 응답에 `X-Request-Id`가 있다. `Accept: text/html`이면 HTML이다. 오류 응답을 만들다 실패한 요청(원래 주소 디코딩 실패, 헤더 재거절)은 본문이 없다(Decision 7).
- OAuth 두 줄은 OAuth를 켠 실제 서버(Google 등록만)에서 쟀다. 로그인 시작 주소는 Spring Security(`OAuth2AuthorizationRequestRedirectFilter`)가 쿼리 해석 예외를 잡아 `sendError(500)`과 ERROR 로그로 끝낸다. 이 결정은 그 상태를 그대로 전한다.
- 예외 메시지에 넣은 표지 문자열은 응답 본문과 로그 어디에도 없었다.
- 기존 실제 서버 테스트 가운데 기대값이 바뀌는 것은 `LogPrivacyTomcatIntegrationTest`의 두 개다(인증 전 필터가 읽은 잘못된 퍼센트 인코딩 쿼리, `Authorization`의 C1 제어 문자. 둘 다 `401` → `400`). 같은 사본에서 실제 서버 테스트 `AdminRealServerIntegrationTest`(21개)·`RequestIdTomcatIntegrationTest`(3개)와 장치 테스트 `UserRequestLimitCoverageIntegrationTest`(14개)·`RoleAuthorizationSecurityTest`(14개, `@WebMvcTest`)는 그대로 통과했다. 나머지 실제 서버 테스트 클래스는 구현의 전체 테스트에서 확인한다.

## Rationale

### 실제 상태를 돌려준다

이 이슈의 첫 결정은 인증 전에 거절된 요청에 실제 상태를 돌려줄지다. 돌려준다.

| 관점 | 실제 상태 (채택) | 지금처럼 `401`, 문서만 고침 |
|---|---|---|
| 정확성 | 상태가 거절 이유와 맞는다 | 형식 오류를 토큰 문제로 알린다. 00 §8의 `401` 정의와 어긋난다 |
| 보안 | 익명이 새로 볼 수 있는 것은 상태 코드와 Boot 기본 본문뿐이다(아래 "익명에게 열어도 되는 이유") | 기준 |
| 성능 | 차이 없음. 두 경우 모두 같은 `ERROR` 디스패치를 한 번 거친다 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음(요청마다 규칙 판정 하나) | 차이 없음 |
| 운영 부담 | `ERROR` 디스패치 완료 줄이 최종 상태와 같아 읽기 쉽다. 문서 네 곳의 예외 문장이 없어진다 | "`401`이지만 원인은 `400`"이라는 해석을 문서와 테스트가 계속 들고 간다 |
| 사용자 경험 | 형식 오류는 입력 오류로, 서버 오류는 서버 오류로 안내된다 | 토큰이 있어도 "다시 로그인" 안내가 나온다 |
| 구현량 | 규칙 한 줄과 테스트 | 문서만 |
| 다른 사람 파일 | `SecurityConfig`(강석윤 님) | 없음 |

### 여는 방식

| 관점 | (b) 디스패치 유형 판정, 가짜 요청은 아님 (채택) | (a) `dispatcherTypeMatchers(ERROR)` 그대로 | (a2) (a)와 커버리지 테스트를 평가기 없이 | (c) `spring.security.filter.dispatcher-types=request,async` | (d) `requestMatchers("/error").permitAll()` | (e) `AuthorizationFilter#setFilterErrorDispatch(false)` | (f) `ERROR` 디스패치이고 경로가 `/error`일 때만 | (g) `ERROR` 디스패치 전용 체인 |
|---|---|---|---|---|---|---|---|---|
| 정확성 | 측정한 모든 사례가 실제 상태다. 평가기 판정이 그대로다 | 상태는 고쳐진다. 평가기가 가짜 요청에서 예외를 던져 커버리지 테스트 14개 중 11개가 실패한다(측정) | 상태는 고쳐진다. 평가기는 이 체인에서 계속 예외를 던진다 | 상태는 고쳐진다(측정) | 경로 판정이 `/error`를 볼 때만 고쳐진다 | (b)와 같다(측정하지 않음) | `ERROR` 디스패치에서 경로 판정이 원래 요청 경로를 쓰는지 측정하지 않았다 | (b)와 같다 |
| 보안 | 컨테이너가 만든 `ERROR` 디스패치만 열린다. `/error`를 직접 부르면 `401`이다 | (b)와 같다 | (b)와 같다 | 세 체인 모두 `ERROR` 디스패치에서 보안 필터 전체가 빠진다(관리자 체인의 `jsonOnlyFilter` 포함). 환경 변수 하나로 동작이 바뀐다 | 익명이 `/error`를 직접 불러 `500` 응답과 완료 줄을 만들 수 있다 | (b)와 같다 | (b)보다 좁다. 다만 오류 페이지가 늘면 그 페이지는 조용히 `401`로 돌아간다 | (b)와 같다 |
| 성능 | 차이 없음(규칙 판정 하나) | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 규칙 목록에서 보인다. 오류 페이지를 늘리면 Decision 5 테스트가 실패해 다시 보게 된다 | (b)와 같다 | (b)와 같다 | 배포 환경 변수까지 봐야 동작을 안다 | 오류 경로가 바뀌면 규칙도 바꿔야 한다 | 규칙 목록 밖(후처리기 `ObjectPostProcessor`)에 숨는다 | 오류 페이지마다 경로를 더해야 한다 | 체인이 하나 늘고, 관리자 포트 체인과 사용자 체인 사이의 순서를 지켜야 한다 |
| 사용자 경험 | 차이 없음(모두 같은 상태와 본문) | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 | 측정하지 않은 사례에서 `401`이 남을 수 있다 | 차이 없음 |
| 구현량 | 상수 하나와 규칙 한 줄 | 규칙 한 줄 | 규칙 한 줄과 커버리지 테스트 재작성 | 설정 한 줄 | 규칙 한 줄 | 후처리기 몇 줄 | (b)에 경로 조건 | 새 체인 bean과 가짜 요청 처리 |
| 다른 사람 파일 | `SecurityConfig` | `SecurityConfig` | `SecurityConfig` | 없음 | `SecurityConfig` | `SecurityConfig` | `SecurityConfig` | 없음(새 파일) |

(b)가 이기는 관점은 정확성, 보안, 운영 부담이다.

- 정확성: 평가기 판정을 바꾸지 않는 안은 (b), (c), (e), (g)다.
- 보안: 그중 (c)는 다른 체인의 보안 필터까지 뺀다.
- 운영 부담: (e)는 효과가 같지만 설정이 숨는다. (g)는 같은 효과에 체인이 하나 는다.
- (f)는 더 좁지만, 오류 페이지가 늘면 그 페이지에서 결함이 조용히 돌아온다. (b)는 같은 위험을 Decision 5 테스트로 드러낸다.
- `SecurityConfig`를 고치지 않는 안((c), (g))은 위 관점에서 진다. 다른 사람 파일 수정은 PR 특이사항으로 알린다.

### 응답 본문

| 관점 | Boot 기본 오류 본문 (채택) | 전용 오류 처리기로 `{code, message}` |
|---|---|---|
| 정확성 | 상태가 맞다. 본문의 `status`·`error`도 같은 값이다 | 상태가 맞다. `405`처럼 공통 `code`가 없는 상태의 `code`를 새로 정해야 한다 |
| 보안 | 메시지·스택을 넣지 않는 설정이 이미 테스트로 고정돼 있다 | 응답을 만드는 앱 코드가 새로 생겨 누출 경로를 다시 검토해야 한다 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 없음. 인증 뒤 오류 처리와 같은 본문이다 | 계약, 오류 처리기, 테스트를 함께 유지한다. 인증 뒤 오류 처리의 본문도 바뀐다 |
| 사용자 경험 | 차이 없음. 프론트는 이 응답에서 상태로만 분기한다 | 차이 없음 |
| 구현량 | 없음 | 오류 처리기, 계약, 테스트 |
| 다른 사람 파일 | 없음 | 없음(새 파일) |

### 오류 응답을 만들다 실패할 때

Decision 1만 적용하면 `ERROR` 디스패치가 오류 응답을 만들며 원래 요청 값을 다시 해석하다 실패할 수 있다(Decision 7의 두 원인). 다루는 방법을 비교했다.

| 관점 | (가) 상태 고정 + 주소 디코딩 미리 확인 (채택) | (가') 원인별 미리 확인만(1회차 설계) | (나) 경계로 문서에만 적기 | (다) 예외만 잡아 원래 상태로 | (라) `REQUEST`에서 이런 요청을 `400`으로 직접 거절 |
|---|---|---|---|---|---|
| 정확성 | 측정한 모든 조합이 원래 상태다(`;x=%ZZ` `500`, `TRACE` `405`, `Accept` C1 `405`·`500`). 원인을 모르는 실패도 상태가 같다 | 확인한 원인만 지킨다. 헤더 재거절은 `400`으로 바뀐다 | `405`·`500`이 `500`·`400`으로 바뀐다 | 예외 경로만 지킨다. `sendError(400)` 경로(헤더 재거절)는 못 막는다 | `REQUEST`를 거치지 않는 `TRACE`는 남아 (가)가 또 필요하다 |
| 보안 | 익명 요청이 만드는 ERROR 로그가 지금과 같다 | (가)와 같다(확인한 원인 안에서) | 요청 하나로 ERROR 세 줄과 WARN 한 줄이 남는다. 지금은 한 줄이다 | `GlobalExceptionHandler`의 ERROR와 WARN이 남는다 | (가)와 같다 |
| 성능 | 오류 응답마다 주소 디코딩 한 번과 감싼 응답 객체 하나(마이크로초 단위). 정상 요청은 이 필터를 지나지 않는다 | (가)와 같다 | 예외 두 번과 스택 기록이 더해진다 | (나)와 같다 | (가)에 `REQUEST` 검사가 더해진다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 필터 하나. 새 원인이 생겨도 상태는 지켜지고, 예외면 이 필터의 ERROR 한 줄로 보인다 | 원인이 나올 때마다 검사를 더한다 | 클라이언트 입력으로 ERROR 경보가 난다 | 예외를 삼켜 다른 실패를 가릴 수 있다 | 이 이슈 밖의 `REQUEST` 동작을 바꾼다 |
| 사용자 경험 | 차이 없음. 정상 화면은 이런 요청을 보내지 않는다 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 필터 하나(응답 감싸기, 디코딩 확인)와 테스트 | 필터 하나와 원인마다 테스트 | 문서만 | 필터 하나와 테스트 | (가)에 더해 거절 필터와 계약 |
| 다른 사람 파일 | 없음(새 파일) | 없음 | 없음 | 없음 | 없음 |

(가)가 이기는 관점은 정확성, 보안, 운영 부담이다. `;x=%ZZ`의 `REQUEST` 디스패치가 `500`인 것은 이 결정 전에도 같고, `400`으로 바꾸는 일은 "남은 일"로 넘긴다.

### 익명에게 열어도 되는 이유

- **`ERROR` 디스패치는 컨테이너만 만든다.** 클라이언트는 디스패치 유형을 정할 수 없다. 클라이언트가 `/error`를 직접 부르면 `REQUEST` 디스패치라 지금처럼 `401`이다(측정).
- **닿는 곳은 `/error` 하나다.** 오류 페이지는 `/error` 하나이고 Boot `BasicErrorController`가 처리한다. Decision 5 테스트가 이 전제를 고정한다.
- **내부 정보가 없다.** 본문은 상태, 상태 이름, 시각, 요청자가 보낸 주소뿐이다. 측정에서 예외 메시지에 넣은 표지 문자열은 응답과 로그 어디에도 없었다. HTML 화면은 요청 값을 싣지 않는다.
- **경로 탐색이 쉬워지지 않는다.** 새로 실제 상태를 받는 거절은 경로가 있는지와 상관없는 형식 검사다(`;`, 메서드, 인코딩, 헤더 문자). 토큰 없는 요청은 없는 경로와 보호 경로 모두 지금처럼 `401`이다.
- **새 부하가 없다.** 같은 요청이 지금도 `ERROR` 디스패치를 거쳐 `401`을 쓴다. 바뀌는 것은 응답을 쓰는 곳(보안 처리기 → `BasicErrorController`)뿐이다.
- **요청 한도와 상관없다.** `/error`는 앱 컨트롤러가 아니라 계정별 요청 한도 대상이 아니다([user_request_limit/00](../user_request_limit/00_per_account_request_limits.md) 테스트 기준 1·3). 익명 요청에는 계정이 없다.
- **업무 API의 인가는 그대로다.** 열리는 것은 오류 응답을 그리는 경로 하나다(`SEC-118` Backend Authorization).
- **새로 수집·저장하는 정보가 없다**(`SEC-120` 개인정보 최소화). 완료 줄은 경로 대신 패턴(`/error`)을 남긴다. 본문의 `path`는 요청자가 보낸 주소를 그 요청자에게 돌려준 값이다.
- **보안 헤더는 이 결정 전과 같다.** 원래 처리(`REQUEST` 디스패치)에서 보안 필터가 헤더를 쓰지 않은 응답(방화벽 거절 등)에는 `X-Content-Type-Options`·`X-Frame-Options`·`Cache-Control`이 지금도 없고 고친 뒤에도 없다. 원래 처리에서 이미 쓴 헤더는 오류 응답에도 남는다. 회귀가 아니다("남은 일").

### 사용자 경험

- 프론트는 `401`에 토큰 갱신이나 자동 로그아웃을 하지 않는다. 그래서 화면 흐름은 갈리지 않고 안내 문구만 맞게 바뀐다.
- `code`가 없는 `400`은 입력 오류 안내다(`frontend/src/features/events/events-api.js`가 `VALIDATION_ERROR`로 다룬다).
- `5xx`는 행사 등록(`events-api.js`의 `create`)만 자동으로 세 번 다시 시도한다. 조회·수정·삭제는 다시 시도하지 않는다. 로그인 화면에서는 네트워크 오류 안내다(`frontend/src/features/auth/api/auth-api.js`). 인증 전 필터의 `500`은 컨트롤러에 닿기 전에 난 오류라, 다시 보내도 같은 처리가 두 번 일어나지 않는다.
- 정상 화면 흐름은 이런 형식 오류를 보내지 않는다. 인증 전 필터의 서버 오류(`500`)만 정상 요청에서도 날 수 있다.
- OAuth callback 주소를 손으로 망가뜨리면, 브라우저에 `401` JSON 대신 Boot HTML 오류 화면(`400`)이 보인다. 로그인 시작 주소를 망가뜨리면 `500` 화면이다(Spring Security가 정한 상태, "남은 일").

## Consequences

- 앱에 닿았지만 인증 전에 거절된 요청은 토큰과 상관없이 실제 상태를 받는다.
- 토큰 없이 공개 경로(로그인, 가입, OAuth, API 문서 등)를 불러 `sendError`나 필터 밖 예외로 끝난 요청도 실제 상태다. 예: `Accept: text/html`로 보낸 잘못된 JSON은 `400`이다([request_body_limit/00](../request_body_limit/00_request_body_size_limit.md) Decision 3).
- 완료 줄: `ERROR` 디스패치 줄이 `GET UNMATCHED -> 401`에서 `GET /error -> <실제 상태>`로 바뀐다(Decision 7 필터가 끝낸 요청은 `GET UNMATCHED -> <실제 상태>`). 측정에서 원래 메서드와 상관없이 `GET`이었다.
- 최종 상태는 `ERROR` 디스패치 줄로 읽는다. `REQUEST` 디스패치 줄이 같은 상태인 것은 방화벽이 `REQUEST` 체인 안에서 거절한 요청과 인증 전 필터의 예외뿐이다. `TRACE`와 Tomcat이 정한 쿼리 오류는 `REQUEST` 줄이 없거나 다른 상태다(측정: `TRACE`·테스트용 필터의 쿼리 오류는 `ERROR` 줄만, OAuth callback은 `REQUEST` 줄 `500`·`ERROR` 줄 `400`).
- `401` 완료 줄은 줄고 `400`·`405`·`500` 줄이 는다. 앱에서 최초 예외가 난 요청의 ERROR 로그는 지금처럼 `RequestIdFilter`가 한 번 남긴다(원래 주소를 디코딩할 수 없는 `GET` 포함, Decision 7). 최초 예외 없이 Tomcat이 거절한 요청은 원래 주소를 디코딩할 수 없어도 ERROR 로그가 없다(`TRACE`의 `405`, Verification 17). OAuth 로그인 시작 주소의 쿼리 오류는 Spring Security가 한 번 남긴다(지금도 같다).
- 실제 Tomcat 테스트 두 개의 기대 상태가 `401`에서 `400`으로 바뀐다(`LogPrivacyTomcatIntegrationTest`).
- `config/web.properties`의 `FormContentFilter` 주석("유효한 토큰을 보내도 /error가 401로 답한다", shortcut 주석의 "위 결함")이 사실과 달라진다. 다시 켜면 이제 `500`과 ERROR 로그다. 구현에서 주석을 고친다.
- 문서: 00 §8(예외 줄, `400`·`401` 행, 구현 메모)·§11, authentication/00 Decision 6, logging/00 Decision 6·AC3·Consequences, request_body_limit/00 Decision 3·4·Rationale·Rejected Alternatives, request_body_limit/01 머리말·Context·비교표에 넣지 않은 안을 이 결정에 맞춘다. 지난 기록은 지우지 않고 NSU-217 뒤의 동작을 덧붙인다.
- 롤백 단위는 Decision 1의 규칙과 Decision 7의 필터 등록 둘이다. 둘을 함께 되돌리면 지금 동작(`401`)으로 돌아온다. 규칙만 되돌리면 `401`로 돌아가지 않고, 원래 상태와 `{code: AUTHENTICATION_REQUIRED}` 본문이 섞여 나간다(측정). 데이터 변경은 없다.
- `SecurityConfig`는 강석윤 님 파일이다. PR "특이사항"에 적는다.
- 새 필터 파일 하나(Decision 7)와 Lombok 검사 목록 한 줄이 는다. 목록은 여러 브랜치가 함께 고치는 파일이라 머지 순서에 따라 충돌을 풀어야 할 수 있다.

## 남은 일

이 결정의 범위 밖이다. 지휘 세션에 따로 알린다.

- 로그인한 사용자가 `/error`를 직접 부르면 `500`이고 본문의 `status`는 `999`다(지금 동작). 오류 정보 없이 `BasicErrorController`를 부른 결과다. 정상 화면은 부르지 않는다.
- 경로 매개변수의 잘못된 퍼센트 인코딩(`;x=%ZZ`)은 Spring의 경로 해석(`ServletRequestPathFilter`)이 예외를 던져 `500`과 ERROR 로그가 된다(이 결정 전에도 `REQUEST` 디스패치는 같았다). 클라이언트 입력 오류라 `400`이 맞다.
- OAuth 로그인 시작 주소의 잘못된 퍼센트 인코딩 쿼리는 Spring Security가 `500`과 ERROR 로그로 끝낸다(이 결정 전에도 같았다). 클라이언트 입력 오류라 `400`이 맞다.
- 원래 처리(`REQUEST` 디스패치)에서 보안 필터가 보안 헤더(`X-Content-Type-Options`, `X-Frame-Options`, `Cache-Control`)를 쓰지 않은 응답은 서블릿 오류 처리 뒤에도 그 헤더가 없다. 방화벽 거절이 그렇다(보안 필터보다 먼저 끝난다). `ERROR` 디스패치에서는 헤더를 붙이는 보안 필터가 돌지 않기 때문이다. 원래 처리에서 보안 필터가 이미 헤더를 쓴 응답(예: 인증 뒤 컨트롤러의 `sendError(418)`)은 Tomcat이 오류 페이지로 넘어갈 때 그 헤더를 유지한다. 이 결정 전에도 같았다.

## Rejected Alternatives

- 지금처럼 `401`을 두고 문서만 고치기: 틀린 신호가 남는다("실제 상태를 돌려준다" 표).
- (a) `dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()` 그대로(NSU-147 2026-11-18 댓글이 제안한 안): 권한 평가기의 가짜 요청에서 예외가 나 커버리지 테스트 11개가 실패한다.
- (a2) (a)에 맞춰 커버리지 테스트를 바꾸기: 평가기는 Spring Security의 공개 API이고, 커버리지 테스트는 그 판정을 쓰는 장치다(user_request_limit/00 테스트 기준 1). 장치를 설정에 맞춰 바꾸지 않는다.
- (c) Boot 속성으로 보안 필터를 `ERROR` 디스패치에서 빼기: 세 체인 모두에서 보안 필터 전체가 빠지고, 환경 변수로 동작이 바뀐다.
- (d) `/error` 경로 허용: 익명이 `/error`를 직접 부를 수 있다.
- (e) `AuthorizationFilter`의 오류 디스패치 검사 끄기: 효과는 같지만 설정이 규칙 목록 밖에 숨는다.
- (f) `ERROR` 디스패치이면서 경로가 `/error`일 때만: 경로 판정을 하나 더 들이고, 오류 페이지가 늘면 그 페이지에서 결함이 조용히 돌아온다. 같은 위험은 Decision 5 테스트가 막는다.
- (g) `ERROR` 디스패치 전용 체인: 같은 효과에 체인과 순서 관리가 는다. 평가기의 가짜 요청도 같은 방식으로 다뤄야 한다.
- 거절하는 곳마다 응답을 직접 쓰기(예: 방화벽의 `RequestRejectedHandler`가 `400`을 직접 씀): 방화벽 거절만 고쳐진다. Tomcat이 정한 상태(`TRACE`의 `405`, 파라미터 오류의 `400`)와 인증 전 필터의 `500`은 남는다.
- 전용 오류 처리기로 `{code, message}` 본문: "응답 본문" 표.
- 원인별 미리 확인만 두기, 문서에만 적기, `ERROR` 디스패치에서 예외만 잡기, `REQUEST`에서 `400`으로 거절하기: "오류 응답을 만들다 실패할 때" 표.
- Decision 7 필터만 두고 `SecurityConfig`를 바꾸지 않기: 상태는 맞지만 보안 처리기의 `AUTHENTICATION_REQUIRED` 본문이 실제 상태와 함께 나간다(측정). 본문이 상태와 어긋나 `401`과 같은 혼란이 남는다.

## Verification

구현 세션이 `tdd`로 동작 하나에 테스트 하나씩 쓴다. 1~13과 16~21은 실제 Tomcat(`RANDOM_PORT`) 테스트다. "토큰"은 유효한 사용자 토큰이다.

1. 경로에 `;`가 든 요청은 토큰 없이 `400`이다.
2. 같은 요청에 토큰을 붙여도 `400`이다.
3. 비표준 메서드(`FOO`)는 토큰 유무와 상관없이 `400`이다.
4. `TRACE`는 토큰 유무와 상관없이 `405`다.
5. 인증 전 필터가 읽은 잘못된 퍼센트 인코딩 쿼리는 토큰 유무와 상관없이 `400`이다. `LogPrivacyTomcatIntegrationTest`의 "지금 동작은 최종 401" 테스트는 이름, 설명, 기대값을 바꾼다.
6. `Authorization`의 C1 제어 문자는 `400`이다. `LogPrivacyTomcatIntegrationTest`의 기대값을 바꾼다.
7. 인증 전 필터의 예외는 토큰 유무와 상관없이 `500`이다.
8. 위 응답의 JSON 본문 키는 정확히 `timestamp`, `status`, `error`, `path`다(`message`·`trace`·`exception`·`errors`가 없음을 고정한다. 본문 모양을 계약으로 정하는 테스트가 아니다). `X-Request-Id`가 있다.
9. 7의 응답 본문에 예외 메시지의 표지 문자열이 없다.
10. `Accept: text/html`이면 HTML이고, 요청 주소에 넣은 표지 문자열이 본문에 없다.
11. 완료 줄: 같은 요청 ID의 `ERROR` 디스패치 완료 줄이 최종 응답 상태와 같다. `REQUEST` 디스패치 줄도 같은 상태라는 단언은 방화벽 거절(1·2·3·6)과 인증 전 필터의 예외(7)에만 둔다.
12. 그대로인 것: 토큰 없이 보호 경로는 `401 AUTHENTICATION_REQUIRED`, 토큰 없이 없는 경로는 `401`, 토큰 없이 `GET /error`를 직접 부르면 `401`, 인증 뒤 컨트롤러의 `sendError(418)`은 `418`이다. 잘못된 토큰은 `401 AUTHENTICATION_REQUIRED`이고 본문은 `{code, message}`다.
13. 공개 포트의 관리자 경로 `;`·`TRACE`는 `400`·`405`이고, 관리자 경로가 아닌 같은 요청과 같다(`AdminRealServerIntegrationTest`에 상태 단언을 더한다).
14. 전제(Decision 5): Tomcat 컨텍스트의 오류 페이지는 위치가 `/error`인 것 하나다. `/error`의 처리기는 Boot `BasicErrorController`다.
15. `UserRequestLimitCoverageIntegrationTest`가 바꾸지 않은 채 통과한다.
16. 경로 매개변수에 잘못된 퍼센트 인코딩이 든 요청(`GET /api/v1/me/events;x=%ZZ`)은 토큰 유무와 상관없이 `500`이고 본문이 0바이트다. 이 요청 ID의 ERROR 로그는 `RequestIdFilter`의 한 줄뿐이다(`GlobalExceptionHandler`의 ERROR와 `ExceptionHandlerExceptionResolver`의 WARN이 없다).
17. 같은 주소의 `TRACE`는 `405`이고 본문이 0바이트이며 ERROR·WARN 로그가 없다.
18. 앞 조각에 잘못된 경로 매개변수가 든 주소(`/api/v1/me;x=%ZZ/events`)도 `GET`은 `500`, `TRACE`는 `405`이고 둘 다 본문이 0바이트이며 17과 같이 추가 로그가 없다. 마지막 조각만 디코딩해 보는 구현은 이 본문 단언에서 실패한다(그때 MVC가 본문을 쓴다. 측정).
19. OAuth를 켠 실제 서버에서 로그인 시작 주소의 잘못된 퍼센트 인코딩 쿼리는 `500`(Spring Security가 정한 상태), callback은 `400`이다.
20. 상태 고정 장치: `ERROR` 디스패치에서 Decision 7 필터 뒤에 실패를 일부러 넣는 테스트용 필터를 둔다. 그 필터가 `sendError(400)`을 부르거나 예외를 던져도, 원래 상태가 `405`(`TRACE`)·`500`(인증 전 필터 예외)인 요청의 최종 상태는 원래 값이고 본문이 0바이트다. 예외를 던진 경우 그 요청 ID의 ERROR 로그는 원래 상태별로 다르다. `405`(`TRACE`) 사례는 Decision 7 필터의 한 줄이다. `500`(인증 전 필터 예외) 사례는 `RequestIdFilter`의 한 줄(최초 예외)과 Decision 7 필터의 한 줄(주입한 예외)이다. 최초 예외의 기록은 지우지 않는다. 주입한 필터가 `sendRedirect`의 네 오버로드 가운데 어느 것을 불러도 최종 상태와 본문은 같다.
21. 헤더 재거절: `TRACE`에 `Accept` C1 제어 문자를 넣으면 `405`, 인증 전 필터 예외에 넣으면 `500`이고 둘 다 본문이 0바이트다.
22. 오류 본문 설정의 기동 검사(Decision 3): `spring.web.error.include-message`·`include-stacktrace`·`include-binding-errors` 가운데 하나라도 `never`가 아니거나 `include-exception`이 `true`면 애플리케이션 컨텍스트가 뜨지 않는다. 설정 파일 값 그대로면 뜬다.

- 12·14·15는 지금도 통과하는 장치 테스트다. 14는 변이로 빨간불을 확인한다(예: 오류 페이지를 하나 더 등록).
- 변이 확인(측정으로 맞춤):
  - Decision 1 규칙만 빼면 본문 단언 8·10이 실패한다(`AUTHENTICATION_REQUIRED` 본문). 상태는 Decision 7 필터가 원래 값으로 고정하므로 상태 단언(1~7, 13, 19)은 실패하지 않을 수 있다.
  - Decision 7 필터만 빼면 16·17·18·20·21이 실패한다(추가 로그, `TRACE`의 `500`·`400`, 인증 전 필터 예외의 `400`).
  - 필터의 상태 고정만 빼고 주소 확인을 두면 20·21이 실패한다. 주소 확인만 빼면 16·17의 로그 단언이 실패한다.
  - 둘 다 빼면(지금 동작) 1~8, 10, 11, 13이 `401`로 실패한다.
  - 가짜 요청의 예외 처리를 빼면 15가 실패한다.
- 주석: `config/web.properties`의 `FormContentFilter` 주석을 이 결정에 맞춘다.

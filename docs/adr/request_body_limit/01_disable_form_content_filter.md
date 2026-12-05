# ADR: PUT·PATCH·DELETE 폼 본문을 인증 전에 읽지 않기 (FormContentFilter 끄기)

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-05** (NSU-189 설계 세션, 김동엽). Linear priority가 Medium이라 설계 후보 경쟁(architect)은 생략했다. 열린 축은 "어떻게 막는가" 하나이고, 아래 비교표로 정했다
- 관련: [00 요청 본문 상한](00_request_body_size_limit.md)(이 ADR이 Decision 4의 경계, Decision 6의 폼 단서, 테스트 기준 5를 바꾼다), [00 공통 규칙 §8·§12](../../api/00_conventions.md), [12 관리자 API §1.4](../../api/12_admin_artist_view.md), [ADR logging/00](../logging/00_structured_logs_and_request_id.md) Decision 6
- 이슈: NSU-189(GitHub #295). NSU-174 PR(#275) 사람 리뷰에서 범위를 확인하다 나왔다. 범위 밖: `/error`가 익명 요청에 `401`을 내는 동작. NSU-147의 2026-11-18 댓글에 적혔지만 NSU-147은 `/actuator/health`만 고치고 닫혀(2026-12-01, PR #297) 이 동작은 남아 있다. 맡을 이슈는 결정이 필요하다
- 확인한 버전: Spring Boot 4.1.1, Spring Framework 7.0.9, Spring Security 7.1.1, Tomcat 11.0.24. 동작은 Context7의 Spring Boot 문서와 이 버전의 실제 Tomcat 실행으로 확인했다

## Decision

**Boot의 `FormContentFilter`를 끈다.** 서버는 `PUT`·`PATCH`·`DELETE`의 `application/x-www-form-urlencoded` 본문을 인증보다 먼저 읽거나 해석하지 않는다. 이 형식의 본문을 받는 API는 없다.

1. `config/web.properties`에 `spring.mvc.formcontent.filter.enabled=false`를 둔다.
2. 관리자 포트용 재정의 bean(`AdminSecurityConfig#formContentFilter`)을 지운다. 이 bean은 속성이 `false`면 만들어지지 않는다(`@ConditionalOnBooleanProperty`). 남기면 쓰이지 않는 코드가 된다.
3. 응답은 다음처럼 바뀐다. 첫 표는 사용자 API, 둘째 표는 `/api/admin/**`이다.

| `PUT`·`PATCH`·`DELETE` 폼 요청 | 지금 | 이 결정 뒤 |
|---|---|---|
| 토큰 없음, 잘못 인코딩(`a=%zz`) | `401`, ERROR 1줄, 완료 줄 2개 | `401`, 완료 줄(INFO) 1개 |
| 유효한 토큰, 본문을 받는 API(JSON, 업로드 multipart), 잘못 인코딩 | 토큰이 맞아도 `401`, ERROR 1줄 | `415`(`ProblemDetail`), 완료 줄 1개 |
| 유효한 토큰, 본문을 받지 않는 API(예: `DELETE /api/v1/me/artist-profile`), 잘못 인코딩 | 토큰이 맞아도 `401`, 처리하지 않는다 | 본문을 무시하고 처리한다(`204`) |
| 정상 인코딩, 64KiB 이하 | 토큰 없음 `401`, 본문을 받는 API `415`, 본문을 받지 않는 API는 처리 | 같다 |
| 토큰 없음, chunked 65,537바이트 | `413` | `401` |
| 유효한 토큰, 본문을 받는 API, chunked 65,537바이트 | `413` | `415` |
| 유효한 토큰, 본문을 받지 않는 API, chunked 65,537바이트 | `413` | 처리한다(`204`). 00 §12의 "본문을 읽지 않는 API" 규칙과 같다 |
| 유효한 토큰이지만 본문을 읽기 전에 거절되는 요청(시연 서버 쓰기 차단, URL 역할 규칙, 없는 경로, 지원하지 않는 메서드 등)에 잘못 인코딩 또는 chunked 65,537바이트 | 잘못 인코딩은 `401`(ERROR 1줄), chunked는 `413` | 그 거절의 응답(`403`, `404`, `405` 등) |
| `Content-Length` 65,537바이트 | `413` | 같다 |

`/api/admin/**`의 `PUT`·`PATCH`·`DELETE` 폼 요청은 다음과 같다(2026-12-05, 실제 Tomcat의 두 커넥터에서 필터를 켠 상태와 끈 상태를 비교).

| `/api/admin/**` 폼 요청 | 지금 | 이 결정 뒤 |
|---|---|---|
| 공개 포트, 잘못 인코딩(관리자 키 유무와 무관) | `401`, ERROR 1줄, 완료 줄 2개 | 본문 없는 `404`, ERROR·WARN 없음, 완료 줄 1개. [12](../../api/12_admin_artist_view.md) §1.1과 맞게 된다 |
| 공개 포트, chunked 65,537바이트 | `413` | 본문 없는 `404` |
| 관리자 포트, 키 없음, 잘못 인코딩 또는 chunked 65,537바이트 | `401`, WARN `관리자 API 인증에 실패했다` 1줄 | 같다. 이 WARN은 [관리자 ADR](../admin_system/00_admin_authentication_and_artist_view.md)이 요구하는 기록이다 |
| 관리자 포트, 관리자 키, 지원하지 않는 메서드에 잘못 인코딩 또는 chunked 65,537바이트 | `405`, Spring MVC의 WARN 1줄 | 같다 |
| 두 포트, `Content-Length` 65,537바이트 | `413` | 같다 |

`POST` 폼과 쿼리 문자열의 `400`, 업로드 두 경로의 multipart는 바뀌지 않는다.

두 표의 `chunked`와 `Content-Length`는 **Tomcat이 받은 요청**의 형식이다. 배포 nginx 권장 구성(`proxy_request_buffering on`, [00](00_request_body_size_limit.md) Decision 9)은 요청 본문을 다 받은 뒤 `Content-Length`를 붙여 넘긴다. 그래서 nginx를 거친 요청은 chunked로 보내도 `Content-Length` 65,537바이트와 같다.

- 예: nginx를 거쳐 chunked 65,537바이트 폼을 실은 `DELETE /api/v1/me/artist-profile`은 인증 전에 `413`이고 프로필은 남는다.
- chunked 행의 `401`·`415`·`204`·`404`는 Tomcat까지 chunked로 도착할 때의 응답이다.
- 확인(2026-12-05): 저장소 테스트가 쓰는 nginx 이미지(1.31.3)에 chunked 65,537바이트를 보내면 기본 설정의 upstream 요청에는 `Content-Length: 65537`이 있고 `Transfer-Encoding`이 없다.

4. 폼 본문의 `413`이 인증과 시연 서버 쓰기 차단보다 먼저라는 예외([00](00_request_body_size_limit.md) Decision 6)가 없어진다. 폼 본문도 00 §12의 일반 순서를 따른다.
5. 새 로그 줄을 만들지 않는다. 사용자 API의 위 `401`·`415`와 공개 포트 관리자 경로의 `404`는 ERROR·WARN 없이 완료 줄만 남긴다. 관리자 포트의 기존 WARN(둘째 표)은 그대로다. 응답과 로그에 폼 본문의 이름과 값이 없다.
6. `PUT`·`PATCH`·`DELETE`로 폼을 받는 API가 필요해지면 `consumes`를 폼으로 두고 `@RequestBody MultiValueMap<String, String>`으로 받는다. 필터를 다시 켜지 않는다.
   - 확인(2026-12-05, 실제 Tomcat, 필터를 끈 상태): 이 방식은 정상 폼에 `200`, 잘못 인코딩에 인증 뒤 `400`(`ProblemDetail`)이다. `@RequestParam`은 폼 본문의 값을 읽지 못한다(`400`, `Required parameter 'a' is not present.`).
7. 외부 데이터·서비스를 쓰지 않으므로 `public-api-scout`은 해당 없다.

## Context

### 원인

- `FormContentFilter`(Boot 기본으로 켜짐, 순서 -9900)는 Spring Security(-100)보다 먼저 `PUT`·`PATCH`·`DELETE`의 폼 본문을 읽고 해석한다. 지금 이 필터는 관리자 설정의 재정의 bean이고, 관리자 포트만 건너뛴다.
- 잘못된 퍼센트 인코딩이면 `FormHttpMessageConverter.read`가 `URLDecoder`의 `IllegalArgumentException`을 `HttpMessageNotReadableException`으로 감싸 던진다. `DispatcherServlet` 밖이라 MVC 예외 처리기가 받지 않는다.
- 예외가 필터 밖으로 나가 `RequestIdFilter`가 ERROR(`요청 처리 중 예외가 필터 밖으로 나왔다`)를 남기고 `sendError(500)`을 부른다. 원래 요청은 인증이 돌기 전에 실패했고, `/error` 디스패치에서는 Bearer 토큰 필터가 돌지 않는다. 그래서 `/error`는 익명 요청이 되어 `401`로 답한다.
- 그래서 **유효한 토큰을 보내도 `401`이다.** 이슈는 "토큰이 있으면 `500`"이라고 적었지만 실제 Tomcat에서는 `401`이었다(2026-12-05, `main` `0331cb7b`). `401`은 토큰 문제를 뜻하므로(00 §8) 틀린 신호다.

### 이 필터를 쓰는 곳은 없다

- `PUT`·`PATCH`·`DELETE` 핸들러는 JSON `@RequestBody`를 받거나, 본문을 받지 않거나, 업로드 multipart를 받는다(`PUT /api/v1/me/music/{musicId}/copyright-registration`). 폼 파라미터를 받는 핸들러가 없다(2026-12-05, 실행한 앱의 `RequestMappingHandlerMapping`으로 확인).
- `PUT`·`PATCH`·`DELETE`의 폼 값을 `getParameter`로 읽는 코드가 없다. 세 Security 체인 모두 CSRF를 꺼서 CSRF 폼 파라미터도 읽지 않는다.
- 프론트(`frontend/src`)에는 폼 인코딩 요청이 없다.

## Rationale

### 막는 방법

| 관점 | A. 파싱 실패만 `400`으로 바꾸는 재정의 필터 | B. 필터 끄기(채택) |
|---|---|---|
| 정확성 | 잘못 인코딩한 폼은 토큰과 관계없이 `400`(`ProblemDetail`), 완료 줄 1개 | 토큰 없음 `401`, 로그인한 요청은 본문을 받는 API면 `415`, 받지 않는 API면 처리. 완료 줄 1개 |
| 이슈 목표 "`400`으로 답한다" | 맞는다 | 맞지 않는다(`401`·`415`). 이슈의 작업 범위는 B도 선택지로 둔다. AC의 "§8과 맞는 응답"은 맞는다 |
| 인증 순서(00 §8·§12) | "인증과 시연 서버 차단보다 먼저 `400`"이라는 새 예외가 생긴다. 폼 `413` 선행 예외는 남는다 | 일반 순서와 같아진다. 폼 `413` 선행 예외가 없어진다(00 테스트 기준 5가 바뀐다) |
| 보안 | 인증 전 폼 읽기·해석이 남는다 | 인증 전 폼 해석 경로가 없어진다 |
| 성능 | 익명 요청마다 폼 본문(최대 64KiB)을 읽고 해석한다 | 인증 전에 본문을 읽지 않는다 |
| 메모리 | 요청마다 본문 문자열과 파라미터 map을 만든다 | 만들지 않는다. 읽지 않은 chunked 본문은 JSON과 같이 다룬다(00 Decision 2) |
| 확장성 | 차이 작음(요청당 64KiB로 묶인다) | 차이 작음 |
| 운영 부담 | `FormContentFilter`의 내부 동작에 기대는 필터를 두고 관리자 포트 건너뛰기와 합친다. Spring을 올릴 때 확인한다 | 설정 한 줄과 재정의 bean 삭제 |
| UX | 정상 클라이언트 영향 없음. 잘못 보낸 클라이언트는 `400 "Failed to read request"` | 정상 클라이언트 영향 없음. 잘못 보낸 클라이언트는 `415`의 `detail`로 형식이 틀렸음을 안다. 토큰이 없으면 `401` |
| 검증 | 시제품으로 응답과 로그만 확인했다. 관리자 포트 재정의를 끈 상태라 관리자 포트와 전체 테스트는 확인하지 않았다 | 필터를 끈 상태로 전체 테스트 4,185개를 돌렸다(`0331cb7b`). 실패 8개 중 1개는 의도한 변경(00 테스트 기준 5)이고, 7개는 `EventRegistrationTimeoutIntegrationTest`의 컨텍스트 로드 실패와 `MusicRegistrationConcurrencyIntegrationTest`의 Redis 연결 실패이고, 이 두 클래스는 다시 돌리면 통과한다 |
| 구현량 | 필터와 테스트 | 설정, bean 삭제, 테스트 |

B를 고른다.

1. 피해: 두 안 모두 ERROR 로그와 로그인한 사용자의 잘못된 `401`을 없앤다. B는 인증 전 폼 해석 자체를 없애므로, 그 필터에서 나는 같은 종류의 해석 오류를 함께 막는다.
2. 성능·메모리·UX: 익명 요청의 폼 본문을 읽지 않는다. `415`는 원인(지원하지 않는 형식)을 알려 준다.
3. 검증: 전체 테스트로 영향 범위를 확인했다.
4. 부담: 새 코드가 없다.

대가는 두 가지다. 이슈 목표의 `400`은 이 요청에서 `401`·`415`가 된다. 본문을 받지 않는 `PUT`·`DELETE`는 깨진 폼에도 처리한다(Consequences).

### 비교표에 넣지 않은 안

- 폼 `PUT`·`PATCH`·`DELETE`를 인증 전에 `415`로 거절: 인증 전 판정이 새로 생기고, 지금 `401`인 정상 폼의 익명 요청까지 바뀐다.
- 필터 밖으로 나간 예외를 `RequestIdFilter`의 클라이언트 오류로 분류하거나 Tomcat의 파라미터 오류로 바꿔 던지기: 응답이 서블릿 오류 처리를 거쳐 `/error`로 가므로 `400`이 되지 않고 `401`이 된다.
- `RequestBodyLimitFilter`가 이 예외를 잡아 `400`을 쓰기: 본문 크기 필터가 형식 오류까지 맡고, 인증 전 폼 해석은 남는다.
- `/error`의 `401`을 바꾸기: 인증·인가 설정을 바꾸는 일이라 이 이슈의 범위 밖이다(머리말).

## 계약 검토

`api-and-interface-design` 기준으로 `docs/api` 초안을 검토했다(2026-12-05).

| 항목 | 결과 |
|---|---|
| 관찰되는 동작의 변화 | 상태 코드와 처리 여부의 변화는 Decision 3의 두 표에 적었다. JSON·업로드 multipart·본문 없는 요청의 상태 코드, 본문, 헤더는 바뀌지 않는다 |
| breaking change 여부 | 아니라고 판단한다. 바뀌는 것은 폼을 보낸 `PUT`·`PATCH`·`DELETE` 요청뿐이고, 이 형식을 받는 API도 보내는 프론트 코드도 없다. 상태 코드 변화는 PR 특이사항으로 올린다 |
| 규칙의 수 | 예외를 늘리지 않고 줄인다. "폼 본문은 multipart가 아닌 다른 지원하지 않는 `Content-Type`과 같다"가 되고, 폼만의 `413` 선행 예외가 없어진다 |
| 오류 형식 | `401`은 ADR-007의 `{code, message}`, `415`는 00 §8의 Spring MVC 표준 4xx(`ProblemDetail`)다. 새 코드와 새 형식이 없다. `415`의 `detail`은 요청의 `Content-Type`만 되돌려 주고 폼 본문의 이름과 값은 넣지 않는다 |
| 재시도·멱등성 | 상태를 바꾸는 `PUT`·`DELETE`의 처리 규칙은 그대로다. 본문을 받지 않는 API는 지금도 본문을 업무에 쓰지 않는다 |

검토하며 00 §8·§12 초안을 고쳤다. "JSON을 받는 API"를 "본문을 받는 API"로 넓혔고(업로드 `PUT`도 `415`인 것을 실제 Tomcat에서 확인), "폼을 받지 않는 API"라는 표현은 폼을 받는 API가 있는 것처럼 읽혀 "이 형식의 본문을 받는 API가 없다"로 바꿨다.

## Consequences

- 토큰 없이 보낸 잘못된 `PUT`·`PATCH`·`DELETE` 폼 본문은 ERROR 로그를 남기지 않는다. 장치는 하나다. 실행 중인 서버의 어느 필터 체인에도 `FormContentFilter`가 없다(테스트 기준 9). 로그인한 요청이 받던 잘못된 `401`도 없어진다.
  - 장치의 경계: 테스트 기준 9는 서블릿 필터 등록과 Security 체인에 놓인 `FormContentFilter` 타입을 본다. 다른 필터가 안에서 이 필터를 만들어 부르거나, 필터가 직접 폼 본문을 해석하는 코드는 잡지 못한다. 그런 코드를 더하는 변경은 코드 리뷰가 맡는다.
- 공개 포트의 관리자 경로에 보낸 잘못된 폼은 `401`과 ERROR 대신 본문 없는 `404`가 된다. 지금 응답은 [12](../../api/12_admin_artist_view.md) §1.1(공개 포트의 관리자 경로는 모두 본문 없는 `404`)에 어긋난다.
- `POST` 폼과 쿼리의 잘못된 인코딩은 [00](00_request_body_size_limit.md) Decision 4의 범위이고 바꾸지 않는다. 확인(2026-12-05, 실제 Tomcat): 토큰 없이 잘못 인코딩한 폼 `POST`를 `/api/v1/events`, OAuth 인가·callback 경로, 로그아웃, OAuth 결과 경로에 보내면 `401` 또는 `400`이고 ERROR·WARN이 없다.
- **본문을 받지 않는 `PUT`·`DELETE`는 폼 본문이 깨져 있어도 처리한다.** 지금의 `401`은 이 결함의 부작용이었다. 이 API는 어떤 본문이든 읽지 않는다. 인증·인가와 계정별 요청 한도는 그대로 적용된다.
- 정상 클라이언트의 요청과 응답은 바뀌지 않는다. 바뀌는 것은 폼을 보낸 `PUT`·`PATCH`·`DELETE` 요청이다(Decision 3).
- 속성을 환경 변수(`SPRING_MVC_FORMCONTENT_FILTER_ENABLED=true`)로 다시 켜면 이전 동작이 돌아온다. 관리자 포트용 재정의도 없으므로 관리자 포트에서는 잘못 인코딩한 폼이 `500`이 된다. 크기 상한 `413`은 `RequestBodyLimitFilter`가 그대로 지킨다. 이 한계는 `config/web.properties`에 `shortcut:` 주석으로 남긴다.
- PR 특이사항: 설정 파일 변경, Decision 3의 상태 코드 변경. 강석윤 님 파일은 고치지 않는다.

## Excluded

- 속성 기동 검증(`FormPostSizeValidation`과 같은 방식): 다시 켜도 크기 상한은 지켜지고, 저장소 설정은 테스트가 지킨다. 환경 변수로 다시 켜는 경우는 한계로 둔다.
- 관리자 포트용 재정의 남기기: 속성이 `false`면 만들어지지 않는다.
- 폼을 받는 API의 계약: 지금 그런 API가 없다. 받는 방법만 Decision 6에 적었다.

## Reused

- Spring Boot 속성 `spring.mvc.formcontent.filter.enabled`(Context7의 Spring Boot 문서: `FormContentFilter` 사용 여부, 기본 `true`)
- 응답: `401`은 `JsonAuthenticationEntryPoint`, `415`는 Spring MVC의 `ProblemDetail`(00 §8 예외), `413`은 `RequestBodyLimitFilter`의 `Content-Length` 검사
- 설정 파일 `config/web.properties`
- 테스트: `RawSocket`, `RequestBodyLimitTomcatIntegrationTest`의 실제 Tomcat 구성, `AdminRealServerIntegrationTest`의 폼 본문 테스트와 `TomcatWebServer` 접근
- 테스트 기준 9에 `ServletContextInitializerBeans`(같은 저장소의 필터 순서 테스트)를 쓰지 않는다. `ServletContext#addFilter`로 더한 필터가 빠진다.
- 새 클래스·의존성은 없다. Boot 설정 하나로 된다.

## 구현 메모

- `backend/src/main/resources/config/web.properties`에 속성과 이유 주석을 더하고, 위 한계를 `# shortcut:` 주석으로 적는다. 다시 볼 시점은 "`PUT`·`PATCH`·`DELETE` 폼 API가 필요해질 때"다.
- `AdminSecurityConfig#formContentFilter`와 안 쓰게 되는 import(`OrderedFormContentFilter`, `ConditionalOnBooleanProperty`, `RequestMatcher`)를 지운다.
- `RequestBodyLimitFilter` 클래스 주석의 `FormContentFilter` 언급과 `AdminRealServerIntegrationTest`의 잘못 인코딩 폼 테스트 설명을 고친다.
- `RequestBodyLimitTomcatIntegrationTest#토큰_없이_보호_경로에_PUT_폼_본문을_chunked로_초과해_보내면_Security보다_먼저_413이다`는 `401`을 기대하도록 바꾼다.
- `GlobalExceptionHandler`는 고치지 않는다.
- 테스트 기준 9는 bean 타입 조회로 쓰지 않는다. `FilterRegistrationBean` 안에서 만든 필터와 `ServletContext#addFilter`로 더한 필터는 bean 타입 조회에 나오지 않는다(2026-12-05 실제 Tomcat에서 확인). `TomcatWebServer` 컨텍스트의 `findFilterDefs()`에서 필터 인스턴스(`FilterDef#getFilter()`, 없으면 `getFilterClass()`)를 보고, 모든 `SecurityFilterChain#getFilters()`를 함께 본다.

## 테스트 기준

실제 Tomcat(`@SpringBootTest(webEnvironment = RANDOM_PORT)`)에 프록시 없이 raw 소켓으로 보낸다. 그래야 chunked 요청이 chunked로 도착한다. 로그는 완료 줄이 남은 뒤에 읽는다([00](00_request_body_size_limit.md) "테스트 기준"의 로그 읽기 방법).

| # | 요청 | 기대 |
|---|---|---|
| 1 | 토큰 없이 사용자 API의 보호 경로, 없는 경로, `POST`만 연 공개 경로(`/api/v1/auth/login`)에 `PUT`·`PATCH`·`DELETE` 폼 `a=%zz` | `401 AUTHENTICATION_REQUIRED`, ERROR·WARN 없음, 완료 줄(INFO, 상태 `401`) 정확히 1개, 응답과 로그에 `%zz` 없음 |
| 2 | 토큰 없이 보호 경로 `PUT`에 폼 `%zz=a`, `a=%`, chunked `a=%zz`, `Accept: text/html`의 `a=%zz` | 1과 같다 |
| 3 | 유효한 EVENT_PARTNER 토큰으로 `PUT /api/v1/me/event-partner-profile`에 폼 `a=%zz`와 chunked 65,537바이트, ARTIST 토큰으로 업로드 `PUT /api/v1/me/music/{musicId}/copyright-registration`에 폼 `a=%zz` | `415`(`ProblemDetail`), ERROR·WARN 없음, 요청마다 완료 줄 1개, 응답과 로그에 `%zz` 없음 |
| 4 | 유효한 ARTIST 토큰, 프로필이 있는 상태에서 `DELETE /api/v1/me/artist-profile`에 폼 `a=%zz`(다른 아티스트로 chunked 65,537바이트) | `204`, 프로필이 지워진다, ERROR·WARN 없음 |
| 5 | 유효한 ARTIST 토큰으로 `PUT /api/v1/me/event-partner-profile`에 폼 `a=%zz` | `403 ACCESS_DENIED`(URL 역할 규칙), ERROR·WARN 없음 |
| 6 | 토큰 없이 보호 경로 `PUT`에 폼 chunked 65,537바이트 | `401`(00 테스트 기준 5를 대신한다) |
| 7 | 토큰 없이 보호 경로 `PUT`에 폼 `Content-Length` 65,537바이트 | `413 REQUEST_BODY_TOO_LARGE` |
| 8 | 관리자 경로. 관리자 포트의 기존 폼 테스트(`POST`·`PUT`·`PATCH`·`DELETE`, 키 없음과 관리자 키)와, 공개 포트의 `/api/admin/v1/artists/{artistId}`에 `PUT`·`PATCH`·`DELETE` 폼 `a=%zz` | 관리자 포트: 키 없음 `401`과 WARN `관리자 API 인증에 실패했다`, 관리자 키 `405`, ERROR 없음. 공개 포트: 본문 없는 `404`, ERROR·WARN 없음, 요청마다 완료 줄 1개 |
| 9 | (요청 없음) 실행 중인 서버의 모든 서블릿 필터 등록(Tomcat 컨텍스트의 `FilterDef`)과 모든 `SecurityFilterChain`의 필터 | `FormContentFilter`(하위 타입 포함)가 없다. 속성, 재정의 bean, `FilterRegistrationBean`, `ServletContext#addFilter`, Security 체인 가운데 어느 길로 다시 들어와도 실패한다 |

로그인에 보내는 잘못 인코딩한 폼 `POST`의 `400`(00 테스트 기준 7)은 그대로 통과해야 한다.

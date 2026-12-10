# ADR: PUT·PATCH·DELETE 폼 본문을 인증 전에 읽지 않기 (FormContentFilter 끄기)

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정). Decision 7(본문을 받지 않는 쓰기 API의 처리)은 2026-12-06 사람 결정으로 받아들였다
- 결정일: **2026-12-05** (NSU-189 설계 세션, 김동엽). 같은 날 위험도를 HIGH로 올려 grill부터 다시 정했다. 행사 취소·삭제 같은 쓰기 API가 처리되는 조건이 바뀌기 때문이다. Linear priority가 Medium이라 설계 후보 경쟁(architect)은 생략했다. 열린 축은 "어떻게 막는가" 하나이고, 아래 비교표로 정했다
- 관련: [00 요청 본문 상한](00_request_body_size_limit.md)(이 ADR이 Decision 4의 경계, Decision 6의 폼 단서, 테스트 기준 5를 바꾼다), [00 공통 규칙 §8·§12](../../api/00_conventions.md), [03 행사 API §1·§5](../../api/03_events.md), [12 관리자 API §1.4](../../api/12_admin_artist_view.md), [ADR logging/00](../logging/00_structured_logs_and_request_id.md) Decision 6, [ADR authentication/00](../authentication/00_csrf_protection_for_bearer_api.md)
- 이슈: NSU-189(GitHub #295). NSU-174 PR(#275) 사람 리뷰에서 범위를 확인하다 나왔다. 범위 밖: `/error`가 익명 요청에 `401`을 내는 동작. NSU-147의 2026-11-18 댓글에 적혔지만 NSU-147은 `/actuator/health`만 고치고 닫혀(2026-12-01, PR #297) 이 동작은 남아 있다. 이 동작은 NSU-217(2026-12-06 생성)에서 다룬다(2026-12-07 [authentication/03](../authentication/03_error_dispatch_real_status.md)이 실제 상태를 돌려주기로 정했다)
- 요구사항: SSOT(최종 승인 v1.17.1, 현재 리비전 v1.31 초안)에 이 동작을 직접 정한 요구사항은 없다. 이 결정이 기대는 요구사항은 `SEC-118`(CSRF 방어, Rate Limiting)과 `SEC-120`(개인정보 최소화)이다. CSRF 방어는 Bearer 전용 인증이 지킨다([authentication/00](../authentication/00_csrf_protection_for_bearer_api.md)). nginx 구성(Decision 3)은 요구사항이 아니라 [00](00_request_body_size_limit.md) Decision 9의 배포 권장이다
- 확인한 버전: Spring Boot 4.1.1, Spring Framework 7.0.9, Spring Security 7.1.1, Tomcat 11.0.24, nginx 1.31.3(저장소 테스트 이미지). 동작은 Context7의 Spring Boot 문서와 이 버전의 실제 Tomcat·nginx 실행으로 확인했다

## Decision

**Boot의 `FormContentFilter`를 끈다.** 서버는 `PUT`·`PATCH`·`DELETE`의 `application/x-www-form-urlencoded` 본문을 인증보다 먼저 읽거나 해석하지 않는다. 이 형식의 본문을 받는 API는 없다. 그 결과 본문을 받지 않는 쓰기 API는 폼 본문이 깨져 있어도 처리한다(Decision 7, 2026-12-06 사람 결정으로 받아들였다).

1. `config/web.properties`에 `spring.mvc.formcontent.filter.enabled=false`를 둔다.
2. 관리자 포트용 재정의 bean(`AdminSecurityConfig#formContentFilter`)을 지운다. 이 bean은 속성이 `false`면 만들어지지 않는다(`@ConditionalOnBooleanProperty`). 남기면 쓰이지 않는 코드가 된다.
3. 응답은 다음처럼 바뀐다. 첫 표는 사용자 API, 둘째 표는 Tomcat에 깨진 전송으로 도착한 사용자 API 요청, 셋째 표는 `/api/admin/**`이다.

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

Tomcat에 깨진 전송으로 도착한 `PUT`·`PATCH`·`DELETE` 폼은 다음과 같다. "덜 보냄"은 `Content-Length`보다 적게 보낸 요청이다.

| 깨진 전송의 폼 요청 | 지금 | 이 결정 뒤 |
|---|---|---|
| 토큰 없음, 잘못된 chunk 크기 | `401`, 완료 줄 2개 | `401`, 완료 줄 1개 |
| 토큰 없음, 덜 보내고 보내기를 끝냄 | Tomcat `400` HTML | `401` |
| 토큰 없음, 덜 보내고 멈춤 | 연결 시간 제한까지 응답이 없다가 Tomcat `400` HTML | 바로 `401` |
| 유효한 토큰, 본문을 받지 않는 API(행사 취소), 위 세 경우 | `401` 또는 Tomcat `400`, 처리하지 않는다 | 처리한다(`200`, 행사가 `CANCELLED`). 같은 요청을 JSON으로 보내면 지금도 처리한다 |
| 유효한 토큰, 본문을 받는 API, 잘못된 chunk 크기 | `401`, 완료 줄 2개 | Tomcat이 정한 `400`과 Boot 기본 오류 본문, `GlobalExceptionHandler`의 WARN 1줄, 완료 줄 2개. 처리하지 않는다. 같은 API에 JSON을 잘못된 chunk로 보낸 지금 응답과 같다 |
| 유효한 토큰, 본문을 받는 API, 덜 보내고 끝냄 또는 본문 일부를 보낸 뒤 멈춤 | Tomcat `400` HTML(멈춤은 시간 제한 뒤) | 바로 `415`, 처리하지 않는다 |
| 유효한 토큰, `consumes`가 없는 본문 API, 헤더 뒤 본문을 한 바이트도 보내지 않고 멈춤 | 시간 제한 뒤 거절(측정하지 않음) | 처리하지 않는다. Spring이 변환기를 고르기 전에 첫 바이트를 읽으므로(`EmptyBodyCheckingHttpInputMessage`) 읽기 시간 제한까지 기다린다(측정하지 않음). 같은 API에 JSON을 이렇게 보낸 지금과 같다. `consumes`가 multipart뿐인 업로드 `PUT`은 본문을 읽지 않고 바로 `415`다 |

- 확인(2026-12-05, 실제 Tomcat에 raw 소켓, `server.tomcat.connection-timeout=2s`, 필터를 켠 상태와 끈 상태 비교): 모든 행에 ERROR가 없다.
- 멈춘 본문의 시간: 지금은 첫 바이트가 약 2.1초(읽기 시간 제한), 연결 종료가 약 4.3초다. 이 결정 뒤에는 첫 바이트가 15ms 이하(익명 `401` 1ms, 본문을 받는 API의 `415` 4ms, 행사 취소 처리 15ms), 연결 종료가 약 2.1초다. 응답 뒤에도 Tomcat이 남은 본문을 버리려고 시간 제한까지 기다리기 때문이다([00](00_request_body_size_limit.md) Decision 2).
- 보장의 범위: "본문을 받는 API는 깨진 전송에서 처리하지 않는다"는 모든 본문 API에 걸린다. 본문을 끝까지 읽지 못하면 인자를 만들지 못해 핸들러가 돌지 않기 때문이다. 상태 코드, WARN 수, 응답 시간은 측정한 경로(프로필 `PUT`, 행사 취소)와 위 조건에만 건다(테스트 기준 13).

`/api/admin/**`의 `PUT`·`PATCH`·`DELETE` 폼 요청은 다음과 같다(2026-12-05, 실제 Tomcat의 두 커넥터에서 필터를 켠 상태와 끈 상태를 비교).

| `/api/admin/**` 폼 요청 | 지금 | 이 결정 뒤 |
|---|---|---|
| 공개 포트, 잘못 인코딩(관리자 키 유무와 무관) | `401`, ERROR 1줄, 완료 줄 2개 | 본문 없는 `404`, ERROR·WARN 없음, 완료 줄 1개. [12](../../api/12_admin_artist_view.md) §1.1과 맞게 된다 |
| 공개 포트, chunked 65,537바이트 | `413` | 본문 없는 `404` |
| 관리자 포트, 키 없음, 잘못 인코딩 또는 chunked 65,537바이트 | `401`, WARN `관리자 API 인증에 실패했다` 1줄 | 같다. 이 WARN은 [관리자 ADR](../admin_system/00_admin_authentication_and_artist_view.md)이 요구하는 기록이다 |
| 관리자 포트, 관리자 키, 지원하지 않는 메서드에 잘못 인코딩 또는 chunked 65,537바이트 | `405`, Spring MVC의 WARN 1줄 | 같다 |
| 두 포트, `Content-Length` 65,537바이트 | `413` | 같다 |

`POST` 폼과 쿼리 문자열의 `400`, 업로드 두 경로의 multipart는 바뀌지 않는다.

세 표의 chunked, `Content-Length`, 깨진 전송은 **Tomcat이 받은 요청**의 형식이다. 배포 nginx 권장 구성(`proxy_request_buffering on`, [00](00_request_body_size_limit.md) Decision 9)은 요청 본문을 다 받은 뒤 `Content-Length`를 붙여 넘긴다.

- chunked 65,537바이트는 `Content-Length` 65,537바이트가 되어 인증 전에 `413`이다. 예: nginx를 거쳐 chunked 65,537바이트 폼을 실은 `DELETE /api/v1/me/artist-profile`은 `413`이고 프로필은 남는다.
- 깨진 전송은 앱에 닿지 않는다. 잘못된 chunk 크기는 nginx가 `400`으로 답한다. 덜 보내고 끊거나 멈춘 본문은 upstream으로 넘기지 않는다(멈추면 nginx가 `client_body_timeout`까지 기다린다).
- 그래서 nginx 뒤에서 이 결정으로 처리 여부가 바뀌는 요청은 전송은 온전하고 퍼센트 인코딩만 틀린 폼(`a=%zz`)뿐이다(Decision 7).
- 확인(2026-12-05, 저장소 테스트가 쓰는 nginx 이미지 1.31.3, 기본 설정): chunked 65,537바이트는 upstream에 `Content-Length: 65537`로 가고 `Transfer-Encoding`이 없다. 잘못된 chunk 크기는 nginx `400`이고 upstream 연결이 0이다. 중간에 끊은 본문과 8초 동안 멈춘 본문도 upstream 연결이 0이다.

4. 폼 본문의 `413`이 인증과 시연 서버 쓰기 차단보다 먼저라는 예외([00](00_request_body_size_limit.md) Decision 6)가 없어진다. 폼 본문도 00 §12의 일반 순서를 따른다.
5. 새 로그 줄을 만들지 않는다.
   - 사용자 API의 `401`·`415`, 처리된 요청, URL 역할 규칙의 `403`(테스트 기준 5), 공개 포트 관리자 경로의 `404`는 ERROR·WARN 없이 완료 줄만 남긴다. 완료 줄은 `400` 이상이면 INFO, `400` 미만(처리된 요청)이면 DEBUG다(`RequestIdFilter`). 그래서 깨진 폼으로 처리된 취소·삭제는 기본 INFO 로그에 완료 줄이 없다. 정상 JSON 요청과 같다.
   - 지금 있는 WARN 세 가지는 그대로 남는다. 셋째 표의 관리자 포트 WARN 두 가지(키 없음의 `관리자 API 인증에 실패했다`, 관리자 키로 지원하지 않는 메서드에 보낸 Spring MVC WARN)와, 둘째 표에서 본문을 받는 API에 잘못된 chunk로 온 요청의 `GlobalExceptionHandler` WARN이다. 마지막 것은 같은 API에 JSON을 보내도 지금 같다.
   - 첫째 표의 "본문을 읽기 전에 거절되는 요청" 가운데 그 밖의 거절(시연 서버 쓰기 차단, 없는 경로, 지원하지 않는 메서드 등)은 그 거절이 지금 남기는 로그를 따른다.
   - 응답과 로그에 폼 본문의 이름과 값이 없다.
6. `PUT`·`PATCH`·`DELETE`로 폼을 받는 API가 필요해지면 `consumes`를 폼으로 두고 `@RequestBody MultiValueMap<String, String>`으로 받는다. 필터를 다시 켜지 않는다.
   - 확인(2026-12-05, 실제 Tomcat, 필터를 끈 상태): 이 방식은 정상 폼에 `200`, 잘못 인코딩에 인증 뒤 `400`(`ProblemDetail`)이다. `@RequestParam`은 폼 본문의 값을 읽지 못한다(`400`, `Required parameter 'a' is not present.`).
   - 이 규칙은 테스트가 지킨다(테스트 기준 12). `PUT`·`PATCH`·`DELETE` 핸들러의 인자는 요청 파라미터를 읽지 않는다고 확인한 방식(허용 목록)만 쓴다. 필터를 끄면 `@RequestParam`·`@ModelAttribute`·`Pageable` 같은 인자는 폼 본문의 값을 받지 못한다. 필수 값이면 `400`이고, 선택 값이면 조용히 빈다. 쿼리 문자열만 읽는 인자가 꼭 필요하면 테스트의 예외 목록에 매핑과 이유를 적는다. 지금 예외는 없다. 폼을 읽을 수 있는 `@RequestBody` 인자(예: `MultiValueMap`)는 매핑의 `consumes`에 폼 타입을 적어야 한다는 것도 같은 테스트가 본다. 적지 않으면 폼을 받겠다는 선언 없이 쓰기 API가 폼을 처리하게 된다.
   - 허용 목록을 고른 이유: 요청 파라미터를 읽는 resolver를 나열하는 금지 목록은 새 resolver나 `HttpServletRequest` 인자를 놓친다. 허용 목록은 새 방식이 나오면 테스트가 실패해 리뷰를 거치게 한다. 그 비용은 새 방식마다 테스트 한 줄이다.
   - MockMvc로는 이 차이를 볼 수 없다. MockMvc는 모든 메서드의 폼 본문을 파라미터로 풀어 준다. 확인(2026-12-05, 필터를 끈 상태): 같은 `PUT` 폼 `a=1`을 `@RequestParam`으로 받으면 MockMvc에서는 `a=1`, 실제 Tomcat에서는 `a=null`이다.
7. **본문을 받지 않는 쓰기 API는 폼 본문이 깨져 있어도 처리한다.** 이 API는 지금도 본문을 읽지 않고, JSON 본문은 깨져 있어도 처리한다. 폼만 `FormContentFilter`가 인증 전에 읽다가 실패해 거절됐다. **이 동작은 2026-12-06 사람 결정으로 받아들였다.** 비교한 안은 이 동작을 받아들이기, B에 인증 뒤 폼 `415` 인터셉터 더하기, A로 돌아가기였다(Rationale "비교표에 넣지 않은 안").
   - 대상은 9개다. 8개는 2026-12-05 `0331cb7b`의 실행한 앱에서 찾고 `46faffe2`와 `origin/main` `20cdeab2`의 컨트롤러에서 다시 확인했다. AI 추천 끄기는 PR #330 머지(`origin/main` `6d8b60bd`)로 더해졌다.

     | API | 처리 결과 |
     |---|---|
     | `PUT /api/v1/events/{eventId}/cancellation` | 행사 취소. 되돌릴 수 없다([03](../../api/03_events.md) §5.5) |
     | `DELETE /api/v1/events/{eventId}` | 행사 삭제([03](../../api/03_events.md) §5.6) |
     | `DELETE /api/v1/comments/{commentId}` | 댓글 삭제([10](../../api/10_event_comments.md)) |
     | `DELETE /api/v1/me/artist-profile`, `DELETE /api/v1/me/event-partner-profile` | 프로필 삭제([09](../../api/09_artist_profile.md), [05](../../api/05_event_partner_profile.md)) |
     | `DELETE /api/v1/me/artist-schedules/{artistScheduleId}` | 일정 삭제([11](../../api/11_artist_schedules.md)) |
     | `DELETE /api/v1/me/external-accounts/{externalAccountId}` | 외부 계정 연결 해제([06](../../api/06_external_accounts.md)) |
     | `PUT /api/v1/me/identity-verification/attempts/{identityVerificationId}/completion` | 본인확인 완료 처리([08](../../api/08_identity_verification.md)) |
     | `DELETE /api/v1/me/ai-recommendation` | AI 추천 끄기(AI 분석 동의 철회, `204`. [13](../../api/13_ai_recommendation_settings.md)) |

   - 처리하게 되는 요청: Tomcat에 직접 도착하면 잘못 인코딩한 폼, chunked로 상한을 넘은 폼, 깨진 전송의 폼이다. nginx 뒤에서는 잘못 인코딩한 폼만 남는다(Decision 3).
   - 받아들이는 이유:
     1. 요청의 뜻은 메서드와 경로에 있다. 이 API는 어떤 본문도 읽지 않으므로 깨진 본문이 처리 결과를 바꾸지 않는다.
     2. 인증·인가, 계정별 요청 한도(한도가 붙은 API), 시연 서버 쓰기 차단(`403 DEMO_WRITE_NOT_ALLOWED`, [identity_verification/00](../identity_verification/00_mvp_sandbox_identity_verification.md). 모든 쓰기 API의 공통 차단은 NSU-158이 만든다)은 빈 본문으로 보낸 요청과 똑같이 적용된다. 토큰은 `Authorization: Bearer`로만 받으므로 다른 사이트의 폼이 이 요청을 대신 보낼 수 없다([authentication/00](../authentication/00_csrf_protection_for_bearer_api.md)). 같은 토큰으로 빈 본문을 보내도 같은 처리이므로 새 권한이 생기지 않는다.
     3. 지금의 거절은 필터 순서가 만든 부작용이다. 같은 API에 깨진 전송의 JSON(둘째 표)이나 상한을 넘은 chunked JSON([00 공통 규칙 §12](../../api/00_conventions.md))을 보내면 지금도 처리한다.
     4. 거절을 남기려면 인증 전에 본문을 읽거나(A), 인증 뒤에 폼 `Content-Type`을 거절하는 새 장치를 두어야 한다. 앞의 것은 이 ADR이 없애려는 인증 전 해석이다. 뒤의 것은 지금 처리되는 정상 폼도 거절하면서 깨진 JSON은 여전히 처리한다.
   - 비용과 추적: 본인확인 완료에 깨진 폼을 보내면 정상 요청처럼 계정별 요청 한도(`IDENTITY_VERIFICATION`) 1회를 쓰고, 시도가 만료 전 진행 중이면 PortOne 조회(`provider.lookup`, 연결 3초·읽기 5초 제한)까지 간다. 지금은 필터에서 끝나 둘 다 쓰지 않는다. 같은 토큰으로 빈 본문이나 JSON을 보내도 같은 비용이므로 새로 열리는 부하는 아니다. 다른 8개 API의 처리 경로에는 외부 HTTP 호출이 없다(2026-12-05 코드 확인). AI 추천 끄기는 계정별 요청 한도(`PROFILE`) 1회와 DB 잠금(대기 3초, 넘으면 `503 AI_RECOMMENDATION_BUSY`)만 쓰고, 계정 상태로 거절하지 않는다(`6d8b60bd`의 `AiRecommendationSettings#turnOff`). 처리된 요청의 완료 줄은 DEBUG다(Decision 5).
   - 롤백의 한계는 Consequences에 적었다.
8. 외부 데이터·서비스를 쓰지 않으므로 `public-api-scout`은 해당 없다.

## Context

### 원인

- `FormContentFilter`(Boot 기본으로 켜짐, 순서 -9900)는 Spring Security(-100)보다 먼저 `PUT`·`PATCH`·`DELETE`의 폼 본문을 읽고 해석한다. 지금 이 필터는 관리자 설정의 재정의 bean이고, 관리자 포트만 건너뛴다.
- 잘못된 퍼센트 인코딩이면 `FormHttpMessageConverter.read`가 `URLDecoder`의 `IllegalArgumentException`을 `HttpMessageNotReadableException`으로 감싸 던진다. `DispatcherServlet` 밖이라 MVC 예외 처리기가 받지 않는다.
- 예외가 필터 밖으로 나가 `RequestIdFilter`가 ERROR(`요청 처리 중 예외가 필터 밖으로 나왔다`)를 남기고 `sendError(500)`을 부른다. 원래 요청은 인증이 돌기 전에 실패했고, `/error` 디스패치에서는 Bearer 토큰 필터가 돌지 않는다. 그래서 `/error`는 익명 요청이 되어 `401`로 답한다.
- 그래서 **유효한 토큰을 보내도 `401`이다.** 이슈는 "토큰이 있으면 `500`"이라고 적었지만 실제 Tomcat에서는 `401`이었다(2026-12-05, `main` `0331cb7b`). `401`은 토큰 문제를 뜻하므로(00 §8) 틀린 신호다. 이 `/error`의 `401`은 2026-12-07 NSU-217([authentication/03](../authentication/03_error_dispatch_real_status.md))이 실제 상태로 바꿨다.

### 이 필터를 쓰는 곳은 없다

- `PUT`·`PATCH`·`DELETE` 핸들러는 JSON `@RequestBody`를 받거나, 본문을 받지 않거나, 업로드 multipart를 받는다(`PUT /api/v1/me/music/{musicId}/copyright-registration`). 폼 파라미터를 받는 핸들러가 없다(2026-12-05, 실행한 앱의 `RequestMappingHandlerMapping`으로 확인).
- `PUT`·`PATCH`·`DELETE`의 폼 값을 `getParameter`로 읽는 코드가 없다. 세 Security 체인 모두 CSRF를 꺼서 CSRF 폼 파라미터도 읽지 않는다.
- 프론트(`frontend/src`)에는 폼 인코딩 요청이 없다.

## Rationale

### 막는 방법

| 관점 | A. 파싱 실패만 `400`으로 바꾸는 재정의 필터 | B. 필터 끄기(채택) |
|---|---|---|
| 정확성 | 잘못 인코딩한 폼은 토큰과 관계없이 `400`(`ProblemDetail`), 완료 줄 1개. 본문을 받지 않는 쓰기 API는 깨진 폼이면 거절하고 깨진 JSON이면 처리한다. 처리 여부가 본문 형식에 따라 갈린다 | 토큰 없음 `401`, 로그인한 요청은 본문을 받는 API면 `415`, 받지 않는 API면 처리. 완료 줄 1개. 본문을 받지 않는 쓰기 API는 본문 형식과 관계없이 처리한다(Decision 7) |
| 이슈 목표 "`400`으로 답한다" | 맞는다 | 맞지 않는다(`401`·`415`). 이슈의 작업 범위는 B도 선택지로 둔다. AC의 "§8과 맞는 응답"은 맞는다 |
| 인증 순서(00 §8·§12) | "인증과 시연 서버 차단보다 먼저 `400`"이라는 새 예외가 생긴다. 폼 `413` 선행 예외는 남는다 | 일반 순서와 같아진다. 폼 `413` 선행 예외가 없어진다(00 테스트 기준 5가 바뀐다) |
| 보안 | 인증 전 폼 읽기·해석이 남는다. 익명 요청도 본문 해석 코드에 닿는다 | 인증 전 폼 해석 경로가 없어진다. 본문을 받지 않는 쓰기 API가 깨진 폼에도 처리하지만, 같은 토큰으로 빈 본문을 보내도 같은 처리라 새 권한이 생기지 않는다 |
| 성능: 응답 시간 | 익명 요청도 폼 본문(최대 64KiB)을 다 읽고 해석한 뒤 답한다. 본문이 멈추면 읽기 시간 제한까지 응답이 없다(지금 필터의 측정값: 시간 제한 2초에서 첫 바이트 2,145ms. A도 인증 전에 본문을 읽으므로 같다고 본다. A로는 재지 않았다) | 인증 전에 본문을 읽지 않고 답한다(같은 조건의 익명 요청에서 첫 바이트 1ms) |
| 성능: 스레드·연결 점유 | 멈춘 본문은 읽기 시간 제한과, 응답 뒤 남은 본문을 버리는 시간 제한을 차례로 기다린다(측정: 연결 종료 4,293ms) | 남은 본문을 버리는 시간 제한 한 번이다(측정: 2,138ms). nginx 뒤에서는 멈춘 본문이 앱에 닿지 않아 두 안의 차이가 없다 |
| 성능: 외부 호출 대기·재시도 비용 | 깨진 폼은 필터에서 끝나 외부 호출과 요청 한도를 쓰지 않는다 | 본인확인 완료에 온 깨진 폼은 정상 요청처럼 요청 한도 1회와 PortOne 조회(연결 3초·읽기 5초 제한, 장애면 그만큼 대기)를 쓴다. 같은 토큰의 빈 본문 요청과 같은 비용이다. 다른 8개 API는 외부 호출이 없다. 클라이언트 재시도 규칙은 두 안 모두 바뀌지 않는다 |
| 메모리 | 요청마다 본문 문자열과 파라미터 map을 만든다 | 만들지 않는다. 읽지 않은 chunked 본문은 JSON과 같이 다룬다(00 Decision 2) |
| 확장성 | 차이 작음(요청당 64KiB로 묶인다). 프록시 없이 멈춘 본문이 몰리면 스레드를 B보다 두 배 오래 잡는다 | 차이 작음 |
| 운영 부담 | `FormContentFilter`의 내부 동작에 기대는 필터를 두고 관리자 포트 건너뛰기와 합친다. Spring을 올릴 때 확인한다 | 설정 한 줄과 재정의 bean 삭제 |
| UX | 정상 클라이언트 영향 없음. 잘못 보낸 클라이언트는 `400 "Failed to read request"` | 정상 클라이언트 영향 없음. 잘못 보낸 클라이언트는 `415`의 `detail`로 형식이 틀렸음을 안다. 토큰이 없으면 `401` |
| 검증 | 시제품으로 응답과 로그만 확인했다. 관리자 포트 재정의를 끈 상태라 관리자 포트와 전체 테스트는 확인하지 않았다 | 필터를 끈 상태로 전체 테스트 4,185개를 돌렸다(`0331cb7b`). 실패 8개 중 1개는 의도한 변경(00 테스트 기준 5)이고, 7개는 `EventRegistrationTimeoutIntegrationTest`의 컨텍스트 로드 실패와 `MusicRegistrationConcurrencyIntegrationTest`의 Redis 연결 실패이고, 이 두 클래스는 다시 돌리면 통과한다. 깨진 전송(둘째 표)과 nginx 경로도 실제로 보냈다 |
| 구현량 | 필터와 테스트 | 설정, bean 삭제, 테스트 |

B를 고른다.

1. 피해: 두 안 모두 ERROR 로그와 로그인한 사용자의 잘못된 `401`을 없앤다. B는 인증 전 폼 해석 자체를 없애므로, 그 필터에서 나는 같은 종류의 해석 오류를 함께 막는다. 본문을 받지 않는 쓰기 API의 처리도 본문 형식과 관계없이 같아진다.
2. 성능·메모리·UX: 익명 요청의 폼 본문을 읽지 않는다. 멈춘 본문에도 바로 답하고 연결을 절반만 잡는다. `415`는 원인(지원하지 않는 형식)을 알려 준다.
3. 검증: 전체 테스트와 실제 Tomcat·nginx 전송으로 영향 범위를 확인했다.
4. 부담: 새 코드가 없다.

대가는 두 가지다. 이슈 목표의 `400`은 이 요청에서 `401`·`415`가 된다. 본문을 받지 않는 쓰기 API는 깨진 폼에도 처리한다(Decision 7, 2026-12-06 사람 결정으로 받아들였다).

### 비교표에 넣지 않은 안

- 폼 `PUT`·`PATCH`·`DELETE`를 인증 전에 `415`로 거절: 인증 전 판정이 새로 생기고, 지금 `401`인 정상 폼의 익명 요청까지 바뀐다.
- 필터 밖으로 나간 예외를 `RequestIdFilter`의 클라이언트 오류로 분류하거나 Tomcat의 파라미터 오류로 바꿔 던지기: 응답이 서블릿 오류 처리를 거쳐 `/error`로 가므로 `400`이 되지 않고 `401`이 된다. NSU-217 뒤로는 `400`이 되지만, 인증 전에 폼 본문을 해석하는 일은 남는다.
- `RequestBodyLimitFilter`가 이 예외를 잡아 `400`을 쓰기: 본문 크기 필터가 형식 오류까지 맡고, 인증 전 폼 해석은 남는다.
- `/error`의 `401`을 바꾸기: 인증·인가 설정을 바꾸는 일이라 이 이슈의 범위 밖이다(머리말). 2026-12-07 NSU-217이 [authentication/03](../authentication/03_error_dispatch_real_status.md)에서 바꿨다.
- 인증 뒤에 폼 `Content-Type`의 `PUT`·`PATCH`·`DELETE`를 `415`로 거절하는 인터셉터: Decision 7의 거절을 남기는 방법이다. 지금 처리되는 정상 폼 요청까지 거절하게 되고, 깨진 JSON은 여전히 처리한다. Decision 7 사람 결정에서 A와 함께 비교했고 채택하지 않았다(2026-12-06).

## 계약 검토

`api-and-interface-design` 기준으로 `docs/api` 초안과 이 ADR이 바꾸는 관찰되는 동작을 검토했다(2026-12-05, HIGH 재검토 포함).

| 항목 | 결과 |
|---|---|
| 관찰되는 동작의 변화 | 상태 코드와 처리 여부의 변화는 Decision 3의 세 표에 적었다. JSON·업로드 multipart·본문 없는 요청의 상태 코드, 본문, 헤더는 바뀌지 않는다 |
| 지금 동작에 기대는 클라이언트(Hyrum's Law) | 바뀌는 것은 폼을 보낸 `PUT`·`PATCH`·`DELETE` 요청뿐이다. 우리 클라이언트는 이 형식을 보내지 않는다(`frontend/src`, 2026-12-05 확인). 지금의 `401`·`413`에 기대는 쪽은 깨진 폼을 보내는 클라이언트뿐이고, 그 요청은 Decision 7대로 처리된다 |
| breaking change 여부 | 정상 클라이언트에는 아니라고 판단한다. 다만 본문을 받지 않는 쓰기 API가 거절하던 요청을 처리하게 되므로(Decision 7) 사람 결정을 받았고(2026-12-06), 상태 코드 변화와 함께 PR 특이사항으로 올린다 |
| 규칙의 수 | 예외를 늘리지 않고 줄인다. "폼 본문은 multipart가 아닌 다른 지원하지 않는 `Content-Type`과 같다"가 되고, 폼만의 `413` 선행 예외가 없어진다 |
| 오류 형식 | `401`은 ADR-007의 `{code, message}`, `415`는 00 §8의 Spring MVC 표준 4xx(`ProblemDetail`)다. 새 코드와 새 형식이 없다. `415`의 `detail`은 요청의 `Content-Type`만 되돌려 주고 폼 본문의 이름과 값은 넣지 않는다. 본문을 받는 API에 잘못된 chunk로 온 요청의 Boot 기본 오류 본문은 지금 JSON과 같은 기존 동작이다(Consequences) |
| 재시도·멱등성 | 처리 규칙은 그대로다. 행사 취소는 다시 보내도 `200`이고, 삭제를 다시 보내면 각 계약(예: 03 §5.6)대로 답한다. 깨진 폼으로 보낸 요청도 같은 규칙을 따른다 |

검토하며 00 §8·§12 초안을 고쳤다. "JSON을 받는 API"를 "본문을 받는 API"로 넓혔고(업로드 `PUT`도 `415`인 것을 실제 Tomcat에서 확인), "폼을 받지 않는 API"라는 표현은 폼을 받는 API가 있는 것처럼 읽혀 "이 형식의 본문을 받는 API가 없다"로 바꿨다.

HIGH 재검토에서는 PR #330(같은 파일의 태그 이름 한 줄을 고침)이 머지되기를 기다렸다. 2026-12-05 #330 머지(`6d8b60bd`) 뒤 main을 병합했고 충돌은 없었다. 그때 §12의 폼 문장에 "본문을 받지 않는 API는 본문을 무시하고 처리한다"를 더해 §8과 맞췄다.

## Consequences

- 토큰 없이 보낸 잘못된 `PUT`·`PATCH`·`DELETE` 폼 본문은 ERROR 로그를 남기지 않는다. 장치는 하나다. 실행 중인 서버의 어느 필터 체인에도 `FormContentFilter`가 없다(테스트 기준 9). 로그인한 요청이 받던 잘못된 `401`도 없어진다.
  - 장치의 경계: 테스트 기준 9는 서블릿 필터 등록과 Security 체인에 놓인 `FormContentFilter` 타입을 본다. 다른 필터가 안에서 이 필터를 만들어 부르거나, 필터가 직접 폼 본문을 해석하는 코드는 잡지 못한다. 그런 코드를 더하는 변경은 코드 리뷰가 맡는다.
- 공개 포트의 관리자 경로에 보낸 잘못된 폼은 `401`과 ERROR 대신 본문 없는 `404`가 된다. 지금 응답은 [12](../../api/12_admin_artist_view.md) §1.1(공개 포트의 관리자 경로는 모두 본문 없는 `404`)에 어긋난다.
- `POST` 폼과 쿼리의 잘못된 인코딩은 [00](00_request_body_size_limit.md) Decision 4의 범위이고 바꾸지 않는다. 확인(2026-12-05, 실제 Tomcat): 토큰 없이 잘못 인코딩한 폼 `POST`를 `/api/v1/events`, OAuth 인가·callback 경로, 로그아웃, OAuth 결과 경로에 보내면 `401` 또는 `400`이고 ERROR·WARN이 없다.
- **본문을 받지 않는 쓰기 API는 폼 본문이 깨져 있어도 처리한다**(Decision 7, 2026-12-06 사람 결정으로 받아들였다). 지금의 `401`은 이 결함의 부작용이었다. 이 API는 어떤 본문도 읽지 않는다. 인증·인가와 계정별 요청 한도는 그대로 적용된다.
- 롤백: 설정 한 줄과 재정의 bean을 되돌리면 동작이 돌아온다. 데이터 마이그레이션은 없다. 필터를 끈 동안 처리한 요청의 결과(행사 취소, 삭제 등)는 롤백해도 남는다.
- `Content-Type`이 매핑의 `consumes`와 맞아 본문을 읽는 API에 잘못된 chunk로 온 요청은 폼·JSON 모두 Tomcat이 `400`을 정하고, `/error`가 Boot 기본 오류 본문(`timestamp`, `status`, `error`, `path`)을 쓰며, `GlobalExceptionHandler`의 WARN 1줄이 남는다. 이 상태 코드는 측정한 경로(프로필 `PUT`, 2026-12-05 확인)에만 건다. `consumes`와 맞지 않는 요청은 본문을 읽기 전에 `415`가 되므로 이 규칙에 들지 않는다(Decision 3). 이 본문은 00 §8의 형식과 다르지만 nginx 뒤에서는 앱에 닿지 않으므로 이 ADR에서 고치지 않는다.
- nginx 전제: 깨진 전송이 앱에 닿지 않는다는 것(Decision 3)은 배포 nginx가 `proxy_request_buffering on`([00](00_request_body_size_limit.md) Decision 9)을 지킬 때다. 끄면 깨진 전송의 폼도 본문을 받지 않는 쓰기 API에서 처리된다. JSON은 지금도 그렇다. 시연 환경 설계(NSU-150, PR #342)도 nginx를 앞에 두므로, 그 설정이 이 값을 끄지 않아야 한다.
- 정상 클라이언트의 요청과 응답은 바뀌지 않는다. 바뀌는 것은 폼을 보낸 `PUT`·`PATCH`·`DELETE` 요청이다(Decision 3).
- 속성을 환경 변수(`SPRING_MVC_FORMCONTENT_FILTER_ENABLED=true`)로 다시 켜면 이전 동작이 돌아온다. 본문을 받지 않는 쓰기 API의 거절도 함께 돌아온다. 관리자 포트용 재정의도 없으므로 관리자 포트에서는 잘못 인코딩한 폼이 `500`이 된다. 크기 상한 `413`은 `RequestBodyLimitFilter`가 그대로 지킨다. 이 한계는 `config/web.properties`에 `shortcut:` 주석으로 남긴다.
- PR 특이사항: 설정 파일 변경, Decision 3의 상태 코드 변경, Decision 7의 처리 변화(2026-12-06 사람 결정으로 받아들임). 강석윤 님 파일은 고치지 않는다.

## Excluded

- 속성 기동 검증(`FormPostSizeValidation`과 같은 방식): [00](00_request_body_size_limit.md) Decision 8의 기동 검증은 설정 하나가 크기 상한을 풀기 때문에 둔다. 이 속성을 다시 켜면 돌아오는 것은 로그·상태 결함과 인증 전 폼 해석이고, 크기 상한은 `RequestBodyLimitFilter`가 그대로 지킨다. 저장소 설정은 테스트 기준 9가 지킨다. 환경 변수로 다시 켜는 경우는 한계로 둔다(Consequences).
- 관리자 포트용 재정의 남기기: 속성이 `false`면 만들어지지 않는다.
- 폼을 받는 API의 계약: 지금 그런 API가 없다. 받는 방법만 Decision 6에 적었다.

## Reused

- Spring Boot 속성 `spring.mvc.formcontent.filter.enabled`(Context7의 Spring Boot 문서: `FormContentFilter` 사용 여부, 기본 `true`)
- 응답: `401`은 `JsonAuthenticationEntryPoint`, `415`는 Spring MVC의 `ProblemDetail`(00 §8 예외), `413`은 `RequestBodyLimitFilter`의 `Content-Length` 검사
- 설정 파일 `config/web.properties`
- 테스트: `RawSocket`, `RequestBodyLimitTomcatIntegrationTest`의 실제 Tomcat 구성, `AdminRealServerIntegrationTest`의 폼 본문 테스트와 `TomcatWebServer` 접근
- 테스트 기준 9에 `ServletContextInitializerBeans`(같은 저장소의 필터 순서 테스트)를 쓰지 않는다. `ServletContext#addFilter`로 더한 필터가 빠진다.
- 테스트 기준 12의 판정: Spring MVC의 `HandlerMethodArgumentResolverComposite`와 같은 방식(등록 순서에서 처음 `supportsParameter`가 참인 resolver)
- 새 클래스·의존성은 없다. Boot 설정 하나로 된다.

## 구현 메모

- `backend/src/main/resources/config/web.properties`에 속성과 이유 주석을 더하고, 위 한계를 `# shortcut:` 주석으로 적는다. 다시 볼 시점은 "`PUT`·`PATCH`·`DELETE` 폼 API가 필요해질 때"다.
- `AdminSecurityConfig#formContentFilter`와 안 쓰게 되는 import(`OrderedFormContentFilter`, `ConditionalOnBooleanProperty`, `RequestMatcher`)를 지운다.
- `RequestBodyLimitFilter` 클래스 주석의 `FormContentFilter` 언급과 `AdminRealServerIntegrationTest`의 잘못 인코딩 폼 테스트 설명을 고친다.
- `RequestBodyLimitTomcatIntegrationTest#토큰_없이_보호_경로에_PUT_폼_본문을_chunked로_초과해_보내면_Security보다_먼저_413이다`는 `401`을 기대하도록 바꾼다.
- `GlobalExceptionHandler`는 고치지 않는다.
- 테스트 기준 9는 bean 타입 조회로 쓰지 않는다. `FilterRegistrationBean` 안에서 만든 필터와 `ServletContext#addFilter`로 더한 필터는 bean 타입 조회에 나오지 않는다(2026-12-05 실제 Tomcat에서 확인). `TomcatWebServer` 컨텍스트의 `findFilterDefs()`에서 필터 인스턴스(`FilterDef#getFilter()`, 없으면 `getFilterClass()`)를 보고, 모든 `SecurityFilterChain#getFilters()`를 함께 본다.
- 테스트 기준 10·11·13은 raw 소켓으로 보낸다. 13의 (f)만 서버 읽기 시간 제한(`server.tomcat.connection-timeout`)을 짧게(예: 2초) 둔 별도 테스트 구성에서 보낸다. 이 요청은 그 시간 제한만큼 기다린다. 덜 보내고 멈춘 요청은 상태 줄을 읽은 뒤 클라이언트가 소켓을 닫는다. 연결 시간 제한을 기다리지 않으므로 테스트 시간이 늘지 않는다.
- 테스트 기준 12는 새 통합 테스트(예: `WriteMappingParameterBindingIntegrationTest`)다. `RequestMappingHandlerMapping#getHandlerMethods()`에서 `com.nsu.capstone`의 매핑을 고르고, 인자마다 `RequestMappingHandlerAdapter#getArgumentResolvers()`를 순서대로 돌며 처음 `supportsParameter`가 참인 resolver를 본다. `@RequestBody` 인자는 `getMessageConverters()`의 `canRead(타입, APPLICATION_FORM_URLENCODED)`로 폼을 읽을 수 있는지 보고, 그렇다면 매핑의 `ConsumesRequestCondition`에 폼 타입이 있는지 본다. 판정은 함수 하나로 두고 실제 매핑과 표본 메서드에 함께 쓴다.
- 폼 `PUT`의 파라미터를 MockMvc로 확인하는 테스트를 쓰지 않는다(Decision 6).

## 테스트 기준

실제 Tomcat(`@SpringBootTest(webEnvironment = RANDOM_PORT)`)에 프록시 없이 raw 소켓으로 보낸다. 그래야 chunked 요청이 chunked로 도착한다. 로그는 완료 줄이 남은 뒤에 읽는다([00](00_request_body_size_limit.md) "테스트 기준"의 로그 읽기 방법). `400` 미만 응답의 완료 줄은 DEBUG이므로, 성공을 기대하는 기준(4, 11)은 응답과 저장 상태로 판정하고, 완료 줄로 로그 읽기 시점을 맞출 때만 테스트에서 `RequestIdFilter` 로거를 DEBUG로 둔다.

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
| 10 | 토큰 없이 보호 경로 `PUT /api/v1/events/{eventId}/cancellation`에 깨진 전송의 폼: (a) 잘못된 chunk 크기 (b) 덜 보내고 보내기를 끝냄 (c) 덜 보내고 멈춤 | `401 AUTHENTICATION_REQUIRED`, ERROR·WARN 없음, 완료 줄 정확히 1개, 행사가 `OPEN` 그대로. (c)는 본문을 더 보내지 않은 채 상태 줄을 받는다(연결 시간 제한을 기다리지 않는다) |
| 11 | 행사 소유자 토큰으로 `PUT /api/v1/events/{eventId}/cancellation`에 폼 (a) `a=%zz` (b) chunked 65,537바이트 (c) `Content-Length` 65,537바이트 (d) 잘못된 chunk 크기 (e) 덜 보내고 보내기를 끝냄 (f) 덜 보내고 멈춤. 요청마다 새 행사 | (a)(b)(d)(e)(f) `200`, 저장된 행사가 `CANCELLED`, ERROR·WARN 없음. (f)는 본문을 더 보내지 않은 채 응답을 받는다. (c) `413 REQUEST_BODY_TOO_LARGE`, 행사가 `OPEN` 그대로 |
| 12 | (요청 없음) 우리 코드(`com.nsu.capstone`)의 `PUT`·`PATCH`·`DELETE` 매핑의 모든 인자. 메서드 조건이 없는 매핑은 넣고, `consumes`가 비어 있지 않고 모든 항목이 부정(`!`)이 아닌 multipart 타입인 매핑은 뺀다 | 인자마다 `RequestMappingHandlerAdapter#getArgumentResolvers()` 순서에서 처음 지원하는 resolver가 허용 목록에 있다. 목록: 경로 변수(`PathVariableMethodArgumentResolver`), `@RequestBody`(`RequestResponseBodyMethodProcessor`), `@AuthenticationPrincipal`(`AuthenticationPrincipalArgumentResolver`), `@ArrivalTime`(`ArrivalTimeArgumentResolver`). 매핑 예외 목록은 비어 있다. 같은 판정에 표본 메서드(컨트롤러로 등록하지 않는다)를 넣으면 `@RequestParam`을 받는 `PUT`, `Pageable`을 받는 `DELETE`, `HttpServletRequest`를 받는 `PATCH`, `consumes` 없이 `@RequestPart`와 `@RequestParam`을 받는 `PUT`은 위반이고, `consumes`가 `multipart/form-data`뿐인 `PUT`은 빠진다. 또한 `@RequestBody` 인자는 어댑터의 메시지 변환기 가운데 하나라도 그 타입을 `application/x-www-form-urlencoded`로 읽을 수 있으면(`canRead`) 매핑의 `consumes`에 `application/x-www-form-urlencoded`가 부정이 아닌 그대로의 값으로 있어야 한다. 표본: `consumes` 없이 `@RequestBody MultiValueMap<String, String>`을 받는 `PUT`은 위반, 같은 인자에 `consumes`로 폼 타입을 둔 `PUT`은 통과 |
| 13 | 프로필이 없는 EVENT_PARTNER 토큰으로 `PUT /api/v1/me/event-partner-profile`에 깨진 전송의 폼: (a) 잘못된 chunk 크기 (b) 덜 보내고 보내기를 끝냄 (c) 본문 일부를 보낸 뒤 멈춤 (d) 헤더만 보내고 본문 없이 보내기를 끝냄. ARTIST 토큰으로 업로드 `PUT /api/v1/me/music/{musicId}/copyright-registration`에 (e) 폼 헤더만 보내고 본문 없이 멈춤. 다시 프로필 `PUT`에 (f) 양수 `Content-Length`의 폼 헤더만 보내고 본문 없이 송신을 열어 둠(서버 읽기 시간 제한을 짧게 둔 구성) | 모두 처리하지 않는다(프로필이 생기지 않는다), ERROR 없음. 상태 코드는 측정했거나 헤더로 정해지는 조건에만 건다: (a) `400`, (b)(c) `415`(`ProblemDetail`)와 WARN 없음, (e) `415`. (d)(f)는 상태 코드와 응답 시간을 정하지 않는다. (f)는 서버가 읽기 시간 제한으로 요청을 끝낸 뒤(응답 또는 연결 종료) 프로필이 생기지 않았음을 확인한다. (c)(e)는 본문을 더 보내지 않은 채 응답을 받는다 |

로그인에 보내는 잘못 인코딩한 폼 `POST`의 `400`(00 테스트 기준 7)은 그대로 통과해야 한다.

- 고치기 전에 실패하는 기준: 1~6, 8의 공개 포트, 9, 10, 11의 (a)(b)(d)(e)(f), 13의 (a)(b)(c)(e). 13의 (d)(f)는 고치기 전에도 통과할 수 있다. 7, 8의 관리자 포트, 11의 (c), 12는 고치기 전에도 통과하는 회귀 고정이다. 12는 표본 판정으로 판정 자체를 검사한다.
- 12의 허용 목록은 지금 대상 매핑이 실제로 쓰는 방식이다(2026-12-05 `0331cb7b`의 실행한 앱에서 확인. `46faffe2`와 `origin/main` `20cdeab2`의 `PUT`·`PATCH`·`DELETE` 매핑은 같다). 지금 빠지는 매핑은 `PUT /api/v1/me/music/{musicId}/copyright-registration` 하나다. PR #330 머지(`6d8b60bd`)로 더해진 AI 추천 설정의 `PUT`(`@RequestBody` 레코드)과 `DELETE`(`@AuthenticationPrincipal`만)도 허용 목록 안이다. `MultipartEndpointCoverageIntegrationTest`의 판정(multipart를 하나라도 받으면 참)은 쓰지 않는다. `consumes` 없이 파일 파트를 받는 매핑은 일반 폼도 받기 때문이다.
- 12의 경계: 인자를 거치지 않고 요청 파라미터를 읽는 코드(필터, 인터셉터, `RequestContextHolder`)는 잡지 못한다. 그런 코드를 더하는 변경은 코드 리뷰가 맡는다. 필터를 끈 뒤에는 이런 코드도 `PUT`·`PATCH`·`DELETE`의 폼 본문을 읽지 못하고 값만 빈다(Tomcat은 `POST`의 폼 본문만 파라미터로 푼다).
- [00](00_request_body_size_limit.md)의 로그 검사(테스트 기준 12)에 든 익명 `PUT` 폼 chunked 요청은 이제 `401`이다. ERROR·WARN이 없다는 검사는 그대로 통과해야 한다.

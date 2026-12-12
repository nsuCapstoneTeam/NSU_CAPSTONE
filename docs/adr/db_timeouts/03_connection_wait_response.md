# ADR: DB 연결 대기 실패의 응답(`503 SERVER_BUSY` + `Retry-After: 1`)

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-09** (NSU-226 설계 세션, 김동엽). Linear priority가 비어 있어 설계 후보 경쟁(architect)은 생략했다. 원인은 diagnosing-bugs 실측(Context)으로 확정했다. "풀 고갈 응답을 `503` + `Retry-After`로 통일"은 사람이 정했다(2026-12-07, [db_timeouts/01](01_connection_wait_timeout.md) Decision 7 A). 처리 자리, 보안 필터, `Retry-After` 값, 곡 경로의 기존 감싸기, 커밋 뒤 실패, 로그, code 이름은 아래 비교표로 정했다
- 관련: [db_timeouts/00](00_statement_and_socket_timeout.md), [db_timeouts/01](01_connection_wait_timeout.md), [00 공통 규칙 §8·§10.1](../../api/00_conventions.md#8-에러-형식), [logging/00](../logging/00_structured_logs_and_request_id.md) Decision 7, [logging/01](../logging/01_server_error_exception_log.md), [music_upload/04 §5](../music_upload/04_music_upload_write_path.md), [music_upload/08](../music_upload/08_own_music_list.md), [event_management/06](../event_management/06_private_event_access_policy.md), [identity_verification/00](../identity_verification/00_mvp_sandbox_identity_verification.md), [API 02](../../api/02_recommendation_trust_and_new_artist.md), [API 03](../../api/03_events.md), [API 04](../../api/04_music.md), [API 07](../../api/07_auth_tokens.md), [API 12](../../api/12_admin_artist_view.md). db_timeouts/02(NSU-228, 연결 대기 실패 뒤 상태 정리)는 아직 main에 없다
- 이슈: NSU-226(GitHub #377). 범위 밖: NSU-175(풀 크기, 풀 지표), NSU-228(연결 대기 실패 뒤 상태 정리), 프론트 문구(이성범 님에게 요청, Rationale "화면 영향")
- 확인한 버전: Spring Boot 4.1.1, Spring Framework 7.0.9, HikariCP 7.0.2, pgjdbc 42.7.13, PostgreSQL 18. 예외 처리기를 고르는 순서는 Spring 7.0.9 소스 jar(`ExceptionHandlerExceptionResolver`, `ExceptionHandlerMethodResolver`)와 Context7(Spring Framework 문서의 예외 처리 절)로 확인했다. `SQLTransientConnectionException`이 나는 자리는 Hikari 7.0.2 소스 jar로 확인했다. 응답과 시간은 Testcontainers 실측(Context)이다

## Decision

1. **DB 연결 대기 상한(약 1초)을 넘긴 실패는 경로와 단계에 상관없이 `503 SERVER_BUSY`와 `Retry-After: 1`로 답한다.**
   - 판정: 예외의 원인 사슬(바깥 예외에서 `getCause()`로 따라간 예외들) 어디에든 `java.sql.SQLTransientConnectionException`이 있으면 연결 대기 실패다. 근거는 Context "판정"에 있다.
   - 본문은 공통 에러 형식([00 §8](../../api/00_conventions.md#8-에러-형식))이고 `ErrorCode.SERVER_BUSY`로 만든다. 요청의 `Accept`와 상관없이 JSON이다.
   - 기능 예외(`BusinessException`)가 연결 대기 실패를 원인으로 품어도 `SERVER_BUSY`다. 지금은 추천 재확인(AI에 다시 보내기 전에 DB를 다시 읽기, `AiMusicSearch`)만 이렇다. 재확인이 자기 상한(설정값 `recommendation.ai.recheck-timeout`, 기본 2초. 마감이 가까우면 더 짧다)을 넘긴 실패는 지금처럼 `503 RECOMMENDATION_UNAVAILABLE`이다. 운영 값에서는 연결 대기 상한(1초)이 재확인 상한보다 짧아, 풀 고갈 중의 재확인은 `SERVER_BUSY`가 된다.
   - 기능별 `503`(`*_BUSY`, `*_UNAVAILABLE`)은 자기 원인(잠금 대기, 처리 자리 대기 등)에만 쓴다. 잠금 대기(`55P03`)와 교착(`40P01`)의 `*_BUSY`는 지금처럼 `Retry-After`가 없다.
   - 문장 상한(`57014`)과 응답 대기 상한 초과는 이 ADR이 바꾸지 않는다. 자기 code가 없는 경로는 그대로 `500`이다([db_timeouts/00](00_statement_and_socket_timeout.md) "응답은 `500`을 유지한다"). 이미 자기 code로 바꾸는 경로도 그대로다. 행사 등록의 `57014`는 `503 EVENT_REGISTRATION_UNAVAILABLE`, 본인확인 확정의 `QueryTimeoutException`은 `503 IDENTITY_VERIFICATION_UNAVAILABLE`이고 `Retry-After`가 없다(db_timeouts/00 Decision 2의 표). 차이는 Rationale "`503`과 `500`"에 있다.
   - 응답을 보내기 시작한(commit) 뒤의 실패는 응답을 바꿀 수 없다(logging/00 Decision 7-6). 지금 응답을 흘려 보내는(streaming) API는 없다.
   - 브라우저를 옮기는 OAuth 콜백은 이 규칙 밖이다. 지금처럼 실패 결과(`OAUTH_AUTHENTICATION_FAILED`)를 저장하고 결과 화면으로 보낸다. NSU-228도 바꾸지 않는다(db_timeouts/02 Excluded).

2. **처리 자리는 새 전역 처리기 하나다.**
   - `ConnectionWaitFailureHandler`(`@RestControllerAdvice`, `@Order(Ordered.HIGHEST_PRECEDENCE)`)가 `@ExceptionHandler(SQLTransientConnectionException.class)`로 받는다.
   - Spring 7.0.9는 처리기 묶음(advice)을 순서대로 본다. 바깥 예외나 그 원인 중 하나라도 맞는 처리기가 있는 첫 묶음을 쓴다. 그래서 이 처리기가 `GlobalExceptionHandler`의 모든 처리기(`BusinessException`·`Exception` 처리기 포함)보다 먼저 골라진다.
   - `GlobalExceptionHandler`는 고치지 않는다.
   - 판별, 로그, `Retry-After` 값은 `ConnectionWaitFailure` 한 곳에 둔다. 처리기에 닿지 않는 보안 필터도 이것을 쓴다(Decision 3).
   - `503`은 `ErrorCode`로 낸다. logging/01 Decision 5가 Spring 표준 예외(`ErrorResponseException`·`ResponseStatusException` 포함)의 5xx를 `500`으로 바꾸기 때문이다. 처리기는 표준 예외를 만들지 않고 `ErrorResponse.from(ErrorCode.SERVER_BUSY)`로 응답을 만든다.

3. **보안 필터는 처리기에 닿지 않으므로 같은 응답을 직접 쓴다.**
   - 탈퇴 확인(`WithdrawnAccountFilter`, [authentication/02](../authentication/02_account_withdrawal.md) D3): 인증한 요청마다 계정 행을 읽는다. DB 오류를 잡는 자리 맨 앞에서 연결 대기 실패를 가른다. 연결 대기 실패면 `ConnectionWaitFailure.log`로 남기고, `Retry-After: 1`과 `SERVER_BUSY` 본문을 직접 쓰고 끝낸다. 그 밖의 DB 오류는 지금처럼 `500`이다.
   - 시연 서버 쓰기 판정(`DemoWriteFilter`, [identity_verification/00](../identity_verification/00_mvp_sandbox_identity_verification.md) "공개 쓰기")은 DB를 읽지 않는다. 탈퇴 확인이 읽은 계정 행을 쓴다. **2026-12-12 바뀜:** 처음에는 이 필터가 계정을 읽어 연결 대기 분기를 여기에 두었다. #428(NSU-167)이 계정 조회를 탈퇴 확인으로 옮겨, 분기도 그쪽으로 옮겼다.
   - 예외를 던지지 않는 이유는 필터의 기존 주석과 같다. 던지면 `/error` 디스패치가 응답을 만든다. PR #362(NSU-217) 전에는 그 디스패치가 익명이라 `401`이 되어 화면이 다시 로그인을 안내했다. #362가 머지된 뒤로는 실제 상태(`500`)를 받지만, Spring Boot 기본 오류 응답이라 `SERVER_BUSY`와 `Retry-After`가 없다. 어느 쪽이든 응답을 직접 쓴다.
   - 관리자 키 조회와 접속기록 저장(`AdminSecurityConfig`)은 실패를 이미 `HandlerExceptionResolver`로 넘긴다. 새 처리기가 받으므로 코드는 그대로이고 주석만 고친다.
   - 로그인은 컨트롤러가 부른 `LoginService` 안에서 인증한다. 연결 대기 실패가 `InternalAuthenticationServiceException`에 싸여 처리기로 오고, 새 처리기가 원인 사슬로 받는다.

4. **`Retry-After`는 1초로 고정한다.**
   - 상수 `ConnectionWaitFailure.RETRY_AFTER_SECONDS = 1`에 `// shortcut: 측정 없이 연결 대기 상한과 같게 둔 값, NSU-175 풀 지표를 본 뒤 다시 본다`를 단다.
   - 연결 대기 상한 설정에서 계산하지 않는다. 그 값은 서버가 기다린 시간이지 풀이 비는 때가 아니다.
   - 되돌리기(db_timeouts/01 Decision 5)로 연결 대기 상한을 30초로 바꿔도 `Retry-After`는 상수라 1초 그대로다. 그동안 1초 뒤 다시 보낸 요청은 연결을 최대 30초 기다린다.
   - 프론트는 지금 `Retry-After`를 `429`에서만 읽는다. 자동으로 다시 보내는 화면(행사 등록, 곡 업로드)은 `5xx`면 1·2·4초 뒤에 다시 보낸다.

5. **곡 쓰기 두 경로의 기존 감싸기를 없앤다.**
   - 곡 업로드(`MusicUploads`)와 등록 정보 제출(`CopyrightRegistrations`)은 유스케이스 전체를 `MusicTransactions.unlessConnectionWaitEnds`로 감싸, 연결 대기 실패를 `503 MUSIC_UPLOAD_UNAVAILABLE`·`503 COPYRIGHT_REGISTRATION_BUSY`로 바꿨다(db_timeouts/01 Decision 4, music_upload/04 §5).
   - 이 감싸기는 원인을 버린다. 그대로 두면 새 처리기가 연결 대기 실패를 알아보지 못한다. 감싸기를 없애면 Decision 1의 공통 응답이 된다.
   - `MUSIC_UPLOAD_UNAVAILABLE`과 `COPYRIGHT_REGISTRATION_BUSY`는 자기 원인(처리 자리 대기, 쓰기 허가 대기 등)에 그대로 쓴다.
   - 곡 삭제(`MusicDeletions`, [music_upload/09](../music_upload/09_music_delete.md))도 같은 감싸기로 연결 대기 실패를 `503 MUSIC_DELETE_BUSY`로 바꿨다(#423). 같은 이유로 감싸기를 없앤다(2026-12-12). `MUSIC_DELETE_BUSY`는 쓰기 허가·잠금 대기 초과에만 남는다.
   - `unlessConnectionWaitEnds`는 서명과 동작을 그대로 둔다. 이 PR 뒤 운영 코드의 호출처는 없다. NSU-228이 AI 음원 등록(`RevisionTransitions`, HTTP 응답이 없는 백그라운드 작업)에 쓴다(db_timeouts/02 Decision 3). 판별만 `ConnectionWaitFailure.isCauseOf`로 옮긴다. javadoc에 "원인을 버리므로 HTTP 응답을 정하는 데 쓰지 않는다"를 적는다.

6. **커밋한 뒤의 연결 대기 실패도 같은 `503`이다. 이미 반영된 것은 계약이 경로마다 적는다.**
   - 행사 추천: 결과 저장을 커밋한 뒤 응답을 만들다 실패하면 결과는 저장되어 생성 횟수에 든다. 1분 안에 다시 보내면 앞선 검사(행사 상태, 생성 잠금)를 통과한 뒤 생성 횟수 검사에서 `429`다. 그사이 행사가 취소되는 등 앞선 검사에 걸리면 그 응답(예: `409 EVENT_CANCELLED`)이 먼저다([API 02 §5](../../api/02_recommendation_trust_and_new_artist.md)). db_timeouts/01이 적은 기존 동작과 같고 응답만 `500`에서 바뀐다.
   - Refresh Token 재발급: 이전 토큰을 지운 뒤 사용자 조회에서 실패한다. main에서는 다시 보내도 `401`이다([API 07](../../api/07_auth_tokens.md)). NSU-228이 머지되면 다시 보내 성공한다(db_timeouts/02).
   - 그 밖의 AC 경로는 반영하기 전에 실패하거나, 다시 보내도 결과가 같다. 행사 등록은 `Idempotency-Key`로, 곡 업로드는 같은 파일의 중복 확인으로 하나만 생긴다.
   - 위 목록은 경로를 다 세지 않는다. 모든 경로에 걸리는 규칙은 [00 §8](../../api/00_conventions.md#8-에러-형식)에 하나로 둔다. `SERVER_BUSY`는 "아무것도 반영되지 않았다"는 뜻이 아니고, `Retry-After`는 다시 보낼 수 있는 때이지 같은 요청을 반복해도 안전하다는 보장이 아니다. 다시 보내도 되는지는 그 API의 규칙(멱등 키, 일회용 값, 전체 교체)을 따른다.
   - 규칙만으로 알기 어려운 경로는 계약에 적는다. 작업물 고르기는 저장을 커밋한 뒤 계정을 다시 읽다 실패할 수 있어, 다시 보내기 전에 지금 선택을 조회한다([API 06 §8](../../api/06_external_accounts.md#8-작업물-고르기)). OAuth 결과 교환은 지금 결과 코드를 먼저 꺼내(일회용) 지운 뒤 사용자를 조회하므로, 같은 코드로 다시 보내면 `400 OAUTH_RESULT_INVALID`다. NSU-228(#388)이 머지되면 조회 뒤에 꺼내므로 다시 보내 성공할 수 있다. 머지 순서와 상관없이 맞도록, 프런트는 한 번 다시 보내고 `400`이면 OAuth를 처음부터 시작한다([artist-oauth-signup](../../api/artist-oauth-signup.md)). 계약의 그 줄은 NSU-228과 같은 줄이라 뒤에 머지하는 쪽이 맞춘다.

7. **로그는 원인으로 나눈다.**
   - 사슬에서 찾은 `SQLTransientConnectionException`에 원인이 없으면 WARN 한 줄이다. 풀에 기록된 최근 연결 오류가 없다는 뜻이고, 대개 풀이 찬 것이다. 문장에는 예외 클래스 이름 사슬만 넣는다. 스택과 예외 메시지는 남기지 않는다.
     - 예: `DB 연결 대기 상한을 넘겨 503으로 응답했다: CannotCreateTransactionException > JDBCConnectionException > SQLTransientConnectionException`
   - 원인이 있으면 ERROR와 스택이다(`log.error("DB 연결 대기 상한을 넘겼고 풀에 최근 연결 오류가 기록돼 있어 503으로 응답했다", e)`). Hikari는 풀이 기록한 마지막 연결 오류(`lastConnectionFailure`)를 원인으로 단다. 새 연결 만들기 실패(DB 꺼짐, 인증 실패, 네트워크 끊김)와 기존 연결의 검증 실패(`PoolBase.isConnectionDead`)가 모두 기록되고, 새 연결을 만드는 데 성공하면 지워진다. 그래서 로그 문장은 원인을 "생성 실패"로 단정하지 않는다. 스택의 원인 예외가 어느 쪽인지 보여 준다. 지금 `handleUnexpectedException`의 ERROR와 같은 수준이다.
   - 요청 하나의 연결 대기 실패는 처리기(또는 `WithdrawnAccountFilter`)가 한 번만 남긴다. 기능 코드가 실패를 로그로 남기고 다시 던지는 자리는 `ConnectionWaitFailure.isCauseOf`가 참이면 남기지 않고 그대로 던진다. 지금 그런 자리는 `AiMusicSearch.search`의 `catch (BusinessException)` 하나다(원인을 품은 기능 예외를 만드는 곳이 여기뿐이다, Context "판정"). 남기면 같은 요청에 최종 응답과 다른 code(`RECOMMENDATION_UNAVAILABLE`)의 ERROR와 스택이 함께 남는다. 다른 AI 검색 실패의 ERROR는 그대로다.
   - 풀 상태(사용 중, 기다리는 수)는 남기지 않는다. Hikari가 그 값을 예외 메시지에 넣지만, 예외 메시지는 로그에 나가지 않는다(logging/00 Decision 7-4). 풀 지표는 NSU-175다.

8. **code 이름은 `SERVER_BUSY`다.**
   - `ErrorCode`의 `RATE_LIMIT_UNAVAILABLE` 다음에 `SERVER_BUSY("SERVER_BUSY", HttpStatus.SERVICE_UNAVAILABLE, "지금은 요청을 처리할 수 없습니다. 잠시 후 다시 시도해 주세요.")`를 더한다.
   - `ErrorCode`는 강석윤 님 파일이라 구현 PR의 특이사항에 적는다.

## Context

### 진단(2026-12-08, diagnosing-bugs Phase 1~4)

풀의 연결을 모두 빌린 채(연결 대기 상한 1초, 운영 값) AC 경로를 불렀다. 탐침 시험은 커밋하지 않았다.

| 경로 | 계약 | 응답 | 시간 | 처리한 곳과 로그 |
|---|---|---|---|---|
| 행사 상세 | [API 03 §4](../../api/03_events.md) | `500 INTERNAL_SERVER_ERROR` | 1,013ms | `handleUnexpectedException`, ERROR와 스택 |
| 행사 추천 | [API 02 §5](../../api/02_recommendation_trust_and_new_artist.md) | `500` | 1,012ms | 같다 |
| 즉시 추천 | API 02 §8 | `500` | 1,011ms | 같다 |
| 곡 재생 주소(NSU-87) | API 02 §2.5 | `500` | 1,013ms | 같다 |
| 로그인 | [API 07 §3](../../api/07_auth_tokens.md) | `500` | 1,121ms | 같다 |
| 시연 서버 쓰기 판정(허용 계정의 행사 추천) | identity_verification/00 | `500` | 1,009ms | `DemoWriteFilter`가 직접 쓴다, ERROR |
| 곡 업로드, 등록 정보 제출 | [API 04](../../api/04_music.md) | `503 MUSIC_UPLOAD_UNAVAILABLE`, `503 COPYRIGHT_REGISTRATION_BUSY`. 요청 전부터 풀이 찼으면 시연 판정(검사 1-1)에서 `500` | (기존 시험 `MusicPoolExhaustionIntegrationTest`) | 감싸기(`unlessConnectionWaitEnds`) |

- 모든 응답에 `Retry-After`가 없다.
- 확정한 원인:
  - H1. 연결 대기 실패를 `503`으로 바꾸는 처리기가 없다. 그래서 `handleUnexpectedException`이 `500`을 낸다.
  - H2. `DemoWriteFilter`가 `DataAccessException`을 잡아 직접 `500`을 쓴다. 전역 처리기에 닿지 않는다.
  - H3. 곡 경로는 인자 하나짜리 `BusinessException(ErrorCode)`로 바꿔 `Retry-After`가 없다.
  - H5. 감싸는 예외가 층마다 달라, 공통은 뿌리의 `SQLTransientConnectionException`뿐이다. 그래서 원인 사슬로 가른다.
- 버린 가설 H4: 잠금 대기 처리기(`55P03`)가 고갈을 `503`으로 바꾼다. 잠금 처리기는 그 밖의 예외를 다시 던진다.

### 판정: `SQLTransientConnectionException`

- Hikari 7.0.2가 요청 스레드에 이 예외를 던지는 곳은 연결 대기 상한 초과(`HikariPool.createTimeoutException`) 하나다.
- 그 원인은 풀이 기록한 마지막 연결 오류(`PoolBase.lastConnectionFailure`)다. 새 연결 만들기 실패와 기존 연결 검증 실패(`isConnectionDead`)가 기록하고, 새 연결을 만드는 데 성공하면 지운다. 풀만 찼으면 원인이 없다. DB가 꺼졌으면 pgjdbc 예외(`PSQLException`)다.
- Hikari는 연결을 만드는 스레드에서도 같은 클래스를 만든다(`PoolBase.newConnection`, "DataSource returned null unexpectedly"). 이것은 요청 스레드에 대기 실패의 원인으로만 닿는다.
- pgjdbc 42.7.13은 이 예외를 만들지 않는다.
- 감싸는 예외는 경로마다 다르다.

| 경로 | 원인 사슬(바깥 → 안) |
|---|---|
| `@Transactional` 서비스(행사 상세, 행사 추천, 즉시 추천, 재생 주소 등) | `CannotCreateTransactionException` → `JDBCConnectionException` → `SQLTransientConnectionException` |
| 로그인 | `InternalAuthenticationServiceException` → `DataAccessResourceFailureException` → `JDBCConnectionException` → `SQLTransientConnectionException` |
| Spring JDBC(`JdbcClient`: 시연 서버 쓰기 판정, 관리자 키 조회) | `CannotGetJdbcConnectionException` → `SQLTransientConnectionException` |
| 추천 재확인 | `BusinessException(RECOMMENDATION_UNAVAILABLE)` → `ExecutionException` → `CannotCreateTransactionException` → … → `SQLTransientConnectionException`. `AiMusicSearch`가 `initCause`로 원인을 남긴다(운영 코드에서 유일하다) |

### 앞선 결정과의 관계

| 문서 | 관계 |
|---|---|
| db_timeouts/00 | 그대로다. 문장·응답 대기 상한 초과는 `500`이다. 이 ADR은 연결 대기만 다룬다 |
| db_timeouts/01 | Decision 7 A를 이 ADR이 실행한다. Decision 4(응답 코드를 바꾸지 않는다)의 응답 부분을 이 ADR이 대신한다. 1초 값과 예산은 그대로다 |
| db_timeouts/02(NSU-228) | 실패 뒤 상태 정리만 다룬다. 응답은 이 ADR을 따른다. NSU-228이 쓰는 `unlessConnectionWaitEnds`의 서명·동작은 그대로다 |
| music_upload/04 §5 | 곡 쓰기의 연결 대기 응답(`MUSIC_UPLOAD_UNAVAILABLE`·`COPYRIGHT_REGISTRATION_BUSY`)을 이 ADR이 대신한다 |
| music_upload/08 | 내 곡 목록의 "DB 오류(연결 대기 초과 포함)는 `500`"에서 연결 대기만 `503 SERVER_BUSY`로 바뀐다 |
| logging/01 | Decision 2(Spring 표준 예외의 5xx는 ERROR)와 Decision 5(그 응답은 `500`)는 그대로다. 연결 대기 실패는 표준 예외가 아니다. 지금은 "처리기가 따로 없는 예외"라 ERROR와 스택이다. 이 ADR은 전용 처리기를 두고, 원인 없는 고갈은 알려진 장애의 `503`처럼 WARN으로 남긴다("대상이 아닌 것"의 `BusinessException` 503과 같은 기준) |
| logging/00 | Decision 7-4(예외 메시지를 로그에 내보내지 않는다)와 7-6(응답을 보낸 뒤의 예외)을 지킨다 |
| event_management/06 | Decision 2(PRIVATE 행사와 없는 행사의 응답이 같다)를 지킨다. 상세 조회는 인증한 요청이면 탈퇴 확인이 계정 행을 읽을 때 한 번, 트랜잭션을 시작할 때 한 번 연결을 빌린다. 둘 다 행사를 읽기 전이다. 그래서 연결 대기 실패는 행사를 읽기 전이고, 있는 PRIVATE 행사와 없는 행사가 같은 `503`이다. 판정 조회의 예외를 거부로 바꾸는 자리(`EventAccess`)는 원인을 남기지 않으므로 그대로 `404`다 |

## Rationale

### `503`과 `500`: 연결 대기와 문장 상한

| 항목 | 연결 대기 상한 초과 → `503` | 문장·응답 대기 상한 초과 → `500` |
|---|---|---|
| 일어난 일 | 그 단계의 SQL을 하나도 보내지 못했다 | SQL을 보냈지만 상한 안에 끝나지 않았다 |
| 뜻 | 서버가 지금 바쁘다. 다른 요청이 연결을 돌려주면 풀린다 | 문장이 느리다(잠금 경합, 나쁜 실행 계획, DB 과부하). 고쳐야 할 쿼리일 수 있다 |
| 다시 보내면 | 대개 성공한다. 느린 문장을 되풀이하지 않는다 | 같은 문장이 또 느릴 수 있고 DB 부하가 커진다(db_timeouts/00 "응답은 `500`을 유지한다") |
| RFC 9110 | §15.6.4: 일시적 과부하로 처리할 수 없다. `Retry-After`로 기다릴 시간을 알릴 수 있다 | §15.6.1: 서버가 예상하지 못한 조건이다 |
| 로그 | 원인이 없으면 WARN, 있으면 ERROR(Decision 7) | ERROR와 스택(logging/01) |

- DB가 꺼진 경우도 연결 대기 실패다. Hikari가 새 연결을 만들지 못한 채 상한을 넘기기 때문이다. 이때도 `503`이 맞다. 서버가 지금 처리할 수 없고, DB가 돌아오면 풀린다. ERROR와 스택이 남아 장애는 드러난다(Decision 7).
- 지금 프론트의 자동 다시 보내기는 바뀌지 않는다. 행사 등록과 곡 업로드는 `5xx` 전체를 다시 보내고, 그 밖의 화면은 다시 보내지 않는다.

### 처리 자리 (Decision 2)

| 관점 | 가. 새 전역 처리기(권장) | 나. `handleUnexpectedException`에서 원인 사슬 판별 | 다. 경로마다 감싸기 | 라. `DataSource`에서 바꾸기 |
|---|---|---|---|---|
| 정확성 | 원인 사슬 어디에 있든 먼저 고른다. 기능 예외가 품은 경우(추천 재확인)도 받는다 | `BusinessException` 처리기가 먼저 골라져 재확인은 `RECOMMENDATION_UNAVAILABLE`로 남는다 | 감싸기를 빠뜨린 경로는 `500`이다. AC 경로만 여섯 곳이고 새 경로마다 더해야 한다 | 연결을 빌리는 모든 곳에서 바뀌어, HTTP가 없는 작업(AI 음원 등록, 정리 작업)도 HTTP용 예외를 받는다 |
| 보안 | 차이 없음(본문은 공통 형식이고 내부 정보가 없다) | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 실패 때만 원인 사슬을 한 번 훑는다. 평소는 차이 없음 | 차이 없음 | 차이 없음 | 연결을 빌릴 때마다 한 층을 더 지난다(작다) |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 새 경로는 할 일이 없다 | 새 경로는 할 일이 없다 | 경로가 늘수록 감싸기가 는다 | 새 경로는 할 일이 없다 |
| 운영 부담 | 규칙이 한 곳이다 | 한 곳이지만 강석윤 님 파일(`GlobalExceptionHandler`)을 고친다 | 규칙이 경로마다 흩어진다 | 데이터 접근 층에 HTTP 응답이 섞인다. NSU-228의 백그라운드 처리(연결 대기 실패를 세어 미루기)가 바뀐 예외를 다시 가려야 한다 |
| 사용자 경험 | 모든 경로가 같은 안내다 | 재확인만 다른 code다 | 빠진 경로는 `500` 안내다 | 같은 안내다 |
| 구현량 | 새 파일 둘 | 기존 처리기 한 곳 | 경로 수만큼 | `DataSource` 래퍼와 백그라운드 경로 수정 |

- 권장안이 이기는 관점: 정확성(재확인까지 받는 유일한 안), 운영 부담(규칙이 한 곳이고, 다른 사람 파일과 백그라운드 경로를 건드리지 않는다), 확장성.
- 권장안이 지는 관점: 처리기 묶음이 둘이 되어, 어느 처리기가 고르는지를 Spring의 순서 규칙에 기댄다. 처리기 선택 시험으로 묶는다(설계 상세 "시험" 4).

### 보안 필터 (Decision 3)

| 관점 | b1. 필터가 직접 쓴다(권장) | b2. 필터에 `HandlerExceptionResolver`를 넣어 처리기에 넘긴다 | b3. 예외를 던진다 |
|---|---|---|---|
| 정확성 | 처리기와 같은 상태·머리글·본문이다. 같은지는 시험이 본다 | 처리기를 그대로 쓴다 | `/error` 디스패치가 익명이라 `401`이 된다. #362 뒤에는 `500`이지만 `SERVER_BUSY`와 `Retry-After`가 없다 |
| 보안 | 차이 없음 | 차이 없음 | 쓰기가 막히는 것은 같다. 사용자가 로그인 문제로 오해한다 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | DB를 읽는 필터가 늘면 같은 몇 줄을 더한다 | 필터마다 주입한다 | 차이 없음 |
| 운영 부담 | 응답을 두 곳에서 만든다(같음 시험이 묶는다) | 필터를 만드는 `SecurityConfig`를 고쳐야 하고, 열린 PR #362와 겹친다 | 로그인 문의가 는다 |
| 사용자 경험 | "잠시 후 다시 시도" 안내 | 같다 | 다시 로그인 화면으로 간다 |
| 구현량 | 몇 줄 | 생성자와 빈 등록 | 가장 적다 |

- 권장안이 이기는 관점: 운영 부담(열린 PR과 겹치지 않는다), 정확성과 사용자 경험(b3의 `401`과 #362 뒤의 `SERVER_BUSY` 없는 `500`을 피한다).
- 권장안이 지는 관점: 응답을 만드는 곳이 둘이다. `ConnectionWaitFailure`의 상수와 로그를 함께 쓰고, 같음 시험으로 묶는다.

### `Retry-After` 값 (Decision 4)

| 관점 | 가. 1초 고정(권장) | 나. 연결 대기 상한에서 계산 | 다. 더 긴 고정 값(예: 5초) | 라. 붙이지 않는다 |
|---|---|---|---|---|
| 정확성 | 측정값은 없다. 풀만 찬 경우 연결은 다른 요청이 끝나는 대로 돌아온다(db_timeouts/01 Decision 2). 되돌려도(30초) 1초를 알린다 | 서버가 기다린 시간이지 풀이 비는 때가 아니다. 되돌리면(30초) 30초를 알린다 | 순간 고갈 뒤에도 5초를 기다리게 한다 | 사람 결정(2026-12-07, `503` + `Retry-After`)과 다르다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 따르는 클라이언트가 1초 뒤 다시 보낸다. 고갈이 길면 다시 보낸 요청도 실패한다 | 되돌린 동안 다시 보내기가 늦다 | 다시 보내기가 적다 | 클라이언트 마음대로다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 풀 크기와 인스턴스 수가 바뀌어도 그대로다. NSU-175 지표로 다시 본다 | 설정을 따라간다 | 가와 같다 | 차이 없음 |
| 운영 부담 | 상수 하나 | 설정과 응답이 묶여 되돌리기 때 응답도 바뀐다 | 상수 하나 | 없음 |
| 사용자 경험 | 지금 프론트는 읽지 않는다(`429`만 읽는다). 읽게 되면 짧은 고갈 뒤 가장 빨리 다시 시도한다 | 되돌린 동안 30초 대기 | 5초 대기 | 지금 프론트에서는 차이 없음 |
| 구현량 | 가장 적다 | 설정 읽기 | 가장 적다 | 없음 |

- 권장안이 이기는 관점: 운영 부담(상수 하나, 되돌리기와 묶이지 않는다), 사용자 경험(짧은 고갈 뒤 가장 빨리 다시 시도한다).
- 권장안이 지는 관점: 측정한 값이 아니다(shortcut). 고갈이 길면 1초 뒤 다시 보낸 요청이 또 실패한다. 프론트의 1·2·4초 간격과 세 번 상한이 되풀이를 묶는다.

### 곡 경로의 감싸기 (Decision 5)

| 관점 | ii-b. 감싸기를 없앤다(권장) | ii-a. 감싸되 원인을 남긴다 | i. 경로 code를 두고 `Retry-After`만 붙인다 | iii. 그대로 둔다 |
|---|---|---|---|---|
| 정확성 | 연결 대기는 모든 경로에서 code 하나다 | 결과는 ii-b와 같다. `BusinessException`에 원인을 받는 공개 생성자가 없어 새로 만들어야 한다 | 같은 원인에 code가 셋(`SERVER_BUSY`, `MUSIC_UPLOAD_UNAVAILABLE`, `COPYRIGHT_REGISTRATION_BUSY`)이다 | `Retry-After`가 없어 Decision 1과 어긋난다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 새 곡 경로는 할 일이 없다 | 새 경로도 감싸야 한다 | 새 경로마다 code를 정해야 한다 | 차이 없음 |
| 운영 부담 | 로그와 code가 한 종류다 | ii-b와 같다 | code마다 로그와 문서가 갈린다. `unlessConnectionWaitEnds`의 동작이 바뀌어 NSU-228과 다시 맞춰야 한다 | 규칙의 예외가 남는다 |
| 사용자 경험 | 곡 업로드 화면은 두 code를 모두 모르는 code로 받아 같은 "다시 올리기" 안내다. 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 감싸기 두 곳을 지우고 시험 기대를 고친다 | 강석윤 님 파일(`BusinessException`)에 생성자를 더한다 | 감싸기에 `Retry-After`를 넣고 NSU-228과 맞춘다 | 없음 |

- 권장안이 이기는 관점: 정확성(한 원인에 한 code), 운영 부담(NSU-228이 쓰는 도우미의 동작을 바꾸지 않는다).
- 권장안이 지는 관점: 곡 쓰기의 연결 대기 code가 바뀐다(계약 변경). 프론트는 이 두 code를 따로 읽지 않아 화면은 같다.

### 커밋 뒤 실패 (Decision 6)

| 관점 | 가. 같은 `503`, 계약에 반영 여부를 적는다(권장) | 나. 커밋 뒤에는 `500`을 둔다 | 다. 응답 조립을 트랜잭션 안으로 옮긴다 |
|---|---|---|---|
| 정확성 | 저장됐는데 "다시 시도"로 읽힐 수 있다. 계약이 저장 여부와 다시 보낼 때의 응답(`429`, `401`)을 적는다 | 커밋 여부로 code가 갈려 뜻이 더 정확하다 | 실패가 커밋 전에만 나서 "저장하지 않음"이 참이 된다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 커밋 여부를 기록하는 비용(작다) | 트랜잭션이 응답 조립만큼 길어져 연결을 더 오래 쥔다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 새 경로도 같은 규칙이다 | 새 경로마다 커밋 시점을 처리기에 알려야 한다 | 경로마다 구조를 바꾼다 |
| 운영 부담 | 규칙이 하나다 | 같은 원인에 규칙이 둘이다 | db_timeouts/01의 예산(빌리는 횟수)과 그 시험을 다시 맞춘다 |
| 사용자 경험 | 추천 화면은 자동으로 다시 보내지 않는다. 사용자가 1분 안에 다시 누르면 앞선 검사(행사 상태, 생성 잠금)를 통과한 경우 `429` 안내를 본다 | 지금과 같은 `500` 안내 | 저장된 결과를 바로 받는다 |
| 구현량 | 계약 문장만 | 커밋 추적 장치 | 가장 많다 |

- 권장안이 이기는 관점: 운영 부담(규칙 하나), 성능(연결을 더 오래 쥐지 않는다), 구현량.
- 권장안이 지는 관점: 정확성(커밋 뒤 실패에서는 `503`의 "다시 보내도 된다"가 맞지 않을 수 있다). 계약 문장으로 메운다.
- RFC 9110 §9.2.2: 클라이언트는 비멱등 요청을 멱등이라는 근거 없이 자동으로 다시 보내지 않는다. 자동으로 다시 보내는 화면(행사 등록, 곡 업로드)은 `Idempotency-Key`와 같은 파일 중복 확인으로 멱등하다. 추천 화면은 자동으로 다시 보내지 않는다.

### 로그 (Decision 7)

| 관점 | 가. 원인이 없으면 WARN 한 줄, 있으면 ERROR와 스택(권장) | 나. 늘 ERROR와 스택(지금) | 다. 늘 WARN 한 줄 |
|---|---|---|---|
| 정확성 | 바쁨(풀 고갈)과 고장(풀에 기록된 연결 오류)을 가른다 | 바쁨도 고장처럼 보인다 | DB 장애의 원인 예외가 남지 않는다 |
| 보안 | 차이 없음(어느 안이든 예외 메시지는 나가지 않는다, logging/00 Decision 7-4) | 차이 없음 | 차이 없음 |
| 성능 | 고갈 중 요청마다 한 줄이다 | 고갈 중 요청마다 스택(수십 줄)이다 | 한 줄이다 |
| 메모리 | 차이 없음 | 스택 문자열만큼 더 쓴다(작다) | 차이 없음 |
| 확장성 | 부하가 커지면 줄 수가 는다(표본 추출은 Excluded) | 줄 수와 크기가 함께 는다 | 가와 같다 |
| 운영 부담 | 정상 부하의 WARN은 풀 크기 신호다. ERROR는 장애 경보로 쓴다 | 고갈마다 ERROR 경보가 울린다 | DB 장애를 WARN 속에서 찾아야 한다 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 분기 하나 | 가장 적다(지금 그대로) | 적다 |

- 권장안이 이기는 관점: 정확성과 운영 부담(경보가 고장에만 울린다), 성능(고갈 중 로그 양).
- 권장안이 지는 관점: 원인이 없는 WARN이 늘 "풀만 찼다"는 뜻은 아니다(Consequences "알려진 한계").
- logging/01과의 관계는 Context "앞선 결정과의 관계"에 있다.

### code 이름 (Decision 8)

| 관점 | 가. `SERVER_BUSY`(권장) | 나. `SERVICE_UNAVAILABLE` | 다. `DB_CONNECTION_UNAVAILABLE` |
|---|---|---|---|
| 정확성 | 원인(서버가 바쁨)을 말하고 기능별 `503`과 구분된다 | HTTP 상태 이름과 같아, 기능별 `503`(모두 Service Unavailable)과 구분이 흐리다 | 원인을 가장 좁게 말한다 |
| 보안 | 내부 구성을 드러내지 않는다 | 가와 같다 | 서버가 DB 연결 풀을 쓴다는 것과 그 상태를 밖에 알린다 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | code가 내부 자원 이름에 묶이지 않는다 | 가와 같다 | 저장소 구성이 바뀌면 이름이 맞지 않는다 |
| 운영 부담 | 차이 없음 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 차이 없음 | 차이 없음 | 차이 없음 |

- 권장안이 이기는 관점: 정확성(기능별 `503`과 구분된다), 보안(내부 구성을 드러내지 않는다).
- 권장안이 지는 관점: 원인이 DB라는 것은 code만으로 알 수 없다. 서버 로그(Decision 7)가 알려 준다.

### 화면 영향

| 화면 | 지금 | 바뀐 뒤(`503 SERVER_BUSY`) |
|---|---|---|
| 곡 업로드 | 모르는 code라 "서버에 연결하지 못했어요. 다시 올리면 같은 파일은 곡이 하나만 생겨요." | 같다 |
| 행사 상세 | "행사를 불러오지 못했어요." | 같다 |
| 행사 등록·내 행사(`events-api.js`) | `INTERNAL_SERVER_ERROR` → "서버에 연결하지 못했어요." / "입력한 내용은 그대로 있어요. 잠시 뒤 다시 시도해 주세요. 같은 등록으로 보내서 행사가 두 번 생기지 않아요." | 모르는 code라 "알 수 없는 문제가 생겼어요." / "잠시 뒤 다시 시도해 주세요." 자동 다시 보내기(`5xx`)는 그대로다 |
| 로그인·가입(`auth-api.js`) | "서버에 문제가 생겼어요. 잠시 후 다시 시도해 주세요." | "알 수 없는 문제가 생겼어요. 잠시 후 다시 시도해 주세요." |
| 추천, 즉시 추천, 그 밖의 화면 | `INTERNAL_SERVER_ERROR`도 모르는 code라 화면마다의 "알 수 없는 문제" 안내 | 같다 |

- 등록 정보 제출 화면은 아직 없다.
- 프론트는 세션이 고치지 않는다. 지휘 세션을 거쳐 이성범 님에게 요청한다. `auth-api.js`의 `ERROR_MESSAGES`와 `events-api.js`의 `EVENT_ERRORS`에 `SERVER_BUSY`를 더한다(행사 화면은 지금 `INTERNAL_SERVER_ERROR`의 안내와 같게). 자동 다시 보내기가 `Retry-After`를 읽는 것은 선택이다.

## 설계 상세

### 공개 인터페이스

```java
package com.nsu.capstone.global.exception;

/** DB 연결 대기 실패(풀에서 연결 대기 상한 안에 연결을 받지 못함)의 판별, 로그, 다시 보낼 때까지의 초 */
@Slf4j
public final class ConnectionWaitFailure {

    // shortcut: 측정 없이 연결 대기 상한과 같게 둔 값, NSU-175 풀 지표를 본 뒤 다시 본다
    public static final long RETRY_AFTER_SECONDS = 1;

    private ConnectionWaitFailure() {}

    /** 원인 사슬에 SQLTransientConnectionException이 있으면 참. null이면 거짓. 사슬이 순환해도 끝난다 */
    public static boolean isCauseOf(Throwable failure) { ... }

    /** isCauseOf가 참인 예외를 넘긴다. 사슬의 SQLTransientConnectionException에 원인이 없으면 WARN 한 줄(클래스 이름 사슬), 원인이 있거나 사슬에 없으면 ERROR와 스택 */
    public static void log(Throwable failure) { ... }
}

@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class ConnectionWaitFailureHandler {

    @ExceptionHandler(SQLTransientConnectionException.class)
    ResponseEntity<ErrorResponse> handle(Exception exception) {
        ConnectionWaitFailure.log(exception);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(ConnectionWaitFailure.RETRY_AFTER_SECONDS))
                .contentType(MediaType.APPLICATION_JSON)
                .body(ErrorResponse.from(ErrorCode.SERVER_BUSY));
    }
}
```

- 처리기의 인자 타입이 `Exception`이면 Spring은 바깥 예외를 넘긴다. 그래서 로그의 클래스 이름 사슬이 바깥부터 나온다.
- `.contentType(MediaType.APPLICATION_JSON)`은 `GlobalExceptionHandler.requestBodyTooLarge()`와 같다. 응답 형식을 정해 두어 `Accept: text/html`에도 JSON이다.
- 두 파일을 `backend/src/test/resources/lombok-style-files.txt`에 더한다. 빈 `private` 생성자는 같은 목록의 `AdminKeyDigest`·`FileSignature`처럼 손으로 쓴다.

### 바뀌는 파일(구현 세션)

경로는 `backend/src/main/java/com/nsu/capstone/` 기준이다.

| 파일 | 바꿀 것 | 만든 사람 |
|---|---|---|
| `global/exception/ConnectionWaitFailure.java` | 새 파일 | 새 파일 |
| `global/exception/ConnectionWaitFailureHandler.java` | 새 파일 | 새 파일 |
| `global/exception/ErrorCode.java` | `SERVER_BUSY` 한 줄 | 강석윤 |
| `identity/security/WithdrawnAccountFilter.java` | DB 오류를 잡는 자리 맨 앞에 연결 대기 분기(Decision 3). 기존 주석의 "/error 디스패치가 익명이라 401"을 #362 뒤의 사실(`500`)로 고친다. `DemoWriteFilter`는 #428 뒤로 DB를 읽지 않아 고치지 않는다 | 강석윤 |
| `music/MusicTransactions.java` | 판별을 `ConnectionWaitFailure.isCauseOf`로 옮기고 javadoc 경고를 단다 | 김동엽 |
| `music/MusicUploads.java` | `unlessConnectionWaitEnds` 감싸기 삭제 | 김동엽 |
| `music/CopyrightRegistrations.java` | `unlessConnectionWaitEnds` 감싸기 삭제 | 김동엽 |
| `music/MusicDeletions.java` | `unlessConnectionWaitEnds` 감싸기 삭제(#423 뒤) | 김동엽 |
| `admin/auth/AdminSecurityConfig.java` | javadoc의 "같은 500 본문" | 김동엽 |
| `admin/auth/AdminAccessRecorder.java` | 주석의 "500이 된다" | 김동엽 |
| `global/config/OpenApiConfig.java` | 첫 화면 설명에 `503 SERVER_BUSY` 한 줄([00 §10.1](../../api/00_conventions.md)) | 김동엽 |
| `event/application/EventRegistrationService.java` | 연결 대기 실패를 잠금·문장 상한(`TIMEOUT_STATES`)보다 먼저 판정해 그대로 다시 던진다. 연결 대기 실패의 SQLState가 `null`이라 기존 판정이 `NullPointerException`(`500`)을 내던 것도 고친다(구현 중 발견) | 김동엽 |
| `recommendation/result/AiMusicSearch.java` | `search`의 `catch (BusinessException)`에서 `ConnectionWaitFailure.isCauseOf`면 ERROR를 남기지 않고 다시 던진다(Decision 7) | 김동엽 |

- `GlobalExceptionHandler`, `BusinessException`은 고치지 않는다.
- 다른 사람이 만든 파일(`ErrorCode`, `WithdrawnAccountFilter`, [API 07](../../api/07_auth_tokens.md), [artist-oauth-signup](../../api/artist-oauth-signup.md), [logging/01](../logging/01_server_error_exception_log.md))은 구현 PR의 특이사항에 적는다.

### 시험(구현 세션, tdd)

동작마다 실패를 먼저 보고 구현한다. 1의 회귀 시험은 main에서 먼저 실패해야 한다(diagnosing-bugs Phase 5). 진단 탐침 사본을 바탕으로 쓴다.

1. 실제 풀 고갈(운영 값 1초, 풀의 연결을 모두 빌린 채)에서 각 경로가 5초 안에 `503`, `code: SERVER_BUSY`, `Retry-After: 1`, `Content-Type: application/json`으로 답한다. 연결을 돌려준 뒤 같은 요청은 성공한다.
   - 경로: 행사 상세, 행사 추천, 즉시 추천, 곡 재생 주소, 행사 등록, 곡 업로드, 등록 정보 제출, 로그인, Refresh Token 재발급, 관리자 키 인증, 시연 서버 쓰기 판정(`DemoWriteAccess` 실제 빈, 허용 계정).
   - 재발급은 응답만 본다. 다시 보낸 결과는 NSU-228과의 머지 순서에 따라 다르다.
   - 관리자 키 인증은 형식이 맞는 아는 키와 모르는 키의 응답(상태, 머리글, 본문)이 같다. 형식 밖 값은 DB를 보지 않으므로 `401`이다.
   - 기존 기대를 바꾼다. `RecommendationPoolExhaustionIntegrationTest`는 `500` → `503 SERVER_BUSY`다(AI 호출 0번과 저장 0건은 그대로). `MusicPoolExhaustionIntegrationTest`는 `MUSIC_UPLOAD_UNAVAILABLE`·`COPYRIGHT_REGISTRATION_BUSY`·시연 판정 `500` → `SERVER_BUSY`다.
2. `Accept: text/html`로 보내도 JSON `503`이다.
3. 행사 상세: 풀이 찼을 때 있는 PRIVATE 행사와 없는 행사의 응답(상태, 머리글, 본문)이 같다. 풀이 비었을 때 인증한 요청 하나가 연결을 두 번 빌린다(탈퇴 확인 1번, 트랜잭션 시작 1번, `ConnectionBorrowCountingConfiguration`).
4. 처리기 선택: 컨트롤러가 아래 예외를 던지면 모두 `503 SERVER_BUSY`와 `Retry-After: 1`이다.
   - `CannotCreateTransactionException` → `SQLTransientConnectionException`
   - `CannotGetJdbcConnectionException` → `SQLTransientConnectionException`
   - `InternalAuthenticationServiceException` → … → `SQLTransientConnectionException`
   - `initCause`로 위 사슬을 단 `BusinessException(RECOMMENDATION_UNAVAILABLE)`
5. 바뀌지 않아야 하는 것:
   - 자기 code가 없는 경로의 문장 상한(`57014`) → `500 INTERNAL_SERVER_ERROR`와 ERROR 로그
   - 행사 등록의 문장 상한(`57014`) → `503 EVENT_REGISTRATION_UNAVAILABLE`, `Retry-After` 없음(기존 시험이 있으면 그대로 두고, 없으면 더한다)
   - 잠금 대기(`55P03`) → 그 경로의 `*_BUSY`, `Retry-After` 없음
   - 추천 재확인이 자기 상한을 넘김 → `503 RECOMMENDATION_UNAVAILABLE`, `Retry-After` 없음(기존 시험 `answersWithinTheRecheckLimitWhenTheConnectionPoolIsExhausted`. 그 클래스는 연결 대기 상한을 30초로 올려 재확인 상한이 먼저 끝난다)
   - 추천 재확인이 연결 대기로 실패 → `503 SERVER_BUSY`, `Retry-After: 1`(기존 시험 옆에 새 시험. 운영 값인 연결 대기 1초와 재확인 2초로 둔다). 같은 요청의 로그에 `AiMusicSearch`의 "AI 곡 검색에 실패했다" ERROR가 없고 처리기의 한 줄만 있다. 재확인이 자기 상한을 넘긴 실패와 그 밖의 AI 검색 실패는 지금처럼 그 ERROR가 남는다
   - 곡 업로드의 처리 자리 대기 → `503 MUSIC_UPLOAD_UNAVAILABLE`(기존 시험)
6. `ConnectionWaitFailure.isCauseOf`: `null` → 거짓, 그 예외 자체 → 참, 여러 겹 안 → 참, 관계없는 예외 → 거짓, 순환 사슬 → 끝난다.
7. `MusicTransactions.unlessConnectionWaitEnds`: 연결 대기 실패면 받은 code의 `BusinessException`이고, 그 밖의 예외는 그대로 다시 던진다(NSU-228이 쓰는 동작을 묶는다).
8. 로그(`OutputCaptureExtension`): 원인이 없는 실패는 WARN 한 줄에 클래스 이름 사슬만 있고, 스택과 예외 메시지가 없다. 원인이 있는 실패는 ERROR와 스택이다. 두 경우 모두 `GlobalExceptionHandler`의 "Unexpected server error"가 남지 않는다. 사슬에 연결 대기 실패가 없는 예외를 넘기면 ERROR와 스택이다.
9. `WithdrawnAccountFilter`의 응답이 처리기의 응답과 같다(상태, `Retry-After`, `Content-Type`, 본문). 그 밖의 DB 오류는 `500`이다. 풀이 찬 실제 서버에서 인증한 요청이 `503 SERVER_BUSY`다. 곡 삭제도 풀이 차면 `503 SERVER_BUSY`와 `Retry-After: 1`이고, 연결이 돌아오면 같은 요청이 `204`다.
10. 관리자 접속기록 저장이 연결 대기로 실패하면 `503 SERVER_BUSY`이고 조회가 일어나지 않는다(기존 `@MockitoSpyBean` 방식).
11. 선택: 행사 추천의 커밋 뒤 실패. N번째 빌리기만 실패시키는 장치로, `503` 뒤 저장 1건과, 1분 안에 다시 보내면 앞선 검사(행사 상태, 생성 잠금)를 통과한 뒤 생성 횟수 검사에서 `429`인 것을 본다. 장치가 크면 생략하고 PR에 적는다.

### 바뀌는 문서

| 문서 | 바꾼 곳 |
|---|---|
| [00 공통 규칙](../../api/00_conventions.md) | §8 에러 표에 `503 SERVER_BUSY` 줄, §10.1에 문서화 규칙 줄 |
| [API 02](../../api/02_recommendation_trust_and_new_artist.md) | §2.5 곡 재생 주소, §5 장애 표, §5.4 재확인, §7 테스트 기준(생성 횟수), §8.4 즉시 추천 오류 |
| [API 03](../../api/03_events.md) | §4 열람 권한, §9 오류 표와 검사 순서 설명 |
| [API 04](../../api/04_music.md) | §1.2 내 곡 목록, §2.3 쓰기 허가 대기와 화면의 다시 올리기, §4 오류 표, §5 테스트 기준 |
| [API 07](../../api/07_auth_tokens.md) | 재발급 실패 문장 한 줄(강석윤 님 파일). NSU-228도 같은 줄을 고치므로 뒤에 머지하는 쪽이 맞춘다. NSU-228이 더하는 OAuth 결과 교환 문장(계정 조회 실패 `500`)도 연결 대기면 `503 SERVER_BUSY`로 맞춘다 |
| [API 12](../../api/12_admin_artist_view.md) | §1.3 인증, §1.4 검사 순서 표, §1.5 접속기록, §5 오류 표, §6 테스트 기준 |
| [API 06](../../api/06_external_accounts.md) | §8 작업물 고르기: 저장 뒤 `SERVER_BUSY`면 다시 보내기 전에 지금 선택을 조회 |
| [artist-oauth-signup](../../api/artist-oauth-signup.md) | 결과 교환 줄: 결과 코드를 꺼낸 뒤의 `SERVER_BUSY`는 같은 코드로 다시 보내면 `400`이라 처음부터 시작(강석윤 님 파일) |
| db_timeouts/00·01, music_upload/04·07·08, event_management/06, identity_verification/00, logging/01 | 이 ADR을 가리키는 줄(logging/01은 강석윤 님 파일) |

## Consequences

좋아지는 것:

- 풀이 차면 모든 경로가 `503 SERVER_BUSY`와 `Retry-After: 1`로 답한다. 클라이언트는 code 하나로 "잠시 뒤 다시"를 안다.
- 시연 서버의 허용 계정 쓰기도 `500`이 아니라 같은 `503`이다.
- 풀 고갈은 WARN 한 줄이고, 풀에 연결 오류가 기록된 실패(DB 장애, 기존 연결 검증 실패)만 ERROR와 스택이다.
- 기능별 `503` code는 자기 원인에만 남아 뜻이 좁아진다.

나빠지는 것:

- 커밋 뒤 실패도 `503`이라, 결과가 저장됐어도 "다시 시도"로 보인다(Decision 6). 계약이 경로마다 적는다.
- 프론트가 `SERVER_BUSY`를 더하기 전까지 행사 화면과 로그인 화면의 안내가 "알 수 없는 문제"로 바뀐다(Rationale "화면 영향").
- 연결 대기 응답이 바뀐다. 다른 경로는 `500`에서 `503 SERVER_BUSY`로, 곡 쓰기는 경로별 `503` code에서 `SERVER_BUSY`로 바뀐다. 곡 쓰기는 기존 code의 뜻이 좁아져 [00 공통 규칙](../../api/00_conventions.md)의 기준(enum 값의 의미 변경)으로 breaking change다. 구현 PR 특이사항에 적는다. 곡 업로드 화면은 모든 `5xx`를 같게 다시 보내므로 그대로다.
- 응답을 만드는 곳이 둘이다(처리기와 `WithdrawnAccountFilter`).

알려진 한계:

- `Retry-After` 1초는 측정한 값이 아니다(shortcut, NSU-175).
- DB가 꺼진 동안에도 `Retry-After: 1`이다. 실제 회복은 더 걸린다. 프론트의 자동 다시 보내기는 세 번이 상한이다.
- 연결 대기 상한을 30초로 되돌린 동안에도 `Retry-After: 1`이다(Decision 4).
- 다시 보내기가 몰리는 것(retry storm)은 일부만 막는다. 막는 장치는 연결 대기 상한 1초의 빠른 실패(요청이 연결을 오래 붙잡지 않는다)와 프론트 자동 다시 보내기(행사 등록·곡 업로드만, 1·2·4초 뒤 세 번)뿐이다. `Retry-After`는 1초 고정이고 jitter(무작위 지연)가 없어 같은 순간에 실패한 요청이 같은 순간에 다시 온다. 서버 쪽 차단기(circuit breaker)도 없다. 풀 지표를 본 뒤 다시 본다(NSU-175).
- 원인이 없는 WARN이 늘 "풀만 찼다"는 뜻은 아니다. DB 호스트가 답하지 않아 새 연결 시도(pgjdbc `connectTimeout` 10초)가 아직 끝나지 않았으면 원인이 없다. WARN이 이어지면 DB 상태도 본다.
- 반대로 원인이 있는 ERROR가 늘 DB 장애는 아니다. 기존 연결 하나의 검증이 실패한 뒤 새 연결이 만들어지기 전에 난 고갈도 그 검증 오류를 원인으로 단다. 스택의 원인 예외로 가른다.
- 응답을 보내기 시작한 뒤의 실패는 바꾸지 못한다(logging/00 Decision 7-6). 응답을 흘려 보내는 API가 생기면 다시 본다.
- 원인을 버리고 다른 예외로 바꾸는 코드는 `SERVER_BUSY`가 되지 않는다. 지금은 백그라운드에서만 쓰는 `unlessConnectionWaitEnds`뿐이다. 새로 감쌀 때는 원인을 남긴다(javadoc). 백그라운드 호출(NSU-228의 AI 음원 등록 등)은 HTTP 응답이 없어 넘기는 code와 상관없이 이 규칙 밖이다.
- 반대로 원인을 남긴 기능 예외는 모두 `SERVER_BUSY`가 된다. 존재를 숨기려고 `404`로 바꾸는 자리(`EventAccess`)처럼 code가 지켜야 하는 곳은 원인을 남기지 않는다(지금 남기지 않는다).
- 원인 사슬이 순환하는 예외는 Spring이 처리기를 고르다 끝나지 않을 수 있다. 이 ADR 전부터의 Spring 한계다. `isCauseOf`는 순환에도 끝난다.
- OAuth 콜백은 이 규칙 밖이다. 연결 대기면 지금처럼 실패 결과 화면으로 가고, 사용자는 OAuth를 처음부터 다시 한다(db_timeouts/02).
- Refresh Token 재발급은 NSU-228이 머지되기 전까지 `503` 뒤 다시 보내면 `401`이다.

다시 볼 조건:

- 정상 부하에서 WARN("DB 연결 대기 상한을 넘겨 503으로 응답했다")이 보이면 풀 크기(NSU-175)를 먼저 본다.
- 응답을 흘려 보내는(streaming, SSE) API를 처음 만들 때 그 경로의 연결 대기 응답을 정한다.
- 프론트가 `503`의 `Retry-After`를 읽기 시작하거나 NSU-175가 풀 지표를 남기면 1초를 다시 본다.

## Excluded

| 항목 | 이유 |
|---|---|
| 풀 크기, 풀 지표 | NSU-175 |
| 연결 대기 실패 뒤 상태 정리 | NSU-228(db_timeouts/02) |
| AI를 부른 뒤 저장하지 못한 시도의 처리 | NSU-227(db_timeouts/01 Decision 7 C, 사람 결정 2026-12-07) |
| OAuth 콜백의 연결 대기 | 브라우저를 옮기는 경로라 JSON 응답 규칙 밖이다. 지금처럼 실패 결과를 저장하고 결과 화면으로 보낸다. NSU-228도 바꾸지 않는다(db_timeouts/02 Excluded) |
| 문장·응답 대기 상한 초과를 `503`으로 | 바쁨이 아니라 느린 문장이다(Rationale "`503`과 `500`", db_timeouts/00) |
| 경로·기능마다 다른 연결 대기 code | Rationale "곡 경로의 감싸기" |
| 로그 표본 추출 | 고갈 중 요청마다 한 줄이다. 양이 문제가 되면 NSU-175의 지표로 본다 |
| 프론트 문구 수정 | 세션이 프론트를 고치지 않는다. 이성범 님에게 요청한다 |
| 외부 공개 API 검토(`public-api-scout`) | 외부 데이터·서비스가 필요 없다 |

## Reused

- 응답 만들기: `GlobalExceptionHandler.requestBodyTooLarge()`의 `ResponseEntity` + `.contentType(MediaType.APPLICATION_JSON)` + `ErrorResponse.from(ErrorCode)`
- 공통 에러 형식: `ErrorCode`, `ErrorResponse`
- 원인 사슬 판별: `MusicTransactions.unlessConnectionWaitEnds`의 `Stream.iterate` 판별을 `ConnectionWaitFailure.isCauseOf`로 옮긴다
- 관리자 필터의 처리기 위임: `AdminSecurityConfig.databaseFailureFilter`의 `resolveException`
- Spring의 원인 맞추기와 처리기 순서(`ExceptionHandlerMethodResolver`, `@Order`)
- 시험 바탕: `EventIntegrationTestBase`, `RecommendationPoolExhaustionIntegrationTest`의 `exhaustPool`, `MusicPoolExhaustionIntegrationTest`, `ConnectionBorrowCountingConfiguration`, 진단 탐침 사본

## Rejected

| 안 | 버린 이유 |
|---|---|
| 처리 자리 나: `handleUnexpectedException`에서 판별 | `BusinessException` 처리기가 먼저 골라져 추천 재확인을 놓치고, 강석윤 님 파일을 고친다 |
| 처리 자리 다: 경로마다 감싸기 | 빠뜨린 경로가 `500`으로 남고, 새 경로마다 더해야 한다 |
| 처리 자리 라: `DataSource`에서 바꾸기 | 데이터 접근 층에 HTTP 응답이 섞이고, NSU-228의 백그라운드 처리를 흔든다 |
| 필터 b2: `HandlerExceptionResolver` 주입 | 필터를 만드는 `SecurityConfig`를 고쳐야 하고 열린 PR #362와 겹친다 |
| 필터 b3: 예외를 던지기 | `/error` 디스패치가 익명이라 `401`이 되어 다시 로그인을 안내한다. #362 뒤에도 `SERVER_BUSY`와 `Retry-After`가 없는 `500`이다 |
| `Retry-After`를 계산하기, 더 긴 고정 값, 붙이지 않기 | Rationale "`Retry-After` 값" |
| 곡 감싸기 ii-a·i·iii | Rationale "곡 경로의 감싸기" |
| 커밋 뒤 `500` 유지, 응답 조립을 트랜잭션 안으로 | Rationale "커밋 뒤 실패" |
| 로그를 늘 ERROR, 늘 WARN | Rationale "로그" |
| code `SERVICE_UNAVAILABLE`, `DB_CONNECTION_UNAVAILABLE` | Rationale "code 이름" |

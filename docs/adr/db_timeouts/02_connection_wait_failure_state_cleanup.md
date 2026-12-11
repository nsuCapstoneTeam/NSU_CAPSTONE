# ADR: DB 연결 대기 실패 뒤 상태를 잃지 않게 하기(재발급, OAuth 결과 교환, OAuth 가입, AI 음원 등록)

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-08** (NSU-228 설계 세션, 김동엽). Linear priority가 비어 있어 설계 후보 경쟁(architect)은 생략했다. 원인은 diagnosing-bugs 실측(Context)으로 확정했다. 고치는 방법은 경로마다 아래 비교표로 정했다. 위험도 HIGH라 구현은 사람 승인 뒤 시작한다
- 관련: [db_timeouts/01](01_connection_wait_timeout.md) "알려진 한계", [API 07](../../api/07_auth_tokens.md) §2·§4·§6, [아티스트 OAuth 가입 API](../../api/artist-oauth-signup.md) "OAuth 브라우저 결합"·"저장·경합·실패 복구", [authentication/01](../authentication/01_oauth_browser_binding.md) Decision 2·4, [music_upload/06](../music_upload/06_ai_audio_registration.md) §3·§7·§9·§11, [external_links/00](../external_links/00_external_account_links.md)
- 이슈: NSU-228(GitHub #380). 강석윤 님 코드도 이 이슈에서 설계·구현하고 강석윤 님이 PR을 리뷰한다(2026-12-08 사용자 결정). 이슈 본문과 다른 범위: 외부 계정 연결은 Excluded, AI 등록은 시작 실패 전체가 아니라 연결 대기만 세지 않는다(Rejected). 응답 코드(`500` → `503` + `Retry-After`)는 NSU-226이 바꾼다. 이 ADR은 응답 코드를 바꾸지 않는다
- 사람 확인: 결과 교환에서 결합 비교의 자리(Rationale "결합 비교 횟수")는 보안 규칙(authentication/01)에 닿아 지휘 세션을 거쳐 사용자에게 물었다(2026-12-08). 2026-12-09 사용자가 권장안(결과를 읽은 직후 비교)을 승인했다
- 확인한 버전: Spring Boot 4.1.1(Spring Framework 7.0.9), HikariCP 7.0.2, pgjdbc 42.7.13, PostgreSQL 18. `CannotCreateTransactionException`을 만드는 곳은 Spring 7.0.9 jar를 `javap`로 확인했다. Spring Data JPA의 CRUD 메서드가 자기 트랜잭션을 여는 것은 Context7(Spring Data JPA 트랜잭션 문서)로 확인했다. 걸린 시간과 실패 뒤 상태는 Testcontainers 실측(Context)이다

## Decision

1. **일회용 값(Refresh Token, OAuth 결과 코드)은 읽고 확인한 뒤 마지막에 꺼낸다.**
   - 지금은 값을 `GETDEL`로 먼저 꺼낸 뒤 DB를 읽는다. 바꾼 뒤에는 `GET`으로 읽고, 거절 사유와 DB·Redis 조회를 확인한 다음, 마지막에 `GETDEL`로 꺼낸다.
   - 재발급(`POST /api/v1/auth/refresh`) 순서:
     1. 토큰을 읽는다. 없으면 `401 REFRESH_TOKEN_INVALID`다.
     2. 절대 만료가 지났으면 토큰을 지우고 `401`이다.
     3. DB에서 사용자를 읽는다. 실패하면 오류 응답이고 토큰은 남는다.
     4. 사용자가 없거나 `ACTIVE`가 아니면 토큰을 지우고 `401`이다.
     5. 토큰을 꺼낸다(`GETDEL`). 비어 있으면 `401`이다. 같은 토큰의 다른 재발급이나 로그아웃이 먼저 끝났거나, 그사이 TTL이 끝난 경우다.
     6. 새 Access Token과 Refresh Token을 준다. 남은 시간이 1ms 미만이면 지금처럼 `401`이다.
   - 결과 교환(`POST /api/v1/auth/oauth/result`) 순서:
     1. 결과를 읽는다. 없으면 `400 OAUTH_RESULT_INVALID`다.
     2. 요청의 결합 쿠키 nonce가 저장된 digest와 다르거나 쿠키가 없으면 결과를 지우고 `400`이다. 이 비교를 결과를 읽은 직후에 두는 것은 2026-12-09 사용자 승인이다(Rationale "결합 비교 횟수").
     3. 결과 종류별로 조회한다. `LOGIN`은 DB에서 계정을, `SIGNUP_REQUIRED`는 Redis에서 가입 세션을 읽는다. `ERROR`는 조회가 없다. 조회가 실패하면 오류 응답이고 결과는 남는다. 계정이 없거나 활성이 아니거나 가입 세션이 없으면 결과를 지우고 `400`이다.
     4. 결과를 꺼낸다(`GETDEL`). 비어 있으면 `400`이다. 같은 코드의 다른 교환이 먼저 끝났거나, 그사이 TTL이 끝난 경우다.
     5. 응답한다. `ERROR` 결과는 저장한 오류 코드를 그대로 돌려준다.
   - 지금 계약의 규칙은 그대로다. 성공은 값마다 한 번이고 마지막 `GETDEL`이 정한다. 거절한 값은 지운다. 결합이 맞지 않아도 지운다. 읽을 수 없는 값(형식이 깨진 값)은 읽는 단계에서 지우고 없는 것으로 다룬다.
   - 꺼낸 뒤 단계(새 Refresh Token 저장, Access Token 발급)가 실패하면 값은 이미 없다. API 07 §6이 받아들인 한계이고 이 ADR은 바꾸지 않는다(Excluded).

2. **OAuth 가입은 가입 트랜잭션을 시작하지 못했으면 claim을 바로 푼다.**
   - `ArtistOAuthSignupService.signup`이 `OAuthSignupPersistenceService.createArtist`에서 `CannotCreateTransactionException`(하위 타입 포함)을 받으면, 자기 소유자로 `OAuthSignupStateStore.release`를 부른 뒤 원래 예외를 다시 던진다.
   - 해제가 실패하면 warn 로그만 남기고 원래 예외를 던진다. claim은 lease(기본 30초)가 끝나면 풀린다.
   - 새 로그 문장은 한국어로 쓴다. 같은 서비스의 기존 영어 로그는 고치지 않는다. 세션 ID·소유자·이메일·전화번호·Provider ID·원본 예외 메시지는 넣지 않는다(artist-oauth-signup "저장·경합·실패 복구"의 정리 실패 로그와 같다).
   - 경계 예외의 타입으로 가른다. 원인 사슬은 보지 않는다(Rationale).
   - 커밋 결과 미상과 완료 통지 없는 예외는 지금처럼 lease를 유지한다.
   - 응답은 지금과 같다.

3. **AI 음원 등록은 상태 전이 트랜잭션이 DB 연결을 기다리다 실패하면 실패로 세지 않는다(`NOT_COUNTED`).**
   - `RevisionTransitions.underArtistLock`의 `transactions.write(...)`를 기존 helper `MusicTransactions.unlessConnectionWaitEnds(ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, …)`로 감싼다.
   - 그러면 연결 대기 실패가 `BusinessException(MUSIC_UPLOAD_UNAVAILABLE)`이 된다. `AudioRegistrationRun.apply`의 기존 `catch (BusinessException)`이 받아, 전이마다 정해 둔 연기 종류(`ifNotApplied`)로 처리한다.
   - `ACTIVE` 전이는 `NOT_COUNTED`다. `FAILED` 전이는 판정 기록 결과를 따른다(music_upload/06 §7 0: 기록이 실패했으면 `BACKOFF`).
   - 연결 대기가 아닌 시작 실패는 지금처럼 `BACKOFF`다.
   - 연결 대기 판별은 NSU-226 설계(2026-12-08 지휘 세션 전달 기준)가 공용 `ConnectionWaitFailure.isCauseOf`(`global.exception`)로 옮기고, 이 helper도 그것을 쓰게 바꾼다. 이 ADR은 새 판별을 만들지 않는다. 어느 PR이 먼저 머지돼도 이 결정의 호출은 바뀌지 않는다.
   - NSU-226이 연결 대기 실패의 오류 코드를 통일하면 이 호출의 오류 코드도 그것을 따른다. `NOT_COUNTED`는 `BusinessException`이면 되므로 코드와 상관없다.
   - 전이 밖의 DB 문장(시도 중의 `holdBusy`·`clearBusy`·`rememberProfile`·`restoreBusy` 등)이 연결 대기로 실패해 `process()`의 catch까지 올라오면, 그 catch도 `BACKOFF` 대신 아래 해제(재시도 포함)로 보낸다. 작업 스레드의 시도에서 연결 대기 실패는 어디서 났든 세지 않는다는 규칙을 이 catch 한 곳이 맡는다. 연결 대기가 아닌 예외는 지금처럼 `BACKOFF`다. 각자 안에서 잡아 `BACKOFF`로 정하는 곳(게이트 `UNKNOWN`, 판정 기록 실패, 입력 거절 창구의 예외)은 그대로다(Excluded). 해제는 `lease_token` 조건이라, 커밋 뒤 단계의 연결 대기가 이 catch에 와도 이미 풀린 점유를 다시 바꾸지 않는다. (2026-12-09 review-pass 지적 반영. 처음 설계는 전이 트랜잭션만 다뤘다.)
   - `NOT_COUNTED`로 정한 해제가 DB 연결 대기로 실패해도 그 결정을 바꾸지 않는다. `AudioRegistrationRun` 안에서 점유를 끝내는 쓰기(`AudioRegistrationTable.release`·`backOff`)는 모두 한 메서드를 지난다. `AudioRegistrationJob`이 작업 풀 거절 때 바로 푸는 해제는 대상이 아니다(스케줄러 스레드에서 작업 풀이 찼을 때만 난다). `postpone`의 `NOT_COUNTED` 갈래, 위 `process()` catch, 입력 거절 창구 커밋 뒤의 해제, `ACTIVE_CONFLICT`의 해제가 대상이다. 입력 거절 뒤의 운영 알림(`alerts.inputRejected`)은 해제 결과와 상관없이 부른다.
     1. 해제(`AudioRegistrationTable.release`)가 연결 대기로 실패하면 1초 쉬고 같은 `lease_token`으로 다시 부른다. 해제 문장은 `lease_token`이 같을 때만 행을 바꾸므로 여러 번 불러도 결과가 같다.
      2. 그 점유가 끝나기 `deadline-margin`(기본 60초) 전까지 되풀이한다. 점유 끝 시각은 점유 문장이 돌려준 남은 시간(`lease_until - clock_timestamp()`, DB 시각. `now()`는 트랜잭션 시작 시각이라 쓰지 않는다)을 점유한 순간 메모리 기한으로 바꿔 쓴다. 앱과 DB의 시계가 달라도 상한이 점유 밖으로 나가지 않는다. 여유를 `deadline-margin`으로 두는 이유는 마지막 한 번(1초 쉼 + 연결 대기 + 문장)이 점유 안에 끝나게 하려는 것이다. 이 여유는 이미 연결 대기 상한과 문장 상한의 합보다 길다(music_upload/06 §5). 해제와 `backOff` 모두 같은 상한이다. 그 안에 풀리면 `attempts`는 그대로이고 결과 로그는 지금처럼 `result=RELEASED`다. (2026-12-09 설계 리뷰 지적 2, 사용자 결정. 처음 상한은 `backoff.base`였다.)
     3. 그래도 실패하면 재시도를 멈추고, 예외를 던지지 않고 점유를 lease 만료(10분)에 맡긴다. 멈춘 뒤 lease가 끝나기 전에 풀이 돌아와도 다시 쓰지 않는다(아래 "알려진 한계"). `attempts`는 그대로이고, warn 로그 `result=RELEASE_PENDING`을 남긴다. `process()`의 catch가 `BACKOFF`로 세는 길로 가지 않는다.
     4. 연결 대기 판별은 위 helper와 같은 판별을 쓴다. 연결 대기가 아닌 해제 실패는 지금처럼 예외로 올라가 `process()`의 catch가 `BACKOFF`를 시도한다.
     5. 쉬는 중에 서버가 작업 스레드를 끊으면 지금처럼 `INTERRUPTED`로 끝나고 점유는 lease 만료에 맡긴다.
     6. `BACKOFF`로 정한 쓰기(`backOff`)가 연결 대기로 실패해도 같은 방식으로 `backOff`를 다시 시도한다. 횟수 없는 해제로 바꾸지 않는다. 그래야 AI가 준 `Retry-After`와 backoff 간격을 지킨다. `backOff` 문장도 `lease_token`이 같을 때만 행을 바꾸고 점유를 비우므로, 다시 불러도 횟수가 두 번 늘지 않는다. 상한을 넘으면 해제와 같이 lease 만료에 맡기고 `result=RELEASE_PENDING intended=DEFERRED`를 남긴다(쓰지 못했으므로 횟수로 보지 않는다). 해제의 포기는 `intended=RELEASED`다. (2026-12-09 review-pass 확인 리뷰 참고 반영)
      7. **AI 답이 정한 다음 시각은 연결 대기로 잃지 않는다(일반화).** AI가 기다리라고 할 수 있는 답(이번 PUT이 처리 전에 거절됐다는 답: `429`·`4xx`·`Unreachable`, music_upload/06 §5)과 그 답으로 정한 끝내는 쓰기 사이의 DB 문장은 되돌리기(`restoreBusy`) 하나다. 이 문장이 연결 대기로 실패하면 시도를 끊지 않고 되돌리기만 건너뛴 뒤, AI 답대로 정한 결과(`Retry-After`를 지키는 `backOff`, 판정 기록 등)로 간다. 표시(`ai_busy_until`)는 게이트가 쓴 기한(`register callBudget + ai-busy-hold`)까지 남는다. 줄이는 쓰기를 건너뛴 것이라 전역 상한을 넘지 않는다. 횟수 없는 해제(`next_attempt_at = now()`)로 바로 다시 부르는 것은 AI가 기다리라고 하지 않은 답(처리 중, 완료) 뒤의 연결 대기뿐이다. 그때 AI는 같은 PUT에 `409 AUDIO_PROCESSING`이나 `200`(재사용)을 준다. AI 답 뒤, 그 답이 정한 쓰기 전에 새 DB 문장을 더하면 같은 규칙을 따른다. (2026-12-09 설계 리뷰 지적 1. `Retry-After`를 잃는 지적이 6에 이어 두 번째라, 응답별로 고치지 않고 이 규칙으로 막았다. 남은 경우는 아래 "알려진 한계"에 경계로 적었다.)

4. **응답 코드와 오류 표, 요청·응답 형식은 바뀌지 않는다.**
   - Breaking change가 없다. 프런트 변경도 없다.
   - 정해진 경로의 응답 코드는 같다. 경합 결과 하나만 달라진다. 사용자 조회 중에 같은 토큰으로 로그아웃하면, 그 재발급은 지금 `200`이고 바꾼 뒤에는 `401`이다(Rationale 보안 행).
   - 결과 교환에도 경합 결과가 달라지는 경우가 하나 있다. 결합이 맞는 요청이 계정·가입 세션을 조회하는 동안, 같은 코드를 다른 쿠키로(또는 쿠키 없이) 보낸 요청이 결과를 지우면 두 요청 모두 `400 OAUTH_RESULT_INVALID`다. 토큰 발급은 0번이다. 지금은 결합이 맞는 요청이 먼저 꺼냈으면 성공한다. 불일치 요청이 먼저 꺼내면 지금도 두 요청 모두 `400`이다. 바꾼 뒤에는 그 창이 정상 요청의 조회 시간만큼 길어진다. 사용자는 OAuth를 처음부터 다시 한다. 이런 요청을 보내려면 그 결과 코드(1분)를 알아야 하고, 얻는 것은 그 로그인 한 번을 실패시키는 것뿐이다(Rationale 보안 행). 결합 비교를 꺼낸 뒤로 미루는 안(Rejected)에서도 불일치 요청이 먼저 꺼내면 같은 결과라 두 안을 가르지 않는다.
   - 프런트는 아직 재발급을 연결하지 않았다(`frontend/src/features/auth/auth-session.js`). 실패 뒤 같은 토큰으로 다시 보내는 처리는 재발급을 연결할 때 NSU-226의 `503` + `Retry-After` 안내를 따른다.
   - 계약 문서는 처리 순서와 "실패 뒤 값이 남는지"를 적은 문장만 고친다(설계 상세 "바뀌는 문장").

5. **회귀 시험은 운영 설정 그대로 풀을 채워서 돌린다.**
   - #381(NSU-224)의 `RecommendationPoolExhaustionIntegrationTest`처럼 `dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize()`만큼 연결을 빌려 둔다. `connection-timeout`은 덮지 않는다.
   - 경합 시험(조회 중에 로그아웃하거나 같은 값의 다른 요청이 끝나는 경우)은 `@MockitoSpyBean`으로 조회 시점에 다른 요청을 끼워 넣어 결정적으로 만든다.
   - 구현 전에 `main`에서 회귀 시험이 실패하는 것을 먼저 본다.

## Context

### 문제: 연결 대기로 실패한 요청을 다시 보내도 성공하지 않는다

- db_timeouts/01(NSU-224)이 연결 대기 상한을 30초에서 1초로 줄였다. 순간 고갈에서 늦게라도 성공하던 요청이 이제 약 1초 뒤 실패한다.
- 실패 자체는 의도한 동작이다. 문제는 실패한 요청이 상태를 이미 바꿔 놓아, 같은 요청을 다시 보내도 성공하지 않는 경로다. db_timeouts/01 "알려진 한계"가 이 경로들을 적고 이 이슈로 넘겼다.

실측(Testcontainers, 운영 설정 `connection-timeout=1000`, 두 번 돌려 같은 결과. 진단용 시험은 커밋하지 않았다):

| 경로 | 실패 지점 | 걸린 시간 | 실패 뒤 상태 | 다시 보내면 |
|---|---|---|---|---|
| R1 재발급 | `AuthTokenService.refresh`의 사용자 조회(`findById`) | 1.1초, `500` | Refresh Token 키가 이미 없다 | `401 REFRESH_TOKEN_INVALID`. 다시 로그인해야 한다 |
| R2 OAuth 결과 교환(`LOGIN`) | `OAuthResultService.login`의 계정 조회(`findById`) | 1.0초 | 결과 코드가 이미 없다 | `400 OAUTH_RESULT_INVALID`. OAuth를 처음부터 다시 한다 |
| R3 OAuth 최종 가입(`POST /api/v1/auth/signup/artist/oauth`) | `OAuthSignupPersistenceService.createArtist`의 트랜잭션 시작(프록시) | 1.05초 | claim이 남는다(남은 TTL 약 29초) | `409 OAUTH_SIGNUP_IN_PROGRESS`. lease가 끝날 때까지 가입할 수 없다 |
| A1 AI 음원 등록(배경 작업) | `MusicTransactions.write`의 트랜잭션 시작(`ACTIVE` 전이) | 1.1초 | `attempts` 1, 60초 뒤로 미뤘다. AI 호출 1번은 이미 했다 | 1분 뒤 다시 점유한다 |
| E1 외부 계정 연결 | `ExternalAccountService.connectYoutube`의 트랜잭션 시작 | 1.0초 | 진행 값이 지워졌다 | 연결을 처음부터 다시 한다(설계대로, Excluded) |
| C1 OAuth 콜백 | `OAuthLoginService.completeAuthentication`의 계정 조회(파생 쿼리) | 1.2초 | 인가 요청이 지워졌다. 실패 결과(`OAUTH_AUTHENTICATION_FAILED`)를 저장하고 결과 화면으로 보낸다 | OAuth를 처음부터 다시 한다(설계대로, Excluded) |

- R1·R2·R3·A1·E1의 예외 사슬은 모두 `CannotCreateTransactionException` ← `org.hibernate.exception.JDBCConnectionException` ← `java.sql.SQLTransientConnectionException`이다. SQLState는 없다.
- C1은 트랜잭션을 열지 않는 파생 쿼리라 사슬 맨 앞이 `DataAccessResourceFailureException`(`DataAccessException`)이다. 콜백의 기존 `catch (DataAccessException)`이 받아 실패 결과로 보낸다.
- 버린 가설: Redis 실패(예외 사슬에 없다), 문장 상한(SQLState가 없고 약 1초에 끝난다), 토큰 만료(TTL이 충분히 남았다), claim 정리 실패(해제를 부르지 않는다).
- A1은 기본 설정에서 꺼져 있다(`music.ai-registration.enabled=false`). 켜는 조건은 music_upload/06 §15다. 시험은 켠 설정으로 돌렸다.

### 원인

- R1·R2: 값을 `GETDEL`로 먼저 꺼낸 뒤 DB를 읽는다. Spring Data JPA의 CRUD 메서드(`findById`)는 자기 읽기 전용 트랜잭션을 연다. 그 트랜잭션을 시작할 때 연결 대기가 끝나고, 그때 값은 이미 지워져 있다.
- R3: claim 해제는 가입 트랜잭션 본문 첫 줄에서 등록하는 `afterCompletion(STATUS_ROLLED_BACK)` 콜백에서만 한다. 트랜잭션 시작이 실패하면 본문이 돌지 않아 콜백이 없다. 그래서 "완료 통지 없는 예외"로 다뤄져 lease가 남는다.
- A1: `AudioRegistrationRun.apply`는 `BusinessException`만 `NOT_COUNTED`로 바꾼다. 트랜잭션 시작 실패는 `process()`의 `catch (RuntimeException)`으로 빠져 `BACKOFF`(attempts + 1, 1분 뒤)다. music_upload/06 §9는 쓰기 허가·잠금 대기 초과를 "기다리다 만 것"으로 보고 세지 않는다. 같은 종류인 연결 대기는 센다.

### 앞선 결정과의 관계

- API 07 §6은 "재발급은 이전 토큰을 먼저 지우고 새 토큰을 만든다. 그 뒤 단계가 실패하면 다시 로그인해야 한다"를 MVP 한계로 적었다. 이 ADR은 그 단계 중 DB 사용자 조회를 꺼내기 앞으로 옮긴다. Redis 저장과 Access Token 발급의 한계는 그대로다.
- authentication/01 Decision 4는 결과를 "꺼내(일회용, 꺼내면 지운다)" 결합을 비교한다. 같은 ADR의 콜백(Decision 2)은 이미 "읽고, 상수 시간으로 비교하고, 그 뒤에 지운다"를 쓴다. 이 ADR은 결과 교환을 그 모양으로 바꾼다. 결합이 맞지 않아도 지우는 규칙은 유지한다.
- artist-oauth-signup "저장·경합·실패 복구"는 "확정 rollback 완료 통지에만 claim을 해제한다"고 정했다. 트랜잭션을 시작하지 못한 경우는 되돌릴 것도 없는 경우다. 이 ADR은 그 경우를 해제 조건에 더한다.

## Rationale

### 일회용 값: 읽고 확인한 뒤 마지막에 꺼낸다 (Decision 1)

| 관점 | B. 읽고 확인한 뒤 마지막에 꺼낸다(선택) | A. 먼저 꺼내고, 실패하면 되돌린다 | B'. 새 토큰을 먼저 저장하고 마지막에 꺼낸다(재발급만) |
|---|---|---|---|
| 정확성 | DB·Redis 조회가 실패하면 값이 남는다. 성공은 마지막 `GETDEL`이 정하므로 값마다 한 번이다. 꺼낸 뒤 단계의 실패는 남는다(API 07 §6) | 되돌리는 쓰기도 실패할 수 있다(Redis 오류, 연결 끊김). 결과 코드를 되돌리려면 남은 TTL을 따로 알아야 한다. 되돌리기 전에 온 재시도는 `401`·`400`이다 | DB 실패와 Redis 저장 실패까지 살린다. 꺼내기에 진 요청이 저장한 새 토큰은 응답으로 나가지 않고 절대 만료까지 남는다 |
| 보안 | 조회 중에 로그아웃하면 마지막 `GETDEL`이 비어 `401`이다. 지금은 꺼낸 뒤 사용자를 읽는 동안의 로그아웃이 새 토큰 발급을 막지 못한다. 그 창이 DB 조회만큼 좁아진다. 결과 코드의 결합 비교는 첫 삭제 전에 같은 코드를 읽은 동시 요청 수만큼 일어날 수 있다(지금은 1번, 아래 "결합 비교 횟수"). 결과 코드를 아는 쪽이 다른 쿠키로 보낸 요청은 정상 교환이 조회하는 동안에도 그 교환을 `400`으로 만들 수 있다(지금은 정상 교환이 꺼내기 전까지만). 토큰은 발급되지 않는다(Decision 4) | 꺼낸 뒤 로그아웃한 토큰을 되돌리기가 되살린다. 로그아웃이 무효가 된다 | 로그아웃 경합은 B와 같다. 쓸 수 없는 토큰이 Redis에 남는다 |
| 성능(응답 시간, 외부 호출 대기, 스레드·연결 점유, 재시도 비용) | 성공 경로에 Redis 왕복이 1번 는다(`GET`, 밀리초 단위). 거절 경로는 `GET` + `DEL`이다. 요청 하나의 DB 조회 수는 같다. 같은 값으로 동시에 보낸 요청은 첫 `GETDEL` 전까지 모두 조회한다(지금은 이긴 요청만, 아래 "동시 중복 요청의 조회"). 연결 대기로 실패한 요청은 재시도 1번으로 끝난다 | 성공 경로는 지금과 같다. 실패 경로에 되돌리는 쓰기 1번이 는다 | 성공 경로에 Redis 쓰기가 1번 늘고, 꺼내기에 진 요청도 새 토큰을 저장한다 |
| 메모리 | 차이 없음 | 차이 없음 | 꺼내기에 진 요청마다 키 하나(약 200바이트)가 절대 만료까지 남는다 |
| 확장성(실서비스 규모) | 차이 없음. 성공 판정은 Redis 한 곳의 `GETDEL`이라 서버 수와 무관하다 | 차이 없음 | 차이 없음 |
| 운영 부담 | 차이 없음 | 되돌리기 실패를 로그로 따로 봐야 한다 | 남는 토큰이 사용자별 키 상한(API 07 §6 후속)의 셈에 섞인다 |
| 사용자 경험 | 순간 고갈 뒤 같은 토큰·결과 코드로 다시 보내면 성공한다. 다시 로그인하거나 OAuth를 처음부터 하지 않는다 | 되돌리기가 끝난 뒤의 재시도만 성공한다 | B와 같고, Redis 저장 실패 뒤에도 다시 보내면 성공한다 |
| 구현량 | 저장소 읽기 메서드 둘(`find`)과 결과 삭제 하나(`discard`), 두 서비스의 순서 변경 | 저장소에 남은 TTL을 알고 되돌리는 쓰기, 두 서비스의 예외 처리 | `AuthTokenIssuer`의 공개 메서드를 나눠야 한다(Access Token, Refresh Token 저장, 꺼내기 순서) |

- 권장안이 이기는 관점: 보안(로그아웃한 토큰을 되살리지 않고, 로그아웃 경합이 좁아진다), 정확성(되돌리는 쓰기의 실패가 없다), 구현량(서비스 공개 메서드와 `AuthTokenIssuer`가 그대로다).
- 권장안이 지는 관점: 성능(성공 경로의 Redis 왕복 1번, 동시 중복 요청의 조회)과 결합 비교 횟수다. 둘 다 아래 이유로 받아들인다.

#### 결합 비교 횟수

- 지금은 첫 `GETDEL`에 이긴 요청 하나만 결합을 비교한다.
- B에서는 결과를 읽은 뒤 첫 삭제(`discard` 또는 `GETDEL`)가 끝나기 전에 같은 코드를 읽은 요청이 각자 한 번 비교한다. 그 창은 Redis 왕복 몇 번이다. 결합이 맞지 않아 지우는 쓰기가 실패했을 때도 결과가 남아 다시 비교될 수 있다.
- 비교 대상은 32바이트 난수 nonce의 digest다. 비교가 몇 번 늘어도 맞힐 확률은 무시할 수 있다. 비교는 지금처럼 `MessageDigest.isEqual`(상수 시간)이다. 결과 코드의 수명 1분도 그대로다.
- 결합이 맞지 않은 요청이 결과를 지우므로 그 뒤의 요청은 비교하지 못한다. "같은 코드로 여러 번 시도해 쿠키를 맞히는 시도를 막는다"(authentication/01 Rationale)는 차례로 보내는 시도에 대해 그대로다.
- 콜백(authentication/01 Decision 2)은 결합이 맞지 않으면 인가 요청을 지우지 않는다. 그래서 콜백의 비교 횟수에는 상한이 없다. 같은 nonce 강도에 기대는 판단이다.
- 결합이 맞지 않는 요청은 DB 연결을 쓰지 않는다. 읽기, 비교, 지우기가 Redis에서 끝난다.
- 결합이 맞지 않는 요청은 지우기(`DEL`) 1번만큼 늦게 응답한다. 응답 시간으로 그 코드가 있었는지 알 수 있지만, 그 코드는 이미 지워졌다.
- 결합 비교를 꺼낸 뒤로 미루면 비교 1번을 지킬 수 있다. 하지만 결합이 맞지 않는 요청도 계정·가입 세션을 조회하게 되고, 그 조회가 실패하면 `400` 대신 오류 응답을 받는다(Rejected).
- 이 자리는 authentication/01의 규칙에 닿아 사용자에게 물었고, 2026-12-09 사용자가 읽은 직후 비교를 승인했다(머리말 "사람 확인").

#### 동시 중복 요청의 조회

- 같은 토큰으로 동시에 보낸 재발급은 첫 `GETDEL` 전까지 모두 사용자를 읽는다. 조회 하나는 기본 키 한 건이다.
- 유효한 토큰이 있어야 하므로 이 부하는 자기 계정의 토큰으로만 만들 수 있다. 로그인한 사용자가 다른 조회 API로 만들 수 있는 부하와 같은 종류다.
- 재발급·로그아웃에 요청 제한이 없다는 판단(API 07 §6)은 토큰 추측과 Redis 키 증가를 근거로 했다. 이 ADR은 그 근거를 바꾸지 않는다.

#### 단계별 실패 뒤 값

| 실패한 단계 | 값 |
|---|---|
| 읽기(`GET`), Redis 오류 | 남는다 |
| 거절 사유를 확인한 뒤 지우기(`DEL`) | 남는다. 다음 요청이 같은 사유로 다시 지운다 |
| DB·Redis 조회 | 남는다 |
| 꺼내기(`GETDEL`) | Redis가 실행했으면 없고, 아니면 남는다. 연결이 끊긴 명령의 재전송은 API 07 §6이다 |
| 새 Refresh Token 저장, Access Token 발급 | 없다(API 07 §6) |

### OAuth 가입 claim: 시작 실패만 바로 푼다 (Decision 2)

- `CannotCreateTransactionException`은 트랜잭션 매니저가 트랜잭션을 시작하지 못했을 때 던진다. Spring 7.0.9에서 이 예외를 만드는 곳은 `JpaTransactionManager.doBegin`, `DataSourceTransactionManager.doBegin`, JPA 저장점 생성(`createSavepoint`, 중첩 트랜잭션)뿐이다.
- 하위 타입 둘(`NestedTransactionNotSupportedException`, `TransactionSuspensionNotSupportedException`)도 시작·중단 단계에서 난다. 커밋·롤백 실패는 `TransactionSystemException` 계열이라 섞이지 않는다.
- 그래서 경계에서 이 타입을 받으면 가입 트랜잭션은 아무것도 쓰지 않았다. 원인(연결 대기, 연결 거부, 연결 설정 실패)과 상관없이 claim을 풀어도 된다.
- 본문 안에서 다른 트랜잭션의 시작이 실패해 이 타입이 올라와도 안전하다. 본문의 예외라 가입 트랜잭션은 롤백되고, 롤백이 확정되면 기존 콜백이 이미 해제했다. 두 번째 해제는 소유자 비교라 아무것도 바꾸지 않는다. 롤백이 실패하면 경계에는 롤백 예외가 와서 lease를 유지한다.

| 관점 | 가. 경계 예외 타입이 `CannotCreateTransactionException`이면 바로 해제(선택) | 나. 원인 사슬에 연결 대기 실패가 있으면 바로 해제 | 다. lease를 줄인다(30초 → 수 초) | 라. 가입 트랜잭션을 `TransactionTemplate`으로 바꿔 시작 실패를 직접 받는다 |
|---|---|---|---|---|
| 정확성 | 시작하지 못한 트랜잭션만 푼다. 원인과 상관없이 쓴 것이 없다. 커밋 결과 미상은 지금처럼 lease를 유지한다 | 연결 대기만 푼다. 다른 시작 실패(연결 거부 등)는 lease 동안 `409`가 남는다. "쓴 것이 없다"를 원인으로 간접 추정한다 | 커밋 결과 미상에서도 짧은 lease 뒤 다른 요청이 들어온다. 커밋이 lease보다 늦으면 두 요청이 함께 저장을 시도한다(DB UNIQUE가 막는다) | 가와 같다 |
| 보안 | 차이 없음. 해제는 소유자 비교라 다른 요청의 claim을 풀지 못한다 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능(응답 시간, 외부 호출 대기, 스레드·연결 점유, 재시도 비용) | 실패 경로에 Redis 해제 1번이 는다. 성공 경로는 그대로다 | 가와 같다 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성(실서비스 규모) | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 해제 실패 warn 로그 한 줄 | 가와 같다 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 순간 고갈 뒤 바로 다시 가입하면 성공한다. 지금은 약 29초 동안 `409`다 | 연결 대기에서는 가와 같다 | `409` 시간이 짧아질 뿐 남는다 | 가와 같다 |
| 구현량 | catch 한 곳과 시험 | 가와 같다(NSU-226의 판별을 쓴다) | 설정 한 줄 | 강석윤 님의 두 파일에서 선언적 트랜잭션과 확정 rollback 콜백 구조를 다시 짠다 |

- 권장안이 이기는 관점: 정확성(쓴 것이 없다는 사실을 예외 타입으로 직접 안다), 사용자 경험(시작 실패면 원인과 상관없이 바로 다시 가입할 수 있다), 구현량(라보다 작다).

### AI 음원 등록: 연결 대기는 세지 않는다 (Decision 3)

- music_upload/06 §9는 쓰기 허가·잠금 대기 초과를 "기다리다 만 것"으로 보고 세지 않는다(`NOT_COUNTED`). 연결 대기도 같은 종류다. 전이는 아무것도 쓰지 않았고, 다음 시도에서 AI는 다시 추론하지 않는다(같은 PUT에 `200` 재사용, profile을 알면 GET).
- 세는 값의 쓰임은 다음 시도까지의 간격뿐이다. J1 "가"(횟수·시간으로 포기하지 않는다)라 횟수가 차서 끝나는 일이 없다.

| 관점 | 가. 전이 트랜잭션을 helper로 감싼다(선택) | 나. `AudioRegistrationRun.apply`에서 감싼다 | 다. 시작 실패(`CannotCreateTransactionException`) 전체를 세지 않는다 | 라. 세되 간격만 짧게 한다 |
|---|---|---|---|---|
| 정확성 | 전이 트랜잭션의 연결 대기만 바꾼다(전이 밖 문장의 연결 대기는 `process()` catch가 같은 규칙으로 받는다, Decision 3). 커밋 뒤 통지(`ActiveNotifier`)와 실패 알림은 그대로다 | 람다 전체(전이, 커밋 뒤 통지·알림)가 대상이다. 커밋 뒤에 난 연결 대기도 "적용하지 못함"으로 기록한다 | 연결은 얻었지만 트랜잭션 시작 단계가 실패한 경우도 세지 않는다. DB 접속 불가·인증 실패 같은 연결 생성 실패는 Hikari가 대기 상한 뒤 같은 `SQLTransientConnectionException`으로 던지므로 가에서도 세지 않는다. 그때는 점유 문장부터 실패해 AI를 부르지 않는다 | 가와 같은 대상이지만 새 연기 종류(`DeferKind`)가 필요하다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능(응답 시간, 외부 호출 대기, 스레드·연결 점유, 재시도 비용) | 풀이 계속 차 있으면 점유부터 실패해 AI를 부르지 않는다. 점유는 되고 전이만 되풀이 실패하면 tick(10초)마다 AI 확인 호출(GET 또는 같은 PUT의 `200`)이 간다. 쓰기 허가·잠금 대기 초과와 같은 조건이다 | 가와 같다 | 원인이 이어지는 시작 실패에서도 10초마다 같은 곡을 다시 점유하고 AI를 부른다 | 간격만큼 호출이 준다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성(실서비스 규모) | 차이 없음. 서버가 여럿이어도 점유는 한 문장이 승자를 정한다(§5) | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 로그는 쓰기 허가·잠금 대기 초과와 같은 `result=RELEASED`, `error=MUSIC_UPLOAD_UNAVAILABLE`이다 | 커밋 뒤 실패가 `RELEASED`로 남아 로그를 잘못 읽게 한다 | 원인 모를 실패도 횟수가 늘지 않아 로그만으로는 기다린 것과 구별되지 않는다 | 새 연기 종류의 로그를 읽어야 한다 |
| 사용자 경험 | 순간 고갈 뒤 다음 tick(약 10초)에 이어진다. 지금은 1분 뒤다 | 가와 같다 | 가와 같다 | 간격만큼 늦다 |
| 구현량 | `RevisionTransitions` 한 곳과 시험 | `AudioRegistrationRun` 한 곳과 시험 | `apply`의 catch 하나와 시험 | `AttemptResult`·`postpone`·§9 표·시험 |

- 권장안이 이기는 관점: 정확성(감싸는 범위가 전이 트랜잭션뿐이다), 성능(원인 모를 실패는 지금처럼 간격을 늘린다).

#### 해제도 연결 대기로 실패할 때

- 전이가 연결 대기로 실패한 직후라 해제도 같은 고갈을 만나기 쉽다. 지금 코드는 해제 예외를 `process()`의 catch가 받아 `BACKOFF`를 부른다. 그때 풀이 돌아왔으면 `attempts`가 늘고 곡이 1분 이상 밀린다. `BACKOFF`도 실패하면 점유가 lease(10분) 동안 남고, `max-in-flight=1`이면 다른 곡도 그동안 점유되지 않는다.
- 같은 `lease_token`으로 해제만 다시 시도한다. 해제는 멱등이고 AI를 부르지 않는다. 시도마다 연결 대기 상한(약 1초)과 쉬는 1초를 더해 약 2초다.
- 다시 시도하는 상한을 점유 끝(`deadline-margin` 전)으로 둔 이유: 포기해도 점유 자리는 lease가 끝날 때까지 전역 사용 수에 남는다. 그래서 점유 끝까지 다시 시도해도 다른 곡이 더 늦어지지 않는다. 그 안에 풀이 돌아오면 정한 결과(`Retry-After` 포함)를 그대로 쓴다. 상한을 `backoff.base`(1분)로 두면 1분 넘는 고갈 뒤 lease 만료에서 `Retry-After`보다 일찍 다시 보낼 수 있었다(설계 리뷰 지적 2). 점유 끝 너머로 계속 시도하는 안은 다음 tick의 점유와 경주가 생겨 완전히 막지 못하고, 스레드가 장애 길이만큼 묶여 받지 않았다. 새 설정을 더하지 않는다.
- 상한을 넘으면 lease 만료에 맡긴다. 계속 되풀이하면 서버가 내려갈 때까지 작업 스레드가 묶인다.


### 응답 코드를 바꾸지 않는 이유 (Decision 4)

- 이 ADR은 실패 뒤 상태만 고친다. 응답 코드는 NSU-226이 `503` + `Retry-After`로 통일한다.
- 지금 응답은 `500`이라 클라이언트는 응답만 보고 다시 보내도 되는지 알 수 없다. 그래도 값이 남으므로 같은 요청을 다시 보내면 성공한다.

## 설계 상세

### 공개 인터페이스

| 타입 | 더하는 메서드 | 계약 |
|---|---|---|
| `RefreshTokenStore`(`identity/security`) | `Optional<StoredRefreshToken> find(String token)` | Redis `GET`으로 읽는다. `null`·공백·없는 토큰은 empty다. 읽을 수 없는 값은 이 메서드가 지우고(`DEL`) warn 로그를 남긴 뒤 empty다(`consume`과 같은 로그). Redis 오류는 예외로 던진다. 값이 있어도 성공 판정이 아니다. 성공은 `consume`이 정한다(Javadoc에 적는다) |
| `OAuthResultStore`(`identity/oauth`, 구현 `RedisOAuthResultStore`) | `Optional<OAuthResult> find(String code)` | 같은 규칙이다 |
| `OAuthResultStore` | `void discard(String code)` | `DEL`이다. 없어도 같은 결과다(멱등). `null`·공백 코드는 아무것도 하지 않는다(`RefreshTokenStore.revoke`와 같다). Redis 오류는 예외로 던진다 |

- 바뀌지 않는 것: `RefreshTokenStore.issue`·`consume`·`revoke`, `OAuthResultStore.consume`·`saveLogin`·`saveSignupRequired`·`saveError`, `AuthTokenIssuer`, `AuthTokenService.refresh`·`logout`, `OAuthResultService.exchange`, `ArtistOAuthSignupService.signup`, `OAuthSignupStateStore`, `RevisionTransitions.activate`·`fail`, `AudioRegistrationRun.process`. 시그니처와 반환 의미가 그대로다.
- 꺼낼 때는 기존 `consume`을 쓴다. 키는 발급 때 한 번만 쓰므로(키는 난수 값의 digest다) 읽은 값과 꺼낸 값은 같다. 서비스는 `consume`이 비었는지만 본다.
- 거절 뒤 지우기는 재발급이 기존 `revoke`, 결과 교환이 새 `discard`를 쓴다. 이름이 다른 이유: `revoke`는 로그아웃에도 쓰는 토큰 폐지다. 결과 코드에는 폐지할 권한이 없고, 저장소의 기존 로그("읽을 수 없는 OAuth 결과 값을 폐기했다")와 같은 말로 `discard`를 쓴다.
- `OAuthResultStore`의 구현은 `RedisOAuthResultStore` 하나다. 메서드를 더해도 다른 구현이 깨지지 않는다. `RefreshTokenStore`는 클래스라 더하기만 한다.
- 기존 단위 시험의 Mockito mock은 stub하지 않은 `find`에 `Optional.empty()`를 돌려준다. 그래서 `consume`만 stub한 시험은 컴파일되지만 다른 이유로 거절된다(테스트 기준 12).

### 바뀌는 파일(구현 세션)

| 파일 | 바뀌는 것 | 최초 작성자 |
|---|---|---|
| `backend/src/main/java/com/nsu/capstone/identity/security/RefreshTokenStore.java` | `find` | 강석윤(PR 특이사항) |
| `backend/src/main/java/com/nsu/capstone/identity/application/AuthTokenService.java` | `refresh` 순서(Decision 1) | 강석윤(PR 특이사항) |
| `backend/src/main/java/com/nsu/capstone/identity/oauth/OAuthResultStore.java`, `RedisOAuthResultStore.java` | `find`·`discard` | 강석윤(PR 특이사항) |
| `backend/src/main/java/com/nsu/capstone/identity/application/OAuthResultService.java` | `exchange` 순서(Decision 1) | 강석윤(PR 특이사항) |
| `backend/src/main/java/com/nsu/capstone/identity/application/ArtistOAuthSignupService.java` | 시작 실패 해제(Decision 2) | 강석윤(PR 특이사항) |
| `backend/src/main/java/com/nsu/capstone/music/RevisionTransitions.java` | `underArtistLock`을 helper로 감싼다(Decision 3) | 김동엽 |
| `backend/src/main/java/com/nsu/capstone/music/AudioRegistrationRun.java` | `NOT_COUNTED` 해제의 연결 대기 재시도(Decision 3) | 김동엽 |
| `backend/src/main/java/com/nsu/capstone/music/AudioRegistrationTable.java` | 점유 문장이 남은 lease 시간을 함께 돌려준다 | 김동엽 |
| `backend/src/main/java/com/nsu/capstone/music/ClaimedRevision.java` | 점유 끝 기한(메모리)을 들고 다닌다 | 김동엽 |
| `backend/src/main/java/com/nsu/capstone/music/MusicConfig.java` | `AudioRegistrationRun`에 `deadline-margin`을 넘긴다 | 김동엽 |
| 기존 시험: `AudioRegistrationRunIntegrationTest`, `AudioRegistrationScenarioIntegrationTest`, `AudioRegistrationConsentIntegrationTest`, `AudioRegistrationInputRejectionIntegrationTest` | `AudioRegistrationRun` 생성자 인자 한 줄 | 김동엽 |
| 기존 시험: `AuthTokenServiceTest`, `OAuthResultServiceTest`, `ArtistOAuthSignupServiceTest` | `find` stub과 새 동작 시험 | 강석윤(PR 특이사항) |
| 새 시험 파일: `ConnectionWaitRetryIntegrationTest`, `AudioRegistrationConnectionWaitIntegrationTest` | 풀 고갈 회귀 시험(R1·R2·R3), A1 회귀 시험 | 새 파일 |

- 처음 표에 있던 `TokenRefreshLogoutIntegrationTest`·`RefreshTokenStoreIntegrationTest`·`OAuthRedisStoreIntegrationTest`는 고치지 않았다. 새 동작 시험은 새 파일에 두었다.

- 새 운영 코드 파일은 없다. 그래서 `lombok-style-files.txt`는 바뀌지 않는다.
- `AudioRegistrationRunIntegrationTest`는 #371(2026-12-08 머지, 이 브랜치의 기준 커밋 뒤)이 고쳤다. 구현 세션은 시작 전에 `origin/main`을 병합한다. A1 시험은 새 파일에 둔다.
- `MusicTransactions`와 공유 파일(`ErrorCode`, `GlobalExceptionHandler`, `docs/api/00_conventions.md`)은 고치지 않는다. NSU-226이 고친다.

### 테스트 기준

1. R1 회귀(운영 설정): 사용자 조회에서 연결 대기가 끝나면 오류 응답이고 Refresh Token 키가 남는다. 빌린 연결을 돌려준 뒤 같은 토큰으로 다시 보내면 `200`이다. 그 뒤 옛 토큰은 `401`이다.
2. R1 경합: 사용자 조회 중에 같은 토큰으로 로그아웃하면 이 재발급은 `401`이고 새 Refresh Token 키가 생기지 않는다.
3. R1 경합: 사용자 조회 중에 같은 토큰의 다른 재발급이 끝나면 이 재발급은 `401`이다. 성공은 하나다.
4. R1 거절: 절대 만료, 사용자 없음, `ACTIVE`가 아님, 읽을 수 없는 값은 `401`이고 키가 지워진다. 기존 `tokenPastAbsoluteExpiryIsRejectedEvenIfKeyRemains`, `inactiveUserCannotRefreshAndTokenIsConsumed`, `deletedUserCannotRefresh`는 고치지 않고 통과한다.
5. R2 회귀: `LOGIN` 결과의 계정 조회에서 연결 대기가 끝나면 오류 응답이고 결과 코드가 남는다. 빌린 연결을 돌려준 뒤 다시 교환하면 성공한다.
6. R2 결합: 결합이 맞지 않으면 `400`이고 결과를 지운다. 그 뒤 같은 코드를 맞는 쿠키로 보내도 `400`이다. 결합이 맞지 않는 요청은 계정·가입 세션을 조회하지 않는다.
7. R2 거절: 계정 없음·비활성, 가입 세션 없음은 `400`이고 결과를 지운다. `ERROR`·`SIGNUP_REQUIRED` 결과도 한 번만 교환된다.
8. R2 경합: 계정 조회 중에 같은 코드의 다른 교환이 끝나면 이 교환은 `400`이다.
8a. R2 경합: 결합이 맞는 요청의 계정 조회 중에 같은 코드를 다른 쿠키로 보낸 요청이 결과를 지우면, 두 응답 모두 `400 OAUTH_RESULT_INVALID`이고 Refresh Token 키가 생기지 않는다(토큰 발급 0번).
9. R3 회귀: 가입 트랜잭션 시작에서 연결 대기가 끝나면 오류 응답이고 claim이 바로 없다. 빌린 연결을 돌려준 뒤 같은 세션으로 다시 가입하면 `201`이다.
10. R3 단위: `CannotCreateTransactionException`과 하위 타입이면 자기 소유자로 `release`를 한 번 부르고 원래 예외를 던진다. `release`가 실패해도 원래 예외를 던진다. 다른 예외는 해제하지 않는다(기존 `uncertainTransactionExceptionDoesNotImmediatelyReleaseClaim`이 고치지 않고 통과한다).
11. A1 회귀: `ACTIVE` 전이의 트랜잭션 시작에서 연결 대기가 끝나면 `attempts`가 그대로이고, `lease_token`이 비고, `next_attempt_at ≤ now()`다. 연결 대기가 아닌 시작 실패는 `attempts`가 1 늘고 backoff 시각이다.
11a. A1 해제 재시도: `ACTIVE` 전이가 연결 대기로 실패하고 첫 해제도 연결 대기로 실패한 뒤 풀이 돌아오면, `attempts`가 그대로이고 `lease_token`이 비고 `next_attempt_at ≤ now()`다. `max-in-flight=1`에서 다음 tick에 다른 대기 곡을 점유할 수 있다.
11b. A1 해제 포기: 해제가 점유 끝 `deadline-margin` 전까지 계속 연결 대기로 실패하면 예외 없이 끝나고, `attempts`와 `lease_token`이 그대로이며 `result=RELEASE_PENDING` warn 로그가 남는다. `backOff`는 불리지 않는다. 연결 대기가 아닌 해제 실패는 지금처럼 `backOff`를 부른다. 시험은 lease와 `deadline-margin`을 짧게 주고, 해제 실패는 Mockito spy로 만든다.
11c. A1 전이 밖: 시도 중 전이 밖의 DB 문장(예: `rememberProfile`)이 연결 대기로 실패하면 `attempts`가 그대로이고 점유가 풀린다(`next_attempt_at ≤ now()`). 연결 대기가 아닌 예외는 지금처럼 `attempts`가 1 는다.
11d. A1 입력 거절 해제: 창구 커밋 뒤 해제가 연결 대기로 한 번 실패한 뒤 풀이 돌아오면 점유가 풀리고 `alerts.inputRejected`가 한 번 불린다.
11e. A1 `BACKOFF` 쓰기: `BACKOFF`로 정한 시도의 `backOff`가 연결 대기로 한 번 실패한 뒤 풀이 돌아오면 `attempts`가 정확히 1 늘고 `next_attempt_at`이 정한 간격(`Retry-After` 포함)을 따른다. 해제로 바뀌지 않는다.
11f. A1 거절 답 뒤 되돌리기: AI가 PUT에 `429` + `Retry-After: 600`을 주고 되돌리기(`restoreBusy`)가 연결 대기로 한 번 실패하면, 시도가 끊기지 않고 `attempts`가 1 늘고 `next_attempt_at`이 약 600초 뒤(`backoff.max` 이하)다. `ai_busy_until`은 게이트가 쓴 값 그대로다. 연결 대기가 아닌 되돌리기 실패는 지금처럼 `process()`의 catch로 간다.
11g. A1 점유 끝까지 재시도: `Retry-After`로 정한 `backOff`가 `backoff.base`보다 길게 연결 대기로 실패한 뒤, 재시도를 멈추는 시각(점유 끝 `deadline-margin` 전)보다 먼저 풀이 돌아오면 `attempts`가 정확히 1 늘고 `next_attempt_at`이 `Retry-After`를 따른다. 재시도를 멈춘 뒤 lease 만료 전에 풀이 돌아오는 경우는 이 시험의 범위가 아니다(11b의 포기, 알려진 한계). 시험은 `backoff.base`를 lease보다 짧게 주고, 풀 복구 시점을 타이머가 아니라 `backOff` 호출 순서로 정한다(1·2번째 호출은 연결 대기로 실패, 3번째 호출에서 복구).
12. 기존 시험은 같은 이유로 통과해야 한다. `consume`만 stub한 단위 시험은 `find`가 비어 다른 이유로 `400`·`401`이 날 수 있다. 그런 시험은 `find`를 함께 stub하고, 오류 코드와 호출 순서로 이유를 확인한다.
13. 구현 전에 1·5·9·11·11a가 `main`에서 실패하는 것을 먼저 본다(11c·11d는 고치기 전 코드에서 실패하는 것을 먼저 본다).

### 바뀌는 문장(이 PR의 문서)

| 파일 | 고치는 곳 | 고친 뒤(요지) | 최초 작성자 |
|---|---|---|---|
| `docs/api/07_auth_tokens.md` | §2 표의 "재발급" 행 | `GET`으로 읽어 확인한 뒤 마지막에 `GETDEL`로 꺼낸다. 거절할 때는 `DEL`로 지운다 | 강석윤(PR 특이사항) |
| 같은 파일 | §4 처리 순서와 "거절된 토큰도 이미 지워졌다" | Decision 1의 순서다. 거절한 토큰은 지운다. 사용자 조회가 실패하면 토큰이 남는다 | 강석윤(PR 특이사항) |
| 같은 파일 | §6 "재발급은 이전 토큰을 먼저 지우고…"와 OAuth 로그인 문장 | 사용자·계정 조회는 꺼내기 전이다. 꺼낸 뒤 단계(Redis 저장, Access Token 발급)의 한계는 그대로다 | 강석윤(PR 특이사항) |
| `docs/api/artist-oauth-signup.md` | "OAuth 브라우저 결합" 표의 결과 교환 행 | 결과를 읽어 결합을 확인하고, 조회를 마친 뒤 꺼낸다(일회용). 결합이 맞지 않거나 거절한 결과는 지운다. 조회가 실패하면 결과가 남는다 | 강석윤(PR 특이사항) |
| 같은 파일 | "저장·경합·실패 복구"의 claim 해제 두 줄 | 트랜잭션을 시작하지 못했으면 바로 해제한다 | 강석윤(PR 특이사항) |
| `docs/adr/authentication/01_oauth_browser_binding.md` | 머리말 "변경" 줄, Decision 4 첫 항목, Rationale "결과 교환에서 불일치해도 소비하는 이유" | 읽어서 비교하고 맞지 않으면 지운다. 동시 요청의 비교 횟수 | 김동엽 |
| `docs/adr/music_upload/06_ai_audio_registration.md` | §3 `RevisionTransitions` 행, §9 `NOT_COUNTED` 항목, 시험표의 포기 기준 행 | 전이 트랜잭션의 연결 대기 실패를 더한다. §9에 `NOT_COUNTED` 해제의 연결 대기 재시도를 더한다 | 김동엽 |
| `docs/adr/db_timeouts/01_connection_wait_timeout.md` | "알려진 한계"의 NSU-228 항목 | 이 ADR 링크. 하위 항목은 01을 정할 때의 동작이라고 밝힌다 | 김동엽 |

- `docs/api/07_auth_tokens.md`의 응답 코드 문장(`500`)은 NSU-226이 고친다. 이 PR은 값이 남는지에 관한 문장만 고친다. 같은 줄을 두 PR이 고치면 뒤에 머지하는 PR이 맞춘다.

## Consequences

좋아지는 것:

- 순간 고갈 뒤 같은 Refresh Token·결과 코드로 다시 보내면 성공한다. 다시 로그인하거나 OAuth를 처음부터 하지 않는다.
- OAuth 가입은 순간 고갈 뒤 바로 다시 보내면 된다.
- AI 등록은 순간 고갈을 실패로 세지 않고 다음 tick에 이어진다. 끝내는 쓰기까지 연결 대기로 실패해도, 재시도를 멈추는 시각(점유 끝 `deadline-margin` 전)보다 먼저 풀이 돌아와 다시 쓴 쓰기가 성공하면 정한 결과를 그대로 쓴다(`Retry-After` 포함). 그 뒤에 풀이 돌아오는 경우는 아래 "알려진 한계"다.
- 로그아웃이 진행 중인 재발급을 막지 못하는 창이 DB 조회만큼 좁아진다.

나빠지는 것:

- 재발급·결과 교환의 성공 경로에 Redis 왕복이 1번 는다.
- 같은 값으로 동시에 보낸 요청은 진 요청도 조회를 한다.
- 결과 코드의 결합 비교가 동시 요청 수만큼 일어날 수 있다(Rationale "결합 비교 횟수").
- 결과 코드를 아는 쪽이 다른 쿠키로 보낸 요청이 정상 교환의 조회 중에 결과를 지우면 정상 교환도 `400`이다. 그 창이 조회 시간만큼 길어진다(Decision 4).
- AI 등록에서 끝내는 쓰기를 다시 시도하는 동안(최대 점유 끝 `deadline-margin` 전, 기본 약 9분) 작업 스레드 하나가 잡혀 있다. 점유 자리는 포기해도 lease 끝까지 잡혀 있으므로 더 늘지 않는다. 장애 중 DB 연결 시도는 약 2초에 1번이다.
- PUT 거절 답 뒤 되돌리기를 연결 대기로 건너뛰면 `ai_busy_until`이 게이트가 쓴 기한까지 남는다. `max-in-flight=1`이면 다른 곡의 PUT이 그만큼 늦는다.

알려진 한계:

- 꺼낸 뒤 단계(새 Refresh Token 저장, Access Token 발급, OAuth 로그인의 Refresh Token 저장)가 실패하면 지금처럼 다시 로그인하거나 OAuth를 처음부터 한다(API 07 §6).
- 응답은 지금처럼 `500`이다. 클라이언트는 응답만으로 다시 보내도 되는지 알 수 없다. NSU-226이 `503` + `Retry-After`로 바꾼다.
- AI 등록에서 끝내는 쓰기가 점유 끝까지 연결 대기로 실패하면 점유는 lease(10분)가 끝난 뒤 풀린다(횟수 그대로). `max-in-flight=1`이면 그동안 다른 곡도 점유되지 않는다. 풀이 그만큼 차 있으면 점유 문장도 실패하므로 그 시간에는 어차피 점유할 수 없다.
- 외부 계정 연결, 행사 추천 응답 조립, 판정 기록 실패 뒤의 `BACKOFF`, 게이트 `UNKNOWN`의 `BACKOFF`, 입력 거절 창구의 예외는 그대로다(Excluded). 이 셋은 연결 대기여도 각자 안에서 `BACKOFF`로 정한다.
- AI가 준 `Retry-After`가 lease보다 길고, 끝내는 쓰기가 재시도를 멈추는 시각(점유 끝 `deadline-margin` 전)까지 연결 대기로 실패하면, lease 만료 뒤 첫 점유가 `Retry-After`보다 일찍 같은 곡의 PUT을 보낼 수 있다. 재시도를 멈춘 뒤 lease 만료 전에 풀이 돌아와도 다음 시각은 저장되지 않으므로 이 경우도 포함한다. 예: 기본 lease 10분에 `Retry-After: 1200`이면 약 9분에 쓰기를 포기하고, 9분 30초에 풀이 돌아와도 10분 뒤 새 점유가 20분보다 일찍 PUT을 보낼 수 있다. 서버가 죽은 시도를 lease 만료 뒤 다시 시도하는 규칙(music_upload/06 §5)과 같은 경우로 본다. PUT 전에 보수적인 다음 시각을 미리 쓰는 안은 받지 않았다. `Retry-After`는 PUT 전에 알 수 없어 `backoff.max`(1시간)로 써야 하고, 그러면 서버가 죽은 시도까지 그만큼 늦어진다. 서버 메모리에 다음 시각을 들고 있는 안은 재시작과 다른 서버의 점유를 막지 못해 받지 않았다.
- DB 접속 불가·인증 실패도 Hikari가 연결 대기 실패와 같은 예외로 알려 세지 않는다. 그동안은 점유 문장부터 실패해 AI를 부르지 않는다.

다시 볼 조건:

- 재사용 탐지(API 07 §6 후속)를 설계할 때. B에서 경합에 진 요청은 "읽기는 성공, 꺼내기는 실패"다. 이 경우를 재사용으로 볼지 정한다.
- 결과 교환에 새 결과 종류를 더할 때. 그 종류의 조회도 꺼내기 전에 둔다.
- 트랜잭션 매니저를 바꾸거나(JTA 등) 가입 저장에 중첩 트랜잭션(NESTED)을 쓸 때. `CannotCreateTransactionException`이 "아무것도 쓰지 않았다"를 뜻하는지 다시 확인한다.

## Excluded

| 항목 | 이유 |
|---|---|
| 외부 계정 연결(`ExternalAccountService.connect`) | 플랫폼 인가 코드 교환(redeem)이 이미 끝나 인가 코드를 다시 쓸 수 없다(RFC 6749 §4.1.2, PKCE). 진행 값을 남겨도 재시도는 실패한다. 기존 시험 `플랫폼_호출이_실패하면_DB는_바뀌지_않고_진행_값은_소모된다`와 external_links/00이 받아들인 동작이다 |
| 응답 코드(`503` + `Retry-After`) | NSU-226 |
| 행사 추천 커밋 뒤 응답 조립 실패 | API 02 §1·§5.2가 정한 동작이다(결과는 저장되고 하루 횟수에 든다) |
| 꺼낸 뒤 Redis 저장 실패 | API 07 §6이 받아들인 한계다. 살리려면 B'가 필요하다(Rejected) |
| 게이트 `UNKNOWN`의 `BACKOFF` | music_upload/06 §6 |
| 판정 기록 실패 뒤의 `BACKOFF` | music_upload/06 §7 0 |
| 입력 거절 창구의 예외 | music_upload/06 §11과 music_upload/05 §6: 창구의 예외는 `BACKOFF`다. 판정이 기록돼 있어 AI를 다시 부르지 않는다 |
| `RedisVerificationChallengeStore`의 Lua `GETDEL` | DB를 읽지 않는다. 운영 코드에서 `GETDEL`을 쓰는 네 곳(`RefreshTokenStore`, `RedisOAuthResultStore`, `RedisVerificationChallengeStore`, `AuthorizationStore`)을 모두 확인했다. DB 조회 앞에서 꺼내는 곳은 R1·R2와 E1이다(E1은 첫 행) |
| OAuth 콜백(C1) | 이미 실패 결과(`OAUTH_AUTHENTICATION_FAILED`)를 저장하고 결과 화면으로 보낸다(Context 실측). 콜백에 오기 전에 Provider 인가 코드 교환이 끝나 인가 요청을 남겨도 다시 쓸 수 없다. E1과 같은 이유다. NSU-226은 콜백을 JSON `503` 규칙 밖으로 두었다 |
| 새 연결 대기 판별 helper | NSU-226이 `ConnectionWaitFailure.isCauseOf`로 만든다. A1은 기존 `MusicTransactions.unlessConnectionWaitEnds`를 쓴다 |
| 외부 공개 API 검토(`public-api-scout`) | 외부 데이터·서비스가 필요 없다 |

## Reused

- `MusicTransactions.unlessConnectionWaitEnds`: 곡 업로드·등록 정보 제출이 연결 대기 실패를 `MUSIC_UPLOAD_UNAVAILABLE`로 바꾸는 helper
- `RefreshTokenStore.consume`·`revoke`, `OAuthResultStore.consume`
- `OAuthSignupStateStore.release`: 소유자를 비교해 두 번 불러도 안전하다
- authentication/01 Decision 2의 "읽고, 상수 시간으로 비교하고, 그 뒤 지운다" 모양과 `MessageDigest.isEqual`
- #381(NSU-224)의 풀 고갈 시험 방식(`RecommendationPoolExhaustionIntegrationTest`: 최대 풀 크기만큼 연결을 빌려 둔다)과 기존 인증 통합 시험의 설정(`@SpringBootTest` + `TestcontainersConfiguration`)
- `@MockitoSpyBean`: `ArtistOAuthSignupIntegrationTest` 등이 이미 쓴다

## Rejected

| 안 | 버린 이유 |
|---|---|
| A. 먼저 꺼내고 실패하면 되돌린다(보상) | 꺼낸 뒤 로그아웃한 토큰을 되살린다. 되돌리는 쓰기도 실패할 수 있다. 결과 코드는 남은 TTL을 따로 알아야 한다. 되돌리기 전에 온 재시도는 실패한다 |
| B'. 새 토큰을 먼저 저장하고 마지막에 꺼낸다 | `AuthTokenIssuer`의 공개 메서드를 나눠야 하고, 꺼내기에 진 요청의 토큰이 남는다. 이 안이 더 살리는 Redis 저장 실패는 이 이슈의 장애(풀 고갈)가 아니고 API 07 §6이 받아들인 한계다 |
| Lua 한 번으로 결합 비교와 꺼내기 | Lua의 문자열 비교는 상수 시간이 아니다(authentication/01). 저장소에 결합 규칙이 들어간다 |
| Redis 스크립트로 결합 비교와 "사용 중" 표시를 한 번에 처리한다 | 스크립트 안의 문자열 비교는 상수 시간이 아니다. 조회가 실패하거나 서버가 멈추면 표시가 남아, 정상 사용자의 재시도가 표시가 풀릴 때까지 기다리거나 실패한다 |
| AI 등록: 해제가 연결 대기로 실패하면 바로 lease 만료에 맡긴다 | 횟수는 늘지 않지만 `max-in-flight=1`에서 다른 곡까지 10분 동안 점유되지 않는다 |
| AI 등록: 해제 실패 뒤 `BACKOFF`(지금) | 풀이 돌아온 시점에 따라 연결 대기가 실패로 세어진다 |
| 결합 비교를 꺼낸 뒤로 미룬다(비교 1번 유지) | 결합이 맞지 않는 요청도 계정·가입 세션을 조회하고, 조회가 실패하면 `400` 대신 오류 응답을 받는다. 32바이트 nonce에서 비교 1번의 이득은 무시할 수 있다 |
| 가입: 원인 사슬로 가른다 | 연결 대기가 아닌 시작 실패를 풀지 못한다. "쓴 것이 없다"를 원인으로 간접 추정한다 |
| 가입: lease를 줄인다 | 커밋 결과 미상의 여유가 줄고, `409` 시간은 남는다 |
| 가입: `TransactionTemplate`으로 바꾼다 | 효과는 가와 같고, 강석윤 님의 두 파일에서 트랜잭션 구조를 다시 짠다 |
| AI 등록: `apply`에서 감싼다 | 커밋 뒤 통지·알림의 실패까지 해제로 바뀐다 |
| AI 등록: 시작 실패 전체를 세지 않는다 | 원인 모를 실패를 10초마다 되풀이한다 |
| AI 등록: 세되 간격만 다르게 한다 | 새 연기 종류가 필요하고, J1 "가"라 셀 이득이 없다 |

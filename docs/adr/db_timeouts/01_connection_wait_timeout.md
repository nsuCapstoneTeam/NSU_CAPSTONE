# ADR: DB 연결 대기 상한(connection-timeout 1초)과 연결 확인 상한(validation-timeout 0.5초)

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-07** (NSU-224 설계 세션, 김동엽). Linear priority가 비어 있어 설계 후보 경쟁(architect)은 생략했다. 원인은 diagnosing-bugs 실측(Context)으로 확정했다. 값, 강제 방법, 회귀 시험은 아래 비교표로 정했다. 미루는 세 항목은 "어디서 언제 고칠지"를 선택지로 남겼다(아래 "미루는 세 항목"). 설계를 확정할 때 사람이 고르고, 고른 결과로 이 ADR을 고친다
- 관련: [db_timeouts/00](00_statement_and_socket_timeout.md), [recommendation_generation/00](../recommendation_generation/00_recommendation_generation.md), [recommendation_generation/01 §7.3·§12](../recommendation_generation/01_instant_recommendation.md), [recommendation_generation/02](../recommendation_generation/02_generation_lock.md), [music_upload/04 §5](../music_upload/04_music_upload_write_path.md), [music_upload/06](../music_upload/06_ai_audio_registration.md), [music_upload/07](../music_upload/07_write_permit_release_after_transaction.md), [user_request_limit/00](../user_request_limit/00_per_account_request_limits.md), [identity_verification/00](../identity_verification/00_mvp_sandbox_identity_verification.md), [API 02 §5.2](../../api/02_recommendation_trust_and_new_artist.md), [runbook demo_deployment N4](../../runbook/demo_deployment.md), [backend README "요청 본문 크기 상한"](../../../backend/README.md), [logging/01 Decision 5](../logging/01_server_error_exception_log.md), [API 07](../../api/07_auth_tokens.md)
- 이슈: NSU-224(GitHub #366). 범위 밖: NSU-175(풀 크기, 행사 등록 동시 처리 상한, 외부 계정 확인 작업의 연속 실패 중단). 후속 이슈는 두 건이다(아래 A, 그리고 B·C를 묶은 하나)
- 확인한 버전: Spring Boot 4.1.1, HikariCP 7.0.2, pgjdbc 42.7.13, PostgreSQL 18. Hikari와 pgjdbc의 동작은 이 버전의 소스 jar로 확인했다. 환경 변수 우선순위는 Context7(Spring Boot 외부 설정 문서)로 확인했다. 지연 시간은 Testcontainers 실측(Context)이다

## Decision

1. **연결 대기 상한을 1초, 연결 확인 상한을 0.5초로 둔다.** 거는 곳은 `config/database.properties`다.

   ```properties
   spring.datasource.hikari.connection-timeout=1000
   spring.datasource.hikari.validation-timeout=500
   ```

   - `connection-timeout`: 요청이 풀에서 연결을 1초 안에 받지 못하면 Hikari가 `SQLTransientConnectionException`을 던진다. 지금은 설정이 없어 Hikari 기본 30초다.
   - `validation-timeout`: Hikari가 빌려줄 연결이 살아 있는지 확인하는 상한이다. 새 연결 준비와 쉬는 연결의 2분 확인도 같은 상한을 쓴다(Rationale "연결 확인 상한"). 기본 5초를 그대로 두면 확인 하나가 연결 대기 상한보다 길다. Hikari 7.0.2는 이 값을 연결 대기 상한 아래로 줄여 주지 않는다.
   - 값에 환경 변수 자리를 두지 않는다(db_timeouts/00 Decision 1과 같다). 되돌리기는 Decision 5의 환경 변수로 한다.
   - 이 설정 파일은 강석윤 님이 만들었다. 구현 PR의 특이사항에 적는다.

2. **요청 하나가 기다리는 시간의 합은 앞단 시간 상한보다 짧아야 한다(연결 대기 예산).**
   - 식: 연결을 빌리는 횟수 × `connection-timeout` + 경로의 다른 대기 + Redis 여유(Redis 단계마다 1초) < 앞단 상한
   - **보장 범위: 풀만 찬 경우다.** DB와 Redis는 정상으로 답하고(공유 Redis 연결이 살아 있음), DB 잠금 경합은 잠금 시도 한 번이다. 이 이슈의 장애(풀 고갈)가 이 경우다.
   - 부분 장애는 이 예산 밖이다. DB가 느림, Redis가 느림(스크립트 캐시가 빈 `EVALSHA`→`EVAL` 포함), 공유 Redis 연결을 새로 만듦, 잠금 경합이 되풀이됨(`lock_timeout`은 잠금 시도마다 걸린다)이다. 이때 요청 시간은 단계마다의 상한이 정한다: 문장 10초와 응답 대기 30초(db_timeouts/00), Redis 명령·연결 1초(NSU-101), 저장 잠금 시도마다 3초. 앞의 두 결정과 같은 경계다. music_upload/04 §5의 141초는 트랜잭션 밖 읽기를 넣지 않았고, recommendation_generation/02 D4는 공유 Redis 연결이 살아 있을 때만 잠금 단계의 시간을 보장한다.
   - 이 경계는 설계 리뷰에서 같은 종류의 지적(예산에 빠진 최악 경로)이 두 번 이어져 정했다. 경로를 하나씩 더하지 않고, 보장하는 경우를 하나로 적고 나머지를 단계별 상한에 맡긴다. 1회차에 넣었던 등록부 조회 횟수의 Redis 전체 상한은 이 경계로 필요 없어 뺐다(Rejected).
   - 1초면 아래 다섯 항목이 모두 예산 안이다. 지금(30초)은 다섯 항목이 모두 예산 밖이다. 식, 2초·5초일 때의 값, 여섯째 부등식(AI 등록 점유 여유)은 Rationale "예산"에 있다.

   | 경로 | 앞단 상한 | 1초일 때 | 지금(30초) |
   |---|---|---|---|
   | 곡 업로드 `POST /api/v1/me/music` | 150초 | 147초 | 292초 |
   | 등록 정보 제출 `PUT /api/v1/me/music/{musicId}/copyright-registration` | 150초 | 149초 | 323초 |
   | 행사 추천 `POST /api/v1/events/{eventId}/recommendations` | 60초 | 39초 | 271초 |
   | 즉시 추천 `POST /api/v1/instant-recommendations` | 60초 | 30초 | 146초 |
   | 생성 잠금의 여유(NSU-88) | 30초 | 9초 | 183초 |

   - 풀만 찬 경우 기다리던 요청은 다른 요청이 막 돌려준 연결을 넘겨받는다. Hikari는 연결을 돌려받을 때 마지막 사용 시각을 새로 적고(`PoolEntry.recycle`) 기다리는 요청에 바로 넘긴다(`ConcurrentBag.requite`). 마지막 사용 뒤 500ms가 지나지 않은 연결은 확인하지 않으므로(`HikariPool.getConnection`), 넘겨받은 연결은 확인 없이 쓴다. 남는 연결이 있으면 기다리지 않고 받고, 확인은 빈 문장 한 번의 왕복(ms 단위)이다. 그래서 연결을 한 번 빌리는 데 `connection-timeout`을 넘지 않는다.
   - DB가 느리면 이 예산 밖이다. 확인 하나가 `validation-timeout`까지 걸려 한 번 빌리는 최악이 `connection-timeout + validation-timeout`(1.5초)이 된다. 그때는 곡 경로의 트랜잭션 밖 읽기(문장마다 상한 10초)도 141초에 들지 않는다. music_upload/04 §5의 141초는 트랜잭션 수명만 넣었기 때문이다. 그래서 DB가 느린 경우의 응답 시간은 문장 상한(10초)과 응답 대기 상한(30초)이 정한다(db_timeouts/00). 이 경우까지 예산에 넣으려면 트랜잭션 밖 읽기를 마감 안에 넣는 일이 먼저다(Rejected).

3. **예산은 시험으로 강제한다. 시작 검증에는 넣지 않는다.**
   - 예산 시험: 커밋한 설정 파일의 값으로 Rationale "예산" 표의 부등식 여섯 개와 `250ms ≤ validation-timeout < connection-timeout`을 확인한다. db_timeouts/00의 `DatabaseTimeoutOrderTest`처럼 파일을 읽는다. 백엔드 CI(`backend-lint`)도 `DatabaseTimeoutOrderTest`와 같은 단계에서 이 시험을 돌린다. 설정 줄이 지워져 Hikari 기본값(연결 확인 5초)으로 돌아가는 회귀를 PR에서 잡기 위해서다.
   - 빌리는 횟수 시험: 곡 업로드, 등록 정보 제출, 행사 추천의 요청 하나가 실제로 빌리는 연결 수를 센다. 예산 시험이 쓰는 횟수 이하여야 한다. 즉시 추천은 4번(계정 조회 포함)에 여유가 29초 남아 재지 않는다.
   - 되돌리기 시험: Decision 5의 두 되돌리기 값으로 앱 컨텍스트가 뜨고, 실제 풀에 그 값이 걸린다.
   - 시작 검증은 두지 않는다. 채택 값 일치(`DatabaseTimeoutValidation` 방식)와 부등식 검사(`MusicProperties` 방식)는 모두 되돌리기 값(30000)에서 앱을 띄우지 않는다.

4. **응답 코드와 API 계약은 바꾸지 않는다.** 풀 고갈의 응답은 지금과 같다. 대부분 `500 INTERNAL_SERVER_ERROR`이다. 곡 쓰기 두 경로는 유스케이스 전체를 `MusicTransactions.unlessConnectionWaitEnds`가 감싸 `503 MUSIC_UPLOAD_UNAVAILABLE`·`503 COPYRIGHT_REGISTRATION_BUSY`이다. 추천의 재확인(AI에 다시 보내기 전)은 `503 RECOMMENDATION_UNAVAILABLE`이다. 같은 응답이 30초 대신 1초 안팎에 온다. `docs/api/`의 응답 코드와 형식은 바꾸지 않는다. [API 07](../../api/07_auth_tokens.md)의 실패 시간 설명 한 줄("커넥션 풀 기본 대기 30초 뒤 실패")만 고친다. 계약 변경은 아니다. **2026-12-09 바뀜:** 응답 부분은 [db_timeouts/03](03_connection_wait_response.md)이 대신한다. 연결 대기 실패는 경로와 상관없이 `503 SERVER_BUSY`와 `Retry-After: 1`이다(NSU-226).

5. **되돌리기는 환경 변수와 재시작이다. 연결 대기만 되돌리는 것과 전체를 되돌리는 것을 나눈다.**
   - 연결 대기만 되돌리기: `SPRING_DATASOURCE_HIKARI_CONNECTIONTIMEOUT=30000`을 넣고 앱을 다시 시작한다. 순간 고갈로 정상 요청이 1초 대기 뒤 실패하는 일이 잦은데, 풀 크기(NSU-175)를 바로 바꿀 수 없을 때다. `validation-timeout` 500은 그대로 둔다(500 < 30000).
   - 전체 되돌리기: 위 값에 `SPRING_DATASOURCE_HIKARI_VALIDATIONTIMEOUT=5000`을 함께 넣고 다시 시작한다. 새 연결 준비가 0.5초를 넘어 앱이 시작하지 않거나, 쉬는 연결을 자주 버릴 때다(Rationale "연결 확인 상한"). 연결 대기만 되돌리면 연결 확인 상한은 0.5초로 남아 이 장애가 그대로다.
   - OS 환경 변수가 설정 파일보다 우선한다. 두 환경 변수 이름이 실제 풀(`HikariDataSource`)의 값에 닿는지는 되돌리기 시험이 본다. 시험은 Spring 바인딩과 앱 시작까지만 본다. 컨테이너에 값이 들어갔는지는 아래 절차의 3번이 본다.
   - 시연 서버에서 되돌리는 절차다. 구성은 ADR demo_environment/02 "비밀값"(NSU-150, PR #342에 있고 머지 전)을 따른다. backend의 환경 변수는 Parameter Store `/nsu-demo/`에서 메모리 파일 시스템(`/run`)에 만든 환경 파일로 들어간다.
     1. `/nsu-demo/`에 되돌리기 값을 넣고 환경 파일을 다시 만든다. 파라미터 이름 규칙과 환경 파일을 만드는 명령은 NSU-151·152의 구성을 따른다.
     2. `docker compose up -d --no-deps --force-recreate backend`로 backend 컨테이너를 새로 만든다. `docker compose restart`는 컨테이너를 새로 만들지 않아 바뀐 환경 변수를 읽지 않는다.
     3. `docker compose exec backend printenv SPRING_DATASOURCE_HIKARI_CONNECTIONTIMEOUT`이 `30000`인지 본다. 전체 되돌리기면 `SPRING_DATASOURCE_HIKARI_VALIDATIONTIMEOUT`이 `5000`인지도 본다. 시작 로그에 ERROR가 없는지 보고, 배포 요구사항 N8의 재시작 확인(서버 안에서 `/v3/api-docs`가 `404`)을 한다. `printenv`는 이름을 준 변수만 출력하므로 비밀값이 화면에 나오지 않는다.
     4. 1초로 돌아갈 때는 `/nsu-demo/`에서 두 값을 지우고 1~3을 한다. 3에서 두 `printenv`는 아무것도 출력하지 않는다.
   - 이 절차는 시연 서버에서 실행해 보지 않았다(서버 구성 전). 배포 요구사항([runbook demo_deployment](../../runbook/demo_deployment.md))은 열린 PR 네 개(#342·#370·#371·#372)가 고치는 중이라 절차를 이 ADR에 둔다.
   - 되돌린 동안은 지금처럼 예산을 지키지 않는다.
   - 환경 변수 이름은 위와 똑같이 쓴다. `..._CONNECTION_TIMEOUT`처럼 밑줄을 더하면 풀이 설정 중에 시작되어(`pool is sealed`) 앱이 뜨지 않는다(구현 때 변이로 확인). 되돌리기 시험은 위 두 이름만 본다.
   - `0`을 넣지 않는다. Hikari는 `connection-timeout` 0을 무한 대기로 바꾼다.

6. **회귀 시험은 운영 값 그대로 행사 추천을 부른다**(diagnosing-bugs Phase 5).
   - 시험 컨텍스트에서 `connection-timeout`을 덮지 않는다.
   - 풀의 연결을 모두 빌린 채 `POST /api/v1/events/{eventId}/recommendations`를 보낸다.
   - 기대: `500 INTERNAL_SERVER_ERROR`, 5초 안에 응답, AI 호출 0번, 저장 0건.
   - `main`에서는 30초가 걸려 실패한다(실측 M1, 30,015ms).

7. **미루는 세 항목은 고칠 곳과 때를 정해 넘긴다.** 아래는 권장안이다. 설계를 확정할 때 사람이 고르면 이 절을 고친다.
   - A. 풀 고갈 응답을 `503` + `Retry-After`로 통일: #370·#372 머지 직후의 후속 PR(NSU-226). 사람이 이 안으로 정했다(2026-12-07). 설계: [db_timeouts/03](03_connection_wait_response.md)
   - B. 행사 경로의 서버 전체 동시 상한: AI 서버의 동시 요청 메모리 답(recommendation_generation/01 §7.3이 기다리는 답)이 오면 시작하는 후속 이슈(NSU-227). 12-12 시연 전에 끝낼 필요는 없다. 사람이 이 안으로 정했다(2026-12-07)
   - C. AI를 부른 뒤 저장하지 못한 시도(실측 M2): B의 후속 이슈(NSU-227)에서 함께 본다. 사람이 이 안으로 정했다(2026-12-07)

## Context

### 문제: 풀이 차면 요청이 30초 매달린다

DB 연결 풀(최대 10개)이 모두 쓰이면 새 요청은 연결을 30초 기다린 뒤 실패한다. 원인은 `spring.datasource.hikari.connection-timeout`이 없어 Hikari 기본 30초가 걸리는 것이다. 30초 설정과 3초 설정의 차이로 확인했다.

| 시나리오(origin/main 2eb57a94) | 기본(30초, 풀 10) | 3초로 바꿨을 때 |
|---|---|---|
| M1 행사 추천, 요청 전부터 풀 고갈 | `500`, 30,015ms, AI 0번, 저장 0건 | `500`, 3,027ms |
| M2 행사 추천, AI 응답 뒤 저장에서 풀 고갈 | `500`, 30,128ms, AI 1번, 저장 0건 | `500`, 3,049ms |
| M3 즉시 추천, 풀 고갈 | `500`, 30,018ms | `500`, 3,011ms |
| M4 행사 상세 조회, 풀 고갈 | `500`, 30,016ms | `500`, 3,017ms |
| M5 서로 다른 EVENT_PARTNER 6명이 동시에 행사 추천 | AI 동시 6건, 모두 `201` | 재지 않음 |

- 실패는 `GlobalExceptionHandler`의 ERROR 로그(`SQLTransientConnectionException`)로 남는다.
- M1은 snapshot 조회에서, M2는 저장 트랜잭션에서, M3는 즉시 추천의 snapshot에서, M4는 행사 조회에서 실패했다. JWT 인증은 DB를 쓰지 않았다(측정 당시. 지금은 인증한 요청마다 계정 조회가 1번 있다, Decision 2).
- M2에서 요청은 AI를 기다리는 동안 연결을 쥐지 않는다(recommendation_generation/00 "AI를 기다리는 동안에는 하나도 잡지 않는다"). 그래서 고갈은 AI 앞뒤의 짧은 DB 단계에서만 걸린다.
- M5: 행사 경로에는 서버 전체 동시 상한이 없다. 즉시 추천만 서버 전체 4건으로 묶는다(recommendation_generation/01 §7.3).
- 30초는 앞단 상한보다 길어질 수 있다. 행사 추천은 연결을 8번 빌리므로, 빌릴 때마다 30초 가까이 기다리면 nginx `/api/` 기본 60초를 넘는다. 그러면 nginx가 먼저 `504`로 끊고 서버는 계속 일한다.

### 앞선 결정이 남긴 빈틈

- db_timeouts/00은 문장 상한과 응답 대기 상한을 정했고, 연결 대기는 범위 밖(NSU-175)으로 넘겼다.
- music_upload/04 §5와 07은 곡 경로의 응답 예산 141초에 연결 대기를 넣지 않았다. 07은 "바꾸려면 연결 대기 상한을 다루는 별도 이슈로 한다"고 남겼다.
- recommendation_generation/01 §7.3은 행사 추천을 서버 전체 동시 상한 밖에 두었다(§12 위험 7).
- 이 ADR(NSU-224)이 연결 대기 값을 맡는다. NSU-175에는 풀 크기와 행사 등록 동시 처리 상한이 남는다.

### 연결을 빌리는 횟수(코드로 셈)

트랜잭션 밖의 DB 호출은 호출마다 연결을 따로 빌린다. 그래서 횟수는 트랜잭션 수가 아니라 "연결을 빌리는 호출" 수다.

| 경로 | 빌리는 곳 | 횟수 |
|---|---|---|
| 곡 업로드(`MusicUploads.upload`) | 계정 조회(탈퇴 확인 `WithdrawnAccountFilter`, 시연 쓰기 판정도 이 조회를 쓴다), `MusicTable.isActiveArtist`, `IdentityVerifications.isVerifiedArtist`, 쓰기 트랜잭션, 같은 파일 충돌 뒤 재판정 트랜잭션 | 5 |
| 등록 정보 제출(`CopyrightRegistrations.submit`) | 계정 조회, `MusicTable.isActiveArtist`, `MusicTable.findOwnSong`, 본인확인 조회(`IdentityVerifications.registryMatchIdentity`), `MusicTable.isRegistrationNumberUsed`, 저장 트랜잭션 | 6 |
| 행사 추천(`Recommendations.createAndShow`) | 계정 조회, snapshot, 횟수 확인 2문장(`quota.check`, 트랜잭션 밖), 후보 수집, 재확인(AI에 다시 보내기 전, 별도 스레드), 저장, 응답 조립 | 8 |
| 즉시 추천(`Recommendations.search`) | 계정 조회, snapshot, 재확인(AI에 다시 보내기 전), 결과 조회(`showNow`) | 4 |

- 곡 경로에서 연결을 빌리지 않는 단계: 요청 한도(Redis, 장애 때 메모리로 대신), 정지 확인(메모리), 등록부 조회 횟수(Redis), 등록부 조회(`DEMO`는 메모리, `NONE`이면 `503`). 등록 정보 제출의 중복은 `409`로 끝나고 다시 시도하지 않는다.
- 재확인은 AI에 다시 보내기 전에만 돈다. 다시 보내기는 많아야 1번이라 재확인도 많아야 1번이다(`AiRetryPolicy`). 재확인 시간은 AI 전체 마감(25초) 안에 들지만 보수적으로 따로 센다.
- 거절로 끝나는 경로는 위 횟수보다 적다. 예: 본인확인이 안 된 계정은 `isActiveArtist`를 한 번 더 읽고 거절한다.
- 인증한 요청은 계정의 `users` 행을 한 번 읽는다(탈퇴 확인, authentication/02 D3, NSU-167). 시연 쓰기 판정(#372, identity_verification/00 "공개 쓰기")도 이 조회의 결과를 써서 쓰기 요청의 횟수는 그대로다. 즉시 추천은 이 1번이 늘어 위 표의 29초가 30초가 된다.

## Rationale

### 값: 1초

| 관점 | 1초(권장) | 2초 | 5초 | 30초(지금) |
|---|---|---|---|---|
| 정확성(예산) | 모든 경로가 예산 안이다. 가장 빠듯한 등록 정보 제출이 149초 < 150초 | 곡 경로 두 곳이 150초를 넘는다(152초, 155초) | 곡 경로, 행사 추천(71초 > 60초), 생성 잠금 여유(33초 > 30초)가 넘는다 | 곡·추천 경로와 생성 잠금 여유가 모두 넘는다 |
| 보안(가용성) | 풀이 차도 요청이 몇 초 안에 끝나 대기열이 쌓이지 않는다. 기밀성·무결성은 차이 없음 | 1초와 비슷하다 | 대기열이 1초의 5배까지 쌓인다 | 한 번의 고갈이 30초 동안 요청을 붙잡는다. 앞단이 먼저 끊어도 서버는 계속 일한다 |
| 성능 | 고갈 때 실패는 약 1초 뒤에 온다(M1처럼 첫 획득에서 실패하면). 평소는 차이 없음(빈 연결은 바로 받는다) | 약 2초 | 약 5초 | 약 30초(M1 30.0초) |
| 메모리 | 기다리는 요청 수(도착률 × 대기 시간)가 가장 적다 | 약 2배 | 약 5배 | 약 30배 |
| 확장성 | 서버가 늘어도 서버마다 같은 상한이다. 순간 고갈이 잦으면 풀 크기(NSU-175)로 푼다 | 1초와 같다 | 1초와 같다 | 부하가 클수록 대기열이 불어난다 |
| 운영 부담 | 고갈이 ERROR 로그로 빨리 드러난다. 환경 변수 하나로 되돌린다. 새 연결의 로그인 시간은 바뀌지 않는다(아래 "로그인 상한") | 1초와 같다 | 1초와 같다 | 지금과 같다 |
| 사용자 경험 | "잠시 후 다시 시도"를 몇 초 안에 본다 | 1초와 비슷하다 | 행사 추천이 앞단 60초에 끊길 수 있다 | 30초 넘게 기다리거나 앞단 `504`를 본다 |
| 구현량 | 차이 없음(설정 두 줄과 같은 시험) | 차이 없음 | 차이 없음 | 시험만 |

- 권장안이 이기는 관점: 정확성(예산을 모두 지키는 유일한 후보), 성능과 사용자 경험(고갈 때 가장 빨리 끝난다), 보안(가용성).
- 권장안이 지는 관점: 1~2초짜리 순간 고갈에서 2초·5초보다 실패가 잦다. 풀 크기(NSU-175)와 되돌리기(Decision 5)로 대응한다.
- 1초보다 크면 등록 정보 제출의 여유가 1초 아래로 줄고, 7/6초(약 1.17초)부터 150초에 닿는다. 1초에서도 여유는 1초뿐이다.
- 두 시험은 실패하는 때가 다르다. 곡 경로가 실제로 연결을 한 번 더 빌리면 빌리는 횟수 시험이 실패한다(예산 시험의 횟수 상수를 넘는다). 예산 시험은 그 상수를 올려 합이 앞단 상한에 닿을 때만 실패한다. 등록 정보 제출의 상수를 5에서 6으로 올리면 합이 150초가 되어 실패하고, 곡 업로드의 상수를 4에서 5로 올리면 148초라 통과한다. Redis 단계 수는 시험이 관측하지 않는다. Redis 항은 보장하는 최악이 아니라 정상 Redis의 왕복(ms 단위)에 두는 여유이기 때문이다(Decision 2 보장 범위).
- 0.5초는 Rejected에 있다.

### 예산

- 곡 경로 141초: 파싱 자리 대기 3초 + 쓰기 허가 대기 3초 + 트랜잭션 수명 2분 + 정리 삭제 호출 15초(music_upload/04 §5, 07). 연결 대기는 이 마감 밖이다(`MusicTransactions.write` javadoc).
- 행사 추천의 다른 대기: AI 전체 마감 25초(`recommendation.ai.total-timeout`), 저장 잠금 대기 3초(잠금 시도 한 번. 시도마다 걸리므로 경합이 되풀이되면 보장 범위 밖이다. `ResultTable.limitLockWait`의 `SET LOCAL lock_timeout`).
- Redis 여유: Redis를 부르는 단계마다 1초를 더한다. 정상 Redis에서는 ms 단위라 이 값은 여유다(보장 범위는 Decision 2). 곡 업로드 1단계(요청 한도), 등록 정보 제출 2단계(요청 한도, 등록부 조회 횟수), 행사 추천 3단계(요청 한도, 생성 잠금 잡기·놓기), 즉시 추천 1단계(요청 한도)다. 곡 경로의 요청 한도(`MUSIC`)는 Redis 장애 때 메모리로 대신하지만(`MEMORY_FALLBACK`), 그 전에 원장 상한 1초를 기다린다(`MusicController`의 `@UserRequestLimit`, music_upload/04).
- 앞단 상한: 곡 업로드 두 경로는 nginx `proxy_read_timeout 150s`(runbook N4, `MusicProperties.FRONT_PROXY_READ_TIMEOUT`)다. 그 밖의 `/api/`는 nginx 기본 60초다. 두 location은 아직 설정 전이다(NSU-152).
- 생성 잠금 여유: 잠금 TTL은 AI 마감 + 여유 30초다(`GenerationLocks.MARGIN_OVER_AI`). 잠금을 쥔 동안의 DB 대기가 30초 안이어야 잠금이 저장 전에 만료되지 않는다. 잠금은 snapshot 다음에 잡고 저장 커밋 뒤에 푼다(recommendation_generation/02 D1). 그래서 시연 쓰기 판정과 snapshot은 빼고 횟수 확인 2번, 후보 수집, 재확인, 저장을 센다. 응답 조립은 잠금을 푼 뒤지만 recommendation_generation/02 D5(서버 협의 014 결정 1.3)가 여유에 넣으므로 함께 센다. 합은 6번이다.
- AI 등록 점유 여유: `music.ai-registration.deadline-margin` 60초 > `connection-timeout` + 문장 상한 10초다. `music.ai-registration.enabled=true`(기본 false)일 때는 `MusicConfig`가 시작할 때 실제 풀의 값으로 이미 본다(`AiRegistrationProperties.requireDeadlineMarginCovers`, music_upload/06). 되돌린 30초에서도 40초 < 60초라 시작을 막지 않는다.

| 경로 | 식(앞단 상한보다 작아야 한다) | 1초 | 2초 | 5초 | 30초 |
|---|---|---|---|---|---|
| 곡 업로드 | 5ct + 141 + 1 < 150 | 147 | 152 ✗ | 167 ✗ | 292 ✗ |
| 등록 정보 제출 | 6ct + 141 + 2 < 150 | 149 | 155 ✗ | 173 ✗ | 323 ✗ |
| 행사 추천 | 8ct + 25 + 3 + 3 < 60 | 39 | 47 | 71 ✗ | 271 ✗ |
| 즉시 추천 | 4ct + 25 + 1 < 60 | 30 | 34 | 46 | 146 ✗ |
| 생성 잠금 여유 | 6ct + 3 ≤ 30 | 9 | 15 | 33 ✗ | 183 ✗ |
| AI 등록 점유 여유 | ct + 10 < 60 | 11 | 12 | 15 | 40 |

단위는 초이고, ct는 `connection-timeout`이다. 마지막 항은 Redis 여유다(곡 업로드의 1, 등록 정보 제출의 2, 행사 추천의 가운데 3, 즉시 추천의 1). 행사 추천의 3과 생성 잠금 여유의 3은 저장 잠금 시도 한 번이다. 예산 시험은 여섯 줄을 모두 본다. 여섯째는 AI 등록을 켠 환경에서 시작 검사(`requireDeadlineMarginCovers`)도 실제 풀의 값으로 본다.

### 연결 확인 상한: 0.5초

- Hikari는 연결을 빌려주기 전에, 마지막 사용 뒤 500ms가 지난 연결이면 살아 있는지 확인한다(`HikariPool.getConnection`, `PoolBase.isConnectionDead`). 확인은 `validation-timeout`을 소켓 대기 상한으로 걸고 `isValid`를 부른다.
- 대기 시간이 끝나 가도 시작한 확인은 끝까지 간다. 그래서 DB가 느릴 때 연결을 한 번 빌리는 최악은 `connection-timeout + validation-timeout`이다. `connection-timeout` 1초에 `validation-timeout`이 기본 5초면 6초, 0.5초면 1.5초다. 풀만 찬 경우에는 확인이 일어나지 않는다(Decision 2).
- pgjdbc 42.7.13의 `isValid(1)`은 1초가 이미 걸린 0.5초보다 길어 소켓 상한을 바꾸지 않는다.
- 정상 DB에서 확인은 빈 문장 하나의 왕복이다. 정상 문장의 p99는 1.1ms였다(db_timeouts/00).
- Hikari 7.0.2는 `validation-timeout`이 `connection-timeout`보다 길어도 줄이지 않는다. 그래서 둘의 순서는 예산 시험이 본다.
- `validation-timeout`은 새 연결을 준비할 때도 소켓 대기 상한이다(`PoolBase.setupConnection`). 준비 단계의 왕복(첫 연결의 드라이버 기능 확인 등)이 0.5초를 넘으면 새 연결 만들기가 실패하고 풀이 다시 만든다. 정상 DB의 왕복은 ms 단위라 영향이 없다.
- 앱이 시작할 때 첫 연결이 이 준비에서 실패하면 Hikari는 다시 시도하지 않고, 앱이 시작하지 않는다(`HikariPool.checkFailFast`, `initializationFailTimeout` 기본 1ms). 지금도 첫 연결이 실패하면 시작하지 않는다. 달라지는 것은 준비 왕복의 상한이 5초에서 0.5초로 주는 것이다.
- 풀은 쉬는 연결을 2분마다 확인한다(`keepaliveTime` 기본 2분). 이 확인도 같은 상한을 쓴다. DB가 잠깐 0.5초보다 느리면 쉬는 연결을 버리고 새로 만든다.

### 로그인 상한: 바뀌지 않는다

- Hikari는 `connection-timeout`으로 `DriverManager`의 전역 로그인 상한을 건다(`PoolBase.setLoginTimeout`). 값은 "(500ms + connection-timeout)을 초로 버림한 값과 1 중 큰 값"이라 1초다(지금 30초).
- pgjdbc 42.7.13은 이 값을 쓰지 않는다. 자기 `loginTimeout` 속성을 먼저 읽는데, 속성이 없으면 기본값 `"0"`(상한 없음)을 돌려준다(`PGProperty.LOGIN_TIMEOUT`, `Driver.timeout`). `DriverManager.getLoginTimeout()`은 그 값이 `null`일 때만 읽으므로 닿지 않는다.
- 그래서 새 물리 연결의 시간은 지금과 같다. 소켓 연결은 pgjdbc `connectTimeout`(기본 10초)이, 연결 뒤 인증 왕복은 응답 대기 상한(30초, db_timeouts/00)이 막는다. 새 연결은 풀의 스레드가 만들고, 요청은 `connection-timeout`까지만 기다린다.
- pgjdbc를 올려 `loginTimeout`의 기본값이 바뀌면 1초 로그인 상한이 실제로 걸린다. 그래서 pgjdbc를 올릴 때 이 절을 다시 본다(Consequences "다시 볼 조건").

### 강제 방법: 시험

| 관점 | 가. 예산 시험 + 빌리는 횟수 시험 + 되돌리기 시험(권장) | 나. 시작 검증: 채택 값 일치 | 다. 시작 검증: 예산 부등식 |
|---|---|---|---|
| 정확성 | 커밋한 값의 예산과 경로가 실제로 빌리는 횟수를 함께 본다 | 값만 본다. 경로가 빌리는 횟수가 늘어도 모른다 | 실제 적용 값을 보지만 빌리는 횟수는 상수라 늘어도 모른다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 운영에는 차이 없음. 시험 시간이 통합 시험 몇 개만큼 는다 | 시작 때 확인 한 번 | 시작 때 확인 한 번 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 경로가 늘면 시험에 경로를 더한다 | 경로와 무관하다 | 경로가 늘면 식을 더한다 |
| 운영 부담 | 환경 변수로 되돌릴 수 있다 | 되돌리기 값으로는 앱이 시작하지 않는다. 코드를 고쳐 다시 배포해야 한다 | 30000은 예산 밖이라 시작하지 않는다. 나와 같다 |
| 사용자 경험 | 되돌리기가 재시작 한 번이다 | 되돌리는 동안 장애가 길어진다 | 나와 같다 |
| 구현량 | 가장 많다(시험 세 종류) | 가장 적다 | 중간 |

- 권장안이 이기는 관점: 정확성(빌리는 횟수까지 묶는 유일한 안), 운영 부담과 사용자 경험(되돌리기를 막지 않는다).
- 권장안이 지는 관점: 구현량과 시험 시간. 배포 환경에서 환경 변수로 바꾼 값은 시험이 보지 못한다. 되돌리기를 위해 일부러 열어 둔 길이다.

### 회귀 시험의 자리(seam)

- 자리는 행사 추천 통합 시험의 바탕(`EventIntegrationTestBase`)이다. 가짜 AI(`FakeAiServer`)와 행사·곡 준비가 이미 있다.
- 풀 고갈은 시험이 `HikariDataSource`에서 최대 연결 수만큼 빌려 만든다(기존 `borrowAll`과 같은 방식).
- 운영 값을 그대로 둔다. `MusicPoolExhaustionIntegrationTest`(#372)처럼 시험이 1000으로 덮으면, 운영 값이 30초로 돌아가도 시험이 모른다.
- #370이 바탕 클래스를 바꾸므로 새 시험은 새 파일에 두고 바탕 클래스는 고치지 않는다.

### 응답 코드를 바꾸지 않는 이유

- 이 ADR은 기다리는 시간을 줄인다. 응답의 종류는 그대로다.
- `500`을 `503`으로 통일하려면 공유 파일(`ErrorCode`, `GlobalExceptionHandler`, [`docs/api/00_conventions.md`](../../api/00_conventions.md))과 #372의 필터를 함께 바꿔야 한다(아래 A).
- 프론트는 `500`에도 "잠시 후 다시 시도"를 보여 준다(`auth-api.js`, `events-api.js`). 사용자에게 보이는 차이는 작다.
- 그래서 `docs/api/` 계약은 바뀌지 않는다. [API 07](../../api/07_auth_tokens.md)의 실패 시간 설명 한 줄만 고친다(응답 코드와 형식은 그대로). API 계약 검토(api-and-interface-design)도 대상이 없다.
- 2026-12-09 NSU-226이 A를 실행했다. 연결 대기 실패의 응답은 [db_timeouts/03](03_connection_wait_response.md)이 정한다. 위 이유는 이 ADR을 정할 때의 판단으로 남긴다.

## 설계 상세

### 바뀌는 파일(구현 세션)

| 파일 | 바뀌는 것 | 최초 작성자 |
|---|---|---|
| `backend/src/main/resources/config/database.properties` | Decision 1의 두 줄과 주석(근거 ADR, 되돌리기 환경 변수, 함께 고칠 시험) | 강석윤(PR 특이사항) |
| 새 시험 파일 | 예산 시험, 빌리는 횟수 시험, 회귀 시험, 되돌리기 시험 | 새 파일 |
| `docs/adr/db_timeouts/00`, `recommendation_generation/02`, `music_upload/06`, `music_upload/07` | 연결 대기 문장. 설계 세션이 이 PR에서 고친다 | 김동엽 |
| `docs/api/07_auth_tokens.md` 118행 | "커넥션 풀 기본 대기 30초 뒤 실패"를 연결 대기 상한(약 1초)과 문장·응답 대기 상한으로 고친다. 설계 세션이 이 PR에서 고친다 | 강석윤(PR 특이사항) |
| `.github/workflows/ci.yml`, `backend/src/test/java/com/nsu/capstone/global/codestyle/CiWorkflowTest.java` | `backend-lint`의 파일 검사 명령에 예산 시험을 더한다(Decision 3). `CiWorkflowTest`는 그 명령 전체를 고정하므로 함께 고친다 | 김동엽 |

- 새 운영 코드 파일과 고치는 운영 코드는 없다. 그래서 `lombok-style-files.txt`는 바뀌지 않는다.
- 공유 파일(`ErrorCode`, `OpenApiDocsIntegrationTest`, `docs/api/00_conventions.md`)은 고치지 않는다.

### 테스트 기준

1. 예산 시험: 커밋한 값으로 Rationale "예산" 표의 부등식 여섯 개가 모두 성립한다. `connection-timeout`을 2000으로 바꾸면 곡 업로드와 등록 정보 제출이 위반으로 나온다. 이 시험은 설정 파일을 읽으므로 합은 보지 않는다(다른 설정을 고치면 합이 달라진다). 식이 표의 2초 열(152초·155초)과 같은 합을 내는지는 설정 파일과 무관한 고정 입력 시험이 본다.
2. 예산 시험: `250ms ≤ validation-timeout < connection-timeout`이다. `validation-timeout` 줄을 지우면(기본 5초) 실패한다.
3. 예산 시험의 입력은 설정 파일과 코드 상수에서 읽는다. 곡 경로의 네 대기(`music.properties`), AI 마감(`recommendation-ai.properties`), Redis 명령 상한(`redis.properties`, `user-request-limit.properties`), 150초(`MusicProperties.FRONT_PROXY_READ_TIMEOUT`)다. 코드에서 읽을 수 없는 값(nginx `/api/` 60초, 저장 잠금 3초, 생성 잠금 여유 30초)은 시험 상수로 두고 출처를 주석에 적는다.
4. 빌리는 횟수 시험: 요청 하나가 빌린 연결 수를 가장 많이 빌리는 경로로 센다. 행사 추천은 AI에 한 번 다시 보내는 요청(재확인 1번)으로 7번 이하, 곡 업로드는 같은 파일 충돌로 재판정하는 요청으로 4번 이하, 등록 정보 제출은 성공하는 요청으로 5번 이하다. 시연 쓰기 판정(#372)의 1번은 예산 시험에 상수로 더한다.
5. 빌리는 횟수 시험은 결정적이어야 한다. 예약 작업이나 다른 시험이 빌린 연결이 섞이지 않게 한다. 세는 방법은 구현 때 정한다(예: 시험 설정에서 `DataSource`를 Spring `DelegatingDataSource`로 감싸 `getConnection` 호출을 센다).
6. 회귀 시험: Decision 6. 구현 전에 `main` 설정에서 실패하는 것을 먼저 본다.
7. 되돌리기 시험: 환경 변수 이름으로 값을 준다(`SystemEnvironmentPropertySource`). `SPRING_DATASOURCE_HIKARI_CONNECTIONTIMEOUT=30000`만 준 컨텍스트와 `SPRING_DATASOURCE_HIKARI_VALIDATIONTIMEOUT=5000`을 함께 준 컨텍스트가 모두 뜬다. 두 컨텍스트에서 `HikariDataSource`의 두 값이 준 값과 같다(주지 않은 값은 설정 파일 값). 시작 검증이 이 값을 거절하지 않는다.
8. 기존 시험: 전체 시험을 돌려 연결 대기 1초에서 깨지는 시험이 없는지 본다. 일부러 풀을 채우는 시험만 그 시험에서 값을 덮는다(`EventRegistrationTimeoutIntegrationTest` 방식).
   - 여러 스레드로 연결을 함께 쓰는 시험을 먼저 본다: `ExternalAccountCandidatesIntegrationTest`, `ExternalAccountYoutubeDisplayIntegrationTest`, `ExternalAccountConnectViewIntegrationTest`, `OAuthAuthorizationFlowIntegrationTest`, `IdentityVerificationServiceIntegrationTest`, `TrustProfileBatchQueryIntegrationTest`.
   - 풀이 1개인 `ExternalAccountConnectTransactionIntegrationTest`는 다른 스레드가 빈 연결을 바로 얻으므로 시험의 뜻이 그대로다.
   - 호출자의 기한이 연결 대기보다 먼저 끝나는 것을 재는 시험은 그 시험에서 `connection-timeout`을 30000으로 덮는다. 1초로 두면 Hikari가 1초 뒤 같은 응답을 만들어, 호출자의 기한 처리가 빠져도 통과하기 때문이다. 조건은 "호출자 기한 < 시험의 응답 시간 기준 < 연결 대기"다. 알려진 것은 `RecommendationApiIntegrationTest`의 재확인 시험(재확인 5초, 기준 20초)이다. 구현 때 같은 꼴의 시험을 더 찾는다. 운영 값의 풀 고갈은 새 회귀 시험(Decision 6)이 본다.
   - `RecommendationApiIntegrationTest`는 #370·#371이 고치는 파일이다. 구현 때 두 PR이 열려 있으면 고치기 전에 지휘 세션에 알린다.

### 바뀌는 문장(열린 PR 파일, 그 PR이 머지된 뒤 고친다)

열린 PR(#370·#371·#372)이 고치는 파일이라 지금 고치지 않는다. 그 PR이 머지된 뒤 고친다. 이 PR이 아직 열려 있으면 이 PR에서(rebase 뒤), 이 PR이 먼저 머지됐으면 문서 PR로 고친다.

| 파일 | 지금 문장(요지) | 고친 뒤 | 걸린 PR |
|---|---|---|---|
| `recommendation_generation/00` 386행 | "Hikari `connectionTimeout`은 설정하지 않아 기본 30초" | "Hikari `connectionTimeout` 1초(db_timeouts/01)". 재확인을 `Future.get`으로 자르는 설계는 그대로다 | #370·#371 |
| 같은 파일 911행(위험 표) | "Hikari `connectionTimeout`(기본 30초)이라 마감을 넘길 수 있다" | "(db_timeouts/01 전에는 30초)"를 붙인다 | #370·#371 |
| 같은 파일 933행 | "연결 획득 대기가 Hikari 기본 30초라(NSU-175)" | "연결 획득 대기는 1초다(db_timeouts/01)". 같은 문장의 "DB 문장 timeout이 없고"도 db_timeouts/00으로 낡았다 | #370·#371 |
| `user_request_limit/00` 158행 | "연결 대기 시간(기본 30초) … 후속 이슈가 정한다" | 연결 대기는 db_timeouts/01이 1초로 정했다. 풀 크기와 등록 동시 처리 상한만 NSU-175에 남는다 | #370·#372 |
| `authentication/01` 15행 | "HikariCP 커넥션 대기는 설정하지 않아 기본값 30초다. 그래서 DB 연결 대기만으로 21초를 넘을 수 있어"(#372가 고친 문장) | 커넥션 대기는 1초(db_timeouts/01)지만 응답 대기 30초(NSU-155)만으로 21초를 넘을 수 있어 판단은 그대로다 | #372 |
| `music_upload/04` 163행 | "Hikari `connectionTimeout`(전역, 지금 기본 30초)" | "(전역, 1초, db_timeouts/01)" | #372 |
| 같은 파일 167행 | "전역 `connectionTimeout`을 줄이는 것은 … 이 PR에서 하지 않는다" | "뒤에 db_timeouts/01(NSU-224)이 1초로 줄였다"를 붙인다 | #372 |
| `backend/README.md` 620행 | "앱의 최악 응답 시간은 … 141초" | 연결을 빌리는 시간(5~6번 × 1초)과 Redis 여유(2단계 × 1초)를 더해도 149초로 150초 안이고, db_timeouts/01의 시험이 본다 | #371·#372 |
| `music.properties` 37행 주석 | "(기본 141초)은 … 150초보다 짧아야 한다" | 연결 대기를 더한 예산은 db_timeouts/01의 시험이 본다 | #370 |
| `RecommendationApiIntegrationTest` 935행 주석 | "연결 대기 상한(Hikari 기본 30초)보다 짧다" | 이 시험 클래스에서 `connection-timeout`을 30000으로 덮고 주석을 그 이유로 고친다(테스트 기준 8). 1초로 두면 재확인의 연결 대기가 1초 뒤 같은 `503 RECOMMENDATION_UNAVAILABLE`을 만들어(`AiMusicSearch.requireStillSendable`), 호출자의 기한 처리가 빠져도 통과한다. 이 변경은 이 PR의 구현이다. 두 PR이 열려 있으면 지휘 세션에 알린 뒤 고친다 | #370·#371 |
| `docs/runbook/demo_deployment.md` | (없음) | 되돌리기 환경 변수(Decision 5의 두 가지)를 더한다 | #370·#371·#372 |

- 줄까지 겹치는 것은 `authentication/01` 15행(#372가 고친 문장)뿐이다. 나머지는 열린 PR이 고치는 파일이라 파일 소유 규칙으로 지금 고치지 않는다.

## 미루는 세 항목: 어디서 언제 고칠지

"안 고친다"가 아니라 "어디서 언제 고칠지"로 정한다. 권장안은 피해 방지를 먼저 보고 정했다.

### A. 풀 고갈 응답을 `503` + `Retry-After`로 통일

- 결정: 나(#370·#372 머지 직후 후속 PR). 사람이 2026-12-07에 정했다. 후속 이슈는 NSU-226이다. 아래 "다시 볼 조건"은 NSU-226에서 "시작을 앞당길 조건"이다. 설계는 [db_timeouts/03](03_connection_wait_response.md)이다.

- 지금: 대부분의 API는 `500 INTERNAL_SERVER_ERROR`와 ERROR 로그다. 곡 쓰기 두 경로는 `503`이고 `Retry-After`가 없다. #372의 `DemoWriteFilter`(허용 경로 밖 쓰기 판정)는 `500`이라, 시연 서버에서는 곡 쓰기의 `503`도 필터에서 `500`이 될 수 있다.
- 바꿀 곳: `GlobalExceptionHandler`(강석윤 님 파일), `ErrorCode`(#370·#372가 고친다), `docs/api/00_conventions.md`(NSU-217이 고치고 있다), `DemoWriteFilter`(#372).
- db_timeouts/00은 문장 상한 초과를 `500`으로 두었다(Rationale "응답은 500을 유지한다"). 연결 대기 초과만 `503`으로 바꾸면 둘의 관계를 정리해야 한다. [db_timeouts/03](03_connection_wait_response.md)이 정리했다(Rationale "`503`과 `500`: 연결 대기와 문장 상한").
- 함께 볼 결정: logging/01 Decision 5(Spring 표준 예외의 5xx는 `500`)와 그 전제를 지키는 감지 시험(NSU-196). A의 `503`은 `BusinessException`·`ErrorCode`로 내고 `ResponseStatusException`·`ErrorResponseException`을 쓰지 않는다. [db_timeouts/03](03_connection_wait_response.md)은 전용 처리기가 `ErrorCode.SERVER_BUSY`로 응답을 바로 만든다(`BusinessException`을 던지지 않는다).

| 관점 | 가. 이번 PR | 나. #370·#372 머지 직후 후속 PR(권장) | 다. 다시 볼 조건만 |
|---|---|---|---|
| 정확성 | #372 필터가 아직 `main`에 없어 필터의 `500`은 바꾸지 못한다. 머지 뒤 다시 손대야 한다 | 필터와 모든 경로를 한 번에 같은 규칙으로 바꾼다 | `500`과 `503`이 경로마다 섞인 채 남는다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음(응답 시간은 연결 대기 상한이 정한다) | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | `Retry-After`로 클라이언트와 앞단이 다시 보낼 간격을 맞춘다 | 같다(후속 머지 뒤) | 없다 |
| 운영 부담 | 공유 파일이 열린 PR과 겹쳐 충돌을 풀어야 한다. 연결 대기 수정이 그 PR들의 머지를 기다린다 | 겹침 없이 차례로 머지한다. 그 사이 고갈은 `500`과 ERROR 로그다(지금과 같고 더 빨리 끝난다) | 고갈이 ERROR 로그로 남아 다른 오류와 섞인다 |
| 사용자 경험 | 프론트 문구는 `500`도 "잠시 후 다시 시도"라 차이가 작다 | 같다 | 같다 |
| 구현량 | 이번 PR이 커진다 | 후속 PR 하나 | 없다 |

- 권장안이 이기는 관점: 피해 방지(30초 매달림을 고치는 이 PR이 열린 PR의 머지를 기다리지 않는다), 정확성(필터까지 한 번에 바꾼다), 운영 부담(공유 파일 겹침이 없다).
- 권장안이 지는 관점: 후속 PR이 머지될 때까지 풀 고갈은 `500`과 ERROR 로그다.
- 시점: #370과 #372가 모두 머지된 직후다. 둘이 12-12 전에 머지되면 12-12 전에도 할 수 있다.
- 다시 볼 조건(다를 골랐을 때, 또는 시작을 앞당길 때): 클라이언트가 자동으로 다시 보내기 시작할 때, 운영 모니터링이 풀 고갈의 `500`과 다른 `500`을 나눠야 할 때(시연 중 풀 고갈 `500`이 ERROR 로그에서 다른 오류를 가릴 때 포함).

### B. 행사 경로의 서버 전체 동시 상한

- 결정: 나(AI 담당의 답 뒤 후속 이슈). 사람이 2026-12-07에 정했다. 후속 이슈는 NSU-227이다(C 포함).

- 지금: 즉시 추천만 서버 전체 4건으로 묶는다(`InstantSearchGuard`, 넘으면 `503 RECOMMENDATION_UNAVAILABLE`). 4는 측정 전 값이다(shortcut, recommendation_generation/01 §7.3). 행사 추천은 이 상한 밖이다(§7.3, 위험 7). M5는 6건 동시를 막지 않았다.
- NSU-224 이슈는 "12-12부터 누구나 접속하면 여러 사용자가 동시에 추천을 만들 수 있다"를 전제로 했다. 즉시 추천에는 맞고(이미 서버 전체 4건으로 묶는다), 행사 추천에는 맞지 않는다(아래 근거).
- 상한 밖에 둔 근거: 시연 서버에서 행사를 등록하고 행사 추천을 만들 수 있는 계정은 허용 목록의 팀 계정뿐이다(identity_verification/00 "공개 쓰기", #372). 그래서 Spring이 AI 응답을 기다리는 동시 요청은 "즉시 추천 4건 + 팀 계정의 행사 추천 수"까지다.
- 이 수는 AI 서버의 동시 작업 상한이 아니다. 읽기 시간 초과로 Spring이 먼저 끝낸 요청은 자리를 돌려주지만, AI 서버는 그 요청을 계속 처리할 수 있다(recommendation_generation/01 §7.3). 그 사이 다음 요청이 들어오면 AI 서버의 동시 작업은 이 수보다 많다. 그래서 B의 값은 Spring 쪽 상한만으로 정하지 않는다.
- 값의 근거가 아직 없다. 동시 요청 때 AI 서버의 최대 메모리는 AI 담당의 답을 기다린다(recommendation_generation/01 §7.3). NSUAI-15 AC와 서버 협의 017 C14도 측정 항목에 동시성을 넣었지만, 둘이 정하는 것은 입력 후보 곡 수와 요청 본문 상한이다.
- 둘 때의 응답: `503 RECOMMENDATION_UNAVAILABLE`(즉시 추천과 같은 코드)이다. 계약에 이미 있는 코드라 계약 변경은 없다.

| 관점 | 가. 이번 PR(값은 임시) | 나. AI 측정 답 뒤 후속 이슈(권장) | 다. 다시 볼 조건만 |
|---|---|---|---|
| 정확성 | 값의 근거가 없다. 낮으면 팀 계정의 시연 추천이 `503`이고, 높으면 막지 못한다 | AI 측정값으로 행사 경로와 즉시 추천 4를 함께 정한다 | 값을 정하지 않는다 |
| 보안(가용성) | 값이 맞으면 AI 서버 과부하를 막는다 | 답 전까지는 막지 않는다. 시연 동안은 팀 계정만 행사 추천을 만들어 팀 밖에서 부하를 만들 수 없다 | 같은 상태가 기한 없이 이어진다 |
| 성능 | 상한을 넘는 요청은 바로 `503`이다 | 같다(후속 머지 뒤) | AI가 느려지면 모든 추천이 느려진다 |
| 메모리 | AI 서버 메모리를 묶는다(값이 맞으면) | 같다(후속 뒤) | 묶지 않는다 |
| 확장성 | 서버마다 상한이라 서버가 늘면 전체 합이 는다(`InstantSearchGuard`와 같은 한계) | 후속에서 서버 수와 함께 정한다 | 없다 |
| 운영 부담 | 근거 없는 값을 나중에 다시 바꾼다 | 이슈 하나를 더 관리한다 | 조건을 사람이 기억해야 한다 |
| 사용자 경험 | 값이 낮으면 발표 중 행사 추천이 `503`으로 막힐 수 있다 | 답 전까지 지금과 같다 | 지금과 같다 |
| 구현량 | 이번 PR이 커진다 | 후속 PR 하나 | 없다 |

- 권장안이 이기는 관점: 정확성(값을 측정으로 정한다), 사용자 경험(근거 없는 낮은 값으로 시연을 막지 않는다). 그 사이 피해는 허용 목록(팀 계정)과 요청 한도가 묶는다.
- 권장안이 지는 관점: 답이 올 때까지 Spring이 기다리는 동시 요청은 "4 + 팀 계정의 행사 추천 수"까지 가고, AI 서버의 동시 작업은 시간 초과 뒤 남은 처리만큼 더 많을 수 있다.
- 시작 조건: AI 담당이 동시 요청 때의 최대 메모리를 답한다(recommendation_generation/01 §7.3이 기다리는 답). 후속 설계의 근거에는 이 답과 함께 두 가지를 넣는다. Spring이 읽기 시간 초과로 끝낸 요청의 AI 작업이 언제 끝나는지, AI 서버 자체의 동시 실행 상한이 있는지다. 답이 늦어지면 서버 간 협의 절차(P-NSU-3, `#p-서버간-공통협의사항`)로 다시 묻는다.
- 시점: 답이 오는 대로 시작한다. 12-12 시연 전에 끝낼 필요는 없다. 시연 동안 행사 추천은 팀 계정만 만들기 때문이다(전제: #372가 공개 전에 머지된다, identity_verification/00 "공개 시작 조건").
- 다시 볼 조건(근거의 전제가 깨지는 때):
  1. 행사 추천을 만들 수 있는 계정이 팀 밖으로 넓어진다. 허용 목록을 걷거나 넓힐 때, 12-25 뒤 운영으로 바꿀 때(운영 단계는 새 ADR, identity_verification/00)다. #372 없이 팀 밖에 여는 경우는 없다. identity_verification/00 "공개 시작 조건"이 공개 쓰기 검사를 팀 밖 접속의 선행 조건으로 둔다.
  2. 허용 목록의 EVENT_PARTNER 계정이 늘어 "4 + 팀 계정 수"(시간 초과 뒤 남은 AI 작업 포함)가 AI 서버의 여유를 넘는다.
  3. 서버를 두 대 이상으로 늘린다.
  4. AI 담당의 답이 지금 쓰는 4보다 작은 동시 요청 수를 말한다.

### C. AI를 부른 뒤 저장하지 못한 시도(실측 M2)

- 결정: B의 후속 이슈(NSU-227)에서 함께 본다. 사람이 2026-12-07에 정했다.

- 연결 대기가 1초가 돼도 남는다. 저장에서 연결을 빌리지 못하면 30초 대신 1초 뒤 실패할 뿐이다. 요청은 AI를 기다리는 동안 연결을 쥐지 않는다(recommendation_generation/00). 그래서 AI 뒤의 저장 때 풀이 차 있으면 AI 결과를 버린다. 이 구조는 AI를 기다리는 동안 연결을 쥐지 않으려고 고른 것이다.
- 행사 추천의 생성 횟수(같은 행사 1분 간격, 하루 5회)는 "결과를 저장한 생성만 센다"(API 02 §5.2). 그래서 이 시도는 하루 횟수를 줄이지 않는다.
- 같은 계정이 횟수 제한 없이 AI 호출을 되풀이할 수는 없다. 요청 한도(user_request_limit/00, `RequestBudget.RECOMMENDATION`)가 핸들러 앞에서 요청마다 1회를 쓴다. 연달아 5건, 그 뒤 3분마다 1건이다. Redis 장애 때는 거절한다(`REJECT`). 같은 계정의 동시 생성은 생성 잠금이 1건으로 묶는다.
- 그래서 남는 피해는 AI 서버의 헛된 계산이다. 계정당 어떤 1시간에도 요청 25건이고, AI 호출은 다시 보내기를 포함해 50번 이하다(user_request_limit/00, recommendation_generation/00). 시연 동안은 팀 계정만 행사 추천을 만든다. AI 서버는 팀이 띄운 인스턴스라 호출 건마다 드는 요금은 없다(recommendation_generation/01 §7.3).

| 관점 | 가. 이번 PR | 나. B의 후속 이슈에서 함께(권장) | 다. 다시 볼 조건만 |
|---|---|---|---|
| 정확성 | 고치는 길이 둘이다. (1) 저장하지 못한 시도도 하루 횟수에 센다: 계약(API 02 §5.2 "결과를 저장한 생성만 센다")을 바꾼다. (2) AI 전에 저장할 연결을 잡는다: AI 25초 동안 연결을 쥐어 recommendation_generation/00의 원칙(AI를 기다리는 동안 연결을 잡지 않는다)을 깬다 | B의 전체 상한이 헛된 계산의 총량을 묶는다. 횟수 정책은 AI 측정값과 함께 다시 본다 | 지금 정책 그대로다 |
| 보안(가용성) | (2)는 풀 고갈을 더 쉽게 만든다 | 전체 상한이 생기면 되풀이도 상한 안이다 | 요청 한도가 계정당 되풀이만 묶는다 |
| 성능 | (2)는 AI를 기다리는 동안의 연결 점유가 는다 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | AI 서버 메모리를 전체 상한이 묶는다 | 묶지 않는다 |
| 확장성 | (2)는 동시 추천 수만큼 연결이 필요하다 | 서버 수와 함께 정한다(B) | 없다 |
| 운영 부담 | (1)은 계약 변경이라 사람이 승인해야 한다 | B와 한 이슈에서 관리한다 | 조건을 사람이 기억해야 한다 |
| 사용자 경험 | (1)은 서버 실패로 사용자가 하루 횟수를 잃는다 | 저장하지 못한 실패로는 횟수를 잃지 않는다(저장 커밋 뒤 응답 조립의 `500`은 API 02 §1대로 센다) | 같다 |
| 구현량 | 이번 PR이 커진다 | B의 후속 PR에 항목 하나 | 없다 |

- 권장안이 이기는 관점: 피해 방지(AI 서버 부하는 전체 상한이 묶고, 계정당 되풀이는 이미 요청 한도가 묶는다), 정확성(확정한 계약을 조용히 바꾸지 않는다), 사용자 경험(저장하지 못한 실패로 횟수를 잃지 않는다).
- 권장안이 지는 관점: B가 시작될 때까지 헛된 AI 계산이 남는다(계정당 위 한도 안).
- 다시 볼 조건: AI 호출에 요금이 생길 때, 행사 추천을 팀 밖에 열 때(B의 조건 1), 요청 한도(`RECOMMENDATION`)를 늘릴 때.

## Consequences

좋아지는 것:

- 풀이 차도 요청이 몇 초 안에 끝난다. 앞단이 끊기 전에 앱이 답한다.
- 곡 경로의 150초 예산과 행사 추천의 60초 예산이 연결 대기를 넣고도 성립한다.
- 기다리는 요청(스레드와 메모리)이 쌓이지 않는다.

나빠지는 것:

- 1~2초짜리 순간 고갈에서 요청이 실패한다. 지금은 늦게라도 성공했다.
- DB가 0.5초 안에 빈 문장에 답하지 못하면, 확인에 걸린 연결을 버리고 새로 만든다. 쉬는 연결의 2분 확인도 같다.
- 새 연결을 준비하는 왕복도 0.5초가 상한이다. 앱 시작 때 첫 연결이 이 때문에 실패하면 앱이 시작하지 않는다(Rationale "연결 확인 상한").

알려진 한계:

- #372의 `DemoWriteFilter`는 풀 고갈 때 `500`과 ERROR 로그다(강석윤 님 PR). 이 ADR은 바꾸지 않고 A에서 함께 본다. [db_timeouts/03](03_connection_wait_response.md) Decision 3이 `503 SERVER_BUSY`로 바꾼다.
- M2(AI를 부른 뒤 저장 실패)는 남는다(C).
- 예산은 풀만 찬 경우의 것이다(Decision 2 보장 범위). DB·Redis가 느리거나, 공유 Redis 연결을 새로 만들거나, 잠금 경합이 되풀이되는 부분 장애는 단계별 상한이 정하고, 그때 앞단이 앱보다 먼저 `504`를 낼 수 있다.
- 배포 환경에서 환경 변수로 바꾼 값은 시험이 보지 않는다.
- 연결 대기 실패 뒤 상태를 정리하지 못하는 기존 경로가 있다. 30초 대기에서는 순간 고갈이 늦게라도 성공해 드러나지 않았고, 1초에서는 더 자주 실패한다. 이 ADR은 운영 코드를 바꾸지 않고 후속 이슈 NSU-228에서 고친다. 데이터 손실·권한 문제는 아니고, 모두 다시 로그인하거나 다시 보내면 풀린다.
  - Refresh Token 재발급(`AuthTokenService.refresh`)은 토큰을 꺼내 지운 뒤 사용자를 조회한다. 조회가 연결 대기로 실패하면 `500`이고 다시 로그인해야 한다([API 07](../../api/07_auth_tokens.md)에 적힌 동작). OAuth 결과 교환(`OAuthResultService`)과 외부 계정 연결(`ExternalAccountService`)도 같은 꼴이다.
  - 아티스트 OAuth 가입(`ArtistOAuthSignupService`, `OAuthSignupPersistenceService`)은 트랜잭션 시작이 실패하면 claim 해제 콜백을 등록하기 전이라 lease가 끝날 때까지(약 29초) `409`다. "완료 통지 없는 예외는 lease 유지"([artist-oauth-signup](../../api/artist-oauth-signup.md))와 같은 동작이다.
  - AI 음원 등록 실행(`AudioRegistrationRun`)은 `CannotCreateTransactionException`도 실패 횟수에 세어 미룬다. 기본은 꺼져 있다.
  - 행사 추천이 결과 저장을 커밋한 뒤 응답 조립에서 연결 대기로 실패하면 `500`이고, 결과는 저장되어 하루 횟수에 든다(API 02 §1·§5.2, 이미 계약). NSU-226 뒤에는 `503 SERVER_BUSY`다([db_timeouts/03](03_connection_wait_response.md) Decision 6).
- 앱 시작 때 Flyway 등이 풀의 둘째 연결을 기다리면 그 준비가 1초를 넘을 때 시작이 실패할 수 있다(추정, 재현하지 않음). 12-11 리허설에서 새 값으로 서버를 시작해 확인한다. 실패하면 Decision 5의 전체 되돌리기로 푼다.
- 1초 값은 운영 부하에서 잰 연결 대기 분포(`hikaricp.connections.acquire`)로 정하지 않았다. 배포 DB의 `max_connections`와 인스턴스 수도 확인하지 않았다(NSU-175).
- nginx의 `/api/` location과 곡 업로드 두 location은 아직 없다(NSU-152, runbook N4). 예산은 nginx 기본 60초와 N4의 150초를 전제로 한다.

다시 볼 조건:

- 정상 부하에서 WARN 로그 "DB 연결 대기 상한을 넘겨 503으로 응답했다"([db_timeouts/03](03_connection_wait_response.md) Decision 7. 그 전에는 ERROR 로그의 `SQLTransientConnectionException`)가 보이면 풀 크기(NSU-175)를 먼저 본다. 급하면 Decision 5로 되돌린다.
- pgjdbc를 올릴 때 `loginTimeout`의 기본값이 바뀌었는지 본다(Rationale "로그인 상한").
- 앱 시작이 연결 준비 시간 초과로 실패하면 급할 때는 Decision 5의 전체 되돌리기를 쓰고, 그 뒤 `validation-timeout`의 값을 다시 정한다(`connection-timeout`보다 작게).
- 경로가 빌리는 횟수가 늘거나 앞단 상한이 바뀌면 예산 시험이 실패한다. 그때 이 ADR의 표를 함께 고친다.

## Excluded

| 항목 | 이유 |
|---|---|
| 풀 크기(기본 10) | NSU-175. 이 ADR은 기다리는 시간만 정한다 |
| 행사 등록 동시 처리 상한과 그것을 시연 공개 조건에 넣을지 | NSU-175(user_request_limit/00) |
| 경로마다 다른 연결 대기 | Hikari는 풀 하나에 값 하나다. 경로별로 하려면 풀을 나눠야 하고, music_upload/04 §5가 곡 쓰기 전용 풀을 제외했다 |
| pgjdbc `loginTimeout` 따로 두기 | pgjdbc는 Hikari가 거는 전역 로그인 상한을 쓰지 않아 새 연결의 시간은 지금과 같다(Rationale "로그인 상한"). 새 연결은 `connectTimeout` 10초와 응답 대기 상한 30초가 막는다 |
| Redis 상한 바꾸기 | 명령·연결 상한(1초)은 NSU-101이 정했다. 예산은 정상 Redis를 전제로 하고 Redis 부분 장애는 단계별 상한에 맡긴다(Decision 2 보장 범위) |
| nginx 설정 | NSU-152(runbook N4). 이 ADR은 그 값을 전제로 쓴다 |
| 외부 공개 API 검토(`public-api-scout`) | 외부 데이터·서비스가 필요 없다 |
| API 계약 검토(`api-and-interface-design`) | 응답 코드와 계약이 바뀌지 않는다(Decision 4) |

## Reused

- 파일 기반 시험 방식: db_timeouts/00의 `DatabaseTimeoutOrderTest`·`DatabaseTimeoutRules`
- 150초 상수: `MusicProperties.FRONT_PROXY_READ_TIMEOUT`
- 회귀 시험의 바탕: `EventIntegrationTestBase`, `FakeAiServer`, `borrowAll` 방식
- 빌리는 횟수 세기(후보): Spring JDBC `DelegatingDataSource`
- A의 후속에서: `MusicTransactions.unlessConnectionWaitEnds`(곡 경로가 이미 연결 대기 실패를 `503`으로 바꾼다)

## Rejected

| 안 | 버린 이유 |
|---|---|
| 2초 | 곡 경로 예산(150초)을 넘는다 |
| 5초 | 곡 경로, 행사 추천(60초), 생성 잠금 여유(30초)를 넘는다 |
| 0.5초 | 예산은 지키지만 `validation-timeout`을 0.5초 아래(Hikari 최소 250ms)로 내려야 한다. DB가 잠깐 느릴 때 확인이 실패해 멀쩡한 연결을 버리고, 순간 고갈의 실패도 1초보다 잦다 |
| `validation-timeout`을 기본(5초)으로 두기 | 연결을 한 번 빌리는 최악이 6초가 된다 |
| 부분 장애까지 예산에 넣기(등록부 조회 횟수에 Redis 전체 상한, 생성 잠금 단계에 전체 기한, 저장 전체의 잠금 마감) | 경로마다 새 장치(실행기, 동시 호출 자리, 누적 마감)가 들고, 그래도 DB가 느린 경우(트랜잭션 밖 읽기)는 남는다. 이 이슈의 장애는 풀 고갈이고, 부분 장애의 상한은 앞선 결정(db_timeouts/00, recommendation_generation/02 D4)이 이미 단계마다 정했다 |
| 등록부 조회 횟수의 Redis 최악(3초)을 넣고 연결 대기를 0.75초로 낮추기 | 여유가 0.5초로 줄고 순간 고갈의 실패가 1초보다 잦다. 보장 범위 밖의 경우만 위해 값을 낮추는 것이다 |
| 예산에서 연결 한 번을 `connection-timeout + validation-timeout`으로 세기 | 풀만 찬 경우에는 확인이 일어나지 않는다(Decision 2). DB가 느린 경우까지 넣으려면 곡 경로의 트랜잭션 밖 읽기(문장마다 10초)도 넣어야 하는데, 그것은 141초의 경계(music_upload/04 §5)를 바꾸는 일이다. 연결 대기만 넣으면 DB가 느릴 때도 예산을 지킨다고 잘못 읽힌다 |
| 시작 검증(채택 값 일치, 예산 부등식) | 되돌리기 값으로 앱이 시작하지 않는다(Rationale "강제 방법") |

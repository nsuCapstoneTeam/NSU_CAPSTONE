# ADR: DB 문장 시간 상한(statement_timeout 10초)과 응답 대기 상한(socketTimeout 30초)

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-02** (NSU-155 설계 세션, 김동엽). Linear priority가 Medium이라 설계 후보 경쟁(architect)은 생략했다. 열린 축 "상한을 어디에 어떻게 거는가"는 아래 비교표로 정했고, 거는 곳은 지휘 세션이 (가) 연결 기본값으로 답했다(2026-12-02). 값(Rationale "값")은 (가) 문장 10초·응답 대기 30초, 마이그레이션 방식(Rationale "마이그레이션")은 (M1)로 사용자가 확정했다(2026-12-02 22:35, 지휘 세션 경유). 설계 리뷰(grill 20261202T113839Z-82956d98)는 확인 리뷰 approve로 끝났다
- 관련: [00 공통 규칙 §8](../../api/00_conventions.md#8-에러-형식), [ADR-007](../ADR-007-spring-backend-global-exception-handling.md), [ADR event_management/03](../event_management/03_event_registration_idempotency_key.md), [ADR identity_verification/01](../identity_verification/01_identity_verification_attempt_and_record.md), [ADR artist_profile/00](../artist_profile/00_artist_profile_api.md), [ADR artist_schedule/00](../artist_schedule/00_artist_schedule_api.md), [ADR external_links/00](../external_links/00_external_account_links.md), [ADR user_request_limit/00](../user_request_limit/00_per_account_request_limits.md), [ADR logging/00](../logging/00_structured_logs_and_request_id.md), [ADR artist_trust_architecture/10](../artist_trust_architecture/10_evidence_verification_records.md), [ADR authentication/01](../authentication/01_oauth_browser_binding.md)
- 이슈: NSU-155(GitHub #234). 범위 밖: NSU-175(커넥션 풀 크기·연결 대기. 연결 대기 값은 뒤에 [db_timeouts/01](01_connection_wait_timeout.md)(NSU-224)이 정했다), 작업의 DB 연속 실패 때 중단(NSU-175로 넘긴다, Consequences)
- 확인한 버전: Spring Boot 4.1.1, Spring Framework 7.0.9, HikariCP 7.0.2, pgjdbc 42.7.13, Flyway 12.4.0, Hibernate 7.4.5, PostgreSQL 18(테스트·로컬 이미지 `pgvector/pgvector:0.8.6-pg18`). 동작은 Context7 문서, 이 버전 jar의 바이트코드(`javap`), 로컬 PostgreSQL 18에서 직접 확인했다

## Decision

1. **앱이 여는 모든 DB 연결에 두 상한을 연결 기본값으로 건다.** 거는 곳은 `config/database.properties`의 `spring.datasource.hikari.data-source-properties.*`다.

   ```properties
   spring.datasource.hikari.data-source-properties.options=-c statement_timeout=10s
   spring.datasource.hikari.data-source-properties.socketTimeout=30
   ```

   - `statement_timeout` 10초: PostgreSQL이 문장 하나를 10초 안에 끝내지 못하면 그 문장을 취소한다(SQLSTATE `57014`). 잠금을 기다린 시간도 포함한다. 그 트랜잭션은 실패하고, 연결은 롤백 뒤 그대로 쓴다.
   - `socketTimeout` 30초(단위는 초): 드라이버가 DB 응답을 30초 넘게 받지 못하면 그 연결을 닫는다. Hikari는 닫힌 연결을 버리고 새로 만든다.
   - URL에 붙이지 않고 연결 속성으로 건다. 테스트(Testcontainers `@ServiceConnection`)와 로컬(Docker Compose)은 URL을 자기 값으로 바꾸지만, 연결 속성은 그대로 적용된다. 이미 `logServerErrorDetail`을 같은 자리에 두었다(ADR logging/00).
   - `options`의 `-c` 값은 세션의 시작 값이 된다(`pg_settings.source = client`). 그래서 `SET LOCAL`과 `set_config(..., true)`는 그 트랜잭션에서만 덮고, `RESET statement_timeout`과 `DISCARD ALL` 뒤에도 10초로 돌아온다. 로컬 PostgreSQL 18에서 `PGOPTIONS='-c statement_timeout=10s'`로 확인했다(SET 1s → RESET 10s, SET LOCAL 3s → COMMIT 10s, DISCARD ALL 10s).
   - 값에 환경 변수 자리(`${...}`)를 두지 않는다. 바꾸려면 이 파일, 시작 검증의 상수(Decision 6), 테스트(테스트 기준 1·2·7)를 함께 고친다.
   - 적용 범위: 모든 API 요청, 스케줄 작업(외부 계정 확인), 운영 배포의 마이그레이션(Decision 4), 시드 jar(같은 앱 설정으로 뜬다). 운영자가 psql로 실행하는 런북에는 걸리지 않는다.

2. **기존 경로별 상한은 그대로 두고, 모든 상한이 다음 순서를 지킨다.**
   - 잠금 대기 상한(`lock_timeout`, 가장 긴 것 5초) < 전역 `statement_timeout`(10초)
   - 모든 `statement_timeout`(전역 10초, 경로별 3초, 마이그레이션 최대 15초) × 2 ≤ `socketTimeout`(30초)

   | 경로 | 지금 상한 | 넘으면 | 근거 |
   |---|---|---|---|
   | 행사 등록 | 문장·잠금 3초(`set_config`, `event.registration.db-timeout`) | `503 EVENT_REGISTRATION_UNAVAILABLE` | event_management/03 |
   | 본인확인 확정 | 문장·잠금 3초(`set_config`) | `503 IDENTITY_VERIFICATION_UNAVAILABLE` | identity_verification/01 |
   | 외부 계정 쓰기 | 잠금 3초(`SET LOCAL`) | `503 EXTERNAL_ACCOUNT_BUSY` | external_links/00 |
   | 아티스트 프로필 쓰기 | 잠금 3초 | `503 ARTIST_PROFILE_BUSY` | artist_profile/00 |
   | 아티스트 일정 쓰기 | 잠금 3초 | `503 ARTIST_SCHEDULE_BUSY` | artist_schedule/00 |
   | 공개 행사 댓글 쓰기·수정·삭제 | 잠금 3초(`SET LOCAL`) | `503 COMMENT_BUSY` | event_comments/00. 조회는 경로별 상한 없이 전역 10초·30초를 받는다 |
   | 곡 업로드·저작권 등록 정보 제출 | 잠금은 요청 하나의 쓰기 마감(`music.write-wait`, 3초)에서 남은 시간(`set_config`). 본문을 시작하기 전에도 한 번 걸어 잠금 전 문장에도 상한이 있다. 트랜잭션 수명은 `transaction_timeout` 2분 | 잠금 대기 마감: `503 MUSIC_UPLOAD_UNAVAILABLE`, `503 COPYRIGHT_REGISTRATION_BUSY`. 트랜잭션 수명: `500` | music_upload/04 §5·§6, music_upload/07 §5(D2) |
   | 마이그레이션 V6~V16 | 잠금 3초 | 앱 시작 실패 | 각 파일 머리말 |
   | 런북(운영자 psql, `docs/runbook` 전부) | 잠금 5초 | 운영자가 다시 실행 | artist_trust_architecture/10, external_links/00. NSU-80이 머지되면 운영자 키 런북(`admin_operator_keys.md`, 잠금 5초)이 더해진다 |

   - 첫째 순서를 어기면 잠금 대기가 `55P03`(lock timeout) 대신 `57014`로 끝나고, 위 표의 `503`이 `500`으로 바뀐다. PostgreSQL 문서도 `statement_timeout`이 `lock_timeout` 이하이면 `lock_timeout`이 의미 없다고 쓴다.
   - 둘째 순서를 어기면 DB가 문장을 끊기 전에 드라이버가 연결을 닫는다. 오류가 `57014`가 아니라 연결 실패(`08006`)가 되고 연결이 버려진다.
   - 런북은 운영에서 psql로 실행하므로 전역 상한을 받지 않는다. 그래도 순서에 넣는 이유는 런북 SQL을 검증하는 테스트(예: `EvidenceVerificationRunbookTest`, `ExternalAccountTakedownRunbookTest`)가 앱 연결 풀에서 실행하기 때문이다. 런북의 개수는 전제하지 않는다. 순서 검사(테스트 기준 8)가 `docs/runbook` 아래 모든 파일을 읽으므로 새 런북도 같은 규칙을 받는다. 앱 풀에서 실행되는 런북 SQL에는 전역 10초가 걸린다. 런북의 잠금 대기가 전역 상한보다 짧아야 테스트가 운영과 같은 `55P03` 경로를 본다. 런북의 잠금 대기를 전역 상한 가까이 늘려야 하면, 그 테스트를 상한 없는 연결(psql과 같은 조건)로 옮기고 순서 검사에서 런북을 뺀다.

3. **전역 상한을 넘은 요청은 지금 규칙대로 `500 INTERNAL_SERVER_ERROR`다.** API 계약, `ErrorCode`, `GlobalExceptionHandler`는 바꾸지 않는다.
   - `57014`는 Spring 예외(`QueryTimeoutException` 등)로 옮겨진다(JDBC 경로는 `SQLStateSQLExceptionTranslator.indicatesQueryTimeout`이 `57014`를 보고, JPA 경로는 Hibernate 예외를 거친다). 경로별 처리기가 없으면 `@ExceptionHandler(Exception.class)`가 `500`과 ERROR 로그(`Unexpected server error`)를 낸다.
   - 응답 대기 상한은 pgjdbc의 연결 실패 예외(`08006`)가 되고, 같은 처리기로 `500`이다.
   - 위 표의 경로는 3초 상한이 먼저 걸리므로 지금처럼 `503`이다.

4. **운영 마이그레이션(Flyway)도 같은 상한 아래에서 돈다. 10초가 모자란 파일은 `SET LOCAL`로 15초까지만 올린다.**
   - 레포 설정(`application.properties`, `config/*.properties`)에는 `spring.flyway.url`·`user`가 없다. 그래서 운영에서는 Spring Boot가 Flyway에 앱 연결 풀을 준다(`FlywayAutoConfiguration.FlywayConfiguration.getMigrationDataSource`). 마이그레이션 문장도 10초, 응답 대기 30초 상한을 받는다.
   - 배포 환경이 `SPRING_FLYWAY_URL`·`SPRING_FLYWAY_USER`나 `@FlywayDataSource`로 Flyway에 다른 연결을 주면, Spring Boot는 앱 풀의 Hikari 연결 속성을 넘기지 않는다. 그래서 `migrate()` 직전에 Flyway가 실제로 쓸 DataSource의 연결을 Decision 6과 같은 기준으로 검사하고, 10초·30초가 아니면 마이그레이션 없이 시작에 실패한다(PR 리뷰 P1). 앱 풀이면 그대로 통과한다. 별도 연결이 URL 파라미터(`options=-c statement_timeout=10s`, `socketTimeout=30`)로 같은 상한을 가지면 통과한다.
   - 10초보다 오래 걸릴 파일은 맨 위에 `SET LOCAL statement_timeout = '<n>s'`를 둔다. n은 15초(소켓 상한 30초의 절반) 이하다. Flyway는 마이그레이션 파일마다 트랜잭션 하나로 돌리므로 그 파일에서만 바뀐다. 지금 V6~V15가 `SET LOCAL lock_timeout`을 쓰는 것과 같은 방식이다.
   - 이 상한은 문장 하나의 상한이다. 마이그레이션 파일 전체가 잠금을 쥐는 시간은 묶지 않는다. 첫 `ALTER TABLE`이 잡은 `ACCESS EXCLUSIVE` 잠금은 커밋까지 남으므로(예: V14는 `ALTER TABLE events` 뒤 `UPDATE`와 제약 검사까지 쥔다), 문장마다 10초 안에 끝나도 그 표의 요청은 문장 시간의 합만큼 막힌다. 막힌 요청은 자기 10초 상한에 걸려 `500`이 될 수 있다.
   - 15초가 위 끝인 이유: 앱 풀에서는 30초를 넘는 문장을 실행할 수 없다. DB가 답하기 전에 응답 대기 상한이 연결을 닫는다. 15초는 순서 규칙(문장 상한 × 2 ≤ 응답 대기 상한)을 지키는 가장 큰 값이다.
   - 세션 수준 `SET statement_timeout`·`SET lock_timeout`(`LOCAL` 없음)과 `set_config(..., false)`는 마이그레이션에 쓰지 않는다. 앱 풀 연결에 남아 그 연결을 받는 요청에 걸린다. 같은 이유로 `spring.flyway.init-sqls`로도 걸지 않는다.
   - 트랜잭션 밖에서 도는 문장(`CREATE INDEX CONCURRENTLY` 등)에는 `SET LOCAL`이 듣지 않는다. 이런 문장에는 10초가 그대로 걸린다.
   - `CREATE INDEX CONCURRENTLY`는 예상 시간과 관계없이 앱 시작 마이그레이션에 넣지 않고 런북(psql)으로 한다. Flyway 기본 잠금(PostgreSQL 트랜잭션 잠금)은 다른 연결에서 트랜잭션을 열어 둔 채 마이그레이션을 돌린다. 동시 인덱스 생성은 그 트랜잭션이 끝나기를 기다리므로 작은 표에서도 10초 뒤 실패하고 `INVALID` 인덱스를 남길 수 있다(설계 리뷰 2차 지적, Redgate Flyway 문서). V6 머리말의 "별도 파일의 `CONCURRENTLY` 인덱스"는 이 규칙에 따라 런북 단계로 읽는다.
   - 런북으로 나누는 기준은 문장 하나가 아니라 **다른 요청과 부딪히는 첫 잠금을 요청해 대기열에 들어간 때부터 커밋까지의 예상 누적 시간**이다. 잠금을 기다리는 동안에도 뒤에 온 요청이 그 뒤에 줄을 서기 때문이다. 예: `ALTER TABLE`이 잠금을 2.8초 기다린 뒤 8초 더 쥐고 커밋하면, 직후에 온 조회는 약 10.8초 막혀 `500`이 된다. 그래서 판단에는 잠금 대기 상한(3초)과 잠금을 얻은 뒤의 실행 시간을 더한다. 이것이 10초(요청의 문장 상한)를 넘을 것 같은 작업(큰 표의 `VALIDATE CONSTRAINT`, 인덱스 생성, backfill)은 앱 시작 마이그레이션에 넣지 않는다. 런북 단계(운영자 psql)로 나눠 배포 전에 실행한다. V6 머리말이 정한 나누기(`NOT VALID` 뒤 별도 `VALIDATE`, 별도 파일의 `CONCURRENTLY` 인덱스)와 같은 방향이다.
   - 트랜잭션 안의 마이그레이션이 상한을 넘으면 그 파일은 통째로 되돌아가고(PostgreSQL의 트랜잭션 DDL) 앱 시작이 실패한다. 트랜잭션 밖 문장은 되돌아가지 않으므로(끊긴 `CONCURRENTLY` 인덱스는 `INVALID`로 남는다), 10초를 넘을 수 있는 것은 처음부터 런북으로 한다.
   - 운영과 같은 경로(Flyway가 앱 풀로 마이그레이션)는 전용 테스트 컨텍스트 하나에서 확인한다. 이 컨텍스트만 PostgreSQL을 `@ServiceConnection(type = JdbcConnectionDetails.class)`로 등록해 Flyway 연결 정보(`FlywayContainerConnectionDetailsFactory`)를 만들지 않는다. 새 컨테이너에서 모든 마이그레이션이 두 상한 아래에서 돌고 끝나야 컨텍스트가 뜬다.
   - 공통 `TestcontainersConfiguration`의 Flyway는 지금처럼 별도 연결을 쓰되, 그 연결 정보에 위 URL 파라미터를 붙여 같은 상한을 준다(PR 리뷰 P1. 붙이지 않으면 `migrate()` 전 검사가 모든 통합 테스트의 시작을 막는다). 앱 풀은 공통 설정으로 옮기지 않는다. Flyway 12.4.0은 PostgreSQL 트랜잭션 잠금(기본값)에서 연결을 두 개 쓴다(`PostgreSQLDatabase.useSingleConnection()`이 `false`, `getMigrationConnection()`이 두 번째 연결을 연다). 공통 설정을 바꾸면 풀을 1개로 줄인 `ExternalAccountConnectTransactionIntegrationTest`가 시작하지 못한다(설계 리뷰 지적). 운영 풀(10개)에서는 시작 때 두 개를 잠깐 쓰므로 문제없다.
   - 로컬 bootRun(Docker Compose)은 Compose 연결 정보가 Flyway에 따로 연결을 준다(`JdbcAdaptingFlywayConnectionDetailsFactory`). `migrate()` 전 검사가 이 연결도 보므로, `backend/compose.yaml`의 postgres 서비스에 `org.springframework.boot.jdbc.parameters` 레이블로 같은 URL 파라미터를 붙인다. 로컬 마이그레이션도 상한을 받는다.

5. **스케줄 작업도 같은 상한 아래에서 돈다.** 외부 계정 확인 작업은 아티스트마다 트랜잭션을 따로 열고, 실패한 아티스트를 확인 실패로 두고 다음 아티스트로 넘어간다(external_links/00). 이제 DB가 멈춰도 문장 하나는 10초, 응답 대기 하나는 30초로 묶인다. 이 둘은 문장별 상한이고 아티스트 한 명의 처리 기한이 아니다. 예: `deleteChannel()`은 한 트랜잭션에서 잠금, 계정 삭제, 감사 기록 저장을 따로 실행하므로 문장마다 10초 안에 끝나도 합은 10초를 넘을 수 있다. DB가 연속으로 실패할 때 작업을 멈추는 일은 이 누적 대기와 커넥션 대기를 함께 다뤄야 해 NSU-175로 넘긴다(커넥션 대기 값은 뒤에 [db_timeouts/01](01_connection_wait_timeout.md)이 1초로 정했다).

6. **앱이 시작할 때 실제 연결의 값을 확인하고, 순서가 어긋나면 시작하지 않는다.** `global/config/DatabaseTimeoutValidation`이 맡는다. `RedisTimeoutValidation`과 같은 형태(`@Configuration(proxyBeanMethods = false)` + `InitializingBean`)라 웹 서버가 요청을 받기 전에 실패한다.
   - 풀에서 연결 하나를 빌려 `pg_settings`의 `statement_timeout`(ms 정수)과 `Connection.getNetworkTimeout()`(ms)을 읽는다.
   - 조건: 두 값이 채택한 값과 정확히 같다(`statement_timeout` 10초, `socketTimeout` 30초). 값을 고정했으므로 순서만 보지 않는다. 순서만 보면 문장 6초·소켓 12초처럼 순서는 맞지만 마이그레이션의 `SET LOCAL` 15초보다 소켓이 짧은 값이나, `socketTimeout=30000`(초 단위를 ms로 착각, 8시간 넘음)이 통과한다(설계 리뷰 지적). 순서(Decision 2)는 이 두 상수에 대해 순서 검사 테스트가 확인한다.
   - 설정 파일이 아니라 실제 연결을 보는 이유: pgjdbc는 같은 속성이 URL과 연결 속성에 모두 있으면 연결 속성을 무시한다(pgjdbc 문서). URL 파라미터나 환경 변수가 값을 덮어도 실제로 적용된 값을 본다.
   - 실패 메시지는 한국어로 실제 값과 조건을 쓴다. 예: `DB 시간 상한이 설정과 다르다: socketTimeout은 30000ms여야 한다(현재 30000000ms)`.
   - 시작 때 DB에 한 번 접속한다. Flyway가 이미 시작 때 접속하므로 새 의존이 아니다.
   - **검증은 Flyway의 `migrate()`보다 먼저 끝난다.** `FlywayMigrationInitializer`도 `afterPropertiesSet()`에서 마이그레이션을 돌리므로 빈 순서만으로는 보장되지 않는다(설계 리뷰 2차 지적). 그래서 같은 설정 클래스가 `FlywayMigrationStrategy` 빈을 만들고, 이 빈이 검증을 인자로 받은 뒤 `flyway.migrate()`를 부른다. Spring Boot가 이 전략을 `FlywayMigrationInitializer`에 넣으므로 검증이 실패하면 마이그레이션은 한 문장도 돌지 않는다. 레포에는 다른 `FlywayMigrationStrategy`가 없다. Flyway를 끈 시드 jar에서는 `InitializingBean` 검증만 돈다.
   - **이 전략은 `migrate()` 전에 Flyway의 DataSource(`flyway.getConfiguration().getDataSource()`)에서 연결을 빌려 같은 검사를 한 번 더 한다**(Decision 4, PR 리뷰 P1). 앱 풀 검증만으로는 Flyway가 다른 연결을 받은 경우를 막지 못한다. 앱 풀과 같은 객체인지 비교하는 방식은 쓰지 않는다. 테스트와 로컬 bootRun의 Flyway는 별도 연결이라 모두 막히고, 풀 1개 테스트 때문에 앱 풀로 옮길 수도 없다. 실제 연결 값을 보면 운영의 앱 풀과 상한을 붙인 별도 연결은 통과하고, 상한 없는 별도 연결만 막힌다.

7. **이 순서와 값은 테스트로 고정한다**(테스트 기준). 문서만으로 지키지 않는다.

## Context

### 지금은 대부분의 경로에 DB 대기 상한이 없다

- PostgreSQL의 `statement_timeout`과 `lock_timeout` 기본값은 0(꺼짐)이다. 로컬 DB(`backend-postgres-1`)에서도 둘 다 `0`이었다.
- `config/database.properties`에는 시간 상한도 `socketTimeout`도 없다. pgjdbc의 `socketTimeout` 기본값도 0(꺼짐)이다.
- 그래서 상한이 있는 곳은 Decision 2 표의 경로뿐이다. 나머지 API(조회 등), 스케줄 작업, 운영 마이그레이션의 문장은 잠금을 쥔 트랜잭션이 끝날 때까지 기다린다. DB가 응답하지 않으면 끝없이 기다릴 수 있다(pgjdbc의 TCP keepalive도 기본 꺼짐이다).
- 기다리는 동안 요청 스레드와 DB 연결(Hikari 기본 풀 10개)을 쥔다. 10개가 다 차면 다른 요청은 연결 대기(이 ADR을 쓸 때 Hikari 기본 30초. 뒤에 [db_timeouts/01](01_connection_wait_timeout.md)이 1초로 줄였다) 뒤 실패한다. 테이블 하나의 잠금이 앱 전체를 멈출 수 있다.
- 앞선 결정과 리뷰가 이 빈틈을 적어 두었다.
  - event_management/03: "지금 DB 설정에는 대기 상한이 없고, PostgreSQL의 `lock_timeout`·`statement_timeout`도 기본값으로는 꺼져 있다."
  - external_links/00 "일부러 고치지 않은 것" 표의 두 행이 NSU-155로 넘겼다: `statement_timeout`이 없음, DB 장애 때 ID 확인 작업이 행마다 커넥션 대기를 겪으며 끝까지 돎.
  - authentication/01 남은 위험: OAuth 콜백 안의 DB 조회에는 따로 기한이 없다.
  - Linear NSU-155 댓글(2026-12-02, NSU-128 backend-verify): JDBC `socketTimeout`이 없으니 이 이슈에서 함께 정한다.

### 측정

값은 측정 없이 정하지 않는다(이슈 전제). 테스트가 실제로 실행하는 모든 문장의 시간을 쟀다.

- 방법
  1. `git archive HEAD`로 레포 사본을 `/tmp`에 풀었다. 레포와 worktree에는 아무것도 커밋하지 않았다.
  2. 사본의 `TestcontainersConfiguration`만 고쳐 PostgreSQL을 `log_min_duration_statement=0`으로 띄우고, 서버 로그를 파일로 받았다. 모든 문장의 실행 시간이 남는다.
  3. 사본에서 전체 테스트(`./gradlew test`)를 돌렸다. 테스트 3,003개, PostgreSQL 컨테이너 47개였다.
  4. 로그의 `duration` 줄(parse·bind·execute)을 모았다. 마이그레이션은 `flyway_schema_history` INSERT 사이를 한 버전으로 셌다.
- 결과

  | 경로 | 문장 수 | 결과 |
  |---|---|---|
  | 요청 + 테스트 준비 | 74,366 | 중앙값 0.006ms, p99 1.1ms, p99.9 141ms, 최대 859ms |
  | 작업(외부 계정 표·잠금) | 4,207 | 최대 2.1ms(잠금 대기 테스트의 440ms 1건 제외) |
  | 마이그레이션 V1~V15 | 46번 실행 | 빈 DB에서 합계 최대 48ms, 문장 최대 11.2ms(V13 `btree_gist` 확장) |

- 100ms를 넘은 문장은 모두 의도한 대기이거나 테스트 전용 문장이다.

  | 시간 | 문장 | 분류 |
  |---|---|---|
  | 859ms | 65,535개 문자를 넣어 보는 `DO` 블록 | 일정 제목 검사 테스트 전용 |
  | 846·838ms | `INSERT INTO artist_schedules` | 배제 제약 동시성 테스트의 잠금 대기 |
  | 602~644ms | `select ... from events ... for no key update` | 행사 동시 수정 테스트의 행 잠금 대기 |
  | 440ms | `pg_advisory_xact_lock('extacct:' ...)` | 외부 계정 동시성 테스트의 잠금 대기 |
  | 200~300ms | `DELETE FROM users WHERE email LIKE ...`, `check_profile_regions()` | 테스트 정리, 지역 마이그레이션 테스트 |

- 끝나지 못하고 취소된 문장(로그의 ERROR)은 잠금 대기 상한 23건, 문장 상한 7건이다. 모두 3초·0.5초 경로 상한을 확인하는 테스트다.
- 사본에서 `SignupSendRedisFailureIntegrationTest` 10개가 DB 연결 시간 초과로 실패했다. 고치지 않은 코드에서는 같은 10개가 모두 통과했다(`./gradlew test --tests '*SignupSendRedisFailureIntegrationTest'`). 문장 로그 부하로 생긴 측정 부작용으로 보고, 이 클래스의 문장은 측정에서 빠졌다.
- 로컬 DB에는 마이그레이션 이력도 사용자 표도 없어 운영 규모 데이터를 볼 수 없었다. 운영 데이터는 아직 없다.
- 해석: 정상 문장은 ms 단위다. 그래서 상한 값은 데이터 크기보다 "설계한 대기(잠금 3·5초)와 그 위의 여유"가 정한다. 데이터가 생긴 뒤 다시 재는 조건은 Consequences에 둔다.

## Rationale

### 거는 곳

| 관점 | (가) 연결 기본값 (채택) | (나) 경로마다 | (다) DB 계정 설정(`ALTER ROLE ... SET`) |
|---|---|---|---|
| 정확성 | 앱이 여는 모든 연결에 빠짐없이 걸린다. 운영 마이그레이션도 같은 풀을 쓴다 | 새 경로마다 잊으면 빠진다. 트랜잭션 밖 문장과 JPA 저장소 메서드는 걸 자리가 없다. `socketTimeout`은 연결 속성이라 이 방식으로 못 건다 | 같은 계정을 쓰는 모든 세션(운영자 psql 포함)에 걸려 런북도 잘린다. `socketTimeout`은 못 건다. 운영 DB의 실제 값을 테스트로 확인할 수 없다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 연결을 만들 때 시작 인자로 한 번 보낸다(추가 왕복 없음) | 트랜잭션마다 SQL 1번 더(왕복 +1) | 추가 왕복 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성(서버 여러 대) | 앱 설정이 같으면 모두 같다 | 경로 수만큼 코드가 늘어난다 | 같은 DB를 쓰는 모든 앱·도구에 걸린다 |
| 운영 부담 | 값이 설정 파일 한 곳에 있다. 바꾸면 재배포 | 값이 코드 여러 곳에 흩어진다 | 값이 DB 안에 숨는다. 새 DB를 만들 때 빠질 수 있고, 바꾸려면 마이그레이션이 필요하다 |
| 사용자 경험 | 멈추는 대신 상한 뒤 오류 화면 | 빠진 경로는 여전히 끝없이 기다릴 수 있다 | (가)와 같다 |
| 구현량 | 설정 2줄 + 시작 검증 + 테스트 | 수십 곳 수정 | 마이그레이션 1개 + 확인 테스트가 어렵다 |

### 거는 방법

| 관점 | `options` 연결 속성 (채택) | Hikari `connectionInitSql`로 `SET` | URL 파라미터 |
|---|---|---|---|
| 정확성 | 세션 시작 값이라 `RESET`·`DISCARD ALL` 뒤에도 남는다 | `RESET statement_timeout`·`DISCARD ALL` 뒤에 서버 기본값 0으로 돌아간다 | 테스트·로컬은 URL이 바뀌어 빠진다 |
| 성능 | 추가 왕복 없음 | 새 연결마다 SQL 1번 | 추가 왕복 없음 |
| 운영 부담 | `logServerErrorDetail`과 같은 자리 | 차이 없음 | 운영 URL 템플릿을 고쳐야 한다 |
| 보안·메모리·확장성·사용자 경험·구현량 | 차이 없음 | 차이 없음 | 차이 없음 |

### 값

측정한 정상 문장은 ms 단위이므로, 값은 설계한 대기와의 순서가 정한다.

| 관점 | (가) 문장 10초·소켓 30초 (권장) | (나) 문장 6초·소켓 15초 | (다) 문장 30초·소켓 60초 |
|---|---|---|---|
| 정확성 | 잠금 대기 상한보다 5초 이상 길어 `503 *_BUSY`가 그대로다. 잠금을 두 번 기다리는 문장(3+3초)도 `503`이다 | 런북 5초와 1초 차이다. 잠금을 두 번 기다리면 `503` 대신 `500`이 먼저 날 수 있다 | (가)와 같다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능(연결 점유) | 느린 문장이 연결을 쥐는 최대 10초. 풀 10개가 다 막혀도 10초 뒤 풀린다 | 최대 6초 | 최대 30초. 그동안 다른 요청은 연결 대기(이 ADR을 쓸 때 30초) 뒤 실패한다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성(데이터 증가) | 정상 문장 p99(1.1ms)보다 매우 길어 데이터가 늘어도 여유가 크다 | 여유가 가장 작아 데이터가 늘면 정상 문장이 먼저 잘릴 수 있다 | 여유가 가장 크다 |
| 운영 부담 | 넘은 문장은 ERROR 로그로 남아 느린 쿼리를 찾기 쉽다 | 정상 문장이 잘려 값을 고치는 배포가 생길 수 있다 | DB 장애 때 회복이 느리다 |
| 사용자 경험 | DB가 멈추면 약 10초 뒤 오류 화면 | 약 6초 뒤 오류 | 약 30초 로딩 뒤 오류 |
| 구현량 | 차이 없음 | 차이 없음 | 차이 없음 |

- 소켓 30초는 HikariCP 권장값(가장 긴 문장의 2~3배 또는 30초 중 큰 값)과 같다. (나)의 15초는 이 권장보다 짧다.
- 프론트에는 요청 시간 제한이 없다. 서버가 답하지 않으면 nginx 기본값 60초 뒤 `504`다. (가)는 DB 장애 때 그보다 먼저 응답한다.

### 마이그레이션

| 관점 | (M1) 앱 풀 그대로, 파일 안 `SET LOCAL` 최대 15초 (권장) | (M2) 마이그레이션 전용 연결, 따로 큰 상한(예: 파일에서 최대 10분, 소켓 20분) |
|---|---|---|
| 정확성 | 기본 10초. 넘으면 앱 시작이 실패하고 그 파일은 통째로 되돌아간다 | 기본 10초, 파일에서 최대 10분. 앱 시작 안에서 긴 작업을 할 수 있다 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능(잠금) | 문장 하나는 최대 15초. 파일 전체의 잠금 보유는 문장 시간의 합이라 상한이 묶지 않는다. 누적 10초를 넘을 작업은 런북으로 나누는 규칙으로 막는다 | 문장 하나 최대 10분. 파일 전체의 잠금 보유는 그 합이다. 그동안 그 테이블을 쓰는 요청이 멈출 수 있다 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성(데이터 증가) | 15초를 넘는 작업은 런북 단계로 나눠야 한다. V6 머리말이 이미 큰 표는 나누라고 정해 두었다 | 더 큰 작업도 앱 시작 안에서 된다. 대신 배포(시작)가 그만큼 길어진다 |
| 운영 부담 | 긴 작업은 운영자가 런북으로 따로 실행한다 | 연결 설정 한 벌을 더 관리한다 |
| 사용자 경험 | 배포 중 한 표의 요청이 막히는 시간은 그 파일의 누적 잠금 시간이다. 문장마다 15초를 넘지 않고, 누적이 길 작업은 런북으로 뺀다 | 문장마다 최대 10분까지 막힐 수 있다 |
| 구현량 | 검사 테스트 1개 + 테스트 설정 1줄 | 설정 클래스 1개(`FlywayConfigurationCustomizer`로 연결 교체) + 테스트 |

- 측정한 마이그레이션은 빈 DB에서 합계 48ms다. 설계 중인 V17(CHECK 교체, 잠금 대기 3초)도 두 안 모두에서 문제없다.

### 응답은 `500`을 유지한다

- 00 공통 규칙은 예상하지 못한 오류를 `500`으로 정한다. 설계한 대기(잠금 대기)는 이미 경로마다 `503`으로 나뉘어 있다. 전역 상한은 설계하지 않은 느린 문장과 DB 장애를 막는 안전장치다.
- `503`은 "잠시 뒤 다시"를 뜻해 재시도를 부른다. 느린 쿼리를 다시 보내면 DB 부하가 커진다.
- `500`과 ERROR 로그는 "고쳐야 할 쿼리가 있다"는 신호로 남는다.
- API 계약이 바뀌지 않으므로 `docs/api/` 계약 검토(`api-and-interface-design`)는 대상이 없다. 새 코드(`DatabaseTimeoutValidation`)는 다른 모듈이 쓰는 공개 인터페이스가 없다.

### 응답 대기 상한과 결과를 모르는 쓰기

- `statement_timeout`(10초)이 `socketTimeout`(30초)보다 짧으므로, DB가 살아 있으면 DB가 먼저 문장을 끊고 응답한다. 응답 대기 상한이 걸리는 것은 DB 프로세스가 멈췄거나 네트워크가 끊긴 경우뿐이다.
- `COMMIT`을 보낸 뒤 응답 대기 상한이 걸리면 앱은 커밋 결과를 모른다. DB에서는 커밋됐을 수도, 아닐 수도 있다. 앱은 `500`을 돌려준다.
- 결과를 모르는 쓰기는 `socketTimeout`이 새로 만드는 것이 아니다. 지금도 네트워크가 끊기면 같은 일이 생기고, 그때 앱은 끝없이 기다린다. `socketTimeout`은 그 대기를 30초로 줄인다.
- 새로 생기는 경우가 하나 있다. DB가 30초 넘게 멈췄다가 회복하면, 전에는 기다린 끝에 성공했을 요청이 이제 `500`으로 끝난다. 커밋은 됐는데 앱은 실패로 처리하므로, 커밋 뒤에 하던 일이 빠진다. 예: 외부 계정 해제(`ExternalAccountService`)는 커밋 뒤 Redis 캐시(`DisplayCache`·`CandidateCache`·`ProfileCache`)를 비우는데, 이 경우 비우지 않아 해제된 계정의 캐시 항목이 만료(후보 10분, 표시·프로필 1시간)까지 남는다. 읽는 쪽은 DB에서 읽은 계정으로 캐시를 찾으므로 해제된 계정이 다시 보이지는 않는다. 남은 프로필 캐시는 Spotify 아티스트 id로 찾으므로, 1시간 안에 같은 아티스트를 다시 연결하면 그 값을 다시 쓸 수 있다. 다시 보내면 이미 해제돼 `404`다. 30초 넘는 DB 멈춤은 장애이고 캐시는 만료로 사라지므로 코드는 바꾸지 않는다(review-pass 보안 리뷰 낮음, 2026-12-02).
- 다시 보내도 한 번만 처리되는 쓰기: 행사 등록은 멱등 키로 같은 행사를 두 번 만들지 않는다(event_management/03). 그 밖의 쓰기는 지금의 네트워크 장애 때와 같고, 이 결정이 바꾸지 않는다.

## 설계 상세

### 바뀌는 파일

| 파일 | 바뀌는 것 | 비고 |
|---|---|---|
| `backend/src/main/resources/config/database.properties` | 두 줄과 주석(이 ADR 링크, 순서 규칙) | 강석윤 님 파일 → PR 특이사항 |
| `backend/src/main/java/com/nsu/capstone/global/config/DatabaseTimeoutValidation.java` | 새 파일. 시작 검증(Decision 6) | Lombok 권장 4개 |
| `backend/src/test/resources/lombok-style-files.txt` | 위 새 파일 한 줄을 끝에 더한다 | 공유 파일. 다른 브랜치도 줄을 더하므로 merge 때 확인 |
| 새 테스트 설정(전용 컨텍스트) | PostgreSQL을 `@ServiceConnection(type = JdbcConnectionDetails.class)`로 등록 | |
| `backend/src/test/java/com/nsu/capstone/TestcontainersConfiguration.java` | Flyway 연결 정보에만 상한 URL 파라미터를 붙인다(Decision 4) | 강석윤 님 파일 → PR 특이사항. PR 리뷰 P1 |
| `backend/compose.yaml` | postgres 서비스에 `org.springframework.boot.jdbc.parameters` 레이블(Decision 4) | 강석윤 님 파일 → PR 특이사항. PR 리뷰 P1 |
| `backend/src/main/java/com/nsu/capstone/event/config/EventRegistrationProperties.java` | `db-timeout`이 1ms 이상 5초 이하가 아니면 시작 때 거절. 지금은 0.5ms가 통과해 `toMillis()`가 `0ms`(상한 해제)가 되고, 60초는 소켓 30초보다 길어 잠금 경합이 `503` 대신 연결 실패 `500`이 된다 | event/ 파일. 지휘 세션이 NSU-155에서 고치도록 정했다(2026-12-02). 127 브랜치는 이 파일을 고치지 않았고, PR 전에 충돌을 다시 확인한다 |
| 새 테스트 | 아래 테스트 기준 | |
| `docs/adr/external_links/00_external_account_links.md` | "일부러 고치지 않은 것" 표의 두 행을 이 ADR과 NSU-175로 잇는다 | |
| `backend/build.gradle` | test 입력에 `docs/runbook` 전체, 테스트 JVM에서 `SPRING_FLYWAY_*` 환경 변수 제거 | 강석윤 님 파일 → PR 특이사항 |
| `.github/workflows/ci.yml` | `backend-lint`의 테스트에 `DatabaseTimeoutOrderTest`를 더한다 | PR 리뷰 반영 |

- 경로별 상한 코드(`EventRegistrationService`, `IdentityVerificationRepository`, 저장소들의 `SET LOCAL lock_timeout`)와 기존 마이그레이션은 고치지 않는다. 기존 마이그레이션은 주석만 바꿔도 Flyway 체크섬이 바뀐다.

### 타입 스케치

```java
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class DatabaseTimeoutValidation implements InitializingBean {

    /** 코드·마이그레이션·런북의 가장 긴 잠금 대기 상한(런북 5초). 순서 검사 테스트가 실제 값과 맞춘다. */
    static final Duration MAX_LOCK_TIMEOUT = Duration.ofSeconds(5);

    private final DataSource dataSource;

    @Override
    public void afterPropertiesSet() throws SQLException {
        // 풀에서 연결 하나를 빌려 getNetworkTimeout()(ms, DB 왕복 없음)을 먼저 확인하고, 그다음 pg_settings의 statement_timeout(ms)을 읽는다.
        // 순서가 반대면 socketTimeout=0인 연결에서 DB가 멈출 때 조회가 끝없이 기다린다(PR 전 Codex 리뷰 지적).
    }

    /** 채택 값과 다르면 IllegalStateException. 메시지는 한국어로 실제 값과 기대 값을 쓴다. */
    static void check(Duration statementTimeout, Duration socketTimeout) { ... }

    /** 검증이 끝난 뒤에만 마이그레이션한다(Decision 6). */
    @Bean
    FlywayMigrationStrategy timeoutCheckedMigration() {
        // 이 설정 빈이 afterPropertiesSet()을 마친 뒤에 만들어진다. migrate() 전에 Flyway의 DataSource도 같은 기준으로 검사한다.
        return flyway -> { verify(flyway.getConfiguration().getDataSource()); flyway.migrate(); };
    }
}
```

### 테스트 기준

동작마다 테스트 하나를 쓰고 실패를 본 뒤 구현한다.

1. 풀에서 빌린 연결의 `statement_timeout`이 `10s`다.
2. 풀에서 빌린 연결의 `getNetworkTimeout()`이 `30000`(ms)이다. `socketTimeout`을 ms로 착각해 `30000`을 넣으면(8시간 넘게) 이 테스트가 잡는다.
3. 한 연결에서 트랜잭션 안에 `set_config('statement_timeout', '3000ms', true)`를 쓰고 커밋하면 값이 다시 `10s`다. `RESET statement_timeout` 뒤에도 `10s`다. 경로별 상한이 풀 연결에 남지 않는다는 뜻이다.
4. 경로별 상한이 없는 API가 테이블 잠금을 기다리면 약 10초(9.5초 이상 13초 미만) 뒤 `500 INTERNAL_SERVER_ERROR`로 끝나고 ERROR 로그가 남는다. 잠금을 푼 뒤 같은 API는 `200`이다. 예: 풀 밖의 연결이 `LOCK TABLE regions IN ACCESS EXCLUSIVE MODE`를 쥔 채 `GET /api/v1/regions`.
   - 잠금을 쥐는 풀 밖 연결에는 `SET idle_in_transaction_session_timeout = '20s'`를 건다. 단언이 실패해도 DB가 20초 뒤 그 연결을 끊어 잠금을 푼다. 다른 스레드가 그 연결로 롤백하는 예약 작업은 두지 않는다(닫힌 연결 사용과 롤백 겹침을 피한다, PR 대체 Codex 리뷰).
   - 잠그기 전에 같은 GET을 한 번 불러 첫 요청의 준비 시간(HQL 번역 등, 측정 0.6~1.3초)이 시간 창에 들어가지 않게 한다.
   - 이 테스트는 로컬 평문 로그 설정(`LOG_LOCAL_MODE=true`)에서도 같은 결과를 내도록 테스트 속성으로 로컬 모드를 끄고 `logstash` 형식을 고정한다(`LogLevelFloorTest`와 같은 방식).
   - 남는 ERROR 로그는 배포용 형식(`MessagelessStackTracePrinter`, 예외 메시지 없이 클래스 이름 체인)에서도 `QueryTimeoutException`을 담는다. 운영자는 이 클래스 이름으로 문장 상한 초과를 다른 DB 오류와 구분한다. 응답 대기 상한은 원인 체인의 `SocketTimeoutException`으로 구분한다. SQL 본문과 예외 메시지는 남기지 않는다(logging/00).
5. 경로별 `503`은 그대로다. 행사 등록·본인확인·외부 계정·프로필·일정의 기존 잠금 대기 테스트가 바뀌지 않고 통과한다. 기존 테스트 전체(런북 테스트, `@WebMvcTest` 슬라이스, 풀 1개인 `ExternalAccountConnectTransactionIntegrationTest` 포함)도 고치지 않고 통과한다. 웹 슬라이스는 일반 `@Component`를 검사하지 않아 시작 검증이 들어가지 않는다.
6. 전용 컨텍스트에 잘못된 상한(예: `socketTimeout` 0)을 주면 시작이 실패하고, 그 DB에는 `flyway_schema_history`도 첫 마이그레이션의 표도 생기지 않는다.
6-1. 전용 컨텍스트(Decision 4)에서 Flyway의 DataSource가 앱 DataSource와 같은 객체이고, 거기서 빌린 연결의 `statement_timeout`이 `10s`, `getNetworkTimeout()`이 `30000`이다. 새 컨테이너의 모든 마이그레이션이 이 연결로 끝난다. 공통 설정 파일에 `spring.flyway.url`·`user`를 더하면 이 테스트가 깨진다. Gradle `test` 작업은 `SPRING_FLYWAY_`로 시작하는 환경 변수를 테스트 JVM에 넘기지 않는다(`build.gradle`, 파일 검사로 고정). 그래서 그 변수가 있는 장비에서도 모든 테스트의 Flyway는 테스트 컨테이너만 본다. `{vendor}`가 든 `spring.flyway.locations`가 함께 있을 때 Spring Boot가 커스터마이저보다 먼저 외부 DB 메타데이터를 읽는 길도 이것으로 막힌다. 전용 설정의 `FlywayConfigurationCustomizer`(Flyway의 DataSource가 앱 풀이 아니면 `migrate()` 전에 거절, `FlywayOnApplicationPoolGuardTest`)는 Gradle 밖(IDE 직접 실행)을 위한 두 번째 막이고, 이때 `{vendor}` 조합은 막지 못한다. 접두어 필터라 `SPRING_APPLICATION_JSON` 같은 다른 표기는 거르지 않는다. 작업 디렉터리의 로컬 설정 파일(`config/*.properties` 등)에 `spring.flyway.url`을 둔 경우도 막지 않는다. 테스트의 Flyway가 외부 DB를 고를 수 있다는 지적이 세 번째(PR 대체 리뷰 2회)라, 더 막지 않고 이 경계로 둔다. 접속 정보는 환경 변수로만 넣는 레포 규칙(AGENTS.md)이 전제다. 속성을 빈 값으로 덮는 방식은 쓰지 않는다. Spring Boot 4.1.1은 URL이 `null`이 아니면 새 DataSource를 만든다.
6-2. 운영 경로(테스트 전용 설정 없이 레포 설정과 앱 풀 검증만 있는 컨텍스트)에서 `spring.flyway.url`(상한 파라미터 없음)이나 `spring.flyway.user`로 Flyway에 별도 연결을 주면 시작이 실패하고, 그 DB에는 `flyway_schema_history`도 첫 마이그레이션의 표도 생기지 않는다. 같은 별도 연결에 상한 URL 파라미터를 붙이면 마이그레이션이 끝나고 시작한다(PR 리뷰 P1).
7. 시작 검증(단위): `10s`·`30s`만 통과한다. 0, 문장 6초·소켓 12초(순서는 맞지만 다른 값), 소켓 30,000초(단위 착각)는 각각 실패한다. 실패 메시지는 실제 값과 기대 값을 담는다.
8. 순서 검사(파일을 읽는 테스트)
   1. `database.properties`의 `options`에서 `statement_timeout`을, `socketTimeout`을 읽어 Decision 2의 순서를 확인한다. `options` 안에 `statement_timeout` 지정이 둘 이상이면 실패한다(PostgreSQL은 마지막 값을 쓴다). 읽은 두 값에 시작 검증의 `DatabaseTimeoutValidation.check(...)`도 적용해, `socketTimeout=30000`(ms로 착각)처럼 시작 때만 드러나던 단위 오타를 PR CI(`backend-lint`)에서 잡는다(PR 리뷰 P2).
   2. `src/main/java`, `src/main/resources/db/migration`, `docs/runbook`(`.md`·`.sql`)에서 `lock_timeout`을 정하는 문장(`SET LOCAL lock_timeout = '<값>'`)의 값은 모두 `MAX_LOCK_TIMEOUT`(5초) 이하다. 런북은 psql 세션 수준 `SET lock_timeout`도 받고 같은 범위로 검사한다. `CREATE INDEX CONCURRENTLY`는 트랜잭션 밖에서 돌아 `SET LOCAL`이 듣지 않기 때문이다.
   3. `src/main/java`와 마이그레이션에서(런북은 제외한다. 런북은 운영자 전용 psql 세션이고 15초를 넘는 작업을 맡는다) `statement_timeout`을 정하는 문장은 `SET LOCAL statement_timeout = '<값>'`만 있고, 값은 `socketTimeout`의 절반(15초) 이하다.
   4. `src/main/java`와 마이그레이션에(런북은 제외한다) 세션 수준 `SET statement_timeout`·`SET lock_timeout`(`LOCAL` 없음, `ALTER ... SET` 포함)과 `set_config(..., false)`가 없다. 세션 수준 설정은 풀 연결에 남아 그 연결을 받는 다음 요청에 걸린다.
   5. `set_config('lock_timeout' | 'statement_timeout', ...)`를 쓰는 운영 파일은 `EventRegistrationService`, `IdentityVerificationRepository`, `MusicTransactions`(곡 쓰기, NSU-89에서 추가) 세 개다(파일 이름이 아니라 `backend` 기준 상대 경로로 비교한다). 세 파일의 호출은 값을 바인드 변수로 넘기고 세 번째 인자가 `true`(트랜잭션 안에서만)인 형식만 받는다. 새 파일이 쓰면 이 테스트를 고쳐야 하므로 리뷰에서 순서를 보게 된다. 세 파일의 값(행사 등록은 `EventRegistrationProperties`의 `db-timeout` 기본값과 레포 설정 파일의 값, 본인확인은 `DB_TIME_LIMIT`, 곡 쓰기는 `music.write-wait`의 기본값과 레포 설정 파일의 값)은 5초 이하다. 본인확인은 `set_config`의 `:limit`에 `DB_TIME_LIMIT`을 바인딩하는지도 확인한다.
       - 마이그레이션 `V34__create_performance_video_links.sql`(공연 영상 링크, NSU-234)은 `set_config('transaction_timeout', ...)`만 쓸 수 있는 파일이다. 함수 `performance_video_links_bound_transaction`이 링크 추가(1분)와 기록 표 쓰기(1시간) 트랜잭션의 수명을 묶는다(external_links/01 15번). 값은 함수 인자에서 계산하므로 바인드 변수가 아니다. 대신 설정 이름은 `transaction_timeout`뿐이고 세 번째 인자는 리터럴 `true`다. 세 번째 인자는 호출마다 그 호출의 괄호 안에서 본다. 한 문장에 호출이 둘이면 뒤 호출의 `true`로 앞 호출의 `false`가 통과하지 않는다(PR #420 CodeRabbit). `lock_timeout`·`statement_timeout`은 이 파일에서도 거절한다. 순서: 1분·1시간은 문장 상한(10초)보다 길고, 함수는 이미 더 짧게 걸린 값(예: 역할 기본값 2분, `SET LOCAL '10s'`)을 늘리지 않는다. 트랜잭션마다 절대 마감 하나(`performance_video_links.deadline`, 트랜잭션 안에서만)를 두고, 언제나 0으로 끈 뒤 그 마감까지 남은 시간으로 다시 건다. 처음 마감은 지금 + `max_age`와 시작 + 이미 걸린 값 중 이른 쪽이고, 다시 부르면 늦추지 않는다. 마이그레이션 자체의 `SET LOCAL transaction_timeout` 검사(10초 이하, 0 뒤 값)는 이 함수 본문에는 걸리지 않는다. 함수는 마이그레이션 트랜잭션이 아니라 앱·운영자 트랜잭션에서 돌기 때문이다(PR #420 CI).
   6. `src/main/resources`의 `.properties` 파일도 읽는다. 원문 줄이 아니라 `java.util.Properties`로 파싱한 값을 검사해 `\` 줄 이어쓰기도 한 문장으로 본다. 한 파일 안의 여러 문서(`#---`)에서 겹친 키는 마지막 값만 보인다(지금 해당 파일 없음, `shortcut` 주석). 연결 초기화 SQL(`connection-init-sql`, `init-sqls` 등)로 세션 수준 상한을 거는 설정은 4번과 같이 실패한다.
   - 마이그레이션에 `CONCURRENTLY`가 없다(SQL 주석 줄은 빼고, 단어 단위로 본다. `concurrently_processed` 같은 식별자는 걸리지 않는다. V6·V13 주석에 이 단어가 있다). 런북의 `CREATE INDEX CONCURRENTLY`는 허용한다.
   - 검사 전에 공백을 정규화한다(연속 공백·줄바꿈은 한 칸, 괄호·쉼표·`=` 둘레 공백 제거). `set_config (`나 줄이 나뉜 `SET` 같은 서식 차이는 이 단계가 덮는다. 서식 누락 지적이 review-pass와 PR 전 리뷰에서 두 번 나와, 경우를 하나씩 더하지 않고 정규화로 일반화했다.
   - 정규식 검사라 따옴표 식별자, SQL 중간 주석, Java 문자열 연결, 설정 이름을 바인드로 넘기는 `set_config`, `src/seed/java`는 보지 않는다. 실수를 막는 검사이고 일부러 피하는 것까지 막으려면 SQL 파서가 필요하다. 지금 레포에는 그런 문장이 없다(`DatabaseTimeoutRules`의 `shortcut` 주석). 파일 검사 빈틈 지적이 PR 봇 리뷰에서 세 번째로 나와(CodeRabbit Minor 7건), 바로 고칠 수 있는 것만 고쳤다. 이후 같은 종류는 고치지 않고 이 경계로 답한다. `build.gradle`의 test 입력 선언도 문자열로만 확인한다(Gradle이 런북 변경으로 `test`를 다시 도는지는 실행으로 보지 않는다).
   - 모든 값은 1ms 이상이어야 한다. PostgreSQL에서 `0`은 상한을 끈다는 뜻이라, `SET LOCAL statement_timeout = '0s'`는 전역 10초까지 없앤다(설계 리뷰 지적).
   - 값을 읽을 수 없는 형식이 나오면 통과시키지 않고 실패한다. 숫자는 9자리까지 읽고, 더 길면 그 문장의 위반으로 남긴 채 다음 파일을 계속 검사한다. 값 뒤에 문자가 붙은 단위 오타(`10ss`)는 파일 검사가 놓친다. PostgreSQL이 연결 때 그 값을 거절하므로 시작 검증과 앱 풀을 쓰는 통합 테스트가 잡는다(파일 검사 빈틈의 경계). 새 형식을 쓰려면 테스트를 함께 고친다.
   - 실패 메시지는 어긴 파일과 값, 이 ADR 경로를 쓴다.
   - 이 검사(`DatabaseTimeoutOrderTest`)는 Docker 없이 도는 파일 검사라 PR CI(`backend-lint`)에서도 돈다. 마이그레이션에 금지 문장이 들어가면 머지 전에 실패한다.
8-1. `EventRegistrationProperties`: 1ms·5초는 통과, 0.5ms·5.001초·60초는 시작 실패.
9. 두지 않는 테스트: 컨테이너를 멈춰 응답 대기 상한이 실제로 연결을 끊는지 보는 테스트는 두지 않는다. 같은 컨테이너를 쓰는 다른 테스트를 흔들고, 끊는 동작은 pgjdbc 문서가 정한다. 값이 연결에 들어갔는지(기준 2)로 대신한다.

### 설계 리뷰 반영 (grill 20261202T113839Z-82956d98, 1차)

| 지적 | 확인 | 반영 |
|---|---|---|
| 공통 Testcontainers 설정을 바꾸면 풀 1개 테스트가 시작하지 못한다 | 맞다. Flyway 12.4.0 `PostgreSQLDatabase.useSingleConnection()`이 트랜잭션 잠금(기본값)에서 `false`다 | 공통 설정은 그대로 두고 전용 컨텍스트에서 앱 풀 마이그레이션을 확인한다(Decision 4, 테스트 기준 6). `TestcontainersConfiguration`은 바뀌는 파일에서 빠진다 |
| 순서만 보는 시작 검증은 소켓 12초나 30,000초를 통과시킨다 | 맞다 | 실제 값이 채택 값과 정확히 같은지 본다(Decision 6, 테스트 기준 7) |
| 문장별 15초로는 파일 전체의 잠금 보유를 묶지 못한다 | 맞다(V14처럼 첫 `ALTER`의 잠금이 커밋까지 남는다) | 문장 상한과 잠금 보유를 나눠 적고, 런북 분리 기준을 첫 충돌 잠금부터 커밋까지의 누적 시간으로 바꿨다(Decision 4, 마이그레이션 표). 누적 시간은 테스트로 강제하지 못해 리뷰 규칙으로 둔다(Consequences) |
| `0`이 순서 검사를 통과하고, 행사 등록 0.5ms가 `0ms`(상한 해제)가 된다 | 맞다(`toMillis()`가 0) | 파일 검사는 1ms 이상만 받는다. `EventRegistrationProperties`가 1ms 미만을 거절한다(event/ 파일이라 지휘 세션 확인 뒤) |
| 운영 로그에서 `57014`를 구분할 수 없다 | 일부 맞다. 메시지는 빠지지만 `MessagelessStackTracePrinter`가 예외 클래스 체인을 남긴다 | 새 로그 필드 없이 `QueryTimeoutException`·`SocketTimeoutException` 클래스 이름으로 구분한다. 테스트 기준 4가 배포용 형식 로그에 클래스 이름이 남는지 확인한다 |

### 설계 리뷰 반영 (2차, 전체 재리뷰)

| 지적 | 확인 | 반영 |
|---|---|---|
| 시작 검증보다 Flyway가 먼저 돌 수 있다 | 맞다. `FlywayMigrationInitializer`도 `afterPropertiesSet()`에서 마이그레이션한다. 레포에 순서를 정하는 장치가 없다 | `FlywayMigrationStrategy`가 검증에 의존하게 했다(Decision 6). 잘못된 상한이면 마이그레이션이 하나도 적용되지 않는 테스트(테스트 기준 6) |
| 행사 등록 `db-timeout`이 30초보다 길어도 시작한다 | 맞다 | 바인딩 값을 1ms~5초로 검증(테스트 기준 8-1). 1차의 "위 끝은 운영에서 지킨다"를 장치로 바꿨다 |
| 런북 분리 기준이 DDL의 잠금 대기를 빠뜨린다 | 맞다 | 기준을 대기열 진입부터 커밋까지로 바꾸고 예를 넣었다(Decision 4) |
| 짧은 `CREATE INDEX CONCURRENTLY`도 Flyway 잠금 트랜잭션에 막힌다 | 맞다(Flyway 트랜잭션 잠금은 별도 연결의 트랜잭션을 연다, 1차에서 확인한 `useSingleConnection()=false`) | 항상 런북으로 하고 파일 검사가 막는다(Decision 4, 테스트 기준 8) |

- 같은 종류의 반복: 2차의 행사 등록 위 끝은 1차의 "0 값" 지적과 같은 종류(경로별 상한 값의 범위)다. 하나씩 막지 않고, 경로별 상한 값은 모두 "1ms 이상, 잠금 대기 5초 이하·문장 15초 이하"를 한 규칙으로 두고, 설정으로 바뀌는 값은 바인딩 때, 코드·SQL에 적힌 값은 파일 검사로 강제한다.

### PR 리뷰 반영 (강석윤 님, 2026-12-03)

| 지적 | 판단 | 반영 |
|---|---|---|
| P1. Flyway가 `SPRING_FLYWAY_URL`·`USER`로 별도 연결을 받으면 운영 마이그레이션이 상한 없이 돈다. 테스트 전용 가드는 운영에 없다 | 맞다. Spring Boot는 별도 연결에 앱 풀의 Hikari 연결 속성을 넘기지 않는다. 이전에는 Consequences의 경계로 두었다 | `migrate()` 직전에 Flyway의 실제 연결을 시작 검증과 같은 기준으로 검사한다(Decision 4·6, 테스트 기준 6-2). 앱 풀인지 객체를 비교하는 방식은 테스트·로컬 Flyway가 별도 연결이고 풀 1개 테스트가 있어 쓰지 않았다. 테스트와 로컬 Compose 연결에는 같은 상한 URL 파라미터를 붙였다 |
| P2. 파일 검사가 순서만 보고 고정값 10초·30초는 보지 않는다. 시작 검증 테스트는 PR CI 대상이 아니다 | 맞다. `socketTimeout=30000`이 파일 검사를 통과한다 | 파일 검사가 읽은 두 값에 `DatabaseTimeoutValidation.check(...)`를 적용한다(테스트 기준 8-1). 이 테스트는 `backend-lint`에서 돈다 |

## Consequences

- 잠금이나 DB 장애로 멈춘 요청이 10초(문장)·30초(응답 대기) 안에 연결을 돌려준다. 테이블 하나의 잠금이 풀 전체를 오래 막지 못한다.
- 지금까지 끝없이 기다리던 문장이 10초 뒤 `500`으로 끝난다. 데이터가 커져 10초를 넘는 정상 쿼리가 생기면 `500`과 ERROR 로그로 드러난다. 그 쿼리를 고치거나 이 ADR의 값을 다시 정한다.
- 다시 재는 조건: 정상 경로에서 `57014` ERROR 로그가 나올 때, 잠금 대기 상한을 5초보다 길게 해야 할 때, 마이그레이션이 15초를 넘어야 할 때. 운영 DB의 문장 시간은 그때 `pg_stat_statements`나 `log_min_duration_statement`로 잰다.
- 마이그레이션을 쓰는 사람은 Decision 4의 규칙을 지킨다(`SET LOCAL`만, 최대 15초, 그보다 긴 작업은 런북). 순서 검사 테스트가 어기면 실패한다.
- 로컬 bootRun, 테스트, 운영의 마이그레이션이 모두 상한을 받는다. Flyway가 상한 없는 연결을 받으면 마이그레이션 전에 시작이 실패한다.
- 런북(운영자 psql)의 문장에는 이 상한이 없다. 운영자가 직접 보고 끊는다. 런북은 이미 잠금 대기 5초를 건다.
- 운영 배포 환경에 `SPRING_FLYWAY_URL`·`SPRING_FLYWAY_USER`를 두면 Flyway가 별도 연결을 쓴다(`getMigrationDataSource`). 그 연결에 상한 URL 파라미터가 없으면 앱이 마이그레이션 전에 시작하지 않는다. 마이그레이션 전용 계정을 쓰려면 `SPRING_FLYWAY_URL`에 `options=-c%20statement_timeout%3D10s&socketTimeout=30`을 붙인다.
- `event.registration.db-timeout`은 설정으로 바꿀 수 있는 값이라, 순서 검사 테스트는 레포의 값(기본 3초)만 본다. `EventRegistrationProperties`가 바인딩된 값을 1ms 이상 5초 이하로 시작 때 검증하므로, 환경별로 값을 바꿔도 같은 규칙이 걸린다.
- 경로별 상한이 없는 문장도 전역 상한을 받는다. 예: 본인확인 저장소(`IdentityVerificationRepository`)는 확정 저장(`confirm`)에만 3초 상한을 걸고, `insertAttempt`·`findAttempt`·`close`·`findAccountStatus`·`findVerification`에는 걸지 않는다(NSU-177 backend-verify 지적, 기존 문제). 이 다섯 문장은 앱 DataSource의 `JdbcClient`를 쓰므로 이 결정 뒤 문장 10초·응답 대기 30초로 묶인다. 넘으면 그 서비스의 기존 예외 처리대로 끝난다. 경로별 3초 상한과 `503`을 더할지는 이 ADR의 범위 밖이다.
- 마이그레이션 파일 전체의 잠금 보유 시간은 테스트로 강제하지 못한다. 운영 데이터 크기에 달려 있기 때문이다. 문장 하나는 DB가 15초로 끊고, 누적 시간은 Decision 4의 런북 분리 기준(V6 머리말의 행 수 확인과 같은 리뷰 규칙)으로 다룬다.
- OAuth 콜백(authentication/01 남은 위험)의 DB 문장도 문장마다 10초 상한을 받는다. 콜백 전체의 기한은 이 결정이 정하지 않는다.

### 넘기는 것

| 항목 | 넘기는 곳 | 이유 |
|---|---|---|
| DB가 연속으로 실패할 때 외부 계정 확인 작업을 멈추기(external_links/00 "일부러 고치지 않은 것" 표) | NSU-175 | 이 결정은 문장 하나와 응답 대기 하나를 묶을 뿐, 아티스트 한 명의 처리 기한은 정하지 않는다. 남은 비용은 두 가지다. 한 아티스트의 트랜잭션 안에서 문장별 대기가 누적되는 것(예: `deleteChannel()`의 잠금·삭제·감사 기록, 문장마다 최대 10초)과 행마다 겪는 커넥션 대기(Hikari `connectionTimeout`)다. 중단 기준은 둘을 함께 세야 하고, 중단 기준과 풀 크기가 NSU-175 범위다(커넥션 대기 값은 뒤에 [db_timeouts/01](01_connection_wait_timeout.md)이 1초로 정했다). 작업 파일은 다른 이슈(NSU-154)가 고치는 중이다 |

## Excluded

| 뺀 것 | 이유 |
|---|---|
| 전역 `lock_timeout` | 잠금 대기는 경로마다 정해 `503`으로 나눈다(Decision 2 표). 전역 `statement_timeout`이 잠금 대기를 포함해 이미 묶는다 |
| `spring.transaction.default-timeout`, `@Transactional(timeout)`, Hibernate `jakarta.persistence.query.timeout`, JDBC `setQueryTimeout` | 클라이언트 쪽 타이머가 문장마다 취소 요청을 따로 보낸다(pgjdbc는 타이머와 별도 연결로 취소). 서버 쪽 `statement_timeout`이 같은 일을 연결 추가 없이 한다. 트랜잭션 전체 기한은 이슈 범위가 아니다 |
| `transaction_timeout`(PG17+), `idle_in_transaction_session_timeout` | 넘으면 세션을 끊는다(연결 폐기). 트랜잭션 안에서 앱이 DB 밖 일을 하며 오래 쥐는 문제는 문장 상한과 다른 문제다 |
| `client_connection_check_interval` | 앱이 먼저 끊은 뒤에도 DB가 긴 문장을 계속 도는 것을 막는 설정이다. 문장 상한(10초)이 응답 대기 상한(30초)보다 짧아 DB가 먼저 끝낸다 |
| pgjdbc `tcpKeepAlive`·`connectTimeout`(기본 10초)·`loginTimeout`, Hikari `connectionTimeout`·풀 크기 | 연결 만들기와 풀 대기는 NSU-175. 뒤에 Hikari `connectionTimeout`(1초)은 [db_timeouts/01](01_connection_wait_timeout.md)이 정했다. Hikari가 함께 거는 로그인 상한은 pgjdbc가 쓰지 않아 `loginTimeout`·`connectTimeout`은 그대로다(db_timeouts/01 "로그인 상한"). 풀 크기는 NSU-175에 남았다 |
| 전역 상한 초과를 `503`으로 | Rationale "응답은 500을 유지한다" |
| 값의 환경 변수화 | 단위(초·ms) 실수와 순서 위반이 리뷰·테스트 없이 들어갈 수 있다 |
| 외부 공개 API 검토(public-api-scout) | 외부 데이터·서비스를 쓰지 않는다 |

## Reused

- `spring.datasource.hikari.data-source-properties.*`: `logServerErrorDetail`과 같은 자리(ADR logging/00).
- `RedisTimeoutValidation`의 시작 검증 방식(`InitializingBean`, 어기면 시작 실패).
- `GlobalExceptionHandler`의 `500` 처리와 기존 `ErrorCode`. 새 오류 코드를 만들지 않는다.
- 경로별 `set_config`·`SET LOCAL lock_timeout` 코드와 그 `503` 처리.
- Spring Boot `@ServiceConnection(type = ...)`: 전용 테스트 컨텍스트가 운영과 같은 Flyway 연결을 쓰게 한다.
- `MessagelessStackTracePrinter`의 클래스 이름 체인: 문장 상한 초과를 로그에서 구분하는 데 새 로그 필드를 만들지 않는다.
- Spring의 예외 변환(`57014` → `QueryTimeoutException`).
- 런북 문서의 SQL을 읽는 기존 테스트(`ExternalAccountTakedownRunbookTest`)처럼, 순서 검사 테스트도 `docs/runbook`을 읽는다.

## Rejected Alternatives

- **경로마다 상한(나), DB 계정 설정(다)**: Rationale "거는 곳".
- **`connectionInitSql`, URL 파라미터**: Rationale "거는 방법".
- **문장 6초·소켓 15초, 30초·60초**: Rationale "값".
- **마이그레이션 전용 연결(M2)**: Rationale "마이그레이션". 앱 시작 안에서 긴 작업을 하면 배포가 그만큼 멈추고, 큰 표의 작업은 이미 나누기로 했다.
- **테스트는 그대로 두고 운영 연결만 문서로 설명**: 운영의 Flyway가 앱 풀을 쓴다는 사실을 테스트로 확인할 수 없다(테스트 기준 6이 불가능). 원칙은 테스트로 강제한다.

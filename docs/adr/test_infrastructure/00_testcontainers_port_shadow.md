# ADR: 테스트 컨테이너의 매핑 포트가 그 컨테이너인지 확인하고, 아니면 새 포트로 다시 띄운다

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-08** (NSU-204 설계 세션, 김동엽). Linear priority가 없어 설계 후보 경쟁(architect)은 생략했다. `RedisFixture`를 이번 범위에 넣는 것은 지휘 세션이 정했다(2026-12-08).
- 이슈: NSU-204(GitHub #319). 진단 노트와 재현 스크립트 위치는 이슈의 Agent notes에 있다
- 확인한 버전: Testcontainers 2.0.5, Spring Boot 4.1.1, pgjdbc 42.7.13, Lettuce 7.5.2, duct-tape 1.0.8, Docker Desktop 4.97.0(Engine 29.9.2, macOS). 동작은 라이브러리 소스 jar와 로컬 Docker에서 확인했다

## Context

macOS에서 전체 `./gradlew test`를 돌리면 통합 테스트 클래스 하나가 가끔 컨텍스트 시작에서 실패한다. 테스트 코드는 실행되지 않는다.

1. Docker Desktop은 컨테이너의 호스트 포트 P를 모든 주소(`*:P`)로 연다.
2. 다른 프로세스(IDE, CLI 도구 등)가 이미 `127.0.0.1:P`에서 듣고 있어도 macOS는 두 바인드를 함께 허용한다.
3. `localhost:P`로 가는 연결은 더 구체적인 `127.0.0.1:P`의 프로세스가 받는다.
4. 그래서 첫 DB 연결이 `08P01`이나 `EOFException`으로 실패한다. Redis 컨테이너에서도 같은 일이 났다(NSU-204 댓글).

그 포트에서 같은 종류의 서버가 듣고 있으면 실패하지 않고 테스트 명령이 그 서버에 간다. `GenerationLocksIntegrationTest`와 `BudgetLedgerRedisOutageTest`는 `FLUSHALL`(모든 키 삭제)을 보낸다.

Testcontainers의 기본 대기는 이 상태를 걸러내지 못한다.

| 컨테이너 | 기본 대기가 보는 것 | 가로채인 상태의 결과 |
|---|---|---|
| `PostgreSQLContainer` | 컨테이너 로그의 "ready to accept connections" 2번 | 통과 |
| Redis(`GenericContainer`) | 컨테이너 안에서 포트가 열렸는지, 호스트 포트가 연결을 받는지 | 통과(가로채는 프로세스도 연결은 받는다) |

2026-12-08에 이슈의 재현 스크립트로 다시 확인했다. 가짜 listener가 HTTP 400을 보내면 `08P01`, 바로 끊으면 `08001`(`EOFException`), 끄면 연결에 성공했다.

## Decision

### 1. 확인 기능이 있는 컨테이너를 만드는 지원 클래스를 둔다

테스트 소스에 `com.nsu.capstone.PortCheckedContainers`를 둔다. `postgres(DockerImageName)`와 `redis(DockerImageName)`가 확인 기능이 있는 컨테이너를 돌려준다. `redis`는 6379 포트를 노출한다.

- 두 컨테이너는 `waitUntilContainerStarted()`를 재정의한다. 기존 대기를 마친 뒤 매핑 포트를 확인한다.
- 확인에 실패하면 예외를 던진다. Testcontainers는 그 컨테이너를 지우고, `withStartupAttempts(3)`에 따라 새 컨테이너를 만든다. 새 컨테이너는 새 호스트 포트를 받는다.
  - 근거: `GenericContainer.tryStart`는 실패하면 `stop()`을 부르고, `Unreliables.retryUntilSuccess`가 다시 시도한다(2.0.5 소스).
  - 지우고 새로 만들면 다른 포트를 받는 것은 2026-12-08에 4번 확인했다(58738, 58740, 58743, 58744).
- 3번 모두 실패하면 컨테이너 시작이 실패하고, 예외 메시지에 포트 번호가 남는다.

### 2. 통과 조건은 하나다: 매핑 포트에 접속해 읽은 서버 식별값이 컨테이너 안의 값과 같다

| 서비스 | 컨테이너 안(`execInContainer`) | 호스트의 매핑 포트 | 식별값 |
|---|---|---|---|
| Postgres | `psql` | pgjdbc(`DriverManager`) | `pg_control_system()`의 `system_identifier`. 데이터 디렉터리를 만들 때 정해진다 |
| Redis | `redis-cli INFO server` | Lettuce | `run_id`. 서버 프로세스가 뜰 때 정해진다 |

- 접속 실패, 로그인 실패, 값 불일치, 시간 초과, 값을 읽지 못함은 모두 실패다.
- 주소는 숫자로 고정한다. 지원 클래스의 컨테이너는 `getHost()`가 `localhost`이면 `127.0.0.1`을 돌려준다. 원격 Docker처럼 다른 값이면 그대로 둔다.
  - 이 저장소의 소비처는 모두 컨테이너에서 주소를 받는다: `getJdbcUrl()`, `getHost()`, Spring Boot의 `@ServiceConnection`. 자식 JVM에도 이 값을 넘긴다. 따라서 확인과 모든 접속이 같은 주소를 쓰고, 이름 해석이 끼지 않는다.
  - 이름을 남기면 JVM마다 해석이 갈릴 수 있다. `java.net.preferIPv6Addresses=system`이면 JDK는 `localhost`를 `::1`로 푼다(2026-12-08 확인).
- 시도마다 확인 전체(컨테이너 안의 조회와 호스트 접속)에 마감 시간 20초를 둔다. 넘으면 실패다.
  - `execInContainer`에는 시간 상한이 없다(2.0.5 소스는 `awaitCompletion()`을 부른다). Testcontainers가 쓰는 duct-tape의 `Timeouts.getWithTimeout`을 재사용한다.
  - 접속의 개별 상한: Postgres `connectTimeout=2`, `socketTimeout=5`, `loginTimeout=10`(초). Redis 연결 2초, 명령 5초, 자동 재접속 끔
- 2026-12-08에 확인했다.
  - 컨테이너 안에서 읽은 값과 호스트에서 읽은 값이 두 서비스 모두 같았다.
  - HTTP 400, 바로 끊음, 무응답, SSH 인사말을 보내는 가짜 서버는 두 클라이언트가 모두 거절했다. 가장 오래 걸린 것은 pgjdbc의 무응답 10초였다.

### 3. 로그

실패를 감지하면 WARN 한 줄을 남긴다. 한국어로 쓰고 서비스 이름, 호스트, 포트 번호, 실패 원인, "이 포트에서 이 컨테이너가 아닌 곳이 답했을 수 있다"를 담는다.

### 4. 적용 범위

| 대상 | 처리 |
|---|---|
| `TestcontainersConfiguration`의 Postgres·Redis | 생성 코드 두 곳만 바꾼다. 빈의 반환 타입과 `@ServiceConnection`은 그대로다. `FlywayOnApplicationPoolConfiguration`은 이 설정에 위임하므로 함께 적용된다 |
| `GenerationLocksIntegrationTest`, `LogStartupPrivacyTest`, `DatabaseTimeoutStartupTest`, `IdentityVerificationRollbackIntegrationTest` | 직접 만드는 컨테이너를 지원 클래스로 바꾼다 |
| `RedisFixture` | 같이 바꾼다. 이 파일로 컨테이너를 만드는 테스트(`BudgetLedgerRedisOutageTest` 등)에 적용된다. 열린 PR #370·#367이 같은 파일의 다른 곳을 고치므로 별도 커밋으로 둔다. 충돌하면 그 커밋만 빼고 후속으로 넘긴다 |
| `SignupLimitAdminIntegrationTest`의 격리 Redis | 바꾸지 않는다. 컨테이너 안에서 `redis-cli`만 실행해 호스트 포트를 쓰지 않는다 |
| nginx(`ClientIpTrustIntegrationTest`), LocalStack(S3 테스트) | 바꾸지 않는다. 이슈의 대상은 Postgres와 Redis다 |

### 5. 원칙을 테스트로 강제한다

`src/test/java` 소스를 읽는 검사 테스트를 둔다. 지원 클래스 밖에서 `new PostgreSQLContainer`나 Redis 이미지의 `new GenericContainer`를 찾으면 실패한다. 예외는 파일 이름과 이유를 검사 테스트에 적는다. 지금 예외는 `SignupLimitAdminIntegrationTest` 하나다(`RedisFixture` 커밋 전까지는 `RedisFixture`도 예외다).

- 이 검사는 소스 문자열 검사다. 실수로 직접 만드는 코드를 잡는 것이 목적이며, 이미지 이름을 숨기는 우회까지 막지는 않는다.
- `RedisFixture`를 바꾸는 커밋은 그 파일의 예외 항목을 지우는 변경까지 담는다. 그 커밋을 빼도 검사 테스트가 통과한다.

## Rationale

### 방향

| 관점 | A. 확인하고 다시 띄우기 (채택) | B. JVM당 컨테이너 하나 공유 | C. 실패하면 다시 실행 |
|---|---|---|---|
| 정확성 | 가로채인 포트를 감지해 버린다 | 확률만 낮춘다 | 막지 않는다 |
| 보안(데이터) | 다른 서버에 테스트 명령이 가지 않는다(확인 시점 기준) | 막지 않는다 | 막지 않는다 |
| 성능 | 컨테이너마다 확인 1번. 겹칠 때만 재시작 | 컨테이너 시작 횟수가 줄어 실행이 빨라진다 | 실패하면 전체 재실행(16~25분) |
| 메모리 | 지금과 같다 | 덜 쓴다 | 지금과 같다 |
| 확장성 | 테스트가 늘어도 그대로 동작한다 | 테스트가 늘수록 이득이 커진다 | 테스트와 세션이 늘수록 더 자주 실패한다 |
| 운영 부담 | 지원 클래스 하나를 유지한다 | 컨텍스트가 데이터를 공유해 정리 규칙이 필요하다 | 실패마다 사람이 원인을 판단한다 |
| 개발자 경험 | 거짓 실패가 사라진다 | 거짓 실패가 줄고 빨라진다 | 지금과 같다 |

B는 실행 시간을 줄이는 별도 작업으로는 의미가 있지만 A를 대신하지 못한다.

### 확인 방법

이슈의 권장안은 예시로 SSLRequest와 `PING`의 첫 응답을 보는 방법을 들었다. 설계 리뷰에서 그 방법의 오판이 나와 식별값 비교로 바꿨다.

| 관점 | 첫 응답만 보기 | 같은 클라이언트로 식별값 비교 (채택) |
|---|---|---|
| 정확성 | SSH 인사말 `SSH-2.0-…`의 첫 바이트 `S`를 Postgres로 판정한다 | 테스트가 쓰는 클라이언트로 접속(Postgres는 로그인까지)하고, 그 컨테이너인지까지 본다 |
| 보안(데이터) | 다른 Redis도 `+PONG`을 보내 통과한다. 그 서버에 `FLUSHALL`이 갈 수 있다 | 다른 서버는 식별값이 달라 거절한다 |
| 성능 | 컨테이너마다 연결 1번 | 컨테이너마다 `exec` 1번과 접속 1번(2026-12-08 측정 각 0.2초 이하). 컨테이너가 수십 개면 전체 실행이 십수 초 안팎 늘 수 있다 |
| 메모리 | 차이 없음 | 차이 없음(확인 뒤 연결을 닫는다) |
| 확장성 | 컨테이너 수에 비례한다 | 컨테이너 수에 비례한다 |
| 운영 부담 | 두 프로토콜의 바이트를 직접 다룬다 | 이미지에 `psql`과 `redis-cli`가 있어야 한다 |
| 개발자 경험 | 거짓 실패가 일부 남는다 | 로그에 원인(접속 실패, 식별값 불일치)이 남는다 |

### Rejected Alternatives

| 안 | 버린 이유 |
|---|---|
| `waitingFor(...)`로 대기 방식 교체 | `PostgreSQLContainer`의 로그 대기를 덮어쓴다. 되살리려면 라이브러리 내부 값을 복사해야 한다 |
| `start()`를 재정의해 직접 반복 | Testcontainers에 같은 재시도 기능(`withStartupAttempts`)이 있다 |
| 빈 메서드에서 `start()`한 뒤 확인 | 컨테이너 시작이 Spring의 수명 주기 밖으로 나간다. 직접 만드는 테스트에는 따로 써야 한다 |
| `TESTCONTAINERS_HOST_OVERRIDE` 환경 변수로 주소 지정 | 빌드·개발 환경 설정에 의존해 설정 없이 실행하면 빠진다. 지원 클래스가 주소를 돌려주면 항상 적용된다. 주소를 바꾸는 것만으로는 가로채기를 감지하지 못한다 |
| `JdbcDatabaseContainer.createConnection` 재사용 | 실패를 최대 120초 동안 다시 시도해 가로채인 포트를 빨리 버리지 못한다 |
| 컨테이너에 임의 값을 써 넣고 읽기 | 서버가 이미 고유한 식별값을 갖고 있어 데이터를 쓸 필요가 없다 |

## Reused

- Testcontainers의 `withStartupAttempts`, `waitUntilContainerStarted()` 재정의 지점, `execInContainer`
- 이미 의존성에 있는 pgjdbc, Lettuce, SLF4J, duct-tape(`Timeouts`)
- 새 의존성은 없다

## 테스트 기준

확인 로직은 접속 정보, 컨테이너 안의 식별값을 읽는 함수, 마감 시간을 받는 메서드로 두어 1·2번을 컨테이너 재시작 없이 시험한다.

1. Docker 없이: HTTP 400, 바로 끊음, 무응답, SSH 인사말을 보내는 가짜 서버를 Postgres 확인과 Redis 확인이 모두 거절하고 시간 상한 안에 끝난다. 컨테이너 안의 조회가 돌아오지 않으면 마감 시간 뒤에 실패한다.
2. 같은 종류의 다른 서버(Docker): 컨테이너 B의 포트를 컨테이너 A의 식별값으로 확인하면 거절하고, B의 식별값이면 통과한다. Postgres와 Redis 각각.
3. 재현(macOS, Docker): `127.0.0.1:P`에 가짜 listener를 먼저 띄우고, 첫 시도만 P에 고정 바인딩한다(`withCreateContainerCmdModifier`). 가짜 listener는 IPv4에만 있고 Docker는 IPv4·IPv6에 모두 열려 있으므로 IPv4만 가로채인 조건이다. Postgres와 Redis 각각 다음을 확인한다.
   - 컨테이너가 시작되고 매핑 포트가 P가 아니다.
   - `getHost()`가 `127.0.0.1`이고 JDBC URL도 그 주소를 쓴다.
   - 실제 요청(`SELECT 1`, `PING`)이 성공한다.
   - 가짜 listener가 연결을 받았고 로그에 P가 남았다. 이 확인이 없으면 다른 이유의 재시도로도 테스트가 통과한다.
4. Decision 5의 사용 검사 테스트.
5. 기존 통합 테스트는 단언을 바꾸지 않고 전체 `./gradlew test`를 통과한다.

## Consequences

- 평소에는 컨테이너마다 `exec` 1번과 접속 1번이 늘어난다. 겹치면 컨테이너를 다시 띄우는 시간이 든다.
- 가로채기를 감지하면 Testcontainers의 ERROR 로그("Could not start container")와 컨테이너 로그도 함께 남는다.
- 재시도는 다른 시작 실패에도 적용된다. 진짜 고장은 3번 실패한 뒤에 보고된다(시도마다 기본 대기 60초와 확인 20초로 최대 약 4분). 확인 실패는 어떤 이유든 같은 재시도 길을 탄다.
- 지원 클래스 컨테이너의 주소가 `localhost`에서 `127.0.0.1`로 바뀐다.
- 마감 시간을 넘긴 조회 스레드는 남을 수 있다. daemon 스레드라 JVM 종료를 막지 않는다.
- Postgres 식별값은 컨테이너 기본 사용자로 조회한다. 지금 저장소에는 사용자·초기화 스크립트·서버 설정을 바꾸는 Postgres 컨테이너가 없다.
- 한계
  - 확인을 마친 뒤에 다른 프로세스가 `127.0.0.1:P`를 새로 들으면 막지 못한다. 그 뒤의 새 접속은 그 프로세스에 갈 수 있다.
  - nginx·LocalStack 컨테이너는 확인하지 않는다.
  - 테스트가 `localhost`를 직접 적고 컨테이너 포트를 붙이면 주소 고정이 적용되지 않는다. 지금 그런 곳은 없다(2026-12-08 검색).
  - 재현 테스트는 macOS Docker Desktop의 동작에 기댄다. 다른 Docker 런타임에서는 첫 고정 바인딩이 거절될 수 있다.
- 되돌리기: 지원 클래스 호출을 원래 생성 코드로 바꾼다. 운영 코드, API, DB는 바뀌지 않는다.

## 설계 리뷰 반영

| 1차 지적(2026-12-08) | 반영 |
|---|---|
| 다른 Redis가 `PONG`을 보내면 `FLUSHALL`이 그 서버에 간다 | 식별값 비교(Decision 2) |
| 확인 연결과 Lettuce의 주소 해석이 다를 수 있다 | 확인을 테스트와 같은 클라이언트로 한다 |
| SSH 인사말의 `S`를 Postgres로 판정한다 | pgjdbc로 접속해 확인한다. 테스트 기준 1에 SSH 인사말을 넣었다 |

세 지적은 같은 종류다. 확인을 통과해도 테스트가 그 컨테이너가 아닌 곳에 갈 수 있었다. 경우마다 막지 않고 통과 조건을 하나로 바꿨다.

| 2차 지적(2026-12-08) | 반영 |
|---|---|
| 부모 JVM이 확인한 주소와 자식 JVM이 푼 주소가 다를 수 있다 | 컨테이너가 숫자 주소를 돌려준다 |
| `execInContainer`에 시간 상한이 없어 재시도까지 가지 못할 수 있다 | 확인 전체에 마감 시간을 둔다 |

첫 번째는 1차의 주소 해석 지적과 같은 종류가 다시 나온 것이다. 접속하는 쪽을 하나씩 맞추지 않고, 이름 해석 자체를 없앴다.

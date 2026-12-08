# ADR: 테스트 컨테이너의 매핑 포트를 확인하고, 다른 프로세스가 답하면 새 포트로 다시 띄운다

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-08** (NSU-204 설계 세션, 김동엽). Linear priority가 없어 설계 후보 경쟁(architect)은 생략했다. `RedisFixture`를 이번 범위에 넣는 것은 지휘 세션이 정했다(2026-12-08).
- 이슈: NSU-204(GitHub #319). 진단 노트와 재현 스크립트 위치는 이슈의 Agent notes에 있다
- 확인한 버전: Testcontainers 2.0.5, Spring Boot 4.1.1, pgjdbc 42.7.13, Docker Desktop 4.97.0(Engine 29.9.2, macOS). 동작은 라이브러리 소스 jar와 로컬 Docker에서 확인했다

## Context

macOS에서 전체 `./gradlew test`를 돌리면 통합 테스트 클래스 하나가 가끔 컨텍스트 시작에서 실패한다. 테스트 코드는 실행되지 않는다.

1. Docker Desktop은 컨테이너의 호스트 포트 P를 모든 주소(`*:P`)로 연다.
2. 다른 프로세스(IDE, CLI 도구 등)가 이미 `127.0.0.1:P`에서 듣고 있어도 macOS는 두 바인드를 함께 허용한다.
3. `localhost:P`로 가는 연결은 더 구체적인 `127.0.0.1:P`의 프로세스가 받는다.
4. 그래서 첫 DB 연결이 `08P01`이나 `EOFException`으로 실패한다. Redis 컨테이너에서도 같은 일이 났다(NSU-204 댓글).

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

### 2. 확인 방법

| 서비스 | 보내는 것 | 정상 응답 |
|---|---|---|
| Postgres | SSLRequest 8바이트(길이 8, 코드 80877103) | 첫 바이트 `N` 또는 `S` |
| Redis | `PING\r\n` | `+PONG` |

- 주소는 `getHost()`와 매핑 포트다. pgjdbc·Lettuce와 같은 주소 해석(`localhost` → `127.0.0.1`)을 거친다.
- 연결 상한은 2초, 응답 상한은 5초다. 연결만 받고 답하지 않는 프로세스를 만나도 확인이 끝난다. 응답 상한을 넉넉히 둔 이유는 부하가 큰 전체 실행에서 정상 컨테이너를 버리지 않기 위해서다.
- 다른 응답, 연결 끊김, 연결 거부, 시간 초과는 모두 실패다.

### 3. 로그

실패를 감지하면 WARN 한 줄을 남긴다. 한국어로 쓰고 서비스 이름, 호스트, 포트 번호, "다른 프로세스가 이 포트에서 답했을 수 있다"를 담는다.

### 4. 적용 범위

| 대상 | 처리 |
|---|---|
| `TestcontainersConfiguration`의 Postgres·Redis | 생성 코드 두 곳만 바꾼다. 빈의 반환 타입과 `@ServiceConnection`은 그대로다. `FlywayOnApplicationPoolConfiguration`은 이 설정에 위임하므로 함께 적용된다 |
| `GenerationLocksIntegrationTest`, `LogStartupPrivacyTest`, `DatabaseTimeoutStartupTest`, `IdentityVerificationRollbackIntegrationTest` | 직접 만드는 컨테이너를 지원 클래스로 바꾼다 |
| `RedisFixture` | 같이 바꾼다. 열린 PR #370·#367이 같은 파일의 다른 곳을 고치므로 별도 커밋으로 둔다. 충돌하면 그 커밋만 빼고 후속으로 넘긴다 |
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
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 컨테이너마다 확인 연결 1번. 겹칠 때만 재시작 | 컨테이너 시작 횟수가 줄어 실행이 빨라진다 | 실패하면 전체 재실행(16~25분) |
| 메모리 | 지금과 같다 | 덜 쓴다 | 지금과 같다 |
| 확장성 | 테스트가 늘어도 그대로 동작한다 | 테스트가 늘수록 이득이 커진다 | 테스트와 세션이 늘수록 더 자주 실패한다 |
| 운영 부담 | 지원 클래스 하나를 유지한다 | 컨텍스트가 데이터를 공유해 정리 규칙이 필요하다 | 실패마다 사람이 원인을 판단한다 |
| 개발자 경험 | 거짓 실패가 사라진다 | 거짓 실패가 줄고 빨라진다 | 지금과 같다 |

B는 실행 시간을 줄이는 별도 작업으로는 의미가 있지만 A를 대신하지 못한다.

### 확인을 거는 곳 (Rejected Alternatives)

| 안 | 버린 이유 |
|---|---|
| `waitingFor(...)`로 대기 방식 교체 | `PostgreSQLContainer`의 로그 대기를 덮어쓴다. 되살리려면 라이브러리 내부 값을 복사해야 한다 |
| `start()`를 재정의해 직접 반복 | Testcontainers에 같은 재시도 기능(`withStartupAttempts`)이 있다 |
| 빈 메서드에서 `start()`한 뒤 확인 | 컨테이너 시작이 Spring의 수명 주기 밖으로 나간다. 직접 만드는 테스트에는 따로 써야 한다 |
| `TESTCONTAINERS_HOST_OVERRIDE`로 다른 주소 사용 | 가로채기를 감지하지 않고 확률만 낮춘다. 빌드·개발 환경 설정에 의존한다 |
| 로그인이나 컨테이너에 심은 값으로 "내 컨테이너"인지까지 확인 | 같은 종류의 서버가 그 포트를 듣는 경우만 더 막는다. 그런 listener는 관찰되지 않았고, 컨테이너마다 `exec`이나 로그인이 늘어난다 |

## Reused

- Testcontainers의 `withStartupAttempts`와 `waitUntilContainerStarted()` 재정의 지점
- JDK `Socket`, SLF4J
- 새 의존성은 없다

## 테스트 기준

1. Docker 없이 도는 확인 테스트: 가짜 서버가 HTTP 400을 보내거나, 바로 끊거나, 답하지 않으면 실패한다. `N`·`S`면 Postgres가, `+PONG`이면 Redis가 통과한다.
2. 재현 테스트(macOS, Docker): `127.0.0.1:P`에 가짜 listener를 먼저 띄우고, 첫 시도만 P에 고정 바인딩한다(`withCreateContainerCmdModifier`). Postgres와 Redis 각각 다음을 확인한다.
   - 컨테이너가 시작되고 매핑 포트가 P가 아니다.
   - 실제 요청(`SELECT 1`, `PING`)이 성공한다.
   - 가짜 listener가 연결을 받았고 로그에 P가 남았다. 이 확인이 없으면 다른 이유의 재시도로도 테스트가 통과한다.
3. Decision 5의 사용 검사 테스트.
4. 기존 통합 테스트는 단언을 바꾸지 않고 전체 `./gradlew test`를 통과한다.

## Consequences

- 평소에는 컨테이너마다 확인 연결 한 번이 늘어난다. 겹치면 컨테이너를 다시 띄우는 시간이 든다.
- 가로채기를 감지하면 Testcontainers의 ERROR 로그("Could not start container")와 컨테이너 로그도 함께 남는다.
- 재시도는 다른 시작 실패에도 적용된다. 진짜 고장은 3번 실패한 뒤에 보고된다(Postgres 로그 대기 상한이 60초라 최대 3분).
- 한계
  - 확인을 마친 뒤에 다른 프로세스가 `127.0.0.1:P`를 잡으면 막지 못한다.
  - 그 포트에서 다른 Postgres나 Redis가 듣고 있으면 구분하지 못한다.
  - nginx·LocalStack 컨테이너는 확인하지 않는다.
  - 재현 테스트는 macOS Docker Desktop의 동작에 기댄다. 다른 Docker 런타임에서는 첫 고정 바인딩이 거절될 수 있다.
- 되돌리기: 지원 클래스 호출을 원래 생성 코드로 바꾼다. 운영 코드, API, DB는 바뀌지 않는다.

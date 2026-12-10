# ADR: 추천 생성 동시 생성 잠금 — 사용자 Redis 잠금, 커밋 뒤 해제, 결과를 모르는 실패 (NSU-88)

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정). 2026-12-03 설계 리뷰 approve(69d998a9), 같은 날 사용자가 구현 시작을 승인했다(Consequences의 경계 3개 고지: 실제 생성 없는 `409` 최대 60초, 잠금 유실 시 한도 안 동시 `201`, `504` 뒤 AI 추론 겹침)
- 결정일: **2026-12-03** (김동엽, NSU-88 설계 세션 design-nsu-88). Linear priority가 Medium이라 설계 후보 경쟁(architect)은 생략했다. 열린 축은 "잠금의 Redis 연결·시간 상한과 결과를 모르는 실패의 처리" 하나이고, 바뀌는 코드가 한 곳이라 되돌리기 쉽다. 결정마다 아래 비교표로 정했다. 사용자 경험이 달라지는 결정(D2·D3·D5)은 서버 협의 014와 계약 02 §5.1이 정한 범위 안이라 지휘 세션에 묻지 않았다
- 요구사항: SSOT `AI-MATCH-050`, `SEC-118`(Rate Limiting)
- 관련
  - 이슈: [NSU-88](https://linear.app/nsu-capstone/issue/NSU-88)(GitHub #109). 선행: NSU-63 PR-A(#321). 함께 보는 이슈: NSU-122(검색창 즉시 추천), NSU-86(다시 보기), NSU-101(Redis 명령·연결 timeout), NSU-155(DB 문장·응답 대기 상한)
  - 계약: [02 추천 응답](../../api/02_recommendation_trust_and_new_artist.md) §5·§5.1·§5.2·§7, [03 행사](../../api/03_events.md) §8.1. 이 ADR로 바뀌는 문장은 #321 머지 뒤(2026-12-03) 02·03에 반영했다
  - 서버 협의(Linear P-NSU-3): [014 추천 생성 잠금·재생 동의 확인·행사 snapshot](https://linear.app/nsu-capstone/document/014-추천-생성-잠금재생-동의-확인행사-snapshot-f9e2dfcf426f)(Accepted 2026-10-15, 012 결정 8.2 대체) 결정 1·2
  - ADR: [recommendation_generation/00](./00_recommendation_generation.md)(#321, §2.4·§4·§7.1·§11), [user_request_limit/00](../user_request_limit/00_per_account_request_limits.md) Decision 6, [db_timeouts/00](../db_timeouts/00_statement_and_socket_timeout.md), [logging/00](../logging/00_structured_logs_and_request_id.md)·[01](../logging/01_server_error_exception_log.md), [operator_alert/00](../operator_alert/00_shared_operator_alert_port.md), [demo_environment/01](../demo_environment/01_demo_redis_without_persistence.md)
- 확인한 버전: Spring Boot 4.1.1, Spring Framework 7.0.9(`TransactionTemplate`·`AbstractPlatformTransactionManager`·`JpaTransactionManager` 소스 jar), Redis 8.10.2(테스트 이미지)

---

## Decision

**추천 생성은 사용자마다 Redis 잠금 하나를 잡고 돈다. 잠금은 `SET NX`, 만료 60초, 요청마다 다른 토큰이다. 행사 snapshot 검사 다음에 잡고, 결과 저장이 커밋된 뒤 응답 조립 전에 자기 토큰일 때만 푼다. 잠금을 걸 수 없으면 `503 RECOMMENDATION_UNAVAILABLE`이고, 저장 커밋의 결과를 모르면 풀지 않고 만료에 맡긴다.**

| # | 항목 | 결정 | 근거 |
|---|---|---|---|
| D1 | 잠그는 범위 | 호출자(`users.id`) 단위다. `snapshotForRecommendation`(`404`·`403`·`409 EVENT_*`) 다음, `quota.check` 앞에서 잡는다. 저장이 커밋되어 `save`가 돌아온 뒤, `views.assemble` 전에 푼다. 그 사이의 모든 실패(`429`, AI `503`·`504`, 매핑 `503`, 저장 단계 `429`·`503`, 커밋 뒤 `404`)에서도 푼다 | 02 §5.1·§5.2(확인 순서), 03 §8.1, ADR 00 §2.4 스케치, 014 결정 1 |
| D2 | 저장 커밋의 결과를 모를 때 | 저장 콜백이 정상으로 끝난 뒤 `TransactionTemplate.execute`가 예외를 던지면 커밋 결과를 모르는 것으로 본다. 잠금을 풀지 않고(`keepUntilExpiry`) `WARN`을 남긴 뒤 예외를 그대로 던진다. 응답은 #321 그대로 `500`이다. 콜백 안에서 난 실패는 롤백이 확정이므로 푼다 | Spring 7.0.9 커밋 경로(Rationale D2). 서버가 죽은 경우와 같은 복구 경로 |
| D3 | 잠금 명령(`SET NX`)이 실패할 때 | 시간 초과를 포함한 모든 Redis 오류(`DataAccessException`)는 `ERROR` 로그와 `503 RECOMMENDATION_UNAVAILABLE`이다. 던지기 전에 자기 토큰의 비교 후 삭제를 `EVAL`로 한 번 보낸다(`EVALSHA`가 아닌 이유는 Rationale D4). 그것도 실패하면 `WARN`을 남기고 만료에 맡긴다. 잠금은 Lua 스크립트 하나로 건다. `SET NX PX`가 실패해도 키의 값이 자기 토큰이면 잡은 것으로 본다(재연결 뒤 명령이 재전송되어 두 번 실행된 경우). 값이 다르면 `409 RECOMMENDATION_IN_PROGRESS`다 | 02 §5.1, 014 결정 1, Lettuce 재연결 뒤 재전송(at-least-once) |
| D4 | Redis 연결과 시간 상한 | 공유 `StringRedisTemplate`(NSU-101: 명령·연결 timeout 1초)을 쓴다. 전용 연결과 전체 기한은 두지 않는다(`shortcut:`). 잠금 단계의 응답 시간 상한은 공유 연결이 살아 있을 때만 보장하고, 연결을 새로 만들어야 하는 부분 장애는 경계로 둔다(Rationale D4) | 계정별 한도 `RECOMMENDATION`(`REJECT`)이 앞에서 Redis 장애를 거른다(user_request_limit/00 Decision 6) |
| D5 | 만료 시간 | `recommendation.generation-lock.ttl=60s`. 기준은 서버 협의 014 결정 1.3 그대로다(재시도 포함 전체 시간 + 결과 저장·조립 시간보다 길게). 응답 조립은 잠금을 푼 뒤에 하지만 기준에서 빼지 않는다. 기동할 때 `ttl`이 `recommendation.ai.total-timeout` + 30초 이상인지 검사하고, 어기면 서버가 뜨지 않는다. 30초는 저장과 조립의 여유다 | 014 결정 1.3, 02 §5.1, ADR 00 §7.1 |
| D6 | 서버 경보 | `ERROR` 로그 한 줄이다. 예외는 마지막 인자로 넘기고 사용자 ID는 남기지 않는다. Slack 운영자 알림은 뒤로 미룬다 | logging/01, ADR 00의 `AiMusicSearch` 선례 |
| D7 | 해제 실패 | `close()`는 Redis 오류를 던지지 않는다. `WARN`(예외 클래스 이름만)을 남기고 응답은 그대로 준다. 잠금은 만료 시간 뒤에 풀린다 | 커밋 뒤라 응답을 바꾸면 저장된 결과를 실패로 알린다 |
| D8 | 인터페이스 | `recommendation.result` 패키지 안의 `GenerationLocks.acquire(userId)`가 `GenerationLock`(`AutoCloseable`, `keepUntilExpiry()`)을 돌려준다. public 타입을 더하지 않는다 | ADR 00 §1 2번(public 타입 0개)·§2.4 |
| D9 | 키와 값 | 키는 `recommendation-lock:EVENT_GENERATION:<userId>`, 값은 요청마다 만드는 `UUID` 토큰이다. 만료는 잠금 스크립트 안의 같은 `SET` 명령에 건다. 해시 태그는 두지 않는다 | NSU-122 architect 합성(키에 범위), `BudgetLedger`·`RefreshJobState` 선례 |
| D10 | 테스트 | Testcontainers(PostgreSQL·Redis) 통합 테스트로 동작마다 하나씩 쓴다. #321의 동시 저장 테스트는 "잠금이 만료된 뒤 들어온 요청"(AI 호출 중 키 삭제)으로 바꾼다 | 위험도 HIGH, 아래 "테스트 기준" |

### 12-12 시연 범위

| 구분 | 항목 | 이유 |
|---|---|---|
| 12-12 필수 | D1~D10 전부 | 02 §5.1 계약 본체다. ADR 00 §11이 생성 API 공개 조건으로 정했다 |
| 뒤로 | 잠금 Redis 장애의 Slack 운영자 알림 | 중복 제거 장치가 필요하다. 계정별 한도의 Redis 장애 알림과 함께 정한다 |
| 뒤로 | 잠금 전용 Redis 연결과 전체 기한 | D4 `shortcut:`의 조건(장애가 잦아짐, 생성 요청이 늘어남)이 오면 바꾼다 |
| 뒤로 | NSU-122 즉시 추천에 같은 잠금 적용 | NSU-122가 정한다. 적용하면 그 이슈가 패키지 밖에 연다 |

### 범위 밖

- 같은 행사 1분 간격, 하루 5회, 저장 트랜잭션의 재확인은 #321(NSU-63 PR-A)이 DB로 구현했다(ADR 00 §1 11번).
- 다시 보기(NSU-86)와 재생 주소(NSU-87)는 잠금을 쓰지 않는다(02 §5.1).

---

## Context

### 잠금이 지키는 것

- 계약 02 §5.1과 서버 협의 014 결정 1은 사용자마다 동시에 한 건의 생성만 허용한다. 같은 사용자의 두 번째 요청은 행사가 달라도 AI를 부르지 않고 `409 RECOMMENDATION_IN_PROGRESS`다.
- 잠금은 AI 비용과 원본 수집을 막는 앞단 장치다. 생성 한 번이 AI 호출 최대 2번(재시도 1회)과 최대 100곡의 재생 주소 발급 자격을 만든다(02 §5.2).
- 하루 5회와 1분 간격은 잠금이 아니라 저장 트랜잭션의 재확인(advisory lock 뒤 다시 세기)이 지킨다(02 §5.2, #321). 잠금이 만료되거나 사라져도 한도는 넘지 않는다. 잠금이 놓친 경우의 비용은 AI 호출 1번이 더 생기는 것이다.
- 그래서 이 ADR은 "잠금이 언제나 맞다"를 목표로 하지 않는다. 보통 경로에서 같은 사용자의 AI 호출을 하나로 줄이고, 장애 때는 `503`이나 만료로 안전한 쪽에 선다.

### #321이 남긴 자리

- `Recommendations.createAndShow`(#321)의 흐름은 snapshot → `quota.check` → 후보 수집·Eligibility → 매핑 관문 → AI 곡 검색(전체 25초) → 저장 트랜잭션 → 응답 조립이다.
- 저장 트랜잭션은 `TransactionTemplate` 하나다. `SET LOCAL lock_timeout = '3s'`, advisory lock과 재확인, 삽입, 행사 삭제 확인 순이다. 삽입은 `JdbcClient`라 콜백 안에서 바로 실행된다. 그래서 콜백이 끝난 뒤 남는 DB 작업은 커밋뿐이다.
- ADR 00 §2.4는 잠금 자리를 snapshot 다음, `quota.check` 앞으로 두고 "저장 커밋 뒤에 잠금을 푼다"고 적었다. §7.1 마지막 줄은 만료 시간을 "전체 timeout + 저장 + 응답 조립보다 길게"로 적었다. 같은 §2.4 스케치는 응답 조립을 잠금 밖에 둔다. 이 ADR은 푸는 자리는 스케치를 따르고(D1), 만료 시간 기준은 014 결정 1.3과 §7.1을 그대로 따른다(D5). 조립 시간을 기준에 남겨도 여유가 늘 뿐 어긋나는 동작이 없다.

### Redis 환경

- 공유 연결: Spring Data Redis의 Lettuce 공유 연결 하나다. 명령 timeout 1초, 연결 timeout 1초다(NSU-101, `config/redis.properties`).
- 앞단 한도: 생성 API에는 계정별 요청 한도 `RECOMMENDATION`(`REJECT`)이 먼저 걸린다. 이 한도는 전용 연결과 전체 기한 1초를 쓴다. 첫 실패 뒤 10초 동안은 탐침 1건을 빼고 Redis를 부르지 않고 `503 RATE_LIMIT_UNAVAILABLE`을 준다(user_request_limit/00 Decision 6).
- 시연 Redis는 영속화가 꺼져 있다(demo_environment/01). 재시작하면 잠금 키가 모두 사라진다. `maxmemory 256mb`, `noeviction`이라 키를 내보내지 않고, 메모리가 차면 쓰기 명령이 OOM 오류다.
- Lettuce에서 timeout된 명령은 Redis가 실행했는지 알 수 없다. 연결이 끊긴 동안 보낸 명령은 재연결까지 버퍼에 쌓인다(`DisconnectedBehavior.DEFAULT`).
- DB 쪽 상한: 문장마다 `statement_timeout` 10초, 응답 대기 `socketTimeout` 30초다(db_timeouts/00). 연결 대기(Hikari `connectionTimeout`)는 이 ADR을 쓸 때 기본 30초였고, 뒤에 [db_timeouts/01](../db_timeouts/01_connection_wait_timeout.md)이 1초로 줄였다.

---

## Rationale

비교표의 관점은 정확성, 보안, 성능, 메모리, 확장성, 운영 부담, 사용자 경험, 구현량이다. 차이가 없는 관점도 행을 남긴다.

### D1 푸는 시점

잡는 자리는 계약이 정했다. 확인 순서가 권한 → 행사 상태 → 사용자 잠금 → 횟수다(02 §5.2, 03 §8.1). 취소했거나 시작한 행사로는 잠금을 잡지 않는다. 열린 것은 푸는 시점이다.

| 관점 | 가. 커밋 뒤, 조립 전 (채택) | 나. 조립까지 마친 뒤 |
|---|---|---|
| 정확성 | 다음 요청이 방금 저장된 결과를 센다(02 §5.1). 조립 실패(`500`)는 잠금과 무관하다 | 같다 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | 해제 명령 1번이 응답 시간에 더해진다 | 같다 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 조립이 길어져도 잠금을 쥐는 시간은 늘지 않는다 | 만료 시간에 조립 시간(Trust Profile 일괄 조회)을 넣어야 하고, 곡 수(최대 100)에 따라 늘어난다 |
| 운영 부담 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 조립하는 동안 같은 사용자의 다음 요청이 진행된다 | 조립이 끝날 때까지 `409`다 |
| 구현량 | ADR 00 §2.4 스케치 그대로 | 같다 |

### D2 저장 커밋의 결과를 모를 때

**가르는 방법.** Spring 7.0.9 `TransactionTemplate.execute`는 콜백이 예외를 던지면 롤백하고 그 예외를 다시 던진다. 콜백이 돌아오면 `commit`을 부른다. `AbstractPlatformTransactionManager.processCommit`은 커밋 중 예외가 나면 롤백을 시도하고 예외를 다시 던진다. 상태 값(`STATUS_ROLLED_BACK`·`STATUS_UNKNOWN`)은 Spring이 시도한 일이지 DB가 커밋했는지가 아니다. `COMMIT`의 응답을 잃으면(응답 대기 30초 초과, 연결 끊김) DB는 커밋했을 수 있다. 그래서 "콜백이 정상으로 끝난 뒤 `execute`가 예외"를 커밋 결과 모름의 표시로 쓴다.

- 콜백 안의 실패(재확인 `429`, `lock_timeout` `503`, 삽입 오류)는 롤백이 확정이므로 푼다.
- 커밋 앞의 rollback-only 표시(`UnexpectedRollbackException`)도 이 표시에 걸린다. 롤백이 확정인데 풀지 않는 쪽으로 분류된다. 지금 콜백 안에는 예외를 삼키는 트랜잭션 참여자가 없어 생기지 않는다.

| 관점 | 가. 풀지 않고 만료에 맡긴다 (채택) | 나. 언제나 푼다 | 다. DB를 다시 읽어 확인한 뒤 푼다 |
|---|---|---|---|
| 정확성 | 저장이 커밋됐을 수 있는 동안 다음 생성이 AI를 부르지 않는다. 한도는 어느 안이든 재확인이 지킨다 | 저장 여부와 관계없이 다음 요청이 바로 AI를 부를 수 있다. DB에서 커밋이 아직 진행 중이면 두 생성이 겹친다 | 결과를 모르는 상황은 대개 DB 연결 장애라 확인 쿼리도 실패하기 쉽다. 실패하면 가나 나로 돌아간다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 추가 호출 없음 | 해제 명령 1번 | 확인 쿼리 1번. 장애 중이면 연결 대기(당시 30초, 지금 1초: db_timeouts/01)와 응답 대기 30초까지 늘어난다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 장애 중 연결 풀을 더 쓴다 |
| 운영 부담 | 서버가 죽은 경우와 같은 복구 경로(만료)라 새 경로가 없다. `WARN`으로 알아챈다 | 차이 없음 | 확인 실패의 처리 경로가 하나 더 생긴다 |
| 사용자 경험 | 이 요청은 `500`이다. 같은 사용자는 남은 만료 시간(최대 약 60초) 동안 `409`를 받을 수 있다. DB 장애가 이어지면 다음 요청은 어차피 snapshot 읽기에서 실패한다 | 바로 다시 시도할 수 있다 | 확인이 성공하면 가장 정확하지만 응답이 늦다 |
| 구현량 | 플래그 1개와 `catch` 1개 | 가장 적다 | 쿼리와 분기가 늘어난다 |

가를 고른 이유: 드문 커밋 장애에서 최대 1분의 `409`를 받는 대신, 결과를 모르는 동안 AI를 다시 부르지 않는다. 서버가 죽었을 때와 같은 경로라 새로 검증할 것이 없다.

### D3 잠금 명령(`SET NX`)이 실패할 때

| 관점 | 가. `503` + 자기 토큰 비교 후 삭제 1번 (채택) | 나. `503`만, 만료에 맡긴다 | 다. `GET`으로 확인해 자기 토큰이면 생성을 계속한다 |
|---|---|---|---|
| 정확성 | `SET`이 늦게 실행됐어도 같은 연결에서 뒤에 보낸 삭제가 그 뒤에 실행된다. 공유 연결은 연결 하나로 보낸 순서대로 전달하기 때문이다. 삭제도 실패하면 만료까지 남는다 | timeout 뒤 `SET`이 실행됐으면 아무도 생성하지 않는데 키가 만료까지 남는다 | 장애 중인 Redis를 믿고 진행한다. 계약(02 §5.1)이 Redis 장애 때 생성하지 않는다고 정해 계약 밖이다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 공유 연결이 살아 있으면 실패 경로 최대 약 3초(획득 스크립트는 `EVALSHA`가 `NOSCRIPT`면 `EVAL`을 한 번 더 보내고, 정리는 `EVAL` 한 번이라 명령 3번 × 1초). 획득 스크립트가 캐시에 있으면 약 2초. 연결을 새로 만들어야 하면 D4 경계 | 최대 1초 | 최대 2초에 생성 시간이 더해진다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 남은 키를 `WARN`으로 알 수 있다 | 남은 키를 알 수 없다 | 장애 중 생성이 이어져 원인을 가리기 어렵다 |
| 사용자 경험 | Redis가 돌아오면 바로 다시 만들 수 있다 | Redis가 돌아와도 만료 시간까지 `409`일 수 있다 | 장애 중에도 생성될 수 있다 |
| 구현량 | 스크립트 호출 1번 | 가장 적다 | 분기가 늘어난다 |

- 잠금은 `SET NX PX`와 값 확인을 한 Lua 스크립트로 건다. Lettuce는 응답을 받지 못한 채 연결이 끊긴 명령을 재연결 뒤 다시 보낼 수 있다(at-least-once). 첫 `SET`이 적용된 뒤 재전송된 `SET NX`는 자기 토큰 때문에 실패하므로, 값이 자기 토큰이면 잡은 것으로 본다. - 재전송에 대한 보장은 하나로 정한다: **잠금을 쥔 요청은 언제나 하나 이하다.** 획득 스크립트는 키가 없을 때와 키가 자기 토큰일 때만 1이고, 해제 스크립트는 자기 토큰일 때만 지운다. 그래서 어떤 순서로 몇 번 실행돼도 두 요청이 동시에 잠금을 쥐지 않는다.
- 응답을 받지 못한 요청이 받는 결과는 마지막으로 실행된 명령의 결과다. 처음 실행에서 거절(0)됐어도, 앞 요청이 잠금을 푼 뒤 재전송이 실행되면 1을 받고 진행한다. 이것은 그 요청이 조금 늦게 도착한 것과 같은 순서이고, 앞 생성과 겹치지 않는다. 횟수는 저장 재확인이 지킨다. 그래서 처음 거절 결과를 토큰마다 보존하지 않는다(보존하면 Redis 상태와 만료가 하나 더 생기고, 지키는 것이 늘지 않는다).
- 이 경계는 2회차 설계 리뷰에서 같은 종류(재전송)의 지적이 다시 나와 정했다. 재전송 경로를 하나씩 막지 않고 위 보장 하나와 L10·L11로 확인한다.
- 오류의 종류는 가르지 않는다. 연결 실패(`RedisConnectionFailureException`), 응답 시간 초과(`QueryTimeoutException`), 메모리 초과 같은 Redis 오류(`RedisSystemException`)가 모두 `DataAccessException`이고, 어느 쪽이든 잠금을 확인할 수 없다.

### D4 Redis 연결과 시간 상한

| 관점 | 가. 공유 연결 (채택, `shortcut:`) | 나. 전용 연결 + 전체 기한(`DedicatedRedis` 방식) |
|---|---|---|
| 정확성 | 차이 없음(실패는 모두 `503`) | 차이 없음 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | 연결이 있으면 명령마다 최대 1초다. 공유 연결이 없으면 요청들이 연결 생성 잠금 줄에 서서 차례로 연결 timeout(1초)을 기다린다(user_request_limit/00 Decision 6의 SDR `SharedConnection` 분석). Redis 전체 장애는 계정별 한도가 첫 실패 뒤 막는다. 그러나 새 TCP 연결만 실패하고 기존 연결은 정상인 부분 장애(예: `maxclients` 도달)에서는 한도의 전용 연결이 정상이라 요청이 계속 들어오고, 대기가 앞선 요청 수 × 1초까지 쌓여 요청 스레드를 잡는다 | 요청마다 전체 기한 안이다. 연결 생성도 묶인다 |
| 메모리 | 차이 없음 | 연결 1개, 실행기, 세마포어 |
| 확장성 | 부분 장애에서 대기가 요청 수만큼 늘고, 상한은 요청 스레드 수다 | 요청 수와 관계없이 묶인다 |
| 운영 부담 | 새 설정 없음 | 설정 4개(연결·명령 timeout, 전체 기한, 동시 호출 상한)와 탐침 상태 |
| 사용자 경험 | 전체 장애 시작 순간 몇 요청이 1~2초 늦게 `503`을 받는다. 부분 장애에서는 더 늦을 수 있다 | 기한 안에 `503`을 받는다 |
| 구현량 | 가장 적다 | `DedicatedRedis`를 재사용해도 상태와 테스트가 늘어난다 |

- 경계: 잠금 단계의 응답 시간 상한(약 3초, 획득 스크립트 캐시 미스 포함. 캐시가 있으면 약 2초)은 공유 연결이 살아 있을 때만 보장한다. 획득과 정상 해제는 Spring Data Redis의 기본 스크립트 실행기를 쓴다. 결과를 모를 때의 정리는 `EVAL`로 직접 보낸다. 정리가 `EVALSHA`면 캐시 미스의 `NOSCRIPT`가 올 때 클라이언트는 이미 시간 초과로 포기해 `EVAL` 대체를 보내지 않는다. 그러면 정리가 실행되지 않아 "뒤에 보낸 삭제가 획득 뒤에 실행된다"(D3)가 깨진다(구현 세션 backend-verify, 2026-12-03). 캐시 미스 왕복은 Redis 재시작이나 `SCRIPT FLUSH` 뒤 첫 호출에만 생긴다. 공유 연결을 새로 만들어야 하는 동안의 대기는 이 ADR이 묶지 않는다. 같은 공유 연결을 쓰는 다른 기능(`RefreshJobState` 등, NSU-101)도 같은 노출이라, 잠금만 전용 연결로 바꿔도 부분 장애의 스레드 점유는 남는다. 연결 생성 대기의 전체 기한은 공유 연결 정책(NSU-101)에서 함께 정한다.
- `shortcut:` 주석: "공유 연결(명령 1초)을 쓴다. 공유 연결을 새로 만드는 동안의 대기는 묶지 않는다. 부분 연결 장애를 관측하거나 생성 요청이 늘면 전용 연결 + 전체 기한으로 바꾼다."

### D5 만료 시간

잠금을 잡은 뒤의 작업과 시간은 다음과 같다.

| 작업 | 시간 |
|---|---|
| `quota.check`, 후보 수집·Eligibility, 매핑 관문 | DB 문장 몇 개. 보통 수십~수백 ms |
| AI 곡 검색(재시도, `Retry-After` 대기, 곡 상태 재확인 포함) | 전체 25초 이하(`recommendation.ai.total-timeout`) |
| 저장 트랜잭션 | 저장 잠금 대기 3초 이하와 문장 몇 개, 커밋 |

- 30초 여유는 저장 잠금 대기 3초와 느린 문장 몇 개, 응답 조립(Trust Profile 일괄 조회)을 덮는다. 조립은 잠금을 푼 뒤에 하지만 014 결정 1.3의 기준대로 여유에 넣는다. 30초는 코드 상수다.
- 덮지 못하는 최악 경로가 있다. 문장마다 10초씩 여러 번, 응답 대기 30초다. 이때 잠금이 저장 전에 만료되어 다음 요청이 들어올 수 있다. 한도는 저장 재확인이 지키고, 해제는 토큰을 비교해 남의 잠금을 지우지 않는다. 비용은 AI 호출 1번이 더 생길 수 있는 것이다.
- 연결 대기는 이 ADR을 쓸 때 30초라 위 최악 경로에 들었다. 뒤에 [db_timeouts/01](../db_timeouts/01_connection_wait_timeout.md)이 1초로 줄여 이 여유 안에 든다(횟수 확인부터 응답 조립까지 연결 6번 × 1초 + 저장 잠금 대기 3초 = 9초).

| 관점 | 가. 60초 (채택) | 나. 5분 | 다. 30초(AI 전체 + 5초) |
|---|---|---|---|
| 정확성 | 보통 경로와 저장 잠금 대기를 덮는다. 최악 경로는 재확인이 지킨다 | 최악 경로 일부를 더 덮는다 | 느린 저장(대기 3초와 느린 문장)에서 저장 전에 만료될 수 있다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음(사용자당 키 1개, 만료됨) | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | AI 전체 시간 한도를 늘리면 기동 검사가 알려 준다 | 같다 | 같다 |
| 사용자 경험 | 서버가 죽거나 커밋 결과를 모를 때 최대 60초 `409` | 최대 5분 `409` | 최대 30초 `409` |
| 구현량 | 차이 없음 | 차이 없음 | 차이 없음 |

### D6 서버 경보

계약의 "서버 경보"는 `ERROR` 로그다. ADR 00의 `AiMusicSearch`(AI 최대 후보 초과 거부)와 logging/01의 선례가 같다.

| 관점 | 가. `ERROR` 로그 (채택) | 나. Slack 운영자 알림(operator_alert/00 포트) |
|---|---|---|
| 정확성 | 차이 없음 | 차이 없음 |
| 보안 | 사용자 ID를 남기지 않는다 | 같다. 외부로 나가는 본문을 한 번 더 검토해야 한다 |
| 성능 | 차이 없음 | 알림 발송이 더해진다 |
| 메모리 | 차이 없음 | 중복 제거 상태 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 로그를 봐야 안다. 계정별 한도의 장애 `WARN`과 같은 때에 남는다 | 바로 안다. 다만 operator_alert/00이 중복 제거를 호출자 몫으로 두어 장애 동안 요청마다 알림이 가지 않게 하는 장치가 필요하다 |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | 한 줄 | 중복 제거와 테스트 |

- `ERROR` 수는 많지 않다. 장애가 시작되면 계정별 한도가 생성 요청을 먼저 `503`으로 막기 때문이다.

### D7 해제 실패

| 관점 | 가. `WARN`, 응답 유지 (채택) | 나. 예외를 던져 `500` |
|---|---|---|
| 정확성 | 커밋된 결과를 `201`로 돌려준다. 키는 만료로 풀린다 | 저장된 결과에 `500`을 준다. 사용자는 실패로 알고 다시 요청해 횟수를 더 쓴다 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 남은 키를 `WARN`으로 안다 | `ERROR`가 늘어난다 |
| 사용자 경험 | 결과를 받는다. 다음 요청은 만료 시간까지 `409`일 수 있다 | 결과를 못 받는다 |
| 구현량 | `catch` 1개 | 같다 |

- 실패한 생성의 `close()`도 던지지 않는다. 원래 예외(`429`·`503` 등)가 응답이 되어야 하기 때문이다.

### D8 인터페이스

| 관점 | 가. 핸들(`try (GenerationLock lock = locks.acquire(userId))`) (채택) | 나. 콜백(`locks.whileHolding(userId, () -> ...)`) | 다. 토큰(`acquire`가 토큰을 돌려주고 `release(userId, token)`) |
|---|---|---|---|
| 정확성 | try-with-resources가 모든 경로에서 `close()`를 부른다. "풀지 않음"은 핸들에 표시한다 | 모든 경로에서 풀린다. 다만 "풀지 않음"을 알리려면 콜백에 잠금을 다시 넘겨야 한다 | 호출자가 `finally`를 써야 한다. 빠뜨리면 만료까지 남는다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 요청마다 작은 객체 1개 | 람다 1개 | 차이 없음 |
| 확장성 | NSU-122가 열 때 그대로 올릴 수 있다 | 같다 | 같다 |
| 운영 부담 | 차이 없음 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | ADR 00 §2.4 스케치 그대로 | `createAndShow`를 람다로 감싸고 결과를 밖으로 꺼내야 한다 | 타입은 가장 적지만 호출자 코드가 길다 |

### D9 키

| 관점 | 가. `recommendation-lock:EVENT_GENERATION:<userId>` (채택) | 나. `recommendation-lock:<userId>` |
|---|---|---|
| 정확성 | 차이 없음 | 차이 없음 |
| 보안 | 키에 사용자 UUID만 들어간다. 차이 없음 | 같다 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 키당 17바이트가 더 든다. 사용자당 키 1개이고 만료되므로 차이 없음 | 차이 없음 |
| 확장성 | NSU-122 즉시 추천이 다른 범위로 같은 장치를 쓸 수 있다. 키 이름을 바꾸지 않아도 된다 | 범위를 더할 때 키 이름이 바뀌어, 배포 중 옛 서버와 새 서버가 다른 키를 본다 |
| 운영 부담 | `SCAN recommendation-lock:*`로 모두 볼 수 있다 | 같다 |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | 차이 없음(상수 하나) | 차이 없음 |

- 값은 `UUID.randomUUID()` 문자열이다. 만료는 잠금 스크립트 안의 `SET key token NX PX ttl`로 같은 명령에 건다. 따로 `EXPIRE`를 보내지 않으므로 만료 없는 키가 생기지 않는다.
- 명령은 키 하나만 다룬다. 해제 스크립트도 키를 `KEYS[1]`로 넘긴다. Redis Cluster로 바꿔도 해시 태그가 필요 없다.
- 시연 Redis를 재시작하면 잠금이 사라진다. 진행 중이던 생성과 새 요청이 겹칠 수 있고, 한도는 재확인이 지킨다.
- `noeviction`이라 잠금이 메모리 압박으로 사라지지 않는다. 메모리가 차면 `SET`이 OOM 오류이고 D3 경로(`503`)다.

### D10 #321 동시 저장 테스트를 바꾸는 방법

#321의 `letsOnlyOneOfTwoRequestsRankingTogetherTakeTheLastTurnOfTheDay`는 같은 사용자의 두 요청이 함께 AI를 부르는 상황이다. 잠금이 들어가면 두 번째가 `409`가 되므로 "잠금이 만료된 뒤 들어온 요청"으로 바꾼다.

| 관점 | 가. AI 호출 중 잠금 키를 지운다 (채택) | 나. 테스트에서 만료 시간을 짧게 둔다 |
|---|---|---|
| 정확성 | 만료와 Redis 재시작을 같은 상태(키 없음)로 재현한다. 시점을 테스트가 정한다 | 실제 만료를 쓴다. 다만 기동 검사 때문에 AI 전체 시간 한도도 줄여야 해 다른 동작이 바뀐다 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | 기다리지 않는다 | 만료 시간만큼 기다린다 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 시간에 기대지 않아 흔들리지 않는다 | 시간에 기대 흔들릴 수 있다 |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | 가짜 AI 응답 안에서 키 삭제 1줄 | 테스트 설정(Spring 컨텍스트) 하나가 더 생긴다 |

---

## 설계 상세

### 바뀌는 파일

| 파일 | 변경 | 비고 |
|---|---|---|
| `recommendation/result/GenerationLocks.java` | 새 파일. 잠금 획득, 기동 검사 | lombok 목록에 더한다 |
| `recommendation/result/GenerationLock.java` | 새 파일. 해제, 풀지 않음 표시 | lombok 목록에 더한다 |
| `recommendation/result/GenerationLockProperties.java` | 새 파일. `recommendation.generation-lock.ttl` | `GenerationQuotaProperties` 선례. lombok 목록에 더한다 |
| `resources/config/recommendation-lock.properties` | 새 파일. `recommendation.generation-lock.ttl=60s` | |
| `recommendation/result/RecommendationAiConfig.java` | `@PropertySource`와 `@EnableConfigurationProperties`에 잠금 설정을 더한다 | #321 파일 |
| `recommendation/result/Recommendations.java` | 잠금 자리(D1), 커밋 결과 모름(D2) | #321 파일 |
| `recommendation/result/RecommendationController.java` | `409` `@ApiResponse`에 `RECOMMENDATION_IN_PROGRESS`를 더한다 | #321 파일 |
| `global/exception/ErrorCode.java` | `RECOMMENDATION_IN_PROGRESS(409)`을 더한다 | **다른 사람이 만든 파일(강석윤 님)**. PR 특이사항 |
| `test/.../global/config/OpenApiDocsIntegrationTest.java` | 생성 API의 `409`에 `RECOMMENDATION_IN_PROGRESS` | 공유 파일. 고치기 전에 지휘 세션에 알린다 |
| `test/resources/lombok-style-files.txt` | 새 운영 파일 3개 | 공유 파일 |
| `test/.../recommendation/result/RecommendationApiIntegrationTest.java` | 동작 테스트, #321 테스트 수정 | #321 파일 |
| `test/.../recommendation/result/GenerationLocksIntegrationTest.java` | 새 파일. 실제 Redis로 잠금만 시험한다 | |
| `test/.../event/EventIntegrationTestBase.java` | `@BeforeEach`에서 `recommendation-lock:*` 키도 지운다 | 김동엽 파일 |
| `docs/api/02_…`·`03_events.md` | 계약 초안을 반영하고 초안 파일을 지웠다 | 2026-12-03 반영 |

### 타입 스케치

```java
/** 추천 생성의 사용자 잠금(02 §5.1, ADR recommendation_generation/02). recommendation-lock:* 키를 읽고 쓰는 유일한 곳. */
@Slf4j
@Component
class GenerationLocks {

    /** 잠금을 잡은 뒤 AI 호출 앞뒤의 DB 작업과 저장(잠금 대기 3초 포함)에 쓰는 여유. */
    static final Duration MARGIN_OVER_AI = Duration.ofSeconds(30);
    private static final String KEY_PREFIX = "recommendation-lock:EVENT_GENERATION:";

    private final StringRedisTemplate redis;
    /** SET NX PX가 실패해도 값이 자기 토큰이면 1(재전송된 명령). 두 번 실행해도 결과가 같다. */
    private static final DefaultRedisScript<Long> ACQUIRE = new DefaultRedisScript<>(
            "if redis.call('SET', KEYS[1], ARGV[1], 'NX', 'PX', ARGV[2]) then return 1 end\n"
                    + "if redis.call('GET', KEYS[1]) == ARGV[1] then return 1 end\nreturn 0",
            Long.class);

    private final Duration ttl;

    // 로직이 있는 생성자라 손으로 쓴다. ttl < ai.totalTimeout() + MARGIN_OVER_AI 이면
    // IllegalArgumentException(메시지에는 속성 이름만)
    GenerationLocks(StringRedisTemplate redis, GenerationLockProperties lock, AiSearchProperties ai) { ... }

    /**
     * 잠금을 잡는다(ACQUIRE 스크립트). 키가 다른 토큰으로 있으면 409 RECOMMENDATION_IN_PROGRESS, Redis 오류면 ERROR 로그와
     * 503 RECOMMENDATION_UNAVAILABLE(던지기 전에 자기 토큰의 비교 후 삭제를 한 번 보낸다).
     */
    GenerationLock acquire(UUID userId) { ... }
}

/** 잡은 잠금 하나. 요청 스레드 하나만 쓴다. */
@Slf4j
final class GenerationLock implements AutoCloseable {

    /** 자기 값일 때만 지운다(RefreshJobState와 같은 스크립트). */
    private static final DefaultRedisScript<Long> RELEASE = ...;

    /** 저장 커밋의 결과를 모를 때 부른다. 그 뒤 close()는 지우지 않고 만료에 맡긴다. */
    void keepUntilExpiry() { ... }

    /** 자기 토큰일 때만 지운다. 두 번 불러도 명령은 한 번만 보낸다. Redis 오류는 WARN(예외 클래스 이름만)으로 남기고 던지지 않는다. */
    @Override
    public void close() { ... }
}
```

`Recommendations`의 변경(#321 코드 위, 줄인 스케치):

```java
private RecommendationView createAndShow(UUID eventId, UUID callerId) {
    EventSnapshot snapshot = eventInputs.snapshotForRecommendation(eventId, callerId); // 404·403·409 EVENT_*
    StoredResult saved;
    try (GenerationLock lock = locks.acquire(callerId)) {                           // 409 IN_PROGRESS, 503
        quota.check(callerId, eventId);
        // ... 후보 수집, 검색 문구, AI 순위(그대로)
        saved = save(draft, lock).orElseThrow(() -> new BusinessException(ErrorCode.EVENT_NOT_FOUND));
    }                                                                               // 커밋 뒤에 푼다(D1)
    return views.assemble(saved, callerId);
}

private Optional<StoredResult> saveInTransaction(ResultDraft draft, GenerationLock lock) {
    AtomicBoolean callbackReturned = new AtomicBoolean();
    try {
        return new TransactionTemplate(transactions).execute(status -> {
            // ... 잠금 대기 상한, 재확인, 삽입, 행사 삭제 확인(그대로)
            callbackReturned.set(true);
            return outcome;
        });
    } catch (RuntimeException failure) {
        if (callbackReturned.get()) {                                               // 커밋 결과를 모른다(D2)
            lock.keepUntilExpiry();
            log.warn("추천 결과 저장의 커밋 결과를 알 수 없어 생성 잠금을 만료 시간까지 둔다");
        }
        throw failure;
    }
}
```

로그 문구:

| 때 | 수준 | 문구 |
|---|---|---|
| 잠금 명령 실패(D3, D6) | `ERROR` | `추천 생성 잠금을 Redis에 걸지 못해 생성을 거절했다` (예외를 마지막 인자로) |
| 잠금 명령 실패 뒤 삭제도 실패(D3) | `WARN` | `결과를 모르는 추천 생성 잠금을 지우지 못했다. 만료 시간 뒤에 풀린다. 예외: {}` (클래스 이름) |
| 해제 실패(D7) | `WARN` | `추천 생성 잠금을 풀지 못했다. 만료 시간 뒤에 풀린다. 예외: {}` (클래스 이름) |
| 커밋 결과 모름(D2) | `WARN` | `추천 결과 저장의 커밋 결과를 알 수 없어 생성 잠금을 만료 시간까지 둔다` |

- 모든 줄에 `generate`가 넣은 MDC `eventId`가 붙는다. 사용자 ID와 토큰은 남기지 않는다.

### 테스트 기준

API 통합 테스트(`RecommendationApiIntegrationTest`, Testcontainers PostgreSQL·Redis, 가짜 AI 서버):

| # | 동작 | 확인 |
|---|---|---|
| A1 | 하루 4회 성공한 사용자가 두 행사로 동시에 요청한다(첫 요청이 AI 응답을 기다리는 동안 두 번째) | 두 번째는 `409 RECOMMENDATION_IN_PROGRESS`, AI 요청 1건, 저장 결과 5건, 첫 요청 `201` |
| A2 | #321의 실패 테스트(AI `503`·`504`, `429`, 매핑 `503`, 저장 단계 `429`·`503`, 생성 중 삭제 `404`, 조립 실패 `500`) | 각 응답 뒤 잠금 키가 없다 |
| A3 | 성공한 생성 | 저장 트랜잭션의 커밋 시점에 키가 있고(`TransactionExecutionListener.afterCommit`에서 기록), 응답을 받은 뒤 키가 없다 |
| A4 | 커밋 단계 실패(테스트 listener의 `beforeCommit`이 예외) | 응답 `500`, 키가 남고 `PTTL` > 0, 같은 사용자의 다음 요청은 `409` |
| A5 | 다른 토큰의 잠금 키를 미리 넣고, 취소한 행사·시작한 행사·남의 PUBLIC 행사·없는 행사로 요청 | 각각 `409 EVENT_CANCELLED`·`409 EVENT_ALREADY_STARTED`·`403`·`404`. 미리 넣은 키의 값이 그대로다 |
| A6 | 잠금 `409`와 `503` | 저장 결과 수가 그대로다 |
| A7 | `GenerationLocks.acquire`가 `503`을 던진다(`@MockitoSpyBean`) | `503 RECOMMENDATION_UNAVAILABLE`, AI 요청 0건, 저장 0건 |
| A8 | #321 테스트 수정: 하루 4회 결과가 있고, 첫 요청이 AI 응답을 기다리는 동안 잠금 키를 지운 뒤 두 번째 요청을 보낸다 | 두 요청 모두 AI를 부르고 응답은 `201`과 `429` 하나씩, 저장 결과 5건 |
| A9 | A8과 같은 순서에서 하루 3회 결과가 있고, 두 요청이 서로 다른 행사다 | 두 요청 모두 `201`, 저장 결과 5건(각각 횟수에 든다). 다음 요청은 `429` |
| A10 | 첫 요청의 AI가 읽기 시간 한도를 넘겨 멈춘다(`FakeAiServer.stall()`) | 첫 요청 `504`, 응답 뒤 키가 없다. 같은 사용자의 바로 다음 요청은 `409`가 아니라 AI를 부른다(D1 경계: AI 쪽 추론이 겹칠 수 있음) |

잠금 통합 테스트(`GenerationLocksIntegrationTest`, 실제 Redis):

| # | 동작 | 확인 |
|---|---|---|
| L1 | 잠금을 잡는다 | 키의 값이 토큰이고 0 < `PTTL` ≤ `ttl` |
| L2 | 같은 사용자가 다시 잡는다 / 다른 사용자가 잡는다 | `409 RECOMMENDATION_IN_PROGRESS` / 잡힌다 |
| L3 | 키를 다른 값으로 바꿔 둔 뒤(만료 뒤 다른 요청이 잡은 상황) `close()` | 그 값이 남는다 |
| L4 | `keepUntilExpiry()` 뒤 `close()` | 키가 남고 `PTTL` > 0 |
| L5 | Redis가 쓰기에 응답하지 않는다(`CLIENT PAUSE <ms> WRITE`, 1초 timeout보다 길게). `SCRIPT FLUSH` 뒤(캐시 미스)와 캐시가 있을 때 둘 다 | `acquire`가 5초 안에 `503`, `ERROR` 1줄(사용자 ID·토큰 없음). 멈춤이 풀린 뒤 키가 없다 |
| L6 | 접속할 수 없다(아무도 듣지 않는 포트) | `acquire`가 5초 안에 `503` |
| L7 | Redis가 멈춘 동안 `close()` | 던지지 않고 `WARN` 1줄(사용자 ID·토큰 없음) |
| L8 | 기동 검사: `ttl`이 없다 / AI 전체 + 30초보다 1ms 짧다 / 같다 | 앞의 둘은 생성자가 `IllegalArgumentException`이고 메시지에 속성 이름만 있다 / 통과 |
| L9 | `close()`를 두 번 부른다 | 두 번째는 Redis에 명령을 보내지 않는다 |
| L10 | 같은 토큰으로 잠금 스크립트를 두 번 실행한다(재전송) / 다른 토큰으로 실행한다 | 둘 다 1이고 `PTTL`은 첫 실행의 만료를 따른다 / 0 |
| L11 | A가 잡음 → B의 스크립트 0 → A가 해제 → B가 같은 토큰으로 다시 실행(거절 뒤 재전송) | B가 1이고 키의 값은 B 토큰 하나다. 어느 단계에서도 두 토큰이 함께 잠금을 쥐지 않는다 |

- 시간 단정에는 여유를 둔다(최악 3초 경로를 5초로 본다).
- L5는 `CLIENT PAUSE`와 키 확인을 앱의 공유 연결이 아닌 별도 연결로 보낸다. 같은 연결이면 멈춘 `SET` 뒤에 줄을 서기 때문이다.
- 잠금 키 정리: `EventIntegrationTestBase`가 `user-request-limit:*`처럼 `recommendation-lock:*`도 `@BeforeEach`에서 지운다.
- "Redis 장애에도 다시 보기 정상"은 다시 보기(NSU-86)가 생긴 뒤 그 이슈의 테스트가 확인한다.

### API 계약 검토 (api-and-interface-design, 2026-12-03)

| # | 본 것 | 결과 |
|---|---|---|
| 1 | 클라이언트가 볼 수 없는 서버 설정이 계약에 새는가(Hyrum's Law) | 고침. 기동 검사(AI 전체 + 30초)를 계약 초안에서 빼고 이 ADR(D5, L8)에만 둔다. 계약에는 만료 시간의 지금 값(60초)과 길게 두는 기준만 남긴다 |
| 2 | 결과가 세 가지(성공, 실패, 모름)인 호출을 계약이 드러내는가 | 고침. 커밋 결과를 모르는 `500`은 결과가 저장됐을 수 있고, 저장됐으면 횟수에 든다고 02 §5·§5.1 초안에 적었다 |
| 3 | 잘못 쓰기 어려운 인터페이스인가 | 고침. `close()`를 두 번 불러도 명령은 한 번만 보낸다. 잠금은 `AutoCloseable`이라 try-with-resources로만 쓰게 된다 |
| 4 | 오류 형식과 코드 | 확인만 했다. `{code, message}` 그대로이고 새 `code`가 없다. 잠금 `503`이 AI 장애와 같은 `RECOMMENDATION_UNAVAILABLE`인 것은 014가 정했고, 클라이언트의 처리(잠시 뒤 다시 시도)가 같다 |
| 5 | 진행 중인 중복 요청의 응답 | 확인만 했다. 계약이 정한 거절(`409`)이다. 기다리기나 `202`는 쓰지 않는다. `Retry-After`는 00 공통 규칙대로 `429`에만 붙인다 |
| 6 | 하위 호환 | 확인만 했다. 응답 형식과 코드가 그대로라 breaking change가 아니다. OpenAPI의 `409` 목록에 이미 계약에 있던 코드를 더할 뿐이다 |

### 설계 리뷰 반영 (grill 20261203T021554Z-291eab79, 1회차)

| # | 지적 | 처리 |
|---|---|---|
| 1 | 재전송된 `SET NX`가 자기 잠금을 남의 잠금으로 본다 | 장치를 일반화했다. 잠금을 Lua 스크립트(`SET NX PX` + 자기 토큰 확인) 하나로 걸어, 명령이 몇 번 실행돼도 결과가 같다(D3, L10). 해제 스크립트도 같은 성질이다 |
| 2 | 잠금이 사라지면 같은 사용자의 두 생성이 모두 저장된다 | 경계로 적었다. 한도는 저장 재확인이 지키고, 한도 안의 두 요청은 각각 횟수에 든다. 잠금은 "한 번에 하나만 저장"을 보장하지 않는다(Consequences, A9, 계약 초안 §3.3) |
| 3 | 만료 시간 기준에서 응답 조립을 빼 014 결정 1.3과 어긋난다 | 고쳤다. 014 기준을 그대로 따르고, 30초 여유가 저장과 조립을 덮는다(D5). 계약 426행 문장은 바꾸지 않고 값만 더한다 |
| 4 | 부분 연결 장애에서 공유 연결 생성 대기가 쌓인다 | 경계로 적었다. 응답 시간 상한은 공유 연결이 살아 있을 때만 보장하고, 연결 생성 대기의 기한은 공유 연결 정책(NSU-101)으로 넘긴다(D4) |

### 설계 리뷰 반영 (같은 cycle, full 재리뷰)

| # | 지적 | 처리 |
|---|---|---|
| 1 | 거절된 획득이 재전송되면 앞 요청이 푼 뒤 승인될 수 있다 | 1회차와 같은 종류(재전송)라 경로를 더 막지 않고 경계로 정했다. 보장은 "잠금을 쥔 요청은 하나 이하"이고, 거절 뒤 재전송의 승인은 늦게 도착한 요청과 같다(Rationale D3, L11) |
| 2 | AI 읽기 시간 초과(`504`) 뒤 잠금을 풀면 AI 쪽 추론이 겹칠 수 있다 | 경계로 적었다. 잠금이 막는 범위는 Spring의 생성 요청이고, 비용은 추론 1번이다(Consequences, A10) |
| 3 | `EVALSHA`의 `NOSCRIPT` 뒤 `EVAL`로 실패 경로가 2초를 넘는다 | 고쳤다. 상한을 약 4초(캐시 미스 포함)로 고치고 L5·L6 기준을 5초로 했다 |
| 4 | 응답 유실 뒤 재요청을 계약이 `429`와 `409`로 함께 약속한다 | 고쳤다. 계약 초안에 02 §5 419행 수정을 더했다(잠금이 남아 있으면 `409`, 풀렸으면 `429`) |

## 원칙을 지키는 테스트

원칙마다 지키는 장치는 하나이고, 테스트는 그 장치를 확인한다. 경로를 하나씩 막지 않는다.

| 원칙 | 장치 | 테스트 |
|---|---|---|
| 실패한 생성도 잠금을 푼다 | `createAndShow`의 try-with-resources 하나. 잠금 뒤의 모든 작업이 그 블록 안에 있다 | A2 |
| 성공한 생성은 커밋 뒤에 푼다 | 같은 블록이 `save`(커밋)가 돌아온 뒤에 닫힌다 | A3 |
| 커밋 결과를 모르면 풀지 않는다 | `saveInTransaction`의 콜백 종료 플래그 하나 | A4 |
| 권한·행사 상태를 잠금보다 먼저 본다 | `snapshotForRecommendation`이 `acquire`보다 앞에 있는 한 줄 순서(생성 진입점은 `generate` 하나) | A5 |
| 자기 잠금만 푼다 | 비교 후 삭제 Lua 하나. 키를 지우는 다른 명령이 없다 | L3 |
| 잠금을 못 걸면 AI를 부르지 않는다 | `acquire`가 예외로 끝나 블록에 들어가지 않는다 | A7, L5, L6 |
| 만료 시간은 AI 전체 시간 한도 + 30초 이상이다 | `GenerationLocks` 생성자의 기동 검사 하나 | L8 |
| 해제 실패가 응답을 바꾸지 않는다 | `close()`가 `DataAccessException`을 잡는다 | L7 |
| 잠금 로그에 사용자 ID와 토큰이 없다 | 잠금 로그는 `GenerationLocks`·`GenerationLock`·`saveInTransaction`의 네 줄뿐이고, 인자에 사용자 ID·토큰을 넘기지 않는다 | L5·L7에서 로그 줄에 사용자 ID와 토큰 문자열이 없음을 확인한다 |

## 외부 API 검토

해당 없음. 새 외부 데이터·서비스를 쓰지 않는다(Redis는 이미 쓰는 인프라다).

---

## Consequences

- 같은 사용자의 동시 생성은 AI를 한 번만 부른다. 다른 사용자끼리는 서로 막지 않는다.
- 실제 생성 없이 `409`가 이어질 수 있다. 서버가 생성 중에 죽거나 재시작했을 때, 커밋 결과를 모를 때, 해제 명령이 실패했을 때, 잠금 명령의 결과를 모르는데 삭제도 실패했을 때다. 길어야 만료 시간(60초)이다. 이 안내는 02 §5.1에 있다.
- Redis 장애 때 생성은 `503`이다. 대부분은 계정별 한도의 `503 RATE_LIMIT_UNAVAILABLE`이다. 장애가 시작될 때 이미 한도를 통과한 요청만 잠금의 `503 RECOMMENDATION_UNAVAILABLE`과 `ERROR` 로그를 받는다.
- Redis가 돌아온 뒤에도 공유 연결이 다시 연결될 때까지(Lettuce 재연결 지연, 최대 약 30초) 잠금의 `503`이 이어질 수 있다. 계정별 한도의 전용 연결이 먼저 회복하면 그 사이 생성 요청이 잠금에서 `503`을 받는다.
- 잠금이 막는 것은 Spring의 생성 요청이 겹치는 것이다. AI 읽기 시간 초과(`504`)면 잠금을 바로 푼다(014 결정 1의 "생성이 끝나면 푼다"). 이때 AI 서버는 첫 추론을 아직 하고 있을 수 있어, 같은 사용자의 바로 다음 요청이 그 추론과 겹칠 수 있다. 비용은 AI 추론 1번이고, 첫 요청은 저장하지 않았으므로 횟수에 들지 않는다. `504` 뒤 만료까지 잠금을 두면 사용자가 최대 60초 `409`를 받으므로 택하지 않는다(A10).
- 시연 Redis를 재시작하거나 최악의 DB 대기로 잠금이 저장 전에 만료되면, 같은 사용자의 동시 요청이 모두 진행될 수 있다. 하루 한도와 1분 간격은 저장 재확인이 지킨다. 한도 안이면 두 요청 모두 `201`이고 각각 생성 횟수에 든다(A9). 사용자가 보낸 요청마다 결과가 하나씩이라 한도를 넘지 않는다. 잠금은 AI 호출이 겹치는 것을 줄이는 장치이고, "같은 사용자는 한 번에 하나만 저장"을 보장하지 않는다(펜싱은 Excluded). 이 경계는 02 §5.1에 있다.
- 응답 시간: 성공한 생성은 Redis 명령 2번(잠금, 해제)이 늘어난다. 잠금 단계의 실패 경로는 공유 연결이 살아 있으면 최대 약 3초(획득 스크립트 캐시 미스 포함, 보통 약 2초)다(D3). 공유 연결을 새로 만들어야 하는 부분 장애에서는 묶지 않는다(D4 경계).

### 넘기는 것

- Slack 운영자 알림: 잠금과 계정별 한도의 Redis 장애를 함께, 중복 제거를 붙여 보낸다(operator_alert/00). 후속 이슈 후보다.
- 전용 연결: D4 `shortcut:`의 조건이 오면 바꾼다.
- NSU-122: 즉시 추천에 같은 잠금을 쓰려면 그 이슈가 `GenerationLocks`를 패키지 밖에 열고 범위 타입을 만든다. 키 형식 `recommendation-lock:<범위>:<userId>`는 이 ADR이 정했다.
- NSU-86: 다시 보기는 잠금을 쓰지 않는다. "Redis 장애에도 다시 보기 정상"은 NSU-86 테스트가 확인한다.
- NSU-101(공유 연결 정책): 공유 연결을 새로 만드는 동안의 전체 기한. 잠금과 다른 공유 연결 사용자가 함께 쓴다(D4 경계).

## Excluded

- `409`의 `Retry-After`: 생성이 언제 끝날지 알 수 없고 계약(02 §5.1)이 정하지 않았다.
- 만료 시간 상한 검사: 너무 길게 둔 값의 피해는 드문 장애 때 `409`가 길어지는 것뿐이다.
- 잠금 연장(작업 중 만료 시간 갱신): AI 전체 시간 한도가 생성 시간을 묶고, 만료 뒤에도 재확인이 한도를 지킨다. 갱신 스레드와 그 실패 처리가 늘어난다.
- 기다리는 잠금(줄 서기): 계약이 바로 `409`로 정했다.
- Redlock(여러 Redis): Redis가 한 대이고, 한도의 정확성은 DB 재확인이 지킨다.
- 펜싱 토큰(단조 증가 번호를 저장 때 검사): 저장 트랜잭션의 advisory lock과 재확인이 같은 역할을 한다.
- PostgreSQL advisory lock을 생성 잠금으로 쓰기: AI 호출(최대 25초) 동안 DB 연결을 잡는다. 세션 잠금은 해제를 빠뜨리면 풀에 남는다(`RefreshJobState` 주석).
- 서버 메모리 잠금: 서버가 여러 대면 막지 못한다. 014가 Redis로 정했다.

## Reused

- `StringRedisTemplate` 공유 연결과 timeout(NSU-101).
- `RefreshJobState`의 비교 후 삭제 Lua. 같은 스크립트를 상수로 둔다. 잠금은 `setIfAbsent` 대신 재전송에 안전한 스크립트(D3)로 건다. 공용 유틸로 빼지 않은 이유는 스크립트가 세 줄이고(쓰는 곳은 이 잠금을 더해 4곳이다), 빼면 모듈 사이에 public 타입이 생기기 때문이다.
- `BudgetLedger`의 키 형식(`<접두어>:<범위>:<id>`)과 `WARN`(예외 클래스 이름만) 규칙.
- `AiSearchProperties`의 기동 검사 방식(오류에 속성 이름만)과 `GenerationQuotaProperties`의 설정 record·`@PropertySource`.
- Spring `TransactionExecutionListener`. Boot 4.1.1이 이 빈을 트랜잭션 관리자에 붙이므로 커밋 시점과 커밋 실패를 테스트로 만든다.
- `EventIntegrationTestBase`의 Redis 키 정리.

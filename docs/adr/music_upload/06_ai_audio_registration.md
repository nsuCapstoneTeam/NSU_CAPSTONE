# ADR: 업로드한 곡을 AI에 등록하고 ACTIVE로 바꾸는 배경 작업 (NSU-63 PR-B)

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-03** (김동엽, NSU-63 PR-B 설계 세션 design-nsu-63-prb. 포기 기준(J1)과 설정 오류 응답 처리(J2)는 2026-12-03 사용자 결정)
- 관련: [04 곡 API](../../api/04_music.md) §1.1(`audioStatus`), [music_upload/04](./04_music_upload_write_path.md)(PR #323) §3·§4·§5·§6·§12, [music_upload/05](./05_audio_validation_split_and_ai_rejection.md)(NSU-205, 머지 전에는 깨진 링크) §5·§6·§10·§11·§14, `recommendation_generation/00`(PR #321) §7.3, [ai_recommendation_optin/00](../ai_recommendation_optin/00_ai_recommendation_optin_and_consent.md)(NSU-201, 머지 전에는 깨진 링크) 결정 6·12, [logging/00](../logging/00_structured_logs_and_request_id.md) S5·S6·결정 10, [operator_alert/00](../operator_alert/00_shared_operator_alert_port.md), 서버 협의 002·003·004·010·015·017·019·020·021, NSU-63(GitHub #68)·89·103·129·201·205·207

---

## 1. 결정 요약

**업로드로 생긴 `PROCESSING` revision을 music 패키지 안의 배경 작업이 AI에 등록한다. AI가 ready를 주면 `ACTIVE`로 바꾼다. Spring은 "이 파일·이 revision으로는 다시 해도 결과가 같다"는 판정에서만 `FAILED`를 쓰고, 일시 장애와 설정 오류는 `PROCESSING`으로 두고 다시 시도하며 운영자에게 알린다.**

이 ADR은 공개 HTTP API를 바꾸지 않는다. 계약 04의 `audioStatus` 세 값과 뜻은 그대로다(§20).

| 항목 | 결정 |
|---|---|
| 범위 | revision 1(첫 업로드)의 AI 등록, `PROCESSING` → `ACTIVE`·`FAILED` 전이, ACTIVE 통지(서버 협의 020, 기본 꺼짐). revision 2 이상(원본 교체)과 삭제 전달은 NSU-103이다 |
| 모듈 경계 | 모든 코드를 `com.nsu.capstone.music`에 package-private으로 둔다. 새 public 타입은 0개다 |
| 시작 방식 | `@Scheduled` tick(10초)이 DB에서 점유하고, 일은 작업 풀이 한다. Redis 실행 잠금은 쓰지 않는다 |
| 동시 등록 | 모든 서버를 합쳐 "AI가 처리 중일 수 있는 revision" 수 ≤ `max-in-flight`(기본 1). 살아 있는 점유와, 응답을 받지 못해 AI에서 추론이 계속될 수 있는 구간(`ai_busy_until`)을 함께 센다. AI 작업자 한 개가 약 1.7GiB를 쓰기 때문이다(§5) |
| 데이터 | 새 표 `music_audio_registrations`(revision과 1:1, PR-B만 쓴다)와 부분 인덱스 2개. 그중 하나는 기존 `music_audio_revisions`에 만들어, 만드는 동안 업로드 쓰기가 기다린다(§4). V19 표의 칸과 CHECK는 바꾸지 않는다 |
| 보내기 전 확인 | AI 등록 경로의 모든 HTTP 호출과 입력 거절 창구 호출 직전에 문장 하나로 곡 상태·동의·점유와 남은 점유 시간을 함께 본다(NSU-201 결정 12). 확인할 수 없거나 남은 시간이 모자라면 보내지 않는다. 020 통지는 따로 확인한다(§12) |
| 상태 전이 | `MusicTransactions.write` → 기존 `lockArtist` → 점유 토큰 행 FOR UPDATE → `MusicTable`의 조건부 UPDATE. 만료된 작업자의 늦은 결과가 새 작업자의 결과를 덮지 못한다 |
| 포기 기준 | 시간이나 횟수만으로는 `FAILED`를 쓰지 않는다. 1분부터 최대 1시간 간격으로 다시 시도하고, 업로드 뒤 30분이 지나도 끝나지 않으면 곡마다 한 번 알린다(사용자 결정 J1 가) |
| 설정 오류 응답 | `400`·`401`·`403`·`413`·`415`는 그 시도에서 다시 보내지 않고 `PROCESSING`으로 둔 채 알린다(사용자 결정 J2 나) |
| AI 입력 거절 | music_upload/05의 창구 `AiInputRejections.reject`를 부른다. NSU-205가 아직 머지되지 않았으면 revision만 `FAILED`로 바꾸는 임시 구현을 쓴다(§11) |
| 요청 ID | 배경 요청에는 `X-Request-Id`를 보내지 않는다. 로그는 `musicId`·`audioRevision`으로 잇는다(§13) |
| 켜기 | `music.ai-registration.enabled` 기본 `false`. 019 확정과 AI 구현, IAM 권한, 사람 승인 뒤 켠다(§15) |
| 시연 전제 | **NSU-201 머지**와 시연 아티스트의 AI 추천 켜기. 그 전에는 동의 조각이 닫혀 있어 어떤 곡도 보내지 않는다(§6) |

## 2. 사용 모습

PR-B는 스스로 도는 배경 작업이다. 호출자는 운영자(설정), 같은 패키지를 넓힐 후속 PR(NSU-201·103·205), 테스트다.

**운영자가 보는 설정** (`config/music-ai-registration.properties`, music이 읽는다)

```properties
# 켜려면 music.storage.enabled=true와 base-url이 있어야 서버가 뜬다
music.ai-registration.enabled=false
# PR #321과 같은 AI 주소. 설정 키와 코드는 따로다
music.ai-registration.base-url=${RECOMMENDATION_AI_BASE_URL:}
# 모든 서버를 합친 동시 등록 수
music.ai-registration.max-in-flight=1
music.ai-registration.tick=10s
# 한 시도의 최악 시간 합보다 길어야 서버가 뜬다(§5)
music.ai-registration.lease=10m
# 호출마다 남아 있어야 하는 점유 여유의 DB 몫(§5). Hikari connection-timeout보다 길어야 한다
music.ai-registration.deadline-margin=60s
# PUT을 보낼 때마다 다른 곡을 보내지 않는 최소 시간. 019 §4 AI stale 판단 이상(§5)
music.ai-registration.ai-busy-hold=5m
# 020 확정·AI 구현 뒤 켠다. 켜면 밀린 ACTIVE를 모두 통지한다
music.ai-registration.notify-active.enabled=false
# shortcut: 019 §4 임시값이다, AI 측정 뒤 다시 본다(서버 협의 019)
music.ai-registration.register.connect-timeout=3s
music.ai-registration.register.read-timeout=60s
music.ai-registration.status.connect-timeout=1s
music.ai-registration.status.read-timeout=2s
music.ai-registration.processing-poll.interval=5s
music.ai-registration.processing-poll.max=12
music.ai-registration.resend-wait=5s
music.ai-registration.backoff.base=1m
music.ai-registration.backoff.max=1h
# S3 GET 한 건. 요청 단위로 건다
music.ai-registration.source-read-timeout=30s
music.ai-registration.stuck-alert-after=30m
# tick 한 번에 새로 셀 등록 지연 곡 수 상한(§14)
music.ai-registration.stuck-batch=100
music.ai-registration.alert-interval=10m
```

운영자가 겪는 것:

- 업로드 뒤 약 tick 안에 등록이 시작되고, 끝나면 `audioStatus`가 `ACTIVE`가 된다.
- AI가 내려가 있으면 곡은 `PROCESSING`으로 남는다. 시간만으로는 `FAILED`가 되지 않는다.
- 업로드 뒤 30분이 지나도 `PROCESSING`인 곡은 Slack 알림에 한 번 센다. 한 번도 시도하지 못한 곡도 센다.
- AI 주소·인증·요청 형식이 틀리면 "설정 오류" 알림이 서버마다 10분에 한 건 온다. 설정을 고치면 다음 시도에서 저절로 이어진다.

**호출 지점 1: tick (스케줄러 스레드는 점유만 하고 돌아온다)**

```java
@Scheduled(fixedDelayString = "${music.ai-registration.tick}")
void tick() {
    if (!properties.enabled()) return;
    int free = workers.freeSlots();
    if (free > 0) {
        List<ClaimedRevision> claimed = table.claim(free);      // 짧은 트랜잭션 하나, 네트워크 없음
        claimed.forEach(c -> workers.submit(() -> run.process(c))); // 네트워크는 작업 스레드에서
    }
    stuck.alertNewlyStuckSafely();                              // 점유 뒤에 돈다. 실패해도 WARN만 남긴다(§14)
    notifier.sweepIfIdle(workers);                              // 통지 대기를 남은 자리에 넘긴다(§12)
}
```

**호출 지점 2: 한 revision 처리 (작업 스레드, 트랜잭션 밖)**

```java
void process(ClaimedRevision claimed) {
    AttemptResult result = attempt(claimed);   // 보내기 전 확인 → GET/PUT → 필요하면 S3 읽기(AttemptPolicy가 다음 행동을 정한다)
    switch (result) {
        case AttemptResult.Activate a    -> { if (transitions.activate(claimed, a.profile()) == APPLIED) notifier.notifyNow(claimed); }
        case AttemptResult.RejectInput r -> rejectInput(claimed, r);   // 확인(§6) → 창구 → 점유 해제 → 알림(§11)
        case AttemptResult.Fail f        -> alerts.failed(transitions.fail(claimed), f.cause());
        case AttemptResult.Defer d       -> table.release(claimed, d);   // kind(BACKOFF·NOT_COUNTED), Retry-After, 알림 라벨
    }
}
```

**호출 지점 3: NSU-205 창구를 잇는 곳 (머지 순서와 상관없이 빈 하나)**

```java
@Bean   // NSU-205(#327)가 먼저 머지돼 PR-B가 처음부터 창구를 부른다
InputRejections inputRejections(AiInputRejections window) {
    return claimed -> switch (window.reject(claimed.ref().musicId(), claimed.ref().audioRevision())) {
        case DELETED -> InputRejections.Outcome.DELETED;
        case KEPT -> InputRejections.Outcome.KEPT;
        case NOT_APPLICABLE -> InputRejections.Outcome.NOT_APPLICABLE;
    };
}
```

**호출 지점 4: NSU-201과 NSU-103이 넓히는 곳**

- NSU-201: `RegistrationSendGate.ENABLED_ARTISTS` 상수 하나다. fail-closed 조각을 공개 뷰로 바꾼다(§6).
- NSU-103: 후보 조건의 "이전 `ACTIVE`가 없는 곡만" 줄과 `activate`의 이전 `ACTIVE` 처리다(§17).

## 3. 모듈 지도와 타입

모두 `com.nsu.capstone.music` 안의 package-private 타입이다. 흐름을 따라가는 파일은 `AudioRegistrationJob` → `AudioRegistrationRun` → (`AttemptPolicy` | `RevisionTransitions`) 셋이다.

| 타입 | 하는 일 |
|---|---|
| `AudioRegistrationJob` | tick. stuck 알림, 점유, 작업 풀에 넘기기, 통지 sweep |
| `AudioRegistrationRun` | 한 시도를 실행한다. `AttemptPolicy`가 정한 행동을 실행만 하고 결과를 처리한다 |
| `AttemptPolicy` | 순수 상태 기계. `State(putsSent, initialGetSent, recoveryGetSent, pollsSent, profile)`와 관찰을 받아 `Put(after)`·`GetStatus(purpose, after)`·`Finish(AttemptResult)`를 돌려준다. `purpose`는 `INITIAL`(첫 GET)·`RECOVERY`(timeout·`503` 뒤)·`POLL`(`409` 뒤)이고, 예산을 목적별로 센다(§7). 점유 때 기록된 판정이 있으면 HTTP 없이 `Finish`다(§7 0). I/O가 없다 |
| `AttemptResult` | `Activate(profile?)`·`RejectInput(facts)`·`Fail(cause)`·`Defer(kind, retryAfter?, alert?)`(아래 계약) |
| `AudioEmbeddingClient` / `HttpAudioEmbeddingClient` | AI 호출 셋(등록 PUT, 상태 GET, ACTIVE 통지 PUT). 결과는 관찰 타입으로만 돌려준다 |
| `AiAudioWire` | 019·020의 wire를 한 곳에 둔다. 경로, 파트·필드 이름, `code` 문자열, HTTP 상태 → 관찰 매핑. 019가 바뀌면 여기만 고친다 |
| `RegisterObservation` | `Ready(profile?)`, `Processing(profile?)`, `TimedOut`, `Unreachable`, `Busy(retryAfter)`, `ServerFault(label)`, `InputRejected(facts)`, `Refused(cause)`, `SetupFault(label)` |
| `StatusObservation` | `Ready(sourceSha)`, `Processing`, `InputRejected(sourceSha, facts)`, `FailedRetryable`, `FailedFinal(sourceSha)`, `Tombstoned`, `NotRegistered`, `SetupFault(label)`, `Unknown` |
| `AiErrorFacts` | HTTP 상태, AI `code`·`reason`·`requestId`(패턴 검사를 통과한 값만, 아니면 `UNKNOWN`) |
| `VerifiedAudio` | S3에서 읽은 바이트를 기록된 크기·SHA-256과 대조한 뒤에만 만들 수 있다. AI client는 이 타입만 받는다 |
| `AudioRegistrationTable` | `music_audio_registrations`의 SQL(점유, 연기·해제, stuck, 통지 대기) |
| `RegistrationSendGate` | 보내기 전 확인 SELECT(§6). 동의 조각 상수 `ENABLED_ARTISTS`를 가진다 |
| `RevisionTransitions` | `activate`·`fail`. 트랜잭션과 잠금을 열고 `MusicTable`의 조건부 UPDATE를 부른다(아래 계약) |
| `InputRejections` | NSU-205 창구 `AiInputRejections`로 가는 빈 하나(§11). `reject(ClaimedRevision)`을 받아 `ref()`만 넘긴다. 시험에서 창구를 대역으로 바꾸는 자리라 인터페이스로 둔다 |
| `ActiveNotifier` | 020 통지. 커밋 직후 한 번과 sweep |
| `RegistrationAlerts` | 알림 종류마다 서버당 간격과 건수 세기(§14) |
| `AiRegistrationProperties` | 설정과 기동 검증(§15) |
| 바뀌는 기존 타입 | `PrivateObjectStore`/`S3PrivateObjectStore`에 `read(key, expectedSize)`, `MusicTable`에 전이 UPDATE 둘, `MusicConfig`에 빈 |

- `com.nsu.capstone.music`의 public 최상위 타입은 그대로 `domain.RightsBasis` 하나뿐이다. NSU-205의 창구 `AiInputRejections`도 같은 패키지의 package-private이다(music_upload/05, 205 커밋 4c4c5ded). music_upload/05 §14의 공개 타입 테스트를 고치지 않는다.
- AI client는 `VerifiedAudio`만 받는다. 대조하지 않은 바이트를 보내는 코드는 컴파일되지 않는다.

**인터페이스 계약** (`api-and-interface-design` 검토로 정했다)

| 타입·메서드 | 계약 |
|---|---|
| 관찰·결과 타입 | 모두 `sealed interface` + `record`다. `AttemptPolicy`와 `AudioRegistrationRun`은 `switch`로 모든 경우를 다루고 `default`를 두지 않는다. 경우가 늘면 컴파일이 실패한다 |
| `AiAudioWire` | AI 응답은 신뢰하지 않는 입력이다. 본문 상한, JSON 객체인지, `retryable`이 boolean인지, profile·`sourceSha256`이 소문자 64자 hex인지, `code`·`reason`·`requestId` 패턴을 여기서만 검사한다. 검사를 통과하지 못한 값은 "없음"으로 바꾼다. 그 뒤의 코드는 다시 검사하지 않는다 |
| `RevisionRef` / `ClaimedRevision` | `RevisionRef(musicId, audioRevision)`. `ClaimedRevision`은 `ref()`, `artistId`, `ObjectKey`, `sha256`, `sizeBytes`, 저장된 profile(없을 수 있음), 기록된 판정(없을 수 있음, §7 0), `leaseToken`을 가진다. 점유 트랜잭션에서 읽은 값이고 시도 동안 바뀌지 않는다 |
| `AttemptResult.Defer` | `Defer(kind, retryAfter?, alert?)`. `kind`는 `BACKOFF`(`attempts + 1`, backoff 시각)와 `NOT_COUNTED`(`attempts` 그대로, `now()`) 둘이다(§9). `alert`는 설정 오류 라벨이고 없을 수 있다. `ai_busy_until`은 해제가 아니라 PUT 게이트와 응답이 정한다(§5) |
| `RegistrationSendGate` | `GateResult checkRegister(ClaimedRevision, Call call)`, `GateResult checkNotify(musicId, audioRevision)`. `Call`은 `GET`·`PUT`·`WINDOW`이고 각자 `callBudget`(바로 다음 호출이 끝나는 데 걸릴 수 있는 최대 시간)을 가진다. `PUT`이면 같은 문장이 `ai_busy_until`도 둔다(§5·§6). `GateResult`는 `ALLOWED`·`BLOCKED`·`UNKNOWN`(SELECT 실패)이다. `ALLOWED`일 때만 호출한다. `BLOCKED`는 `NOT_COUNTED` 해제, `UNKNOWN`은 `BACKOFF` 연기다(§6) |
| `RevisionTransitions` | `activate`·`fail`은 `APPLIED`·`NOT_APPLICABLE`(revision이 조건에 맞지 않음)·`LEASE_LOST`(토큰이 다름)를 돌려준다. revision UPDATE는 `MusicTable`, 시도 행의 잠금·갱신은 `AudioRegistrationTable`의 메서드를 같은 `Scope` 안에서 부른다. 쓰기 허가·잠금 대기 초과, `ACCESS_DENIED`, 커밋 결과 미상, 전이 트랜잭션의 DB 연결 대기 실패([db_timeouts/02](../db_timeouts/02_connection_wait_failure_state_cleanup.md) Decision 3)는 예외로 오고, `AudioRegistrationRun`이 `NOT_COUNTED` 해제로 바꾼다. `LEASE_LOST`면 시도 행을 건드리지 않는다(새 작업자의 점유다) |
| `PrivateObjectStore.read(ObjectKey, long expectedSize)` | 결과는 `SourceRead`(`Bytes`·`Oversized`·`Unavailable(label)`·`TimedOut`·`Failed(label)`)다. S3 예외의 분류(키 없음, `403`, timeout)는 `S3PrivateObjectStore` 안에 둔다. `expectedSize`보다 1바이트라도 더 오면 읽기를 멈추고 `Oversized`다. 기존 `put`·`delete`는 바꾸지 않는다 |
| `InputRejections` | `Outcome reject(ClaimedRevision)`. 점유 토큰까지 넘겨 임시 구현이 원래 토큰으로 `RevisionTransitions.fail(claimed)`를 부를 수 있게 한다. NSU-205 빈만 `ref()`를 꺼내 창구의 `reject(musicId, audioRevision)`를 부른다. `Outcome`은 `DELETED`·`KEPT`·`NOT_APPLICABLE`이다. 창구 결과로 바꿀 때 이름 문자열(`valueOf(name())`)을 쓰지 않고 `switch`로 하나씩 옮긴다. 창구에 값이 늘면 컴파일이 실패한다. 예외는 "다시 불러도 된다"는 뜻이다(music_upload/05 §6) |
| 멱등성 | 점유는 PK와 `ON CONFLICT … WHERE` 한 문장이 승자를 정한다. 전이는 조건부 UPDATE라 같은 결과를 두 번 써도 두 번째는 적용되지 않는다. 같은 점유로 다시 쓰면 첫 전이가 토큰을 지웠으므로 `LEASE_LOST`, revision이 이미 바뀐 다른 점유면 `NOT_APPLICABLE`이다. AI 등록 PUT은 같은 `(musicId, audioRevision, sourceSha256)`에 재사용(`200`, 019 §1 합의)이나 처리 중(`409`, 019 §2 제안)을 준다. 결과를 모르는 호출(timeout)은 §7 5가 GET이나 같은 PUT으로 푼다 |

## 4. 데이터 모델

**생애 상태의 원천은 `music_audio_revisions.processing_status` 하나다.** 시도 기록은 새 표에 두고 단계 칸을 두지 않는다. 단계는 두 표에서 끌어낸다.

| 상태 | 위치 | 쓰는 쪽 |
|---|---|---|
| `PROCESSING`·`ACTIVE`·`FAILED` | `music_audio_revisions.processing_status`(V19 그대로) | PR-B의 `RevisionTransitions`(`MusicTable` SQL), NSU-205 창구(입력 거절의 `FAILED`) |
| 점유, 실패 횟수, 다음 시각, profile, AI 처리 중일 수 있는 구간, 기록된 판정, 통지 시각, stuck 알림 시각 | **새 표 `music_audio_registrations`** | `AudioRegistrationTable`(PR-B)만. 전이 트랜잭션 안의 갱신도 이 클래스의 메서드다 |

- 등록 대기 = `PROCESSING` ∧ 최신 revision ∧ 자격(§6) ∧ (시도 행 없음 ∨ 점유 없음·만료 ∧ `next_attempt_at <= now()`).
- 통지 대기 = `ACTIVE` ∧ 최신 revision ∧ 곡 미삭제 ∧ profile 있음 ∧ `active_notified_at IS NULL` ∧ `next_attempt_at <= now()`.
- 시도 표는 곡 상태가 아니다. 그래서 점유와 해제는 아티스트 잠금 없이 한 문장 UPDATE로 한다. `processing_status`를 바꾸는 쓰기만 ADR 04 §5 잠금을 탄다.

**마이그레이션 SQL 초안** (파일 이름 `V<번호>__create_music_audio_registrations.sql`. 번호는 V22다(2026-12-03 지휘 세션 예약: main 최대 V20, NSU-205 V21). 머지 직전 main 최대와 다시 맞추고, 바꿀 때는 지휘 세션에 확인한다. 마이그레이션 테스트는 설명으로 파일을 찾는다)

```sql
-- AI 등록 시도 기록 표와 PROCESSING 찾기용 부분 인덱스(NSU-63 PR-B). V19 표의 칸·CHECK는 바꾸지 않는다
SET LOCAL lock_timeout = '3s';

CREATE TABLE music_audio_registrations (
    music_id                  UUID                     NOT NULL,
    audio_revision            BIGINT                   NOT NULL,
    attempts                  INTEGER                  NOT NULL,   -- 연이은 backoff 연기 수. backoff 계산에만 쓴다
    next_attempt_at           TIMESTAMP WITH TIME ZONE NOT NULL,   -- 이 행을 다음에 만질 수 있는 시각(등록·통지 공용)
    lease_token               UUID,
    lease_until               TIMESTAMP WITH TIME ZONE,
    generation_profile_sha256 BYTEA,                               -- 019 §2 제안 필드. 연기 중에는 조회용, ACTIVE 뒤에는 ready를 확정한 응답의 값(§10)
    ai_busy_until             TIMESTAMP WITH TIME ZONE,            -- 이 시각까지 AI에서 추론이 계속될 수 있다(§5)
    ai_verdict                TEXT,                                -- 적용 전에 기록한 AI 확정 판정(§7 0). 알림 라벨도 여기서 나온다
    ai_verdict_reason         TEXT,                                -- 판정의 AI reason(패턴을 통과한 값만, 아니면 NULL → 알림 "기타")
    active_notified_at        TIMESTAMP WITH TIME ZONE,            -- 020 통지 성공 시각
    stuck_alerted_at          TIMESTAMP WITH TIME ZONE,            -- stuck 알림에 센 시각(곡마다 한 번)
    created_at                TIMESTAMP WITH TIME ZONE NOT NULL,   -- 행을 만든 시각(첫 점유나 stuck 알림). 판정에 쓰지 않는다
    updated_at                TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_music_audio_registrations PRIMARY KEY (music_id, audio_revision),
    CONSTRAINT fk_music_audio_registrations_revision FOREIGN KEY (music_id, audio_revision)
        REFERENCES music_audio_revisions (music_id, audio_revision) ON DELETE CASCADE,
    CONSTRAINT ck_music_audio_registrations_attempts CHECK (attempts >= 0),
    CONSTRAINT ck_music_audio_registrations_lease CHECK ((lease_token IS NULL) = (lease_until IS NULL)),
    CONSTRAINT ck_music_audio_registrations_profile
        CHECK (generation_profile_sha256 IS NULL OR octet_length(generation_profile_sha256) = 32),
    CONSTRAINT ck_music_audio_registrations_verdict
        CHECK (ai_verdict IS NULL OR ai_verdict IN ('INPUT_REJECTED', 'SOURCE_CONFLICT', 'AI_DELETED', 'FAILED_FINAL')),
    -- reason은 판정이 있을 때만, 패턴을 통과한 값만 둔다(NULL 구멍 없이)
    CONSTRAINT ck_music_audio_registrations_verdict_reason
        CHECK (ai_verdict_reason IS NULL OR (ai_verdict IS NOT NULL AND ai_verdict_reason ~ '^[a-z0-9_]{1,64}$')),
    -- profile 없이 "통지 완료"가 될 수 없다
    CONSTRAINT ck_music_audio_registrations_notified
        CHECK (active_notified_at IS NULL OR generation_profile_sha256 IS NOT NULL)
);

-- 통지 대기 찾기
CREATE INDEX idx_music_audio_registrations_notify_due ON music_audio_registrations (next_attempt_at)
    WHERE active_notified_at IS NULL AND generation_profile_sha256 IS NOT NULL;

-- 등록 대기 찾기. PROCESSING 행은 늘 소수라 작은 부분 인덱스다
CREATE INDEX idx_music_audio_revisions_processing ON music_audio_revisions (created_at)
    WHERE processing_status = 'PROCESSING';
```

- revision 행이 물리 삭제되면 시도 행도 지워진다(`ON DELETE CASCADE`). 시도 기록은 파생 정보다.
- **`music_audio_revisions`에 부분 인덱스 하나를 더한다. 일반 `CREATE INDEX`라 인덱스를 만드는 동안 그 표의 `SHARE` 잠금을 쥐고, 그동안 업로드와 상태 전이의 쓰기(INSERT·UPDATE)가 기다린다.** 등록 기능을 꺼도 V22는 적용되므로 배포마다 이 구간이 있다.
- `lock_timeout = '3s'`는 V22가 잠금을 얻기까지 기다리는 시간에만 걸린다. 잠금을 얻은 뒤의 인덱스 생성 시간은 줄이지 못하고, 그 때문에 V22가 중단되지도 않는다.
- 생성 시간은 표 크기에 비례한다(전체 행을 읽고 `PROCESSING` 행만 넣는다). 로컬 측정(2026-12-05, `pgvector/pgvector:0.8.6-pg18` Docker, V19와 같은 칸, `PROCESSING` 1%, 캐시가 따뜻한 상태)은 1만 행 3ms, 10만 행 12ms, 100만 행(195MB) 99ms다. 배포 디스크에서 캐시가 차가우면 더 길다.
- **배포 전 확인:** 배포 DB에서 `SELECT count(*), pg_size_pretty(pg_total_relation_size('music_audio_revisions')) FROM music_audio_revisions`로 크기를 본다. 100만 행을 넘으면 배포 전에 사람이 `CREATE INDEX CONCURRENTLY`로 나눌지 정한다.
- 지금 `CONCURRENTLY`를 쓰지 않는 이유: 트랜잭션 밖에서만 돌아 새 표와 한 마이그레이션에 둘 수 없고(마이그레이션 번호가 하나 더 든다), 실패하면 `INVALID` 인덱스가 남아 사람이 지워야 한다. 공개 전 MVP라 표가 작아, 쓰기가 기다리는 시간은 위 측정으로 1초보다 훨씬 짧다.
- 롤백: `music.ai-registration.enabled=false`로 끄고 이전 앱을 배포한다. 표와 인덱스는 남겨도 이전 앱과 부딪히지 않는다(Flyway 기본 `ignoreMigrationPatterns=*:future`). **앱 롤백에서는 표를 지우지 않는다.** 표에는 아직 적용하지 못한 AI 판정(`ai_verdict`)과 AI가 처리 중일 수 있는 구간(`ai_busy_until`)이 있고, 이것은 다른 곳에 없다. 표를 꼭 지워야 하면 먼저 `PROCESSING` revision에 `ai_verdict`가 있는 행이 0건이고(있으면 다시 켜 적용하거나 사람이 처리한다), `ai_busy_until > now()`인 행이 0건인지 확인한 뒤 인덱스 둘과 표를 지운다. 곡 상태(`processing_status`)는 잃지 않는다. 그 조건에서 잃는 것은 profile과 통지 시각뿐이다. 이미 `ACTIVE`인 revision은 다시 등록하지 않으므로 profile을 되받지 못하고 통지 대상에서 빠진다. PR-B는 revision 1만 다뤄 AI가 정리할 이전 벡터가 없으므로 추천은 틀리지 않는다. `PROCESSING` revision은 다음 등록의 `200`(재사용)에서 profile을 다시 받는다.
- 마이그레이션 검사(`supabase-postgres-best-practices`, Postgres MCP로 인덱스 확인)는 구현 세션이 한다.

## 5. 점유와 다중 서버

**모든 서버가 같은 점유 트랜잭션 하나를 쓴다.** 점유 트랜잭션은 짧고 네트워크가 없다.

1. `SET LOCAL lock_timeout = '1s'`, `SELECT pg_try_advisory_xact_lock(hashtextextended('music-ai-registration:claim', 0))`. 못 잡으면 이번 tick을 건너뛴다. 스케줄러 스레드는 DB 잠금을 기다리지 않는다. 키가 곡 쓰기 잠금(`'music:' || artist_id`)과 달라 교착이 없다.
2. 전역 사용 수 = revision이 아직 `PROCESSING`이고 (`lease_until > now()` ∨ `ai_busy_until > now()`)인 행 수. 전역 여유 = `max-in-flight` − 전역 사용 수. 끝난 행이 전역 자리를 잡지 않는다.
3. 두 묶음으로 고른다. 조건은 둘 다 §6의 `ELIGIBLE` 조각을 그대로 쓰고, 순서는 `COALESCE(g.next_attempt_at, r.created_at)`다. 시도 행이 없는 곡은 업로드 시각, 있는 곡은 다음 시도 시각이 순서다. 그래서 `NOT_COUNTED`(`now()`)로 돌아온 곡은 그보다 먼저 기다린 곡 뒤에 선다. PROCESSING 행이 늘 소수라 이 정렬은 부분 인덱스로 거른 행 위에서 한다.
   - ① `ai_busy_until > now()`이고 점유가 없는 등록 대기 행: 서버 여유만큼 고른다. 이미 전역 사용 수에 들어 있어 새 추론을 더하지 않는다(같은 추론을 다시 확인한다).
   - ② 그 밖의 등록 대기 행: 남은 `min(서버 여유 − ①, 전역 여유)`개를 고른다.
4. `INSERT … ON CONFLICT (music_id, audio_revision) DO UPDATE … WHERE (lease_until IS NULL OR lease_until < now()) AND next_attempt_at <= now()`로 점유한다. 후보를 읽은 뒤 다른 작업자가 연기하며 점유를 풀면 다음 시각이 미래로 바뀌므로, 갱신 조건에서 다시 본다. 새 `lease_token`, `lease_until = now() + lease`. 새 행이면 `created_at = now()`, `attempts = 0`이다.
5. 점유 문장의 `RETURNING`으로 점유한 순간의 판정(`ai_verdict`·`ai_verdict_reason`), profile, `attempts`를 받아 `ClaimedRevision`에 넣는다. 3의 후보 조회 값을 쓰지 않는다. 후보를 읽은 뒤 점유가 만료된 옛 작업자가 같은 토큰으로 판정을 기록할 수 있기 때문이다. 그때 새 작업자는 그 판정을 받아 AI 호출 0회로 적용한다(§7 0). `artist_id`, `object_key`, `sha256`, `size_bytes`는 revision이 생긴 뒤 바뀌지 않으므로 후보 조회 값을 쓴다.

- **전역 AI 동시 처리 = AI가 처리 중일 수 있는 revision 수다.** Spring이 점유를 풀어도 AI는 PUT을 계속 처리할 수 있다(서버 협의 004). 그래서 `ai_busy_until`을 PUT을 **보내기 전에** 쓴다. 규칙은 넷이다.

  | 언제 | `ai_busy_until` |
  |---|---|
  | PUT 게이트(§6, PUT을 보내기 직전의 같은 문장) | `GREATEST(COALESCE(ai_busy_until, now()), now() + register callBudget + ai-busy-hold)`. 갱신 직전 값(`prev`)과 쓴 값(`marked`)을 함께 돌려받아 그 시도의 메모리에 둔다 |
  | **이번 PUT이 처리 전에 거절됐다는 답**: 이번 PUT의 `4xx` 중 `409 AUDIO_PROCESSING`을 뺀 것(`400`·`401`·`403`·`404`·`413`·`415`·`422`·`429`. `409`는 알려진 거절 코드로 해석한 `Refused`만이고, 코드를 모르거나 본문을 해석할 수 없는 `409`는 그대로 둔다), 그리고 AI에 닿지 않은 PUT(`Unreachable`: 연결 거부·connect timeout) | `UPDATE … SET ai_busy_until = :prev WHERE pk AND lease_token = :token AND ai_busy_until = :marked`로 게이트 직전 값까지 되돌린다. 0행이면(그 사이 늘었거나 점유를 잃음) 그대로 둔다 |
  | GET `processing`, PUT `409 AUDIO_PROCESSING` | 점유가 유효할 때만(`lease_token = :token AND lease_until > now()`) `GREATEST(ai_busy_until, now() + ai-busy-hold)`로 늘린다 |
  | **그 revision의 처리가 끝났다는 답**: PUT `2xx`(ready), 확인된 GET `ready`·`failed`·`deleted`(profile 지정 + `sourceSha256` 일치), revision이 `PROCESSING`을 떠나는 전이 | `NULL` |
  | 그 밖 모두(timeout, 보낸 뒤 끊김, `5xx`, GET 전송 실패, GET `404`·`4xx`, 게이트 차단, 해제) | 그대로 둔다. 시각이 지나면 저절로 풀린다 |

  - **원칙(일반화)**: `ai_busy_until`은 요청이 아니라 revision의 처리 상태를 나타낸다. 그래서 지우는 것은 그 revision의 처리가 끝났다는 답뿐이다. 요청 하나에 대한 거절은 지우지 않고, 그 요청이 더한 몫만 거둔다. 게이트 직전 값(`prev`)으로 되돌리므로, 첫 PUT이 timeout된 뒤 재전송만 `401`이면 첫 PUT이 남긴 기한이 그대로 남고, 첫 PUT이 바로 `413`이면 표시가 게이트 전(`NULL`)으로 돌아가 다른 곡이 다음 tick에 자리를 얻는다. 되돌리기는 `ai_busy_until = :marked`일 때만이라 그 사이 GET `processing`이 늘린 기한을 줄이지 않는다. 되돌리기 전에 서버가 죽으면 표시는 기한까지 남는다(한 번, 기한이 있다). 앞 리뷰에서 같은 종류의 지적(점유를 푼 뒤 추론이 계속됨)이 두 번 나와, 개별 응답을 고치지 않고 이 원칙 하나로 바꿨다. 이어 나온 지적(거절된 곡이 자리를 계속 잡음)은 같은 원칙의 반대쪽("이번 요청이 더한 몫")으로 막았다.
  - **늘리는 쓰기는 유효한 점유 안에서만 한다(일반화)**: 전역 사용 수(2)에 들지 않은 행이 점유 트랜잭션의 승인 없이 사용 수에 들어오면 상한을 넘는다. 그래서 `ai_busy_until`을 늘리는 두 쓰기(PUT 게이트, GET `processing`·PUT `409 AUDIO_PROCESSING`의 연장)는 모두 `lease_until > now()`를 요구한다. 유효한 점유는 이미 전역 사용 수에 들어 있으므로, 집계 뒤에 커밋되는 연장도 상한을 넘기지 못한다. 점유가 만료된 작업자의 연장은 0행이고, AI가 실제로 처리 중이면 다음 점유의 PUT이 `409`를 받아 그 점유 안에서 다시 늘린다(2026-12-03 PR #335 CodeRabbit 지적. 전역 상한 종류의 세 번째 지적이라 응답별로 고치지 않고 이 규칙으로 막았다). 줄이는 쓰기(되돌리기, 지우기)는 상한을 넘기지 않으므로 토큰만 본다.
  - **시작 시각**: AI는 우리 요청 연결이 열려 있는 동안에만 원본을 받을 수 있다. 연결은 늦어도 게이트 + register `callBudget`에 닫힌다. 그래서 AI가 처리를 시작할 수 있는 마지막 시각에서부터 `ai-busy-hold`를 잰다. 수신이 30초 늦어도 hold는 그만큼 뒤로 밀려 있다.
  - PUT 직후 서버가 죽거나 `shutdownNow`로 끊겨도 이미 `ai_busy_until`이 써 있다. 따로 세는 카운터가 없다.
- `ai-busy-hold`는 019 §4의 AI stale 판단(5분) 이상이다. 처리 시작 뒤 그보다 오래 걸리는 추론은 AI가 stale로 보고 다음 PUT이 넘겨받는다. **경계**: Spring 쪽 보장은 "AI가 처리를 시작한 뒤 stale 시간 안에서 동시 추론 ≤ `max-in-flight`"다. 그보다 긴 추론과 AI 내부 큐는 AI 자체의 동시 추론 상한이 막아야 하고, 켜기 전에 확인한다(§15 7).
- 작업 풀은 `RequestIdExecutors.wrap(new ThreadPoolExecutor(n, n, 0, SECONDS, new SynchronousQueue<>(), daemon 스레드 팩토리, new AbortPolicy()))`이다(logging/00 S5). n = `max-in-flight`. 맡기기가 거절되면 그 점유를 바로 해제한다. 서버가 내려갈 때 `shutdownNow`로 멈춘다. 끊긴 시도의 점유는 `lease` 뒤 풀린다.
- **모든 종료 경로가 점유를 해제한다.** 전이 성공·실패, 창구 결과 셋, 연기, 게이트 차단, 예외 모두다. 해제 SQL은 `WHERE lease_token = :token`이라 늦게 끝난 작업이 다른 서버의 새 점유를 덮지 않는다. 해제를 놓쳐도 `lease` 뒤 풀린다.
- DB 연결: 작업 스레드는 네트워크 동안 연결을 잡지 않는다. 상태 전이는 업로드와 같은 쓰기 허가를 쓴다. 허가는 `MusicTransactions.write`가 잡고 놓는다(music_upload/07). 점유·해제·게이트·stuck 문장은 허가 없이 짧게 연결 하나를 빌린다. 그래서 PR-B가 한꺼번에 더 빌리는 연결은 `max-in-flight + 1`(작업 스레드 + 스케줄러)이다. 켜져 있으면 `music.write-permits + max-in-flight + 1 < Hikari 최대 연결 수`를 기동 검증에 더한다(§15).
- 업로드 커밋 뒤에 작업을 깨우지 않는다. tick 10초면 시연에 충분하고, music에 두 번째 진입점을 만들지 않는다.

**호출마다 남은 점유 시간을 본다.** 게이트(§6)는 `g.lease_until > now() + :callBudget`도 본다. `callBudget`은 그 호출의 connect + read timeout(창구는 `music.write-wait`)에 `deadline-margin`을 더한 값이다. `deadline-margin`(기본 60초)은 Hikari 연결 대기 상한([db_timeouts/01](../db_timeouts/01_connection_wait_timeout.md), 1초. 이 ADR을 쓸 때는 기본 30초)과 전이·창구 문장 상한(NSU-155)의 합보다 길다(기동 검증). 게이트 문장의 `now()`는 연결을 얻은 뒤의 DB 시각이라, 앞선 연결 대기가 길었으면 여기서 걸린다. 남은 시간이 모자라면 호출하지 않고 `NOT_COUNTED`로 해제한다(`ai_busy_until`은 그대로다). 그래서 어떤 호출도 점유가 끝난 뒤까지 이어지지 않고, 아래 식이 틀려도 정확성은 깨지지 않는다. 식은 보통의 시도가 한 점유 안에 끝나게 하는 크기 기준일 뿐이다. 호출마다의 연결 대기는 식에 넣지 않는다.

**`lease` 기동 검증**: 한 시도의 최악 시간 합보다 길어야 한다.

`source-read-timeout + 2 × (status connect+read) + 2 × (register connect+read) + max(resend-wait, 30s) + processing-poll.max × (interval + status connect+read) + music.write-wait + 30s < lease`

기본값은 30 + 6 + 126 + 30 + 96 + 3 + 30 = 321초로 10분보다 짧다. `music.write-wait`의 기본값 3초는 ADR 04 §5다. 30초 둘은 `Retry-After` 대기 상한(§8)과 DB·창구·여유 몫이다. 상태 GET은 폴링 밖에서 시도마다 최대 2번(첫 GET, timeout·`503` 뒤 GET)이다(§7).

## 6. 보내기 전 확인 (NSU-201 결정 12)

**AI 등록 경로의 모든 HTTP 호출(GET·PUT·재전송·폴링)과 입력 거절 창구 호출 직전에 SELECT 하나로 곡 행, revision, 시도 행, 동의를 함께 본다.** 행이 없으면 보내지 않는다. 한 문장은 한 스냅숏이라 모든 조건이 같은 순간에 참이었던 경우만 나간다. 두 SELECT로 나누지 않는다.

```sql
-- RegistrationSendGate.SEND (트랜잭션 밖, autocommit 한 문장)
SELECT 1
  FROM music m
  JOIN music_audio_revisions r ON r.music_id = m.id AND r.audio_revision = m.audio_revision
  JOIN music_audio_registrations g ON g.music_id = r.music_id AND g.audio_revision = r.audio_revision
 WHERE m.id = :musicId AND r.audio_revision = :audioRevision
   AND m.deleted_at IS NULL AND m.suspended_at IS NULL
   AND m.rights_basis IN ('DECLARED', 'VERIFIED')
   AND r.processing_status = 'PROCESSING'
   AND NOT EXISTS (SELECT 1 FROM music_audio_revisions a WHERE a.music_id = m.id AND a.processing_status = 'ACTIVE')
   AND g.lease_token = :token
   AND g.lease_until > now() + :callBudget
   AND m.artist_id IN (<ENABLED_ARTISTS>)
```

- PUT 직전에는 같은 조건을 `WITH prev AS (SELECT g.ai_busy_until FROM music_audio_registrations g … WHERE <위 조건> FOR UPDATE OF g) UPDATE music_audio_registrations g SET ai_busy_until = GREATEST(COALESCE(g.ai_busy_until, now()), now() + :registerCallBudget + :hold) FROM prev WHERE g.pk = … RETURNING prev.ai_busy_until AS prev, g.ai_busy_until AS marked` 한 문장(autocommit)으로 본다. 돌려받은 `prev`·`marked`는 PUT이 처리 전에 거절됐을 때 되돌리기에 쓴다(§5). 확인과 "AI가 처리 중일 수 있음" 표시가 한 문장이라, 표시 없이 나간 PUT이 없다. 여전히 문장 하나라 NSU-201 결정 12("두 SELECT로 나누지 않는다")를 지킨다. GET과 창구 직전은 위 SELECT다.
- 위 WHERE에서 `g.lease_token = :token`, `g.lease_until`, `:musicId`·`:audioRevision` 조건을 뺀 나머지가 자격 조각 `ELIGIBLE`이다. `ELIGIBLE`과 그 안의 동의 조각 `ENABLED_ARTISTS`는 `RegistrationSendGate`의 상수다. 게이트, 점유 SQL(§5), stuck SQL(§14)이 같은 `ELIGIBLE`을 붙여 쓴다. 조건 목록을 손으로 두 번 맞추지 않는다. 그래서 `DEMO_SEED`·삭제·중단 곡은 점유되지 않고, 점유 → 차단 → 해제가 tick마다 되풀이되지 않는다.
- NSU-201이 먼저 머지됐으면 상수는 `SELECT artist_id FROM ai_recommendation_enabled_artists`다. 뷰가 계정 `ACTIVE`·역할 `ARTIST`·유효한 동의·쓸 수 있는 곡 1개 이상을 본다.
- PR-B가 먼저 머지되면 상수는 fail-closed 조각 `SELECT NULL::uuid WHERE false`다. 아무것도 보내지 않는다. **두 PR 중 나중에 머지되는 쪽이** 상수를 뷰로 바꾸고 NSU-201 결정 12의 인수 기준 넷을 통합 테스트로 둔다(§19). 그래서 fail-closed 조각이 남은 채 켜지지 않는다.
- `RegistrationSendGate`는 계약 13 §10의 소스 스캔 허용 목록에 있다(NSU-201이 반영). 뷰 이름은 이 클래스에만 쓴다.
- `DEMO_SEED` 곡은 등록하지 않는다(`rights_basis` 조건). 시연 곡은 AI 생성 음원을 실제로 업로드해 채운다(2026-12-03 사용자 결정).
- 행이 없으면(동의 꺼짐, 삭제, 중단, 새 revision, 점유를 빼앗김, 남은 점유 시간 부족) 호출 0회다. 점유를 `next_attempt_at = now()`로 해제하고 실패로 세지 않는다. 조건이 다시 맞으면 다음 tick에 저절로 이어진다.
- SELECT가 실패하면(DB 오류, 문장 상한) 보내지 않는다. backoff로 연기한다.
- 경계: 확인과 HTTP 호출 사이(수 밀리초)에 커밋된 끄기는 이미 나간 요청을 막지 못한다. 그 결과는 추천 후보·재생 주소가 끈 상태를 보며 막는다(NSU-201 결정 12).
- 020 통지는 원본을 보내지 않으므로 동의 조각을 넣지 않는다. 통지 직전 확인은 `ACTIVE` ∧ 최신 revision ∧ 곡 미삭제다(§12).

## 7. 한 시도의 흐름

**한 시도 = 한 번의 점유.** 시도 안에서 PUT은 최대 2번(첫 PUT + 재전송 1번)이다. 상태 GET은 첫 GET과 timeout·`503` 뒤 GET 각 1번, 폴링 최대 `processing-poll.max`번이다. 모든 HTTP 호출과 창구 호출 앞에 §6 확인이 있다.

- "재전송 최대 1회"는 서버 협의 010(Accepted)의 규칙이다. 010은 추천 검색 실패를 다루고, Audio 오류 분류는 019 C9에서 미정이다. 010을 Audio에 시도 단위로 적용하는 것은 Backend 제안이다(Slack 확인 1번, §16 행 14). J1에 따라 시도는 backoff 간격으로 계속되므로, 한 revision의 PUT 총횟수에는 상한이 없다.

0. **점유한 행에 기록된 판정(`ai_verdict`)이 있으면 AI를 다시 부르지 않는다.** 그 판정만 다시 적용한다(`INPUT_REJECTED` → 창구, `SOURCE_CONFLICT`·`AI_DELETED`·`FAILED_FINAL` → `fail`과 그 라벨의 등록 실패 알림). AI가 한 번 준 확정 판정(입력 거절, `409 REVISION_SOURCE_CONFLICT`·`AUDIO_DELETED`, 확인된 GET `failed`·`deleted`)은 적용하기 전에 `UPDATE … SET ai_verdict, ai_verdict_reason WHERE pk AND lease_token = :token`(autocommit)으로 먼저 기록한다. 적용(창구·전이)이 잠금 대기 등으로 롤백돼도 다음 시도가 같은 원본을 다시 보내지 않는다. 기록 UPDATE가 0행이면 점유를 잃은 것이라 아무것도 하지 않는다. 기록이 실패해도(DB 오류) 적용은 기록에 기대지 않으므로 그대로 적용을 시도한다. 적용까지 실패할 때만 `BACKOFF` 연기한다. 판정은 revision과 원본에 묶이므로 지우지 않는다.
   - **경계(같은 종류 지적 두 번째, 경계로 정함)**: AI 응답을 받은 뒤 기록이 커밋되기 전(수 밀리초)에 프로세스가 죽거나, 기록과 적용이 모두 실패하면 판정이 남지 않는다. 그때 profile을 알면 다음 시도는 GET이 같은 판정을 다시 준다(PUT 0회). profile을 모르면 같은 원본을 PUT 1번 더 보내고, AI는 같은 파일에 같은 판정을 준다(추론 1번 더, 결과는 같다). 이 틈을 없애려면 파일 없이 판정을 조회하는 방법(profile 없는 조회나 요청 ID 조회)이 019에 필요하다. Slack 확인으로 올린다(§16 행 6-2). 테스트는 "`422` 수신 직후 종료 → 다음 시도 PUT 1회 더 → `FAILED`, 다른 곡 영향 없음"으로 이 경계를 고정한다. ready는 기록하지 않는다. 같은 PUT의 `200`(재사용)과 GET은 019 §1이 허용한 재확인이기 때문이다.
1. profile을 알면(앞 시도에서 받음) **상태 GET부터** 한다. 모르면 PUT부터 한다. 상태 조회에 profile이 필수인지 019가 아직 정하지 않았기 때문이다(019 §2 Backend 안은 생략 가능, AI 핸드오프 문서는 필수).
2. PUT을 처음 보내기 직전에 S3에서 원본을 읽고 크기·SHA-256을 대조한다(§8 S3 표). 재전송 때는 다시 읽지 않는다. GET만으로 끝나는 시도는 S3를 읽지 않는다.
3. GET 결과는 **profile을 지정한 조회이고 응답의 `sourceSha256`이 그 revision의 `sha256`과 같을 때만** 그대로 판정에 쓴다. ready·failed인데 SHA가 다르거나 없는 결과는 PUT 한 번이 판정한다. `deleted`는 PUT을 보내지 않고 `FAILED`다(004: deleted에는 재전송하지 않는다).
4. GET이 전송 실패(연결, timeout, `5xx`, `400`, 깨진 본문)면 이 시도에서 PUT을 보내지 않고 연기한다.
5. PUT 읽기 timeout과 `503` + `retryable=true`: profile을 알면 GET부터 한다(서버 협의 004). profile을 모르면 `resend-wait`(`503`이면 `max(resend-wait, Retry-After)`) 뒤 같은 PUT을 보낸다. 이것은 004("timeout 뒤에는 상태를 먼저 확인")의 예외이고 Backend 제안이다. profile 없이는 상태를 조회할 수 없기 때문이다. AI는 처리 중이면 `409 AUDIO_PROCESSING`(본문에 profile), 이미 ready면 `200`(재사용)을 줄 것으로 본다(Slack 확인 2번, §16 행 5).
6. `409 AUDIO_PROCESSING`이면 본문의 profile을 저장하고, `interval` 간격으로 최대 `processing-poll.max`번 GET한다. 본문에 profile이 없으면 조회할 수 없으므로 연기한다.
7. 폴링을 다 썼는데 아직 processing이면 남은 PUT 예산으로 PUT을 한 번 보낸다. AI의 stale 인수는 PUT으로만 일어나기 때문이다. AI가 stale로 판단했으면 처리를 넘겨받고, 아직 아니면 `409 AUDIO_PROCESSING`이다. 이 `409`는 다시 폴링하지 않고 연기한다. 다음 시도는 backoff 뒤라 004의 "중복 추론 방지"를 지킨다. 폴링 뒤 PUT은 019 §2("`409`면 PUT을 다시 보내지 않고 조회")와 다른 Backend 제안이다(§16 행 4).
8. 받은 profile은 연기·해제 때도 시도 행에 저장한다(`COALESCE`, 새 값이 있으면 덮는다). 다음 시도가 GET부터 할 수 있게 하기 위해서다. 연기 중의 profile은 조회용일 뿐이다. `ACTIVE` 때 남는 profile은 ready를 확정한 응답의 값이다(§10).
9. 예산은 목적별로 센다. 첫 GET 1번(`INITIAL`), timeout·`503` 뒤 GET 1번(`RECOVERY`), `409` 뒤 폴링 `processing-poll.max`번(`POLL`), PUT 2번이다. 폴링 예산은 `POLL` GET만 쓴다. 그래서 첫 GET `404` → PUT timeout → `RECOVERY` GET `processing`이면 폴링 예산이 모두 남아 있고, 첫 GET `404` → PUT `409` → `POLL` GET `processing`이면 폴링을 하나 쓴 것이다.

## 8. 응답 처리 표

`AiAudioWire`가 HTTP를 관찰로 바꾸고, `AttemptPolicy`가 행동을 정한다. "연기"는 `PROCESSING`을 유지하고 backoff 뒤 다음 시도를 뜻한다(§9). "알림"의 종류는 §14다.

**등록 PUT** (`PUT /internal/v1/audio-embeddings/{musicId}`, multipart `audioRevision`(10진수 문자열)·파일·`sourceSha256`)

| 결과 | 행동 |
|---|---|
| `201`·`200` + profile(64자 hex) | `ACTIVE`로 전이, 그 profile 저장 |
| `201`·`200`인데 profile 없음·형식 틀림 | `ACTIVE`로 전이. profile 칸을 비운다. 앞 시도의 profile은 이 응답이 확정한 profile이 아닐 수 있다(AI 생성 조건이 바뀌었을 수 있다). 그래서 통지 대기에서 빠진다(§12). 019 등록 응답 형식이 정해지면 profile·`state`를 필수로 좁힌다(§15 8) |
| `2xx`인데 본문 상한(1MiB) 초과·JSON 객체 아님 | 연기 + 설정 오류 알림. ready로 보지 않는다 |
| `2xx`인데 본문에 있는 `musicId`·`audioRevision`·`sourceSha256`·`state`가 보낸 값·`ready`와 다름 | 연기 + 설정 오류 알림. 없는 필드는 검사하지 않는다(019 §2 등록 응답 형식 미정) |
| `409 AUDIO_PROCESSING` | profile 저장 → 폴링(§7 6). profile이 없으면 연기. 폴링 뒤 PUT(§7 7)의 `409`는 연기 |
| `409 REVISION_SOURCE_CONFLICT` | `FAILED` + 등록 실패 알림. 같은 revision에 다른 원본은 015상 영구 충돌이다 |
| `409 AUDIO_DELETED` | `FAILED` + 등록 실패 알림. AI가 막은 revision은 다시 등록되지 않는다 |
| `409` 모르는 `code` | 연기 + 설정 오류 알림. 계약 밖이라 단정하지 않는다 |
| `422 INVALID_AUDIO_INPUT` + `retryable=false` | 입력 거절 창구(§11) |
| `422 INVALID_AUDIO_INPUT` + `retryable` true·없음·boolean 아님 | 연기 + 설정 오류 알림. 계약 위반이라 곡을 지우지 않는다(music_upload/05 §5) |
| `422 SOURCE_SHA_MISMATCH` | 연기 + 설정 오류 알림. Spring은 보내기 전에 SHA를 대조했으므로 전송이나 설정 문제다 |
| `422` 그 밖의 `code`(`musicId` 형식 오류 포함) | 연기 + 설정 오류 알림 |
| `400`·`401`·`403`·`413`·`415` | 이 시도에서 다시 보내지 않음, 연기 + 설정 오류 알림(J2 나) |
| `404`(경로 없음 = AI 미배포), 그 밖의 `4xx` | 연기 + 설정 오류 알림 |
| `429`·`5xx` + `retryable=true` | PUT 예산이 남았고 `Retry-After`가 없거나 30초 이하면 `max(resend-wait, Retry-After)` 뒤 재전송(`503`은 §7 5대로 profile을 알면 GET부터). 아니면 연기하고 다음 시각을 `Retry-After` 뒤 이후로 둔다. 단 `backoff.max`(1시간)를 넘지 않는다(`GREATEST(backoff, LEAST(retryAfter, backoff.max))`). AI가 보낸 값 하나로 곡이 무기한 `PROCESSING`에 남지 않게 한다(§9 "간격은 최대 1시간") |
| `429`·`503` + `retryable` false·없음 | 연기 |
| `503`을 뺀 `5xx` + `retryable` false·없음 | 연기 + 설정 오류 알림 |
| 읽기 timeout | §7 5 |
| 연결 실패(요청이 닿지 않음) | PUT 예산이 남았으면 `resend-wait` 뒤 재전송, 아니면 연기 |
| 보낸 뒤 연결 끊김(본문 전송 중·응답 전) | 읽기 timeout과 같다(§7 5). AI에 닿았을 수 있다 |
| 상태 줄·헤더를 받은 뒤 응답 본문이 끊김 | `2xx`면 위 행과 같다(본문을 다 읽어야 성공이다). `2xx`가 아니면 본문 없이 그 상태로 분류한다. 예: `401`은 설정 오류 연기, `retryable`을 못 읽은 `503`은 재전송 없이 연기, 본문을 해석할 수 없는 `409`는 미확정이라 `ai_busy_until`을 되돌리지 않는다. GET·통지도 같다 |

**상태 GET** (`(musicId, audioRevision, generationProfileSha256)` 지정)

| 결과 | 행동 |
|---|---|
| `ready` + `sourceSha256` 일치 | `ACTIVE`로 전이. 저장하는 profile은 조회에 지정한 값이다. 그 사이 AI의 현재 생성 조건이 바뀌었을 수 있는 것은 경계다(§16 행 16) |
| `ready` + `sourceSha256` 다름·없음 | PUT 한 번이 판정 |
| `processing` | 폴링(§7 6·7) |
| `failed` + `failure.kind=input` + `retryable=false` + `sourceSha256` 일치 | 입력 거절 창구(§11) |
| `failed` + 그 밖의 `kind` + `retryable=false` + `sourceSha256` 일치 | `FAILED` + 등록 실패 알림 |
| `failed` + `retryable=true` | PUT 예산 안에서 PUT |
| `failed` + `sourceSha256` 다름·없음 | PUT 한 번이 판정 |
| `deleted` | `FAILED` + 등록 실패 알림. PUT을 보내지 않는다(004) |
| `404` | PUT. 서버 협의 019 C4가 "막힌 revision도 404"로 정해지면 AI가 PUT에서 막을 것으로 본다(Slack 확인 3번) |
| `400`·`401`·`403`·`413`·`415`, `404`가 아닌 그 밖의 `4xx` | 이 시도에서 PUT 없이 연기 + 설정 오류 알림(J2) |
| 연결 실패·timeout·`5xx`·깨진 본문 | 이 시도에서 PUT 없이 연기 |

**S3 원본 읽기** (`PrivateObjectStore.read(key, expectedSize)`, 요청 단위 `source-read-timeout`)

| 결과 | 행동 |
|---|---|
| 읽음, 크기·SHA-256이 revision 기록과 같음 | `VerifiedAudio`를 만들어 PUT |
| 읽음, 크기나 SHA-256이 다름 | `FAILED` + 등록 실패 알림. 저장된 원본이 업로드한 파일이 아니다 |
| `expectedSize`보다 많이 옴 | 읽기를 멈추고 위 행과 같다 |
| 키 없음·권한 없음(`s3:ListBucket`이 없으면 키 없음도 `403`) | 연기 + 설정 오류 알림 |
| timeout | 연기 |
| 그 밖의 S3 오류 | 연기 + 설정 오류 알림 |

**020 ACTIVE 통지** (`PUT /internal/v1/audio-embeddings/{musicId}/active`, JSON `{audioRevision, generationProfileSha256}`. `audioRevision`은 JSON 정수다(서버 협의 015). 상태 GET의 쿼리 값은 10진수 문자열이다)

| 결과 | 행동 |
|---|---|
| `2xx` | `active_notified_at = now()` |
| 연결 실패·timeout·`5xx`·`429`·`404`(미구현) | backoff 뒤 sweep이 다시 보낸다. AI는 통지 전 이전 벡터를 지우지 않으므로(002) 늦어도 안전하다 |
| 그 밖의 `4xx` | backoff + 설정 오류 알림. 반복 통지는 020 §2가 허용한다 |

## 9. 포기 기준 (사용자 결정 J1 가, J2 나)

**Spring이 `FAILED`를 쓰는 때는 아래 다섯뿐이다.** 모두 "이 파일·이 revision으로는 다시 해도 결과가 같다"는 판정이다.

1. AI 입력 거절(창구, §11)
2. `409 REVISION_SOURCE_CONFLICT`
3. AI가 그 revision을 삭제됐다고 답함(PUT `409 AUDIO_DELETED`, 상태 GET `deleted`)
4. 확인된 상태 조회의 `failed` + 입력이 아닌 `kind` + `retryable=false`
5. S3 원본은 읽었는데 크기나 SHA-256이 기록과 다름

**그 밖은 모두 연기다.** 연기하면 다음과 같다.

- `PROCESSING`을 유지한다. 점유를 해제하고 `attempts`를 n = `attempts + 1`로 올린 뒤 `next_attempt_at = now() + min(backoff.base × 2^(n−1), backoff.max)`로 둔다(`BACKOFF`). 간격은 1분, 2분, 4분 … 최대 1시간이다.
- 쓰기 허가·잠금 대기 초과, 전이 트랜잭션의 DB 연결 대기 실패([db_timeouts/02](../db_timeouts/02_connection_wait_failure_state_cleanup.md) Decision 3), 계정이 `ACTIVE`가 아님(`ACCESS_DENIED`), 커밋 결과 미상, 게이트 차단은 실패로 세지 않는다(`NOT_COUNTED`). `attempts`를 그대로 두고 `next_attempt_at = now()`로 해제한다. 이 해제가 DB 연결 대기로 실패하면 `BACKOFF`로 바꾸지 않고 그 점유가 끝나기 `deadline-margin` 전까지 같은 `lease_token`으로 다시 시도한 뒤, 그래도 실패하면 lease 만료에 맡긴다. 전이 밖의 DB 문장이 연결 대기로 실패해 `process()`까지 올라온 것도 `NOT_COUNTED`다([db_timeouts/02](../db_timeouts/02_connection_wait_failure_state_cleanup.md) Decision 3). 단 PUT이 처리 전에 거절됐다는 답 뒤의 되돌리기(`restoreBusy`)는 연결 대기로 실패해도 시도를 끊지 않고 건너뛴다. AI가 준 `Retry-After`를 지키기 위해서다. AI는 같은 PUT에 `200`(재사용)을 주고 profile을 알면 GET부터 하므로 추론이 반복되지 않는다. 잠금 대기 초과는 `BusinessException(busy)`(`55P03`)다. 한 문장의 누적 대기로 난 문장 상한(`57014`)은 DB가 느린 경우와 나눌 수 없어 그 밖의 예외처럼 `BACKOFF`다(music_upload/07 §5).
- 같은 시도 안에서는 J2 응답(`400`·`401`·`403`·`413`·`415`)을 다시 보내지 않는다. 설정을 고치면 다음 시도에서 저절로 이어진다.
- 업로드(`r.created_at`) 뒤 `stuck-alert-after`(30분)가 지나도 `PROCESSING`인 곡은 곡마다 한 번 알림에 센다(§14). 한 번도 점유되지 못한 곡도 센다.

**늦은 ready**: 시간으로 `FAILED`를 쓰지 않으므로, AI가 늦게 ready가 되면 다음 시도의 GET이나 PUT(`200`)이 그대로 `ACTIVE`로 바꾼다. `FAILED`가 된 revision은 후보가 아니라 그 뒤의 ready를 보지 않는다. 019 C3의 AI 권장("늦은 ready를 자동으로 ACTIVE로 바꾸지 않음")과 충돌하지 않는다. Spring이 `ACTIVE`로 바꾸는 것은 Spring이 포기하지 않은 revision뿐이다.

**다시 볼 때: NSU-103 머지 뒤.** 3곡 한도(SSOT `AI-032`, 계약 04 §2)는 삭제하지 않은 곡을 모두 센다. 그래서 장애 동안에는 `PROCESSING` 곡도 `FAILED` 곡처럼 자리를 차지한다. 다른 점은 장애가 풀린 뒤다. `PROCESSING` 곡은 저절로 `ACTIVE`가 되고, `FAILED` 곡은 사용자가 지울 API가 없어 자리를 계속 막는다. 그래서 AI 장애나 우리 설정 오류로 곡을 `FAILED`로 굳히지 않았다. NSU-103이 곡 삭제·교체를 만들면 J1(실패 예산을 다 쓰면 `FAILED`)과 J2(`400`·`413`·`415`는 바로 `FAILED`)를 다시 정한다.

## 10. 상태 전이와 잠금

`RevisionTransitions`가 PR-B 안에서 `processing_status`를 쓰는 유일한 클래스다. 곡 표를 바꾸는 SQL은 `MusicTable`에 둔다(ADR 04 §3).

```text
activate(claimed, profile):
  MusicTransactions.write(deadline, MUSIC_UPLOAD_UNAVAILABLE, scope -> {  // 쓰기 허가는 write가 잡고 놓는다(music_upload/07)
    scope.lockArtist(claimed.artistId())          // 기존 그대로: users FOR SHARE(ACTIVE 계정만) → advisory
    AudioRegistrationTable.lockOwned(ref, token)   // SELECT 1 … WHERE pk AND lease_token = :token FOR UPDATE
                                                   // 0행이면 LEASE_LOST: 다른 작업자가 넘겨받았다 → 아무것도 바꾸지 않고 끝낸다
    MusicTable.activateRevision(musicId, rev)      // UPDATE … SET processing_status = 'ACTIVE'
                                                   //  WHERE PROCESSING ∧ 최신 revision ∧ 곡 미삭제
    1행 → AudioRegistrationTable.markActive(ref, profile)   // generation_profile_sha256 = :profile(ready를 확정한 응답의 값, 없으면 NULL),
              // attempts = 0, lease_token = NULL, lease_until = NULL, ai_busy_until = NULL, next_attempt_at = <§12>, updated_at = now()
    0행 → NOT_APPLICABLE: 시도 행의 점유만 푼다(이미 처리됐거나 새 revision이 있다). 알림 없음
  })
fail(claimed): 같은 틀. MusicTable.failRevision(musicId, rev)(SET 'FAILED', 같은 조건) 뒤 점유를 푼다
```

- 토큰은 같은지만 본다. `lease_until`은 보지 않는다. 만료됐어도 아무도 넘겨받지 않았으면 그 결과는 맞다.
- 토큰 행 `FOR UPDATE`가 점유 upsert와 줄을 세운다. 그래서 만료된 작업자의 늦은 실패가 새 작업자의 ready를 덮지 못한다.
- 잠금 순서는 ADR 04 §5(`users` → 아티스트 advisory)에 시도 행을 그 뒤에 더한 것이다. 점유 트랜잭션은 아티스트 잠금을 잡지 않으므로 순환이 없다.
- 새 `Scope` 변형을 만들지 않는다. 계정이 `ACTIVE`가 아니면 `ACCESS_DENIED` → 실패로 세지 않는 해제다. 그 곡은 자격 조각(뷰의 계정 `ACTIVE`)에서도 빠지므로 계정이 돌아올 때까지 보내지 않는다. 정지 계정의 곡은 게이트가 막아 창구까지 오지 않고 `PROCESSING`으로 남는다. 창구는 게이트 확인과 창구 호출 사이의 경쟁 경우만 처리한다(music_upload/05 §5).
- 이전 `ACTIVE`가 있는 곡(revision 2 이상)은 후보에서 빠지므로 `uk_music_audio_revisions_active`(`23505`)를 만나지 않는다. 만나면 롤백 → 해제 + `ERROR` 로그다. 인덱스가 최종 방어선이다.
- 커밋 결과 미상(`BusinessException(INTERNAL_SERVER_ERROR)`)은 실패로 세지 않는 해제다. 실제로 커밋됐다면 revision은 `ACTIVE`라 후보에서 빠지고, 시도 행도 같은 트랜잭션이라 통지 sweep이 이어받는다.

## 11. 입력 거절 창구 연결 (NSU-205, music_upload/05)

- 지우는 신호는 music_upload/05 §5와 같다. PUT의 `422 INVALID_AUDIO_INPUT` + `retryable=false`, 그리고 확인된 상태 조회(profile 지정 + `sourceSha256` 일치)의 `failed` + `failure.kind=input` + `retryable=false`다.
- 창구는 트랜잭션 밖에서 부른다. 창구 SQL(`PROCESSING`만 조건)과 PR-B 전이 SQL(`PROCESSING`·최신·미삭제·토큰)은 다른 SQL이고 둘 다 `MusicTable`에 있다.
- 순서: §6 확인(`BLOCKED`면 창구를 부르지 않고 `NOT_COUNTED` 해제) → 창구 → `AudioRegistrationRun`이 점유 해제 → 알림. 소프트 삭제라 `DELETED`여도 시도 행은 남으므로 결과 셋 모두 해제한다. `DELETED`·`KEPT`는 입력 거절 알림에 세고, `NOT_APPLICABLE`은 알림 없이 해제만 한다.
- 창구를 부르기 전에 판정을 시도 행에 기록한다(§7 0). 창구가 예외를 던지면 revision은 `PROCESSING`이고 backoff로 연기한다. 다음 점유는 AI를 부르지 않고 §6 확인 뒤 창구만 다시 부른다(music_upload/05 §6: 예외는 "다시 불러도 된다"). 그래서 확정된 입력 거절 뒤에 같은 파일을 AI에 다시 보내지 않는다.
- NSU-205(#327)가 먼저 머지돼 PR-B가 처음부터 창구를 부른다(§2 호출 지점 3). 머지 순서를 몰랐던 동안 둔 임시 구현(`FailOnlyInputRejections`, revision만 `FAILED`)은 #327 병합과 함께 지웠다(2026-12-04).
- PR-B는 `music.ai-rejection.delete-enabled`를 읽지 않는다. 설정은 창구 한 곳에 있다.
- **창구 호출 동시성**: 창구와 `RevisionTransitions`는 작업 스레드에서만 부른다. 작업 풀이 `max-in-flight`(기본 1)개라(§5), 한 서버가 동시에 쥐는 `music.write-permits`는 최대 `max-in-flight`개다(기본 4개 중 1개). 따로 묶는 장치를 두지 않는다. 허가 대기는 `music.write-wait`(3초)가 상한이고, 넘으면 창구 예외 → `BACKOFF`다. 기동 검증 `music.write-permits + max-in-flight + 1 < Hikari 최대 연결 수`(§15)와 함께, `max-in-flight`를 올릴 때는 `music.write-permits`보다 작게 둔다(업로드 몫을 남긴다. §15에 `max-in-flight < music.write-permits` 검증을 더한다).
- **남는 위험**: NSU-205 창구는 점유 토큰을 보지 않는다. 대신 창구 직전 §6 확인이 `lease_until > now() + music.write-wait + deadline-margin`을 요구한다(§5). 그 시각 전에는 아무도 이 행을 넘겨받을 수 없으므로, 창구가 자기 대기 상한 안에 끝나는 한 만료된 작업자의 창구 호출은 없다. 창구가 DB 상한을 넘겨 늦게 커밋하는 경우만 남는다. 그때도 같은 파일에 AI가 거절과 ready를 함께 준 경우라 받아들인다.

## 12. 020 ACTIVE 통지

**지금 구현하고 `notify-active.enabled`(기본 `false`)로 둔다.** 020이 Accepted가 되고 AI가 구현한 뒤 사람이 승인해 켠다.

- 통지 대기는 저장된 사실에서 끌어낸다(§4). 나중에 켜면 꺼져 있던 동안 `ACTIVE`가 된 곡도 저절로 통지된다. 따로 채울 것이 없다.
- 켜져 있으면 `activate`가 커밋한 작업 스레드가 곧바로 한 번 보낸다. 이때 `activate`는 `next_attempt_at = now() + lease`로 그 행을 잡아 둔다. 꺼져 있으면 `now()`로 둔다.
- 실패와 서버 죽음은 sweep이 복구한다. tick마다 작업 풀에 자리가 남으면 통지 대기 몇 건을 `FOR UPDATE SKIP LOCKED`로 골라 `next_attempt_at = now() + lease`로 잡은 뒤 같은 풀에 넘긴다.
- `attempts`는 `activate`에서 0이 되고 통지 backoff에 다시 쓴다.
- 보내기 직전에 `ACTIVE` ∧ 최신 revision ∧ 곡 미삭제를 SELECT 하나로 본다. 아니면 보내지 않는다. 그 곡은 통지 대기 조건에서도 빠진다.
- profile이 없는 `ACTIVE` 행은 통지 대기에서 빠진다. profile을 다시 얻는 방법은 019 확정에 달렸다(§16 행 3·6). PR-B는 revision 1만 다루므로 AI가 정리할 이전 벡터가 없어, 통지가 늦거나 빠져도 추천은 틀리지 않는다.

## 13. AI client와 요청 ID

- `HttpAudioEmbeddingClient`는 PR #321(`AiMusicSearch`)의 조립 방식을 **복사**한다. `RestClient.builder()` 직접, HTTP/1.1, `JdkClientHttpRequestFactory` 읽기 timeout, `exchange`로 본문 1MiB 상한, `code`·`requestId`·`reason` 패턴 검사, `Retry-After`는 초 수만 읽는다.
- timeout이 다른 `RestClient` 둘(등록, 상태·통지)을 둔다.
- 주소는 같은 환경 변수 `RECOMMENDATION_AI_BASE_URL`이고 속성은 `music.ai-registration.base-url`이다. PR #321 코드는 건드리지 않는다. 두 PR의 머지 순서가 묶이지 않는다.
- 겹치는 약 60줄(본문 상한 읽기, 패턴 검사)에는 `// shortcut: PR #321 AiMusicSearch와 중복이다, 두 PR 머지 뒤 global로 뺄지 본다`를 단다.
- `AiRetryPolicy`(#321)는 재사용하지 않는다. 읽기 timeout의 뜻이 다르다. 재시도 판단은 `AttemptPolicy` 하나다.
- multipart: `audioRevision`(10진수 문자열), 파일(`ByteArrayResource`, 파일 이름 고정 `"audio.mp3"`. 원래 이름은 보내지 않는다), `sourceSha256`(소문자 hex). 파트 이름은 `AiAudioWire` 상수다.
- **요청 ID(J4, 문서로 정함)**: 배경 요청에는 `X-Request-Id`를 보내지 않는다. logging/00 결정 10이 "요청 스레드 밖에서는 헤더를 보내지 않는다"로 정했고, `ExternalAccountRefreshJob`이 같은 선례다. `RequestIdInterceptor`는 결정 10대로 이 client에도 붙인다. 요청 ID가 없으면 헤더를 보내지 않으므로 해가 없다. 헤더가 없을 때 AI가 거절하지 않는지는 Slack 확인 4번(017 미결정)이다.

## 14. 로그와 운영 알림

**로그** (시도가 끝날 때 한 줄 + 3xx 이상 AI 응답마다 한 줄)

- 시도 끝 한 줄(`AudioRegistrationRun`): `musicId`, `audioRevision`, 결과 종류, `attempts`, 연기 이유 라벨.
- AI 응답 한 줄(`HttpAudioEmbeddingClient`, 3xx 이상마다 `INFO`): `musicId`, `audioRevision`, HTTP 상태, AI `code`(`[A-Z0-9_]{1,64}`)·`reason`(`[a-z0-9_]{1,64}`)·`requestId`(`[A-Za-z0-9_-]{1,64}`). 패턴에 맞지 않는 값은 `UNKNOWN`이다.
- 넣지 않는 것: AI 응답 본문, `message`, 예외 메시지(`getMessage()`), S3 키, 곡 제목, 파일 이름(logging/00 S6, `recommendation_generation/00` §7.3과 같은 방식).
- 레벨: `ACTIVE`는 `INFO`, `FAILED`·입력 거절·설정 오류 연기는 `WARN`, 그 밖의 연기는 `INFO`, 규칙 위반(`23505`)은 `ERROR`.
- 입력 거절은 music_upload/05 §10의 `WARN` 한 줄(창구 결과 포함)이다.

**알림** (`OperatorAlertSender`, operator_alert/00)

| 종류 | 언제 | 본문 라벨 |
|---|---|---|
| 입력 거절 | 창구 결과가 `DELETED`·`KEPT` | `reason` 라벨(모르면 "기타"), "곡 삭제"·"곡 유지" (music_upload/05 §10) |
| 등록 실패 | §9의 `FAILED` 2~5 | "원본 충돌"(`SOURCE_CONFLICT`), "AI에서 삭제됨"(`AI_DELETED`), "처리 실패(재시도 불가)"(`FAILED_FINAL`), "원본 무결성"(S3, 기록하지 않음). 기록된 판정을 다시 적용할 때도 `ai_verdict`로 같은 라벨을 쓴다 |
| 설정 오류 | §8의 "설정 오류 알림" 행 모두 | "요청 형식 `400`", "인증 `401`·`403`", "크기 `413`", "형식 `415`", "SHA 불일치", "계약 위반"(깨진 `2xx`, `retryable`이 틀린 `422`), "모르는 응답"(`404`·그 밖의 `4xx`·모르는 `409`·`422` `code`), "AI 내부 오류", "원본 읽기", "통지 거절"(020의 그 밖의 `4xx`) |
| 등록 지연 | 업로드 뒤 30분이 지나도 `PROCESSING`인 곡(한 번도 점유되지 못한 곡 포함) | 새로 센 곡 수 |

- 종류(표의 네 행)마다 서버당 `alert-interval`(10분)에 한 건이다. 그 사이의 사건은 라벨별로 세기만 하고, 다음 알림에 라벨별 건수("앞 알림 뒤 보내지 않은 N건")를 넣는다. 라벨이 사라지지 않는다.
- 본문에는 고정 문장, 라벨, 건수만 넣는다. `musicId` 같은 식별자는 넣지 않는다(operator_alert/00 결정 7). 곡을 찾을 때는 같은 시각의 `WARN` 로그를 본다.
- 등록 지연은 곡마다 한 번이다. tick마다 점유 **뒤에** `INSERT INTO music_audio_registrations (…, stuck_alerted_at) SELECT … FROM music_audio_revisions r … WHERE r.created_at < now() - :after AND <PROCESSING ∧ 최신 ∧ ELIGIBLE> AND NOT EXISTS (이미 `stuck_alerted_at`이 있는 시도 행) ORDER BY r.created_at LIMIT :stuckBatch(100) ON CONFLICT (music_id, audio_revision) DO UPDATE SET stuck_alerted_at = now() WHERE music_audio_registrations.stuck_alerted_at IS NULL RETURNING music_id, audio_revision` 한 문장을 돈다. 기준은 업로드 시각이라, 잠금 경합 등으로 한 번도 점유되지 못해 시도 행이 없는 곡도 센다. 새로 만든 행은 점유 없이 `next_attempt_at = r.created_at`, `attempts = 0`이라 점유 순서(§5 3)는 그대로 업로드 시각이다. 원자적이라 서버가 여럿이어도 한 곡은 한 번만 센다. 이미 알린 곡은 입력에서 빠지고 한 번에 100건까지라, 장기 장애로 대기열이 커져도 문장이 짧다. 이 문장이 실패하거나 문장 상한을 넘어도 `WARN`만 남기고 같은 tick의 점유는 이미 끝나 있다. 같은 tick에 넘은 곡은 한 알림에 건수로 묶는다. 곡 ID는 `WARN` 로그에만 남긴다.
- 보내기는 `RequestIdExecutors.wrap(new ThreadPoolExecutor(1, 1, 0, SECONDS, new ArrayBlockingQueue<>(1), daemon 스레드 팩토리, new AbortPolicy()))`에 넘기고 기다리지 않는다. 서버가 내려갈 때 `shutdownNow`다(`ExternalAccountRefreshJob`, operator_alert/00과 같다). 보내지 못하거나 맡기기가 거절되면 `WARN`만 남기고 다시 보내지 않는다(operator_alert/00 결정 6). 등록 지연은 `stuck_alerted_at`을 먼저 쓰므로 그 곡은 다시 세지 않는다. 곡 ID는 `WARN` 로그에 남아 있다.

## 15. 설정과 켜는 조건

**기동 검증** (`AiRegistrationProperties`, 오류에는 속성 이름만 넣는다)

- 모든 Duration은 양수다. `max-in-flight`와 `processing-poll.max`는 1 이상이다. `backoff.base ≤ backoff.max`다.
- `enabled=true`면 `lease`는 §5의 식보다 길다. 또 `lease > source-read-timeout + status callBudget + register callBudget`이다. 새 점유가 첫 GET, S3 읽기, 첫 PUT을 남은 시간 검사(§5)에 걸리지 않고 할 수 있어야 하기 때문이다.
- `enabled=true`면 `deadline-margin`은 Hikari `connection-timeout` + NSU-155 문장 상한보다 길다.
- 위 두 조건은 등록 작업의 시간 예산이라 꺼진 환경에서는 보지 않는다. 기존 환경의 Hikari 설정(예: `connection-timeout` 50초) 때문에 등록을 꺼 둔 앱이 기동에 실패하지 않게 한다.
- `ai-busy-hold`는 0보다 길다.
- `enabled=true`면 `music.storage.enabled=true`이고 `base-url`이 PR #321 `AiSearchProperties`와 같은 규칙(경로·쿼리 없는 http·https 주소, 포트 1~65535)을 지킨다. 빈 값은 `enabled=false`일 때만 허용한다.
- `enabled=true`면 `music.write-permits + max-in-flight + 1 < Hikari 최대 연결 수`이고, `max-in-flight < music.write-permits`다(§5·§11).
- `app.scheduling.enabled`(전역, 시드 jar가 끔)가 꺼져 있으면 tick 자체가 돌지 않는다. `@EnableScheduling`을 새로 두지 않는다.
- `notify-active.enabled`와 NSU-205의 `music.ai-rejection.delete-enabled`는 서로 독립이다.

**켜기 전에 확인하는 것** (모두 배포 설정 변경이라 사람이 승인한다)

1. 서버 협의 019가 Accepted이고 AI가 등록·상태 조회 HTTP API를 구현했다. 지금 019는 Proposed이고 업무 HTTP API가 없다.
2. IAM에 `s3:GetObject`를 `private/ai-samples/*`에만 더했다. 이용허락서·등록증 접두어에는 주지 않는다.
3. NSU-201(#330)이 머지돼 `RegistrationSendGate.ENABLED_ARTISTS`가 뷰를 읽고, §19의 NSU-201 인수 기준 넷이 통과한다. 동의한 아티스트의 곡만 실제로 등록되는지 이 테스트로 확인한다(강석윤 님 리뷰 2026-12-05).
4. `notify-active.enabled`는 020이 Accepted이고 AI가 통지를 구현한 뒤 따로 켠다.
5. AI가 `X-Request-Id` 없는 요청을 거절하지 않는다(017 미결정 9번, Slack 확인 4번). 거절하면 모든 등록이 설정 오류 연기에 머문다.
6. 파일 크기 상한의 단위(10MB와 10MiB)가 AI와 같다(019 C11·C14). AI가 더 작게 잡으면 그 사이 크기의 파일이 `413` 연기에 머문다.
7. AI가 실제 추론을 시작할 때 자기 동시 추론 수를 제한하는지, stale 판단 시간이 `ai-busy-hold` 이하인지 확인한다(019 §4·§5). Spring의 `ai_busy_until`은 stale 시간 안의 상한만 보장한다(§5).
8. 019의 등록 응답 형식(profile·`state` 필수 여부)이 정해졌고 `AiAudioWire`가 그대로 검사한다. 지금은 형식이 미정이라 profile 없는 `2xx`도 `ACTIVE`로 본다(§8). NSU-103이 revision 2 이상을 만들기 전에는 반드시 좁힌다.

**시연 전제: NSU-201 머지.** 시연 아티스트는 AI 추천을 켜고, 시연 곡은 AI 생성 음원을 실제로 업로드해 채운다. `DEMO_SEED` 곡은 등록하지 않는다. 동의 확인을 건너뛰는 설정은 만들지 않는다(2026-12-03 지휘 확인).

## 16. 서버 협의 019·020에 기대는 결정

019는 Proposed이고 "Backend 제안이나 임시값을 구현 기준으로 쓰지 않는다"고 적혀 있다. 그래서 PR-B는 제안을 `AiAudioWire`와 설정에 가두고, 019가 확정되기 전에는 켜지 않는다(§15). 확인 질문 5가지는 2026-12-03 `#p-서버간-공통협의사항`에 올렸다.

| # | PR-B 결정 | 기대는 문서·항목 | 상태 | 다르게 확정되면 |
|---|---|---|---|---|
| 1 | 등록은 `PUT /internal/v1/audio-embeddings/{musicId}`, multipart(`audioRevision` 10진수 문자열, 파일, 원본 SHA-256) | 019 §1 | 합의 원칙(세부 형식 제외) | 필드·파트 이름만 바뀌면 `AiAudioWire`만 고친다 |
| 2 | `201`·`200`을 ready로 보고 `ACTIVE` 전이를 시작한다 | 019 §1, 003 | 합의 원칙 | — |
| 3 | 성공·`409 AUDIO_PROCESSING` 본문의 `generationProfileSha256`을 저장한다 | 019 §2 등록 응답 | 제안 | 필드가 없으면 GET부터 하는 길과 통지가 빠진다. 모든 시도가 PUT부터 한다 |
| 4 | `409 AUDIO_PROCESSING`이면 PUT하지 않고 폴링. 폴링을 다 쓰면 stale 인수용 PUT 1번(§7 7) | 019 §2 처리 중, 019 §4 AI stale 5분 | 제안. 폴링 뒤 PUT은 019 §2와 다른 Backend 제안 | code가 다르면 `AiAudioWire` 매핑만 바꾼다. stale 인수 방법이 다르게 정해지면 §7 7을 고친다 |
| 5 | timeout 뒤 profile을 알면 GET 먼저, 모르면 같은 PUT 한 번 | 004(Accepted), 019 §2 | profile을 알 때는 004대로. 모를 때 PUT은 **004의 예외인 Backend 제안** | Slack 확인 2번. 같은 PUT이 중복 추론을 만들면 profile을 모를 때의 흐름을 다시 설계한다 |
| 6 | 상태 GET은 profile을 지정해서만 판정에 쓴다 | 019 §2(생략 시 목록), AI 핸드오프(필수) | 제안·불일치 | 어느 쪽이든 PR-B는 지정 조회만 쓴다. profile 없는 `ACTIVE`의 profile을 얻는 방법은 이것으로 정해진다 |
| 6-1 | 상태 응답의 `sourceSha256`·`retryable`·`failure.kind=input`으로 판정한다 | 019 §2 상태 응답 제안. AI 핸드오프의 GET 예시에는 `sourceSha256`·`retryable`이 없다 | 제안·불일치 | 이 필드가 없으면 §7 3대로 모든 GET 판정이 PUT으로 넘어간다. GET은 `ready`도 확정하지 못한다 |
| 6-2 | 결과를 모르는 PUT의 판정을 파일 없이 조회하는 방법(profile 없는 조회나 요청 ID 조회) | 019 §2(profile 생략 조회 제안), AI 핸드오프(profile 필수) | 미정 | 정해지면 §7 0의 경계(판정 기록 전 종료 시 PUT 1번 더)를 없앤다. Slack 확인으로 올린다 |
| 7 | 상태 `404`이면 PUT | 019 §2 결과 없음, **C4 미해결** | 제안·충돌 | Slack 확인 3번. AI가 PUT에서 막힌 revision을 `409 AUDIO_DELETED`로 거절하지 않으면 404 분기를 다시 정한다 |
| 8 | 입력 거절 신호 → 창구 | 019 §2 음원 거절, C9, music_upload/05 §4 | 제안 | code·kind 이름이 바뀌면 `AiAudioWire`만 고친다 |
| 9 | `ACTIVE` 커밋 뒤 `PUT …/active` `{audioRevision, generationProfileSha256}`, 반복 허용 | 020 §2 [임시], C7 | 제안 | 020이 늦게 확정되면 `notify-active.enabled=false`로 둔다 |
| 10 | 통지 전에 이전 벡터를 지우지 않는다 | 002 결정 4·5, 020 §1 | 합의 원칙 | — |
| 10-1 | 통지 실패는 backoff 뒤 같은 통지를 다시 보낸다 | 020 §2 반복 허용, 통지 실패 복구는 020에서 미합의 | 제안 | 복구 방법이 다르게 정해지면 `ActiveNotifier`만 고친다 |
| 11 | `409 REVISION_SOURCE_CONFLICT`·`409 AUDIO_DELETED`는 `FAILED` | 019 §2 등록 오류("재시도하지 않음") | 제안 | Slack 확인 5번 |
| 11-1 | `422 SOURCE_SHA_MISMATCH`는 그 시도에서 다시 보내지 않고 연기 + 알림. 다음 시도는 backoff 뒤 다시 보낸다 | 019 §2·AI 핸드오프("재시도하지 않음", "자동 재시도 금지")와 다른 **Backend 재해석**(J2와 같은 원칙) | 제안 | Slack 5번 정정 댓글로 묻는다. AI가 반대하면 이 행을 연기 + 알림 + 재전송 없음(사람이 풀 때까지)으로 바꾼다 |
| 12 | 임시 timeout·폴링·재전송 값 | 019 §4 | 임시 | 모두 설정값 + `shortcut:`. 측정 뒤 바꾼다 |
| 13 | 시간으로 `FAILED`를 쓰지 않고, `FAILED` 뒤 늦은 ready를 되살리지 않는다 | 019 C3 | 미합의 | Slack 확인 5번. NSU-103 머지 뒤 J1을 다시 본다 |
| 14 | 재전송 "최대 1회"는 시도 단위, `503` + `retryable=true` + `Retry-After` | 010(Accepted, 추천 검색 기준), 021 §2, 019 C9 | 해석은 Backend 제안 | Slack 확인 1번. revision 단위로 정해지면 `AttemptPolicy`의 예산을 시도 행에 저장한다 |
| 14-1 | `400`·`413`·`415`를 설정 오류로 보고 연기 + 알림(J2 나) | 010 상태 표는 이 코드를 "다시 보내지 않음"(파일·형식 문제)으로 분류, 019 C9 미정 | 사용자 결정(J2), 010 분류와 다름 | Slack 확인 1번. NSU-103 머지 뒤 J2와 함께 다시 본다 |
| 16 | 저장한 profile로 받은 GET `ready`를 `ACTIVE`로 확정한다. AI의 현재 생성 조건이 그 사이 바뀌었는지는 보지 않는다 | 001(생성 조건이 바뀌면 같은 원본도 다시 생성), 017 추천 후보 호환성 | **경계**(같은 종류 지적 두 번째, 경계로 정함) | 생성 조건 교체는 이 곡만의 일이 아니라, 그때 이미 `ACTIVE`인 모든 곡이 옛 profile을 가진다. 교체 절차(다시 생성, 추천 호환성)는 AI와 따로 정할 후속 협의다. 020 통지는 profile을 담아 AI가 어떤 곡이 어느 profile로 `ACTIVE`인지 안다. 교체 절차가 "Spring이 현재 조건으로 다시 등록"으로 정해지면 GET `ready` 분기에 현재 profile 비교를 더한다 |
| 15 | 파일 10MiB(10,485,760바이트) | 019 §4(Backend 신규 제안, 임시값 아님), 013(Proposed), SSOT `AI-034`(10MB), C11·C14 | 제안. **MB·MiB 단위 미합의** | 업로드 검사(ADR 04, NSU-89)가 10MiB로 막는다. AI가 10MB로 잡으면 그 사이 크기의 파일이 `413` 연기에 머문다(§15 켜기 전 6) |

## 17. 후속 이슈가 따를 규칙

| 이슈 | 따를 것 |
|---|---|
| NSU-201 | 나중에 머지되는 쪽이 `RegistrationSendGate.ENABLED_ARTISTS`를 뷰로 바꾸고 인수 기준 넷을 통합 테스트로 둔다(§6, §19). PR #321(머지됨)의 `JdbcMusicCatalog.AI_RECOMMENDATION_ENABLED_ARTISTS`도 같은 fail-closed 조각(`SELECT NULL::uuid WHERE FALSE`)이라 함께 바꾼다 |
| NSU-205 | 나중에 머지되는 쪽이 `inputRejections` 빈을 창구 호출로 바꾼다(§11). 창구 SQL과 PR-B 전이 SQL은 `MusicTable`에 따로 둔다 |
| NSU-103(삭제·교체) | 후보·게이트의 "이전 `ACTIVE`가 없는 곡" 줄을 풀고 `activate`에 이전 `ACTIVE` 처리를 넣는다. 삭제를 AI에 전하는 경로를 만든다. 머지 뒤 J1·J2를 다시 본다(§9) |
| NSU-207(곡 목록 API) | `PROCESSING`이 오래 남을 수 있다. 화면 문구는 "분석 중"이고 실패로 보이지 않는다 |
| NSU-129(시연) | 시연 서버는 NSU-201 머지 뒤 `enabled=true`로 켤지 사람이 정한다. `DEMO_SEED` 곡은 등록 대상이 아니다 |

## 18. ADR 04에 넣은 문장

#323 머지(2026-12-03) 뒤 아래 네 곳을 이 PR에서 ADR 04에 반영했다. 계약 04는 바꾸지 않는다.

| 바꿀 곳 | 내용 |
|---|---|
| §3 저장소 행 | "`PrivateObjectStore`(put·delete만) … 읽기(`GetObject`) 메서드가 없다" → "NSU-63이 `read(key, expectedSize)`를 더한다(music_upload/06 §8). IAM `s3:GetObject`는 `private/ai-samples/*`에만 준다" |
| §3 SQL 위치 | "곡 표를 바꾸는 SQL은 `MusicTable`에 둔다. AI 등록의 점유·게이트·stuck SELECT는 `AudioRegistrationTable`·`RegistrationSendGate`에 둔다(music_upload/06 §3)" |
| §4 칸 소유자 | `processing_status` 행에 "`ACTIVE`와 입력 거절이 아닌 `FAILED`는 NSU-63 PR-B(`RevisionTransitions`)" |
| §12 NSU-63 행 | "인계 포트가 없다 … 저장소 읽기 메서드와 `GetObject` 권한을 더한다"를 "music_upload/06이 등록을 맡는다"로 바꾼다. music_upload/05 §13의 창구 문장과 맞춘다 |

§4 `processing_status` 행과 §12 NSU-63 행은 NSU-205도 고친다. 나중에 머지되는 PR이 앞 PR의 문장에 자기 문장을 합친다(music_upload/05 §13과 같은 규칙).

`PrivateObjectStore`의 javadoc "읽는 메서드는 두지 않는다(ADR 04 §3)"는 구현 PR이 함께 고친다.

## 19. 테스트 기준 (Testcontainers, AI는 로컬 HTTP stub)

| 대상 | 경우 |
|---|---|
| 점유 | 두 작업자가 동시에 점유해도 전역 사용 수가 `max-in-flight`를 넘지 않는다. 점유 잠금을 못 잡은 tick은 기다리지 않고 돌아온다. 끝난 행은 자리를 잡지 않는다 |
| 점유 인수 때 판정 | 새 작업자가 만료된 행을 후보로 읽은 뒤 점유하기 전에, 옛 작업자가 같은 토큰으로 `INPUT_REJECTED`를 커밋한다(테스트가 순서를 고정). 새 작업자는 그 판정을 받아 AI 호출 0회로 창구만 부른다. profile이 없어도 PUT 0회다 |
| AI 처리 중 구간 | `max-in-flight=1`: 곡 A의 PUT이 stub에 닿은 뒤 응답만 timeout되고 RECOVERY GET도 실패하면, `ai-busy-hold` 동안 곡 B는 PUT 0회다. A 자신은 그동안에도 다시 점유돼 GET할 수 있다. hold가 지나거나 A가 끝난 답을 받으면 B를 보낸다. PUT을 보낸 직후 작업 스레드를 멈춰(해제 없음) 점유가 만료돼도 hold 동안 B는 PUT 0회다. `max-in-flight=2`: busy인 A와 새 곡 B를 한 tick에 함께 점유하고, 세 번째 곡 C는 고르지 않는다 |
| 대기 순서 | A의 아티스트 잠금을 테스트가 계속 잡아 A가 `NOT_COUNTED`로 돌아와도, 더 늦게 올린 다른 아티스트의 곡 B가 다음 tick에 점유된다. 한 번도 점유되지 못한 곡도 업로드 30분 뒤 등록 지연에 한 번 센다 |
| 남은 점유 시간 | `lease_until`이 `callBudget`보다 적게 남으면 그 호출은 0회이고 `NOT_COUNTED` 해제다. `deadline-margin = lease` 같은 설정은 기동에 실패한다 |
| 재전송 거절 | `max-in-flight=1`: 곡 A의 첫 PUT이 timeout되고 profile 없는 재전송만 `401`이면 첫 PUT이 남긴 `ai_busy_until`이 남아 그 기한까지 곡 B의 PUT은 0회다 |
| 거절된 곡이 자리 잡기 | `max-in-flight=1`, `backoff.max=5m`: 곡 A의 PUT이 매번 바로 `413`이면 `ai_busy_until`이 게이트 전 값으로 돌아가고, 곡 B는 A의 첫 거절 뒤 다음 tick에 점유돼 등록된다. GET `processing`이 늘린 뒤의 되돌리기는 0행이다 |
| 늦은 수신 | stub이 본문을 30초 늦게 받고 응답 전에 timeout, 상태 조회도 실패하면 B의 첫 PUT은 A 게이트 + register `callBudget` + hold 뒤다 |
| 판정 기록 전 종료 | profile 없는 첫 PUT이 `422 INVALID_AUDIO_INPUT`을 받은 직후 작업을 멈추면, 다음 시도는 같은 원본 PUT 1번 뒤 `FAILED`(창구)이고 그 뒤 PUT은 0회다 |
| 등록 지연 상한 | 알린 곡 1,000개가 있어도 등록 지연 문장의 입력은 새 곡뿐이고 100건 이하다. 이 문장이 실패해도 같은 tick의 점유는 된다 |
| 기록된 판정 | `422 INVALID_AUDIO_INPUT` 뒤 창구가 잠금 대기로 예외를 던지면 `ai_verdict`가 남고, 다음 시도는 AI 호출 0회로 창구만 부른다. `409 REVISION_SOURCE_CONFLICT` 뒤 `fail`이 롤백돼도 같다 |
| 창구 연결 | PUT `422 INVALID_AUDIO_INPUT` + `retryable=false`: `delete-enabled=false`면 곡을 남기고 revision `FAILED`(`KEPT`), 켜면 곡 삭제·`deleted_reason=AI_INPUT_REJECTED`(`DELETED`). 둘 다 점유 해제와 입력 거절 알림 1번. 창구가 예외를 던지면 `PROCESSING`·`BACKOFF`이고 다음 점유는 AI 호출 0회로 창구만 부른다. 점유가 만료되고 새 작업자가 넘겨받은 뒤 옛 작업자의 입력 거절은 창구 직전 확인(§6)에서 막혀 아무것도 바꾸지 않는다 |
| profile | 앞 시도의 profile P가 있고 PUT `200`에 profile이 없으면 `ACTIVE`이고 profile 칸은 비어 통지하지 않는다. GET `ready`면 조회한 profile이 남는다 |
| 정책 예산 | `processing-poll.max=1`, profile P: 첫 GET `404` → PUT `409` → POLL `processing`이면 다음은 stale 인수용 PUT이다. 첫 GET `404` → PUT timeout → RECOVERY `processing`이면 다음은 첫 POLL GET이다 |
| 점유 해제 | 모든 종료 경로(전이 둘, 창구 결과 셋, 연기, 게이트 차단, 예외) 뒤 `lease_token`이 비어 있다 |
| 토큰 펜싱 | 점유가 만료되고 새 작업자가 넘겨받은 뒤, 옛 작업자의 `fail`은 아무것도 바꾸지 않고 새 작업자의 `activate`가 이긴다 |
| 게이트 | fail-closed 조각이면 AI 호출 0회. GET과 PUT 사이에 곡을 삭제·중단하면 PUT 0회. 게이트 SELECT가 실패하면 호출 0회 |
| NSU-201 인수 기준(나중에 머지되는 PR) | (a) 켜지 않은 아티스트의 곡은 호출 0회 (b) 끈 커밋 뒤 시작한 시도는 보내지 않는다 (c) A만 자격 → 철회 → B 중단 해제 → B 호출 0회 (d) 꺼진 동안 올린 `PROCESSING` 곡은 켠 뒤 다음 시도에서 보낸다 |
| 응답 표 | §8의 행마다 한 테스트. 특히 `2xx` 깨진 본문은 `ACTIVE`가 아니다. `400`·`401`·`403`·`413`·`415`는 같은 시도에서 PUT 1회뿐이고 `PROCESSING`이다. `422 SOURCE_SHA_MISMATCH`는 `PROCESSING`이다 |
| GET 규칙 | profile을 알면 GET부터, 모르면 PUT부터. `sourceSha256`이 다른 ready는 PUT으로 판정한다. GET 전송 실패면 그 시도에 PUT 0회 |
| 재전송 예산 | 한 시도의 PUT은 2회 이하다. 폴링은 `processing-poll.max`회 이하다 |
| 포기 기준 | AI가 계속 `503`이면 `FAILED`가 되지 않고 다음 시각이 1분, 2분, 4분 … 1시간으로 늘어난다. 늦은 ready는 다음 시도에서 `ACTIVE`다. `NOT_COUNTED`(잠금 대기 초과, 전이 트랜잭션의 연결 대기 실패, 게이트 차단, 커밋 결과 미상)는 `attempts`를 바꾸지 않고 `next_attempt_at = now()`다 |
| GET 설정 오류 | profile을 아는 곡의 GET이 `401`이면 PUT 0회, `PROCESSING`, 설정 오류 알림 |
| GET `deleted` | PUT 0회, `FAILED` |
| S3 | 크기·SHA 불일치는 `FAILED`, 키 없음·timeout은 `PROCESSING`. 대조하지 않은 바이트는 보낼 수 없다(타입) |
| 창구 | 입력 거절 뒤 창구를 한 번 부르고 점유를 푼다. `NOT_APPLICABLE`이면 알림 없음. 창구 예외면 `PROCESSING`이고 다음 점유는 AI 호출 0회로 창구만 다시 부른다 |
| 등록 지연 알림 | 두 서버가 함께 돌아도 한 곡은 한 번만 센다. 동의가 꺼진 곡은 세지 않는다 |
| 알림 간격 | 종류마다 10분에 한 건이고 건수를 넘긴다. 본문에 `musicId`가 없다 |
| 통지 | 꺼져 있으면 호출 0회. 켜면 밀린 `ACTIVE`를 모두 보낸다. 실패하면 backoff 뒤 다시 보낸다. profile 없는 행은 보내지 않는다 |
| 로그 | 곡 제목, S3 키, AI 응답 본문이 어떤 로그 줄에도 없다. logging/00 S5·S6 검사가 통과한다 |
| 설정 | §15 기동 검증의 각 위반(연결 수 식, `base-url` 규칙 포함)에서 서버가 뜨지 않는다. Hikari `connection-timeout` 50초처럼 `deadline-margin` 조건을 어기는 설정에서 `enabled=false`는 뜨고 `enabled=true`는 뜨지 않는다 |
| 통지 wire | 통지 본문의 `audioRevision`이 JSON 정수다 |
| 공개 타입 | music_upload/05 §14의 공개 타입 테스트가 그대로 통과한다 |
| 마이그레이션 | CHECK 여섯이 잘못된 행을 거절한다. `ai_verdict`가 있고 reason이 없는 행은 허용하고, `ai_verdict` 없이 reason만 있는 행과 목록 밖 판정은 거절한다. revision 행을 지우면 시도 행도 지워진다 |

## 20. 계약

**계약 patch 없음.** PR-B는 공개 HTTP API를 만들거나 바꾸지 않는다. 계약 04의 `audioStatus`(`PROCESSING` AI 처리 전·중, `ACTIVE` 추천에 쓸 수 있음, `FAILED` AI 처리 실패)의 뜻은 그대로다. `PROCESSING`이 오래 남을 수 있다는 것은 계약 04 §1.1의 "AI 처리 전·중"에 들어 있다.

---

## Context

- 업로드(ADR 04, #323)는 revision을 `PROCESSING`으로 만들고 끝난다. AI에 보내고 `ACTIVE`로 바꾸는 일은 NSU-63으로 남겨 두었다(계약 04 §0).
- AI 등록 API(019)는 Proposed이고 AI 쪽 HTTP 구현이 없다. 그래서 wire 세부를 한 곳에 가두고 꺼 둔 채 만든다.
- AI 작업자 하나가 약 1.7GiB를 쓰므로 서버가 늘어도 AI 동시 처리는 늘지 않아야 한다.
- `FAILED`는 3곡 한도를 차지하고, NSU-103 전에는 사용자가 지울 수 없다.
- NSU-201 결정 12가 "동의 없이 AI로 보내지 않는다"를 전송 경로의 조건으로 정했다.

## Rationale

### 시도 기록을 새 표에 둔다

revision 행은 업로드·NSU-103·NSU-205가 함께 쓴다. 거기에 PR-B의 잦은 점유 갱신을 얹으면 그 쓰기가 곡 잠금 규칙에 묶이거나 그 규칙을 비켜 가야 한다. 새 표의 쓰기는 곡 상태가 아니므로 아티스트 잠금 없이 한 문장으로 한다. 되돌릴 때 #323 표를 ALTER하지 않는다.

### 전역 상한을 "AI가 처리 중일 수 있는 revision" 수로 센다

서버마다 작업자 하나를 두면 서버 수만큼 AI가 동시에 호출된다. 점유 수를 세면 따로 카운터를 두지 않고, 서버가 죽어도 `lease` 뒤 저절로 풀린다. Redis가 없어도 된다. 그런데 점유만 세면 응답을 못 받고 점유를 푼 곡의 추론이 AI에서 계속되는 동안 다른 곡이 나간다(설계 리뷰 지적). 그래서 그 구간을 `ai_busy_until` 한 칸으로 같은 수에 넣는다. 새 카운터나 외부 상태는 없다.

### 확정 판정은 적용 전에 기록한다

AI가 준 확정 판정을 적용하는 트랜잭션은 로컬 잠금 때문에 롤백될 수 있다. 판정을 기억하지 않으면 다음 시도가 같은 원본을 다시 보내, "다시 보내지 않는다"는 판정(019 §2, music_upload/05)을 어긴다. 개별 경로(창구 예외, 전이 롤백)를 따로 막지 않고 "확정 판정은 적용 전에 기록하고, 기록이 있으면 AI를 부르지 않는다" 한 규칙으로 막는다.

### 시간으로 포기하지 않는다 (J1 가)

AI 장애나 우리 설정 오류로 곡을 `FAILED`로 굳히지 않는다. 장애가 풀리면 늦은 ready가 저절로 `ACTIVE`가 된다. 포기는 사용자 화면 대신 운영자 알림에 드러난다. 3곡 한도(계약 04 §2)는 삭제하지 않은 곡을 모두 세므로, 장애 동안에는 두 안 모두 그 곡이 자리를 차지한다(설계 리뷰 지적으로 바로잡음).

| 관점 | 가: `PROCESSING` 유지 + 알림(채택) | 나: 실패 예산 소진 시 `FAILED` |
|---|---|---|
| 정확성 | 파일 탓이 아닌 실패를 `FAILED`로 단정하지 않는다 | AI 장애도 `FAILED`가 된다 |
| 사용자 경험 | 장애 동안 자리를 차지하고 오래 "분석 중"으로 보인다. 장애가 풀리면 저절로 `ACTIVE`가 된다 | 장애 동안 자리를 차지하는 것은 같다. 장애가 풀려도 `FAILED`가 남아, NSU-103 전에는 지울 수 없는 곡이 자리를 계속 막는다 |
| 운영 부담 | 30분 지연 알림을 보고 원인을 고친다 | 실패 곡을 손으로 풀어야 한다 |
| 성능 | 최대 1시간 간격 재시도. 차이 작음 | 시도가 끝난다 |
| 보안·메모리·확장성 | 차이 없음 | 차이 없음 |
| 구현량 | 비슷하다 | 실패 예산 칸 하나 |

### 설정 오류 응답을 연기한다 (J2 나)

`400`·`401`·`403`·`413`·`415`는 대부분 우리 설정이나 배포 불일치다. 곡을 `FAILED`로 두면 고친 뒤에도 그 곡을 되살릴 수 없다. 같은 시도에서 다시 보내지 않으므로 010의 "다시 보내지 않음"은 시도 단위로 지킨다.

### SHA 불일치(`422 SOURCE_SHA_MISMATCH`)를 연기한다

Spring은 보내기 전에 저장된 원본의 크기·SHA를 기록과 대조한다. 그래도 AI가 불일치를 말하면 파일이 아니라 전송이나 설정 문제다. J2와 같은 원칙으로 연기 + 알림이다. 저장된 원본 자체가 기록과 다를 때만 `FAILED`다(§9 5).

### 상태 GET을 그대로 믿는 조건을 하나로 둔다

profile을 지정하지 않은 조회나 SHA가 다른 결과에는 이전 profile·다른 원본의 결과가 섞일 수 있다. 확인할 수 없으면 PUT 한 번이 판정한다. AI는 같은 PUT에 재사용(`200`)이나 처리 중(`409`)을 주므로 추론이 반복되지 않는다. 입력 거절 신호의 조건(music_upload/05 §5)과 같은 규칙이다.

### 보내기 전 확인을 호출마다 한다

점유 때만 보면 S3를 읽는 동안이나 재전송 사이에 동의를 끈 경우를 막지 못한다(심판 공통 지적 1). 호출 직전 SELECT 하나가 NSU-201 결정 12의 "모든 시도 직전"을 지킨다.

### 배경 요청에 요청 ID를 만들지 않는다 (J4)

logging/00 결정 10이 정한 대로다. 새 public 메서드를 더하면 확정된 logging/00을 넓혀야 한다. 로그는 `musicId`·`audioRevision`으로 이을 수 있다.

## Synthesis decision

- `/pstack:architect`(checkpoint)로 구조가 다른 두 후보를 만들었다. 후보 1은 공개 인터페이스를 가장 작게, 후보 2는 데이터 모델과 소유권을 먼저 정했다.
- 교차 심판은 **Codex**(gpt-6.2-astra high, `arena-judge.sh`, exit 0)다. 후보를 A(=1)·B(=2)로 가렸다.
- 점수는 A 19/30, B 18/30이다. 심판은 B를 기반으로 권했다. A의 약점(전역 동시성, revision 행 공유 쓰기)은 고치면 점유 설계가 바뀌고, B에는 동의 재검사와 복구 정책을 넣을 실행 지점이 이미 있기 때문이다.
- B에 붙인 것:
  - G1 재점유는 상태 GET부터(A). grill에서 "profile을 알 때만 GET, 모르면 PUT"과 "지정 조회 + SHA 일치일 때만 그대로 판정"으로 다듬었다(§7).
  - G2 최종 전이는 `MusicTable` SQL + 같은 트랜잭션의 토큰 확인(A, 심판 공통 2). 토큰 행 `FOR UPDATE`로 정했다(§10).
  - G3 보내기 전 확인(NSU-201 결정 12, 심판 공통 1). `to_regclass`로 뷰를 찾는 방식 대신 상수 조각 하나와 "나중 PR이 바꾼다" 규칙으로 정했다(§6).
  - G4 모든 종료 경로에서 점유 해제, 끝난 행은 자리를 잡지 않음(심판 B③).
  - G5 점유는 `pg_try_advisory_xact_lock`(심판 B③).
  - G6 응답 판정 보강(심판 B①, 공통 3). profile 없는 ready는 `ACTIVE`로 쓰고 통지에서 빠진다로 바꿨다(§12, §16 행 6).
  - G7 S5 준수(심판 A③). 작업마다 새 요청 ID를 두는 부분은 J4로 뺐다(§13).
- 심판의 접붙이기 3(실패 예산을 저장하고 다 쓰면 `FAILED`)은 사용자 결정 J1 가로 따르지 않았다. 심판의 접붙이기 2 중 "시스템 실패 정리에 계정 상태 무관 잠금"도 따르지 않았다(Rejected Alternatives).
- 판단 항목 J1·J2는 2026-12-03 사용자가 정했다(지휘 세션 전달). J3(010 "최대 1회"의 범위)은 Backend 제안(시도 단위)으로 적고 AI 담당에게 물었다. J4는 logging/00으로 정했다.

## Consequences

- 새 public 타입이 없다. music 밖에서 보이는 변화는 설정 파일과 마이그레이션 하나다.
- `PROCESSING`이 오래 남을 수 있다. 화면은 실패로 보이지 않는다. 운영자는 30분 지연 알림과 설정 오류 알림으로 안다.
- 019·020이 다르게 확정되면 대부분 `AiAudioWire`와 설정만 고친다. 뜻이 바뀌는 경우(§16 행 5·7·14)만 `AttemptPolicy`와 이 문서를 함께 고친다.
- 2026-12-03에 올린 Slack 확인 글의 5번은 `422 SOURCE_SHA_MISMATCH`를 "분명한 거절"(`FAILED`)로 적었다. 이 ADR은 연기 + 알림이다. 지휘 세션에 정정 글을 요청한다.
- 겹치는 HTTP 코드 약 60줄이 PR #321과 중복이다(`shortcut:`).
- 서버 S3 권한이 `GetObject` 하나 넓어진다(`private/ai-samples/*`만).
- 등록 한 건이 서버 메모리를 최대 10MiB 쓴다. 서버당 동시 작업 수는 `max-in-flight`(기본 1)다.

## Excluded

- revision 2 이상(원본 교체)의 등록과 이전 `ACTIVE` 처리: NSU-103.
- 곡 삭제를 AI에 전하는 `DELETE`: NSU-103.
- 업로드 커밋 뒤 바로 깨우기: tick 10초면 충분하다.
- 등록 상태를 화면에 더 자세히 보이는 API: 계약 04의 `audioStatus`로 충분하다.
- 실패 곡을 다시 등록하는 운영 도구: NSU-103 뒤 J1·J2와 함께 다시 본다.
- 외부 공개 API 검토: AI 서버는 우리 서버라 `public-api-scout` 대상이 아니다.

## Reused

- `MusicTransactions.write`(쓰기 허가 포함, music_upload/07), `Scope.lockArtist`, `MusicTable`(ADR 04).
- `PrivateObjectStore`/`S3PrivateObjectStore`(메서드 하나 추가).
- `OperatorAlertSender`(operator_alert/00), `RequestIdExecutors.wrap`(logging/00 S5), `RequestIdInterceptor`(logging/00 결정 10).
- `SchedulingConfig`의 `@EnableScheduling`과 `app.scheduling.enabled`.
- PR #321 `AiMusicSearch`의 client 조립 방식(복사, 위 이유).
- `AiInputRejections`(music_upload/05), NSU-201 공개 뷰 `ai_recommendation_enabled_artists`.
- `ErrorCode.MUSIC_UPLOAD_UNAVAILABLE`(잠금 대기 초과, HTTP 응답이 되지 않는다).

## Rejected Alternatives

| 안 | 버린 이유 |
|---|---|
| revision 행에 시도 칸 추가(후보 1) | 업로드·NSU-103·NSU-205가 쓰는 행에 잦은 점유 갱신이 섞인다. 되돌릴 때 #323 표를 ALTER한다. 서버마다 작업자를 두면 AI 동시 호출이 서버 수만큼 는다 |
| 계정 상태와 무관한 잠금 변형(후보 1, 심판 접붙이기 2 일부) | 후보·게이트가 계정 `ACTIVE`를 요구하므로 PR-B는 정지 계정의 곡을 보내지 않고 창구에도 넘기지 않는다. 창구는 확인과 호출 사이의 경쟁 경우만 처리한다(music_upload/05 §5) |
| 새 시도를 항상 PUT부터(후보 2 원안) | 입력 거절 뒤 로컬 커밋 전에 죽으면 금지된 PUT을 되풀이한다(심판 B②). G1으로 대체했다 |
| music 밖 모듈 + public 쓰기 창구 | 곡 쓰기 규칙을 밖으로 연다. 두 후보 모두 버렸다 |
| Redis 실행 잠금 | DB 점유로 충분하고, Redis 장애가 등록을 멈춘다 |
| 시간 기준 일괄 포기, 실패 예산 소진 시 `FAILED`(J1 나·다) | 사용자 결정 J1 가. NSU-103 뒤 다시 본다 |
| `400`·`413`·`415` 즉시 `FAILED`(J2 가) | 사용자 결정 J2 나. 설정을 고쳐도 `FAILED` 곡이 남아 자리를 계속 막는다 |
| 배경 작업용 새 요청 ID 메서드(J4) | 확정된 logging/00을 넓힌다. 로그는 곡 ID로 잇는다 |
| `to_regclass`로 뷰 유무를 실행 중에 보기 | 조각이 실행 환경에 따라 달라진다. 상수 하나와 "나중 PR이 바꾼다" 규칙이 더 단순하다 |
| PR #321 client 공유 | 두 PR의 머지 순서가 묶인다. timeout과 재시도 뜻도 다르다 |
| S3 스트리밍 전송 | 재전송 때 다시 읽어야 하고, 보내기 전에 SHA를 대조할 수 없다. 10MiB × 1이라 메모리 방식으로 충분하다 |

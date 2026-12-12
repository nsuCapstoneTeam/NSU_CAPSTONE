# ADR: 곡 쓰기 허가는 트랜잭션이 끝나면 놓고, 잠금 대기 상한은 본문 첫 문장부터 건다

- 상태: **Proposed** (설계 리뷰 4회 완료(마지막 approve), 2026-12-05 사용자 구현 시작 승인. PR 리뷰에서 확정)
- 결정일: **2026-12-05** (김동엽, NSU-209 설계 세션 design-nsu-209)
- 관련: [music_upload/04](./04_music_upload_write_path.md) §5·§6·§8, [music_upload/05](./05_audio_validation_split_and_ai_rejection.md) §5·§6·§14, [music_upload/06](./06_ai_audio_registration.md) §3·§5·§10·§11·§15, [db_timeouts/00](../db_timeouts/00_statement_and_socket_timeout.md), NSU-209(GitHub #333)·205·63·103

---

## 1. 결정 요약

**쓰기 허가는 `MusicTransactions.write`가 잡고 놓는다. 허가는 트랜잭션 직전에 잡고, 커밋이나 롤백이 끝나 DB 연결을 돌려준 뒤 놓는다. S3 객체 삭제는 허가를 놓은 뒤에 한다. `write`는 본문을 시작하기 전에 `lock_timeout`을 마감까지 남은 시간으로 건다.**

이 결정이 고치는 결함은 두 가지다. NSU-205 PR 리뷰에서 찾았고, 그 PR에서는 고치지 않기로 한 한계다(ADR 05 §6).

1. 커밋·롤백 뒤 S3 삭제(호출마다 상한 15초) 동안 DB 연결은 이미 놓았는데 쓰기 허가는 잡고 있다. 그동안 다른 곡 쓰기는 허가를 못 받고 마감(3초) 뒤 `503`이다.
2. AI 거절 창구의 소유자 조회는 잠금 대기 상한을 걸기 전에 돈다. `music` 표가 배타 잠금이면 문장 상한 `statement_timeout` 10초까지 연결과 허가를 잡고, `MUSIC_UPLOAD_UNAVAILABLE`이 아닌 예외로 끝난다.

| 결정 | 내용 |
|---|---|
| D1 허가 소유 | `write`가 허가를 잡고 놓는다(A안). 호출자 넷(업로드, 등록 정보 제출, AI 거절 창구, 상태 전이)은 허가를 다루지 않는다 |
| D2 잠금 전 문장의 대기 상한 | `write`가 본문 앞에서 `lock_timeout`을 남은 시간으로 건다(a안). 곡 쓰기 트랜잭션의 모든 잠금 시도가 대기 상한(마지막으로 건 값)을 가진다. 마감 하나로 묶는 것은 허가 대기와 잠금 메서드·잠금 전 문장의 잠금 시도이고, 트랜잭션 전체 시간이 아니다(§5 보장 범위) |
| D5 `music.write-wait` 범위 | 1ms 이상 5초(db_timeouts/00의 잠금 대기 최댓값) 이하가 아니면 서버 시작을 막는다. 그래서 잠금 시도 하나의 대기는 `statement_timeout`(10초)보다 짧다 |
| D3 연결 반납 시점 | `commit()`·`rollback()`이 돌아올 때 연결은 이미 풀에 있다(`JpaTransactionManager`, OSIV 꺼짐). 허가를 놓을 때 곡 쓰기가 잡은 연결은 없다. 테스트로 고정한다 |
| D4 응답 시간 상한과 기동 검증 | 바뀌지 않는다. 응답 시간 상한 141초와 연결 수 기동 검증은 그대로다 |

- 바뀌지 않는 것: HTTP 응답과 오류 코드(`docs/api` 변경 없음), 삭제 대상과 조건(ADR 04 §6 표), `AiInputRejections.reject(UUID, long)` → `Outcome`, `write`·`writePermit`의 시그니처, 허가 수 기본값(4)과 마감(3초).
- Flyway 마이그레이션과 새 운영 코드 파일은 없다.

## 2. 사용 모습 (호출자 시점)

지금은 호출자가 허가를 잡고 `write`를 부른다. 허가는 `write`가 객체까지 지우고 돌아온 뒤에 놓인다.

```java
// 지금: MusicUploads.receive
Deadline deadline = Deadline.in(writeWait);
try (MusicRequestSlots.Slot _ = slots.writePermit(deadline, ErrorCode.MUSIC_UPLOAD_UNAVAILABLE)) {
    return store(artistId, form, measured, deadline); // 23505 재판정까지 write 두 번을 허가 하나로
}
```

바꾼 뒤에는 호출자가 마감만 정한다. 허가, 트랜잭션, 삭제의 순서는 `write`가 맡는다.

```java
// 바꾼 뒤: MusicUploads.receive
// 쓰기 허가, 잠금, 재판정이 마감 하나를 나눠 쓴다
return store(artistId, form, measured, Deadline.in(writeWait));

// 바꾼 뒤: AiInputRejections.reject (공개 시그니처 그대로)
Deadline deadline = Deadline.in(writeWait);
Judgement judgement;
try {
    judgement = transactions.write(
            deadline, ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> apply(scope, musicId, audioRevision));
} catch (RuntimeException e) {
    log.warn("AI 입력 거절을 끝내지 못했다: musicId={}, audioRevision={}", musicId, audioRevision);
    throw e;
}
```

| 호출자 | 지금 | 바꾼 뒤 |
|---|---|---|
| `MusicUploads.receive` | 허가 try-with-resources 안에서 `store`(23505 재판정 포함) | `store`만 부른다. 재판정은 새 `write`라 허가를 다시 받는다 |
| `CopyrightRegistrations.receive` | 허가 try-with-resources 안에서 `save`, `DuplicateKeyException` → `409` | 허가 블록만 뺀다. `DuplicateKeyException` 처리는 그대로 |
| `AiInputRejections.reject` | `requireNoOuterTransaction()` → 허가 → `write` | `write`만 부른다. 바깥 트랜잭션 검사는 `write`가 허가 전에 한다 |
| `RevisionTransitions`(PR #335) | 허가 → `write` | `write`만 부른다 |
| `DemoMusicSeed`(시드 jar) | 허가 없이 `write` | 코드는 그대로다. `write`가 허가를 잡는다 |

## 3. 동작 순서

| 순서 | 하는 일 | 쓰기 허가 | DB 연결 | 대기 상한 |
|---|---|---|---|---|
| 1 | 바깥 트랜잭션이 있으면 `IllegalStateException` | 없음 | 없음 | 기다리지 않는다 |
| 2 | 허가를 기다린다 | 잡음 | 없음 | 마감까지 남은 시간. 넘으면 `BusinessException(busy)` |
| 3 | `getTransaction` | 잡음 | 빌림 | Hikari `connectionTimeout`(마감 밖). 넘으면 `503 SERVER_BUSY`([db_timeouts/03](../db_timeouts/03_connection_wait_response.md), 2026-12-09. 그 전에는 경로별 `503`, ADR 04 §5) |
| 4 | 수명 상한(`transaction_timeout`)을 확인해 걸고, `lock_timeout`을 남은 시간으로 건다. 남은 시간이 없으면 본문을 시작하지 않고 `busy` | 잡음 | 잡음 | 없음(잠금을 잡지 않는 문장) |
| 5 | 본문. 잠금 메서드는 잠금 문장마다 `lock_timeout`을 남은 시간으로 다시 건다 | 잡음 | 잡음 | 잠금 시도마다 남은 시간 |
| 6 | 커밋 또는 롤백. 돌아올 때 연결은 풀에 있다(D3) | 잡음 | 돌려줌 | 트랜잭션 전체는 `transaction_timeout` |
| 7 | 잠금 증표를 만료시키고 허가를 놓는다 | 놓음 | 없음 | |
| 8 | 6의 결과가 정한 키를 지운다(아래 표) | 없음 | 없음 | `DeleteObjects` 호출마다 `apiCallTimeout`(15초) |
| 9 | 본문 결과를 돌려주거나 6에서 정한 예외를 던진다 | 없음 | 없음 | |

지울 키는 6의 결과가 정한다. 대상과 조건은 ADR 04 §6 표와 같고, 지우는 때만 허가를 놓은 뒤로 옮긴다.

| 6의 결과 | 지우는 키 | 던지는 것 |
|---|---|---|
| 본문이나 `set_config`가 던짐(COMMIT을 보낸 적 없음). 롤백이 실패해도 같다 | `created` | 원래 예외(`55P03`이면 `busy`) |
| 커밋 실패, RolledBack | `created` | 원래 예외 |
| 커밋 실패, Unknown | 없음. 객체를 남긴다(ERROR 한 줄) | `500` |
| 커밋 성공 | `deleteAfterCommit` | 없음(본문 결과) |
| 허가 대기 초과, 바깥 트랜잭션, `getTransaction` 실패 | 없음. 삭제를 부르지 않는다 | 각 예외 |

`write`의 모양(구현이 따를 스케치):

```java
<T> T write(Deadline deadline, ErrorCode busy, Function<Scope, T> body) {
    requireNoOuterTransaction(); // 기다리기 전에 호출자 버그를 드러낸다
    Scope scope = new Scope(deadline, busy);
    try {
        try (MusicRequestSlots.Slot permit = slots.writePermit(deadline, busy)) {
            try {
                TransactionStatus status = transactionManager.getTransaction(new DefaultTransactionDefinition());
                return finish(status, scope, body); // 커밋·롤백까지 하고, 지울 목록을 scope에 정해 둔다
            } finally {
                scope.expireLocks(); // 허가를 놓기 전에 잠금 증표를 무효로 한다
            }
        } // 여기서 허가를 놓는다
    } finally {
        scope.deleteSettledObjects(); // 연결과 허가를 놓은 뒤. 목록을 정한 경로만 부른다(빈 목록도 지금처럼 넘긴다)
    }
}
```

- `finish`는 지금 `deleteObjects(...)`를 부르는 세 자리에서 지우지 않고 지울 목록만 정한다. 롤백 경로는 `rollback()`을 부르기 전에 정한다. 그래야 `rollback()`이 `Error`를 던져도 지금처럼 지운다.
- 삭제를 부르는 경로와 목록은 지금과 같다. 지금 빈 목록으로 부르는 경로(롤백, 커밋 성공)는 그대로 부르고, 부르지 않는 경로(Unknown, 트랜잭션 시작 전 실패)는 새로 부르지 않는다. 기존 테스트의 삭제 단언이 그대로 통과해야 한다.
- 예외 변환(`55P03` → `busy`, Unknown → `500`)과 삭제 실패 처리(키마다 WARN, 결과는 그대로)는 바꾸지 않는다.
- `scope.limitLockWait()`는 `finish`에서 `limitLifetime()` 다음, `body.apply` 앞에서 부른다(D2).
- 메서드 이름(`deleteSettledObjects` 등)은 구현 세션이 정한다. 위 순서와 두 표가 계약이다.

## 4. D1 쓰기 허가를 누가 잡고 놓나

- A. `write`가 허가를 잡고 놓는다. 호출자는 허가를 다루지 않는다.
- B. `write`가 결과와 "지울 키"를 돌려주고, 호출자가 허가를 놓은 뒤 지운다.
- C. 호출자가 잡은 허가를 `write`에 넘기고, `write`가 트랜잭션 끝에 놓는다(`Slot.close`를 멱등으로).

| 관점 | A. `write`가 소유 | B. 호출자가 놓고 지움 | C. 허가를 넘겨 `write`가 놓음 |
|---|---|---|---|
| 정확성 | 순서(허가 → 연결 → 커밋·롤백 → 허가 반납 → 삭제)가 한 곳에 있다. 시드와 테스트 도우미의 `write`도 허가를 받아, 불변식이 모든 곡 쓰기에 걸린다 | 네 호출자가 같은 순서를 각자 지켜야 한다. 실패 경로의 `created`를 넘기려면 예외에 키를 실어야 하고, Unknown이면 지우지 않는 규칙도 호출자로 퍼진다 | 호출자의 try-with-resources와 `write`가 같은 허가를 두 번 놓는다. 지금 `Slot`은 `semaphore::release`라 두 번 놓으면 허가가 설정보다 늘어 불변식이 조용히 깨진다. 멱등으로 바꿔도 재판정은 첫 `write`가 놓은 허가 없이 돈다 |
| 보안 | 커밋되지 않은 원본·서류를 바로 지우는 규칙(계약 [04](../../api/04_music.md) §2.4·§3.2)을 지키는 곳이 지금처럼 `write` 하나다 | 호출자가 삭제를 빠뜨리면 서류가 남는다. 새 호출자마다 같은 위험이 생긴다 | A와 같다(삭제는 `write`) |
| 성능(응답 시간·허가 대기·연결 점유·S3 호출) | 허가를 트랜잭션 동안만 잡는다. 삭제 동안 다른 곡 쓰기가 허가를 받는다. 요청자의 응답 시간, 연결 점유, S3 호출 수는 같다. 재판정은 허가를 한 번 더 기다린다(남은 시간 안, 비어 있으면 바로) | 바르게 구현하면 A와 같다 | 첫 트랜잭션은 A와 같다. 재판정의 허가는 호출자 구현에 달렸다 |
| 메모리 | 차이 없음(지울 키 목록을 지금처럼 `Scope`가 든다) | 차이 없음(키 목록을 결과에 담는다) | 차이 없음(`Slot`에 놓았는지 표시 하나) |
| 확장성 | 새 호출자(NSU-103 정리 작업 등)가 `write`만 부르면 허가와 순서를 지킨다 | 새 호출자마다 반납·삭제 순서를 다시 쓴다 | 새 호출자마다 허가를 잡아 넘긴다 |
| 운영 부담 | 허가·연결·삭제를 한 클래스에서 본다. 로그 변경 없음 | 네 곳을 맞춰 봐야 한다 | 두 번 반납으로 허가 수가 어긋나면 원인을 찾기 어렵다 |
| 사용자 경험 | 차이 없음(세 안 모두 삭제 중인 요청이 다른 곡 쓰기를 `503`으로 만들지 않는다) | 차이 없음 | 차이 없음 |
| 구현량 | `MusicTransactions` 안 순서 변경. 호출자 넷의 허가 코드가 빠진다. 생성자 인자가 바뀌어 테스트 생성 자리를 고친다(§8) | `write` 반환 타입 변경, 호출자 넷에 반납·삭제 코드 추가 | `Slot` 멱등화, `write` 인자 추가, 호출자 넷 수정 |

**A안을 고른다.**

- 정확성: 허가·트랜잭션·삭제 순서가 한 곳에 모인다. 허가 없이 도는 곡 쓰기(시드, 테스트 도우미)도 없어진다.
- 보안: 실명 서류를 지우는 책임이 호출자로 흩어지지 않는다.
- 확장성: 새 호출자가 순서를 몰라도 된다.
- 성능과 사용자 경험은 세 안이 같아 승부를 가르지 않는다. 구현량은 A가 가장 작지만 고른 이유가 아니다.

A안에서 함께 정한 것:

- **허가는 바깥 트랜잭션 검사 뒤, `getTransaction` 앞에서 잡는다.** 연결을 먼저 빌리고 허가를 기다리면, 기다리는 스레드가 연결을 잡고 있어 곡 쓰기 연결 수가 허가 수를 넘는다.
- **허가는 `commit()`·`rollback()`이 돌아온 뒤 놓는다.** 트랜잭션 동기화(`afterCompletion`)에서 놓으면 연결을 돌려주기 전이라 불변식이 잠깐 깨진다(Rejected Alternatives).
- **23505 재판정(업로드)**: 지금은 허가 하나로 트랜잭션 두 번을 돈다. 바꾼 뒤에는 첫 `write`가 롤백하고 올린 객체를 지운 뒤 `DuplicateKeyException`을 던진다. 재판정 `write`는 허가를 다시 받는다. 허가 대기도 같은 마감의 남은 시간만 쓴다. 이 경로는 잠금을 거치지 않은 쓰기와 경합할 때만 생긴다(ADR 04 §5). 그때 허가가 다 찼으면 `503`일 수 있다. 재판정은 지금도 연결과 잠금을 새로 기다리므로, 더해지는 것은 허가 대기 하나다.
- **등록 정보 제출의 `DuplicateKeyException`**: `write`가 롤백하고, 허가를 놓고, 올린 등록증을 지운 뒤 던진다. 호출자는 지금처럼 `409 COPYRIGHT_REGISTRATION_ALREADY_USED`로 바꾼다.
- **`AiInputRejections`의 중복 검사를 뺀다.** `write`가 허가를 기다리기 전에 바깥 트랜잭션을 검사한다. 그래서 "허가가 다 차 있어도 바깥 트랜잭션이면 기다리지 않고 `IllegalStateException`"(기존 테스트)이 그대로다. 이 성질이 업로드와 등록 정보 제출에도 생긴다.

**허가를 놓은 뒤 지워도 되는 이유**

- 지울 키는 커밋이나 롤백 뒤 쓰이지 않는 키다(2026-12-05 설계 리뷰에서 고침). `created`는 롤백으로 행이 남지 않은 키다. 등록증 재제출의 `deleteAfterCommit`은 커밋으로 새 키로 바뀐 이전 키다. AI 거절의 `deleteAfterCommit`은 소프트 삭제한 곡(`deleted_at`)의 revision·이용허락서 행이 계속 가리키지만, 그 곡은 삭제됐고 같은 키를 새 쓰기가 쓰지 않는다. 이 성질은 지금도 같고 허가를 놓는 시점과 상관없다.
- 키는 요청·파일마다 새로 만든 UUID다(ADR 04 §6 "키를 소유하는 규칙"). 다른 쓰기가 같은 키를 쓰지 않으므로, 삭제가 다른 트랜잭션과 겹쳐도 남의 객체를 지우지 않는다.
- 허가 수가 2 이상이면 지금도 한 요청의 삭제와 다른 요청의 트랜잭션이 겹친다. 허가는 연결 수를 묶는 장치였고, 삭제와 쓰기의 순서를 정하지 않았다.
- Unknown은 지금처럼 지우지 않는다. 커밋됐다면 행이 그 키를 가리키기 때문이다.

## 5. D2 잠금 전 문장의 대기 상한

AI 거절 본문의 첫 문장 `table.findArtistId(musicId)`는 잠금 메서드보다 앞이다. `lock_timeout`은 잠금 메서드 안(`Scope.limitLockWait`)에서만 걸리므로, 이 문장의 잠금 대기에는 상한이 없다. `music`에 `ACCESS EXCLUSIVE` 잠금(스키마 변경 등)이 걸리면 문장 상한 `statement_timeout` 10초까지 기다리고 SQLState `57014`로 끝난다.

- a. `write`가 본문 앞에서 `lock_timeout`을 남은 시간으로 건다(모든 본문).
- b. `Scope`의 잠금 대기 상한 메서드를 열고, `AiInputRejections`가 `findArtistId` 앞에서 부른다.
- c. `Scope`에 "곡 주인을 찾아 잠그는" 메서드를 둔다.

| 관점 | a. `write`가 본문 앞에서 건다 | b. 호출자가 연 메서드를 부른다 | c. `Scope`가 주인 조회와 잠금을 함께 |
|---|---|---|---|
| 정확성 | 모든 본문의 첫 문장부터 잠금 대기가 마감 안에서 끝난다. 잠금 전 조회를 새로 넣는 본문도 따로 지킬 것이 없다 | AI 거절만 고쳐진다. 잠금 전 문장을 넣는 다음 호출자가 잊을 수 있다 | AI 거절은 고쳐지지만 `music` 표 SQL이 `MusicTable` 밖(`Scope`)에 생긴다. "SQL은 `MusicTable` 한 곳"(ADR 04 Synthesis decision)과 `MusicTableSqlScanTest`에 어긋난다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능(응답 시간·허가 대기·연결 점유·S3 호출) | `write`마다 `set_config` 왕복 1번이 는다(같은 연결). 배타 잠금 때 연결·허가 점유가 10초에서 남은 시간(3초 이하)으로 준다. S3 호출은 차이 없음 | AI 거절에만 왕복 1번. 점유가 주는 것도 AI 거절뿐 | b와 같다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 본문이 늘어도 규칙이 한 곳이다 | 호출자마다 기억해야 한다 | 잠금 전 조회가 생길 때마다 `Scope` 메서드가 는다 |
| 운영 부담 | 잠금 대기 초과가 어느 본문에서 나든 `55P03` → 경로별 `busy` 하나로 보인다 | 다른 본문의 잠금 전 문장은 여전히 `57014`로 끝날 수 있다 | b와 같다 |
| 사용자 경험 | 차이 없음(HTTP 경로의 본문은 첫 문장이 잠금 메서드라 지금도 상한 안이다. AI 거절은 HTTP 응답이 없다) | 차이 없음 | 차이 없음 |
| 구현량 | `finish`에 한 줄. 기존 메서드의 SQL을 그대로 써서 `DatabaseTimeoutRules` 검사가 바뀌지 않는다 | `limitLockWait` 접근 수준 변경과 호출 한 줄 | 새 메서드, SQL 이동, 스캔 테스트 예외 |

**a안을 고른다.**

- 정확성·확장성: "곡 쓰기 트랜잭션의 모든 문장은 잠금 대기 상한을 가진다"가 본문 모양과 상관없이 성립한다.
- 운영 부담: 잠금 대기 초과가 어느 경로든 같은 `busy`로 끝난다.
- 성능 비용은 `write`마다 왕복 1번이다. `write`는 지금도 수명 상한 확인(`limitLifetime`, 1~2번)과 잠금 문장마다 거는 `set_config`로 같은 종류의 짧은 문장을 보낸다.

경계:

- 잠금 메서드 앞의 문장은 본문을 시작할 때의 남은 시간을 상한으로 쓴다. 지금 그런 문장은 `findArtistId` 하나다.
- 잠금 메서드 뒤의 문장은 마지막으로 건 값을 쓴다(지금과 같다). 문장마다 다시 걸지 않는다.
- **보장 범위(설계 리뷰 1·2차에 같은 종류의 지적이 이어져, 경로를 하나씩 막지 않고 보장을 한 문장으로 정했다).** `write`의 마감은 "허가 대기"와 "`lock_timeout`을 건 뒤의 잠금 시도 하나하나"를 묶는다. 트랜잭션 전체 시간과 문장 하나의 누적 대기는 묶지 않는다. 그것은 `statement_timeout`(문장마다 10초)과 `transaction_timeout`(2분)이 묶는다.
  - 그래서 잠금 뒤 문장이 기다리면 전체가 3초를 넘을 수 있다. 예: advisory 잠금에 2초를 쓴 뒤 revision UPDATE나 PR #335의 점유 행 잠금(`lockOwned`, 아티스트 잠금 없이 같은 행을 바꾸는 `markStuck`과 경합)이 다시 기다리는 경우다. 잠금 시도마다 기다림은 마지막으로 건 값 이하다.
  - 한 문장이 여러 보유자를 차례로 기다리면(예: 같은 행의 `FOR SHARE` 보유자 여럿) 잠금 시도마다 5초 이하여도 합이 10초를 넘어 `57014`로 끝날 수 있다. 이때 `write`는 롤백하고, 허가를 놓고, 올린 객체를 지운 뒤 원래 예외를 던진다(`busy`로 바꾸지 않는다). 지금 코드도 같고 이 ADR이 바꾸지 않는다. 받는 쪽 동작은 아래와 같다(2026-12-05 설계 리뷰 3차 지적 1·2. 2차 반영 때 쓴 "ADR 06 §9 `NOT_COUNTED`" 서술은 틀려 고쳤다).
    - HTTP 경로(업로드·등록 정보 제출): `500`이다(계약 04 §2.4 "그 밖"). 계약 04 §2.3의 상한(기본 3초)은 쓰기 자리, 잠금 메서드가 잡는 잠금(아티스트 행 잠금, advisory 잠금), 재판정의 기다림이다. 잠금 규칙 밖 작업과의 누적 대기는 그 상한에 들지 않는다는 문장을 §10대로 계약에 더한다. 지금 동작을 적는 것이라 응답은 바뀌지 않는다. 화면 동작도 `503`과 같다(업로드는 `5xx`면 같은 입력으로 다시 보내고, 등록 정보는 사용자가 다시 낸다, 계약 04 §2.3·§3.2).
    - AI 거절(PR-B 창구): 예외 종류와 상관없이 실패로 세어 연기한다(`BACKOFF`, ADR 05 §6, PR #335 `AudioRegistrationRun.callWindow`). `busy`도 같다.
    - 상태 전이(PR #335): `BusinessException(busy)`는 `NOT_COUNTED`이고, `57014`는 그 밖의 예외라 `BACKOFF`(`attempts + 1`, 1분부터 최대 1시간)다. 이대로 둔다. `57014`는 잠금 누적 대기와 DB가 느린 경우를 SQLState로 나눌 수 없고, DB가 느릴 때 `NOT_COUNTED`(`next_attempt_at = now()`)로 바로 다시 잡으면 부하를 키운다. `attempts`로 `FAILED`를 쓰지 않으므로(ADR 06 §9, NSU-103 전) 곡이 실패로 굳지 않는다. NSU-103이 실패 예산(J1)을 정할 때 다시 본다. ADR 06 §9에 이 구분을 적는다(§10).
  - `busy`를 보장하는 것은 잠금 시도 하나가 상한에 걸린 경우다. 완료 조건 3(`music` 배타 잠금 하나)은 이 경우다.
  - 문장마다 다시 거는 안과 `57014`를 `busy`로 바꾸는 안은 Excluded·Rejected Alternatives에 적었다.
- 마감이 이미 지났으면 본문을 시작하지 않고 `busy`다. 지금은 첫 잠금 메서드가 같은 판정을 하므로, 달라지는 것은 AI 거절의 소유자 조회가 돌지 않는다는 것뿐이다.
- `statement_timeout`(10초)과 연결 대기(`connectionTimeout`)는 그대로다. "잠금 대기 상한 < `statement_timeout`" 순서(db_timeouts/00)도 그대로다. 남은 시간은 `music.write-wait`(기본 3초)를 넘지 않는다. `music.write-wait` 값은 지금 설정 파일만 테스트(`DatabaseTimeoutOrderTest`)가 보고, 환경 변수로 바꾼 값은 보지 않는다. 그래서 D5에서 기동 검증으로 막는다.

**D5 `music.write-wait`의 최댓값을 기동 때 검사한다.** `MusicProperties`가 1ms ≤ `music.write-wait` ≤ `DatabaseTimeoutValidation.MAX_LOCK_TIMEOUT`(5초)을 검사하고(`DatabaseTimeoutOrderTest`가 설정 파일에 쓰는 범위와 같다), 벗어나면 설정 이름을 담은 `IllegalStateException`으로 서버 시작을 막는다(2026-12-05 설계 리뷰 지적 2). 지금은 `PT11S`처럼 응답 시간 합(149초 < 150초)만 맞으면 뜨고, 잠금 대기 상한이 11초가 되어 `statement_timeout` 10초가 먼저 걸린다(`57014`). D2가 잠금 전 문장에도 같은 값을 걸므로 이 검사로 순서를 실제 설정에 묶는다. 하한은 2차 설계 리뷰 지적 3이다. `PT0S`·음수는 만들 때 이미 지난 마감이라 모든 곡 쓰기가 `busy`다. 1ms 같은 작은 양수는 허용한다. 그 값이면 대부분의 쓰기가 실제로 마감을 넘겨 `busy`이고, 이는 대기를 너무 짧게 둔 설정의 결과다.

**마감 전에는 `busy`가 되지 않게 `Deadline.remainingMillis()`를 고친다(3차 설계 리뷰 지적 3).** 지금은 남은 나노초를 밀리초로 내림해, 1ms 미만이 남으면 마감 전인데도 0이 되어 `limitLockWait`가 `busy`를 던진다. 바꾼 뒤에는 마감 지남을 나노초(`endNanos - now ≤ 0`)로 판단하고, 남은 시간이 양수면 밀리초로 올림한다(0.5ms 남음 → 1ms). 같은 값을 쓰는 `writePermit`의 허가 대기는 1ms 안쪽으로만 길어진다. 5초는 db_timeouts/00 Decision 2의 잠금 대기 최댓값이고, 같은 상수를 써 두 곳이 어긋나지 않게 한다. `DatabaseTimeoutValidation`의 상수는 package-private이라(`global.config`) 구현 때 접근 수준을 넓히거나 `MusicProperties`에 같은 값을 두고 두 값이 같음을 테스트로 고정한다. 구현은 뒤쪽을 택했다(`MusicProperties.MAX_WRITE_WAIT`, `MusicConfigTest`가 `MAX_LOCK_TIMEOUT`과 같음을 확인).
- 넘으면 `55P03`이다. `finish`가 롤백하고 `BusinessException(busy)`로 바꾸고, `write`가 허가를 놓는다(완료 조건 3).

## 6. D3 연결을 돌려주는 시점

**`commit()`·`rollback()`이 돌아올 때 연결은 이미 Hikari 풀에 있다. 그래서 허가를 놓을 때(§3의 7단계) 곡 쓰기가 잡은 연결은 없다.**

- Spring의 `AbstractPlatformTransactionManager`는 커밋·롤백 처리의 `finally`에서 `cleanupAfterCompletion`을 부른다. `JpaTransactionManager.doCleanupAfterCompletion`은 JDBC 연결 노출을 풀고, 그 트랜잭션이 연 `EntityManager`를 닫는다. 결과가 성공이든 예외든 같다(Spring Framework 문서, Context7로 확인).
- `EntityManager`(Hibernate 세션)가 닫히면 연결이 풀로 돌아간다. `JdbcClient`는 트랜잭션에 묶인 같은 연결을 쓰므로 따로 잡는 연결이 없다.
- 재현 A에서 커밋 뒤 삭제가 멈춘 동안 active 연결 수는 시작 전과 같았다(0 → 0).
- **전제: OSIV가 꺼져 있다**(`spring.jpa.open-in-view=false`, `config/database.properties`). Spring Boot 기본값은 켜짐이다. 켜면 HTTP 요청 동안 `EntityManager`가 열려 있어 연결을 요청 끝까지 잡는다. 그러면 허가를 놓은 뒤에도 연결이 남아 불변식이 깨진다.
- 테스트로 고정한다(§9 기준 4). 삭제가 멈춘 동안 active 연결 수는 쓰기 전 값과 같다. 업로드와 등록 정보 제출의 이 검사는 HTTP로 불러, OSIV를 켜는 회귀도 잡는다.

## 7. D4 응답 시간 상한과 기동 검증

**바뀌지 않는다.**

- 응답 시간 상한(ADR 04 §5)은 "파싱 자리 대기 + 쓰기 허가 대기 + `transaction_timeout` + 정리 삭제 1번"이고, 기본값으로 3 + 3 + 120 + 15 = 141초다. 삭제는 허가 밖으로 나갔지만 응답 전에 같은 스레드에서 한다. 재판정의 허가 대기는 같은 마감(3초) 안이다.
- 141초는 ADR 04 §5와 같이 DB 연결 대기를 넣지 않은 값이다. 연결 대기는 마감 밖이고(Hikari `connectionTimeout`, ADR 04 §5 "DB 연결을 빌리는 대기"), 풀이 찬 상태는 서버 전체 장애로 보는 ADR 04의 경계다. 이 ADR은 연결을 빌리는 횟수와 시점을 바꾸지 않으므로 이 경계도 바꾸지 않는다(2026-12-05 설계 리뷰 지적 3, 범위 밖). 연결 대기를 넣은 예산(141초 + 연결을 빌리는 5~6번 × 연결 대기 + Redis 명령)은 뒤에 [db_timeouts/01](../db_timeouts/01_connection_wait_timeout.md)(NSU-224)이 연결 대기를 1초로 줄이고 시험으로 묶었다.
- 연결 수 기동 검증도 그대로다. 저장소가 켜져 있으면 `1 ≤ music.write-permits < Hikari 최대 연결 수`다(ADR 04 §5). PR #335가 더하는 `music.write-permits + max-in-flight + 1 < 최대 연결 수`와 `max-in-flight < music.write-permits`(ADR 06 §15)도 그대로다. 허가가 묶는 것은 여전히 "곡 쓰기가 동시에 잡는 연결 수"이고, 허가를 잡는 기간이 연결을 잡는 기간에 맞춰질 뿐이다.
- 저장소가 꺼져 있으면 이 검사를 하지 않는 규칙(ADR 04 §5)도 그대로다. 업로드와 등록 정보 제출은 `write` 전에 `503`으로 끝나고, AI 거절 창구를 부르는 PR-B는 저장소가 켜져야 돈다(ADR 06 §15). 시드 jar의 `write`도 이제 허가를 받지만, 한 스레드라 허가를 하나만 쓴다.

## 8. 인터페이스 변경

모두 `music` 패키지 안의 package-private 타입이다. 다른 모듈과 HTTP 계약은 바뀌지 않는다.

| 대상 | 지금 | 바꾼 뒤 |
|---|---|---|
| `MusicTransactions` 생성자 | `(transactionManager, jdbc, artistAccess, store, transactionTimeout)` | 맨 앞에 `MusicRequestSlots slots`를 더한다(쓰는 순서: 허가 → 트랜잭션) |
| `MusicTransactions.write(Deadline, ErrorCode, Function<Scope, T>)` | 허가 없이 트랜잭션 → 삭제 | 시그니처 그대로. 계약은 아래 |
| `MusicTransactions.requireNoOuterTransaction()` | package-private static. `AiInputRejections`도 부른다 | private. `write`만 부른다 |
| `MusicRequestSlots.writePermit(Deadline, ErrorCode)` | 호출자 넷이 부른다 | 시그니처 그대로. 운영 코드에서는 `MusicTransactions`만 부른다. 테스트는 허가를 잡아 둘 때 부른다 |
| `AiInputRejections` 생성자 | `(transactions, table, slots, writeWait, isDeleteEnabled)` | `slots`를 뺀다. `reject(UUID, long)` → `Outcome`은 그대로다(NSU-63 PR-B가 부른다) |
| `RevisionTransitions` 생성자(PR #335) | `(slots, transactions, songs, attempts, writeWait, notifyOnActivate)` | `slots`를 뺀다 |
| `MusicUploads`·`CopyrightRegistrations` 생성자 | `slots`로 파싱 자리와 허가를 잡는다 | 그대로. `slots`는 파싱 자리에만 쓴다 |
| `MusicConfig` | `musicTransactions(...)`는 `MusicRequestSlots`를 받지 않는다 | 받아서 넘긴다. `aiInputRejections`·`revisionTransitions`는 `slots`를 넘기지 않는다 |
| `MusicProperties` 기동 검증 | 응답 시간 합 < 150초 | 더해 1ms ≤ `music.write-wait` ≤ 5초(D5) |
| `Deadline.remainingMillis()` | 남은 나노초를 밀리초로 내림 | 마감 지남은 나노초로 판단하고, 양수 남은 시간은 밀리초로 올림(D5 아래) |

`write`의 계약(javadoc에 적는다):

- 바깥 트랜잭션 안에서 부르면 기다리지 않고 `IllegalStateException`이다.
- 허가 대기와 잠금 대기는 `deadline` 하나를 나눠 쓴다. 넘으면 `BusinessException(busy)`다. DB 연결 대기는 마감 밖이다(Hikari `connectionTimeout`).
- 커밋하면 허가를 놓고 `deleteAfterCommit` 키를 지운 뒤 본문 결과를 돌려준다. 삭제 실패는 WARN만 남기고 결과를 바꾸지 않는다.
- 본문이나 커밋이 실패하면 롤백하고, 허가를 놓고, 올린 객체를 지운 뒤 원래 예외를 던진다(`55P03`이면 `busy`). 커밋 결과를 모르면 허가만 놓고 객체를 남긴 채 `500`이다.

javadoc도 새 소유에 맞춘다. `MusicTransactions` 클래스 설명은 "쓰기 허가·DB·S3의 순서 규칙은 여기에만 있다"로, `MusicRequestSlots` 클래스 설명은 "파싱 자리는 업로드와 등록 정보 제출이, 쓰기 허가는 `MusicTransactions`가 쓴다"로, `writePermit` 설명은 "`MusicTransactions.write`만 부른다. 트랜잭션 동안 잡아 곡 쓰기가 동시에 잡는 DB 연결 수를 묶는다"로 바꾼다. `RevisionTransitions.underArtistLock` 설명(PR #335)의 잡는 순서에는 "쓰기 허가는 `write`가 잡는다"를 더한다.

인터페이스 검토(`api-and-interface-design`, 2026-12-05):

| 관점 | 확인한 것 | 반영 |
|---|---|---|
| 겉으로 보이는 동작(Hyrum의 법칙) | 바뀌는 것은 넷이다. (1) 허가를 삭제 전에 놓는다(이 ADR의 목적). (2) 업로드 23505 재판정이 허가를 다시 기다려, 허가가 다 찼으면 `503`일 수 있다. (3) 시드와 테스트 도우미의 `write`도 허가를 받는다. (4) 바깥 트랜잭션 검사가 모든 호출자에서 허가 대기 전에 돈다. HTTP 응답 코드, 삭제를 부르는 경로(빈 목록 포함), 예외 타입, WARN·ERROR 로그는 그대로다 | (1)~(4)를 Consequences에 적었다. 허가를 모두 잡은 채 도우미로 곡을 넣는 테스트는 지금 없다(`AiInputRejectionsIntegrationTest`는 곡을 먼저 넣는다) |
| 오류 의미를 하나로 | 허가 대기 초과, 잠금 대기 초과(`55P03`), 마감이 지난 시작은 모두 호출자가 준 `busy` 하나다. 새 오류 코드가 없다 | 그대로 |
| 잘못 쓰기 어렵게 | 허가를 잡은 채 `write`를 부르면 한 스레드가 허가 둘을 요구한다. 허가가 1개면 마감까지 기다린 뒤 `busy`다. 같은 패키지라 접근 제한으로는 막을 수 없다 | 소스 검사(§9 기준 4 (라))로 막는다. `requireNoOuterTransaction`은 private으로 줄인다(테스트·시드에서 부르는 곳 없음 확인) |
| 한 버전만 | 옛 생성자나 허가를 받는 `write` 변형을 남기면 두 방식이 섞인다 | 남기지 않는다. 생성 자리 12곳을 한 PR에서 고친다 |
| 고치기보다 더하기 | `write`와 `reject` 시그니처는 그대로다. 바뀌는 것은 package-private 생성자뿐이고, 쓰는 곳이 모두 같은 패키지 안이다 | 그대로 |

생성자 인자가 바뀌어 고칠 테스트 자리(PR #335 머지 뒤 기준, 12곳):

- `new MusicTransactions(...)`: `MusicTransactionsIntegrationTest` 4곳, `AiInputRejectionsIntegrationTest` 1곳
- `new AiInputRejections(...)`: `AiInputRejectionsIntegrationTest` 2곳, `WritePermitReleaseReproIntegrationTest` 1곳
- `new RevisionTransitions(...)`: `RevisionTransitionsIntegrationTest`, `AudioRegistrationRunIntegrationTest`, `AudioRegistrationScenarioIntegrationTest`, `AudioRegistrationInputRejectionIntegrationTest` 각 1곳

## 9. 테스트 기준 (Testcontainers)

NSU-209 완료 조건 다섯 개를 테스트에 맞춘다. 설정은 `music.write-permits=1`과 저장소 대역(`RecordingObjectStore`를 상속해 삭제를 멈추는 대역, 재현 테스트의 `BlockingObjectStore`)이다. 동작 하나마다 실패를 먼저 보고 구현한다.

| 완료 조건 | 테스트 |
|---|---|
| 1. 커밋 뒤 삭제가 느려도 다른 곡 쓰기가 허가를 얻는다(세 경로) | (가) AI 거절: 재현 A. 첫 거절의 커밋 뒤 삭제가 멈춘 동안 다른 아티스트 곡의 거절이 `DELETED`다. (나) 등록 정보 제출: 재제출의 이전 등록증 삭제가 멈춘 동안 다른 아티스트의 업로드가 HTTP `201`이다. (다) 업로드는 커밋 뒤 지울 객체가 없다(새 키만 만든다). 그래서 업로드 경로는 롤백 삭제(2번)로 본다 |
| 2. 롤백 경로의 삭제도 허가를 놓은 뒤. Unknown은 지우지 않는다 | 업로드: 이용허락서 PUT을 실패시켜 롤백 삭제가 멈춘 동안 다른 아티스트의 업로드가 HTTP `201`이다. 본문이 `Error`를 던져도 허가가 돌아오고 올린 객체를 지운다. Unknown 기존 테스트(`MusicTransactionsIntegrationTest`, `AiInputRejectionsIntegrationTest`)는 그대로 통과하고, 끝난 뒤 허가를 모두 다시 잡을 수 있다 |
| 3. `music` 배타 잠금 중 AI 거절은 3초 안에 `MUSIC_UPLOAD_UNAVAILABLE`이고 허가를 놓는다 | 재현 B(6초 안, 끝난 뒤 허가를 모두 잡는다). `MusicTransactions` 수준: 본문 첫 문장이 `music`을 읽는 동안 다른 연결이 `ACCESS EXCLUSIVE`를 잡고 있으면 상한 안에 `busy`다. 마감이 지난 `write`는 본문을 실행하지 않는다. 잠금 뒤 문장(§5 경계): 아티스트 잠금을 얻은 뒤 다른 연결이 그 revision 행을 `FOR UPDATE`로 `music.write-wait`보다 오래 잡고 있으면, AI 거절은 `statement_timeout`보다 먼저 `MUSIC_UPLOAD_UNAVAILABLE`로 끝나고 revision은 `PROCESSING`이며 허가가 돌아온다. 같은 revision 행의 `FOR SHARE` 보유자를 차례로 놓아 UPDATE가 `57014`로 끝나면, 원래 예외이고 revision은 `PROCESSING`이며 허가가 돌아온다(§5 보장 범위). D5: `music.write-wait`가 `PT5.001S`·`PT11S`·`PT0S`·`PT0.0005S`·음수면 서버가 뜨지 않고, `PT0.001S`·`PT5S`면 뜬다. `Deadline`: 0.5ms 남은 마감은 1ms를, 지난 마감은 0 이하를 준다(현재 나노초를 인자로 받는 package-private 메서드로 확인). 누적 대기의 받는 쪽(PR #335 머지 뒤): 업로드 본문의 잠금 뒤 문장이 `57014`면 `500`이고 곡과 S3 원본이 없다. 상태 전이 `activate`가 `57014`면 revision은 `PROCESSING`, `attempts`는 1 늘고 `next_attempt_at`은 backoff 시각이며 허가가 돌아온다 |
| 4. 곡 쓰기가 잡는 연결 수 ≤ 허가 수 | (가) `MusicTransactions` 수준: 허가 1개에서 첫 `write`의 본문을 멈추면 active 연결이 1 늘고, 둘째 `write`는 연결을 빌리지 않고 허가를 기다리다 마감 뒤 `busy`다. (나) 1·2의 삭제가 멈춘 동안 active 연결 수는 쓰기 전 값과 같다. (다) 상태 전이(`RevisionTransitions`, PR #335): 허가를 모두 잡아 두면 `activate`·`fail`은 상한 안에 `BusinessException(MUSIC_UPLOAD_UNAVAILABLE)`이고 revision과 시도 행은 그대로다. 생성자에서 `slots`를 뺀 뒤에도 통과해야 한다. (라) 소스 검사: `src/main/java`·`src/seed/java`에서 `writePermit(`은 `MusicRequestSlots.java`(정의)와 `MusicTransactions.java`(호출)에만 나온다. `writePermits`(설정 이름)는 세지 않는다. (마) 연결 반납 전 허가 반납 회귀: 테스트용 `DataSource` 감싸개가 첫 `write`의 JDBC 연결 `close()`(Hikari에 돌려주는 호출) 직전에 래치로 멈춘다. 그동안 둘째 `write`는 연결을 빌리지 않고 마감 뒤 `busy`이고 active 연결은 1 늘어난 값 그대로다. 래치를 연결 반환 자체에 두므로 트랜잭션 동기화 콜백 순서와 상관없이, 허가를 `afterCompletion` 등 연결 반환 전에 놓는 구현은 실패한다. 이 실패를 구현 세션이 변이(허가 반납을 `afterCompletion`으로 옮김)로 한 번 확인한다(설계 리뷰 1차 지적 4, 2차 지적 4) |
| 5. ADR 04 §5·ADR 05 §6 문장이 새 동작과 맞고 전체 테스트 통과 | §10 변경안 반영. 전체 `./gradlew test`(순번제) |

- 재현 테스트 두 개(`WritePermitReleaseReproIntegrationTest`, 커밋 `a9f5f646`)는 환경 변수 조건을 지우고 회귀 테스트로 쓴다. 고치기 전에 켜서 실패를 다시 본다.
- 지금 실패하는 테스트: 기준 1의 (가)·(나), 기준 2의 업로드 롤백 삭제, 기준 3의 두 테스트와 D5 설정 테스트·`Deadline` 올림 테스트, 기준 4의 (가)·(라)·(마). 지금 `write`는 허가를 잡지 않아 둘째 `write`도 연결을 빌리고, 호출자가 삭제까지 허가를 잡고, 본문을 잠금 대기 상한 없이 시작하기 때문이다. 소스 검사는 호출자 넷의 `writePermit(` 때문에 실패한다.
- 지금도 통과하는 회귀 확인: 기준 2의 `Error`·Unknown 허가 반납, 기준 3의 잠금 뒤 문장과 누적 대기(`57014`)의 받는 쪽 세 경로, 기준 4의 (나)·(다). 구현 뒤에도 통과해야 한다.
- HTTP 테스트는 파싱 자리를 기본값(8)으로 둔다. 파싱 자리는 요청이 끝날 때(삭제 뒤) 놓으므로, 1개면 둘째 요청이 허가가 아니라 파싱 자리에서 막힌다.
- Unknown 테스트에서 만드는 `MusicTransactions`에는 컨텍스트의 `MusicRequestSlots`를 넘긴다. 그래야 끝난 뒤 허가를 모두 잡는 단언이 `write`의 반납을 확인한다.
- 기존 테스트는 생성자 인자 말고는 고치지 않고 통과해야 한다. 특히 `MusicRequestSlotsIntegrationTest`의 허가 테스트, `MusicPoolExhaustionIntegrationTest`의 "자리가 돌아온다", `AiInputRejectionsIntegrationTest`의 바깥 트랜잭션 두 테스트, `MusicTransactionsIntegrationTest`의 삭제 단언이다.

## 10. 다른 문서 변경안

PR #335가 머지된 뒤(2026-12-05) origin/main을 병합하고 아래대로 고쳤다. PR #330(NSU-201)도 ADR 04와 계약 04를 고치지만 다른 절(ADR 04 §4 끝, 계약 04 §1)이라, 늦게 머지되는 쪽이 병합할 때 충돌하지 않는다.

계약 04(`docs/api/04_music.md`). 지금 동작을 적는 문장이고 응답은 바뀌지 않는다(breaking change 아님):

| 자리 | 지금 | 바꿀 내용 |
|---|---|---|
| §2.3 "잠금과 중복 확인의 기다림에는 요청마다 상한…" bullet | "DB에 쓰는 자리(검사 3-1)와 잠금 여러 개를 기다리는 시간, 다시 판정하는 시간을 합친 값이다." | 뒤에 "잠금은 같은 아티스트의 곡 쓰기가 잡는 잠금이다. 스키마 변경처럼 이 규칙 밖의 작업이 행을 오래 잡으면 그 기다림은 잠금마다 상한까지만 기다리지만 합은 이 상한에 들지 않고, 한 문장이 10초를 넘으면 `500`이다. 저장하지 않은 원본은 지운다(§2.4)."를 더한다 |
| §3.2 결과의 "저장할 때 검사 4·7·9를 다시 본다" bullet | "잠금 대기가 상한(설정값, 기본 3초)을 넘으면 … `503 COPYRIGHT_REGISTRATION_BUSY`다." | 끝에 "규칙 밖 작업과의 누적 대기는 §2.3과 같다."를 더한다 |

ADR 04(`04_music_upload_write_path.md`):

| 자리 | 지금 | 바꿀 내용 |
|---|---|---|
| §5 잠금 대기 bullet | "잠금 문장마다 바로 앞에서 `set_config('lock_timeout', <남은 ms>, true)`를 건다. …" | 앞에 "`write`는 본문을 시작하기 전에 한 번 걸고(잠금 메서드 앞 문장도 상한 안에 둔다, ADR 07), "를 더하고, 끝에 "마감은 허가 대기와 잠금 시도 하나하나를 묶고, 트랜잭션 전체 시간은 묶지 않는다. 잠금 뒤 문장은 잠금 시도마다 마지막으로 건 값까지 기다리고, 한 문장의 누적 대기는 `statement_timeout`이 묶는다(ADR 07 §5 보장 범위)."를 더한다 |
| §5 기동 검증 bullet | "`music.storage.enabled=true`일 때 쓰기 허가 수가 1 이상이고 …" | 그 bullet의 하위 항목(저장소가 꺼져 있으면 검사하지 않음) 뒤에 bullet "`music.write-wait`가 1ms 이상 5초(db_timeouts/00 잠금 대기 최댓값) 이하가 아니면 서버 시작을 막는다(ADR 07 D5). 이 검사는 저장소 설정과 관계없이 한다."를 더한다. 저장소 예외는 연결 수 검사에만 걸린다(2026-12-06, PR 리뷰 지적 반영) |
| §5 마감 지남 bullet | "연결을 받은 직후 마감 시각이 지났으면 잠금을 걸거나 S3에 올리지 않고 `503`이다." | "연결을 받은 직후 마감 시각이 지났으면 본문을 시작하지 않고 `503`이다." |
| §5 23505 bullet | "새 트랜잭션에서 한 번 더 판정하고, 이 재판정도 남은 시간만 쓴다." | "새 `write`에서 한 번 더 판정한다. 재판정은 쓰기 허가를 다시 받고, 허가 대기와 잠금 대기 모두 남은 시간만 쓴다." |
| §5 동시 처리 자리 표의 쓰기 허가 행 | "트랜잭션 직전에 잡고, 트랜잭션과 커밋 뒤 객체 삭제(§6)가 끝나면 놓는다" | "`MusicTransactions.write`가 트랜잭션 직전에 잡고, 커밋·롤백이 끝나면 객체 삭제(§6) 전에 놓는다" |
| §5 표 아래 bullet | "쓰기 허가는 `MusicTransactions.write`가 돌아올 때 놓는다. … 커밋 직후 허가를 놓는 구조 변경은 업로드 경로와 함께 따로 다룬다(2026-12-03 NSU-205 PR 리뷰에서 확인)." | "쓰기 허가는 `MusicTransactions.write`가 잡고 놓는다. 커밋·롤백이 끝나 DB 연결을 돌려준 뒤 놓고, 그다음에 §6의 객체를 지운다. 그래서 S3 삭제(상한 `music.storage.api-call-timeout`) 동안 다른 곡 쓰기가 허가를 받는다. 호출자는 허가를 다루지 않는다(ADR 07, NSU-209)." |
| §6 첫 문단 | "… S3와 DB 순서 규칙을 가진 유일한 곳이다." | "… 쓰기 허가·DB·S3 순서 규칙을 가진 유일한 곳이다." |
| §6 표 첫 행의 S3 칸 | "기록한 키를 지운다. 롤백·연결 반환과 같은 try 안에서 한다" | "기록한 키를 지운다. 롤백이 실패해도 지운다. 연결과 쓰기 허가를 놓은 뒤 지운다(ADR 07)" |
| §6 표 커밋 성공 행의 S3 칸 | "`deleteAfterCommit`에 넣은 키를 지운다. 실패하면 WARN, 정리 작업이 지운다" | 앞에 "쓰기 허가를 놓은 뒤 "를 더한다 |

ADR 05(`05_audio_validation_split_and_ai_rejection.md`):

| 자리 | 지금 | 바꿀 내용 |
|---|---|---|
| §5 처리 순서 표 0단계 | "곡의 `artist_id`를 잠금 없이 읽는다. 바뀌지 않는 값이다" / "곡이 없으면 `NOT_APPLICABLE`" | 설명 칸 끝에 "`write`가 본문 앞에서 건 잠금 대기 상한 안에서 읽는다(ADR 07)", 결과 칸에 "대기 상한을 넘으면 예외"를 더한다 |
| §6 쓰기 허가 bullet 첫 문장 | "업로드처럼 트랜잭션 직전에 쓰기 허가(`music.write-permits`, ADR 04 §5)를 받는다." | "업로드처럼 쓰기 허가(`music.write-permits`, ADR 04 §5)를 받는다. 허가는 `MusicTransactions.write`가 트랜잭션 직전에 잡고, 커밋·롤백이 끝나면 놓는다(ADR 07)." 나머지 문장은 그대로 |
| §6 "알려진 한계" bullet과 하위 두 줄 | "알려진 한계 두 가지는 이 PR에서 고치지 않는다(… 후속 이슈 NSU-209)." | 세 줄을 "NSU-205 PR에서 남긴 두 한계는 NSU-209에서 고쳤다(ADR 07). 쓰기 허가는 커밋·롤백 뒤 객체를 지우기 전에 놓는다. 소유자 조회도 잠금 대기 상한(마감까지 남은 시간) 안에서 끝나고, 넘으면 `BusinessException(MUSIC_UPLOAD_UNAVAILABLE)`이다."로 바꾼다 |
| §14 "창구: 잠금 대기" 행 | "… 쓰기 허가를 모두 잡아 둔 경우도 같고, 끝난 뒤 허가가 돌아온다" | 끝에 "`music`이 배타 잠금이어도 소유자 조회가 상한 안에 같은 예외로 끝난다(ADR 07)"를 더한다 |

ADR 06(`06_ai_audio_registration.md`, PR #335):

| 자리 | 지금 | 바꿀 내용 |
|---|---|---|
| §5 DB 연결 bullet | "상태 전이는 `MusicRequestSlots`의 쓰기 허가를 업로드와 함께 쓴다." | "상태 전이는 업로드와 같은 쓰기 허가를 쓴다. 허가는 `MusicTransactions.write`가 잡고 놓는다(music_upload/07)." |
| §10 스케치 | `slots.writePermit(deadline, MUSIC_UPLOAD_UNAVAILABLE)` 줄 | 그 줄을 지우고 `MusicTransactions.write(...)` 줄에 "쓰기 허가는 write가 잡고 놓는다(music_upload/07)" 주석을 단다 |
| §9 "쓰기 허가·잠금 대기 초과 … `NOT_COUNTED`" bullet | "쓰기 허가·잠금 대기 초과, 계정이 `ACTIVE`가 아님 …은 실패로 세지 않는다(`NOT_COUNTED`)." | 끝에 "잠금 대기 초과는 `BusinessException(busy)`(`55P03`)다. 한 문장의 누적 대기로 난 문장 상한(`57014`)은 DB가 느린 경우와 나눌 수 없어 그 밖의 예외처럼 `BACKOFF`다(music_upload/07 §5)."를 더한다 |
| Reused | "`MusicTransactions.write`, `Scope.lockArtist`, `MusicRequestSlots.writePermit`, `MusicTable`(ADR 04)." | "`MusicTransactions.write`(쓰기 허가 포함, music_upload/07), `Scope.lockArtist`, `MusicTable`(ADR 04)." |

바꾸지 않는 문장: ADR 04 §5의 마감 시각을 정하는 때(허가를 기다리기 시작할 때), "파싱 자리와 쓰기 허가는 `finally`로 놓는다", 응답 시간 상한, §8 검사 순서 표의 쓰기 허가 행. ADR 05 §6의 "다른 트랜잭션 안에서 부르면 `IllegalStateException`". ADR 06 §3 표, §11 창구 호출 동시성, §15 기동 검증.

## 11. 구현 순서

1. PR #335(NSU-63 PR-B)가 머지되면 origin/main을 이 브랜치에 병합한다.
2. 설계 세션이 §10 변경안을 ADR 04·05·06에 반영해 커밋한다.
3. 위험도 HIGH라 구현 전에 지휘 세션의 구현 시작 승인을 받는다.
4. 구현 세션(Sonnet, high)을 띄운다. 구현 세션은 `Skill` 도구로 `diagnosing-bugs`(Phase 5~6), `api-and-interface-design`, `tdd`를 부른다.
5. 동작 하나씩 RED → GREEN으로 간다.
   1. 재현 테스트의 환경 변수 조건을 지우고 두 테스트가 실패하는지 본다.
   2. D2: `finish`에 `limitLockWait` 호출을 더한다. 재현 B와 기준 3의 `MusicTransactions` 수준 테스트가 통과한다.
   3. D1: 기준 4의 연결 수 테스트와 소스 검사를 먼저 실패시킨다. `MusicTransactions`가 허가를 잡고, 커밋·롤백 뒤 놓고, 그 뒤에 지운다. 호출자 넷에서 허가 코드를 뺀다. 재현 A가 통과한다.
   4. 기준 1(나), 기준 2(업로드 롤백, `Error`, Unknown 뒤 허가)를 하나씩 더한다.
6. 전체 테스트(순번제), `backend-verify`, `/review-pass`. 커밋 본문과 PR 설명에 원인(재현 A·B)을 적는다.

## 12. 확인한 것

- Flyway: 없다. 스키마는 바뀌지 않는다.
- `docs/api`: 바뀌지 않는다. 응답과 오류 코드가 같고, 허가가 일찍 돌아와 `503`이 줄 뿐이다.
- 공유 파일: 새 `src/main/java` 파일이 없어 `lombok-style-files.txt`를 고치지 않는다. `docs/api/00_conventions.md`도 고치지 않는다.
- 파일 작성자: 고칠 운영 코드·테스트·ADR은 모두 김동엽이 만든 파일이다(PR #335 파일은 머지 뒤 다시 확인한다). 강석윤 님 파일인 `config/database.properties`(OSIV, `statement_timeout`)는 읽기만 한다.
- `public-api-scout`: 생략한다. 외부 데이터·서비스를 쓰지 않는 내부 구조 변경이다.
- `/pstack:architect`: 생략했다. Linear priority가 Medium이고, 열린 축은 D1 하나이며 되돌리기 쉽다(engineering-router 2.2). D1은 §4 비교표로 정했다.

## Context

- PR #327(NSU-205)의 로컬 Codex 확인 리뷰 3·4회째(2026-12-03)가 두 한계를 찾았다(지적 3·5). 같은 날 사용자 결정으로 #327에서는 고치지 않고, 머지 직후 후속 PR에서 업로드 경로와 함께 고치기로 했다(ADR 05 §6 "알려진 한계", ADR 04 §5).
- 진단(`diagnosing-bugs` Phase 1~4, 2026-12-05, 구현 세션 impl-nsu-209)
  - 재현 테스트: `WritePermitReleaseReproIntegrationTest`(커밋 `a9f5f646`). 기본으로 꺼져 있고, 환경 변수 `NSU209_REPRO=true`일 때만 돈다.
  - 재현 명령(JDK 25): `cd backend && NSU209_REPRO=true ./gradlew test --tests 'com.nsu.capstone.music.WritePermitReleaseReproIntegrationTest' --rerun --no-daemon`
  - 재현 A(허가 1개, `music.write-wait=PT1S`, 아티스트가 다른 곡 둘): 첫 거절의 커밋 뒤 삭제를 멈춘 동안 둘째 거절이 1,074ms·1,149ms(두 번 실행) 뒤 `BusinessException(MUSIC_UPLOAD_UNAVAILABLE)`로 끝났다. 던진 곳은 `MusicRequestSlots.acquire`(허가 대기)다. 멈춘 동안 active 연결 수는 0 → 0이었다. 대조 실행(허가 2개)에서는 둘째 거절이 9ms에 `DELETED`였다.
  - 재현 B(`music.write-wait` 3초): 다른 연결이 `LOCK TABLE music IN ACCESS EXCLUSIVE MODE`를 잡은 동안, 거절이 10,013ms·10,021ms 뒤 `QueryTimeoutException`(SQLState `57014`, `SELECT artist_id FROM music WHERE id = ?`)으로 끝났다. 같은 풀에서 빌린 연결의 `SHOW lock_timeout`은 `0`, `statement_timeout`은 `10s`였다.

| 가설 | 가르는 값 | 결과 |
|---|---|---|
| A1 허가가 커밋 뒤 삭제까지 잡혀 있다 | 실패 위치 `MusicRequestSlots.acquire`, 걸린 시간 ≈ 마감 | 확정 |
| A2 첫 쓰기가 연결을 놓지 않아 풀 대기다 | 멈춘 동안 active 연결 수 = 시작 전 | 버림 |
| A3 잠금 경합(advisory·행) | 아티스트가 다르고 `55P03`이 아님. 허가 2개면 9ms | 버림 |
| B1 소유자 조회가 `lock_timeout` 없이 `statement_timeout`까지 기다린다 | 걸린 시간 ≈ 10초, SQLState `57014` | 확정 |
| B2 역할·DB 기본 `lock_timeout`이 있다 | `SHOW lock_timeout` = 0 | 버림 |

## Rationale

- D1 A: 허가의 목적은 "곡 쓰기가 동시에 잡는 DB 연결 수"를 묶는 것이다(ADR 04 §5). 허가를 잡는 기간을 연결을 잡는 기간에 맞춰야 그 목적과 맞는다. 연결을 빌리고 돌려주는 때를 아는 곳은 `MusicTransactions`뿐이라, 허가도 거기서 잡고 놓는다.
- D2 a: 잠금 대기 상한은 "곡 쓰기의 대기는 마감 하나 안에서 끝난다"(ADR 04 §5)를 지키는 장치다. 본문 앞에서 걸면 본문 모양과 상관없이 성립한다.
- D3: 연결 반납은 트랜잭션 관리자가 커밋·롤백 처리 안에서 한다. 이 ADR은 그 동작에 기대므로, OSIV 전제와 함께 테스트로 고정한다.
- D4: 허가 수와 대기 상한의 뜻이 그대로라, 계산과 기동 검증을 바꿀 이유가 없다.
- 관점별 비교는 §4·§5 표에 있다. 두 결정 모두 정확성·보안·확장성으로 골랐고, 구현량으로 고르지 않았다.

## Consequences

- 좋아지는 것
  - S3 삭제가 느려도(호출마다 최대 15초) 다른 곡 쓰기가 허가를 받는다.
  - 스키마 변경이 `music`을 잠가도 AI 거절이 마감 안에 "다시 불러도 된다"는 예외로 끝난다. 연결과 허가를 10초 대신 3초 이하로 잡는다.
  - 시드와 테스트 도우미를 포함한 모든 곡 쓰기가 허가를 받는다.
- 비용과 바뀌는 점
  - `write`마다 `set_config` 왕복이 1번 는다.
  - 업로드의 23505 재판정이 허가를 다시 기다린다. 허가가 다 찼으면 `503`일 수 있다(경합이 있을 때만 생기는 경로).
  - 쓰기 허가 수의 뜻이 "삭제까지 포함한 곡 쓰기 수"에서 "곡 쓰기 트랜잭션 수"로 바뀐다. 기본값 4는 그대로다.
  - 테스트에서 `transactions.write`를 부르는 도우미도 허가를 받는다. 허가를 모두 잡아 둔 채 도우미로 곡을 넣으면 막힌다. 지금 그런 테스트는 없다(허가를 잡는 테스트는 곡을 먼저 넣는다).
  - 업로드·등록 정보 제출도 바깥 트랜잭션 안에서 부르면 허가를 기다리지 않고 `IllegalStateException`이다. 지금은 허가를 받은 뒤 `write`에서 같은 예외가 난다.
  - 생성자 인자가 바뀌어 테스트 생성 자리 12곳을 고친다(§8).
  - `music.write-wait`가 1ms 이상 5초 이하가 아니면 서버가 뜨지 않는다(D5). 기본값 3초와 지금 설정 파일에는 영향이 없다.

## Excluded

- 쓰기 허가 수 기본값(4)과 마감(3초): 바꿀 근거가 없다. 허가를 잡는 기간만 줄어든다.
- 파싱 자리: 이 결함과 관계가 없다. 본문을 읽기 전에 잡고 요청 끝에 놓는 지금 방식 그대로다. 삭제하는 동안에도 요청의 임시 파일이 남아 있으므로 파싱 자리를 계속 잡는 것이 맞다.
- S3 삭제 재시도: 실패는 WARN을 남기고 NSU-103 정리 작업에 맡기는 지금 규칙(ADR 04 §6) 그대로다.
- 비동기 삭제(다른 스레드에서 지우고 바로 응답): 허가 문제는 동기 삭제로도 풀린다. 스레드 풀, 서버 종료 때 잃는 삭제, 응답 시간 상한 계산 변경이 따라온다.
- 전역 `connectionTimeout` 변경과 곡 쓰기 전용 연결 풀: ADR 04 §5가 제외한 그대로다. 전역 값은 뒤에 [db_timeouts/01](../db_timeouts/01_connection_wait_timeout.md)(NSU-224)이 1초로 바꿨다. 곡 쓰기 전용 풀은 여전히 제외다.
- 잠금 뒤 문장마다 `lock_timeout`을 다시 걸기(설계 리뷰 1차 지적 1, 2차 지적 2의 권고): `MusicTable`·`AudioRegistrationTable`의 잠금 안 메서드마다 `set_config`를 더해야 하고, 새 메서드가 생길 때마다 같은 지적이 반복된다. 다시 걸어도 한 문장의 누적 대기는 묶지 못한다. 넘는 시간은 PR-B 작업 스레드 하나(허가 최대 `max-in-flight`개, ADR 06 §11)나 같은 아티스트의 경합이 있는 요청 하나가 수 초 더 잡는 정도라, §5 보장 범위로 둔다.
- 141초에 마감 전 DB 연결 대기 넣기(설계 리뷰 지적 3): ADR 04 §5의 경계이고 이 ADR이 연결 대기를 바꾸지 않는다. 바꾸려면 연결 대기 상한을 다루는 별도 이슈로 한다. 그 이슈는 NSU-224이고, [db_timeouts/01](../db_timeouts/01_connection_wait_timeout.md)이 연결 대기를 1초로 줄여 예산에 넣었다.
- 외부 공개 API 검토(`public-api-scout`): 외부 데이터·서비스가 없다.

## Reused

- `MusicTransactions.write`·`finish`, `CommitOutcome`(ADR 04 §6의 분류 그대로)
- `Scope.limitLockWait`(같은 SQL이라 `DatabaseTimeoutRules` 검사 대상이 그대로다)
- `MusicRequestSlots.writePermit`(시그니처 그대로), `Deadline`
- 테스트: `RecordingObjectStore`, 재현 테스트의 `BlockingObjectStore`, 소스 검사 방식(`MusicTableSqlScanTest`)

## Rejected Alternatives

- D1 B·C: §4.
- `MusicTransactions`가 세마포어를 직접 가진다: 파싱 자리와 쓰기 허가의 설정·기동 검증이 `MusicRequestSlots` 하나에 모여 있다. 나누면 같은 설정(`music.write-permits`)을 두 곳이 읽고, 테스트가 허가를 잡아 두는 방법(`slots.writePermit`)도 바뀐다. 같은 패키지 안이라 접근 제한으로 얻는 것도 없다.
- 트랜잭션 동기화 `afterCompletion`에서 허가를 놓는다: Spring은 `afterCompletion`을 연결을 돌려주는 `cleanupAfterCompletion`보다 먼저 부른다. 그 사이 다른 쓰기가 허가를 받아 연결을 빌리면, 곡 쓰기 연결 수가 허가 수를 잠깐 넘는다.
- D2 b·c: §5.
- 역할·DB 수준 기본 `lock_timeout`: 모든 모듈의 모든 문장에 걸린다. db_timeouts/00이 전역 `lock_timeout`을 빼고(그 ADR의 Excluded) 잠금 대기 상한을 경로마다 정했다.
- `57014`를 `busy`로 바꾼다: 잠금 대기가 아닌 느린 문장도 `busy`가 되고, 기다리는 시간은 여전히 10초다. HTTP 경로에서는 `500`이 `503`으로 바뀌는데 화면 동작은 같아 얻는 것이 없다. 상태 전이에서는 `NOT_COUNTED`가 되어 DB가 느릴 때 같은 곡을 바로 다시 잡는다(§5 보장 범위).
- 소유자 조회를 트랜잭션 밖에서 한다: 연결을 한 번 더 빌린다. 자동 커밋 문장은 문장마다 트랜잭션이라 `set_config(..., true)`가 다음 문장에 남지 않는다. 상한을 걸려면 결국 트랜잭션이 필요하다.

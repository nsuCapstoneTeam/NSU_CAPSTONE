# ADR: 아티스트의 곡 삭제와 삭제한 곡의 파일 정리

- 상태: **Proposed** (설계 리뷰 전)
- 결정일: **2026-12-10** (김동엽, NSU-103 설계 세션 design-nsu-103. 범위(Q1)는 지휘 세션 확정, 권리 중단된 곡의 삭제(Q2)는 2026-12-10 사용자 결정)
- 관련: [04 곡 API](../../api/04_music.md) §1·§1.3·§2.3·§2.4·§3.2·§4·§5, [music_upload/02](./02_music_rights_documents.md) §8, [music_upload/04](./04_music_upload_write_path.md) §4·§5·§6, [music_upload/05](./05_audio_validation_split_and_ai_rejection.md) §5·§6·§11·§12, [music_upload/06](./06_ai_audio_registration.md) §17, [music_upload/08](./08_own_music_list.md) §10, [profile_image/00](../profile_image/00_profile_image_api.md) D7·D8, [user_request_limit/00](../user_request_limit/00_per_account_request_limits.md), [00 공통 규칙](../../api/00_conventions.md) §8·§12, SSOT `AI-032`·`AI-038`·`STORAGE-102`, 서버 협의 002·015·019, NSU-103(GitHub #145)·104·167·205·207·240·241·242

---

## 1. 결정 요약

**`DELETE /api/v1/me/music/{musicId}`는 호출한 ARTIST의 곡을 소프트 삭제한다(`deleted_at`, 사유 `ARTIST_DELETED`, `audio_revision` + 1). 커밋 직후 그 곡의 파일을 지우고, 지우지 못한 파일은 정리 작업이 다시 지운다. 정리 작업은 `music` 행의 정리 칸으로 "삭제했지만 파일 정리를 마치지 않은 곡"을 찾으므로, 삭제 사유와 상관없이 모든 삭제한 곡을 맡는다.**

| 결정 | 내용 | 절 |
|---|---|---|
| 경로·응답 | `DELETE /api/v1/me/music/{musicId}` → `204`, 본문 없음 | §3 |
| 호출 조건 | ARTIST. 계정 상태와 실명 본인확인을 보지 않는다. 요청 한도 `MUSIC`을 쓴다 | §3 |
| 대상 | 호출자의 삭제하지 않은 곡. 없는 곡, 이미 삭제한 곡(사유 무관), 다른 아티스트의 곡은 `404 MUSIC_NOT_FOUND` | §3, Rationale |
| 권리 중단된 곡 | `409 MUSIC_RIGHTS_SUSPENDED`. 곡과 서류를 그대로 둔다(2026-12-10 사용자 결정). NSU-104에서 다시 정한다. 삭제 전에 중단된 채 (운영자가) 지운 곡은 원본만 지우고 이용허락서·등록증을 남긴다 | §3, §5 |
| 삭제 동작 | 소프트 삭제. `audio_revision`만 1 올리고(서버 협의 015 결정 3-7) revision 행은 만들지 않는다(music_upload/04 §4). 곡 행, 신고·동의 기록, 등록 칸, 권리 중단 기록은 남는다 | §4 |
| 잠금·대기 | music_upload/04 §5의 잠금 순서. 쓰기 허가·잠금 대기가 3초를 넘으면 새 코드 `503 MUSIC_DELETE_BUSY`. DB 연결 대기 초과는 공통 `503 SERVER_BUSY`(db_timeouts/03) | §3, §4 |
| 파일 | 커밋 직후 삭제(빠른 길) + 정리 작업(1분마다, 한 번에 100곡, 실패하면 1분부터 두 배씩 최대 1시간 간격) | §5 |
| 정리 상태 | `music`에 칸 4개(`objects_purged_at`, `objects_purge_attempts`, `objects_purge_due_at`, `objects_retain_documents`). 대기열 표를 두지 않는다 | §5, Rationale |
| 저장소를 끈 서버 | 삭제는 `204`(DB만). S3를 부르지 않고 정리 작업도 쉰다. 저장소를 켜면 정리 작업이 밀린 곡을 지운다 | §5 |
| 목록 | 사용자가 지운 곡은 `items`·`deletedItems` 어디에도 없다 | §6 |
| 마이그레이션 | V32: 삭제 사유 CHECK에 `ARTIST_DELETED` 추가, 정리 칸 4개, CHECK 2개, 서류 보존 표시 트리거 1개, 부분 인덱스 1개 | §7 |
| 범위 밖 | 원본·이용허락서 교체 NSU-240, 어떤 곡도 가리키지 않는 파일 정리 NSU-241, AI 서버에 삭제 전달 NSU-242 | §11 |

## 2. 사용 모습

1. 아티스트가 마이페이지 내 곡 목록(04 §1.2)에서 곡의 [삭제]를 누른다. 화면은 "곡을 삭제하면 되돌릴 수 없어요. 추천에서 바로 빠져요."를 보이고 확인을 받는다.
2. 화면이 `DELETE /api/v1/me/music/{musicId}`를 부른다. `204`를 받으면 목록을 다시 부른다. 곡이 `items`에서 빠지고 업로드 자리가 하나 빈다.
3. 그 순간부터 그 곡은 추천 후보, 저장된 추천 결과, 재생 주소 발급에서 빠진다(SSOT `AI-038` "즉시 후보 제외").
4. 서버는 커밋 직후 그 곡의 원본(모든 revision)·이용허락서·등록증을 S3에서 지운다. 지우지 못했으면 정리 작업이 1분 뒤부터 다시 지운다.
5. AI 서버는 NSU-242 전까지 그 곡의 임베딩을 갖고 있다. Spring이 추천 결과에서 삭제한 곡을 빼므로 사용자에게는 보이지 않는다.

## 3. 호출 조건과 검사 순서

| 순서 | 검사 | 실패하면 |
|---|---|---|
| 0 | 본문 없음. `multipart/*` 본문이면 인증보다 먼저 `415`, 앱이 받은 `Content-Length`가 64KiB를 넘으면 그보다 먼저 `413 REQUEST_BODY_TOO_LARGE`(00 §12) | `415`·`413` |
| 1 | 로그인 | `401 AUTHENTICATION_REQUIRED` |
| 1-1 | 시연 서버(`DEMO`)에서는 허용 목록 계정만 통과(NSU-158, `DemoWriteFilter`가 DELETE에도 걸린다) | `403 DEMO_WRITE_NOT_ALLOWED` |
| 1-2 | 곡 API 요청 한도(업로드와 같은 `MUSIC`). 역할 검사(검사 2)는 이보다 먼저 본다 | `429 TOO_MANY_REQUESTS`, `Retry-After` |
| 2 | 역할이 ARTIST. 계정 상태는 보지 않는다 | `403 ACCESS_DENIED` |
| 3 | `musicId` 형식 | `400 INVALID_MUSIC_ID` |
| 4 | 쓰기 허가, 아티스트 잠금, 곡 행 잠금(§4 2)을 합쳐 3초(`music.write-wait`) 안에 얻음 | `503 MUSIC_DELETE_BUSY` |
| 5 | 호출자가 올린, 삭제하지 않은 곡 | `404 MUSIC_NOT_FOUND` |
| 6 | 곡이 권리 신고로 중단되지 않음 | `409 MUSIC_RIGHTS_SUSPENDED` |
| - | 통과 | `204` |

- 순서는 등록 정보 제출(04 §3.2)과 같다. 1-2는 `@UserRequestLimit(RequestBudget.MUSIC)`이고, 역할 검사(`@PreAuthorize`, advisor 순서 200)가 먼저라 EVENT_PARTNER의 `403`은 한도를 쓰지 않는다. 검사 3은 서비스가 하므로 형식이 틀린 요청(`400`)도 한도를 쓴다. 등록 정보 제출과 같다.
- **계정 상태와 실명 본인확인을 보지 않는다.** 정지된 아티스트도 자기 곡을 지울 수 있다. 업로드는 새 내용을 만들어 `ACTIVE`와 본인확인을 요구하지만, 삭제는 아티스트가 자기 데이터를 줄이는 일이다(SSOT `AI-038`). 본인 조회·프로필 삭제와 같다(04 §1.2, 09 §4.1). 탈퇴한 계정의 토큰은 인증 단계에서 `401`이다(authentication/02 D3).
- 삭제할 수 있는 곡: 처리 상태(`PROCESSING`·`ACTIVE`·`FAILED`)와 권리 근거(`DECLARED`·`VERIFIED`·`DEMO_SEED`)를 가리지 않는다. 시연 시드 곡은 시드가 곡마다 새 키로 파일을 올리므로(`DemoMusicSeed`) 지워도 다음 시드에 영향이 없다.
- **이미 삭제한 곡은 `404`다.** AI 거절로 서버가 지운 곡도 같다. 화면은 `404`를 "이미 삭제됨"으로 보고 목록을 다시 부른다(Rationale).
- **권리 중단된 곡은 `409 MUSIC_RIGHTS_SUSPENDED`다(2026-12-10 사용자 결정).** 분쟁 중인 곡의 이용허락서를 지울지 보존할지(music_upload/02 §8 남은 결정 5)가 정해지지 않았다. 지우면 되돌릴 수 없으므로 NSU-104가 정할 때까지 곡과 서류를 그대로 둔다. 허용으로 바꾸면 이 검사만 뺀다. 중단된 곡을 지우는 쓰기는 DB 트리거가 서류 보존 곡으로 표시한다(§5).
- DB 연결을 연결 대기 상한 안에 빌리지 못하면 등록 정보 제출과 같은 규칙을 따른다(04 §2.3 마지막 항목). 전역 처리기의 공통 `503 SERVER_BUSY`와 `Retry-After: 1`이다([db_timeouts/03](../db_timeouts/03_connection_wait_response.md) Decision 5). **2026-12-12 바뀜:** 이 PR(#423)이 먼저 머지돼 유스케이스 전체를 `MusicTransactions.unlessConnectionWaitEnds(MUSIC_DELETE_BUSY, …)`로 감싸 `503 MUSIC_DELETE_BUSY`였다. 나중에 머지된 #389(NSU-226)가 감싸기를 없애고 계약 04 §1.3·§4·§5의 삭제 문장을 함께 고쳤다(§8).

## 4. 삭제 동작

`MusicDeletions.delete(artistId, musicId)`(새 클래스)가 `MusicTransactions.write(deadline, MUSIC_DELETE_BUSY, scope -> …)` 안에서 다음을 한다.

1. `scope.lockArtistOfAnyStatus(artistId)`: `users` 행 `FOR SHARE`(상태 조건 없음) → `pg_advisory_xact_lock(hashtextextended('music:' || artist_id, 0))`. 순서는 music_upload/04 §5와 같다. 이 메서드의 주석은 "계정 상태를 보지 않는 쓰기(서버의 AI 거절 처리, 아티스트의 곡 삭제)"로 고친다.
2. 호출자의 삭제하지 않은 곡 행을 잠그고 중단 여부를 읽는다.

   ```sql
   SELECT suspended_at IS NOT NULL FROM music
   WHERE id = :musicId AND artist_id = :artistId AND deleted_at IS NULL
   FOR NO KEY UPDATE
   ```

   행이 없으면 `404`, 값이 `true`(중단된 곡)면 `409`다. 롤백하므로 바뀐 것이 없다.
3. 잠근 행을 조건부 UPDATE로 지운다.

   ```sql
   UPDATE music
   SET deleted_at = now(), deleted_reason = 'ARTIST_DELETED', audio_revision = audio_revision + 1
   WHERE id = :musicId AND artist_id = :artistId AND deleted_at IS NULL AND suspended_at IS NULL
   ```

   조건은 2와 같다. 2에서 행을 잠갔으므로 1행이다. 0행이면 `IllegalStateException`(`500`)이다.
4. `findObjectKeys`(모든 revision의 원본, 이용허락서, 등록증. §5 3과 같은 조회라 서류 보존 곡의 서류는 고르지 않는다)의 키를 `scope.deleteAfterCommit`에 넣는다. 저장소를 끈 서버는 넣지 않는다(§5).
- **판정과 쓰기를 곡 행 잠금 하나 안에 둔다.** 운영자 SQL의 권리 중단·재개는 아티스트 잠금을 잡지 않고 곡 행만 바꾼다. 삭제가 행을 먼저 잠그면 그 변경은 삭제가 끝날 때까지 기다린다. 그 변경이 먼저 잠갔으면 삭제는 그 커밋을 기다렸다가 마지막으로 커밋된 값을 읽는다. 그래서 재개가 먼저면 `204`, 삭제 판정이 먼저면 `409`이고, 곡이 남아 있는데 `404`로 답하는 경우가 없다.
- 이전 설계(조건부 UPDATE가 0행이면 다시 조회해 까닭을 가름)는 두 문장 사이에 재개가 커밋되면 살아 있는 곡을 `404`로 답했다(2026-12-11 PR #423 리뷰). 화면은 `404`를 "이미 삭제됨"으로 처리한다.
- UPDATE의 조건은 잠금 규칙 밖의 쓰기가 있어도 중단된 곡이나 이미 지운 곡을 지우지 않는 마지막 방어선이다.
- 곡 행 잠금도 검사 4의 대기 상한 안에서 기다린다. 잠그기 직전에 마감까지 남은 시간으로 `lock_timeout`을 다시 건다(`MusicTransactions.Scope`가 다른 잠금 앞에서 하는 것과 같다). PostgreSQL은 `lock_timeout`을 잠금 시도마다 새로 재므로, 다시 걸지 않으면 아티스트 잠금에 쓴 시간과 별개로 곡 행을 또 3초 기다린다(2026-12-11 PR #423 Codex 리뷰). 운영자 SQL이 곡 행을 상한보다 오래 쥐면 `503 MUSIC_DELETE_BUSY`다.
- 잠금 순서는 아티스트 잠금 → 곡 행이다. 곡 행을 먼저 잡고 아티스트 잠금을 기다리는 쓰기가 없어 교착이 생기지 않는다(정리 작업은 삭제한 곡의 행만 잠근다).
- revision 행을 만들지도 바꾸지도 않는다(music_upload/04 §4. 서버 협의 015 결정 3-7은 삭제 때 번호를 올리는 것만 정한다). `PROCESSING` revision은 그대로 남지만 AI 등록 대상 조회(`eligibleSql`)가 `m.deleted_at IS NULL`과 `r.audio_revision = m.audio_revision`으로 빼고, 결과를 쓰는 `finishProcessing`도 삭제한 곡을 건너뛴다. 이미 원본을 읽고 있던 AI 등록 작업은 원본이 지워져 실패할 수 있고, 그 결과도 버려진다.
- 커밋 결과를 모르면(music_upload/04 §6 Unknown) `500`이고 빠른 삭제를 하지 않는다. 실제로 커밋됐으면 정리 작업이 지운다. 커밋되지 않았으면 곡이 남아 있고 화면이 다시 부르면 된다.
- 지운 키는 객체마다 새 UUID라(music_upload/04 §6 "키를 소유하는 규칙") 같은 파일로 다시 올린 새 곡의 객체와 겹치지 않는다.

**동시에 오는 쓰기**

| 경쟁 | 결과 |
|---|---|
| 같은 곡을 동시에 두 번 삭제 | 아티스트 잠금으로 한 줄로 선다. 하나는 `204`, 나중 것은 `404`. `audio_revision`은 1만 오른다 |
| 삭제와 AI 거절 창구(music_upload/05 §6) | 같은 잠금을 잡는다. 삭제가 먼저면 창구는 `NOT_APPLICABLE`, 창구가 먼저면 삭제가 `404`. 번호는 1만 오른다 |
| 삭제와 등록 정보 제출 | 같은 잠금을 잡아 한 줄로 선다. 삭제가 먼저 커밋되면 제출은 저장할 때 검사 4를 다시 확인해 `404`이고 등록증을 남기지 않는다(04 §3.2 검사 13). 제출이 먼저 커밋되면 제출은 성공하고, 뒤의 삭제는 `204`이며 새 등록증도 지울 키에 든다(`findObjectKeys`가 잠금 안에서 읽는다) |
| 삭제와 업로드 | 같은 잠금을 잡는다. 업로드의 곡 수 검사는 잠금 안에서 세므로 삭제 직후의 업로드는 빈 자리를 본다 |
| 삭제와 AI 등록 결과 쓰기 | 결과 쓰기(`RevisionTransitions`의 `activate`·`fail`)도 같은 아티스트 잠금을 잡아 한 줄로 선다(music_upload/06 §9). 삭제가 먼저 커밋되면 결과 쓰기의 조건부 UPDATE(`m.deleted_at IS NULL`)가 0행이라 `NOT_APPLICABLE`이고 점유만 푼다. 결과 쓰기가 먼저면 삭제가 그 뒤에 한다. 삭제가 잠금을 오래 쥐어 결과 쓰기가 대기 상한을 넘으면 그 시도는 `NOT_COUNTED`로 풀린다(06 §9). 잠금 없이 도는 것은 시도 표 점유뿐이다 |
| 삭제와 권리 중단·재개(운영자 SQL, NSU-104) | 곡 행 잠금으로 한 줄로 선다. 재개가 먼저 커밋되면 기다렸던 삭제는 `204`다. 삭제가 먼저 잠가 중단을 확인하면 `409`이고, 재개는 삭제가 끝난 뒤 적용된다. 중단이 먼저면 `409`, 삭제가 먼저면 중단은 이미 지운 행에 쓴다(서류 보존 판정은 §5) |
| 삭제와 정리 작업 | 정리 작업은 삭제한 곡의 행만 잠근다(`FOR NO KEY UPDATE SKIP LOCKED`). 삭제는 삭제하지 않은 곡의 행만 바꾸므로 같은 행을 다투지 않는다 |

## 5. 파일 삭제: 빠른 길과 정리 작업

**빠른 길**: 커밋하면 `MusicTransactions`가 쓰기 허가를 놓은 뒤 `deleteAfterCommit`의 키를 `DeleteObjects` 한 번으로 지운다(music_upload/04 §6). 키는 많아야 7개(원본 1, 이용허락서 5, 등록증 1)다. 실패하면 키마다 WARN을 남기고 응답(`204`)은 바꾸지 않는다. AI 거절 창구도 지금처럼 같은 길을 쓴다.

**정리 작업**: 빠른 길이 실패하거나, 커밋 직후 서버가 멈추거나, 커밋 결과를 몰라 지우지 않은 경우를 맡는다. 판정은 `music` 행 하나로 한다.

| 칸 | 뜻 |
|---|---|
| `objects_purged_at timestamptz` | 정리 작업이 그 곡의 모든 키를 지웠다고 확인한 시각. 비어 있으면 정리할 곡이다 |
| `objects_purge_attempts integer NOT NULL DEFAULT 0` | 정리 작업이 그 곡을 맡은 횟수 |
| `objects_purge_due_at timestamptz` | 다음에 맡을 수 있는 시각. 비어 있으면 바로 맡는다 |
| `objects_retain_documents boolean NOT NULL DEFAULT false` | 서류 보존 곡(아래)이다. 삭제하는 쓰기에서 DB 트리거만 정하고, 그 뒤에는 바뀌지 않는다 |

1분마다(`music.deleted-file-sweep.interval`, 기본 `PT1M`. 1초~1시간만 받고 범위 밖이면 서버 시작을 막는다. 상한 1시간은 아래 "실패해도 다음 1시간 안에 다시 지운다"에서 왔다) 다음을 한다.

1. 저장소를 끈 서버(`music.storage.enabled=false`)면 아무것도 하지 않는다.
2. 맡을 곡을 빌린다. 이 문장 하나로 커밋한다.

   ```sql
   WITH due AS MATERIALIZED (
       SELECT id FROM music
       WHERE deleted_at IS NOT NULL AND objects_purged_at IS NULL
           AND COALESCE(objects_purge_due_at, deleted_at) <= now()
       ORDER BY COALESCE(objects_purge_due_at, deleted_at), id
       LIMIT :batchSize
       FOR NO KEY UPDATE SKIP LOCKED)
   UPDATE music m
   SET objects_purge_attempts = m.objects_purge_attempts + 1,
       objects_purge_due_at = now() + least(interval '1 minute' * power(2, least(m.objects_purge_attempts, 6)), interval '1 hour')
   FROM due
   WHERE m.id = due.id
   RETURNING m.id, m.objects_purge_attempts
   ```

   - `COALESCE(objects_purge_due_at, deleted_at) <= now()`는 "다음 시각이 없거나 지났다"와 같다(다음 시각이 없으면 `deleted_at`은 이미 지난 시각이다). 정렬과 같은 식으로 써서 부분 인덱스(§7)를 범위로 읽고 `LIMIT`에서 멈춘다.
3. 빌린 곡들의 키를 한 번에 읽는다. 서류 보존 곡(아래)의 이용허락서·등록증은 읽지 않는다. 이 조회는 지울 키를 고르는 유일한 조회다. 커밋 직후 삭제(`findObjectKeys`), 정리 작업, 수동 파기(§7 롤백, music_upload/05 §12 조건 5)가 모두 이 조회를 쓰므로 세 경로가 고르는 키가 같다.

   ```sql
   SELECT r.music_id, r.object_key FROM music_audio_revisions r WHERE r.music_id IN (:ids)
   UNION ALL
   SELECT l.music_id, l.object_key FROM music_rights_licenses l JOIN music m ON m.id = l.music_id
   WHERE l.music_id IN (:ids) AND NOT m.objects_retain_documents
   UNION ALL
   SELECT m.id, m.registration_certificate_key FROM music m
   WHERE m.id IN (:ids) AND m.registration_certificate_key IS NOT NULL
       AND NOT m.objects_retain_documents
   ```

   두 표는 `music_id`로 시작하는 인덱스가 이미 있다(V19 `pk_music_audio_revisions`, `idx_music_rights_licenses_music_id`).
4. 트랜잭션 밖에서 키를 지운다. `PrivateObjectStore.delete`는 삭제가 확인된 키(원래 없던 키 포함)의 집합을 돌려주도록 바꾼다. 1,000개씩 나눠 부르고, 한 묶음이 `SdkException`으로 실패해도 나머지 묶음을 보내는 것은 지금과 같다. 실패한 묶음의 키와 응답 `errors()`의 키는 집합에서 뺀다. 지금 키마다 남기는 WARN은 그대로 둔다. 빠른 길(커밋 뒤 삭제)은 결과를 쓰지 않는다. `ProfileImageStore.deleteAll`과 돌려주는 값은 같지만, 그쪽은 호출 실패를 예외로 던지고 이쪽은 묶음 실패를 집합에서 빼는 점이 다르다. 정리 작업은 예상하지 못한 예외도 "아무것도 지우지 못함"으로 본다.
5. 키를 모두 지운 곡(키가 없던 곡 포함)만 표시한다: `UPDATE music SET objects_purged_at = now() WHERE id IN (:ids) AND deleted_at IS NOT NULL AND objects_purged_at IS NULL`.
6. 표시하지 못한 곡 가운데 `objects_purge_attempts`가 5를 넘은 곡은 곡마다 WARN 한 줄(`musicId`, 횟수)을 남긴다.

- 한 번에 100곡(`music.deleted-file-sweep.batch-size`, 1~1,000, 범위 밖이면 서버 시작을 막는다)이다. 곡마다 키가 많아야 7개라 기본값(키 700개 이하)이면 `DeleteObjects` 한 번(1,000개)에 든다. 더 크게 잡으면 4처럼 1,000개씩 나눠 부른다.
- 빌릴 때 다음 시각을 먼저 미룬다. 미루는 길이는 실패 뒤 재시도 간격(처음 1분, 그 뒤 2·4·8·16·32분, 최대 1시간)과 인수 시간 가운데 긴 쪽이다. 2의 SQL에서 `objects_purge_due_at`은 `now() + greatest(재시도 간격, 인수 시간)`이다.
- **인수 시간은 한 묶음의 최장 처리 시간이다**: `DeleteObjects` 호출 수(`batch-size` × 곡당 키 7 ÷ 1,000, 올림) × `music.storage.api-call-timeout`(시도별 상한과 SDK 재시도를 합친 상한) + 30초(키 조회·표시 SQL과 스레드 지연 여유). 설정에서 서버 시작 때 한 번 계산한다. 기본값(100곡, 15초)이면 45초라 재시도 간격 1분이 그대로이고, 1,000곡이면 135초다. 그래서 처리 중인 곡을 다른 서버가 다시 맡지 않는다(NSU-103 작업 범위 "한 곡은 한 서버만 맡는다"). 작업 중 서버가 멈추면 그 곡은 미룬 시각에 다른 서버가 다시 맡는다.
  - 이전 설계는 재시도 간격만 썼다. 1,000곡 묶음이 S3 호출에만 최대 105초를 쓰면, 첫 인수 뒤 60초에 다른 서버가 같은 곡을 다시 맡아 S3 호출과 시도 횟수가 겹쳤다(2026-12-11 PR #423 리뷰).
  - 인수 시간을 넘는 지연(GC 멈춤, DB 지연)으로 두 서버가 같은 곡을 맡아도, 없는 키 삭제는 성공이고 표시는 조건부라 결과가 같다. 인수 시간은 SDK 상한 안의 처리에서 겹침을 막고, 그 밖의 지연에서는 결과가 같다는 성질이 지킨다.
  - 곡당 키 7은 원본 1, 이용허락서 5, 등록증 1이다. 교체(NSU-240)로 곡당 키가 늘면 이 값도 함께 고친다(§11).
- 서버 여러 대가 함께 돌아도 `SKIP LOCKED`로 나눈다. 정리 작업은 전용 스레드 하나(`ThreadPoolTaskScheduler`, `@Bean(defaultCandidate = false)`)에서 돈다. 느린 S3 호출이 다른 `@Scheduled` 작업(AI 등록 등)을 밀지 않게 하기 위해서다(profile_image/00과 같다).
- 표시는 정리 작업만 한다. 빠른 길은 표시하지 않는다. 그래서 빠른 길이 성공한 곡도 정리 작업이 한 번 더 지운다(없는 키 삭제, 곡당 S3 호출 몫 하나). "표시된 곡은 키를 모두 지웠다"를 한 곳이 보장한다.
- **삭제한 곡에는 키가 더해지지 않는다.** 키를 더하는 쓰기(업로드, 등록 정보 제출, 앞으로의 교체 NSU-240)는 모두 삭제하지 않은 곡만 받는다. 그래서 3에서 읽은 키를 지우면 그 곡의 정리가 끝난다. 삭제를 되돌리는 기능은 없다. 생기면 정리 칸을 함께 다시 본다.
- **서류 보존 곡: 삭제하는 쓰기가 행을 잠갔을 때 이미 권리 중단된 곡**(`objects_retain_documents = true`)은 원본(모든 revision)만 지우고 이용허락서·등록증을 남긴 뒤 표시한다. 앱으로는 중단된 곡을 지울 수 없지만(§3) 운영자 SQL로 이런 곡이 생길 수 있다. 분쟁 서류를 남긴다는 Q2 결정을 서류에만 적용하고, 분쟁 증빙이 아닌 원본은 7일 기한대로 지운다.
  - **표시는 DB 트리거 한 곳이 정한다**(V32 `trg_music_retain_documents_on_delete`). `deleted_at`이 비어 있다가 채워지는 UPDATE에서 그 행의 `suspended_at`이 차 있으면 `true`, 아니면 `false`로 쓴다. 그 밖의 UPDATE에서는 이전 값을 그대로 둔다. 앱·운영자 SQL·앞으로의 기능(NSU-104) 어느 경로로 지워도 같은 판정이다.
  - 판정 기준은 행 잠금 순서다. 시각(`now()`)을 비교하지 않는다. `now()`는 트랜잭션 시작 시각이라, 먼저 `BEGIN`한 중단이 나중에 적용되면 순서가 뒤집히기 때문이다(2차 리뷰 지적). UPDATE는 행을 잠근 뒤 마지막으로 커밋된 행을 다시 읽으므로, 중단이 먼저 커밋됐으면 삭제가 그것을 보고 `true`가 된다. 삭제가 먼저 잠갔으면 중단은 삭제 커밋을 기다렸다가 이미 삭제된 행에 쓰고, 표시는 `false`로 남는다.
  - 삭제 뒤에 중단한 곡은 서류를 남기지 않는다. 그 곡의 서류는 커밋 직후 이미 지웠을 수 있어, 남길지가 정리 작업의 진행에 따라 달라지지 않게 하기 위해서다.
  - 재개(`suspended_at`을 비움, runbook의 정식 재개·시험 중단 해제)는 표시를 바꾸지 않는다. 정리 전에 재개해도 서류가 남고, 정리 뒤에 재개해도 NSU-104가 표시로 찾는다.
  - 빠른 길은 이 경우를 만나지 않는다. 사용자 삭제와 AI 거절 창구는 모두 중단되지 않은 곡만 지운다(§3 검사 6, music_upload/05 §5). 그래도 같은 키 조회를 쓰므로 만나더라도 서류를 고르지 않는다.
  - 남긴 서류는 행이 계속 가리키므로(`music_rights_licenses`, `registration_certificate_key`) NSU-104가 보존 기간을 정한 뒤 `objects_retain_documents = true`로 찾는다.
  - 1·2차 리뷰가 같은 종류(중단과 삭제의 순서)를 지적했다. 경로를 하나씩 막지 않고, 판정을 삭제 쓰기의 행 잠금 한 곳(트리거)으로 옮겨 이 종류 전체를 닫았다.
- **늦은 PUT이 없어 두 번 지우지 않는다.** 곡 파일은 서버가 PUT하고 곡 행은 PUT이 끝난 뒤 커밋된다. 프로필 이미지(profile_image/00 D8)는 브라우저가 서명 URL로 직접 올려, 삭제 뒤에 도착하는 PUT 때문에 두 번 지운다.
- **배포 전에 지운 곡도 맡는다.** V32는 기존 행의 `objects_purged_at`을 비워 두므로, 이미 AI 거절로 지운 곡도 첫 실행에서 다시 지운다. 채워 넣는 작업이 없다. `AiInputRejections`의 `shortcut:` 주석("지우지 못한 객체는 WARN만 남는다")을 지운다.
- **저장소를 끈 서버**: 삭제는 DB만 바꾸고 `204`다. S3 버킷 설정이 없어 부를 수 없고, 버킷의 영구 삭제 검사(music_upload/04 §6)도 저장소를 켤 때만 한다. 저장소를 다시 켜면 정리 작업이 밀린 곡을 지운다(행 상태로 판정하므로 놓치지 않는다). 쓰기 허가는 저장소와 상관없이 쓰지만, "쓰기 허가 수 < DB 최대 연결 수" 시작 검사(`musicWritePermitsFitConnectionPool`)는 지금처럼 저장소를 켠 서버에서만 한다. 저장소를 끈 서버는 개발·테스트용이고(운영 서버는 저장소를 켠다), 다른 기능의 테스트가 DB 연결 1~2개로 연결 점유를 검증하므로 검사를 걸면 그 테스트가 뜨지 않는다(PR #423 첫 CI에서 7개 실패). 저장소를 끈 서버에서 쓰기 허가가 연결 수 이상이면 삭제가 몰릴 때 다른 API가 연결을 기다릴 수 있다. 개발·테스트 서버의 한계로 둔다.
- 7일 기한(SSOT `AI-038`·`STORAGE-102`): 정상이면 커밋 직후, 실패해도 다음 1시간 안에 다시 지운다. S3가 며칠 동안 계속 실패하면 1시간마다 WARN이 남는다. 운영자는 그 WARN을 보고 처리한다. 기한을 지키지 못하는 경우가 둘 있다. 저장소를 끈 동안(운영 서버는 저장소를 켠다)과, 서류 보존 곡의 이용허락서·등록증(Q2 결정으로 남긴다. NSU-104가 정한다. 원본은 기한대로 지운다)이다. 앱 롤백으로 정리 작업이 멈춘 동안은 §7의 롤백 조건을 따른다. SSOT 반영은 §10에 적었다.

## 6. 읽는 쪽 영향

바꿀 코드가 없다. 모두 `deleted_at IS NULL`을 이미 본다.

| 읽는 쪽 | 삭제한 곡 |
|---|---|
| 내 곡 목록(04 §1.2) | `items`에 없다. `deletedItems`는 `deleted_reason = 'AI_INPUT_REJECTED'`만 넣으므로 사용자가 지운 곡은 어디에도 없다(Rationale) |
| 곡 수 한도(`AI-032`) | 세지 않는다. 바로 새 곡을 올릴 수 있다 |
| 같은 파일 재업로드(04 §2.3) | 비교 대상이 아니다. 검사 5-1(AI 거절 기간)은 `AI_INPUT_REJECTED`만 보므로, 지운 곡과 같은 파일은 `201`이다. 권리 중단 기록이 있으면 `409`(NSU-104) |
| 등록번호 중복(04 §3.2 검사 9) | 부분 유니크 인덱스가 삭제한 곡을 빼므로, 지운 곡의 등록번호를 다른 곡에 낼 수 있다 |
| 추천 후보·저장된 추천·재생 주소(02 §1.2·§2.5·§4.2) | 빠진다 |
| AI 등록(music_upload/06) | 대상에서 빠진다(§4) |
| Trust Profile `COPYRIGHT`(01 §4.3) | 삭제한 곡은 세지 않는다(`findMatchedRegistries`) |

## 7. V32 마이그레이션

```sql
-- 아티스트의 곡 삭제와 삭제한 곡의 파일 정리 (ADR music_upload/09, NSU-103)
-- ALTER TABLE이 곡 쓰기를 오래 막지 않게 잠금 대기를 3초로 둔다(V19·V21과 같은 이유)
SET LOCAL lock_timeout = '3s';

ALTER TABLE music
    DROP CONSTRAINT ck_music_deleted_reason,
    ADD CONSTRAINT ck_music_deleted_reason CHECK (deleted_reason IN ('AI_INPUT_REJECTED', 'ARTIST_DELETED')),
    ADD COLUMN objects_purged_at TIMESTAMPTZ,
    ADD COLUMN objects_purge_attempts INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN objects_purge_due_at TIMESTAMPTZ,
    ADD COLUMN objects_retain_documents BOOLEAN NOT NULL DEFAULT false,
    ADD CONSTRAINT ck_music_objects_purge_attempts CHECK (objects_purge_attempts >= 0),
    -- 정리 칸은 삭제한 곡에만 쓴다
    ADD CONSTRAINT ck_music_objects_purge_only_deleted CHECK (
        deleted_at IS NOT NULL
        OR (objects_purged_at IS NULL AND objects_purge_due_at IS NULL AND objects_purge_attempts = 0
            AND NOT objects_retain_documents));

-- 이미 중단과 삭제가 함께 된 행은 어느 쪽이 먼저였는지 알 수 없어 서류를 남긴다(남기는 쪽은 되돌릴 수 있다)
UPDATE music SET objects_retain_documents = true
WHERE deleted_at IS NOT NULL AND suspended_at IS NOT NULL;

-- 서류 보존 표시는 삭제하는 쓰기에서만 정하고 그 뒤에는 바꾸지 않는다 (ADR music_upload/09 §5)
CREATE FUNCTION music_retain_documents_on_delete() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.deleted_at IS NULL AND NEW.deleted_at IS NOT NULL THEN
        NEW.objects_retain_documents := NEW.suspended_at IS NOT NULL;
    ELSE
        NEW.objects_retain_documents := OLD.objects_retain_documents;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_music_retain_documents_on_delete
    BEFORE UPDATE ON music
    FOR EACH ROW EXECUTE FUNCTION music_retain_documents_on_delete();

-- 정리 작업이 맡을 곡. 키는 정리 작업의 정렬과 같다. 정리를 마치면 인덱스에서 빠지므로 크기가 밀린 곡 수만큼이다
CREATE INDEX idx_music_objects_purge_pending ON music ((COALESCE(objects_purge_due_at, deleted_at)), id)
    WHERE deleted_at IS NOT NULL AND objects_purged_at IS NULL;
```

- `ALTER TABLE` 한 문장이라 `ACCESS EXCLUSIVE` 잠금을 한 번만 잡는다. 상수 기본값 칸 추가는 테이블을 다시 쓰지 않는다. CHECK 두 개와 다시 건 사유 CHECK는 기존 행을 한 번 읽는다. `music`은 아티스트당 3곡이라 작아서 `NOT VALID` → `VALIDATE`로 나누지 않는다. 인덱스도 같은 이유로 `CONCURRENTLY`를 쓰지 않는다(Flyway 트랜잭션 안에서 쓸 수 없기도 하다).
- `ck_music_deleted_reason_pair`(사유와 `deleted_at`은 함께 있다)는 그대로 둔다.
- 트리거는 V11·V13·V29와 같은 방식(`BEFORE` 행 트리거, 함수 하나)이다. INSERT는 `deleted_at`이 비어 있어 CHECK가 표시를 `false`로 묶는다. 삭제를 되돌리는 UPDATE는 표시가 `true`면 CHECK에 걸린다(되돌리는 기능은 없다).
- 잠금을 3초 안에 얻지 못하면 마이그레이션이 실패하고 서버가 뜨지 않는다. 다시 배포한다.
- 번호: V32. V31(design-nsu-235, #421)이 먼저 머지되고 이 PR이 뒤따른다. V30은 비워 둔다(#420은 V34로 옮겼다). Flyway는 번호 사이 빈칸을 허용한다. `outOfOrder`가 꺼져 있어 머지 순서가 번호 순서와 같아야 하므로, 머지 순서가 다시 바뀌면 나중 PR이 번호를 옮긴다.

**롤백**

- 앱만 이전 버전으로 되돌리는 것은 DB 면에서 안전하다. 이전 앱은 새 칸을 모르고, 새 칸은 기본값이 있어 이전 앱의 INSERT가 통과한다. 이전 앱의 삭제(AI 거절 창구)는 `AI_INPUT_REJECTED`만 쓴다. `ARTIST_DELETED` 행은 이전 앱의 목록에도 나오지 않는다(`deletedItems`가 사유로 거른다).
- 단, 이전 앱에는 정리 작업이 없어 7일 기한을 지킬 것이 없다. 롤백 전에 `SELECT count(*), min(deleted_at) FROM music WHERE deleted_at IS NOT NULL AND objects_purged_at IS NULL`로 밀린 곡을 본다. 밀린 곡이 있으면 롤백한 동안 날마다 이 조회를 하고, 가장 오래된 곡이 삭제 뒤 6일이 되기 전에 새 버전을 다시 배포하거나 music_upload/05 §12 조건 5의 수동 파기 절차(삭제한 곡의 키를 §5 3의 조회로 골라 지운다. 서류 보존 곡은 원본 키만 나온다)를 한다. 롤백 중에 새로 지운 곡도 같다.
- DB는 앞으로만 간다. 되돌려야 하면 그때의 가장 큰 번호 다음 마이그레이션(롤백 마이그레이션)으로 정리 칸 3개(`objects_purged_at`, `objects_purge_attempts`, `objects_purge_due_at`)와 그 CHECK·인덱스만 지운다. `objects_retain_documents` 칸, 트리거 `trg_music_retain_documents_on_delete`와 그 함수는 롤백 마이그레이션에서도 남긴다. 이 칸은 중단된 채 지운 뒤 재개한 곡을 서류 보존 곡으로 알아볼 유일한 기록이고(재개하면 `suspended_at`이 비어 다시 알 수 없다), 수동 파기 조회(§5 3)가 이 칸을 쓴다. 칸만 지우면 트리거가 없는 칸을 가리켜 이전 앱의 `music` UPDATE가 실패하므로 셋은 함께 남긴다. `ck_music_objects_purge_only_deleted`를 지우면 "삭제하지 않은 곡은 `false`" 검사를 별도 CHECK로 다시 건다. 셋을 지워야 하는 날이 오면 그 전에 보존 기록을 옮기고 수동 파기 조회를 바꾼다(NSU-104가 보존 기간을 정한 뒤).
- 롤백 검증: 중단 → SQL 삭제 → 재개한 곡이 롤백 마이그레이션 뒤에도 `objects_retain_documents = true`이고, 수동 파기 조회가 그 곡의 원본 키만 돌려주며, 이전 앱의 곡 UPDATE(업로드·AI 거절 창구)가 성공한다.
- 사유 CHECK를 `AI_INPUT_REJECTED`만으로 되돌리는 것은 `ARTIST_DELETED` 행이 없을 때만 할 수 있다. 사용자가 지운 곡의 사유를 바꾸면 기록이 틀려지므로 그 행이 있으면 CHECK를 그대로 둔다.

## 8. 코드 위치

| 무엇 | 어디 |
|---|---|
| 컨트롤러 | `MusicController`에 `@DeleteMapping("/api/v1/me/music/{musicId}")`(이 컨트롤러는 클래스 수준 `@RequestMapping`이 없어 다른 메서드처럼 전체 경로를 적는다), `@ResponseStatus(NO_CONTENT)`, `@PreAuthorize("hasRole('ARTIST')")`, `@UserRequestLimit(RequestBudget.MUSIC)`, OpenAPI 응답 `204`·`400`·`401`·`403`·`404`·`409`·`429`·`503` |
| 삭제 | 새 클래스 `MusicDeletions`(`CopyrightRegistrations`처럼 `parseMusicId`, 연결 대기 처리, `transactions.write`). SQL은 `MusicTable`에 메서드 둘(곡 행을 잠그는 판정 조회, 조건부 UPDATE) |
| 오류 코드 | `ErrorCode.MUSIC_DELETE_BUSY`(`503`, "다른 변경을 처리하고 있습니다. 잠시 후 다시 시도해 주세요."). `COPYRIGHT_REGISTRATION_BUSY` 옆에 둔다 |
| 정리 작업 | 새 클래스 `DeletedMusicFileSweeper`와 SQL을 가진 새 클래스 하나. 설정·전용 스케줄러 빈은 새 설정 클래스에 둔다. `MusicConfig`는 삭제 빈 하나만 더한다(시작 검사는 바꾸지 않는다. §5) |
| 저장소 | `PrivateObjectStore.delete`가 삭제가 확인된 `Set<ObjectKey>`를 돌려준다(§5 4). `S3PrivateObjectStore`와 테스트 대역을 함께 고치고, 묶음 실패와 키별 실패를 둘 다 테스트한다. 기존 WARN 문구를 단정하는 `S3PrivateObjectStoreIntegrationTest`는 그대로 통과해야 한다 |
| 설정 | `config/music.properties`에 `music.deleted-file-sweep.interval=PT1M`, `music.deleted-file-sweep.batch-size=100` |
| 지울 주석 | `AiInputRejections`의 `shortcut:` 한 줄 |
| Lombok 검사 목록 | 새 `src/main/java` 파일을 `lombok-style-files.txt`에 더한다 |

- 열린 PR과 겹치는 곳: #389가 `MusicTransactions`·`MusicUploads`·`CopyrightRegistrations`·`ErrorCode`·`lombok-style-files.txt`를 고치고, #388이 `MusicConfig`를 고친다. 그래서 정리 작업은 `MusicConfig`가 아니라 새 설정 클래스에 두고, 나머지는 다른 줄을 고친다. 먼저 머지된 쪽에 맞춘다.
- 연결 대기(§3 마지막 항목): 구현을 시작할 때 #389가 main에 있으면 `MusicDeletions`는 `unlessConnectionWaitEnds`로 감싸지 않고 전역 처리기를 따른다. 없으면 `CopyrightRegistrations`처럼 감싸 `MUSIC_DELETE_BUSY`로 답한다. 이 PR이 먼저 머지되면 #389가 `MusicDeletions`의 감싸기도 함께 없앤다(지휘 세션이 #389 세션에 알린다). 이 PR이 먼저 머지됐고, #389가 감싸기를 없앴다(2026-12-12).

## 9. 테스트 기준

계약 04 §5의 "삭제" 행이 기준이다. 아래는 원칙을 지키는 테스트다.

| 원칙 | 테스트 |
|---|---|
| 살아 있는 곡의 파일은 지우지 않는다 | 곡을 지우고 같은 파일로 새 곡을 올린 뒤 정리 작업을 돌리면, 새 곡의 원본·이용허락서가 저장소에 남는다. 다른 아티스트의 곡과 지우지 않은 내 다른 곡의 파일도 남는다 |
| 표시된 곡은 키를 모두 지웠다 | 저장소 대역이 키 하나를 지우지 못했다고 답하면 그 곡은 표시되지 않고, 다음 실행에서 지우면 표시된다 |
| 서버 여러 대 | 정리 작업 두 개를 동시에 돌려도 각 곡이 표시되고, 삭제하지 않은 곡의 파일은 남는다. 빌린 곡의 다음 시각은 재시도 간격과 인수 시간 가운데 긴 쪽만큼 미뤄진다(인수 시간이 1분보다 긴 설정과 짧은 설정 둘 다). 한 정리 작업이 느린 저장소 대역에서 묶음을 처리하는 동안 다른 정리 작업은 그 곡을 맡지 않는다 |
| 정리 칸은 삭제한 곡에만 | 삭제하지 않은 곡에 `objects_purged_at`을 쓰면 DB가 거절한다(`ck_music_objects_purge_only_deleted`) |
| 삭제 사유 | `deleted_reason = 'OTHER'`는 DB가 거절한다. `ARTIST_DELETED`는 받는다 |
| 중단된 곡 | 중단된 곡은 `409`이고 행·파일이 그대로다. 중단된 곡을 SQL로 지우면 트리거가 표시하고, 정리 작업 뒤 원본이 사라지고 이용허락서·등록증이 남는다. 삭제한 뒤에 중단한 곡은 서류까지 지운다. 중단 트랜잭션을 먼저 열고(`BEGIN`, `now()` 고정) 삭제를 먼저 커밋한 뒤 중단을 커밋해도 서류까지 지운다. 정리 전·후에 재개(`suspended_at = NULL`)해도 표시와 남는 파일이 그대로다. 표시를 직접 바꾸는 UPDATE는 효과가 없다. 재개 트랜잭션이 곡 행을 먼저 잠그고 커밋하면 기다렸던 삭제는 `204`이고, 삭제가 먼저 행을 잠가 중단을 확인하면 `409`다 |
| 세 경로의 키 | 같은 곡 데이터(서류 보존 곡 포함)에서 커밋 직후 삭제·정리 작업·수동 파기 조회가 고르는 키가 같다(한 조회를 쓴다) |
| 계정 상태 | `SUSPENDED` 아티스트도 `204` |

## 10. 범위와 다른 문서

이 PR이 고치는 문서:

- 계약 04: 머리말, §0, §1 표와 본문 줄, §1.2(한도·화면 문장), 새 §1.3, §2.3·§2.4·§3.2의 "NSU-103 정리 작업" 문장, §4 머리말과 표, §5 삭제 행, §6 행.
- music_upload/04 §4·§5·§6·§12, music_upload/05 §5·§6·§11·§12, music_upload/02 §8 남은 결정 5, music_upload/08 §10의 NSU-103 행, music_upload/00·01의 "NSU-103 정리 작업"(어떤 곡도 가리키지 않는 파일): 이 ADR과 NSU-240·241·242로 고친다.
- `docs/곡_권리_서식_샘플/00_작성_및_제출_안내.md`의 "곡 교체 절차": NSU-240으로 고친다.
- user_request_limit/00: `MUSIC` 행에 삭제 경로를 더한다.

고치지 않고 여기에만 적는 문서:

| 문서 | 옛 문장 | 지금 맡는 곳 | 고치지 않는 이유 |
|---|---|---|---|
| music_upload/06 §17 NSU-103 행 | revision 2 이상과 이전 `ACTIVE` 처리 | NSU-240(교체) | 열린 PR #388이 같은 파일을 고친다. 그 PR이 머지된 뒤 NSU-240이 고친다 |
| music_upload/00·01·03·07의 그 밖의 NSU-103 언급 | 교체·삭제·S3 정리 | 교체·교체 때 권리 재검증은 NSU-240, 주인 없는 파일은 NSU-241, 삭제와 삭제한 곡의 파일은 이 ADR | 결정 당시의 범위를 적은 기록이다. 지금 맡는 곳을 현재형으로 적은 문장만 위에서 고쳤다 |
| `recommendation_generation/00`의 곡 삭제 문장 | 곡을 지우면 추천 결과 행을 어떻게 다룰지 | 해당 없음 | 소프트 삭제라 결과 행이 남고, 읽는 쪽이 삭제한 곡을 뺀다(§6). 추천 영역이다 |
| `authentication/02_account_withdrawal.md` | 탈퇴 때 곡 처리 | NSU-167 | 강석윤 님 영역이다. §11 NSU-167 행을 따른다 |
| `docs/runbook/demo_reset.md` | 초기화 때 객체 삭제 | 그대로 | 강석윤 님 영역이다. 시연 서버는 정리 작업과 별개로 초기화한다 |
| `docs/곡_권리_서식_샘플/` | 서류 삭제 기한 | 그대로(7일) | 이 ADR이 7일을 지킨다. 같은 문서의 "곡 교체 절차"는 NSU-240으로 고쳤다 |
| music_upload/06 17·124·517·555·703행 | 교체(revision 2 이상, 이전 `ACTIVE`)와 AI 삭제 전달을 NSU-103으로 적음 | 교체는 NSU-240, AI 삭제 전달은 NSU-242 | 열린 PR #388이 같은 파일을 고친다. #388 머지 뒤 NSU-240이 고친다 |
| music_upload/06 410·543·545·706·728행 | "NSU-103 머지 뒤 J1·J2를 다시 본다" | 이 PR 머지로 `FAILED` 곡을 지울 수 있게 되어 재검토 조건이 찬다 | 같은 이유. 재검토는 §11의 행을 따른다 |
| `docs/runbook/demo_deployment.md` 권리 중단·재개 절차 | 이미 삭제한 행에도 `suspended_at`을 쓰고, 재개는 삭제한 행도 `suspended_at`을 비운다 | §5: 서류 보존은 삭제하는 쓰기에서 트리거가 정하고 중단·재개로 바뀌지 않는다. 삭제 뒤에 중단한 곡은 서류를 남기지 않는다 | 강석윤 님 영역이다. 절차를 바꾸지 않아도 판정이 같다 |
| `db_timeouts/00` 37행, `db_timeouts/01` 47행 | 곡 쓰기 경로와 연결 대기 응답 코드 목록에 삭제가 없음 | 삭제도 등록 정보 제출과 같다(§3) | 열린 PR #388·#389가 같은 파일을 고친다. 나중에 머지되는 PR이 삭제를 더한다 |
| SSOT `AI-038`·`STORAGE-102`·`RIGHTS-161` | 곡 삭제에 예외가 없고, 중단된 곡도 지울 수 있다고 전제함 | 2026-12-10 사용자 결정: NSU-104 전까지 권리 중단된 곡은 삭제할 수 없고, 운영자가 중단된 채 지운 곡의 이용허락서·등록증은 7일 규칙에서 빠진다(원본은 7일) | SSOT는 이 레포 밖(Linear)이다. 리비전 규칙(0.4절, minor)에 따라 지휘 세션이 고친다 |

## 11. 후속 이슈가 따를 규칙

| 이슈 | 따를 것 |
|---|---|
| NSU-240(원본·이용허락서 교체) | 교체도 `audio_revision`을 1 올리고 같은 잠금을 쓴다. 교체로 쓰지 않게 된 파일은 그 곡이 삭제되면 이 정리 작업이 모든 revision과 함께 지운다. 교체 중에 지운 파일(INACTIVE)의 기한은 NSU-240이 정한다. 교체로 revision이 많아져도 삭제의 빠른 길은 키 1,000개(`DeleteObjects` 한 번) 안이어야 한다(music_upload/04 §5 응답 시간 상한). 곡당 키가 7개를 넘으면 정리 작업의 인수 시간 계산(§5)도 함께 고친다 |
| NSU-241(주인 없는 파일 정리) | 삭제한 곡이 가리키는 키는 이 정리 작업이 맡는다. NSU-241은 어떤 곡도 가리키지 않는 키만 본다. 두 작업이 같은 키를 지워도 결과가 같다 |
| NSU-242(AI 삭제 전달) | 삭제로 올린 `audio_revision`(015)이 전달할 삭제 revision이다. 사유와 상관없이 모든 삭제한 곡을 보내고, 배포 전에 지운 곡도 보낸다. 전달 상태는 정리 칸과 따로 둔다(파일 정리와 AI 전달은 실패 이유가 다르다). SSOT `AI-038`의 임베딩 30일 기한은 이 PR을 배포한 날부터 간다. 그 안에 배포하지 못하면 AI-038 예외를 사용자에게 올린다 |
| NSU-185(감사 기록 보관 기간) | 삭제한 곡의 행(제목, 권리 신고·동의 기록, 등록 칸)은 SSOT `AI-038`의 "별도의 법적·운영상 보존정책"을 따른다. 기간을 NSU-185가 정하기 전까지 지우지 않는다 |
| music_upload/06 J1·J2 재검토 | 06 §9는 "NSU-103 머지 뒤" `FAILED` 판정(J1 실패 예산, J2 `400`·`413`·`415`)을 다시 보기로 했다. 이 PR 머지 뒤 지휘 세션이 맡을 이슈를 정한다 |
| NSU-104(권리 중단) | 중단된 곡 삭제를 허용하면 §3의 검사 6만 뺀다(서류 보존 표시는 트리거가 한다). 분쟁 서류 보존 기간을 정하고, `objects_retain_documents = true`인 곡의 서류를 찾아 파기한다(music_upload/02 §8 남은 결정 5) |
| NSU-167(탈퇴) | 탈퇴가 곡을 지우면 새 사유 값을 `ck_music_deleted_reason`에 더하고 소프트 삭제한다. 그러면 이 정리 작업이 파일을 지운다. 곡 행을 지우거나 등록 칸만 비우면 그 키는 정리 작업이 보지 못한다(등록증은 NSU-241 대상이 된다) |
| 프론트 | §2와 계약 04 §1.3 "화면이 할 일"을 프론트 담당에게 Slack `#dev`로 요청한다. 이 PR은 `frontend/`를 고치지 않는다 |

## Context

- NSU-103의 처음 범위는 원본·서류 교체, 삭제, S3 정리 전부였다. 12-11까지 머지하려고 2026-12-10에 범위를 나눴다(Q1 = B, 지휘 세션 확정): 이 이슈는 삭제 API와 삭제한 곡의 파일 정리, 교체는 NSU-240, 주인 없는 파일은 NSU-241, AI 삭제 전달은 NSU-242다.
- SSOT `AI-038`: 곡 삭제는 즉시 후보 제외, 7일 이내 원본 삭제, 30일 이내 임베딩 삭제다. 권리검증 이력·동의 기록은 "별도의 법적·운영상 보존정책"을 따른다(기간은 NSU-185). `STORAGE-102`: 등록증·이용허락서도 원본과 같은 주기다.
- 서버 협의 015 결정 3: 삭제도 `audioRevision`을 1 올린다(3-7). 삭제 번호에 revision 행을 두지 않는 것은 Spring 내부 결정이다(music_upload/04 §4). 019: AI 삭제 API는 시연(12-12) 뒤다.
- AI 거절 창구(NSU-205)가 이미 소프트 삭제와 커밋 직후 삭제를 한다. 그 창구는 지우지 못한 파일을 `shortcut:`으로 남겨 두었고, music_upload/05 §12 조건 5가 이 정리 작업을 자동 삭제를 켜는 조건으로 두었다.
- 프로필 이미지(profile_image/00 D8)가 DB 대기열 + `SKIP LOCKED` + 전용 스레드 정리 작업을 이미 운영한다.

## Rationale

### 파일 정리 상태를 `music` 행에 둔다

| 관점 | 채택: `music` 행의 정리 칸 | 대기열 표(profile_image/00 D8 모양) | 커밋 직후 삭제만 |
|---|---|---|---|
| 정확성 | 정리할 곡은 "삭제했고 정리를 마치지 않은 곡"이다. 삭제와 같은 행이라 따로 넣는 단계가 없다. 어느 삭제 경로(사용자, AI 거절, 앞으로의 탈퇴)든 `deleted_at`만 쓰면 잡히고, 배포 전에 지운 곡도 잡힌다 | 삭제하는 경로마다 대기열에 넣어야 한다. 한 경로라도 빠지면 그 곡의 파일이 남는다. 배포 전에 지운 곡은 따로 채워야 한다 | 커밋 직후 서버가 멈추거나 S3 삭제가 실패하면 파일이 남아 7일을 넘긴다 |
| 보안(개인정보) | 실명 서류가 실패 경로에서도 7일 안에 지워진다 | 넣는 단계가 빠지지 않으면 같다 | 실패 경로에서 서류가 기한 없이 남는다 |
| 성능 | 1분마다 부분 인덱스 조회 한 번. 삭제 요청의 쓰기는 늘지 않는다 | 삭제 요청마다 INSERT 한 번 | 추가 없음 |
| 메모리 | 한 번에 100곡, 키 700개 이하 | 차이 없음 | 차이 없음 |
| 확장성 | `SKIP LOCKED`로 서버 여러 대가 나눈다 | 차이 없음 | 해당 없음 |
| 운영 부담 | 남은 곡을 `music`에서 바로 조회한다 | 대기열과 곡을 맞춰 봐야 한다 | 손으로 지우는 절차가 필요하다(music_upload/05 §12 조건 5) |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 칸 4개, 트리거 1개와 정리 작업 | 표 1개, 넣는 코드 2곳, 정리 작업 | 없음 |

- 권장안이 이기는 관점: 정확성·보안. 삭제 경로가 늘어도 빠뜨릴 단계가 없다.
- 전문가라면(백엔드 개발자): "정리 대상이 이미 행의 상태로 표현되면 대기열을 따로 두지 않는다(level-triggered). 상태와 대기열을 맞추는 일 자체가 버그의 원천이다."
- 대기열 + 트리거(`deleted_at`이 바뀌면 트리거가 대기열에 넣음)는 넣는 단계를 DB로 옮기지만 트리거라는 숨은 동작이 생기고, 배포 전 곡을 채우는 일은 그대로 남는다. 옆 표에 정리 완료만 적고 anti-join으로 찾는 안은 칸 대신 표를 하나 더 둘 뿐 판정은 같다.

### 이미 삭제한 곡은 `404`다

| 관점 | 채택: `404 MUSIC_NOT_FOUND` | `204`(멱등 성공) |
|---|---|---|
| 정확성 | "호출자의 삭제하지 않은 곡"이 없다는 한 가지 뜻이다. 등록 정보 제출(04 §3.2 검사 4)과 같다 | 내 곡인지 확인한 뒤 삭제 여부로 갈라야 한다. AI가 지운 곡을 내가 지웠다고 답하게 된다 |
| 보안 | 다른 아티스트의 곡과 같은 응답이라 존재를 알 수 없다 | 내 곡일 때만 `204`라 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 화면이 `404`를 "이미 삭제됨"으로 보고 목록을 다시 부른다. 사용자가 보는 결과는 같다 | 화면이 따로 처리할 것이 없다 |
| 구현량 | 조건부 UPDATE 하나 | 0행일 때 조회 분기 하나 더 |

- 권장안이 이기는 관점: 정확성(오류 코드의 뜻이 하나). HTTP 의미론에서 DELETE의 멱등은 서버 상태가 같다는 뜻이고 같은 응답 코드를 요구하지 않는다(RFC 9110 §9.2.2).
- 전문가라면(백엔드 개발자): "자원이 사라진 뒤의 DELETE는 404가 흔하다. 화면이 404를 성공처럼 다루면 재시도도 안전하다."

### 계정 상태를 보지 않는다

| 관점 | 채택: 보지 않음(`lockArtistOfAnyStatus`) | `ACTIVE`만(`lockArtist`) |
|---|---|---|
| 정확성 | 차이 없음 | 차이 없음 |
| 보안(개인정보) | 정지된 아티스트도 자기 곡과 서류를 지울 수 있다(`AI-038`) | 정지 동안 지울 수 없다 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 정지 계정의 삭제 요청을 운영자가 대신할 일이 없다 | 운영자가 대신 지워야 한다 |
| 사용자 경험 | 본인 조회·프로필 삭제와 같다 | 정지 사유와 상관없이 막힌다 |
| 구현량 | 차이 없음(있는 메서드) | 차이 없음 |

- 권장안이 이기는 관점: 보안·사용자 경험. 반복 침해로 정지된 계정이 권리 중단된 곡을 지우는 것은 검사 6이 막으므로, 정지 계정에 삭제를 열어도 분쟁 증빙은 남는다.

### 저장소를 끈 서버의 삭제는 `204`다

| 관점 | 채택: `204`, DB만 | `503`(업로드와 같이) |
|---|---|---|
| 정확성 | 곡은 바로 후보에서 빠진다. 파일은 저장소를 켤 때 정리 작업이 지운다 | 곡이 후보에 남는다 |
| 보안(개인정보) | 저장소가 꺼진 동안 파일이 남는 것은 두 안이 같다 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 장애로 저장소를 꺼도 사용자 삭제가 계속된다 | 그동안의 삭제 요청이 실패한다 |
| 사용자 경험 | 삭제가 된다 | 삭제가 안 된다 |
| 구현량 | 키를 넣지 않는 분기 하나 | 분기 하나 |

### 대기 상한 초과는 새 코드 `MUSIC_DELETE_BUSY`다

- 곡 쓰기는 동작마다 자기 `503` 코드를 쓴다(`MUSIC_UPLOAD_UNAVAILABLE`, `COPYRIGHT_REGISTRATION_BUSY`). `MUSIC_UPLOAD_UNAVAILABLE`은 "저장소를 끈 서버"도 뜻해 삭제(저장소를 꺼도 `204`)에 쓰면 뜻이 섞인다. 문구는 다른 `*_BUSY`와 같다. `Retry-After`는 붙이지 않는다(04 §2.3과 같은 이유).

### 사용자가 지운 곡은 목록에 보이지 않는다

- `deletedItems`는 "서버가 지워서 아티스트가 모르는 곡"을 알리려고 있다(music_upload/08). 사용자가 방금 지운 곡은 안내할 것이 없다. 계약도 그대로라 화면 일이 없다. 나중에 보이려면 `deletedReason` 값을 더하는 하위 호환 변경이다.

### 권리 중단된 곡 (2026-12-10 사용자 결정)

| 관점 | 가. 지우고 서류도 7일 안에 파기 | 나. 지우고 서류는 분쟁용으로 보존 | 다. 지금은 못 지움(채택) |
|---|---|---|---|
| 정확성 | 신고 처리에 쓸 이용허락서가 사라진다(되돌릴 수 없음) | 정리에서 서류만 빼는 예외가 생긴다 | 잃는 것이 없다 |
| 보안(개인정보) | 파기 원칙에 가장 충실 | 보존 기간이 정해질 때까지 기한 없이 남는다 | 곡이 살아 있어 보유 목적 그대로 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 분쟁 때 증빙이 없다 | 보존·파기 절차를 새로 운영 | 문의는 NSU-104 절차로 |
| 사용자 경험 | 바로 지워진다 | 바로 지워진다 | 중단된 곡은 3곡 자리를 차지(이미 추천·재생에서 빠짐) |
| 구현량 | 없음 | 중간 | 검사 하나 |

- 지금 중단 기능(NSU-104)이 없어 앱으로 중단된 곡은 없다. 바꾸기 쉬운 쪽(다)을 골랐다.

## Consequences

- 삭제한 곡의 파일은 사유와 상관없이 정리 작업이 맡는다. music_upload/05 §12 조건 5가 이 PR의 배포로 채워진다.
- 빠른 길이 성공해도 정리 작업이 같은 키를 한 번 더 지운다. 삭제 한 건에 `DeleteObjects`가 한 번 더 나간다.
- `music` 행에 정리 칸 4개가 생긴다. 삭제하지 않은 곡에서는 늘 비어 있거나 `false`다(CHECK).
- 서류 보존 판정이 앱 코드가 아니라 V32 트리거에 있다. 앱 코드만 읽으면 보이지 않으므로 §5와 `DeletedMusicFileSweeper` 주석에 적는다.
- NSU-242 전까지 AI 서버의 임베딩 30일 삭제(`AI-038`)는 지켜지지 않는다. Spring이 추천 결과에서 빼므로 사용자에게 보이지 않는다. PR의 알려진 한계로 적는다.
- 어떤 곡도 가리키지 않는 파일(커밋 결과 미상, 롤백 뒤 삭제 실패, 교체된 이전 등록증)은 NSU-241 전까지 남는다. NSU-89부터 있던 한계다.
- 업로드 응답을 잃은 뒤 다른 탭에서 그 곡을 지우면, 첫 탭의 자동 재전송(04 §2.3, 1·2·4초 3번)이 같은 입력으로 새 곡을 만든다. 업로드는 같은 파일의 살아 있는 곡으로만 재전송을 알아보고, 계약 04 §2.3이 `Idempotency-Key`를 받지 않는다고 이미 정했기 때문이다. 고치려면 그 결정을 다시 연다. 새 곡은 그 요청이 다시 담은 신고·동의로 만든 정상 업로드이고, 목록에 보이며 다시 지울 수 있다. 시도 단위 식별은 업로드 계약의 일이라 이 PR에서 하지 않는다(2026-12-11 사용자 결정: 한계로 둔다). 업로드 `Idempotency-Key`는 NSU-245에서 정한다.
- DB를 곡 삭제 전 시점으로 복원하면(demo_environment/02의 시점 복원) 그 뒤의 삭제가 사라진다. 커밋 직후 삭제가 이미 파일을 지웠으면 곡이 없는 파일을 가리키고, 못 지웠으면 정리 작업이 그 곡을 맡지 않는다. 모든 삭제 기능에 같은 한계이고, 복원 뒤 S3와 DB를 대조하는 단계는 복원 절차(강석윤 님 영역)에서 정한다. 이 PR은 runbook·demo_environment를 고치지 않는다(2026-12-11 사용자 결정: 한계로 둔다). 복원 뒤 삭제 다시 적용과 저장소 대조 절차는 NSU-246에서 정한다.

## Excluded

- 원본·이용허락서 교체: NSU-240.
- 어떤 곡도 가리키지 않는 파일 정리(S3 목록 대조 또는 의도 기록): NSU-241. `ListBucket` 권한이 필요할 수 있어 배포 설정 영향이 있다.
- AI 서버 삭제 전달: NSU-242(서버 협의 019가 시연 뒤로 미뤘다).
- 곡 행을 실제로 지우는 삭제: `AI-038`이 권리검증 이력·동의 기록을 별도 보존정책에 맡기고(기간은 NSU-185), 정리 작업이 키를 읽을 곳이 사라진다.
- 삭제 취소(되돌리기): 요구사항에 없다. 파일을 바로 지우므로 되돌릴 수 없다.
- 하루 삭제 횟수 상한: 곡 API 요청 한도(`MUSIC`)와 3곡 한도로 충분하다.
- 정리 작업 실패의 운영 알림: WARN 로그만 둔다. 알림이 필요하면 운영 알림 포트(operator_alert/00)로 따로 정한다.

## Reused

- `MusicTransactions.write`(쓰기 허가, 잠금 대기 상한, 커밋 결과 분류, 커밋 뒤 삭제)와 `Scope.lockArtistOfAnyStatus`, `MusicTable.findObjectKeys`: NSU-89·205가 만든 것을 쓴다. `findObjectKeys`는 §5 3의 조회(여러 곡, `NOT objects_retain_documents`)로 바꿔 세 경로가 함께 쓴다.
- `CopyrightRegistrations`의 `parseMusicId`와 연결 대기 처리 모양.
- profile_image/00 D8의 정리 작업 모양: `WITH … MATERIALIZED … FOR … SKIP LOCKED`로 빌리기, 빌릴 때 다음 시각 미루기(1분부터 두 배, 최대 1시간), 5회 넘으면 WARN, 전용 스케줄러 스레드, 저장소를 끄면 쉬기.
- `S3PrivateObjectStore.delete`의 1,000개 묶음과 `quiet(true)` 키별 결과.
- 오류 코드 `MUSIC_NOT_FOUND`·`MUSIC_RIGHTS_SUSPENDED`·`INVALID_MUSIC_ID`, 요청 한도 `MUSIC`, `DemoWriteFilter`.

## Rejected Alternatives

| 안 | 버린 이유 |
|---|---|
| 정리 대기열 표 | 삭제 경로마다 넣는 단계가 필요하고 배포 전 곡을 채워야 한다(Rationale) |
| 대기열 + 트리거 | 숨은 동작이 생기고 배포 전 곡 문제는 그대로다 |
| 정리 완료만 적는 옆 표 | 칸 대신 표 하나가 늘 뿐 판정이 같다 |
| 정리 작업이 `objects_purged_at` 대신 행을 지움 | `AI-038`의 기록 보존과 충돌한다 |
| 빠른 길을 없애고 정리 작업만 | 정상 경로에서 최대 1분 늦어진다. AI 거절 창구가 이미 빠른 길을 쓴다 |
| 빠른 길이 성공하면 바로 표시 | 커밋 뒤 표시하는 쓰기가 하나 더 생기고, 표시하는 곳이 둘이 된다 |
| 이미 삭제한 곡에 `204` | Rationale |
| 삭제 대기 상한에 `MUSIC_UPLOAD_UNAVAILABLE` 재사용 | 저장소 꺼짐과 뜻이 섞인다 |
| 삭제가 0행이면 조건부 UPDATE를 다시 시도 | 다시 시도하는 사이에 또 바뀔 수 있어 횟수 상한이 필요하고, 판정 순서가 잠금이 아니라 시점에 기댄다 |
| 정리 작업의 중복 인수를 허용하고 NSU-103 작업 범위 문장을 고침 | 느린 S3에서 서버 수만큼 같은 묶음을 다시 보내 부하를 키우고, 시도 횟수가 부풀어 WARN과 긴 재시도 간격이 앞당겨진다 |
| 인수 만료 시각과 재시도 시각을 칸 둘로 나눔 | 처리 뒤 실패한 곡에 UPDATE가 하나 더 들고, 기본값에서는 미룬 시각이 같다. 큰 묶음에서 첫 재시도가 인수 시간만큼 늦어지는 차이뿐이다 |
| S3 호출 동안 곡 행 잠금을 쥠 | 트랜잭션 안에서 네트워크 I/O를 하게 된다(백엔드 규칙). 느린 S3가 DB 연결을 붙잡는다 |

### 서류 보존 판정 (2026-12-11, 2차 설계 리뷰)

| 관점 | 삭제 쓰기의 트리거가 표시(채택) | 두 시각 비교(`suspended_at <= deleted_at`) | 정리 작업이 키를 읽을 때 `suspended_at`을 봄 |
|---|---|---|---|
| 정확성 | 행 잠금 순서로 정해져 뒤집히지 않는다 | `now()`가 트랜잭션 시작 시각이라 순서가 뒤집힌다 | 정리 작업 진행에 따라 결과가 갈린다 |
| 보안(분쟁 증빙) | 재개해도 표시가 남는다 | 재개하면 판정이 바뀐다 | 재개하면 판정이 바뀐다 |
| 성능 | 삭제 UPDATE에 함수 호출 하나 | 차이 없음 | 차이 없음 |
| 메모리 | 행마다 boolean 하나 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 운영자 SQL도 같은 판정 | 운영자 절차의 `BEGIN` 순서에 기댄다 | 운영자 절차에 기댄다 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 칸 1개, 트리거 1개 | 가장 작음 | 작음 |

- 채택안이 이기는 관점: 정확성과 분쟁 증빙 보존. 앱 코드에서 표시하면 운영자 SQL이 빠지므로 DB 한 곳에 둔다.

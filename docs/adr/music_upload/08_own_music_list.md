# ADR: 아티스트 본인 곡 목록과 AI가 거절해 지운 곡 표시

- 상태: **Proposed** (설계 리뷰 전)
- 결정일: **2026-12-07** (김동엽, NSU-207 설계 세션 design-nsu-207)
- 관련: [04 곡 API](../../api/04_music.md) §1·§1.2·§2.2·§2.3·§4·§5, [music_upload/04](./04_music_upload_write_path.md) §4·§8·§9, [music_upload/05](./05_audio_validation_split_and_ai_rejection.md) §5~§12, [music_upload/06](./06_ai_audio_registration.md) §9·§17, [00 공통 규칙](../../api/00_conventions.md) §3·§4·§5·§8·§12, [09 아티스트 프로필](../../api/09_artist_profile.md) §4.1, [11 공연 가능 일정](../../api/11_artist_schedules.md) §4, SSOT `AI-032`·`AI-038`·`AI-040`, NSU-207(GitHub #326)·205·200·199·103·104·167·158·87

---

## 1. 결정 요약

**`GET /api/v1/me/music`은 호출한 ARTIST의 곡을 SQL 한 문장으로 읽어 두 목록으로 돌려준다. `items`는 삭제하지 않은 곡 전부이고, `deletedItems`는 AI가 분석하지 못해 서버가 지운 곡 가운데 거절 기간 안의 곡이다. 거절 기간의 경계는 업로드 검사 5-1과 같은 설정 필드, 같은 SQL 조건이다.**

| 결정 | 내용 | 절 |
|---|---|---|
| 경로·호출 주체 | `GET /api/v1/me/music`, ARTIST. 계정 상태와 실명 본인확인을 보지 않는다. 요청 한도를 쓰지 않는다 | §3 |
| 응답 | `{"items": [곡(04 §1.1)], "deletedItems": [{musicId, title, deletedReason, deletedAt}]}` | §4 |
| 넣는 곡 | `items`: 삭제하지 않은 곡 전부(처리 상태, 재생 중단, 시연용 곡과 상관없이). `deletedItems`: 삭제 사유가 `AI_INPUT_REJECTED`이고 거절 기간 안인 곡. 다른 사유로 지운 곡은 어느 목록에도 없다 | §4 |
| 정렬·크기 | `items`는 `createdAt`·`musicId` 내림차순, `deletedItems`는 `deletedAt`·`musicId` 내림차순. 페이지네이션하지 않는다. `deletedItems`는 최근 20개까지(코드 상수) | §4 |
| 한 시점 | 두 목록을 `UNION ALL` SQL 한 문장으로 읽는다 | §5 |
| 기간 경계 | 검사 5-1(`MusicTable.isRejectedUpload`)의 조인·조건에서 파일 해시 조건만 뺀다. 기간 값은 `MusicUploads`의 같은 필드다 | §5 |
| 코드 위치 | `MusicUploads.list`, `MusicTable`의 조회 메서드 하나, 응답 record 파일 하나. `MusicConfig`는 바꾸지 않는다 | §6 |
| 곡 하나 조회 | 두지 않는다. 업로드 응답에 `Location`도 계속 넣지 않는다 | §4 |
| 화면 | 갱신 주기와 문구를 계약에 안내한다. 화면은 프론트 담당에게 요청한다 | §7 |
| 범위 | 목록과 지운 곡 표시를 PR 하나로 낸다. 마이그레이션이 없다 | §9 |

- 12-12 시연 서버는 자동 삭제를 끈 채로 둔다(`music.ai-rejection.delete-enabled=false`, music_upload/05 §11 NSU-129 행, 시연 배포 절차 §2.5 A5). 그래서 시연 서버의 `deletedItems`는 늘 `[]`이고, AI가 거절한 곡은 `items`에 `FAILED`로 남아 자리를 차지한다. 삭제 설정은 새로 거절되는 곡에만 적용된다. 삭제를 켰다가 끈 서버(music_upload/05 §8 롤백 포함)는 켜 있던 동안 지운 곡이 거절 기간이 끝날 때까지 `deletedItems`에 남고, 끈 뒤 거절된 곡은 `items`에 `FAILED`로 함께 보인다. 목록 SQL은 설정을 보지 않으므로 이 동작은 따로 만들 것이 없다.
- 이 API는 music_upload/05 §12 켜는 조건 4의 API 부분이다. 조건 4는 화면까지 운영에 배포돼야 채워진다. 이 PR은 자동 삭제를 켜지 않는다.

## 2. 사용 모습

1. 아티스트가 곡을 올린다. 응답은 `201`이고 `audioStatus = PROCESSING`이다.
2. 업로드 화면이나 마이페이지가 `GET /api/v1/me/music`을 부른다. 방금 올린 곡이 `items` 맨 앞에 `PROCESSING`으로 있다.
3. 화면은 `PROCESSING` 곡이 있는 동안 5초마다 다시 부른다(최대 3분).
4. AI가 처리를 마치면 곡이 `ACTIVE`가 된다. AI가 파일을 분석할 수 없다고 거절하면 서버 설정에 따라 둘로 나뉜다.
   - 자동 삭제가 꺼진 서버(시연 서버 포함): 곡이 `items`에 `FAILED`로 남고 곡 수 한도의 자리를 차지한다.
   - 자동 삭제를 켠 서버: 곡이 `items`에서 빠지고 `deletedItems`에 나온다. 화면은 "분석하지 못해 삭제됨"과 지운 날, 재업로드 안내를 보인다. 거절 기간이 지나면 `deletedItems`에서도 빠지고, 그때부터 같은 파일을 다시 올릴 수 있다.

## 3. 호출 조건

- 비로그인은 `401 AUTHENTICATION_REQUIRED`, EVENT_PARTNER는 `403 ACCESS_DENIED`다. `SecurityConfig`의 곡 경로 규칙(`MUSIC_ENDPOINTS`)이 모든 메서드에 ARTIST를 요구해 컨트롤러 전에 막는다. 메서드의 `@PreAuthorize`는 두 번째 방어선이다.
- 계정 상태를 보지 않는다. 본인의 Trust Profile·외부 계정·프로필·일정 조회(01 §3, 06 §2, 09 §4.1, 11 §4)와 같다. 본인 정보를 읽기만 하므로 정지된 계정에 허용해도 위험이 없다. 탈퇴한 계정의 토큰은 인증 단계에서 `401`이다(11 §4 "탈퇴한 계정"과 같다).
- 실명 본인확인을 보지 않는다. 목록이 비는 조건은 가진 곡이 없는 것이다. 본인확인 전 아티스트는 곡을 올릴 수 없지만(04 §2.2 검사 2-1), 시연 시드(`DemoMusicSeed`)는 본인확인을 보지 않고 기존 ARTIST에 곡을 만든다. 그 곡은 `items`에 나온다.
- 요청 한도를 쓰지 않는다. 다른 본인 조회도 한도를 쓰지 않는다(11 §4). 곡 API 한도(`MUSIC`)를 쓰면 목록을 다시 부를 때마다 업로드 예산이 준다. 한 번의 비용은 SQL 한 문장이다(§5).
- 본문이 없다. `multipart/*` 본문을 보내면 인증보다 먼저 `415`다. 앱이 받은 `Content-Length`가 64KiB를 넘으면 `RequestBodyLimitFilter`가 그보다 먼저 `413 REQUEST_BODY_TOO_LARGE`로 거절한다(00 §12). `MultipartEndpoints`가 메서드와 경로로 multipart를 받는 요청을 가르므로, 같은 경로의 `GET`은 받는 요청이 아니다.
- DB만 읽는다. 저장소를 쓰지 않게 설정한 서버(`music.storage.enabled=false`)에서도 `200`이다. 시연 서버의 쓰기 차단(NSU-158)은 조회에 걸리지 않는다.
- DB 오류는 `500 INTERNAL_SERVER_ERROR`다. 다른 본인 조회와 같다. 연결 대기 초과는 [db_timeouts/03](../db_timeouts/03_connection_wait_response.md)대로 `503 SERVER_BUSY`와 `Retry-After: 1`이다(2026-12-09 바뀜, 처음에는 `500`).
- `SecurityConfig`가 기본 응답 헤더를 바꾸지 않으므로 Spring Security의 기본 캐시 금지 헤더(`Cache-Control: no-cache, no-store, max-age=0, must-revalidate`)가 붙는다. 화면이 다시 부를 때 캐시된 응답을 받지 않는다.

## 4. 응답

모양과 필드는 계약 04 §1.2가 정한다. 이 절은 이유가 필요한 결정만 적는다.

- `items`의 원소는 업로드·등록 정보 제출 응답과 같은 곡(04 §1.1)이다. 화면이 같은 카드로 그린다.
- `items`는 곡 수 한도(04 §2.2 검사 6)가 세는 곡과 같은 집합이다. 처리 상태, 재생 중단, 시연용 곡(`DEMO_SEED`)으로 거르지 않는다. 그래서 남은 자리는 3에서 `items` 개수를 뺀 값이다. 시드 진입점도 같은 곡 상한을 지키므로(music_upload/04 §9) 3개를 넘지 않는다.
- 재생이 중단된 곡도 본인에게는 보인다(`rights.isSuspended = true`). 아티스트가 중단 사실을 알아야 한다. 이 목록은 다른 계정에 곡을 내보이지 않고 재생 주소도 주지 않는다.
- `deletedItems`는 삭제 사유가 `AI_INPUT_REJECTED`인 곡만이다. 지금은 곡을 지우는 경로가 이 하나뿐이다(V21의 CHECK가 다른 값을 막는다). NSU-103·167이 다른 사유를 더해도 그 곡은 이 목록에 나오지 않는다.
- `deletedReason`은 값이 하나뿐이어도 둔다. 다른 사유의 곡을 보이게 되면 enum 값만 더하면 된다(00 §3, 하위 호환). 이 필드가 없으면 그때 화면이 모든 지운 곡을 "분석하지 못해 삭제됨"으로 그린다.
- 지운 곡에는 `musicId`·`title`·`deletedReason`·`deletedAt`만 넣는다. 화면에 필요한 것이 제목·사유·지운 날이기 때문이다(music_upload/05 §9). `musicId`는 화면이 직전 응답의 `items`와 맞춰 "방금 올린 곡이 삭제됐다"를 알 수 있게 한다.
- `deletedItems`는 최근 20개까지다. 정상 사용은 한 주에 몇 개다. 상한은 남용 계정의 응답 크기를 묶는다(Rationale).
- 이 상한은 music_upload/05 §9(2026-12-03 사용자 결정, "거절 기간 동안 목록에 보인다")와 NSU-207 인수 기준 2의 예외다. 거절 기간 안에 21개 이상 거절된 계정은 오래된 곡의 삭제 사유를 목록에서 볼 수 없다. 그 파일의 재업로드는 거절 기간이 끝날 때까지 `409 MUSIC_AUDIO_REJECTED`이고, 그 오류가 이유를 알린다. 재업로드 차단이 풀리는 때는 목록에서 빠질 때가 아니라 거절 기간이 끝날 때다.
- 2026-12-07 사용자가 이 예외(최근 20개까지)를 승인했다. Linear NSU-207의 범위 2와 인수 기준 2에도 같은 예외를 적었다.
- 곡 하나만 읽는 API(`GET /api/v1/me/music/{musicId}`)는 두지 않는다. 곡이 3개 이하라 목록이 모두 준다. 업로드 응답의 `Location`도 계속 넣지 않는다. `Location`은 만든 곡 하나의 주소여야 하는데 그런 주소가 없기 때문이다.
- 넣지 않는 것과 이유는 Excluded에 있다.

## 5. 한 시점과 기간 경계

**두 목록을 SQL 한 문장으로 읽는다.** PostgreSQL의 기본 격리 수준(READ COMMITTED)은 문장마다 스냅숏을 잡는다. 그래서 한 문장의 두 갈래는 같은 시점을 본다. 거절 창구(music_upload/05 §6)는 revision을 `FAILED`로 바꾸고 곡을 지우는 일을 한 트랜잭션으로 한다. 목록은 그 앞이나 뒤 중 한쪽만 본다. 그래서 삭제와 조회가 겹쳐도 같은 곡이 두 목록에 함께 나오거나, 시점 차이로 둘 다에서 빠지지 않는다. 이 보장은 삭제와 조회의 동시성에 한정한다. 거절 기간이 끝났거나 최근 20개 밖이라 `deletedItems`에 없는 곡은 §4의 기간·상한 규칙을 따른다.

```sql
-- 스케치다. 열 이름과 바깥 정렬 방식은 구현이 정한다. 갈래마다의 조건은 바꾸지 않는다.
SELECT 'ITEM' AS list, s.*, NULL AS deleted_reason, NULL AS deleted_at
FROM (
    <SELECT_SONG>                                              -- §1.1 곡. revision 1을 붙인다
    WHERE m.artist_id = :artistId AND m.deleted_at IS NULL     -- uk_music_artist_upload_sha256
) s
UNION ALL
(
    SELECT 'DELETED', m.id, m.title, <§1.1의 나머지 열은 NULL>, m.deleted_reason, m.deleted_at
    FROM music_audio_revisions r
    -- 검사 5-1(isRejectedUpload)의 조인·조건에서 sha256 조건을 빼고 m.artist_id 조건을 더했다
    JOIN music m ON m.id = r.music_id AND r.audio_revision = m.audio_revision - 1
    WHERE r.artist_id = :artistId AND r.processing_status = 'FAILED'   -- idx_music_audio_revisions_failed_sha256
        AND m.artist_id = :artistId
        AND m.deleted_reason = 'AI_INPUT_REJECTED'
        AND m.deleted_at > now() - CAST(:period AS interval)
    ORDER BY m.deleted_at DESC, m.id DESC
    LIMIT :deletedLimit
)
ORDER BY list, <목록별 정렬 시각> DESC, id DESC
```

- 지운 곡 갈래는 검사 5-1(`MusicTable.isRejectedUpload`)의 조인과 조건에서 파일 해시 조건을 빼고 곡 행의 소유자 조건(`m.artist_id`)을 더한다. 거절한 revision은 곡을 지우며 올린 번호의 바로 앞이다(`r.audio_revision = m.audio_revision - 1`).
- 기간 값은 `MusicUploads`의 같은 필드(`rejectionPeriod`, 설정 `music.ai-rejection.period`)다. `MusicTable`이 검사 5-1과 같은 방식(`period.toMillis() + " milliseconds"`)으로 SQL에 넘긴다. 설정을 바꾸면 두 판정이 함께 바뀐다.
- `MusicTable`의 기존 줄을 고치지 않기로 해서(§6) 조건 문자열은 복사한다. 두 판정이 같은지는 경계 테스트(§8)가 지킨다.
- 두 판정 모두 DB의 `now()`를 쓴다. 한 문장 안의 `now()`는 같은 값이다.
- 본인 곡만 읽는다. 두 갈래 모두 JWT `sub`로 거른다. 지운 곡 갈래의 `m.artist_id` 조건은 합성 FK `fk_music_audio_revisions_music_owner`(`(music_id, artist_id) → music (id, artist_id)`)가 이미 보장하는 것이다. FK를 몰라도 본인 곡만 읽는다는 것이 SQL에서 보이게 조건에도 적는다.
- 살아 있는 곡 갈래는 `uk_music_artist_upload_sha256`(`artist_id` 앞, `WHERE deleted_at IS NULL`)를 탄다. 곡 수 세기와 같은 인덱스다. 지운 곡 갈래는 `idx_music_audio_revisions_failed_sha256`(`artist_id` 앞, `WHERE processing_status = 'FAILED'`)를 타고 곡 행은 PK로 붙인다. 새 인덱스가 없다.
- 지운 곡 갈래는 그 아티스트의 `FAILED` revision을 모두 훑은 뒤 기간으로 거른다. 기간 조건이 `music` 쪽에 있기 때문이다. 한계는 Consequences에 적는다.

## 6. 코드 위치

| 파일 | 바꾸는 것 |
|---|---|
| `music/MusicController.java` | `@GetMapping("/api/v1/me/music")`과 `@PreAuthorize("hasRole('ARTIST')")`. `@UserRequestLimit`을 달지 않는다. OpenAPI 설명은 같은 클래스의 다른 메서드 방식을 따른다(`401`은 클래스 설명) |
| `music/MusicUploads.java` | `list(UUID artistId)`. 같은 `rejectionPeriod` 필드와 `deletedItems` 상한 상수(20)를 `MusicTable`에 넘긴다. 계정 상태(`isActiveArtist`)를 부르지 않는다. 클래스 설명에 "내 곡 목록(04 §1.2)"을 더한다 |
| `music/MusicTable.java` | `findOwnSong` 바로 아래에 조회 메서드 하나, 필요하면 파일 끝에 record. 그 밖의 기존 줄(140~175행 포함)은 import 정렬 말고는 바꾸지 않는다. #370이 같은 파일의 다른 곳에 메서드를 더하기 때문이다(지휘 세션 조건) |
| 새 파일 `music/MusicListView.java` | 응답 record(package-private). `items`는 `List<MusicView>`이고, 지운 곡 record와 `deletedReason` enum을 안에 둔다. `deletedAt`은 `MusicView.timestamp`로 만든다 |
| `OpenApiDocsIntegrationTest`(공유) | API 수(`otherApis`)와 곡 API 표에 `GET` 행을 더한다. 고치기 전에 지휘 세션에 알린다(#367·#370도 고친다) |
| `lombok-style-files.txt`(공유) | 새 파일 한 줄. 고치기 전에 지휘 세션에 알린다 |

- 바꾸지 않는 것: `MusicConfig`(#370·#371이 고친다. `MusicUploads` 생성자가 그대로라 손댈 필요가 없다), `SecurityConfig`, `MultipartEndpoints`, `ErrorCode`, `PublicSurfaceTest`(새 타입이 package-private이다), 마이그레이션.
- 이름은 구현에서 바꿀 수 있다. 바꾸면 안 되는 것은 SQL 한 문장, 같은 기간 필드, 상한 상수, `MusicTable` 변경 범위다.
- 지운 곡 갈래 SQL 위에 `// shortcut: 그 아티스트의 FAILED revision을 모두 훑는다, 자동 삭제를 켤 때(music_upload/05 §12) 다시 본다`를 단다.

## 7. 화면

- 계약 04 §1.2 "화면이 할 일"에 갱신 주기와 문구를 적었다.
- `PROCESSING`은 "분석 중"이고 실패처럼 보이지 않는다(music_upload/06 §17). AI 처리는 재시도 간격이 최대 1시간이라 오래 걸릴 수 있다(music_upload/06 §9).
- `PROCESSING` 곡이 있으면 5초마다 다시 부른다. 단 AI 추천이 꺼진 아티스트의 `PROCESSING` 곡은 서버가 새 분석 요청을 보내지 않으므로 5초 갱신을 시작하지 않는다(계약 04 §1.2). `PROCESSING` 곡이 없어지거나, 3분이 지나거나, 탭이 보이지 않으면 멈추고 "새로 고침"을 둔다. 화면 하나가 3분에 최대 36번 부른다.
- 지운 곡은 제목, "분석하지 못해 삭제됨", 지운 날, "원본에서 MP3로 다시 내보내 올리거나 다른 파일을 올려 주세요"를 보인다(music_upload/05 §9). 화면은 거절 기간을 가정하지 않는다.
- 화면은 프론트 담당(이성범 님)에게 `#dev`로 요청한다(music_upload/05 §9). 이 PR은 `frontend/`를 고치지 않는다.

## 8. 테스트 기준

계약 04 §5의 "목록" 행이 기준이다. Testcontainers(PostgreSQL)로 확인한다. 이 ADR의 결정을 지키는 테스트는 다음이다.

| 결정 | 테스트 |
|---|---|
| 한 시점 | `StatementCountingConfiguration`으로 목록 한 번의 SQL 문장 수가 1인지 센다 |
| 기간 경계 | 지운 시각을 기간 경계의 1분 안쪽과 1분 바깥쪽에 둔 지운 곡 두 개로, 목록에 있는지와 검사 5-1이 같은 파일을 막는지(`409 MUSIC_AUDIO_REJECTED`)가 같은지 본다 |
| 본인 곡만 | 두 아티스트가 같은 파일로 올린 곡과 AI 거절로 지운 곡을 두고, 각자 자기 곡만 보는지 본다 |
| 넣는 곡 | `PROCESSING`·`ACTIVE`·`FAILED`, 재생 중단, `DEMO_SEED` 곡이 모두 `items`에 있고, 각 곡이 업로드 응답과 같다 |
| 상한 | 21개를 지우면 최근 20개만 나오고, 빠진 곡의 파일도 `409 MUSIC_AUDIO_REJECTED`다 |
| 삭제를 끈 뒤 | 삭제를 켠 설정에서 지운 곡이 설정을 끈 뒤에도 기간 안에는 `deletedItems`에 있고, 끈 뒤 거절된 곡은 `items`에 `FAILED`로 있다 |
| 시드 곡 | 본인확인 전 ARTIST에 시드로 만든 곡이 `items`에 있다 |
| 한도 무관 | `MUSIC` 한도를 다 쓴 뒤에도 `200`이고, 목록을 불러도 업로드 한도가 줄지 않는다 |

## 9. 범위와 다른 문서

- 목록과 지운 곡 표시를 PR 하나로 낸다(Rationale). 마이그레이션이 없다.
- 04: 머리말, §0·§1·§1.1 문장, 새 §1.2, §2.3 한 문장, §4 두 문장, §5 "목록" 행, §6 행.
- music_upload/05 §9: 첫 항목에 이 ADR 링크를 더한다.
- 시연 배포 절차(`docs/runbook/demo_deployment.md`) §3.6은 "곡 목록이 생기면 그 경로가 중단된 곡을 빼는지 본다"고 적었다. 이 목록은 본인 곡만 주고 재생 주소가 없어, 재생이 중단된 곡을 빼지 않고 본인에게 `rights.isSuspended = true`로 보인다. 그 문서는 열린 PR #370·#371·#372가 고치고 있어 이 PR은 고치지 않는다. NSU-129에 전한다.

## 10. 후속 이슈가 따를 규칙

| 이슈 | 따를 것 |
|---|---|
| NSU-103(곡 삭제) | 사용자가 지운 곡(`ARTIST_DELETED`)은 `deletedItems`에 보이지 않는다(2026-12-10, [music_upload/09](09_music_delete.md) §6). 화면 요청에 `FAILED` 곡의 삭제를 넣는다(04 §1.3). 원본 교체를 만들면 `SELECT_SONG`(revision 1을 붙인다)과 함께 목록의 `items`가 지금 쓰는 revision을 보게 바꾸는 일은 NSU-240이 맡는다 |
| NSU-104(재생 중단) | 중단된 곡은 `items`에 `rights.isSuspended = true`로 남는다. 본인에게는 숨기지 않는다 |
| NSU-167(탈퇴) | 탈퇴로 지운 곡은 목록에 나오지 않는다(구현함). 이 API의 탈퇴 계정 테스트는 `401`이다 |
| NSU-87(재생 주소, #370) | 목록에 재생 주소를 넣지 않는다. 아티스트가 자기 곡을 들어야 하면 재생 주소 API가 정한다 |
| 자동 삭제를 켤 때(music_upload/05 §12) | 조건 4는 화면까지 운영에 배포됐는지 본다. 지운 곡 갈래의 훑기 비용(Consequences)을 그때의 거절 건수와 함께 본다 |

## Context

- NSU-207(GitHub #326)의 범위는 셋이다.
  1. 본인 곡 목록과 처리 상태(`audioStatus`)
  2. AI 거절로 지운 곡을 `music.ai-rejection.period`(기본 7일) 동안 함께 돌려주되 3곡 한도에 넣지 않기
  3. 계약을 정한 뒤 화면 요청
- 인수 기준도 셋이다.
  1. 본인 곡만 보인다.
  2. AI 거절로 지운 곡이 기간 안에는 사유·지운 날·재업로드 안내와 함께 보이고, 기간 뒤에는 보이지 않는다.
  3. 화면이 운영에 배포돼 삭제 사유가 보인다(music_upload/05 §12 조건 4).
- `main`의 곡 API는 업로드와 등록 정보 제출뿐이다. 04 §2.3은 이미 "마이페이지 곡 목록"을 전제로 안내를 쓴다.
- 2026-12-03 사용자가 실패 표시로 곡 목록 7일 표시를 골랐다(music_upload/05 §9). 표시 기간은 검사 5-1의 차단 기간과 같다.
- music_upload/06 §17은 NSU-207에 `PROCESSING` 문구를 "분석 중"으로 두고 실패처럼 보이지 않게 하라고 정했다.
- 12-12 시연 준비에서 지금은 DB를 봐야 확인되는 것이 셋이다. 시연 3단계에서 올린 곡의 `PROCESSING`(시연 대본), 추천 곡 계정(A5)의 `ACTIVE`, AI가 거절해 자리를 차지한 `FAILED`(시연 배포 절차 A5)다. 12-10 시드와 12-11 리허설에 쓰려면 12-09 안에 머지해야 한다.
- 화면 이슈 NSU-200(곡 업로드 화면)과 NSU-199(주소의 `musicId`로 여는 화면)는 곡 목록을 범위 밖으로 둔다.
- Linear priority는 Medium이다. 열린 축이 응답 모양 하나이고 되돌리기 쉬워 `/pstack:architect`를 생략했다(engineering-router 2.2).
- 외부 공개 API(public-apis 목록)는 검토하지 않았다. 외부 데이터·서비스가 필요 없다.
- Postgres MCP(`postgres_readonly`)가 연결되지 않아(CONNECT_TIMEOUT), 인덱스와 FK는 마이그레이션 파일로 확인했다.

## Rationale

### 응답 모양: 한 응답에 목록 두 개

| 관점 | 채택: 한 응답에 `items`·`deletedItems` | 배열 하나 + 구분 필드 | 엔드포인트 두 개 |
|---|---|---|---|
| 정확성 | 두 목록이 한 시점이다(§5). `items` 개수가 곡 수 한도가 세는 곡 수와 같다 | 한 시점이다. 한도가 세는 곡은 화면이 구분 필드로 다시 골라야 한다 | 두 요청 사이에 곡이 지워지면 같은 곡이 두 번 나오거나 빠진다 |
| 보안 | 차이 없음(모두 JWT `sub`의 곡만) | 차이 없음 | 차이 없음 |
| 성능 | 요청 1번, SQL 1문장 | 같음 | 요청 2번, SQL 2문장 |
| 메모리 | 차이 없음(곡 3개와 지운 곡 20개 이하) | 차이 없음 | 차이 없음 |
| 확장성 | 지운 곡 사유가 늘어도 `deletedReason` 값만 더한다 | 지운 곡 원소의 §1.1 필드가 모두 `null`이라, 00 §3의 `null` 조건 불변식이 필드마다 생긴다 | 차이 없음 |
| 운영 부담 | 엔드포인트 1개(OpenAPI·보안 테스트 1벌) | 같음 | 엔드포인트 2개 |
| 사용자 경험 | 화면이 한 번 불러 두 영역을 그린다 | 화면이 나눠 그린다 | 두 요청이 어긋나면 한 번 깜빡인다 |
| 구현량 | SQL 하나, record 둘 | SQL 하나, `null`이 많은 record | 컨트롤러 메서드 둘, SQL 둘 |

권장안이 이기는 관점: 정확성, 확장성, 사용자 경험.

### 두 목록을 한 시점으로 읽는 방법

| 관점 | 채택: SQL 한 문장(`UNION ALL`) | 두 문장 + `REPEATABLE READ` 읽기 전용 트랜잭션 | 두 문장, 트랜잭션 없음 |
|---|---|---|---|
| 정확성 | 한 스냅숏이다 | 한 스냅숏이다 | 그 사이에 창구가 곡을 지우면 같은 곡이 두 목록에 나오거나 둘 다에서 빠진다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | DB 왕복 1번 | 격리 수준 설정, 트랜잭션 시작·커밋, 설정 복원 때문에 왕복이 는다 | 왕복 2번 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 연결을 문장 하나 동안만 잡는다 | 트랜잭션 동안 연결을 잡는다(짧다) | 차이 없음 |
| 운영 부담 | 없음 | 격리 수준을 바꾼 연결이 풀로 돌아가는 위험이 있다(`RecommendationApiIntegrationTest`의 알려진 간헐 실패와 같은 종류). 트랜잭션 설정을 넣으려면 `MusicConfig`를 고친다(#370·#371과 겹침) | 없음 |
| 사용자 경험 | 깜빡임 없음 | 깜빡임 없음 | 드물게 한 번 깜빡이고 다음 갱신에서 바로잡힌다 |
| 구현량 | 열을 맞추느라 SQL이 조금 길다 | 트랜잭션 설정 | 가장 적다 |

권장안이 이기는 관점: 정확성, 성능, 운영 부담.

### `deletedItems`의 크기

| 관점 | 채택: 최근 20개(코드 상수) | 상한 없음 | 페이지네이션 | 설정값 상한 |
|---|---|---|---|---|
| 정확성 | 21번째부터는 목록에 없지만 검사 5-1은 여전히 막는다. 그 파일을 올리면 `409 MUSIC_AUDIO_REJECTED`가 이유를 알린다 | 기간 안의 곡이 모두 보인다 | 모두 볼 수 있다 | 채택과 같다 |
| 보안 | 응답 크기가 묶인다 | 남용 계정의 응답이 기간 안 거절 수만큼 커진다(자동 삭제를 켠 서버에서 하루 최대 약 1,450개, music_upload/05 §10) | 묶인다 | 묶인다 |
| 성능 | 훑은 뒤 20개만 정렬해 보낸다 | 훑은 뒤 전부 보낸다 | 쪽마다 다시 훑는다 | 채택과 같다 |
| 메모리 | 응답마다 20개까지 | 상한 없음 | 쪽 크기까지 | 채택과 같다 |
| 확장성 | 차이 없음(훑는 비용은 네 안이 같다, Consequences) | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 없음 | 없음 | 커서 규칙(00 §5.1)과 테스트 | 설정 검증과 문서 |
| 사용자 경험 | 정상 사용(한 주에 몇 개)은 모두 보인다 | 같음 | 보통 0~2개인 목록에 쪽 넘김이 생긴다 | 채택과 같다 |
| 구현량 | `LIMIT` 하나 | 가장 적다 | 커서·쪽 테스트 | 설정·검증 |

권장안이 이기는 관점: 보안, 메모리, 운영 부담. 정상 사용의 사용자 경험은 같다.

### 코드 위치

| 관점 | 채택: `MusicTable` 메서드 + `MusicUploads.list` | 새 조회 클래스(`MusicConfig`의 `@Bean`) | 새 조회 클래스(`@Component`) |
|---|---|---|---|
| 정확성 | `SELECT_SONG`·`view(rs)`를 그대로 써서 `items`가 업로드 응답과 같은 모양임을 코드가 보장한다. 기간은 검사 5-1과 같은 필드다 | `SELECT_SONG`·`view`가 `MusicTable`의 private이라 SQL과 변환을 복사한다. 업로드 응답과 어긋날 수 있다 | 같음 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음(같은 SQL) | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | `MusicTable`을 #370도 고친다. 서로 다른 자리에 메서드를 더해 병합이 단순하다(지휘 세션이 범위를 정했다) | `MusicConfig`를 #370·#371이 함께 고친다 | music 패키지에서 이 클래스만 등록 방식이 다르다 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 가장 적다 | SQL·변환 복사, 빈 등록 | SQL·변환 복사 |

권장안이 이기는 관점: 정확성, 운영 부담.

### PR 하나로 낸다

| 관점 | 채택: PR 하나 | PR 둘(목록 먼저, 지운 곡 나중) |
|---|---|---|
| 정확성 | 한 시점 설계(§5)를 한 번에 검증한다 | 둘째 PR이 SQL을 `UNION ALL`로 바꾸며 다시 검증한다 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 사람 리뷰 1번 | 사람 리뷰 2번 |
| 사용자 경험 | 화면을 계약 하나로 한 번에 만든다 | 화면을 두 번 고치거나 둘째 PR을 기다린다 |
| 구현량·일정 | 지운 곡 갈래는 SQL 갈래 하나와 테스트 몇 개다. 시연 서버에서는 `[]`라 시연 위험이 작다 | 합은 같고 PR·리뷰가 하나 더 든다 |

권장안이 이기는 관점: 운영 부담, 사용자 경험, 정확성.

## Consequences

- 아티스트가 자기 곡과 처리 상태를 API로 본다. 시연 준비에서 DB를 보지 않고 `PROCESSING`·`ACTIVE`·`FAILED`를 확인한다.
- 지운 곡 갈래의 비용은 그 아티스트의 `FAILED` revision 수에 비례한다. revision 행은 동의 기록 보존(SSOT `AI-038`) 때문에 지우지 않아 줄지 않는다.
  - 자동 삭제가 꺼진 서버에서는 `FAILED` 곡이 자리를 차지해 아티스트당 3개를 넘지 않는다.
  - 자동 삭제를 켠 서버에서는 남용 계정이 하루 최대 약 1,450개를 쌓을 수 있다(music_upload/05 §10). 목록은 요청 한도가 없어 그 계정이 되풀이해 부를 수 있다.
  - 그래서 자동 삭제를 켤 때 이 비용을 다시 본다. 필요하면 `music (artist_id, deleted_at) WHERE deleted_reason = 'AI_INPUT_REJECTED'` 부분 인덱스를 더한다(§6 `shortcut:` 주석).
- 20개를 넘으면 목록과 검사 5-1이 어긋난다. 목록에 없는 파일도 기간 안이면 `409 MUSIC_AUDIO_REJECTED`이고, 그 오류가 이유를 알린다.
- 목록 SQL이 검사 5-1의 조건 문자열을 복사한다. 한쪽만 바뀌면 화면 안내와 서버 판정이 어긋난다. 경계 테스트(§8)가 이를 잡는다.
- `MusicUploads`가 목록도 맡아 이름보다 하는 일이 넓어진다. 표시 기간과 차단 기간을 한 클래스의 한 필드가 정하게 하려는 선택이다. 클래스 설명을 고친다.
- 화면이 운영에 배포되기 전에는 music_upload/05 §12 조건 4가 채워지지 않는다.

## Excluded

- 곡 하나 조회 API: 곡이 3개 이하라 목록으로 충분하다. 주소에 `musicId`가 있는 화면(NSU-199)은 목록에서 찾는다. 그런 API가 생기면 업로드 응답에 `Location`을 넣는다(하위 호환).
- 페이지네이션과 잘림 표시(`hasMore`, 전체 수): 크기가 정해진 목록이다(00 §5). 정상 사용에서 20개를 넘지 않는다. 필요해지면 필드를 더한다(하위 호환).
- 거절 기간, 다시 올릴 수 있는 시각: 서버 설정이라 계약 값이 아니다(music_upload/05 §7). 화면이 기간을 가정하면 설정을 바꿀 때 안내가 틀린다.
- 곡 수 한도 값: 계약(04 §2.2 검사 6)과 SSOT `AI-032`가 3으로 정한 상수다.
- 안내 문구 필드: 문구는 화면이 사유(`deletedReason`)와 상태(`audioStatus`)로 정한다. 클라이언트는 서버의 `message`를 해석하지 않는다(00 §8).
- AI의 `code`·`reason`: 서버 로그와 운영 알림의 고정 라벨에만 쓴다(music_upload/05 §10). 화면 문구는 사유마다 달라지지 않는다(music_upload/05 §9).
- 재생 주소: 재생 주소 API(02 §2.5, NSU-87)가 맡는다.
- 저장소 객체 키, 파일 SHA-256, `audioRevision`, 등록번호: 서버 사이에서만 쓰거나(04 §1.1) 화면에 필요 없다.
- 요청 한도: 다른 본인 조회처럼 쓰지 않는다(11 §4). `MUSIC` 한도를 쓰면 목록이 업로드 예산을 줄인다.
- 조회 전용 `503` 오류 코드: 연결 대기 초과는 모든 API가 함께 쓰는 `503 SERVER_BUSY`다([db_timeouts/03](../db_timeouts/03_connection_wait_response.md), 2026-12-09. 처음에는 다른 본인 조회처럼 `500`이었다). 조회만의 code는 만들지 않는다.
- 새 인덱스·마이그레이션: 두 갈래 모두 기존 인덱스를 탄다(§5). 자동 삭제를 켤 때 다시 본다(Consequences).
- 앱 밖 알림: music_upload/05 §9가 하지 않기로 했다.
- 외부 공개 API: 외부 데이터·서비스가 필요 없어 public-apis 목록을 보지 않았다.

## Reused

- `MusicTable.SELECT_SONG`·`view(rs)`: 04 §1.1 곡을 만드는 SQL과 변환. 업로드 응답과 같은 모양을 보장한다.
- `MusicTable.isRejectedUpload`의 조인·조건(검사 5-1): 파일 해시 조건만 뺀다.
- `MusicUploads.rejectionPeriod`(설정 `music.ai-rejection.period`, `MusicConfig`가 넣는다).
- `MusicView.timestamp`: `deletedAt`의 시각 형식(00 §4).
- 인덱스 `uk_music_artist_upload_sha256`·`idx_music_audio_revisions_failed_sha256`, 합성 FK `fk_music_audio_revisions_music_owner`.
- `SecurityConfig`의 곡 경로 규칙(`MUSIC_ENDPOINTS`, 모든 메서드에 ARTIST)과 `MultipartEndpoints`(메서드·경로로 multipart를 받는 요청을 가른다). 바꾸지 않는다.
- `MusicController`의 `@AuthenticationPrincipal Jwt`와 `sub` 변환.
- 본인 조회의 계정 상태 규칙(09 §4.1, 11 §4)과 목록 응답 모양 `{"items": [...]}`(00 §5, 11 §3).
- 테스트: `StatementCountingConfiguration`·`StatementLog`(SQL 문장 수), Testcontainers.
- 찾았지만 쓰지 않은 것: `MusicTransactions`(쓰기 허가·잠금·트랜잭션)는 쓰기 경로용이다. 목록은 문장 하나라 트랜잭션이 필요 없다.

## Rejected Alternatives

- 배열 하나 + 구분 필드, 엔드포인트 두 개: Rationale 표.
- 두 문장 + `REPEATABLE READ`, 두 문장 트랜잭션 없음: Rationale 표.
- `deletedItems` 상한 없음, 페이지네이션, 설정값 상한: Rationale 표.
- 새 조회 클래스(`@Bean`·`@Component`): Rationale 표.
- PR 두 개(목록 먼저): Rationale 표.
- `music`에서 `artist_id`로 지운 곡 찾기: `music`에는 지운 곡을 `artist_id`로 찾는 인덱스가 없어 표 전체를 훑는다. revision 부분 인덱스는 그 아티스트의 `FAILED` 행만 본다.
- 지운 곡도 `items` 모양(04 §1.1)으로 넣기: 지운 곡의 처리 상태·권리 상태를 보이면 화면이 살아 있는 곡처럼 그릴 수 있다. 화면에 필요한 것은 제목·사유·지운 날뿐이다(music_upload/05 §9).

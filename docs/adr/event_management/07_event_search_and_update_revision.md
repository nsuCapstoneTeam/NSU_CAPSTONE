# ADR: 행사 찾기 목록은 상세 조회와 같은 판정으로 PRIVATE 행사를 거르고, 행사 수정은 `revision`으로 충돌을 막는다

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정). 장소 종류(Venue Type)는 사용자 결정(2026-12-08, B)대로 이번에 행사 항목과 찾기 조건으로 더한다. 행사 항목은 [ADR 08](./08_event_venue_type.md)이 정한다
- 결정일: **2026-12-08** (NSU-191 설계 세션)
- 관련: [15 행사 찾기 API](../../api/15_event_search.md), [03 행사 API §0·§1·§3.1·§3.5·§4·§5.4·§9·§11·§12.4](../../api/03_events.md), [00 공통 규칙 §1·§2·§5.1](../../api/00_conventions.md), [13 AI 추천 설정 API](../../api/13_ai_recommendation_settings.md), [10 행사 댓글 §5.3](../../api/10_event_comments.md), [ADR 06 PRIVATE 행사 열람 조건](./06_private_event_access_policy.md), [ADR 08 행사 장소 종류](./08_event_venue_type.md), [ADR 04 행사 내용 불변식과 관리 가능한 행사 읽기](./04_event_content_invariants_and_access.md), [ADR 01 지역 코드 표준](./01_region_code_standard.md), [recommendation_eligibility/00](../recommendation_eligibility/00_eligibility_rules.md), SSOT `SEARCH-049`·`EVT-042`·`EVT-043`·`EVT-044` v1.27, NSU-191, NSU-127

---

## Decision

1. **행사 찾기는 `GET /api/v1/events`다. 로그인한 사용자는 모두 부를 수 있고, 상세 조회가 `200`인 행사만 나온다.**
   - 호출 주체는 ARTIST와 EVENT_PARTNER다. 역할로 거절(`403`)하지 않는다. 비로그인은 `401`이다. 지금 보안 설정(`anyRequest().authenticated()`)이 그렇게 하므로 설정을 바꾸지 않는다.
   - 목록 범위는 `OPEN`이고, 시작이 지금보다 늦고, 삭제하지 않은 행사다. 취소한 행사와 시작한 행사는 나오지 않는다. 상세 조회로는 03 §4·§5.2대로 여전히 본다.
   - 보이는 행사는 PUBLIC 전부, 내가 등록한 PRIVATE, 03 §4 조건을 통과한 PRIVATE이다.
   - 같음: 목록 범위 안에서 검색 조건에 맞는 행사가 목록에 나오는 것과, 같은 스냅숏에서 그 사용자의 상세 조회가 `200`인 것은 같다. 두 방향 모두 성립한다.
   - 본인확인 전 ARTIST와 EVENT_PARTNER는 PUBLIC과 자기 PRIVATE만 본다. 판정에서 떨어진 PRIVATE 행사는 오류 없이 빠진다. 몇 건이 빠졌는지 알리지 않는다.

2. **검색 조건은 일곱 개이고 모두 선택이다.** 여러 조건을 함께 보내면 모두 만족하는 행사만 나온다(AND).

   | `SEARCH-049` | 파라미터 | 뜻 |
   |---|---|---|
   | Region | `regionCode` | 코드 하나. 시·도 2자리면 그 시·도 안의 행사, 시·군·구 5자리면 그 시·군·구의 행사 |
   | Date | `startDateFrom`, `startDateTo` | 행사 시작 날짜(`startDate`, `Asia/Seoul`)가 두 날짜 사이(양 끝 포함) |
   | Genre | `genres` | 행사 장르와 하나라도 겹침(OR) |
   | Price | `feeMin` | 예산 최대 ≥ `feeMin`. 03 §4 예산 조건(출연료 최소 ≤ 예산 최대)과 같은 식 |
   | Event Type | `eventTypes` | 행사 종류가 이 중 하나(OR) |
   | Public/Private | `visibility` | `PUBLIC` 또는 `PRIVATE` 하나 |
   | Venue Type | `venueTypes` | 장소 종류가 이 중 하나(OR). 장소 종류가 없는 행사는 나오지 않는다([ADR 08](./08_event_venue_type.md) 결정 9) |

   - 여러 값 파라미터는 반복(`genres=BALLAD&genres=ROCK`)과 쉼표(`genres=BALLAD,ROCK`)를 모두 받는다. 서버가 값마다 쉼표로 나누므로 섞어 보내도 결과가 같다. 같은 값은 한 번으로 본다.
   - 값 하나 파라미터를 두 번 보내거나, 빈 값·목록에 없는 값·소문자를 보내면 `400 VALIDATION_ERROR`다. 파라미터는 문자열로 받아 서버가 검사한다(03 §6과 같은 방식, `ProblemDetail` 없음).
   - 이 표에 없는 파라미터는 무시한다. 이름을 틀리게 보내면(단수 `venueType`, `genre`) 오류 없이 그 조건이 빠진다. 나중에 선택 파라미터를 더해도 지금 클라이언트가 깨지지 않는다.
   - 값 개수 상한은 두지 않는다. 같은 값을 하나로 보므로 개수가 enum 값 수를 넘지 않는다.

3. **정렬은 시작이 빠른 순 하나다.** 시작이 같으면 `id` 순이다. `sort` 파라미터는 없다. 나중에 선택 파라미터로 더해도 하위 호환이다.

4. **페이지는 cursor 방식(00 §5.1)이다.** 응답은 `{"items": [...], "nextCursor": "..."}`이고, `items`의 원소는 03 §3.5 행사다. 목록은 총 건수를 주지 않는다(결정 5).
   - cursor는 마지막 행사의 시작 시각(마이크로초)과 `id`를 담는다. 형식과 검사는 댓글 cursor(`CommentCursor`)와 같고 접두어만 다르다. 다른 목록의 cursor는 `400`이다.
   - 다음 페이지는 `(start_at, id) > (cursor의 값)`부터 `size + 1`건을 읽는다(keyset). 한 건이 남으면 `nextCursor`를 준다.
   - 검색 조건을 바꾸면 cursor 없이 처음부터 부른다. cursor는 위치만 담으므로 다른 조건과 함께 와도 오류가 아니다. 그 위치 앞의 행사가 나오지 않을 뿐이다.

5. **지도와 총 건수는 `GET /api/v1/events/region-counts`가 준다.**
   - 파라미터는 결정 2와 같다. 세는 행사는 같은 조건으로 목록을 끝까지 넘겨 받는 행사와 같다(같은 범위, 같은 공개 범위 식, 같은 판정).
   - 응답은 `{"total": 5, "regions": [{"regionCode": "11680", "count": 3}, ...]}`다. 행사가 있는 시·군·구만 코드 순으로 준다. 시·도별 수는 화면이 코드 앞 두 자리로 더한다.
   - 고정 경로라 경로 변수(`/{eventId}`)의 상세 조회보다 먼저 맞는다. 테스트로 확인한다.

6. **PRIVATE 판정은 목록 요청마다 한 번에 한다(일괄 판정).**
   - 새 포트 `CanViewPrivateEvents`를 `event.application`에 둔다. `recommendation.eligibility.application`의 `MatchingArtistCanViewPrivateEvent`가 기존 포트와 함께 구현한다. 상세 조회의 `canView`와 같은 행사별 판정 메서드(`ArtistConditions.firstFailure` + 장르 겹침)를 함께 쓴다.
   - 순서:
     1. 본인확인을 한 번 읽는다. `VERIFIED_ARTIST`가 아니면 빈 결과다.
     2. 프로필을 한 번 읽는다. 없으면 빈 결과다.
     3. 후보를 한 번 읽는다. 후보는 목록 범위 안에서 검색 조건에 맞고, 내가 등록하지 않은 PRIVATE 행사다. 목록 요청이면 cursor 뒤의 행사만 읽는다.
      4. 일정을 한 번 읽는다. 후보마다의 시간대와 겹치거나 맞닿는 일정만 한 SQL로 읽는다. 조건은 상세 조회의 일정 조회(`ArtistScheduleTable.findOverlapping`)와 같고, 후보의 `[시작, 끝]` 구간 중 하나라도 맞으면 읽는다. 구간은 시작·끝 배열 두 개로 넘기고 `unnest` + `EXISTS`로 거른다. 구간마다 `OR`와 파라미터를 늘리지 않는다. 늘리면 후보가 많을 때 PostgreSQL의 문장당 바인드 한도(65,535)를 넘어 정상 검색이 `500`이 된다. 후보가 없어도 빈 구간 목록으로 한 번 읽는다(결정 7).
     5. 후보마다 그 행사 시간대와 겹치거나 맞닿는 일정만 남겨 행사별 판정을 부른다. 남기는 조건은 일정 조회 SQL과 같다(`null` 시각은 맞지 않는 것으로 본다).
     6. 통과한 후보의 `id`로 페이지를 읽는다. 공개 범위 식은 `visibility = 'PUBLIC' OR event_partner_id = :viewerId OR id = ANY(:visibleIds)`다.
   - 5의 일정은 상세 조회가 그 행사로 읽는 일정과 같은 행이다. 4가 후보마다 같은 조건으로 읽은 행의 합집합이기 때문이다. 멀리 떨어진 두 후보 사이의 일정은 읽지 않는다. 그래서 읽는 일정 수는 후보 시간대에 걸친 일정 수를 넘지 않고, 몇 년 뒤의 후보 하나가 그 사이 일정 전체를 메모리에 올리지 않는다.
   - 판정 결과는 일정 순서와 관계없다. `ArtistConditions`는 `AVAILABLE` 일정을 시작 순으로 정렬해 이어 붙이고, 막힌 일정과 잘못된 일정은 하나라도 있는지만 본다.
   - 판정 조회의 순서와 횟수는 보는 사람의 상태(본인확인, 프로필)와 요청 파라미터로만 정해진다. 숨은 PRIVATE 행사가 있는지와 관계없다(결정 7).
   - `visibility=PUBLIC`이면 판정하지 않는다.
   - 한 요청의 SQL 문장은 후보 수와 페이지 크기와 관계없이 7개 이하다(지역 확인, 본인확인, 프로필, 후보, 일정, 페이지, 페이지 행사 읽기).
   - 후보가 1,000건을 넘으면 WARN 로그를 남기고 그래도 모두 판정한다. 그 자리에 `shortcut:` 주석으로 판정을 SQL로 옮길 시점(WARN이 보일 때, 같은 예시 표 대조 테스트와 함께)을 적는다.

7. **한 요청은 한 스냅숏에서 읽는다. 판정 조회가 실패하면 목록 전체가 `500`이다.**
   - 목록과 지역별 개수의 서비스 메서드를 `@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)`로 한다. 지금 시각은 요청마다 한 번 읽어 범위·후보·일정 구간에 함께 쓴다. ADR 06 결정 3과 같은 이유다. 행사를 읽은 뒤 커밋된 삭제·본인확인 변경이 같은 요청의 판정에 섞이지 않는다.
   - 판정 조회(본인확인·프로필·후보·일정)가 예외로 끝나면 그대로 던져 `500 INTERNAL_SERVER_ERROR`다. PRIVATE만 빼고 `200`을 주지 않는다.
   - ADR 06 결정 2는 상세 조회에서 판정 조회 실패를 `404`로 바꿨다. 행사 하나의 `500`과 `404`가 그 행사의 존재를 가르기 때문이다. 목록은 결정 6의 순서가 숨은 PRIVATE 행사와 관계없다. 같은 장애에서 같은 사용자의 같은 요청은 PRIVATE 행사가 있든 없든 `500`이라 드러나는 것이 없다.
   - 후보 한 건의 판정(순수 Java)이 예외로 끝나면 그 행사만 거부하고 ERROR 로그를 남긴다. 상세 조회에서 같은 행사가 `404`인 것과 같다.

8. **로그는 페이지당 허용 한 줄이다.**
   - 목록 응답에 내가 등록하지 않은 PRIVATE 행사가 있으면 INFO 한 줄을 남긴다: `PRIVATE 행사 목록 노출을 허용했다: viewerId={}, eventIds={}`. `eventIds`는 그 페이지에 실린 것만이다. 뜻은 ADR 06 결정 8의 허용 로그와 같은 "열람 허가"다.
   - 후보마다 거부 로그는 남기지 않는다. 한 요청에 수백 줄이 될 수 있다. 상세 조회의 거부 로그(ADR 06 결정 8)는 그대로다.
   - 지역별 개수는 허용 로그를 남기지 않는다. 행사 내용이 나가지 않는다.
   - 후보가 1,000건을 넘으면 WARN(`PRIVATE 행사 목록 판정 후보가 많다: candidates={}`)이다. 후보 한 건의 판정 예외는 ERROR(`PRIVATE 행사 목록 판정에 실패해 그 행사를 뺐다: eventId={}, viewerId={}`, 원인 예외 포함)다.
   - 프로필·일정 값은 로그에 넣지 않는다. 지표는 더하지 않는다(ADR 06 결정 8과 같다).

9. **마이그레이션은 주제별 파일로 나눈다. 이 ADR은 `revision` 열과 부분 인덱스를 더한다.**

   ```sql
   -- `revision` 열(버전 비교)
   SET LOCAL lock_timeout = '3s';
   ALTER TABLE events ADD COLUMN revision BIGINT NOT NULL DEFAULT 0;
   ```

   ```sql
   -- 행사 찾기 부분 인덱스(열람 판정)
   SET LOCAL lock_timeout = '3s';
   CREATE INDEX idx_events_open_start_at ON events (start_at, id)
       WHERE deleted_at IS NULL AND status = 'OPEN';
   ```

   - NSU-191의 마이그레이션은 세 파일이다: `revision` 열, 부분 인덱스, 장소 종류([ADR 08](./08_event_venue_type.md) 결정 8). 커밋과 PR 설명의 세 묶음(열람 판정, 버전 비교, 등록 계약 변경)에 맞춘다.
   - 번호는 머지 직전 main의 최대 번호 + 1부터 잇는다. 2026-12-08 #367(V24)과 #370(V25)이 머지된 뒤 V26(장소 종류), V27(`revision`), V28(행사 찾기 부분 인덱스)로 맞췄다. Flyway는 같은 번호를 기동에서 막고, git 충돌로는 드러나지 않는다.
   - 상수 기본값을 가진 열 추가는 표를 다시 쓰지 않는다. 기본값은 메타데이터에 두고 기존 행을 읽을 때 돌려준다(PostgreSQL 문서 `ALTER TABLE`, Context7 확인).
   - 인덱스는 00 §5.1이 요구하는 정렬 값과 식별자 순서다. 부분 인덱스라 취소·삭제한 행사를 담지 않는다. 일반 `CREATE INDEX`는 만드는 동안 쓰기를 막는다(읽기는 막지 않는다). `CONCURRENTLY`는 앱 시작 마이그레이션에 넣지 않는다([db_timeouts/00](../db_timeouts/00_statement_and_socket_timeout.md) 결정 4, `DatabaseTimeoutRules`가 막는다).
   - 구현 세션이 파일을 쓰기 전에 `supabase-postgres-best-practices` 스킬로 검사했다. Postgres MCP는 연결되지 않아 행 수와 기존 인덱스를 확인하지 못했다. 그래서 아래 배포 직전 확인을 둔다.
   - 배포 직전 확인(2026-12-09 강석윤 님 PR 리뷰 P2): NSU-191을 배포하기 직전에 대상 DB에서 `SELECT count(*) FROM events;`, `SELECT pg_size_pretty(pg_table_size('events'));`, `SELECT indexname, indexdef FROM pg_indexes WHERE tablename = 'events';`를 돌린다(runbook §2.3 D6). 세 경우로 나눈다.
     1. `events`가 없다(`SELECT to_regclass('public.events');`가 `NULL`): `flyway_schema_history`가 없거나 V5 행이 없으면 새 DB다. "새 DB, 기존 행사 없음"을 기록하고 배포한다. V5가 적용된 기록이 있는데 표가 없으면 배포하지 않는다.
     2. 행 수 10만 건 이하이고 표 크기 256MB 이하이며 `idx_events_open_start_at`이 없다: 그대로 배포한다.
     3. 기준을 넘거나 같은 이름의 인덱스가 이미 있다: 배포하지 않는다. 마이그레이션을 다시 설계한다(이 PR의 범위 밖이다). 다시 설계할 때는 db_timeouts/00 결정 4대로 큰 표의 인덱스와 `VALIDATE CONSTRAINT`를 운영자 psql 런북 단계로 나누고, V28이 미리 만든 인덱스와 부딪히지 않게 한다. 배포 전이라 Flyway 기록에 V26~V28이 없어 파일을 바꿀 수 있다.
     - 기준을 넘는 경우를 지금 파일로 대비하지 않는 이유: 넘을 수 있는 DB가 없다. 시연 DB는 이 배포에서 새로 만들고(1번), 개발자 로컬 DB는 작다. 쓰이지 않을 대비 경로는 검증할 수 없어 틀린 채로 남기 쉽다.
     - 근거(2026-12-09 로컬 측정, PostgreSQL 18.6, 캐시가 따뜻한 상태, 행당 설명 500자): V26 CHECK와 V28 인덱스가 1만 행 0.005초, 10만 행(212MB) 0.03초, 100만 행(2.1GB) 0.2~0.25초. V27은 행 수와 관계없이 0.001초다. 캐시가 차가운 디스크에서는 표를 처음부터 읽어 더 걸린다. 256MB면 초당 125MB 디스크에서도 약 2초라 기준을 표 크기로도 둔다.
     - 시연 서버는 공개 쓰기를 허용 목록 계정만 하게 막아(NSU-158) 행사가 시드와 팀 계정의 것뿐이다. 기준을 넘을 가능성은 작다.

10. **행사 수정은 본문의 선택 필드 `revision`으로 버전을 비교한다.**
    - 응답: 모든 행사 응답(03 §3.5)에 `revision`(정수)을 더한다. 상세, 등록·수정·취소 응답, 내 행사 목록, 행사 찾기가 모두 같다.
    - 요청: 수정(`PUT`) 본문에 `revision`(정수 \| `null`, 0 이상)을 더한다. 빠지거나 `null`일 때는 행사 찾기 공개 스위치(결정 13)를 따른다. 꺼져 있으면 비교하지 않아 지금 화면의 `PUT`(`frontend/src/features/events/events-api.js`)이 그대로 동작한다. 다만 저장된 PRIVATE을 PUBLIC으로 바꾸는 수정은 `400 VALIDATION_ERROR`다(결정 13). 켜져 있으면 `revision` 없는 수정은 모두 `400 VALIDATION_ERROR`다. 음수와 소수는 `400 VALIDATION_ERROR`다. JSON 숫자만 받는다. 다른 정수 필드처럼 Jackson 기본 변환을 쓰면 `""`가 `null`로 읽혀 비교를 건너뛴다. 그래서 문자열(`""`, `"3"`)은 숫자 전용 변환(`JsonNumberOnlyDeserializer`와 같은 방식, 09 §2)으로 거절해 Spring 표준 400(`ProblemDetail`)이다. 필드를 빼거나 JSON `null`일 때만 "보내지 않은 것"으로 본다.
    - 등록(`POST`)은 같은 본문 형식을 쓴다. `revision`의 형식은 검사하지만 값은 쓰지 않고, 멱등 키의 같은 본문 비교(03 §5.3.1)에도 넣지 않는다. 전에 모르는 필드로 무시하던 잘못된 `revision`이 `400`이 되지만, 지금 화면은 등록에 `revision`을 보내지 않는다.
    - 비교: 행을 잠근 뒤(`SELECT … FOR UPDATE`) 저장된 값과 비교한다. 다르면 `409 EVENT_CHANGED`("다른 곳에서 행사가 바뀌었습니다. 행사를 다시 불러와 주세요.")이고 아무것도 바꾸지 않는다.
    - 검사 순서: `… → 404 → 403 → 409 EVENT_ALREADY_STARTED·EVENT_CANCELLED → 409 EVENT_CHANGED`(`revision`을 보냈을 때) 또는 `400 VALIDATION_ERROR`(보내지 않고 PRIVATE → PUBLIC, 결정 13) `→ 400 EVENT_START_IN_PAST → 200`. 다른 화면이 취소했으면 `revision`도 다르지만, "취소됨"이 화면에 더 쓸모 있는 답이다.
    - 늘어나는 때: 행을 바꾸는 쓰기마다 1 는다. 수정과 실제로 바뀐 취소는 `updatedAt`을 바꾸므로 성공할 때마다 는다. 삭제도 는다. 이미 취소된 행사의 취소는 행을 바꾸지 않으므로 그대로다. 새 행사는 0이다.
    - 계약(03 §3.5)은 증가 폭과, 같은 내용으로 고친 수정에서 커지는지를 약속하지 않는다. 화면은 받은 값을 그대로 보낸다.
    - 엔티티: `Event`에 JPA `@Version private Long revision;`(래퍼 타입)을 둔다.
      - 행 잠금 뒤에 비교하므로 Hibernate가 저장할 때 붙이는 `WHERE revision = ?` 검사는 실패하지 않는다. 행사 쓰기는 모두 `EventAccess`의 행 잠금을 거친다. 운영 코드에 행사 행을 직접 바꾸는 SQL은 없다(마이그레이션 V14만).
      - 배포 경계: 이전 서버와 NSU-191 서버가 함께 행사를 쓰는 때가 없어야 한다. 이전 서버의 엔티티에는 `@Version`이 없어 그 서버의 수정·취소가 `revision`을 올리지 않는다. 그 사이 새 서버가 준 `revision`은 이전 서버의 변경 뒤에도 맞아, 오래된 본문이 그 변경(예: PRIVATE 전환)을 덮어쓴다. 지금 backend는 한 대(시연 서버 runbook S10)이고 이전 컨테이너를 멈춘 뒤 새 컨테이너를 띄운다. 두 대 이상이나 겹쳐 띄우는 배포(blue-green, rolling)로 바꾸려면 이 경계를 먼저 다시 정한다. 되돌리기 금지(ADR 08 결정 7, R5)와 함께 PR 설명의 배포 확인 항목에 적는다.
      - `PESSIMISTIC_WRITE` 잠금은 버전을 올리지 않는다. 바뀐 엔티티를 저장할 때만 오른다(Hibernate 문서, Context7 확인).
      - 등록은 `persist`다. Hibernate는 `null` 버전을 0으로 시작한다. 래퍼 타입이라 Spring Data `save`도 버전이 `null`인 행사를 새 행사로 본다. Hibernate 6.6부터 버전이 있는 엔티티의 `merge`는 행이 없으면 넣지 않고 `OptimisticLockException`을 던진다. 새 행사를 `merge`로 저장하는 길을 만들지 않는다.
    - 취소·삭제는 `revision`을 받지 않는다. 되돌릴 수 없는 한 방향 변경이라 덮어쓸 내용이 없고, 같은 요청을 다시 보내도 결과가 같다.
    - 화면: 수정 화면을 열 때 받은 `revision`을 `PUT`에 넣는다. 성공 응답의 `revision`을 다음 수정에 쓴다. 숫자를 스스로 계산하지 않는다. `409 EVENT_CHANGED`면 안내하고 행사를 다시 불러온다. 자동으로 다시 보내지 않는다. 다시 보내면 다른 화면의 변경을 덮어쓴다.
    - 응답을 받지 못한 수정은 결과를 모른다. 서버에서 아직 처리 중일 수 있고, 행 잠금을 잡지 않는 상세 조회가 그보다 먼저 옛 값을 돌려줄 수 있다. 같은 `revision`으로 다시 보내면, 먼저 보낸 수정이 저장돼 `revision`이 커졌을 때만 `409 EVENT_CHANGED`다. 서버는 다시 보낸 요청과 다른 화면의 저장을 구분하지 않는다. 화면은 자동으로 다시 보내지 않고 "저장됐는지 확인하지 못했다"로 보여 준다. 다시 불러온 값은 그때의 상태이고, 그 `revision`으로 보낸 다음 수정은 늦게 저장된 수정을 덮어쓰지 않는다(03 §5.4). 수정에 멱등 키를 더하지 않는다. 등록자 한 사람의 수정이다.

11. **노출 위험을 다시 보았다. 정책은 바꾸지 않는다.**
    - 목록이 생기면 PRIVATE 행사를 주소 없이 찾을 수 있다. 프로필(지역·출연료·장르·공연 형태)과 일정을 넓게 적은 `VERIFIED_ARTIST`는 막힌 일정이 겹치지 않는 PRIVATE 행사를 거의 모두 본다.
    - 이 노출은 정책이 정한 범위다. `SEARCH-049`는 "PRIVATE는 Access Policy를 통과한 Event만 반환한다"고 정했다. Access Policy(`EVT-044` v1.27)는 2026-12-02 사용자가 고른 판정식이다(ADR 06 결정 1).
    - 막는 장치는 세 가지다. 실명 본인확인을 마친 계정만 본다. 페이지마다 허용 로그(결정 8)가 누가 어느 행사를 봤는지 남긴다. 검색 조건과 관계없이 판정이 범위를 정하므로 조건을 바꿔 더 보지 못한다.
    - 다시 볼 때: 허용 로그에서 한 계정이 프로필·일정을 넓힌 뒤 많은 PRIVATE 행사를 본 사례가 나오면, 프로필 변경 한도나 PRIVATE 노출 한도를 후속 이슈로 정한다.
    - 지휘 세션에 특이사항으로 알린다.

12. **코드는 새 클래스에 둔다. `EventAccess`와 `CanViewPrivateEvent`는 고치지 않는다.**

    | 위치 | 클래스 | 하는 일 |
    |---|---|---|
    | `event.presentation` | `EventSearchController`(태그 "행사") | 두 `GET`. 파라미터를 문자열로 받아 검사한다 |
    | `event.presentation.dto` | `EventSliceResponse`, `RegionCountsResponse` | 응답 |
    | `event.application` | `EventSearchService` | 결정 6·7의 흐름 |
    | `event.application` | `EventSearchCondition`, `EventCursor`, `EventSlice`, `RegionCounts` | 값 |
    | `event.application` | `CanViewPrivateEvents` | 일괄 판정 포트(다른 모듈이 구현하는 공개 인터페이스) |
    | `event.repository` | 검색 질의(JdbcClient 표 클래스 또는 Spring Data `Specification`) | 후보·페이지·개수 질의 |
    | `event.region` | `RegionRepository`에 시·도 존재 확인 메서드 1개 | 지역 검사 |
    | `recommendation.eligibility.application` | `MatchingArtistCanViewPrivateEvent`(두 포트 구현) | 판정 메서드 공유 |
    | 행사 수정 | `Event`(`@Version`), `EventRequest`·`EventResponse`(`revision`), `EventService.update`(비교) | 결정 10 |
    | 장소 종류 | `VenueType`, `Event`·`EventContent`·`EventRequest`·`EventResponse`(`venueType`), 찾기 조건 `venueTypes` | [ADR 08](./08_event_venue_type.md) |
    | 공개 스위치 | 설정 `event.search.enabled`, `EventSearchController`(꺼짐 `503`), 수정의 `revision` 필수 검사 | 결정 13 |

    - 패키지 의존은 `recommendation.eligibility → event` 하나다. `event`는 포트만 안다(ADR 04·06과 같다).
    - `EventAccess`는 열린 PR #370이 고친다. 목록은 행 단위 접근 판정(`Operation`)을 쓰지 않는다.
    - `CanViewPrivateEvent`는 테스트가 람다로 구현하는 함수형 인터페이스다. 메서드를 더하면 깨지므로 새 포트를 따로 둔다.
    - 공유 파일은 머지 직전 한 커밋으로 고치고, 고치기 전에 지휘 세션에 알린다: `ErrorCode.java`(`EVENT_CHANGED`, `EVENT_SEARCH_UNAVAILABLE`, 강석윤 님 파일), `OpenApiDocsIntegrationTest`(연산 수 +2), `lombok-style-files.txt`(새 파일). `SecurityConfig.java`와 `00_conventions.md`는 고치지 않는다.

13. **행사 찾기는 공개 스위치 `event.search.enabled`(기본 꺼짐)를 켠 뒤에만 열린다. 켜면 수정의 `revision`이 필수가 된다.**
    - 꺼짐: 두 찾기 API가 `503 EVENT_SEARCH_UNAVAILABLE`("지금은 행사 찾기를 쓸 수 없습니다.")다. 검사 순서는 `401` 다음, 파라미터 검사 전이다. 수정의 `revision`은 결정 10대로 선택이다.
    - 켜짐: 찾기 API는 결정 1~9대로 동작한다. 수정(`PUT`) 본문에 `revision`이 없거나 `null`이면 `400 VALIDATION_ERROR`다. 본문 검증 단계에서 거절해 행을 읽지도 잠그지도 않는다. 등록(`POST`)은 그대로다(형식만 검사, 결정 10).
    - 한 스위치로 묶는 이유: 찾기가 열리는 순간 옛 화면의 저장이 막혀 있어야, 공개 범위를 되돌린 행사가 목록에 나오지 않는다(03 §5.4). 스위치가 둘이면 찾기만 켜는 실수가 생길 수 있다.
    - 꺼진 동안에도 공개 전환은 막는다(2026-12-09 설계 리뷰 지적): 스위치가 꺼진 서버에서 `revision` 없는 수정이 저장된 `PRIVATE` 행사를 `PUBLIC`으로 바꾸면 `400 VALIDATION_ERROR`이고 행사는 바뀌지 않는다. 응답의 `message`는 공통 `VALIDATION_ERROR` 문구이고 따로 두지 않는다(`message`는 계약이 아니다, 00 §8).
      - 이유: 꺼진 동안 옛 탭이 PRIVATE 행사를 PUBLIC으로 되돌리면, 켠 뒤 첫 목록과 지역별 수에 그 행사가 나온다. 켜기 전의 두 탭 확인으로는 이미 되돌아간 행사를 찾을 수 없다. 장애 대응으로 껐다가 다시 켜는 때도 같다.
      - 장치 하나: `EventService.update`가 행을 잠근 뒤 저장된 공개 범위와 본문의 공개 범위를 비교한다. 행 잠금 안이라 동시에 들어온 PRIVATE 전환과 엇갈리지 않는다. 검사 순서는 `409 EVENT_ALREADY_STARTED`·`EVENT_CANCELLED` 다음, `400 EVENT_START_IN_PAST` 앞이다. 등록자만 이 단계에 오므로 행사가 있는지 드러내지 않는다.
      - `revision`을 보낸 수정은 이 검사를 받지 않는다(버전 비교가 옛 탭을 막는다). PUBLIC → PRIVATE은 숨기는 쪽이라 막지 않는다. 등록은 상관없다.
      - 영향: 꺼진 동안 지금 수정 화면(NSU-229 전)으로는 PRIVATE 행사를 PUBLIC으로 바꿀 수 없다. NSU-229 화면은 `revision`을 보내므로 된다. 시연 서버는 NSU-191이 든 배포에서 처음 DB를 만들므로(NSU-151) 그 전에 되돌아간 행사는 없다.
      - 경계: 옛 탭이 행사 조건(장르·지역·예산 등)을 되돌려 PRIVATE 행사를 볼 수 있는 아티스트가 넓어지는 경우는 막지 않는다. 넓어진 범위도 Access Policy가 허용한 아티스트뿐이고(결정 11), 공개 범위 되돌림처럼 모든 사용자에게 보이지 않는다. 켠 뒤에는 `revision` 필수로 막힌다.
    - 켜는 것은 사람 승인이다. 순서와 확인(runbook §2.4 S17):
      1. NSU-191 서버를 꺼진 채 배포한다.
      2. 화면(NSU-229)을 배포한다: 수정 화면의 `revision` 전송과 `409 EVENT_CHANGED` 안내, 행사 찾기 화면.
      3. 배포된 서버에서 확인한다. 수정 화면의 저장이 `200`이고 응답의 `revision`이 커진다. 같은 행사를 두 탭에서 열어 한 탭에서 저장한 뒤 다른 탭에서 저장하면 `409 EVENT_CHANGED` 안내가 나오고 행사가 바뀌지 않는다.
      4. 켜고 서버를 다시 시작한다. 켠 뒤 `GET /api/v1/events`가 `200`이고, `revision`을 뺀 `PUT`이 `400 VALIDATION_ERROR`다.
    - 켜기 전에 연 옛 탭(`revision`을 보내지 않는 화면)의 저장은 켠 뒤 `400`이고 행사는 바뀌지 않는다. 사용자가 새로고침하면 새 화면을 받는다. 3번 확인 뒤에 연 탭은 새 화면이라 해당하지 않는다.
    - 경로를 없애지 않고 스위치를 검사한다. 찾기 컨트롤러를 빼면 `GET /api/v1/events`는 등록 경로의 `405`, `/region-counts`는 상세 경로에 맞아 `400 INVALID_EVENT_ID`가 된다. 재생 스위치(`503 PLAYBACK_UNAVAILABLE`, runbook S15)와 같은 방식이다.
    - 설정은 서버가 시작할 때 읽는다(환경 변수 `EVENT_SEARCH_ENABLED`). 바꾸려면 다시 시작한다.
    - 켠 뒤의 `400`은 00 §1(v1 안에서 기존 클라이언트를 깨지 않는다)의 예외다. v1의 클라이언트는 우리 화면 하나이고, 켜는 조건이 "화면이 `revision`을 보낸다"라 깨지는 것은 켜기 전에 연 옛 탭뿐이다. PR의 Breaking Change에 적는다.
    - 다시 끄면 찾기가 `503`, `revision`은 다시 선택이다. 장애 대응용이고, 끈 동안에는 목록이 없어 되돌린 행사가 목록에 나오지 않는다.
    - 2026-12-09 강석윤 님 PR 리뷰(P1 "이전 수정 화면이 남아 있는 동안 검색 API 공개 보류")에 따라 정했다. 후보와 선택은 아래 "비교: 행사 찾기를 여는 방법"(지휘 세션 결정 C).

### NSU-191이 하는 일과 하지 않는 일

| 한다 | 하지 않는다 |
|---|---|
| 행사 찾기 목록과 지역별 개수(결정 1~9) | 이미 등록된 행사의 장소 종류 채우기([ADR 08](./08_event_venue_type.md) 결정 5) |
| 행사 수정의 버전 비교(결정 10) | 행사 찾기 화면 연결, 수정 화면의 `revision` 전송, 등록·수정 화면의 장소 종류 선택(프런트, 이성범 님) |
| 장소 종류 항목과 찾기 조건([ADR 08](./08_event_venue_type.md)) | SSOT `EVT-042` 개정, 용어집(지휘 세션) |
| 노출 위험 재검토(결정 11), 공개 스위치와 켠 뒤 `revision` 필수(결정 13) | 취소·삭제의 버전 비교, 스위치를 켜는 일(사람 승인, runbook S17) |
| 15 계약, 03 §0·§1·§3.1·§3.3·§3.5·§3.6·§4·§5.3.1·§5.4·§8.3·§9·§11·§12.4 | AI 검색 문구에 장소 종류 잇기 |

## Context

- SSOT `SEARCH-049`는 검색 조건 7개(Region, Date, Genre, Price, Event Type, Venue Type, Public/Private)와 "PRIVATE는 Access Policy를 통과한 Event만 반환한다"를 정한다.
- 행사에는 장소 종류 값이 없었다. `EVT-042`의 "장소"는 자유 글이고 DB도 `events.venue VARCHAR(200)` 한 칸이다(V5). 행사 종류(`EventType`)에 `SMALL_VENUE`·`WEDDING`처럼 장소 성격이 섞인 값이 있다. 사용자가 2026-12-08 장소 종류를 이번에 행사 항목으로 더하기로 정했다([ADR 08](./08_event_venue_type.md)).
- ADR 06은 상세 조회의 판정을 만들고 NSU-191에 네 가지를 남겼다. 목록의 PRIVATE은 같은 판정을 통과한 것만, 판정을 SQL로 옮기면 같은 예시 표로 대조, 행사 수정의 버전 비교(결정 13), 노출 위험 재검토(Consequences)다.
- ADR 04 결정 6은 목록 조회가 행 판정과 어긋나지 않게 하는 일을 남겼다. 그 근거 문장(50행)은 목록이 SQL 조건으로 판정해야 한다고 보았다.
- 행사 찾기 화면(`frontend/src/features/event-search/`)은 체험판이다. 지도에 시·도와 시·군·구별 개수를 보이고, 8개씩 "더 보기"로 넘기고, 총 건수를 보이고, 가까운 날짜 순으로 놓는다. 장소 종류 조건은 아직 없다(화면 요청에 넣는다). 탭은 역할 구분 없이 보인다.
- 03 §5.4는 오래된 화면의 저장이 공개 범위를 PUBLIC으로 되돌리는 위험을 "행사를 찾는 길이 없다"는 이유로 받아들였다. 목록이 이 이유를 없앤다.
- 13 AI 추천 설정 API가 본문의 `revision`과 `409 AI_RECOMMENDATION_STATE_CHANGED`로 오래된 화면의 요청을 막는 방식을 먼저 썼다. 그 API에서 `version`은 동의 문서 버전이라 이름을 `revision`으로 했다.
- 행사 쓰기(수정·취소·삭제)는 모두 등록자가 행을 잠근 뒤 바꾼다(03 §5.4, ADR 06 결정 7).
- DB 연결 대기는 #381이 1초로 줄인다(ADR db_timeouts/01). 문장 실행 상한은 10초다.

## Rationale

### 사용하는 쪽에서 본 모양

```text
GET /api/v1/events?regionCode=11&genres=BALLAD,ACOUSTIC&size=8      (실명 본인확인 아티스트)
  EventSearchController.search          문자열 파라미터 검사 → EventSearchCondition, EventCursor
  EventSearchService.search             @Transactional(readOnly = true, isolation = REPEATABLE_READ)
    now = clock.instant()                                           요청마다 한 번
    regionRepository.existsByProvinceCode("11")                     없으면 400 VALIDATION_ERROR
    canViewPrivateEvents.visibleAmong(viewerId, candidates)        now는 서비스가 한 번 읽어 candidates·page 질의에 쓴다
      identityVerifications.isVerifiedArtist(viewerId)               거짓이면 {} (후보·일정을 읽지 않는다)
      profiles.findByArtistIds({viewerId})                           없으면 {}
      candidates.get()                                               PRIVATE·남의 행사·목록 범위·조건·cursor 뒤
      schedules.findTouchingAny(viewerId, 후보마다의 [시작, 끝])       후보 구간에 걸친 일정만. 후보가 없어도 빈 목록으로 한 번
      후보마다 rejection(input, event, profile, 그 시간대의 일정) == null 이면 id를 담는다
    page(condition, cursor, viewerId, visibleIds, now, size + 1)
      WHERE 목록 범위 AND 조건 AND (start_at, id) > cursor
        AND (visibility = 'PUBLIC' OR event_partner_id = :viewerId OR id = ANY(:visibleIds))
      ORDER BY start_at, id LIMIT size + 1
    페이지에 남의 PRIVATE이 있으면 INFO 한 줄
  → 200 {"items": [행사 ≤ 8개], "nextCursor": "…" 또는 null}

GET /api/v1/events/region-counts?genres=BALLAD                        같은 판정, cursor 없는 후보, 집계 질의
  → 200 {"total": 5, "regions": [{"regionCode": "11680", "count": 3}, …]}

PUT /api/v1/events/{eventId}   {…, "revision": 3}                     (등록자)
  EventService.update
    access.load(UPDATE)                                              행 잠금 → 404·403·409(시작·취소)
    revision != null && !revision.equals(event.getRevision())        → 409 EVENT_CHANGED  (Long끼리 ==·!=로 비교하지 않는다)
    content.requireStartAfter(clock) → event.replace(content, clock) 저장할 때 revision 4
  → 200 {…, "revision": 4}
```

### 타입 스케치

```java
// event.application: 목록용 일괄 판정 포트. 구현은 recommendation.eligibility.application(package-private)
public interface CanViewPrivateEvents {
    /**
     * candidates가 주는 PRIVATE 행사 중 viewerId가 상세 조회로 볼 수 있는 행사의 id.
     * 행사 하나의 결과는 CanViewPrivateEvent.canView와 같다(같은 판정 메서드, 같은 일정 행).
     * VERIFIED_ARTIST가 아니거나 프로필이 없으면 candidates를 부르지 않고 빈 집합이다.
     * 판정 조회(본인확인·프로필·일정)와 candidates의 예외는 그대로 던진다.
     * 행사 한 건의 판정 예외는 그 행사만 거부한다.
     */
    Set<UUID> visibleAmong(UUID viewerId, Supplier<List<Event>> candidates);
}

// event.application
public record EventSearchCondition(
        @Nullable String provinceCode,   // 시·도 2자리. districtCode와 함께 오지 않는다
        @Nullable String districtCode,   // 시·군·구 5자리
        @Nullable LocalDate startDateFrom,
        @Nullable LocalDate startDateTo,
        Set<Genre> genres,               // 비면 거르지 않는다
        Set<EventType> eventTypes,
        Set<VenueType> venueTypes,       // 보내면 null인 행사는 맞지 않는다(ADR 08 결정 9)
        @Nullable Long feeMin,
        @Nullable Visibility visibility) {}

record EventCursor(Instant startAt, UUID id) {      // CommentCursor와 같은 형식, 다른 접두어
    String encode();
    static EventCursor parse(String value);           // 틀리면 BusinessException(VALIDATION_ERROR)
}

public record EventSlice(List<Event> items, @Nullable String nextCursor) {}

public record RegionCounts(long total, List<RegionCount> regions) {
    public record RegionCount(String regionCode, long count) {}
}

public class EventSearchService {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public EventSlice search(UUID viewerId, EventSearchCondition condition, @Nullable EventCursor cursor, int size);

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public RegionCounts countByRegion(UUID viewerId, EventSearchCondition condition);
}

// recommendation.eligibility.application: 상세와 목록이 같은 판정 메서드를 쓴다
class MatchingArtistCanViewPrivateEvent implements CanViewPrivateEvent, CanViewPrivateEvents {
    public boolean canView(Event event, UUID viewerId);   // 지금과 같다. 거부 INFO 로그도 그대로
    public Set<UUID> visibleAmong(UUID viewerId, Supplier<List<Event>> candidates);
    private static @Nullable String rejection(
            EligibilityInput input, Event event, @Nullable ArtistProfile profile, List<ScheduleSlot> slots);
}

// 행사 수정
class Event { @Version private Long revision; }          // 래퍼 타입. 새 행사는 persist가 0으로 시작한다
// EventRequest: revision(JSON 숫자 | null). 숫자 전용 변환으로 문자열을 거절한다. 등록은 형식만 검사하고 값은 쓰지 않는다
// EventResponse: long revision
// EventService.update(UUID eventId, UUID userId, EventContent content, @Nullable Long revision)
```

### 비교: PRIVATE 일괄 판정

| 관점 | J2 한 번 읽고 Java로 판정(채택) | B 판정 전체를 SQL로 | 혼합(싼 조건은 SQL, 일정은 Java) | J1 행사마다 기존 `canView` |
|---|---|---|---|---|
| 정확성 | 상세 조회와 같은 판정 메서드에 같은 입력(같은 일정 행)을 넣는다. 어긋날 곳이 없다 | 같은 규칙을 SQL로 다시 쓴다. 맞닿은 `AVAILABLE` 이어 붙이기는 `range_agg`(합집합)와 `@>`로 쓸 수 있지만, 잘못된 일정(시작 ≥ 끝)·시·도 포함 지역·공연 형태 미입력 규칙을 두 곳에서 맞춰야 한다 | SQL로 옮긴 조건에서 B와 같은 어긋남이 작게 남는다 | 같은 판정 |
| 보안 | 판정이 Java 한 곳이라 fail-closed(예외는 거부)가 그대로다 | SQL과 Java가 어긋나면 볼 수 없는 PRIVATE 행사가 목록에 나온다. 예시 표 대조 테스트는 표에 있는 경우만 막는다 | B와 같은 위험이 작게 | J2와 같다 |
| 성능(응답 시간, DB 연결 점유) | 문장 수가 고정이다(7개 이하). 후보마다 Java 판정을 한다(메모리 안 계산) | 문장 2~3개. 후보를 DB가 거른다. 가장 빠르다 | 문장 수는 J2와 같고 후보가 준다 | 후보마다 문장 3개. 후보 100건이면 300문장 동안 연결을 쥔다 |
| 메모리 | 후보 PRIVATE 행사를 모두 엔티티로 올린다(1,000건이면 수 MB) | 페이지만 올린다 | J2보다 적다 | J2와 같다 |
| 확장성 | 후보가 수천 건을 넘으면 느려진다. 1,000건에서 WARN이 알리고 그때 B로 옮긴다 | 행사가 늘어도 인덱스로 버틴다 | J2와 B 사이 | 가장 나쁘다 |
| 운영 부담 | 판정 규칙이 바뀌면 한 곳만 고친다 | 규칙이 바뀔 때마다 SQL과 Java를 함께 고치고 대조 테스트를 늘린다 | B와 비슷하다 | J2와 같다 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 | 후보가 많으면 느리다 |
| 구현량 | 포트 1개, 구현 메서드 1개, 질의 2개 | SQL 판정식과 대조 테스트 | 둘 다 | 가장 적다 |

권장안이 이기는 관점: 정확성과 보안이다. 같은 판정 메서드라 목록과 상세가 어긋나 PRIVATE 행사가 새는 길이 없다. B가 이기는 성능·확장성은 지금 규모(PRIVATE 행사 수십 건)에서 차이가 없고, WARN이 옮길 시점을 알린다.

### 비교: 판정 조회가 실패했을 때

| 관점 | F1 목록 전체 `500`(채택) | F2 PRIVATE만 빼고 `200` |
|---|---|---|
| 정확성 | 결과를 주지 않으므로 틀린 결과도 없다 | 볼 수 있는 PRIVATE 행사가 말없이 빠진 목록을 정상 결과로 준다 |
| 보안 | 결정 6의 순서가 숨은 데이터와 관계없어 `500`이 존재를 알리지 않는다 | 드러나는 것이 없다 |
| 성능 | 차이 없음 | 실패한 조회 뒤 페이지를 읽으려면 savepoint가 필요하다. PostgreSQL은 오류가 난 트랜잭션의 다음 문장을 거절한다 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 장애가 `500`과 ERROR 로그로 바로 보인다 | 장애가 `200`에 숨는다. Spring 트랜잭션 관리자는 기본 설정에서 중첩 트랜잭션(savepoint)을 허용하지 않아 설정을 바꿔야 한다(Context7 확인) |
| 사용자 경험 | 장애 동안 목록이 열리지 않는다. 다시 시도한다 | 장애 동안 PUBLIC 목록은 보인다 |
| 구현량 | 없음 | savepoint와 설정 |

권장안이 이기는 관점: 정확성과 운영 부담이다. F2가 이기는 사용자 경험은 판정 조회만 실패하는 드문 장애에서만 차이가 난다.

### 비교: 페이지 방식

| 관점 | cursor(채택) | offset(00 §5, 내 행사 목록과 같음) |
|---|---|---|
| 정확성 | 위치(시작, `id`)부터 이어 읽어, 넘기는 사이 앞쪽 행사가 빠지거나 생겨도 겹치거나 빠지지 않는다 | 목록 범위가 "시작 > 지금"이라 시간이 흐르기만 해도 앞쪽 행사가 빠진다. 다음 페이지가 밀려 행사를 건너뛴다 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | 페이지마다 인덱스에서 이어 읽는다. 전체 수를 세지 않는다 | 페이지마다 전체 수(`count`)와 건너뛸 행을 읽는다 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 깊은 페이지도 같은 비용 | 깊을수록 느리다 |
| 운영 부담 | cursor 형식 하나(댓글과 같은 방식) | 없음 |
| 사용자 경험 | 화면의 "더 보기"와 맞는다. 총 건수는 결정 5가 준다 | 총 건수를 목록과 함께 받는다 |
| 구현량 | cursor 클래스 1개 | `PageResponse` 재사용 |

권장안이 이기는 관점: 정확성이다. 시간이 흐르면 목록 앞쪽이 빠지는 목록이라 offset은 넘길 때마다 행사를 건너뛸 수 있다.

### 비교: 지도와 총 건수

| 관점 | C1 별도 엔드포인트(채택) | C2 목록 응답에 넣기 | C3 주지 않음(화면이 센다) |
|---|---|---|---|
| 정확성 | 목록과 같은 식이다. 두 요청 사이에 바뀐 행사만큼 다를 수 있다 | 같은 스냅숏이라 같다 | 화면이 모든 페이지를 받아야 맞다 |
| 보안 | 목록과 같은 공개 범위 식이라 숨은 PRIVATE이 수로 드러나지 않는다 | 같다 | 같다 |
| 성능 | 조건이 바뀔 때 한 번 부른다. 집계 1문장과 판정 | "더 보기"마다 집계를 다시 한다 | 행사가 많으면 모든 페이지를 부른다 |
| 메모리 | 응답이 시·군·구 수(230) 이하 | 같다 | 화면이 모든 행사를 든다 |
| 확장성 | 행사 수와 관계없이 응답 크기가 일정하다 | 같다 | 나쁘다 |
| 운영 부담 | 엔드포인트 1개 | cursor 목록 응답(00 §5.1)에 없는 필드가 생긴다 | 없음 |
| 사용자 경험 | 첫 화면에 지도와 총 건수를 보인다 | 같다 | 늦다 |
| 구현량 | 컨트롤러 메서드 1개와 집계 질의 | 집계 질의 | 없음 |

권장안이 이기는 관점: 성능과 운영 부담이다. "더 보기"마다 집계하지 않고, 00 §5.1의 응답 모양을 지킨다.

### 비교: 버전을 보내는 곳

| 관점 | 본문 `revision`(채택) | `If-Match`·`ETag`, `412` |
|---|---|---|
| 정확성 | 같다 | 같다 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 13 API와 같은 방식이라 다음 API도 따라 쓴다 | HTTP 표준이라 범용 클라이언트·캐시와 맞는다 |
| 운영 부담 | 오류 `code` 1개 | `ETag` 응답 헤더, CORS 노출 헤더 설정, `412` 오류 형식 |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | 화면은 받은 필드를 본문에 넣는다 | 화면이 헤더를 읽고 보낸다. 목록 원소에는 `ETag`를 줄 수 없어 상세를 다시 읽어야 한다 |

권장안이 이기는 관점: 운영 부담과 구현량, 그리고 13 API와 같은 방식이라는 일관성이다.

### 비교: `revision`을 필수로 할지

| 관점 | 선택(채택) | 필수 |
|---|---|---|
| 정확성 | 보내지 않는 클라이언트는 지금처럼 나중 저장이 이긴다 | 모든 수정을 비교한다 |
| 보안 | 화면이 보낼 때까지 공개 범위 되돌림 위험이 남는다 | 막힌다 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 화면이 보낸 뒤 필수로 바꿀 수 있다(후속) | 차이 없음 |
| 운영 부담 | 화면 요청 1건 | 서버와 화면을 같이 배포해야 한다 |
| 사용자 경험 | 지금 수정 화면이 그대로 동작한다 | 화면이 바뀌기 전에는 모든 수정이 `400`이다 |
| 구현량 | 같다 | 같다 |

문서가 정했다. 00 §1은 v1 안에서 기존 클라이언트를 깨지 않는다. 03 §5.4는 "버전 비교를 선택 필드로 더해 호환을 유지한다"고 적었다. 지금 수정 화면이 `PUT`을 부른다(NSU-125).

2026-12-09 결정 13이 이 표의 "필수" 열을 스위치 뒤로 옮겼다. 스위치가 꺼진 동안은 선택이고, 화면이 `revision`을 보내는 것을 확인하고 켠 뒤에는 필수다. 아래 "비교: 행사 찾기를 여는 방법".

### 비교: 행사 찾기를 여는 방법

배경: 지금 수정 화면은 `revision`을 보내지 않는다. NSU-191 서버를 배포하면 화면 연결과 관계없이 찾기 API가 열려, 옛 화면이 PUBLIC으로 되돌린 행사가 목록에 나올 수 있다(2026-12-09 강석윤 님 PR 리뷰 P1).

| 관점 | A 배포 순서만 문서로 | B `revision` 바로 필수 + 화면 먼저 | C 공개 스위치(채택) |
|---|---|---|---|
| 정확성 | 순서를 어기면 되돌림이 그대로 생긴다 | 옛 탭의 저장을 서버가 막는다 | 옛 탭의 저장을 서버가 막는다. 켜기 전에는 찾기가 닫혀 있다 |
| 보안(노출) | 배포와 화면 사이, 옛 탭이 되돌린 PRIVATE 행사가 목록에 나올 수 있다 | 막힌다 | 막힌다 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음(설정을 시작할 때 한 번 읽는다) |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 화면이 늘 때마다 순서를 다시 맞춘다 | 다른 클라이언트도 `revision`을 보내야 한다 | 켠 뒤에는 B와 같다. 스위치는 나중에 지울 수 있다 |
| 운영 부담 | 사람이 순서를 지키고, 지켰는지 확인할 수단이 없다 | NSU-191 머지가 화면 PR 머지를 기다리고 그동안 충돌이 쌓인다 | 머지 순서가 자유롭다. 켜기 한 번(runbook S17) |
| 사용자 경험 | 되돌림을 모르는 채 생길 수 있다 | 서버를 배포하는 순간 열려 있던 모든 탭의 저장이 `400`이다 | 켜는 순간 옛 탭만 `400`이고 새로고침하면 된다. 켜기 전에는 지금과 같다 |
| 구현량 | 문서만 | 검증 1개, 계약 개정 | 스위치, 검증 1개, 계약 개정, 꺼짐·켜짐 테스트 |

C가 이기는 관점: 피해 방지(찾기를 여는 것과 옛 탭 차단이 한 스위치라 순서를 어겨도 되돌린 행사가 목록에 나오지 않는다), 운영 부담(머지가 화면 일정에 묶이지 않고, runbook S14·S15와 같은 "꺼서 배포하고 확인 뒤 켬" 방식), 사용자 경험(B보다 영향 받는 탭이 적다).

### 설계 세션이 근거 문서와 권장안으로 정한 것

| 정한 것 | 근거 |
|---|---|
| 경로 `GET /api/v1/events`, 개수는 `/region-counts` | 00 §2(컬렉션은 복수형 명사, 경로에 동사 금지) |
| 역할 구분 없음, 비로그인 `401` | 03 §4, `EVT-043`("서비스의 ARTIST와 EVENT_PARTNER"), 화면 탭 |
| 상세 조회와 같은 판정, 양방향 같음 | `SEARCH-049`, `EVT-044` v1.27, ADR 06, 이슈의 꼭 지킬 것 1 |
| 목록 원소는 03 §3.5 행사 | 03 §3.5("응답 모양은 보는 사람과 관계없이 같다"), 이슈의 꼭 지킬 것 3 |
| 목록 범위(`OPEN`, 시작 전) | 사용자 경험. 지원할 행사를 찾는 목록이다. 상세 조회는 그대로 |
| 장르는 하나라도 겹침, 예산은 `budgetMax ≥ feeMin` | ADR 06 결정 1의 장르·예산 식 |
| 정렬(가까운 날짜 순) | 화면 체험판의 정렬 |
| cursor 규칙 | 00 §5.1 |
| 버전 비교를 이 이슈에 넣음 | ADR 06 결정 13, 지휘 세션 확인(2026-12-08) |
| 본문 필드와 `409`, 이름 `revision` | 13 API의 같은 방식 |
| 선택 필드 | 00 §1, 03 §5.4 |
| 장소 종류를 이번에 넣음(B) | 사용자 결정(2026-12-08). 행사 항목은 [ADR 08](./08_event_venue_type.md) |
| 계약을 새 문서 15에 | 03이 900행을 넘고 절 번호를 바꾸면 링크가 깨진다. 14는 열린 PR(NSU-52)이 쓴다 |

## Consequences

- 새 API가 둘 생긴다. 행사 응답에 `revision`과 `venueType`([ADR 08](./08_event_venue_type.md))이 늘고, 수정에 `409 EVENT_CHANGED`가 는다. 스위치가 꺼진 동안 `revision`을 보내지 않는 클라이언트는 PRIVATE → PUBLIC 수정만 `400`이고 나머지 동작은 같다. 이 `400`과 스위치를 켠 뒤 `revision` 없는 수정이 모두 `400`인 것이 breaking change다(결정 13, 03 §12.4).
- 03 §5.4의 공개 범위 되돌림 위험은 스위치가 닫는다. 꺼진 동안은 목록이 없고 `revision` 없는 공개 전환이 거절된다. 켠 뒤에는 `revision`을 보내지 않는 저장이 모두 거절된다(결정 13). 화면 요청은 NSU-229다.
- `revision`은 다른 화면의 동시 수정만 막는다. 새 필드를 모르는 오래된 화면의 저장(03 §5.4의 NSU-121 예)은 막지 못한다. 화면과 서버를 함께 배포하는 규칙은 그대로다.
- `Event`에 `@Version`이 붙는다. 행 잠금 없이 행사를 바꾸는 길이 생기면, 동시에 바뀐 행사를 저장할 때 Hibernate가 `OptimisticLockException`(`500`)을 던진다. 새 쓰기 경로는 행 잠금을 거치거나 이 예외를 `409 EVENT_CHANGED`로 바꿔야 한다.
- 시계를 고정한 테스트에서 같은 내용으로 수정하면 행이 바뀌지 않아 `revision`이 그대로일 수 있다. 버전 테스트는 내용을 바꾸거나 시계를 움직인다.
- ADR 04 결정 6과 근거(50행)는 목록이 SQL 조건으로 행 판정과 맞춰야 한다고 보았다. 이 ADR은 PRIVATE 판정을 SQL로 옮기지 않고 같은 Java 판정을 한 번에 부른다(결정 6). SQL은 범위·검색 조건·공개 범위 식만 맡는다. ADR 04는 열린 PR이 고치는 파일이라 고치지 않고 여기 적는다.
- ADR 06 Consequences의 "판정을 SQL로 옮기면 같은 예시 표로 테스트"는 옮기지 않았으므로 해당하지 않는다. 대신 일괄 판정과 행 판정이 같은 예시 표에서 같은 결과인지 테스트한다(아래).
- 후보 PRIVATE 행사를 요청마다 모두 읽는다. 지금 규모에서는 문제가 없고, 1,000건을 넘으면 WARN이 알린다.
  - 구현 뒤 감사(2026-12-08 review-pass)에서 두 한계를 확인하고 그대로 두었다. 판정은 상세 조회와 같은 Java 메서드로 두는 것(결정 6)을 우선했다.
    - 후보 수 상한과 검색 요청 한도가 없다(보안 리뷰 낮음). 요청 한도는 "뺀 것"에 있다. 후보를 SQL로 좁히면 결정 6이 바뀐다.
    - 일정 판정 비용이 읽은 일정 수 × 후보 수다(backend-verify LOW). 일정 3,000건·후보 5,000건에서 목록 한 요청이 0.85~1.4초였다. 지금 규모(PRIVATE 수십 건)에서는 차이가 없다.
  - 다시 볼 때: WARN(후보 1,000건)이 보이거나, 목록 응답 시간이 1초를 넘는 요청이 보이면 판정을 SQL로 옮기는 후속 이슈를 연다(`shortcut:` 주석, 후속 이슈 표).
- 목록 한 요청이 DB 연결을 쥐는 동안 문장 7개 이하와 후보 판정(메모리 안 계산)을 한다. 연결 대기 1초(#381), 문장 상한 10초 안에서 끝난다.
- 노출 위험(결정 11)을 지휘 세션에 특이사항으로 알린다.
- 이 기능을 "행사 찾기"로 부른다. 추천 입력의 "검색 문구"(03 §8.2)와 다르다. 용어집 반영은 지휘 세션에 제안한다.
- 공유 파일 변경(결정 12)은 머지 직전 한 커밋이다. `ErrorCode.java`는 강석윤 님 파일이라 PR 특이사항에 적는다.

### 테스트

동작마다 테스트 하나를 먼저 쓴다(`tdd`). 계약 쪽 경우는 15 §11과 03 §11에 있다.

| 대상 | 경우 |
|---|---|
| 판정 대조(통합) | 03 §4 예시 표의 경우마다 일괄 판정(`visibleAmong`) 결과가 행 판정(`canView`)과 같다. 표의 행사를 한 요청의 후보로 함께 넣어도 같다(일정 구간 거르기). 시작이 같은 일정, 맞닿은 일정, 잘못된 일정(시작 ≥ 끝)이 섞여도 같다 |
| 일정 읽기 범위(통합) | 몇 년 떨어진 두 후보 사이에 일정이 많아도, 일정 SQL이 돌려준 행은 두 후보의 시간대에 걸친 일정뿐이다. 후보가 없어도 일정 SQL은 한 번 돈다. 후보 0건과 22,000건이 같은 SQL 한 문장이고 바인드 수가 같다 |
| 목록 = 상세(통합) | 등록자, 본인확인 전 ARTIST, 조건에 맞는 ARTIST, 조건에 맞지 않는 ARTIST, EVENT_PARTNER마다, 목록에 나온 행사는 상세 `200`이고, 목록 범위 안에서 조건에 맞는데 빠진 행사는 상세 `404`다 |
| 한 스냅숏 | 후보를 읽은 뒤 다른 트랜잭션이 본인확인과 행사 삭제를 커밋해도 그 요청의 결과는 첫 문장 시점과 같다 |
| 판정 실패 | 판정 조회(본인확인·프로필·후보·일정)가 예외면 `500`이다. 같은 장애에서 PRIVATE 행사가 있을 때와 없을 때 상태와 본문이 같다. 후보 한 건의 판정이 예외면 그 행사만 빠지고 ERROR 로그가 남는다 |
| 문장 수 | 후보 0·1·50건, 페이지 크기 1·20에서 SQL 문장 수가 같다(`CommentThreadListQueryCountIntegrationTest` 방식) |
| 로그 | 남의 PRIVATE이 실린 페이지만 허용 INFO 한 줄이고, `eventIds`가 그 페이지의 것뿐이다. 자기 PRIVATE과 PUBLIC만 있는 페이지, 지역별 개수는 남기지 않는다. 후보별 거부 로그가 없다. 후보가 1,000건을 넘으면 WARN |
| 버전(통합) | 03 §11의 "버전" 행. 같은 `revision`의 수정 두 개를 동시에 보내면 하나는 `200`, 다른 하나는 `409 EVENT_CHANGED`다(`EventRowLockIntegrationTest` 방식). 저장된 `revision`이 128일 때 요청 128은 `200`, 127은 `409`다(`Long` 값 비교, 캐시 범위 밖 값). 오래된 본문에 `"revision": ""`을 넣은 수정은 `ProblemDetail` 400이고 저장값이 그대로다 |
| 장소 종류 조건(통합) | 15 §11의 "장소 종류" 행. `venueTypes`를 보내면 값이 없는 행사가 목록과 지역별 개수에서 함께 빠지고, 보내지 않으면 나온다 |
| 마이그레이션 | 기존 행의 `revision`은 0이고 부분 인덱스가 있다. 새로 등록한 행사의 응답 `revision`은 0이다. 장소 종류 열은 [ADR 08](./08_event_venue_type.md) 결정 11 |
| 문서 | `OpenApiDocsIntegrationTest`의 연산 수 +2(머지할 때 main 기준), 파라미터 이름과 enum 허용 값, `nextCursor`의 `null` 타입, 요청·응답의 `revision`·`venueType`. `EventFieldCoverageTest`·`EventApiDocsFieldNamesIntegrationTest`는 `revision`을 서버가 정하는 필드로 다룬다 |

## Reused

- 판정: `ArtistConditions.firstFailure`, `EligibilityInput.of`, `IdentityVerifications.isVerifiedArtist`, `ArtistProfileReader`(그대로), `ArtistScheduleReader`(후보 구간 목록으로 읽는 메서드 하나를 더한다. `ArtistSchedules`·`ArtistScheduleTable.findOverlapping`의 조건을 쓴 한 SQL. 후보의 시작·끝을 배열 두 개로 바인딩하고 `EXISTS (SELECT 1 FROM unnest(:starts, :ends) AS w(s, e) WHERE start_at <= w.e AND end_at >= w.s)`로 거른다. 바인드 수가 후보 수와 관계없다), `MatchingArtistCanViewPrivateEvent`의 장르 식(한 메서드로 함께 쓴다)
- 응답: `EventResponse`(`revision`만 더함). 오류: `BusinessException`, `ErrorCode.VALIDATION_ERROR`·`INTERNAL_SERVER_ERROR`
- 파라미터 검사: `MyEventController`의 문자열 받기와 정수 검사 방식
- cursor: `CommentCursor`의 형식과 검사 방식. 클래스는 복사한다. 댓글 패키지의 package-private 클래스이고, 00 §5.1대로 다른 목록의 cursor를 받지 않아야 한다
- 응답 모양: `CommentSlice`·`CommentSliceResponse`(`nextCursor`의 `null` 스키마 표시)
- 지역: `RegionRepository`(메서드 1개 추가), `regions.province_code`
- 버전: JPA `@Version`, 행 잠금 `EventAccess`(그대로). 방식은 13 API의 `revision`
- 질의: JdbcClient 표 클래스, 또는 Spring Data JPA `Specification`과 `scroll`(`limit + 1`, keyset 조건). 구현 세션이 고른다. 어느 쪽이든 cursor 문자열은 `EventCursor`가 만든다
- 테스트: 03 §4 예시 표, `CommentThreadListQueryCountIntegrationTest`의 문장 수 세기, `EventRowLockIntegrationTest`의 잠금·동시 요청 방식

## 뺀 것

| 뺀 것 | 이유 |
|---|---|
| 지역 여러 개 | 화면이 지도에서 지역 하나를 고른다. 나중에 반복 파라미터로 넓혀도 하위 호환이다 |
| 출연료 상한, 예산 범위 겹침 | 판정식이 출연료 최소 ≤ 예산 최대다. 범위 겹침은 ADR 06이 버렸다 |
| 글자 검색(행사명·설명·장소) | `SEARCH-049` 조건에 없다. 부분 일치는 인덱스를 쓰지 못한다 |
| 정렬 선택(`sort`) | 화면은 가까운 날짜 순 하나다. 나중에 선택 파라미터로 더해도 하위 호환이다 |
| offset 페이지와 목록의 총 건수 | 결정 4·5 |
| 목록 응답에 개수 넣기 | 결정 5 |
| 취소·시작·지난 행사 | 지원할 행사를 찾는 목록이다. 상세 조회로는 여전히 본다 |
| `If-Match`·`ETag` | 결정 10의 비교 |
| `revision` 필수 | 지금 화면을 깨는 변경이다(00 §1). 후속 |
| 취소·삭제의 버전 비교 | 한 방향 변경이라 덮어쓸 내용이 없다 |
| 수정의 멱등 키 | 응답을 받지 못한 수정은 다시 불러와 확인한다(결정 10). 등록자 한 사람의 수정이다 |
| 이전 서버의 쓰기도 `revision`을 올리는 DB 트리거 | Hibernate `@Version`과 같은 열을 두 곳에서 올리면 엔티티의 값과 DB 값이 어긋난다. 겹쳐 띄우는 배포가 없어 필요 없다(결정 10의 배포 경계) |
| 판정 결과 캐시 | ADR 06 결정 3(요청마다 지금 데이터) |
| 검색 요청 한도 | 읽기 요청이고, 보이는 범위는 판정이 정한다. 노출 위험은 결정 11 |
| 새 지표 | ADR 06 결정 8과 같다. 지표 내보내기 설정이 없다 |
| 응답에 지역 이름 | 화면이 지역 목록(03 §7)으로 바꾼다 |
| `SecurityConfig` 변경 | 지금 설정이 비로그인을 `401`로 막는다 |
| 설계 후보 경쟁(architect) | Linear priority가 없다(라우터 2.2) |
| 외부 공개 API 조사(`public-api-scout`) | 검색 데이터가 모두 우리 DB에 있다 |

## Rejected Alternatives

- **판정 전체를 SQL로(B), 혼합, 행사마다 `canView`(J1)**: 위 "비교: PRIVATE 일괄 판정".
- **페이지가 찰 때까지 판정하며 읽기**: 문장 수가 숨은 PRIVATE 행사 수를 따라 달라진다. 응답 시간과 실패 신호가 숨은 데이터를 따라간다.
- **일정 구간을 후보에서 정하고 후보가 없으면 일정을 읽지 않기**: 일정 조회만 실패하는 동안 `500`과 `200`이 조건에 맞는 PRIVATE 행사가 있는지 알려 준다(결정 6·7).
- **판정 조회 실패 때 PRIVATE만 빼고 `200`(F2)**: 위 "비교: 판정 조회가 실패했을 때".
- **offset 페이지**: 위 "비교: 페이지 방식".
- **지역별 개수를 목록 응답에 넣기, 주지 않기**: 위 "비교: 지도와 총 건수".
- **`If-Match`·`ETag`·`412`**: 위 "비교: 버전을 보내는 곳".
- **처음부터 `revision` 필수**: 위 "비교: `revision`을 필수로 할지". 스위치를 켠 뒤에만 필수로 바꿨다(결정 13).
- **배포 순서만 문서로(A), 스위치 없이 바로 필수(B)**: 위 "비교: 행사 찾기를 여는 방법".
- **필드 이름 `version`**: 13 API가 같은 뜻으로 `revision`을 쓴다. 같은 개념에 같은 이름을 쓴다.
- **`/api/v1/events/search`**: 00 §2가 경로의 동사를 막는다.
- **03에 새 절로 넣기**: 03이 900행을 넘고, 절 번호를 바꾸면 기존 링크가 깨진다.
- **`EventAccess`에 목록 연산 더하기**: 행 단위 접근 판정이라 목록과 맞지 않고, 열린 PR #370과 겹친다.
- **`CanViewPrivateEvent`에 일괄 메서드 더하기**: 테스트의 람다 구현이 깨진다.

## 후속 이슈

| 일 | 어디서 | 상태 |
|---|---|---|
| SSOT `EVT-042`에 장소 종류 선택 항목 | 지휘 세션(Linear) | 설계 리뷰 뒤 문장 초안을 보낸다([ADR 08](./08_event_venue_type.md)). `SEARCH-049`는 그대로 |
| 행사 찾기 화면 연결(목록·지역별 개수, 장소 종류 조건), 수정 화면의 `revision` 전송과 `409 EVENT_CHANGED` 안내, 등록·수정 화면의 장소 종류 선택 | 프런트(이성범 님). 지휘 세션이 `#dev`에 요청 | NSU-229 |
| 공개 스위치 켜기(결정 13의 순서와 확인) | 화면(NSU-229) 배포·확인 뒤, 사람 승인(runbook S17) | NSU-229 뒤 |
| 스위치와 `revision` 선택 경로 지우기 | 켠 뒤 다시 끌 일이 없다고 정할 때 | 이슈 없음 |
| 판정을 SQL로 옮기기(예시 표 대조 테스트와 함께) | 후보 WARN이 나오면 | 이슈 없음. `shortcut:` 주석 |
| 노출 남용 대응(프로필 변경 한도 등) | 허용 로그에서 남용이 보이면 | 이슈 없음 |
| 용어집 "행사 찾기" | 지휘 세션(Linear) | 설계 리뷰 뒤 |

## 설계 과정 기록

- 2026-12-08 접수: 위험도 HIGH(새 API 계약, 인가 판정, 마이그레이션), feature. Linear priority가 없어 architect를 돌리지 않았다(라우터 2.2).
- 사용자에게 올린 질문: 장소 종류(A 빼고 후속, B 행사 항목 추가, C 장소 글자 검색. 권장 A). 지휘 세션이 사용자 결정 목록에 올리고 A 기준으로 진행하라고 답했다. 같은 날 사용자가 B(이번 PR에서 행사 항목으로 더하기)를 골랐다. 값은 실내/야외/기타였다가 여섯 개로 고쳤다. 결정 2와 15 §3을 고치고, 행사 항목은 [ADR 08](./08_event_venue_type.md)에 적었다.
- 버전 비교는 ADR 06 결정 13대로 이 이슈에 넣었다(지휘 세션 확인). 나누지 않았다.
- 외부 공개 API 조사(`public-api-scout`)는 하지 않았다. 검색 데이터가 모두 우리 DB에 있다.
- Context7로 확인한 것: Hibernate(`/hibernate/hibernate-orm`)의 6.6부터 바뀐 버전 엔티티 `merge`, `persist`의 버전 시작값, `PESSIMISTIC_WRITE`와 버전. Spring Framework의 요청 파라미터 쉼표 나누기와 중첩 트랜잭션 기본값. PostgreSQL(`/websites/postgresql`)의 `range_agg`·`@>`(SQL 판정안 검토), 상수 기본값 열 추가, `CREATE INDEX` 잠금. Spring Data JPA(`/spring-projects/spring-data-jpa`)의 `scroll`(`limit + 1`, keyset 조건).
- Postgres MCP(`postgres_readonly`)는 로컬 DB가 꺼져 있어 쓰지 못했다(UNAVAILABLE). 표의 행 수와 기존 인덱스는 구현 세션이 마이그레이션 검사 때 확인한다.
- 2026-12-09 강석윤 님 PR 리뷰(CHANGES_REQUESTED): P1 공개 조건은 지휘 세션이 C(공개 스위치)로 정해 결정 13을 더하고 결정 10을 고쳤다. P2 마이그레이션 잠금 시간은 결정 9에 배포 직전 확인을 더했다.

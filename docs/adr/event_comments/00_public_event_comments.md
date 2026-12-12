# ADR: PUBLIC 행사 댓글

- 상태: **Proposed** (PR 리뷰에서 확정)
- 결정일: **2026-11-22** (NSU-128 설계 세션, 김동엽). 설계 후보는 pstack architect로 두 개를 만들어 교차 심판으로 골랐다(아래 "Synthesis decision")
- 관련: [10 행사 댓글 API](../../api/10_event_comments.md), [00 공통 규칙 §3·§5·§8·§9](../../api/00_conventions.md), [03 행사 API §3.5·§4·§5.3](../../api/03_events.md), [05 EVENT_PARTNER 프로필 API §0·§2](../../api/05_event_partner_profile.md), [09 아티스트 프로필 API §4·§5](../../api/09_artist_profile.md), [06 외부 계정 API §11.3](../../api/06_external_accounts.md), [ADR artist_profile/00 결정 13](../artist_profile/00_artist_profile_api.md), [ADR event_management/02 행사 소프트 삭제](../event_management/02_event_soft_delete.md), [ADR event_management/04 행사 내용 불변식과 접근](../event_management/04_event_content_invariants_and_access.md), [ADR event_partner_profile/00](../event_partner_profile/00_event_partner_profile_api.md), [ADR identity_verification/00](../identity_verification/00_mvp_sandbox_identity_verification.md), [ADR logging/00](../logging/00_structured_logs_and_request_id.md)
- 선행 PR: 08 실명 본인확인 계약(PR #245, NSU-105), 09 계약과 ADR artist_profile/00(PR #254, NSU-119), 계정별 요청 한도(PR #274, NSU-100)는 2026-12-01까지 main에 머지됐다. 이 브랜치는 그 뒤 main을 받는다

---

## Decision

PUBLIC 행사에 댓글과 1단계 답글을 둔다. 새 모듈 `comment`가 새 테이블 `event_comments`를 혼자 쓴다.

1. **범위**: 작성, 목록, 수정, 삭제, 1단계 답글. 신고·관리자 삭제·사용자 차단(`CMT-046`·`CMT-047`)은 관리 기능과 함께 후속 이슈로 낸다. 그 이슈는 운영 공개 전에 끝낸다(2026-11-22 지휘 세션 결정).
2. **저장**: 최상위 댓글과 답글을 한 테이블에 둔다. "답글은 1단계"와 "부모는 같은 행사"를 복합 FK 하나로 DB가 강제한다. 삭제는 행을 남기고 `deleted_at`을 채우며 본문과 `edited_at`을 바로 비운다(본문을 바로 비우는 것은 2026-11-22 지휘 세션 결정).
3. **목록**: 스레드 목록(최상위 댓글, 최신순)과 답글 목록(한 스레드, 오래된순) 두 개다. 둘 다 keyset cursor이고 응답은 `{items, nextCursor}`다. 전체 수는 주지 않는다. 지운 최상위 댓글은 지우지 않은 답글이 있을 때만 자리로 남는다.
4. **쓰기 자격**: 쓰기·답글·수정마다 DB로 확인한다. 계정이 `ACTIVE`이고, ARTIST면 `VERIFIED_ARTIST`이고, 자기 프로필이 있어야 한다. 실패하면 `403 ACCESS_DENIED`·`403 IDENTITY_VERIFICATION_REQUIRED`·`403 PROFILE_REQUIRED`다. 계정 상태 확인은 저장과 같은 트랜잭션에서 `users` 행을 `FOR SHARE`로 잠그며 한다(ADR artist_profile/00 결정 13과 같다). 쓰기·답글·수정·삭제 트랜잭션은 잠금 하나를 3초까지만 기다리고, 넘으면 `503 COMMENT_BUSY`다. 읽기는 로그인한 모두가 하며 호출자의 계정 상태를 보지 않는다.
5. **행사 판정**: `EventAccess.load(eventId, userId, COMMENT)`로 읽는다. PUBLIC 행사만 통과하고, 아니면 등록자도 `404`다. PRIVATE 열람 판정(ADR event_management/06)은 부르지 않는다. 취소·시작한 행사도 PUBLIC이면 허용한다. PRIVATE 전환·삭제 뒤의 댓글은 지우지 않고 숨긴다. 두 목록은 읽기 전용 `REPEATABLE READ` 트랜잭션 하나에서 행사 판정부터 작성자 이름까지 같은 시점을 읽는다.
6. **작성자 표시**: 이름을 댓글에 복사하지 않고, 읽을 때 프로필 주인에게 배치로 묻는다. ARTIST는 활동명, EVENT_PARTNER는 소속이 있으면 소속, 없으면 담당자 이름이다(2026-11-22 지휘 세션 결정). 프로필이 없어졌거나 탈퇴한 작성자는 `name: null`이다. 행사 등록자의 댓글에는 `author.isEventOwner: true`를 붙인다.
7. **답글**: 대상이 답글이거나 지운 댓글이면 `409 COMMENT_NOT_REPLYABLE`이다. 다른 곳에 다시 붙이지 않는다.
8. **수정·삭제**: 수정은 이력 없이 `editedAt`만 남긴다. 삭제는 작성자가 행사·계정 상태와 관계없이 댓글 id만 있으면 언제든 하고, 다시 해도 `204`다. 작성자가 아닌 사람에게는 숨은 댓글이 있는지 드러내지 않는다.
9. **요청 제한**: 쓰기·답글·수정·삭제 핸들러에 계정별 요청 한도 `COMMENT`를 단다(`@UserRequestLimit(RequestBudget.COMMENT)`, ADR user_request_limit/00). 숫자(연달아 10건, 그 뒤 1분마다 1건)와 Redis 장애 동작(서버 메모리로 셈)은 그 ADR이 정했다. 넘으면 `429 TOO_MANY_REQUESTS`다. 두 목록은 한도를 쓰지 않는다.
10. **모듈 경계**: 공개 Java 타입은 `EventComments`, `CommentView`, `CommentSlice` 셋이다. 다른 모듈은 고치지 않고 읽기 입구만 쓴다. EVENT_PARTNER 프로필에는 배치 읽기 입구 `EventPartnerProfiles`를, `identity`에는 역할과 관계없는 계정 잠금 확인 `AccountWriteAccess`를 새 파일로 더한다.

## Context

- SSOT `EVT-043`은 PUBLIC 행사에 "댓글 사용 가능"이라고만 적는다. `CMT-045`는 작성자를 Verified Artist와 EVENT_PARTNER로 두고 익명 댓글을 지원하지 않는다. `CMT-046`은 작성·수정·삭제·답글·신고·관리자 삭제·사용자 차단을 들고, MVP는 1단계 Reply를 권장한다. `CMT-047`은 신고 사유(사칭, 개인정보 노출 등)를 든다.
- 작성 자격의 재료가 모두 다른 모듈에 있다.
  - 행사의 존재·삭제·공개 여부는 `event` 모듈이 가진다. 이 작업은 `event` 모듈을 고치지 않는다.
  - `VERIFIED_ARTIST`는 토큰의 역할이 아니다. 실명 본인확인 기록(#245, NSU-105)을 DB로 읽어야 안다.
  - 계정 상태도 토큰에 없다. Access Token은 30분이라 정지된 계정의 토큰이 그동안 살아 있다.
  - 아티스트 프로필 쓰기(NSU-119)는 계정 상태를 확인하며 `users` 행을 `FOR SHARE`로 잠가, 탈퇴와 저장이 겹쳐도 탈퇴한 사용자의 행이 남지 않게 했다(ADR artist_profile/00 결정 13, 09 §5). EVENT_PARTNER 프로필 쓰기(05 §4)는 계정 상태를 보지 않는다.
- 작성자 이름도 두 모듈에 있다. `users`에는 이름 칸이 없다. ARTIST의 활동명은 `artist_profiles`(NSU-119, #254)에, EVENT_PARTNER의 담당자 이름과 소속은 `event_partner_profiles`(V7)에 있다.
  - 프로필은 가입할 때 생기지 않고, 사용자가 지울 수 있다. 아티스트 프로필은 탈퇴하면 트리거가 지운다. EVENT_PARTNER 탈퇴 정리(NSU-134)는 아직 없다.
  - 05 §0과 09는 다른 사용자에게 보이는 프로필 조회를 범위 밖에 두었다. ADR event_partner_profile/00(170·182행)은 "다른 사용자에게 보일 필드는 그때 정한다"고 미뤘다.
- 00 §5는 댓글 같은 무한 스크롤 목록에 cursor 방식을 더하라고 하고, §9는 cursor 규칙을 "처음 필요한 목록 API에서 정한다"고 남겼다. 댓글이 그 첫 API다.
- 쓰기 API의 계정별 요청 한도는 NSU-100(SSOT `SEC-118`, PR #274)이 정했다. 그 ADR(user_request_limit/00)은 댓글 작성·답글·수정·삭제에 쓸 한도 `COMMENT`를 미리 정하고, 댓글 API가 main에 들어올 때 상수와 설정을 더하게 했다. 2026-11-22 첫 설계 때는 NSU-100이 아직 없어서 아래 "쓰기 요청 제한"처럼 이 작업에 장치를 두지 않기로 했다.
- 시연 서버의 쓰기 차단 필터(NSU-158)는 메서드 기준 전역 필터라 댓글 쓰기도 막는다(ADR identity_verification/00의 오류 표 "허용 목록에 없는 계정이 … 댓글 …" 행). 시연 서버는 이 필터를 넣은 버전으로만 공개한다(ADR external_links/00 9절, NSU-129 공개 조건).

## Rationale

### 목록 모양과 cursor

| 관점 | 채택: 스레드 목록 + 답글 목록(각각 keyset cursor) | 평평한 스레드 순서 스트림(후보 1) | offset 페이지 + 스레드에 답글 포함 |
|---|---|---|---|
| 정확성 | 위치 기준이라 스크롤 중 추가·삭제에도 항목이 겹치거나 빠지지 않는다. 늦게 커밋한 행만 새로 고침해야 보인다 | 같다(같은 늦은 커밋 예외) | 앞쪽 추가·삭제 때 항목이 겹치거나 빠진다(00 §5) |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 페이지당 SQL 수가 항목 수와 무관하다. 모든 목록 쿼리가 인덱스 범위 조회다(PG18 generic plan으로 확인) | 정렬 방향이 다른 두 갈래 UNION keyset 쿼리 | 깊은 페이지일수록 건너뛰는 행을 모두 읽는다 |
| 메모리 | 응답이 `size`개로 고정된다 | `size`개로 고정된다 | 응답 크기가 답글 수에 비례한다 |
| 확장성 | 답글이 많은 스레드도 다른 스레드를 뒤 페이지로 밀지 않는다 | 큰 스레드가 다음 스레드를 여러 페이지 뒤로 민다 | 깊은 페이지가 느려진다 |
| 운영 부담 | 차이 없음 | 차이 없음 | 차이 없음 |
| 사용자 경험 | "답글 N개"를 눌러 펼치는 흔한 모양. 스레드를 빠르게 훑는다 | 대화가 한 줄로 이어진다. 답글을 접으려면 계약이 바뀐다(심판 확인) | 무한 스크롤에서 중복·누락이 보인다 |
| 구현량 | 엔드포인트가 하나 더(답글 목록). 쿼리는 단순하다 | 엔드포인트는 적지만 쿼리가 복잡하다 | 기존 offset 규칙을 그대로 쓴다 |
| 개인정보·법 | 차이 없음 | 차이 없음 | 차이 없음 |

- cursor는 `base64url(no padding)`로 감싼 `"v1:<createdAt epoch 마이크로초>:<id>"`다. 클라이언트에는 불투명 문자열이다. `createdAt`은 저장 전에 마이크로초로 잘라 cursor와 DB 값이 같게 한다.
- 첫 페이지와 다음 페이지의 SQL을 나눈다. `:afterAt IS NULL OR (created_at, id) < (...)` 한 문장으로 쓰면 prepared statement의 generic plan에서 행 비교를 인덱스 조건으로 쓰지 못할 수 있다(심판 지적). 나눈 두 문장은 generic plan에서도 `Index Cond: ROW(created_at, id) < ROW($2, $3)`로 확인했다.
- 지운 최상위 댓글의 자리 표시는 읽을 때 `EXISTS`로 정한다. `LIMIT`이 이 거르기 뒤에 걸리므로 페이지가 비지 않는다.
- 답글 수도 저장하지 않고 같은 인덱스로, 자리 표시 판정과 같은 SQL 문장 안에서 센다. 한 문장은 한 스냅숏을 보므로 자리로 남은 댓글의 `replyCount`가 0이 되지 않는다. 다른 문장으로 세면 그사이 마지막 답글이 지워져 `replyCount = 0`인 자리가 나올 수 있다. 저장한 카운터가 없어서 동시 답글이 카운터 행을 두고 다투지 않는다.
- 늦게 커밋한 행의 누락은 받아들인다. 스레드 목록은 최신순이라 새 댓글은 어차피 새로 고침으로 본다. 자기 댓글은 작성 응답으로 화면에 넣는다.

### 작성자 이름의 출처

| 관점 | 채택: 읽을 때 배치 조회 | 쓸 때 댓글에 복사 |
|---|---|---|
| 정확성 | 늘 지금 이름이다. 프로필 변경이 지난 댓글에도 반영된다 | 쓴 때의 이름에 고정된다 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | 페이지당 배치 쿼리가 계정 1번, 역할별 프로필 최대 2번 늘어난다. 항목 수와 무관하다 | 추가 쿼리가 없다 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 이름 규칙이 바뀌면 프로필 쪽 한 곳만 바꾼다 | 두 모듈과 기존 행을 함께 고쳐야 한다 |
| 운영 부담 | 맞출 사본이 없다 | 프로필 삭제·탈퇴 때 사본을 지우는 작업이 필요하다 |
| 사용자 경험 | 이름을 바꾸면 모든 댓글에 반영된다 | 옛 이름이 남는다 |
| 구현량 | 포트 2개와 배치 조회 | 가장 작다 |
| 개인정보·법 | 프로필을 지우거나 탈퇴하면 이름이 남지 않는다 | 지운 프로필의 이름(담당자 실명 포함)이 댓글 테이블에 남아 파기 대상이 하나 더 생긴다 |

- 이름 조회는 `users.status`도 읽는다. `WITHDRAWN`이면 이름을 주지 않는다. EVENT_PARTNER 탈퇴 정리(NSU-134)가 없어도 탈퇴한 파트너의 담당자 실명이 보이지 않게 하기 위해서다(심판 지적).
- 역할도 같은 조회로 `users.role`에서 얻는다. `users.role`은 바뀌는 경로가 없다. 그래서 댓글 테이블에 역할을 따로 저장하지 않는다.

### EVENT_PARTNER의 표시 이름

| 관점 | 채택: 소속, 없으면 담당자 이름 | 소속 필수 | 소속, 없으면 가린 이름(김*엽) |
|---|---|---|---|
| 정확성 | 모든 작성자에게 구별되는 이름이 있다 | 모든 작성자가 단체명으로 구별된다 | 가린 이름이 겹쳐 구별이 약하다 |
| 보안 | 이름·소속 모두 본인 입력이라 꾸밀 수 있다. 행사 주최자는 `isEventOwner`로 구별된다 | 같다 | 가린 이름은 다른 사람인 척하기가 더 쉽다 |
| 성능 | 차이 없음(페이지당 파트너 프로필 배치 1번) | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 실명 노출 문의가 생길 수 있다 | "소속이 없어 못 쓴다" 문의가 생길 수 있다 | 가림 규칙(두 글자·외국 이름)을 관리한다 |
| 사용자 경험 | 쓰는 사람은 추가 입력이 없다 | 소속이 없으면 프로필에서 한 번 채운 뒤 쓴다. 읽는 사람은 항상 단체명을 본다 | 추가 입력이 없다. 가린 이름이 어색하다 |
| 구현량 | 가장 작다 | 쓰기 검사 한 줄 | 가림 함수와 테스트 |
| 개인정보·법 | 소속을 비운 파트너의 담당자 실명이 로그인 사용자 모두에게 보인다. 처리방침에 적는다 | 실명은 보이지 않는다 | 실명 일부가 보인다 |

- 2026-11-22 지휘 세션이 채택안으로 정했다(설계 세션 권장안).
- `CMT-045`는 EVENT_PARTNER의 작성 조건으로 소속을 두지 않는다. 소속 필수는 SSOT에 없는 조건을 더한다. 프로필 필수는 `CMT-045`의 익명 금지에서 나온다(이름 없이 쓰면 익명이다).
- 화면은 입력창 위에 "댓글에 'OO'로 표시됩니다"를 보인다. 쓰는 사람이 표시 이름을 먼저 보고, 실명을 보이기 싫으면 소속을 채운다.
- 처리방침 갱신(NSU-133 EVENT_PARTNER, NSU-165 ARTIST)은 어느 안이든 필요하다. ADR event_partner_profile/00(174행)이 이미 실사용자 공개 전 필수로 두었다.
- ARTIST는 활동명(`ART-027`)을 보인다. 활동명은 공개 활동에 쓰려고 아티스트가 정한 이름이라 다른 후보가 없다. 이 프로젝트 문서는 활동명도 개인정보로 다룬다(09 §6). 그래서 처리방침(NSU-165)에 함께 적는다.

### 프로필이 없는 작성자

| 관점 | 채택: 쓰기를 막는다(`403 PROFILE_REQUIRED`) | 쓰게 하고 이름 없이 보인다 |
|---|---|---|
| 정확성 | 쓰는 순간에는 모든 댓글에 이름이 있다(`CMT-045` 익명 금지) | 읽는 사람에게 익명인 댓글이 생긴다 |
| 보안 | 읽는 사람이 누가 썼는지 안다 | 누가 썼는지 모른다 |
| 성능 | 쓰기마다 프로필 조회 1번 | 없다 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 처음 쓰는 사람은 프로필을 먼저 저장한다(한 번). 화면이 프로필 화면으로 안내한다 | 바로 쓴다. 읽는 사람은 작성자를 모른다 |
| 구현량 | 오류 code 1개와 확인 1번 | 가장 작다 |
| 개인정보·법 | 차이 없음 | 차이 없음 |

- 쓴 뒤에 프로필을 지우거나 탈퇴하면 `name: null`이다. 이것은 막을 수 없다. 프로필 삭제는 정보주체의 삭제 요구(개인정보보호법 §36)라 막지 않는다.
- 이 결정 때문에 ARTIST의 프로필 확인에 NSU-119의 `artist_profiles`가 필요하다. 그래서 머지 순서는 #245 → #254 → 이 작업이다. 프로필 확인 없이 먼저 내면 익명 댓글이 생기므로 stub을 두지 않는다.

### 답글 모양과 정렬

| 관점 | 채택: 답글의 답글은 `409 COMMENT_NOT_REPLYABLE` | 최상위 댓글에 다시 붙인다(후보 1) |
|---|---|---|
| 정확성 | 보낸 대상과 저장 위치가 같다 | 보낸 대상과 다른 곳에 저장된다. 후보 1은 지운 최상위 댓글의 답글에 답하면 지운 댓글에 붙는 불일치가 있었다(심판 지적) |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 2단계 답글을 열 때 409를 푸는 추가 변경이다 | 다시 붙이던 동작을 바꾸면 기존 클라이언트의 결과가 바뀐다 |
| 운영 부담 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 차이 없음. 화면은 답글의 답글도 최상위 댓글로 보낸다 | 차이 없음 |
| 구현량 | 오류 code 1개 | 부모를 따라가는 조회 1번 |
| 개인정보·법 | 차이 없음 | 차이 없음 |

| 관점 | 채택: 스레드 최신순, 답글 오래된순 | 둘 다 오래된순 |
|---|---|---|
| 사용자 경험 | 새 질문이 위에 보인다. 답글은 대화 순서로 읽힌다 | 새 질문을 보려면 끝까지 넘긴다 |
| 성능(응답 시간) | 각 목록의 인덱스 방향과 같다 | 같다 |
| 정확성 | 차이 없음 | 차이 없음 |
| 보안 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 차이 없음 | 차이 없음 |
| 구현량 | 차이 없음 | 차이 없음 |
| 개인정보·법 | 차이 없음 | 차이 없음 |

### 지운 댓글의 본문

| 관점 | 채택: 지울 때 본문을 바로 비운다 | 본문을 남기고 보관 기간은 신고 후속 이슈가 정한다 | 답글 없는 행은 행째 지운다 |
|---|---|---|---|
| 정확성 | 행이 남아 답글 관계와 자리 표시가 그대로다 | 같다. 본문을 되살릴 수 있다 | 행 삭제와 답글 등록이 겹치는 경로가 하나 더 생긴다 |
| 보안 | 지운 뒤에는 DB가 새도 본문이 없다 | DB가 새면 지운 본문까지 나간다 | 바로 비우는 안과 같다 |
| 성능 | `UPDATE` 1번 | `UPDATE` 1번 | 답글 확인 뒤 `DELETE` 또는 `UPDATE`. 답글 등록과 잠금이 겹칠 수 있다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 지운 행이 쌓이지만 목록 인덱스가 걸러 읽기 속도는 차이 없음 | 같다(본문까지 쌓인다) | 행이 가장 적다 |
| 운영 부담 | 신고 기능을 만들 때 신고 시점의 본문 사본을 신고 기록에 남긴다 | 보관 기간이 정해질 때까지 본문을 갖고 있고, 파기 작업이 따로 필요하다 | 경합 처리를 더 관리한다 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 작다 | 가장 작다 | 가장 크다 |
| 개인정보·법 | 작성자가 지운 자유 입력을 바로 파기한다. 프로필 삭제가 같은 근거(개인정보보호법 §36)로 행을 실제로 지운 것과 같은 방향이다(ADR event_partner_profile/00 90행, 09 §4) | 보관 목적과 기간을 처리방침에 적어야 한다(개인정보보호법 §30). 지금은 그 목적의 기능(신고)이 없다 | 작성 사실(누가 언제 썼는지)도 지운다 |

- 2026-11-22 지휘 세션이 채택안으로 정했다(설계 세션 권장안).
- 바로 비우면 되살릴 수 없다. 남기는 안은 나중에 비우는 마이그레이션으로 바꿀 수 있지만, 비운 본문은 되돌릴 수 없다.
- 수정도 이력 없이 본문을 덮어쓴다. 지운 본문을 비우는 것과 같은 방향이다.
- 탈퇴한 사용자의 댓글 본문은 NSU-167(탈퇴 처리)이 정한다. (2026-12-12 결정: 삭제 처리하고 본문을 비운다. 작성자 인덱스는 V35가 더했다. [authentication/02](../authentication/02_account_withdrawal.md) D4)

### 취소·시작한 행사의 댓글

| 관점 | 채택: PUBLIC이면 허용 | 취소·시작한 행사는 쓰기를 막는다 |
|---|---|---|
| 정확성 | `EVT-043`(상태 예외 없음)과 맞다 | SSOT에 없는 조건이다 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음(행사 행은 이미 읽었다) | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 상태 규칙이 필요해지면 `event`의 `Operation`에 넣는다(ADR event_management/04 방향) | 행사 상태 정책이 `event` 밖에 하나 생긴다 |
| 운영 부담 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 취소 이유나 행사 뒤 이야기를 물을 수 있다 | 취소된 행사에서 왜 못 쓰는지 안내가 필요하다 |
| 구현량 | 가장 작다 | 상태 확인과 오류 code |
| 개인정보·법 | 차이 없음 | 차이 없음 |

### 쓰기 요청 제한

| 관점 | 채택: NSU-100으로 넘긴다 | 이 작업에 DB 카운트를 둔다(예: 60초 10개, `429`) |
|---|---|---|
| 정확성 | 차이 없음 | 차이 없음 |
| 보안 | 로그인한 작성자가 댓글을 많이 쓸 수 있다(알려진 위험). 작성자는 본인확인을 마친 아티스트이거나 EVENT_PARTNER다 | 계정당 쓰기 속도가 제한된다 |
| 성능 | 추가 쿼리가 없다 | 쓰기마다 카운트 쿼리 1번. 작성자 인덱스가 필요하다 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 모든 쓰기 API가 한 장치를 쓴다(NSU-100) | 기능마다 다른 장치가 생긴다 |
| 운영 부담 | 차이 없음 | 한도를 따로 관리한다 |
| 사용자 경험 | 차이 없음 | 빠르게 여러 답을 다는 사람이 `429`를 볼 수 있다 |
| 구현량 | 없다 | 카운트, `429`, `Retry-After`, 테스트 |
| 개인정보·법 | 차이 없음 | 차이 없음 |

- 03 §5.3과 ADR event_management/03이 행사 등록에 같은 결정을 했다. 시연 서버는 쓰기 차단 필터(NSU-158) 뒤에 공개하므로, 그 전에 외부 사용자가 댓글을 쓸 수 없다.
- 2026-12-02: NSU-100이 머지되어 채택안대로 공통 장치를 쓴다(결정 9). 한도를 세는 시점은 컨트롤러 메서드 직전이다. 그래서 쓰기 자격 `403`, 본문·경로 `400`, `404`·`409`, `503 COMMENT_BUSY`도 1회를 쓰고, `429`는 한도 검사에서 DB 연결을 잡지 않는다(user_request_limit/00 3번. 그 앞의 시연 서버 쓰기 검사는 계정을 한 번 조회한다). 삭제도 세는 것은 그 ADR의 `COMMENT` 대상(작성·답글·수정·삭제)을 따른다.

### 주최자 표시

| 관점 | 채택: `author.isEventOwner` | 두지 않는다 |
|---|---|---|
| 정확성 | 등록자의 답을 구별한다 | 소속 이름만으로는 진짜 주최자인지 모른다 |
| 보안 | 주최자인 척하는 댓글과 구별된다(`CMT-047` 신고 사유 "사칭") | 다른 EVENT_PARTNER가 주최 단체명을 소속에 적어 주최자인 척할 수 있다 |
| 성능 | 추가 쿼리가 없다(행사 행을 이미 읽었다) | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 나중에 필드를 더해도 호환된다 |
| 운영 부담 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 화면이 "주최자" 표시를 붙인다 | 없음 |
| 구현량 | 비교 1줄 | 없음 |
| 개인정보·법 | 행사 응답이 이미 등록자 id(`eventPartnerId`)를 모두에게 보인다(03 §3.5). 등록자가 직접 쓴 댓글에만 붙는다 | 차이 없음 |

### 쓰기 자격의 확인 시점

| 관점 | 채택: 쓰기·수정마다 DB로 확인 | 토큰의 역할만 본다 |
|---|---|---|
| 정확성 | 정지·탈퇴·본인확인·프로필 상태를 바로 반영한다 | `VERIFIED_ARTIST`는 토큰에 없어 판정할 수 없다 |
| 보안 | 정지된 계정의 토큰 공백(최대 30분)을 쓰기에서 닫는다 | 정지 뒤에도 토큰이 끝날 때까지 쓸 수 있다 |
| 성능 | 쓰기마다 PK·인덱스 조회 2~3번(계정, ARTIST의 본인확인, 프로필) | 없다 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | 포트 1개 | 작다 |
| 개인정보·법 | 차이 없음 | 차이 없음 |

- 읽기는 호출자의 계정 상태를 보지 않는다. 행사 상세(03 §9)와 아티스트 프로필 열람(09 §4.2)과 같은 받아들인 위험이다. 정지·탈퇴한 사용자가 만료 전 토큰(최대 30분)으로 댓글을 읽을 수 있다. 읽기는 데이터를 바꾸지 않는다.
- 삭제도 계정 상태를 보지 않고 `users` 행을 잠그지 않는다. 정지된 사람도 자기 글을 지울 수 있어야 한다(09 §4.1과 같다).

### 탈퇴·정지와 쓰기의 겹침

쓰기의 계정 상태 확인과 저장은 다른 문장이다. 확인 직후 탈퇴가 커밋되면, 탈퇴 처리가 댓글을 정리한 뒤에 댓글 INSERT가 들어갈 수 있다. FK 검사가 잡는 `FOR KEY SHARE`는 `status` UPDATE(`FOR NO KEY UPDATE`)와 충돌하지 않아 막아 주지 않는다. 탈퇴한 사용자의 댓글을 어떻게 할지는 NSU-167이 정한다. 어느 쪽으로 정하든 탈퇴 처리 뒤에 생긴 댓글이 없어야 그 처리가 빠짐없다.

| 관점 | 채택: 쓰기·답글·수정 트랜잭션에서 `users` 행을 `FOR SHARE`로 잠그며 확인 | 받아들인 위험으로 둠 | `FOR UPDATE`로 잠금 |
|---|---|---|---|
| 정확성 | 탈퇴·정지 UPDATE와 댓글 쓰기가 줄을 선다. 탈퇴·정지가 먼저면 쓰기의 확인이 커밋된 새 상태를 다시 읽어 `403`, 쓰기가 먼저면 탈퇴·정지가 쓰기의 커밋을 기다린 뒤 그 댓글까지 본다 | 탈퇴 처리 뒤에 생긴 댓글이 남을 수 있다 | 채택안과 같다 |
| 보안 | 정지 직후의 쓰기가 정지를 앞지르지 못한다 | 확인 직후 정지된 사용자의 쓰기 하나가 남을 수 있다 | 채택안과 같다 |
| 성능(응답 시간, 스레드·연결 점유) | 같은 사용자의 쓰기끼리는 막지 않는다(공유 잠금). 같은 사용자의 `users` 행 UPDATE만 쓰기 한 트랜잭션(수 ms)을 기다린다. 잠금 대기는 3초 상한 | 잠금 없음 | 같은 사용자의 쓰기끼리도 줄을 선다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 아티스트 프로필 쓰기(ADR artist_profile/00 결정 13)와 같은 방식이다. 탈퇴 처리가 한 규칙(먼저 `users`를 잠근다)으로 모든 쓰기를 다룬다 | 쓰기 API마다 같은 틈이 생긴다 | 채택안과 같다 |
| 운영 부담 | 없음 | 탈퇴 뒤 남은 댓글을 찾는 점검이 필요하다 | 없음 |
| 사용자 경험 | 차이 없음. 드물게 `503 COMMENT_BUSY`를 본다 | 차이 없음 | 같은 사용자가 여러 화면에서 쓸 때 더 기다린다 |
| 구현량 | `AccountWriteAccess`의 조회에 `FOR SHARE`, 트랜잭션 필수, 두 연결 테스트 | 없음 | 채택안과 같다 |
| 개인정보·법 | 탈퇴한 사용자의 자유 입력이 탈퇴 처리에서 빠지지 않는다 | NSU-167이 파기로 정하면 파기 누락이 생길 수 있다(개인정보보호법 §21) | 채택안과 같다 |

- `ArtistWriteAccess`(NSU-119)는 ARTIST만 받으므로 EVENT_PARTNER에 쓸 수 없다. 그래서 역할과 관계없는 `AccountWriteAccess.requireActive(userId)`를 `identity.application`에 새 파일로 둔다. 기존 파일은 고치지 않는다.
- 잠금 순서는 `users` → `event_comments`다. 탈퇴 처리(NSU-167)도 `users`를 먼저 잠그고(상태 UPDATE) 댓글을 고쳐야 교착이 없다. 탈퇴 트랜잭션은 `READ COMMITTED`여야 기다린 뒤 커밋된 댓글을 본다(09 §5와 같은 조건).
- **잠금 대기 상한**: 쓰기·답글·수정·삭제 트랜잭션은 첫 문장 전에 `SET LOCAL lock_timeout = '3s'`를 두고, SQLSTATE `55P03`을 댓글 모듈에서 `503 COMMENT_BUSY`로 바꾼다(`Retry-After` 없음). `GlobalExceptionHandler`는 바꾸지 않는다. 외부 계정(06 §11.3), 아티스트 프로필(09 §5)과 같은 방식이다. 운영자 `psql`이나 탈퇴 트랜잭션이 행을 쥔 채 끝나지 않아도 요청이 연결(풀 10개)과 스레드를 무한정 쥐지 않게 하기 위해서다. 잠금 대기는 잠금마다 따로 3초까지이고, 한 요청이 여러 번 기다릴 수 있다. 기다릴 수 있는 잠금은 작성·답글이 `users` 행과 FK 검사 대상 행(행사, 답글이면 부모 댓글. 그 행을 `FOR UPDATE`로 잡거나 지우는 트랜잭션이 있을 때만 기다린다)으로 최대 3번(약 9초), 수정이 `users` 행과 댓글 행(작성자의 수정만. `404`·`403` 판정은 잠그기 전에 해서 숨은 댓글의 존재가 `503`으로 드러나지 않는다)으로 2번, 삭제가 댓글 행 1번이다. 계약이 보장하는 것은 잠금 하나당 3초다. 요청 전체의 상한은 두지 않는다. 클라이언트가 먼저 시간 초과를 내면 서버에서는 그 뒤에 저장될 수 있으므로, 화면은 시간 초과를 실패로 보지 않고 목록을 새로 불러 확인한다(10 §6). 요청 전체 기한(`transaction_timeout`)은 넘으면 세션을 끊어 풀의 연결을 버리므로 쓰지 않는다.
- 프로필 삭제는 `users` 행을 잠그지 않는다(05 §4, 09 §4.1). 그래서 자격 확인 뒤 저장 전에 프로필이 지워지면 댓글이 이름 없이 남는다. 받아들인 위험이다.

### 행사 판정 위치

| 관점 | 처음 채택(2026-11-22): `EventAccess.load(VIEW)` 뒤 `PUBLIC` 확인 | 지금 채택(2026-12-03): `EventAccess`에 `Operation.COMMENT`를 더한다 |
|---|---|---|
| 정확성 | 같다. `VIEW` 통과는 PUBLIC이 아니므로(등록자는 PRIVATE도 본다) 직접 확인한다 | 같다 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음(행 1번 읽기, 잠금 없음) | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 상태 규칙이 생기면 그때 `Operation`으로 옮긴다 | 행사 판정이 한곳에 모인다(ADR event_management/04 방향) |
| 운영 부담 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | 댓글 모듈 안의 확인 몇 줄 | `event` 모듈 수정(이 작업에서 하지 않기로 함) |
| 개인정보·법 | 차이 없음 | 차이 없음 |

- 2026-12-03 바뀜: NSU-127(ADR event_management/06)이 `VIEW`에 PRIVATE 열람 판정을 더했다. 그래서 `VIEW`를 쓰면 PRIVATE 행사의 댓글 요청도 `404` 전에 본인확인·프로필·일정을 읽는다. 위 표의 "보안·성능 차이 없음"은 그 전의 전제다. PR #311 리뷰(강석윤 님)에 따라 `Operation.COMMENT`로 옮겼다. `COMMENT`는 잠그지 않고, 행사 상태를 보지 않고(취소·시작한 행사도 허용), PUBLIC만 통과시킨다. 댓글 모듈의 PUBLIC 확인은 지운다.
- `COMMENT`는 행을 잠그지 않는다. 그래서 행사가 PRIVATE이 되거나 삭제되는 순간과 겹친 댓글이 저장되거나, 겹친 수정의 본문이 바뀔 수 있다(수정은 공개 여부를 댓글 행 잠금을 기다리기 전에 본다). 그 댓글은 숨은 상태라 받아들인다. 추천 생성(ADR event_management/04)과 같은 선례다.
- 행사 수정·취소·삭제도 댓글 쓰기를 기다리게 하지 않는다. 그 잠금(JPA `PESSIMISTIC_WRITE`)은 PostgreSQL에서 `FOR NO KEY UPDATE`이고, 댓글 INSERT의 FK 검사는 `FOR KEY SHARE`라 서로 충돌하지 않는다(2026-12-02 구현 세션 실측, 처음 설계는 기다린다고 잘못 적었다). 댓글 쓰기가 행사 행을 `FOR SHARE`로 잠가 겹침을 막는 안은 `COMMENT`가 잠그지 않는다는 위 결정을 뒤집고 `event` 모듈에 공개 메서드가 필요해 택하지 않았다. 겹친 댓글은 바로 위와 같이 숨은 상태로 받아들인다.
- 읽기 쪽은 기본 `READ COMMITTED`로 두면 문장마다 새 시점을 본다. 목록이 행사를 PUBLIC으로 판정한 뒤 PRIVATE 전환과 그 뒤에 커밋된 댓글을 다음 문장에서 읽어, PUBLIC이던 어느 시점에도 없던 댓글을 제3자에게 줄 수 있다. 그래서 두 목록은 `@Transactional(readOnly = true, isolation = REPEATABLE_READ)` 하나로 읽는다. PostgreSQL에서 읽기만 하는 `REPEATABLE READ` 트랜잭션은 직렬화 실패가 나지 않고, 잠금을 잡지 않는다. `EventAccess`는 자기 트랜잭션을 열지 않아 이 트랜잭션에 들어온다.

### 삭제의 검사 순서

| 관점 | 채택: 작성자면 행사와 관계없이 `204`, 아니면 숨김·지움 `404` → `403` | 행 `404` → 작성자 아님 `403` → `204`(두 후보) |
|---|---|---|
| 정확성 | 작성자는 언제든 지운다 | 같다 |
| 보안 | 숨은 행사의 댓글이 있는지 다른 사람에게 드러나지 않는다 | 다른 사람이 댓글 id로 `403`을 받아, PRIVATE이 된 행사의 댓글이 남아 있음을 안다(심판 지적) |
| 성능 | 작성자가 아닐 때만 행사를 한 번 더 읽는다 | 행사를 읽지 않는다 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | 분기 하나 | 작다 |
| 개인정보·법 | 차이 없음 | 차이 없음 |

### 답글 1단계를 강제하는 방법

| 관점 | 채택: 복합 FK(생성 열) | plpgsql 트리거(후보 1) | 앱에서만 확인 |
|---|---|---|---|
| 정확성 | 어떤 경로(관리 도구, 탈퇴 처리 마이그레이션)로 넣어도 깊이 2와 다른 행사의 부모를 DB가 거절한다. PG18에서 확인 | `BEFORE INSERT`의 조회가 커밋 전 부모를 못 봐 이론상 깊이 2가 가능하다(심판 지적) | 앱 밖 경로에서 깨진다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 쓰기마다 FK 확인 1번(유니크 인덱스) | 트리거 1번 | 없다 |
| 메모리 | 유니크 인덱스 하나 더(25만 행에 18MB) | 없다 | 없다 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 차이 없음 | 함수를 관리한다 | 차이 없음 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 생성 열 2개와 제약 | 함수와 트리거 | 가장 작다 |
| 개인정보·법 | 차이 없음 | 차이 없음 | 차이 없음 |

### 본문 규칙

- 정규화한 뒤 1~1000자(코드포인트)다. 줄바꿈은 허용하고 `LF`로 맞춘다. `LF`·`TAB` 밖의 제어 문자, NUL, 짝 없는 서로게이트는 `400`이다. 앞뒤 공백과 "보이는 글자" 정의는 05 §2를 따른다.
- 05 §2 규칙은 NSU-119(#254)가 공용 `global/text/UserText.required(value, max)`로 뽑았다(ADR artist_profile/00 결정 12). 댓글은 이것을 그대로 쓰고, 그 앞에 댓글에만 있는 두 단계(줄바꿈을 `LF`로 맞춤, `LF`·`TAB` 밖의 `Cc` 거절)를 둔다. 외부 계정의 `DisplayText`는 표시용으로 서식 문자를 지우는 다른 규칙이라 쓰지 않는다.
- 1000자는 행사 설명(2000자)보다 짧고 프로필 소개(700자)보다 길다. 질문 하나와 답 하나를 담기에 충분하고, 한 댓글이 화면을 독차지하지 않게 한다.
- 서식 문자(`Cf`: ZWJ, 방향 제어 등)는 거르지 않는다. 이모지 조합과 여러 언어의 글에 쓰이고, 본문은 이름처럼 사람을 가리키는 값이 아니다(표시 이름에 쓰는 `DisplayText`는 걸러 낸다). 서식 문자만 있는 본문은 보이는 글자가 없어 `400`이다. 방향 제어로 글을 꾸미는 일은 신고(후속 관리 이슈)로 다룬다.

## Synthesis decision

pstack architect로 구조가 다른 후보 두 개를 만들어 골랐다(라우터 2.2절, Linear priority High). 두 후보는 같은 모델(Opus high)이고 관점만 달랐다.

| 후보 | 관점 | 모양 |
|---|---|---|
| 1 | 공개 인터페이스를 가장 작게 | 평평한 스레드 순서 스트림(생성 열 `root_id`), 깊이 트리거, 공개 타입 3개, `PROFILE_REQUIRED`, DB 카운트 요청 제한 |
| 2 | 데이터 모델과 소유권 먼저 | 스레드 목록 + 답글 목록, 복합 FK, 읽을 때 이름 조회, 상태를 쓰는 쪽 하나 |

- **교차 심판: Opus xhigh 대체.** Codex `arena-judge.sh`가 exit 3(Codex 한도를 `/grill-done` 설계 리뷰 몫으로 남겨 둠)으로 끝났다. 그래서 Opus xhigh가 새 컨텍스트에서 후보를 A·B로만 보고 심판했다. 이 설계의 `/grill-done`은 그래서 반드시 Codex로 받는다.
- 판정: A(후보 2) 23점, B(후보 1) 22점. 기준별로 권한 순서 4:4, 목록 계약 4:3, 이름과 개인정보 3:4, 인터페이스 깊이 3:4, 데이터 모델과 동시성 5:4, 단순성과 테스트 4:3이다. 설계 세션의 채점도 같은 base(후보 2)를 골랐다.
- Base는 후보 2다. 후보 1에서 옮긴 것과 심판이 찾은 결함의 수정은 다음과 같다.

| # | 바꾼 것 | 출처 |
|---|---|---|
| G1 | 공개 Java 타입을 `EventComments`, `CommentView`, `CommentSlice` 셋으로 줄인다. 포트, `Writer`, 값 타입, 저장소는 package-private이다. 컨트롤러는 경로 id만 파싱하고 `cursor`·`size`·`body`는 원문 문자열로 넘긴다. 그래서 검사 순서(403 → 400)를 모듈 안에서 지킨다. 읽기의 `cursor`·`size`도 원문으로 받아 값 타입을 공개하지 않고, `size=abc`도 `VALIDATION_ERROR`로 낸다(내 행사 목록 `MyEventController`가 `size`를 문자열로 받는 것과 같다) | 후보 1 |
| G2 | 이름 조회가 `users.status`를 읽고 `WITHDRAWN`이면 이름을 주지 않는다 | 후보 1, 심판 |
| G3 | 첫 페이지와 다음 페이지의 SQL을 나눈다 | 후보 1, 심판 |
| F1 | 살아 있는 답글 인덱스에 `AND parent_id IS NOT NULL`을 더한다 | 심판 |
| F2 | 삭제의 검사 순서를 바꾼다(위 "삭제의 검사 순서") | 심판 |
| F3 | 파트너 배치 조회를 새 파일 `partner/profile/application/EventPartnerProfiles`로 둔다 | 심판 |

grill에서 더 바꾼 것:

| # | 바꾼 것 | 이유 |
|---|---|---|
| R1 | `author_role` 열을 뺀다 | G2로 이름 조회가 `users`를 어차피 읽는다. `users.role`은 바뀌지 않는다. 같은 사실을 두 곳에 두지 않는다 |
| R2 | `parent_is_reply`를 생성 열로 바꾼다 | 앱이 값을 넣지 않으니 틀릴 수 없고, 이를 지키던 `CHECK`가 필요 없다. PG18에서 FK가 그대로 동작함을 확인했다 |
| R3 | `edited_at`·`deleted_at ≥ created_at` `CHECK`를 뺀다 | 여러 서버의 시계 차이로 정상 요청이 `500`이 될 수 있다. 이 순서에 기대는 규칙이 없다 |
| R4 | 작성자 인덱스를 뺀다 | 지금 쓰는 쿼리가 없다. 탈퇴 처리(NSU-167)나 요청 제한(NSU-100)이 필요로 할 때 그 작업이 더한다 |
| R5 | `body`를 비울 수 있게 하고 `(deleted_at IS NULL) = (body IS NOT NULL)` `CHECK`를 둔다 | 지운 본문을 바로 비운다(위 "지운 댓글의 본문") |
| R6 | 프로필이 없으면 쓰기를 막는다(`PROFILE_REQUIRED`) | 위 "프로필이 없는 작성자". 후보 1의 `NO_PROFILE` 판정을 옮겼다 |
| R7 | 불리언 필드에 `is` 접두사를 붙인다(`isMine`, `isDeleted`, `isEventOwner`) | 00 §2 |
| R8 | `author.isEventOwner`를 더한다 | 위 "주최자 표시" |
| R9 | 쓰기 자격 확인이 `users` 행을 `FOR SHARE`로 잠그고, 쓰기 트랜잭션의 잠금 대기를 3초로 묶는다(`503 COMMENT_BUSY`) | 위 "탈퇴·정지와 쓰기의 겹침". 두 후보 모두 잠그지 않았다. grill 답을 받은 뒤 NSU-119의 같은 결정(ADR artist_profile/00 결정 13)과 대조하다 찾았다 |
| R10 | `replyCount`를 자리 표시 판정과 같은 SQL 문장에서 센다 | 위 "목록 모양과 cursor". 다른 문장으로 세면 자리의 `replyCount`가 0이 될 수 있다 |

버린 것:

- 후보 1의 평평한 스트림: 큰 스레드가 다음 스레드를 밀고, 답글을 접으려면 계약이 바뀐다.
- 후보 1의 깊이 트리거: 복합 FK가 더 강하다.
- 후보 1의 "지운 최상위 댓글의 답글에 답하면 지운 댓글에 붙는" 경로: 규칙이 어긋난다.
- 후보 1이 계약에 미리 넣은 `429`: 요청 제한은 NSU-100이 정한다.

## 사용 예시와 타입 스케치

HTTP 예시는 10 §11에 있다. Java에서는 이렇게 쓴다.

```java
// 컨트롤러: 경로 id만 파싱하고 나머지는 원문 그대로 넘긴다
@PostMapping("/api/v1/events/{eventId}/comments")
ResponseEntity<CommentResponse> post(@AuthenticationPrincipal Jwt jwt, @PathVariable String eventId,
                                     @RequestBody CommentBodyRequest request) {
    CommentView view = comments.post(userId(jwt), eventId(eventId), request.body());
    return ResponseEntity.status(HttpStatus.CREATED).body(CommentResponse.from(view));
}

@GetMapping("/api/v1/events/{eventId}/comments")
CommentSliceResponse threads(@AuthenticationPrincipal Jwt jwt, @PathVariable String eventId,
                             @RequestParam(required = false) String cursor,
                             @RequestParam(required = false) String size) {
    return CommentSliceResponse.from(comments.threads(userId(jwt), eventId(eventId), cursor, size));
}
```

```java
// 서비스 테스트: 포트는 가짜, DB는 실제 PostgreSQL
CommentView root = comments.post(partnerId, publicEventId, "주차 가능한가요?");
comments.reply(artistId, root.id(), "네");
comments.delete(partnerId, root.id());

CommentSlice page = comments.threads(otherUserId, publicEventId, null, null);
assertThat(page.items()).singleElement().satisfies(v -> {
    assertThat(v.isDeleted()).isTrue();
    assertThat(v.replyCount()).isEqualTo(1);
});
```

```java
// comment.application: 공개 타입은 셋뿐이다
@Slf4j @Service @RequiredArgsConstructor
public class EventComments {           // 모든 공개 메서드가 한 트랜잭션이다. 쓰기·수정·삭제는 첫 문장 전에 lock_timeout 3초
    public CommentView post(UUID callerId, UUID eventId, String rawBody);       // 자격 403 → 본문 400 → 행사 404
    public CommentView reply(UUID callerId, UUID parentId, String rawBody);     // … → 404 → 409
    public CommentSlice threads(UUID callerId, UUID eventId, @Nullable String rawCursor, @Nullable String rawSize);
    public CommentSlice replies(UUID callerId, UUID parentId, @Nullable String rawCursor, @Nullable String rawSize);
    public CommentView edit(UUID callerId, UUID commentId, String rawBody);     // … → 404 → 403(작성자 아님)
    public void delete(UUID callerId, UUID commentId);                          // 작성자면 204, 아니면 404 → 403
}
public record CommentView(UUID id, @Nullable UUID parentId, @Nullable String body, @Nullable Author author,
                          boolean isMine, boolean isDeleted, Instant createdAt, @Nullable Instant editedAt,
                          @Nullable Integer replyCount) {
    public record Author(UserRole role, @Nullable String name, boolean isEventOwner) {}
}
public record CommentSlice(List<CommentView> items, @Nullable String nextCursor) {}

// 아래는 모두 package-private이다
interface CommentWriters { Writer require(UUID userId); }  // users 행 FOR SHARE. 403 ACCESS_DENIED → IDENTITY_VERIFICATION_REQUIRED → PROFILE_REQUIRED
record Writer(UUID id, UserRole role) {}                   // require만 만든다
interface AuthorNames { Map<UUID, AuthorName> find(Collection<UUID> authorIds); }  // 역할별 배치 1번씩, WITHDRAWN은 name null
record AuthorName(UserRole role, @Nullable String name) {}
class EventCommentStore { /* JdbcClient. event_comments를 쓰는 유일한 클래스 */ }
record EventComment(UUID id, UUID eventId, @Nullable UUID parentId, UUID authorId, @Nullable String body,
                    Instant createdAt, @Nullable Instant editedAt, @Nullable Instant deletedAt) {}
record CommentBody(String value) { static CommentBody parse(@Nullable String raw); }      // §3 규칙
record CommentCursor(Instant createdAt, UUID id) { static @Nullable CommentCursor parse(@Nullable String raw); String encode(); }
record PageSize(int value) { static PageSize parse(@Nullable String raw); }               // 기본 20, 1~100
class AccountCommentWriters implements CommentWriters {}  // AccountWriteAccess.requireActive + IdentityVerifications.isVerifiedArtist + 프로필 입구
class ProfileAuthorNames implements AuthorNames {}        // UserRepository.findAllByIdIn + ArtistProfiles + EventPartnerProfiles
// 2026-12-07 NSU-52: 위 작성자 파일 6개(CommentWriters, Writer, AuthorNames, AuthorName, AccountCommentWriters, ProfileAuthorNames)는
// community.author의 CommunityAuthors·AuthorDisplay로 옮겨 합쳤다(ADR board_posts/00 결정 9). 이 ADR의 작성자 포트·어댑터·테스트 가짜 설명은 그 전 구조의 기록이다

// identity.application (새 파일, public). ArtistWriteAccess(NSU-119)와 같은 방식이고 역할을 가리지 않는다
@Component @RequiredArgsConstructor
public class AccountWriteAccess {
    @Transactional(propagation = Propagation.MANDATORY)
    public UserRole requireActive(UUID userId);  // SELECT role FROM users WHERE id = ? AND status = 'ACTIVE' FOR SHARE. 없으면 403 ACCESS_DENIED
}
```

```text
comment/
  application/   EventComments, CommentView, CommentSlice (public)
                 나머지(포트, 어댑터, 값 타입, 저장소)는 package-private
  presentation/  EventCommentController, dto/{CommentBodyRequest, CommentResponse, CommentSliceResponse}
partner/profile/application/EventPartnerProfiles   (새 파일, public 읽기 입구)
identity/application/AccountWriteAccess            (새 파일, public. 계정 상태 확인 + users 행 FOR SHARE)
db/migration/V16__create_event_comments.sql
```

- 어댑터를 포트와 같은 패키지에 두는 것은 `verification/identity`(#245)와 `artist/profile`(NSU-119)의 선례다.
- 새 `src/main/java` 파일은 Lombok 권장 4개만 쓰고 `lombok-style-files.txt`에 더한다.

## V16 DDL 스케치

PG18(`pgvector/pgvector:0.8.6-pg18`) 일회용 컨테이너에서 아래 DDL을 확인했다. 마이그레이션 파일은 구현 세션이 쓴다.

```sql
-- PUBLIC 행사 댓글과 1단계 답글. 근거: docs/api/10_event_comments.md, ADR event_comments/00.
-- 작성자 이름·역할은 저장하지 않는다(프로필과 users가 가진다). 삭제는 행을 남기고 본문을 비운다.
SET LOCAL lock_timeout = '3s';   -- FK가 users·events를 잠근다

CREATE TABLE event_comments (
    id              UUID PRIMARY KEY,                       -- UUIDv7, 앱이 만든다
    event_id        UUID NOT NULL REFERENCES events (id),   -- 행사는 소프트 삭제만 한다
    author_id       UUID NOT NULL REFERENCES users (id),
    parent_id       UUID,                                   -- 답글이면 최상위 댓글 id
    is_reply        BOOLEAN GENERATED ALWAYS AS (parent_id IS NOT NULL) STORED,
    parent_is_reply BOOLEAN GENERATED ALWAYS AS (CASE WHEN parent_id IS NOT NULL THEN FALSE END) STORED,
    body            VARCHAR(1000),                          -- 코드포인트 1000자, 지우면 NULL
    created_at      TIMESTAMPTZ NOT NULL,                   -- 마이크로초(cursor와 같은 값)
    edited_at       TIMESTAMPTZ,
    deleted_at      TIMESTAMPTZ,
    CONSTRAINT ck_event_comments_body CHECK (char_length(btrim(body)) >= 1),
    CONSTRAINT ck_event_comments_deleted_body CHECK ((deleted_at IS NULL) = (body IS NOT NULL)),
    CONSTRAINT ck_event_comments_deleted_edit CHECK (deleted_at IS NULL OR edited_at IS NULL),  -- 지우면 수정 시각도 비운다
    CONSTRAINT uk_event_comments_thread_key UNIQUE (id, event_id, is_reply),
    -- FK 하나가 "부모는 같은 행사"와 "부모는 최상위 댓글(답글 1단계)"을 함께 강제한다
    CONSTRAINT fk_event_comments_parent FOREIGN KEY (parent_id, event_id, parent_is_reply)
        REFERENCES event_comments (id, event_id, is_reply)
);

-- 스레드 목록: 행사별 최상위 댓글 keyset(자리 표시는 행마다 아래 인덱스로 EXISTS 확인)
CREATE INDEX idx_event_comments_roots
    ON event_comments (event_id, created_at DESC, id DESC) WHERE parent_id IS NULL;
-- 답글 목록, replyCount, 자리 표시 판정을 한 인덱스가 맡는다
CREATE INDEX idx_event_comments_live_replies
    ON event_comments (parent_id, created_at, id) WHERE deleted_at IS NULL AND parent_id IS NOT NULL;
```

확인한 것(스크립트: 설계 세션의 `/tmp/arena-nsu-128/v14-check.sql`, `v14-check2.sql`, `v14-check3.sql`):

- 한 행사에 살아 있는 최상위 댓글 20개(오래됨)와 답글 없이 지운 최상위 댓글 N개(최신)를 두고 첫 페이지를 generic plan으로 `EXPLAIN (ANALYZE, BUFFERS)` 했다. N = 1만: 0.7ms, 버퍼 439개. N = 10만: 8ms, 버퍼 3,954개. 지운 행 수에 비례한다(위 Consequences의 받아들인 위험).

- 답글의 답글, 다른 행사 부모, 자기 자신을 부모로 둔 행, `UPDATE`로 답글을 답글 밑으로 옮기기는 FK가 거절한다.
- 생성 열 `parent_is_reply`에 값을 넣으면 거절된다.
- 공백만 있는 본문, 지우지 않았는데 본문이 없는 행, 본문을 남긴 채 지운 행은 `CHECK`가 거절한다.
- 이모지 1001개는 거절되고 1000개는 통과한다(`VARCHAR(n)`이 코드포인트로 센다).
- 답글이 달린 최상위 댓글은 `DELETE`할 수 없다(FK). 그래서 실수로 행을 지워 답글이 고아가 되지 않는다.
- FK 쪽 전체 인덱스는 두지 않는다. `author_id`, `event_id`(답글 행), 부모 FK의 인덱스는 참조되는 행(`users`, `events`, 부모 댓글)을 실제로 지울 때의 FK 검사에만 쓰인다. 지금은 세 표 모두 행을 지우지 않고 상태·`deleted_at`으로만 표시한다. 행을 실제로 지우는 작업(탈퇴 정리 NSU-167, 행사 완전 삭제 NSU-97)이 생기면 그 작업이 `(author_id)`·`(event_id)`·`(parent_id)` 전체 인덱스를 함께 더한다. 없이 지우면 지울 때마다 표 전체를 읽는다.
- 25만 행에서 generic plan으로 첫 페이지·다음 페이지·답글 페이지가 모두 인덱스 범위 조회다. 다음 페이지는 `Index Cond: ROW(created_at, id) < ROW($2, $3)`이고, 자리 표시의 `EXISTS`는 살아 있는 답글 인덱스의 index-only scan이다. 같은 문장 안의 답글 수 세기는 같은 인덱스의 bitmap scan이고, `LIMIT` 안에 든 행에서만 돈다.

스레드 목록 SQL(다음 페이지. 첫 페이지는 행 비교 줄만 뺀다):

```sql
SELECT c.id, c.author_id, c.body, c.created_at, c.edited_at, c.deleted_at,
       (SELECT count(*) FROM event_comments r
         WHERE r.parent_id = c.id AND r.deleted_at IS NULL) AS reply_count   -- 자리 판정과 같은 스냅숏
FROM event_comments c
WHERE c.event_id = :eventId AND c.parent_id IS NULL
  AND (c.created_at, c.id) < (:afterAt, :afterId)
  AND (c.deleted_at IS NULL
       OR EXISTS (SELECT 1 FROM event_comments r WHERE r.parent_id = c.id AND r.deleted_at IS NULL))
ORDER BY c.created_at DESC, c.id DESC
LIMIT :size + 1;
```

스레드 목록 한 페이지의 SQL은 행사 읽기, 최상위 댓글과 답글 수(한 문장), 계정 배치, 역할별 프로필 배치 최대 2번이다. 항목 수와 관계없이 5번 이하다.

## Consequences

- 댓글 상태를 쓰는 쪽이 하나(`EventCommentStore`)라서, 다른 모듈이 댓글 테이블을 직접 바꾸지 못한다.
- 답글 1단계와 같은 행사 부모는 어떤 경로로도 깨지지 않는다.
- 이름 사본이 없어 프로필 삭제와 탈퇴에 따로 맞출 일이 없다. 대신 목록 한 페이지에 배치 쿼리가 2~3번 늘어난다.
- 댓글 쓰기·수정은 같은 사용자의 계정 상태 변경과 줄을 선다. 탈퇴 처리(NSU-167)는 `users`를 먼저 잠그는 한 규칙으로 아티스트 프로필과 댓글을 함께 다룬다.
- 머지 순서가 #245 → #254(NSU-119) → 이 작업으로 묶인다. 구현은 포트와 테스트 가짜로 먼저 하고, 두 PR이 머지되면 어댑터를 잇는다(두 PR은 2026-12-01까지 머지됐다).
- Flyway 번호는 미리 나눠 두지 않는다. 머지하는 시점의 main 최대 번호 + 1을 쓴다(2026-11-22 지휘 세션이 번호 예약을 풀었다). 처음 구현은 `V14`로 했고, main(최대 `V15`)을 받으며 `V16`으로 옮긴다. PR 머지 직전에 main 기준으로 다시 맞춘다. `outOfOrder`를 쓰지 않으므로 main보다 작은 번호로는 머지할 수 없다.

받아들인 위험:

- 관리자 삭제가 생기기 전에는 문제 댓글을 운영자가 지울 수단이 DB 직접 수정뿐이다. 그래서 후속 관리 이슈를 운영 공개 전 필수로 둔다.
- 늦게 커밋한 댓글은 이미 지나간 cursor 위치에 들어가 새로 고침해야 보인다.
- 행사가 PRIVATE이 되거나 삭제되는 순간과 겹친 댓글이 저장되거나 본문이 바뀔 수 있다. 숨은 상태라 보이지 않는다.
- 행사가 숨은 뒤에는 작성자도 목록에서 자기 댓글 id를 찾을 수 없어 지울 수 없다. 보이지 않는 댓글이고, 행사가 다시 PUBLIC이 되면 지울 수 있다. "내 댓글" 조회는 후속 관리 이슈가, 탈퇴 때의 처리는 NSU-167이 정한다.
- 표시 이름을 읽을 때마다 가져오므로, EVENT_PARTNER가 소속을 지우면 지난 댓글 전체에 담당자 이름이 보인다. 프로필 수정 화면이 저장 전에 안내한다(프론트 이슈 인수 기준, 10 §4.1).
- 답글 없이 지운 최상위 댓글은 정렬 인덱스에 남는다. 한 행사의 최신 댓글이 모두 답글 없이 지워져 있으면 첫 페이지가 그 행들을 건너뛰며 읽는다. 측정(아래 V16 절): 지운 행 1만 개에서 0.7ms, 10만 개에서 8ms(버퍼 3,954개)다. 이만큼 쌓으려면 한 사용자가 쓰고 지우기를 수만 번 해야 한다. 쓰기와 삭제가 같은 요청 한도 `COMMENT`(1시간 최대 70건)를 쓰므로, 한 계정이 지운 행 1만 개를 쌓는 데 약 12일이 걸린다. 표시할 스레드만 인덱스에 남기려면 답글 수를 부모 행에 저장해 답글마다 부모 행을 잠가야 해서, 지금은 두지 않는다. 측정값이 커지면 그때 다시 본다.
- `POST`를 다시 보내면 댓글이 하나 더 생긴다. 작성자가 지울 수 있고, 화면이 보내는 동안 버튼을 막는다.
- 정지된 작성자의 댓글은 그대로 보인다. 숨길지는 관리 기능에서 정한다.
- 자격 확인 뒤 저장 전에 작성자가 프로필을 지우면 그 댓글은 이름 없이 남는다.
- 정지·탈퇴한 사용자가 만료 전 토큰(최대 30분)으로 댓글을 읽을 수 있다.

함께 할 일(지휘 세션이 Linear·Slack에 올린다):

| 대상 | 할 일 |
|---|---|
| 후속 관리 이슈(새로 만듦) | 신고·관리자 삭제·사용자 차단. 운영 공개 전 필수. 신고할 때 본문 사본을 신고 기록에 남긴다 |
| NSU-97 | 행사를 완전 삭제할 때 `event_comments`가 `events`를 FK로 가리킨다. 댓글을 먼저 처리해야 한다 |
| NSU-167 | 탈퇴한 사용자의 댓글(본문 파기 여부)을 정한다. 탈퇴 트랜잭션은 `users`를 먼저 잠그고 `READ COMMITTED`여야 한다(위 "탈퇴·정지와 쓰기의 겹침"). 작성자로 찾는 인덱스가 그때 필요하다 |
| NSU-129 | 시연 시드 계정(아티스트, EVENT_PARTNER)은 프로필을 먼저 저장해야 댓글을 쓴다(`403 PROFILE_REQUIRED`). 시연 준비물에 이 단계를 넣는다 |
| NSU-133, NSU-165 | 처리방침에 "댓글 작성자 표시 이름(ARTIST 활동명, EVENT_PARTNER 소속 또는 담당자 이름)이 로그인 사용자에게 보인다"를 넣는다 |
| 프론트 새 이슈(이성범 님) | 댓글 화면. 입력창의 표시 이름 안내, `PROFILE_REQUIRED` 안내, 주최자 표시, 본문은 텍스트로 넣기, 긴 댓글 접기 |

## Excluded

| 뺀 것 | 이유 | 다시 볼 때 |
|---|---|---|
| 신고, 관리자 삭제, 사용자 차단 | 2026-11-22 범위 결정 | 후속 관리 이슈(운영 공개 전 필수) |
| 알림 | 범위 밖 | 알림 기능 설계 |
| 댓글 화면 | 프론트 이슈로 나눈다 | 프론트 새 이슈 |
| 수정 이력 | 쓰는 기능이 없다 | 신고 기능이 필요로 하면 |
| `POST` 멱등 키 | 중복 댓글은 작성자가 지울 수 있다 | 중복이 문제가 되면 |
| 전체 수(`totalElements`) | 페이지마다 `COUNT`가 들고 무한 스크롤에 필요 없다 | 화면이 요구하면 |
| 작성자 id(`author.id`) | 이어 갈 공개 프로필 화면이 없다(09: 다른 ARTIST는 `403`) | 프로필 공개(NSU-79) 때 필드 추가로 |
| 2단계 이상 답글 | `CMT-046`이 1단계를 권장한다 | 필요해지면 `409`를 푼다 |
| 작성자 인덱스 | 지금 쓰는 쿼리가 없다. 요청 한도(NSU-100)는 Redis로 세어 쓰지 않는다 | NSU-167 |
| 외부 공개 API(`public-api-scout`) | 외부 데이터·서비스가 필요 없는 기능이라 찾지 않았다 | - |

## Reused

| 쓴 것 | 쓰는 곳 |
|---|---|
| `EventAccess.load(eventId, userId, Operation.COMMENT)` | 행사의 존재·삭제·PUBLIC 판정(ADR event_management/04의 "id로 행사를 읽는 길은 하나", 2026-12-03 `VIEW`에서 바꿈) |
| `Event.getVisibility()`, `Event.getEventPartnerId()` | PUBLIC 확인, `isEventOwner` |
| `UserRepository.findAllByIdIn` → `UserAccountRow(id, role, status)` | 이름 조회의 역할·탈퇴 판정(추천 자격 판정의 `UserArtistAccountReader`가 이미 쓰는 메서드) |
| `IdentityVerifications.isVerifiedArtist` (#245) | `VERIFIED_ARTIST` 판정 |
| `ArtistProfiles.findByArtistIds` (NSU-119) | 활동명 배치 조회, ARTIST 프로필 확인 |
| `UuidV7Generator`(`identity/support`) | 댓글 id(행사 등록 `EventRegistrationService`와 같은 생성기) |
| `ArtistWriteAccess`의 방식(NSU-119) | `AccountWriteAccess`: 같은 `FOR SHARE` 조회를 역할과 관계없이 한다 |
| 잠금 대기 상한과 `55P03` → `503 *_BUSY` 변환(06 §11.3, 09 §5) | `COMMENT_BUSY` |
| `JdbcClient` 저장소 모양(`EventPartnerProfileRepository`) | `EventCommentStore` |
| 컨트롤러의 경로 id 정규식 검사(`INVALID_{대상}`) | `INVALID_COMMENT_ID` |
| `UserText.required`(`global/text`, NSU-119 #254) | 본문의 NUL·서로게이트 거절, 앞뒤 공백 정리, 보이는 글자 판정, 코드포인트 길이(위 "본문 규칙") |
| `ErrorCode`, `BusinessException`, ADR-007 오류 형식 | 오류 응답 |
| `@UserRequestLimit`, `RequestBudget`(`global/requestlimit`, NSU-100) | 쓰기·답글·수정·삭제의 계정별 요청 한도. 이 작업은 상수 `COMMENT(MEMORY_FALLBACK)`과 설정 두 줄(`config/user-request-limit.properties`)을 더한다 |

새로 만든 것은 둘이다.

- `AccountWriteAccess`(identity의 계정 잠금 확인): `ArtistWriteAccess`는 ARTIST만 받는다. 역할을 넓히려면 #254의 파일을 고쳐야 해서 새 파일로 둔다. identity 모듈을 처음 만든 사람은 강석윤 님이지만 기존 파일은 고치지 않는다.
- `EventPartnerProfiles`(partner/profile의 배치 읽기 입구): 기존 `EventPartnerProfileService`와 저장소는 본인 프로필 하나만 읽는다(`find(userId)`). 배치 조회가 없어 저장소에 배치 메서드 하나와 공개 입구 파일을 더한다. partner/profile을 처음 만든 사람은 김동엽(2026-11-07)이다.

## Rejected Alternatives

- **쓸 때 이름 복사**: 읽기는 단순하지만 프로필 주인의 데이터를 댓글 모듈이 사본으로 갖는다. 이름이 바뀌면 낡고, 프로필 삭제·탈퇴 뒤에도 실명이 남는다.
- **offset 페이지와 스레드 안 답글**: 무한 스크롤에서 중복·누락이 생기고 응답 크기가 답글 수에 비례한다. 00 §5도 댓글에 cursor를 요구한다.
- **평평한 스레드 순서 스트림**: 위 "목록 모양과 cursor"와 "Synthesis decision".
- **깊이 트리거, 앱만의 깊이 확인**: 위 "답글 1단계를 강제하는 방법".
- **저장한 답글 수 카운터**: 동시 답글이 카운터 행을 두고 다투고, 지우기·숨기기와 어긋날 수 있다. 계산하는 값이 인덱스 하나로 충분하다.
- **쓰기 자격 확인에 잠금을 두지 않음**: 위 "탈퇴·정지와 쓰기의 겹침".

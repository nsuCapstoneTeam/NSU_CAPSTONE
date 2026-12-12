# ADR: 자유게시판 게시글 작성과 작성자 삭제

- 상태: **Proposed** (PR 리뷰에서 확정)
- 결정일: **2026-12-07** (NSU-52 설계 세션, 김동엽). 설계 후보는 pstack architect로 두 개를 만들어 교차 심판(Codex)으로 골랐다(아래 "Synthesis decision")
- 관련: [14 게시판 API](../../api/14_board_posts.md), [00 공통 규칙 §4·§6·§8·§10.1·§12](../../api/00_conventions.md), [03 행사 API §5.3.1·§5.6·§9](../../api/03_events.md), [10 행사 댓글 API §2·§4.1·§7·§8](../../api/10_event_comments.md), [ADR event_comments/00 결정 1·2·4·5·6·8·10](../event_comments/00_public_event_comments.md), [ADR event_management/03 등록 멱등 키](../event_management/03_event_registration_idempotency_key.md), [ADR user_request_limit/00](../user_request_limit/00_per_account_request_limits.md), [ADR request_body_limit/00](../request_body_limit/00_request_body_size_limit.md), [ADR logging/00](../logging/00_structured_logs_and_request_id.md), [ADR artist_profile/00 결정 12·13](../artist_profile/00_artist_profile_api.md), [ADR demo_environment/00](../demo_environment/00_demo_signup_screen_and_notices.md), SSOT `BOARD-141`·`CMT-045`(게시글에 준용)·`SEC-118`·`SEC-120`(v1.17.1 최종 승인. 현재 v1.31 초안에서도 본문이 같다)·`AUTH-162`(v1.25 초안)·`LEGAL-137`, NSU-59, NSU-220, NSU-167
- 선행 PR: 없다. 댓글(NSU-128), 계정별 요청 한도(NSU-100), 실명 본인확인(NSU-105)은 이미 main에 있다(2026-12-07 `317095aa` 기준)

---

## Decision

자유게시판에 게시글 작성과 작성자 본인 삭제를 둔다. 새 모듈 `board`가 새 테이블 `board_posts`를 혼자 쓴다. 댓글과 게시판이 함께 쓰는 작성자 규칙은 새 모듈 `community.author`로 옮긴다.

1. **범위**: 작성(`POST /api/v1/board-posts`)과 작성자 본인 삭제(`DELETE /api/v1/board-posts/{postId}`)다. 목록·상세는 NSU-59, 수정·신고는 NSU-220이 한다(2026-12-07 사용자 결정. 2026-12-12 사용자 결정으로 신고 API는 NSU-193이 만들고, NSU-220은 신고 처리 절차만 둔다). 관리자 삭제와 사용자 차단은 관리 기능 후속 이슈가 한다.
2. **쓰기 자격**: 댓글(`CMT-045`, 10 §2)과 같다(2026-12-07 사용자 결정). 계정이 `ACTIVE`이고, ARTIST면 `VERIFIED_ARTIST`이고, 자기 프로필이 있어야 한다. 작성마다 저장과 같은 트랜잭션에서 호출자의 `users` 행을 `FOR SHARE`로 잠그며 DB로 확인한다. 실패하면 `403 ACCESS_DENIED`·`403 IDENTITY_VERIFICATION_REQUIRED`·`403 PROFILE_REQUIRED`다. 삭제는 자격을 보지 않는다.
3. **내용**: 분류 `category`(`RECRUITMENT` 모집, `FREE` 자유)는 필수다. 두 역할(ARTIST, EVENT_PARTNER) 모두 두 분류에 쓴다(`BOARD-141`은 게시판을 아티스트와 행사 관계자가 자유롭게 모집·교류하는 공간으로 정한다). 분류와 길이 상한은 SSOT가 정하지 않아, 프론트 체험 화면의 분류와 `maxLength`를 따라 이 설계 세션이 정했다. 사람 확인은 PR 리뷰에서 받는다. 제목은 한 줄 1~100자, 본문은 여러 줄 1~3000자다(코드포인트). 세 필드는 JSON 문자열만 받는다. 서버는 앞뒤 공백과 줄바꿈만 정리하고, HTML로 바꾸거나 이스케이프하지 않는다.
4. **중복 제출**: `Idempotency-Key` 헤더를 필수로 받는다. 규칙은 03 §5.3.1(00 §8)과 같고 키는 작성자마다 따로다. 같은 키에 같은 내용이면 같은 글(`201`), 다른 내용이면 `422 IDEMPOTENCY_KEY_REUSED`, 그 글을 지웠으면 `404 BOARD_POST_NOT_FOUND`다. DB가 `(author_id, idempotency_key)` 유니크로 중복을 막는다. 다른 내용의 `422`는 본문에 같은 키로 저장된 글의 `id`(`postId`)를 담는다(2026-12-07 사용자 결정, 설계 확인 리뷰 뒤 바뀐 결정. 아래 "`422`에 글 id를 담는 것").
5. **삭제**: 행을 남기고 `deleted_at`을 채우며, 제목·본문·내용 해시를 바로 비운다(댓글 결정 2·8 선례). 작성자는 계정 상태와 관계없이 언제든 지우고, 다시 지워도 `204`다. 작성자가 아닌 사람에게는 지운 글이 `404`, 지우지 않은 글이 `403 ACCESS_DENIED`다.
6. **작성자 표시**: 이름을 글에 복사하지 않고, 읽을 때 프로필에서 가져온다(댓글 결정 6과 같다). 응답은 `author{role, name}`이다. 탈퇴했거나 프로필이 없으면 `name: null`이다. 작성자 id는 주지 않는다.
7. **동시성**: 작성과 삭제는 각각 `READ COMMITTED` 트랜잭션 하나다. 첫 문장 `SET LOCAL lock_timeout = '3s'`로 잠금 하나를 3초까지만 기다리고, 넘으면 `503 BOARD_POST_BUSY`다. 작성은 `users`(`FOR SHARE`) → `board_posts`(`INSERT … ON CONFLICT DO NOTHING`) 순서로 잠근다.
8. **요청 한도**: 작성과 삭제가 새 한도 `BOARD_POST`(`MEMORY_FALLBACK`)를 함께 쓴다. 연달아 5건, 그 뒤 2분마다 1건(1시간 최대 35건)이다. 측정값이 아닌 설정값이다.
9. **모듈 경계**: `board.application`의 공개 Java 타입은 `BoardPosts`, `BoardPostView`, `BoardCategory`, `PostSubmission`, `BoardPostKeyReusedException` 다섯이다(마지막은 2026-12-07 `422`의 `postId` 결정으로 더했다). 작성자 규칙은 `community.author`의 `CommunityAuthors`가 갖고, 공개 타입은 `CommunityAuthors`, `AuthorDisplay` 둘이다. 댓글의 package-private 작성자 파일 6개를 이리로 옮겨 합친다. 댓글의 공개 타입(event_comments/00 결정 10의 셋)은 그대로다. 패키지마다 `PublicSurfaceTest`가 공개 타입 목록을 고정한다.
10. **새 오류 코드**: `400 INVALID_BOARD_POST_ID`, `404 BOARD_POST_NOT_FOUND`, `503 BOARD_POST_BUSY`. 댓글의 `INVALID_COMMENT_ID`·`COMMENT_NOT_FOUND`·`COMMENT_BUSY`와 같은 모양이다. NSU-59는 앞의 둘을 그대로 쓴다.

## Context

- SSOT `BOARD-141`(v1.1, 2026-09-17 Slack 회의 결정)은 자유게시판을 MVP에 넣는다. 최소 기능은 "자유 모집 게시글 등록, 게시글 목록 조회, 게시글 상세 조회"다. 작성 자격, 분류, 길이, 수정·삭제, 신고는 정하지 않았다. 게시판은 AI 추천과 따로 동작한다.
- NSU-52의 AC는 "사용자가 모집 게시글을 작성할 수 있다"이고, 작업 범위는 "게시글 작성 API, 작성자 정보 연결"이다. 목록·상세는 NSU-59가 맡는다.
- 서버에는 게시판 코드가 없다. 프론트에는 서버에 연결하지 않은 체험 화면(`frontend/src/features/board/`)이 있다.
  - 분류(모집·자유), 제목(`maxLength` 100), 본문(`maxLength` 3000)을 받는다. 본인 글에는 수정·삭제 버튼이 있다.
  - 지금은 내용을 브라우저에 저장한다. 그래서 처리방침 9번이 "같은 브라우저를 쓰는 사람에게 보일 수 있다"고 알린다(ADR demo_environment/00).
- 작성 자격의 재료는 댓글과 같다.
  - 계정 상태는 토큰에 없다. Access Token이 30분이라 정지된 계정의 토큰도 그동안 살아 있다.
  - `VERIFIED_ARTIST`는 본인확인 기록(08)을, 프로필 유무는 아티스트 프로필(09)과 EVENT_PARTNER 프로필(05)을 DB로 읽어야 안다.
  - 댓글(NSU-128)이 이 판정과 작성자 이름 조회를 `comment.application` 안의 package-private 파일 6개(`CommentWriters`, `AccountCommentWriters`, `Writer`, `AuthorNames`, `ProfileAuthorNames`, `AuthorName`)로 만들었다. 게시판이 같은 규칙을 쓰려면 이 코드가 댓글 모듈 밖으로 나와야 한다.
- 행사 등록은 응답이 끊겨 다시 보낸 요청이 행사를 하나 더 만들지 않도록 멱등 키를 받는다(03 §5.3.1, ADR event_management/03). 00 §8(149행)은 다른 생성 API가 멱등 키를 받으면 같은 헤더·값 형식과 `400`·`422` 규칙을 따르게 했다. 댓글은 멱등 키를 받지 않는다(event_comments/00 Excluded: 중복 댓글은 작성자가 지울 수 있다).
- 로그인한 사용자의 쓰기 API는 계정별 요청 한도를 받는다(ADR user_request_limit/00, 00 §8 150행). 커버리지 테스트가 쓰기 핸들러마다 한도 애너테이션을 요구한다. 게시판 한도는 아직 없다.
- 다음 이슈가 이 결정 위에 선다.
  - NSU-59(목록·상세): 같은 응답 모양과 부분 인덱스를 쓰고, 작성 `201`에 `Location`을 더한다.
  - NSU-220(수정·신고): 작성자 판정, 지운 글의 처리, 내용 해시를 쓴다.
  - NSU-167(탈퇴): 탈퇴한 작성자의 글을 정한다. (2026-12-12 결정: 삭제 처리하고 제목·본문·내용 해시를 비운다. [authentication/02](../authentication/02_account_withdrawal.md) D4)
- 지휘 세션은 2026-12-12~12-25 외부 공개를 근거로 작성자 삭제를 이 작업에 넣기를 권했고, 사용자가 받아들였다(2026-12-07).

## Rationale

### 중복 제출을 막는 방법

| 관점 | 채택: 멱등 키 필수 + `(author_id, idempotency_key)` 유니크 | 같은 내용이면 10분 동안 같은 글 + 작성자별 advisory 잠금(후보 1) | 막지 않음(댓글처럼) |
|---|---|---|---|
| 정확성 | 다시 보낸 요청은 같은 글이 된다. 일부러 같은 내용을 다시 올린 글은 새 키라 따로 저장된다. 동시 요청도 DB 유니크가 막는다 | 10분 안에 일부러 다시 올린 같은 글이 합쳐지고, 10분 뒤에 다시 보낸 요청은 중복이 된다. 격리 수준을 못 박지 않아 `REPEATABLE READ`에서는 중복이 들어갈 수 있다(심판 B 결함 1·2) | 응답이 끊겨 다시 보내면 글이 하나 더 생긴다 |
| 보안 | 키는 작성자마다 따로라 다른 사람의 키와 섞이지 않는다 | 차이 없음 | 차이 없음 |
| 성능 | `INSERT` 한 문장. 충돌할 때만 다시 읽기 1번 | 작성마다 advisory 잠금과 최근 글 조회 | `INSERT` 한 문장 |
| 메모리 | 유니크 인덱스(20만 행에 12MB)와 해시 열 | 최근 글 조회용 인덱스 | 없다 |
| 확장성 | 서버가 여러 대여도 DB 제약 하나로 같다 | 잠금도 DB라 같다 | 차이 없음 |
| 운영 부담 | 차이 없음 | "10분"이라는 정책 값을 관리한다 | 중복 글을 지워 달라는 요청을 받는다 |
| 사용자 경험 | 화면이 키를 만들어 보낸다(03 §5.3.1과 같은 화면 규칙). 다시 보내기가 안전해 자동 재시도를 할 수 있다 | 같은 모집 글을 일부러 다시 올리면 합쳐져 사라진 것처럼 보인다 | 끊긴 뒤 다시 누르면 같은 글이 둘 보인다 |
| 구현량 | 헤더 검사, 해시, 충돌 분기 | 잠금, 조회, 시간 창 계산 | 가장 작다 |
| 개인정보·법 | 글을 지우면 해시도 지운다(결정 5) | 차이 없음 | 차이 없음 |

- 댓글이 멱등 키를 받지 않은 이유는 "중복 댓글은 작성자가 지울 수 있다"였다. 게시글은 길고(3000자) 목록에서 한 줄을 차지해, 같은 글이 둘 보이는 비용이 크다. 삭제가 생겨도 다시 보내기를 안전하게 하는 쪽을 고른다.
- 키가 없는 요청은 `400`이다. 키를 선택으로 두면 키를 빠뜨린 클라이언트가 조용히 중복을 만든다(03 §5.3.1과 같다).

### 트랜잭션 모양

| 관점 | 채택: `READ COMMITTED` 한 트랜잭션, `ON CONFLICT DO NOTHING` 뒤 같은 트랜잭션에서 다시 읽기 | 행사 등록처럼 트랜잭션을 나눔 | 먼저 읽고 없으면 `INSERT` |
|---|---|---|---|
| 정확성 | 자격 확인(`users` `FOR SHARE`)과 저장이 한 트랜잭션이라 그 사이에 계정이 바뀌지 않는다. 같은 키가 처리 중이면 `INSERT`가 앞 트랜잭션을 기다렸다가 0행을 받고, 다음 문장이 앞 트랜잭션이 커밋한 행을 읽는다 | 자격 확인과 저장 사이에 탈퇴가 끼어들 수 있다 | 동시에 온 두 요청이 모두 "없음"을 보고, 한쪽이 유니크 위반(`23505`)으로 `500`이 된다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 문장 3~4개, 연결 1개 | 트랜잭션 2개 | 채택과 같다. 충돌하면 예외를 처리한다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 차이 없음 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 동시 요청 하나가 `500`을 받는다 |
| 구현량 | 격리 수준을 메서드에 적는다 | 트랜잭션 경계가 둘이다 | 예외 변환이 필요하다 |
| 개인정보·법 | 차이 없음 | 차이 없음 | 차이 없음 |

- `@Transactional(isolation = READ_COMMITTED)`를 메서드에 적는다. 더 높은 격리 수준에서는 앞 트랜잭션이 커밋한 행이 이 트랜잭션의 스냅숏 밖이라, 다시 읽기가 그 행을 보지 못하거나 직렬화 오류가 난다. 기본 격리 수준이 바뀌어도 이 메서드가 깨지지 않게 하려는 것이다.
- `ON CONFLICT`는 제약 이름(`uk_board_posts_author_idempotency_key`)으로 적는다. 열 목록으로 적으면 같은 열의 다른 인덱스가 생겼을 때 대상이 모호해진다.

### 작성자 규칙을 두는 곳

| 관점 | 채택: 새 모듈 `community.author`로 옮겨 합침 | 게시판에 복제 | 댓글 모듈의 공개 타입으로 내놓음 |
|---|---|---|---|
| 정확성 | 규칙이 한 곳이라 댓글과 게시판의 자격·이름 규칙이 어긋날 수 없다 | 두 사본이 따로 바뀌어 어긋난다 | 한 곳이다 |
| 보안 | 탈퇴한 작성자의 이름을 숨기는 규칙(10 §4.1)이 한 곳에 있다 | 한쪽만 고치면 이름이 드러난다 | 한 곳이다 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 신고(NSU-220)와 탈퇴(NSU-167)가 같은 입구를 쓴다 | 사본이 늘어난다 | 게시판이 댓글 모듈에 매인다 |
| 운영 부담 | 차이 없음 | 규칙을 바꿀 때 두 곳을 고친다 | 차이 없음 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 파일 이동과 합치기, 댓글 호출부 수정, 공개 표면 테스트 | 파일 복사 | 댓글 공개 타입이 늘어 event_comments/00 결정 10이 깨진다 |
| 개인정보·법 | 보안 행과 같다 | 보안 행과 같다 | 차이 없음 |

- 옮기면서 합친다. 포트 두 개(`CommentWriters`, `AuthorNames`)는 구현이 하나뿐이고 시험 가짜도 없다(2026-12-07 `backend/src/test` 검색). `AccountCommentWriters`와 `ProfileAuthorNames`의 본문은 `CommunityAuthors`의 두 메서드가 된다. `AuthorName`은 공개 `AuthorDisplay`가 된다. `Writer`는 반환값이 없어져 쓰지 않는다.
- `requireWriter`는 반환값이 없다. 후보 2의 증거 타입(`CommunityAuthor`)은 생성자를 감춰도 앞 트랜잭션에서 받은 객체를 다음 트랜잭션에 넘길 수 있어, "이 트랜잭션에서 확인했다"를 보장하지 못한다(심판 A 결함 3). 보장은 `@Transactional(propagation = MANDATORY)`와, 확인과 저장을 한 트랜잭션에서 하는 `BoardPosts.create`에서 나온다.
- `displayOf`도 `MANDATORY`다. 댓글 목록은 읽기 전용 `REPEATABLE READ` 트랜잭션 하나에서 행사 판정부터 이름까지 같은 시점을 읽어야 한다(event_comments/00 결정 5). 호출자의 트랜잭션 밖에서 부르면 바로 실패하게 한다.
- 옮겨도 댓글의 동작은 그대로다. `author.isEventOwner`는 댓글이 계속 계산하고, 탈퇴한 작성자의 `name: null`과 삭제가 자격을 보지 않는 규칙도 같다. 댓글 통합 테스트는 기대값을 바꾸지 않고 통과해야 한다(14 §10).

### 삭제 모양

| 관점 | 채택: 행을 남기고 내용·해시를 비움(댓글 선례) | 행을 지움(`DELETE`) | 행과 내용을 남김(행사 선례) |
|---|---|---|---|
| 정확성 | 지운 글의 키로 다시 보낸 작성이 지운 글을 알아보고 `404`다(03 §5.6). 다시 지워도 `204`다 | 키가 함께 사라져, 다시 보낸 작성이 지운 글을 되살린다 | 채택과 같다 |
| 보안 | 작성자가 아닌 사람에게 지운 글은 `404`다 | 차이 없음 | 차이 없음 |
| 성능 | 지운 행은 부분 인덱스(`WHERE deleted_at IS NULL`)에 없어 목록이 건너뛰지 않는다 | 행이 없다 | 채택과 같다 |
| 메모리 | 지운 행에는 id·작성자·분류·시각·키만 남는다 | 없다 | 내용 전체가 남는다 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 지운 행의 보관 기간은 NSU-167과 관리 후속 이슈가 정한다 | 차이 없음 | 내용의 파기 시점을 따로 정해야 한다 |
| 사용자 경험 | 차이 없음 | 다시 보낸 작성이 지운 글을 되살린다 | 차이 없음 |
| 구현량 | `UPDATE` 한 문장, 0행이면 판정 조회 | `DELETE` 한 문장 | `UPDATE` 한 문장 |
| 개인정보·법 | 지우는 즉시 내용이 사라진다(개인정보보호법 §36 삭제 요구, `SEC-120`) | 채택과 같다 | 지운 글의 내용이 남는다 |

- 검사 순서는 댓글(10 §7.1)과 같다. 행이 없으면 `404`다. 작성자면 이미 지웠어도 `204`다. 작성자가 아니면 지운 글은 `404`, 지우지 않은 글은 `403`이다. 작성자는 언제든 지울 수 있고, 다른 사람은 지운 글이 있었는지 알 수 없다.
- 삭제는 계정 상태와 프로필을 보지 않고 `users` 행도 잠그지 않는다. 자기 글을 지우는 요구를 막지 않기 위해서다(10 §2와 같다).
- 삭제 `UPDATE`는 `id`, `author_id`, `deleted_at IS NULL`을 함께 조건으로 건다. 작성자가 아닌 사람의 삭제는 조건이 맞지 않아 그 행을 잠그지도 잠금을 기다리지도 않는다.

### 쓰기 자격 (2026-12-07 사용자 결정)

| 관점 | 채택: 댓글과 같게 | 본인확인 전 아티스트도 허용 |
|---|---|---|
| 정확성 | 댓글과 한 규칙(`requireWriter`)을 쓴다 | 게시판만의 규칙이 생긴다 |
| 보안 | 본인확인한 아티스트만 글을 올려, 다른 사람을 사칭한 모집 글을 줄인다 | 본인확인 전 계정이 모집 글을 올린다 |
| 성능 | 본인확인 조회 1번 | 조회가 하나 적다 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 차이 없음 | 사칭 신고가 늘 수 있다 |
| 사용자 경험 | 본인확인 전 아티스트는 글을 쓰지 못하고, 화면이 본인확인으로 안내한다 | 가입 직후 바로 쓴다 |
| 구현량 | 가장 작다(재사용) | 분기가 하나 는다 |
| 개인정보·법 | 차이 없음 | 차이 없음 |

- `BOARD-141`은 작성 자격을 정하지 않았다. 지휘 세션이 두 선택지를 올렸고, 사용자가 댓글과 같게 정했다.

### 작성자 삭제를 이 작업에 넣는 것 (2026-12-07 사용자 결정)

| 관점 | 채택: 작성과 함께 작성자 삭제 | 작성만 하고 삭제는 후속 이슈 | MVP 밖 |
|---|---|---|---|
| 정확성 | 체험 화면의 삭제 버튼이 서버에서도 동작한다 | 서버에 연결할 때 삭제 버튼을 숨긴다 | 후속과 같다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 잘못 올린 글은 작성자가 지운다 | 지우려면 운영자가 DB를 고친다 | 후속과 같다 |
| 사용자 경험 | 연락처 같은 개인정보를 실수로 올려도 바로 지운다 | 지울 수 없다 | 후속과 같다 |
| 구현량 | 엔드포인트 하나, NSU-59에서 당겨 온 오류 코드 둘 | 가장 작다 | 가장 작다 |
| 개인정보·법 | 정보주체의 삭제 요구(개인정보보호법 §36)에 바로 응한다 | 외부 공개(12-12~12-25) 동안 삭제 요구를 운영자가 손으로 처리한다 | 후속과 같다 |

- 수정과 신고는 NSU-220이 한다(신고 API는 2026-12-12부터 NSU-193). 그 전에는 화면이 수정 버튼을 숨긴다.

### `422`에 글 id를 담는 것 (2026-12-07 사용자 결정)

`422 IDEMPOTENCY_KEY_REUSED` 본문에 `code`·`message`와 함께 저장된 글의 `id`(`postId`)를 담는다. 첫 `201`을 잃은 작성자가 다른 내용으로 같은 키를 보내 `422`를 받아도, 목록(NSU-59) 없이 그 글을 지울 수 있게 하기 위해서다.

설계 확인 리뷰에서 같은 종류의 지적(응답을 잃은 뒤 글 id를 되찾는 경로)이 세 번 나왔다. 화면 규칙(14 §5 재전송 본문)으로 `422`가 나오지 않게 했지만, 화면 규칙에 기대는 한 규칙을 어긴 클라이언트에서 같은 문제가 남는다. 서버가 id를 주면 화면과 관계없이 닫힌다.

| 관점 | 채택: `422` 본문에 `postId` | 받아들일 위험으로 둠 | 지금은 넣지 않고 화면 연결을 NSU-59 뒤로 고정 | `Location` 헤더 |
|---|---|---|---|---|
| 정확성 | 같은 키의 글 id를 늘 돌려준다 | 규칙을 어긴 화면은 목록 전까지 id를 얻지 못한다 | 목록에서 찾지만, 같은 분류·제목의 글이 여럿이면 어느 글인지 고르기 어렵다 | 채택과 같다 |
| 보안·개인정보 | 키가 작성자마다 따로라 자기 글 id만 간다. 제목·본문은 넣지 않는다 | 차이 없음 | 차이 없음 | 채택과 같다 |
| 성능 | 추가 조회 0번. `ON CONFLICT` 뒤 다시 읽은 `PostWrite.Existing`이 이미 그 글을 담는다 | 차이 없음 | 차이 없음 | 채택과 같다 |
| 사용자 경험 | "이미 저장된 글" 안내와 [삭제]를 바로 보인다 | 목록으로 보내 찾게 한다 | 목록으로 보내 찾게 한다 | 상세 GET이 NSU-59 전에는 없어 가리킬 곳이 없다 |
| 운영 부담 | 00 §8에 `code`별 추가 필드 규칙 한 줄 | 없음 | NSU-59 AC와 화면 연결 순서를 묶어 관리한다 | 헤더 읽기를 화면에 따로 둔다 |
| 확장성·메모리 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 이 예외 전용 응답 하나 | 가장 작다 | 작다 | 작다 |

- 구현은 다른 오류 응답의 모양을 바꾸지 않는다. `global/exception`의 `ErrorResponse`(`{code, message}`)와 `GlobalExceptionHandler`를 그대로 두고, `BusinessException`을 잇는 게시판 전용 예외가 `postId`를 들고, 게시판 컨트롤러의 `@ExceptionHandler`가 전용 응답 record를 낸다. 컨트롤러 안의 처리기는 `@RestControllerAdvice`보다 먼저 고른다. `postId` 키를 `null`로 내보내는 응답은 없다.
- 그래도 `ErrorResponse.java`(강석윤 님 파일)를 고쳐야 하면 PR 특이사항에 `ErrorCode.java`와 함께 적는다.
- 정지된 작성자는 쓰기 자격 `403`이 `422`보다 먼저라 id를 받지 못한다(받아들인 위험).
- 이 결정은 설계 리뷰 한도를 다 쓴 뒤 정했다. 설계 리뷰 없이 PR 리뷰에서 확인한다.

### 요청 한도

| 관점 | 채택: 새 한도 `BOARD_POST`(5건, 2분마다 1건)를 작성·삭제가 함께 씀 | 댓글 한도 `COMMENT`를 함께 씀 | 작성·삭제 한도를 나눔 |
|---|---|---|---|
| 정확성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 보안 | 계정 하나가 1시간에 35건까지 쓴다 | 게시글만으로 1시간 70건이라 목록을 쉽게 덮는다 | 작성 35건에 삭제가 따로 붙는다 |
| 성능 | 연달아 5건은 연결 풀(10)보다 작다 | 연달아 10건 | 채택과 같다 |
| 메모리 | Redis 키가 계정마다 하나 는다 | 늘지 않는다 | 둘 는다 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 설정 2줄 | 없다 | 설정 4줄 |
| 사용자 경험 | 자동 재시도 3번을 다 써도 글 하나에 4회라 연달아 5건 안이다. 지우고 다시 쓰기는 2회다 | 게시글을 쓰면 댓글 한도가 줄어 서로 막는다 | 채택과 같다 |
| 구현량 | 상수 1개, 설정 2줄, 시험 기본값 | 애너테이션만 | 상수 2개, 설정 4줄 |
| 개인정보·법 | 차이 없음 | 차이 없음 | 차이 없음 |

- 장애 동작은 `MEMORY_FALLBACK`이다. 게시글은 PostgreSQL에만 쓰므로, Redis가 없을 때 막을 이유가 없다(ADR user_request_limit/00 Rationale 6의 행사·프로필·댓글과 같다).
- 1시간 최대 35건은 `EVENT_REGISTRATION`(25건)과 `COMMENT`(70건) 사이다. 연달아 5건은 `EVENT_REGISTRATION`과 같다. 글은 댓글보다 길고 드물게 쓰지만, 수정이 없는 동안은 지우고 다시 쓴다.

### 검사 순서

- 키 `400`은 쓰기 자격 `403`보다 앞이다. 키는 핸들러가, 쓰기 자격은 서비스가 본다. ADR user_request_limit/00 §3의 순서(핸들러의 경로·헤더·본문 검증 `400` → 서비스의 판정)와 같다. 10 §7.1은 경로 id `400`을 쓰기 자격 `403`보다 앞에 두고, 03 §9도 키를 컨트롤러에서 검사한다. 키 형식은 다른 사람의 글이 있는지 드러내지 않는다. 심판은 키 `400`을 자격 `403` 뒤로 미루자고 했지만 받지 않았다(아래 "Synthesis decision").
- 내용 `400`은 쓰기 자격 `403` 뒤다. 내용은 서비스가 쓰기 자격을 확인한 뒤 검사한다. 정지된 사용자가 틀린 내용을 보내도 `403`이다(10 §7.1과 같다).
- 같은 키의 지운 글 `404`와 다른 내용 `422`는 내용 `400` 뒤다. 정리한 내용으로 `INSERT`를 해야 같은 키의 글을 찾기 때문이다.
- 같은 키로 다시 보낸 작성도 쓰기 자격과 내용을 다시 본다. 처음 요청이 글을 저장한 뒤 계정이 정지됐으면 글이 있어도 `403 ACCESS_DENIED`이고, 정지가 풀린 뒤 같은 키로 보내면 `201`과 그 글이다.
- `413`은 검사 순서에 적지 않는다(00 §12).

### 글자 규칙

- 제목은 정리하기 전에 제어 문자(`Cc`: `LF`·`CR`·`TAB`·DEL·C1 포함)나 줄·문단 구분자(U+2028, U+2029)가 하나라도 있으면 거절한다. 두 구분자는 `Cc`가 아니지만 화면에 따라 줄을 바꾸므로 한 줄 규칙에 넣는다. 그다음 `UserText.required(value, 100)`을 쓴다. 정리 전에 보는 이유는 `CommentBody`와 같다. 탭·줄바꿈·세로 탭·폼 피드는 공백이기도 해서, 정리 뒤에 보면 앞뒤에 있던 것이 조용히 지워진다. "제목에는 제어 문자를 넣을 수 없다"를 예외 없이 지키려는 것이다.
- 본문은 `CRLF`·`CR`을 `LF`로 바꾸고, `LF`·`TAB` 밖의 제어 문자를 거절한 뒤 `UserText.required(value, 3000)`을 쓴다. 이 세 단계는 `CommentBody`가 이미 하는 일이다. 그래서 `UserText.requiredMultiline(value, max)`로 올리고 `CommentBody`가 1000으로 위임한다.
- 길이는 코드포인트로 센다(`UserText`, 05 §2). 가장 긴 제목과 본문을 모두 `\u` 이스케이프로 보내도 요청 본문은 약 37KB라 본문 상한 64KiB(00 §12) 안이다(14 §3). 체험 화면의 `maxLength`(100, 3000)는 UTF-16 단위로 세므로 서버보다 엄격하다. 화면이 보낸 값은 서버가 받는다.
- 세 필드는 JSON 문자열만 받는다. Jackson은 기본으로 숫자·불리언을 문자열로 바꿔 받는다(`"title": 123` → `"123"`). 이를 막는 `JsonStringOnlyDeserializer`(공연 가능 일정, NSU-120)를 `global/web`으로 옮겨 공개하고 두 곳이 쓴다. 문자열이 아니면 본문을 인자로 바꾸는 단계의 `400` `ProblemDetail`이다.
- 분류는 DTO에서 `String`으로 받고 모듈 안에서 `BoardCategory`로 바꾼다. enum으로 받으면 모르는 값이 인자 변환 단계의 `ProblemDetail`이 되어 쓰기 자격 `403`보다 앞에 온다. OpenAPI에는 `@Schema(implementation = BoardCategory.class)`로 값 목록을 보인다(00 §10.1).
- 서버는 HTML 이스케이프를 하지 않는다. 저장값은 정리한 원문이고, 화면이 텍스트 노드로 넣는다(10과 같다).

### 내용 해시

- `request_hash`는 정리한 내용으로 만든 SHA-256 hex다. 입력은 `"v1"`, `category`, `title`, `body`를 NUL로 이은 문자열이다. NUL은 `UserText`가 거절하므로 필드 경계가 모호하지 않다. `v1`은 나중에 입력 규칙이 바뀔 때 이전 해시와 구별하려는 표시다.
- 해시는 작성할 때 한 번만 쓴다. NSU-220의 수정은 해시를 바꾸지 않는다. 같은 키로 다시 보낸 요청은 처음 보낸 내용과 비교하기 때문이다(03 §5.3.1의 "지금의 행사"와 같다).
- 지울 때 해시도 비운다. 지운 글의 키로 다시 보낸 요청은 비교 없이 `404`라 해시를 쓰지 않는다. 짧은 제목·본문은 해시에서 거꾸로 맞힐 수 있어, 남겨 두면 지운 내용의 흔적이 된다.
- 내용을 해시 없이 직접 비교하지 않는다. 수정(NSU-220)이 생기면 저장된 내용이 처음 보낸 내용과 달라지기 때문이다.

### 작성자 표시

- 규칙은 10 §4.1과 같고 같은 코드(`CommunityAuthors.displayOf`)가 계산한다. ARTIST는 활동명, EVENT_PARTNER는 소속이 있으면 소속, 없으면 담당자 이름이다. 탈퇴했거나 프로필이 없으면 `null`이다.
- 이 작업의 응답(작성 `201`)은 작성자 본인에게만 간다. 다른 사람에게 이름이 보이는 것은 NSU-59의 목록·상세부터다. 그때 처리방침의 표시 이름 항목(NSU-133, NSU-165)에 게시글을 더한다.

## Synthesis decision

pstack architect로 구조가 다른 후보 두 개를 만들어 골랐다(라우터 2.2절, Linear priority High). 두 후보는 같은 모델(Opus high)이고 관점만 달랐다.

| 후보 | 관점 | 모양 |
|---|---|---|
| 1 | 공개 인터페이스를 가장 작게 | 멱등 키 없이 "10분 안 같은 내용이면 같은 글"과 작성자별 advisory 잠금, top-level `author` 모듈 |
| 2 | 데이터 모델과 소유권 먼저 | 멱등 키 필수와 `(author_id, idempotency_key)` 유니크, `READ COMMITTED` 한 트랜잭션 + `ON CONFLICT`, 공용 모듈 `community.author`, 증거 타입 `CommunityAuthor` |

- **교차 심판: Codex**(`gpt-6.2-astra` high, `arena-judge.sh` exit 0). 후보를 A(후보 2)·B(후보 1)로만 보고 심판했다.
- 판정: A 24점, B 21점(30점 만점). 기준별로 권한·검사 순서 4:4, 계약 완결성 4:3, 데이터 모델·소유권 5:4, 모듈 경계 3:4, 단순성·테스트 4:3, 운영·보안 4:3이다. 설계 세션의 채점(A 27, B 25)도 같은 base를 골랐다.
- 심판이 Codex였으므로 설계 리뷰(`/grill-done`)는 구조를 확정으로 보고 구체적 결함만 본다(라우터 2.2절).
- Base는 후보 2다. 후보 1에서 옮긴 것과 심판이 찾은 결함의 수정은 다음과 같다.

| # | 바꾼 것 | 출처 |
|---|---|---|
| G1 | `requireWriter`가 값을 돌려주지 않는다. 증거 타입 `CommunityAuthor`를 뺀다(위 "작성자 규칙을 두는 곳") | 후보 1, 심판 A 결함 3 |
| G2 | 패키지마다 `PublicSurfaceTest`(music 선례): `board.application` 4개, `community.author` 2개, `comment.application` 3개. presentation은 검사하지 않는다 | 후보 1, 심판 B 결함 3 |
| F1 | 검사 순서표에서 `413`을 뺀다(00 §12) | 심판(두 후보 공통) |
| F2 | 세 필드를 JSON 문자열로만 받는다(위 "글자 규칙") | 심판(두 후보 공통) |
| F3 | 분류 값 목록은 `BoardCategory` 하나에 둔다. OpenAPI는 `@Schema(implementation = …)`로, SQL `CHECK`는 스키마 테스트로 묶는다 | 심판(두 후보 공통) |
| F4 | `500`·응답 없음은 저장 여부를 모르니 같은 키·같은 본문으로 다시 보낸다. 계약은 "잠금 하나당 3초"만 보장한다. `request_hash`는 행사 등록(V6)과 같은 hex 64자 `VARCHAR(64)`다 | 심판 A 결함 2·3 |
| F5 | 필수 헤더를 `@Parameter(required = true)`로 문서에 표시한다(`EventController` 선례) | 심판 A 결함 1 |

grill에서 더 바꾼 것:

| # | 바꾼 것 | 이유 |
|---|---|---|
| R1 | 작성자 삭제를 넣는다(`DELETE`, 소프트 삭제) | 2026-12-07 사용자 결정 |
| R2 | `title`·`body`·`request_hash`를 비울 수 있게 하고, `ck_board_posts_deleted_content`로 삭제 여부와 짝짓는다 | 지운 글의 내용을 바로 비운다(댓글 V16의 `ck_event_comments_deleted_body`와 같은 생각) |
| R3 | 두 목록 인덱스를 `WHERE deleted_at IS NULL` 부분 인덱스로 둔다 | 지운 글이 NSU-59 목록의 범위 조회에 끼지 않는다 |
| R4 | 지울 때 `request_hash`도 비운다 | 위 "내용 해시". 처음 지시("삭제 뒤에도 해시를 남긴다")에서 바꿨다. 지운 글의 키는 해시 없이 `deleted_at`으로 `404`를 정한다 |
| R5 | 삭제 검사 순서를 댓글(10 §7.1)과 같게 한다 | 위 "삭제 모양" |
| R6 | 작성과 삭제가 한 한도 `BOARD_POST`를 함께 쓴다 | 위 "요청 한도" |
| R7 | `INVALID_BOARD_POST_ID`와 `BOARD_POST_NOT_FOUND`를 NSU-59에서 이 작업으로 당긴다 | 삭제가 경로 id를 받는다 |
| R8 | 저장 결과 `PostWrite`에 `Deleted`를 더한다 | 같은 키의 지운 글을 `404`로 낸다 |
| R9 | `55P03` 판별 사본 수를 바로잡는다(4번째 → 9번째) | main의 사본 8개: `AiRecommendationSettings`, `ArtistProfiles`, `ArtistSchedules`, `EventComments`, `EventRegistrationService`, `MusicTransactions`, `Recommendations`, `ExternalAccountRepository` |
| R10 | 제목의 제어 문자 검사를 정리 전에 한다 | 위 "글자 규칙" |
| R11 | 옛 파일 7개(댓글 작성자 파일 6개, `artist/schedule/JsonStringOnlyDeserializer`)는 구현 커밋 동안 쓰지 않는 채로 두고, 머지 직전 커밋에서 지운다 | Lombok 검사 목록(`lombok-style-files.txt`)은 머지 직전 한 커밋으로만 고친다(지휘 세션 규칙). 목록에 있는 파일을 먼저 지우면 그 사이 커밋의 Lombok 검사가 실패한다 |
| R12 | DB의 제어 문자 `CHECK`를 `[[:cntrl:]]` 대신 코드포인트 범위로 적는다 | `[[:cntrl:]]`가 C1(U+0080~U+009F)을 잡는지는 DB 로케일에 달렸다. 범위로 적으면 로케일과 관계없다(아래 V24 절) |

버린 것:

- 후보 1의 "10분 안 같은 내용이면 같은 글"과 advisory 잠금: 위 "중복 제출을 막는 방법". advisory 잠금에도 `lock_timeout`이 걸린다는 점은 심판이 PostgreSQL 소스로 확인했다(탈락 이유가 아니다).
- 후보 1의 top-level `author` 패키지 이름: 커뮤니티 글(댓글·게시글)의 작성자라는 범위를 드러내는 `community.author`를 쓴다.
- 후보 2의 증거 타입 `CommunityAuthor`: G1.
- 심판 제안 "키 형식 `400`을 자격 `403` 뒤로": 위 "검사 순서".

## 사용 예시와 타입 스케치

HTTP 예시는 14 §11에 있다. Java에서는 이렇게 쓴다.

```java
// 컨트롤러: 키와 경로 id만 파싱하고, 본문 필드는 원문 문자열로 넘긴다
@PostMapping("/api/v1/board-posts")
@UserRequestLimit(RequestBudget.BOARD_POST)
ResponseEntity<BoardPostResponse> create(@AuthenticationPrincipal Jwt jwt,
        @Parameter(required = true) @RequestHeader(value = "Idempotency-Key", required = false) String key,
        @RequestBody BoardPostCreateRequest request) {
    PostSubmission submission = new PostSubmission(request.category(), request.title(), request.body());
    BoardPostView view = posts.create(userId(jwt), idempotencyKey(key), submission);
    return ResponseEntity.status(HttpStatus.CREATED).body(BoardPostResponse.from(view));
}

@DeleteMapping("/api/v1/board-posts/{postId}")
@UserRequestLimit(RequestBudget.BOARD_POST)
ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable String postId) {
    posts.delete(userId(jwt), postId(postId));             // 형식이 틀리면 400 INVALID_BOARD_POST_ID
    return ResponseEntity.noContent().build();
}
```

```java
// 서비스 테스트: DB는 실제 PostgreSQL
UUID key = UUID.randomUUID();
BoardPostView first = posts.create(partnerId, key, new PostSubmission("RECRUITMENT", "송년회 듀오 찾습니다", "12/20 19시"));
BoardPostView again = posts.create(partnerId, key, new PostSubmission("RECRUITMENT", " 송년회 듀오 찾습니다 ", "12/20 19시\r\n"));
assertThat(again.id()).isEqualTo(first.id());              // 정리하면 같은 내용 → 같은 글

posts.delete(partnerId, first.id());
assertThatThrownBy(() -> posts.create(partnerId, key, new PostSubmission("FREE", "다른 글", "본문")))
        .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.BOARD_POST_NOT_FOUND));   // 지운 글의 키
```

```java
// board.application: 공개 타입은 다섯뿐이다(아래 예외 포함)
@Slf4j @Service @RequiredArgsConstructor
public class BoardPosts {
    @Transactional(isolation = Isolation.READ_COMMITTED)     // 첫 문장 SET LOCAL lock_timeout = '3s'
    public BoardPostView create(UUID callerId, UUID idempotencyKey, PostSubmission submission);
        // 자격 403 → 내용 400 → 같은 키: 지운 글 404, 다른 내용 422 → 201. 잠금 하나가 3초를 넘으면 503
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(UUID callerId, UUID postId);
        // 행 없음 404 → 작성자면 204(이미 지웠어도) → 작성자가 아니면 지운 글 404, 아니면 403
}
public record PostSubmission(@Nullable String category, @Nullable String title, @Nullable String body) {}
public enum BoardCategory { RECRUITMENT, FREE }
public record BoardPostView(UUID id, BoardCategory category, String title, String body,
                            AuthorDisplay author, boolean isMine, Instant createdAt) {}

// 아래는 package-private
record PostDraft(BoardCategory category, String title, String body) {
    static PostDraft parse(PostSubmission submission);       // 400 VALIDATION_ERROR
    String requestHash();                                    // SHA-256 hex("v1" NUL category NUL title NUL body)
}
record BoardPost(UUID id, UUID authorId, BoardCategory category, String title, String body, Instant createdAt) {}
record PostOwner(UUID authorId, @Nullable Instant deletedAt) {}
sealed interface PostWrite {
    record Created(BoardPost post) implements PostWrite {}
    record Existing(BoardPost post, String requestHash) implements PostWrite {}   // 같은 키의 지우지 않은 글
    record Deleted() implements PostWrite {}                                       // 같은 키의 지운 글
}
@Getter
public final class BoardPostKeyReusedException extends BusinessException {   // IDEMPOTENCY_KEY_REUSED + postId
    private final UUID postId;                               // Existing.post().id()
}
// presentation: record BoardPostKeyReusedResponse(String code, String message, UUID postId)
//   BoardPostController의 @ExceptionHandler(BoardPostKeyReusedException.class)가 422로 낸다
class BoardPostStore {                                       // board_posts를 쓰는 유일한 곳(JdbcClient)
    void limitLockWait();                                    // SET LOCAL lock_timeout = '3s'
    PostWrite insert(UUID id, UUID authorId, UUID key, PostDraft draft, Instant createdAt);
    boolean softDelete(UUID postId, UUID authorId, Instant now);                  // 1행이면 true
    Optional<PostOwner> owner(UUID postId);                                       // author_id, deleted_at
}
```

```java
// community.author: 공개 타입은 둘뿐이다
@Service @RequiredArgsConstructor
public class CommunityAuthors {
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireWriter(UUID userId);
        // users FOR SHARE → 403 ACCESS_DENIED → IDENTITY_VERIFICATION_REQUIRED → PROFILE_REQUIRED
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, AuthorDisplay> displayOf(Collection<UUID> authorIds);   // 호출자의 스냅숏으로 읽는다
}
public record AuthorDisplay(UserRole role, @Nullable String name) {}
```

## V24 DDL 스케치

PG18(`pgvector/pgvector:0.8.6-pg18`) 일회용 컨테이너에서 아래 DDL을 확인했다. 마이그레이션 파일은 구현 세션이 쓴다. 번호 `V24`는 임시다(main 최대 `V23` + 1). 머지 직전에 main 최대 번호 + 1로 다시 맞춘다.

```sql
-- 자유게시판 게시글. 근거: docs/api/14_board_posts.md, ADR board_posts/00.
-- 작성자 이름은 저장하지 않는다(프로필이 가진다, SEC-120). 삭제는 행을 남기고 내용과 해시를 비운다.
SET LOCAL lock_timeout = '3s';   -- FK를 만들며 users를 SHARE ROW EXCLUSIVE로 잠근다

CREATE TABLE board_posts (
    id               UUID PRIMARY KEY,                       -- UUIDv7, 앱이 만든다
    author_id        UUID NOT NULL,
    category         VARCHAR(20) NOT NULL,                   -- BoardCategory. 값 목록은 스키마 테스트가 enum과 맞춘다
    title            VARCHAR(100),                           -- 코드포인트 100자, 한 줄. 지우면 NULL
    body             VARCHAR(3000),                          -- 코드포인트 3000자, 줄바꿈은 LF. 지우면 NULL
    created_at       TIMESTAMPTZ NOT NULL,                   -- 마이크로초(NSU-59 cursor와 같은 값)
    deleted_at       TIMESTAMPTZ,
    idempotency_key  UUID NOT NULL,                          -- 작성자마다 따로(14 §5)
    request_hash     VARCHAR(64),                            -- 정리한 내용의 SHA-256 hex. 지우면 NULL
    CONSTRAINT fk_board_posts_author FOREIGN KEY (author_id) REFERENCES users (id),
    CONSTRAINT ck_board_posts_category CHECK (category IN ('RECRUITMENT', 'FREE')),
    -- 제어 문자는 코드포인트 범위로 적는다([[:cntrl:]]는 로케일에 따라 C1을 놓칠 수 있다). 제목은 줄·문단 구분자 U+2028·U+2029도 막는다
    CONSTRAINT ck_board_posts_title CHECK (char_length(btrim(title)) >= 1 AND title !~ '[\x01-\x1f\x7f-\x9f\u2028\u2029]'),
    CONSTRAINT ck_board_posts_body CHECK (char_length(btrim(body)) >= 1 AND body !~ '[\x01-\x08\x0b-\x1f\x7f-\x9f]'),
    CONSTRAINT ck_board_posts_request_hash CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    -- 지우지 않은 글은 셋 다 있고, 지운 글은 셋 다 없다
    CONSTRAINT ck_board_posts_deleted_content
        CHECK (num_nulls(title, body, request_hash) = CASE WHEN deleted_at IS NULL THEN 0 ELSE 3 END),
    -- 같은 작성자의 같은 키는 글 하나다. 앞 열 author_id가 FK 검사와 작성자 조회(NSU-167)도 맡는다
    CONSTRAINT uk_board_posts_author_idempotency_key UNIQUE (author_id, idempotency_key)
);

-- NSU-59 목록: 전체 최신순, 분류별 최신순(keyset). 지운 글은 인덱스에 넣지 않는다
CREATE INDEX idx_board_posts_latest
    ON board_posts (created_at DESC, id DESC) WHERE deleted_at IS NULL;
CREATE INDEX idx_board_posts_category_latest
    ON board_posts (category, created_at DESC, id DESC) WHERE deleted_at IS NULL;
```

- 작성자 쪽 전체 인덱스는 따로 두지 않는다. 유니크 제약의 앞 열이 `author_id`라서, `users` 행을 지울 때의 FK 검사와 탈퇴 처리(NSU-167)의 작성자 조회를 이 인덱스가 맡는다. 댓글(V16)은 작성자 인덱스가 없어 NSU-167이 더해야 하지만, 게시글은 필요 없다.
- 지운 행은 목록 인덱스에 없다. 그래서 지운 글이 쌓여도 목록 첫 페이지가 그 행을 건너뛰며 읽지 않는다(댓글의 받아들인 위험이 게시판에는 없다).
- 되돌릴 때: 새 테이블 하나라 이전 앱으로 배포하면 이 테이블을 쓰지 않는다. 테이블까지 없애려면 새 마이그레이션으로 `DROP TABLE board_posts`를 한다(글이 있으면 먼저 백업한다).

확인한 것(스크립트: 설계 세션의 `/tmp/arena-nsu52-board/v24-check.sql`, `v24-check2.sql`, `v24-check3.sql`, `v24-explain2.sql`):

- 지우지 않았는데 제목·본문·해시 중 하나라도 없는 행과, 지웠는데 내용이 남은 행(4가지)은 `ck_board_posts_deleted_content`가 거절한다. 셋 다 비운 지운 행은 통과한다.
- 제목: 공백만 있는 값, `LF`, `TAB`, U+0001, U+001F, DEL, U+0085, U+009F, U+2028, U+2029는 거절한다. NBSP·U+2027·U+202A·U+202F가 섞인 제목과 한글·이모지 제목은 통과한다.
- 본문: `CR`, 세로 탭, 폼 피드, BEL, U+0085, 공백만 있는 값은 거절한다. `LF`·`TAB`과 ZWJ 이모지는 통과한다.
- 분류 `GENERAL`, 대문자 해시와 63자 해시는 거절한다.
- 이모지 100개 제목과 3000개 본문은 통과하고, 101개·3001개는 거절한다(`VARCHAR(n)`이 코드포인트로 센다).
- `INSERT … ON CONFLICT ON CONSTRAINT uk_board_posts_author_idempotency_key DO NOTHING`: 같은 (작성자, 키)는 0행이고, 다른 작성자의 같은 키는 저장된다. 지운 뒤 같은 키의 `INSERT`도 0행이고, 다시 읽으면 지운 행(제목·해시 `NULL`)이다.
- 삭제 `UPDATE`는 첫 번째가 1행, 두 번째가 0행이다.
- 20만 행(작성자 2,000명, 10% 지움, 모집 1%)에서 `force_generic_plan`으로 본 계획:
  - 전체 목록의 첫 페이지와 다음 페이지는 `idx_board_posts_latest`의 index-only scan이다. 버퍼 5~6개이고, 다음 페이지는 `Index Cond: ROW(created_at, id) < ROW($1, $2)`다.
  - 모집 분류의 첫 페이지와 다음 페이지는 `idx_board_posts_category_latest`의 index-only scan이다. 버퍼 24개다.
  - 모집이 20%인 데이터에서는 플래너가 분류 인덱스 대신 `idx_board_posts_latest`를 읽으며 걸러 냈다(버퍼 10개, 걸러 낸 행 164개). 흔한 분류는 이쪽이 싸다. 두 경우 모두 빠르다. NSU-59는 실제 쿼리로 다시 확인한다.
  - NSU-59(V33)가 분류 목록의 인덱스를 분류마다 부분 인덱스로 바꾸고 `idx_board_posts_category_latest`를 지웠다. generic plan의 분류 다음 쪽이 이 인덱스를 고르지 않았기 때문이다([ADR board_posts/01](./01_board_post_list_and_detail.md) "다음 쪽 판정", "분류마다 부분 인덱스(V33)").
  - 작성자 조회(`author_id = $1`)는 유니크 인덱스의 bitmap index scan이다(104행, 버퍼 104개).
  - 같은 키 다시 읽기는 유니크 인덱스, 삭제 `UPDATE`는 기본키 인덱스를 쓴다.
  - 크기: 표 35MB, 전체 목록 인덱스 13MB, 분류 인덱스 15MB, 유니크 인덱스 12MB.

## Consequences

- 게시글 상태를 쓰는 곳이 하나(`BoardPostStore`)라서, 다른 모듈이 `board_posts`를 직접 바꾸지 못한다.
- 제목·본문·이름·내용 해시가 로그에 남지 않게 하는 장치는 `board` 패키지의 로그 인자를 식별자와 예외 객체로 제한하는 테스트 하나다. 기존 `LogSafetyChecker`는 `body`·`title`을 민감 이름으로 보지 않으므로, 본문 접근자를 넘긴 고정 예제가 실패하는지로 검사 자체를 확인한다(14 §10).
- 댓글과 게시판의 작성자 규칙이 한 곳(`CommunityAuthors`)에 있다. 탈퇴 처리(NSU-167)와 신고(NSU-220)가 한 입구를 본다.
- 게시글 쓰기는 같은 사용자의 계정 상태 변경과 줄을 선다(`users` `FOR SHARE`). 탈퇴 처리는 `users`를 먼저 잠그는 한 규칙으로 아티스트 프로필, 댓글, 게시글을 함께 다룬다.
- 공유 파일은 머지 직전 한 커밋에서 고친다. Flyway 번호, `lombok-style-files.txt`, 옛 파일 7개 삭제, 00 §8의 세지 않는 거절과 §10.1 태그, ADR user_request_limit/00 한도 표, signup-terms-and-send-limits §1.6의 메모리 대체 행이다(14 §12.1).
- `ErrorCode`는 강석윤 님이 만든 파일이다. 새 상수 3개를 더하므로 PR의 특이사항에 적는다.
- 오류 본문에 `code`별 추가 필드를 두는 첫 사례다(00 §8 한 줄, 이 PR에서 쓴다). 다른 오류 응답의 모양은 바뀌지 않는다.

받아들인 위험:

- 관리자 삭제가 생기기 전에는 문제 글을 운영자가 지울 수단이 DB 직접 수정뿐이다. 신고는 NSU-220, 관리자 삭제는 관리 후속 이슈가 정한다. 두 이슈는 게시판을 운영 공개하기 전에 끝낸다(댓글과 같은 조건, event_comments/00 결정 1). 2026-12-12: NSU-220은 신고 처리 절차(운영자 runbook)만 정했고, 신고 API와 관리자 삭제 API는 NSU-193이 만든다([ADR board_posts/02](./02_board_post_edit.md) 결정 13).
- 수정이 없어 내용을 바꾸려면 지우고 다시 쓴다(한도 2회).
- 키를 바꿔 가며 같은 글을 보내면 중복이 생긴다. 한도(1시간 35건)가 그 수를 묶는다.
- 정지된 작성자의 글은 그대로 보인다(댓글과 같다). 숨길지는 관리 기능에서 정한다.
- 정지된 작성자가 첫 `201`을 잃으면, 쓰기 자격 `403`이 `422`보다 먼저라 `postId`를 받지 못한다. 그 글은 NSU-59 목록에서 지운다.
- 자격 확인 뒤 저장 전에 작성자가 프로필을 지우면 그 글은 이름 없이 남는다(댓글과 같다).
- 표시 이름을 읽을 때마다 가져오므로, 프로필 이름을 바꾸면 지난 글의 이름도 바뀐다(10 §4.1과 같다).
- 지운 행(id, 작성자, 분류, 시각, 키)은 남는다. 보관 기간과 완전 삭제는 NSU-167과 관리 후속 이슈가 정한다.
- 같은 키로 처리 중인 요청을 기다리는 동안 DB 연결 하나를 쥔다(잠금 하나당 최대 3초). 계정 간 동시 처리 상한은 NSU-175가 정한다.
- `55P03` 판별이 아홉 번째 사본이다. 코드에 `shortcut:` 주석을 달고, 공용 helper는 따로 정한다.

함께 할 일(지휘 세션이 Linear·Slack에 올린다):

| 대상 | 할 일 |
|---|---|
| NSU-59 | 목록·상세는 14 §4의 응답 모양을 쓰고 지운 글을 빼며, 부분 인덱스 두 개를 쓴다. 작성 `201`에 `Location: /api/v1/board-posts/{id}`를 더한다(헤더 추가라 breaking change가 아니다). `INVALID_BOARD_POST_ID`·`BOARD_POST_NOT_FOUND`를 다시 쓴다. 분류 목록은 실제 쿼리의 계획을 다시 확인한다(위 V24 절). 05 §0·09 §0(표시 이름이 게시글에도 보인다는 한 줄)과 10 §4.1(프로필 수정 안내에 게시글)을 고친다(14 §12) |
| NSU-220 | 수정은 `request_hash`를 바꾸지 않는다. 지운 글은 고칠 수 없다(`404`). 응답에 `editedAt`을 필드로 더한다. 신고할 때 내용 사본을 신고 기록에 남긴다(2026-12-12: 앞 셋은 [ADR board_posts/02](./02_board_post_edit.md)가 따랐다. 사본은 신고 API와 함께 NSU-193으로 넘겼다. NSU-220의 메일 신고 절차는 사용자 결정으로 사본을 남기지 않는다) |
| NSU-167 | 탈퇴한 작성자의 글을 남길지(내용 파기 여부)와 보관 기간을 정한다. SSOT `AUTH-162` 5번의 즉시 파기 목록에 게시글이 없다. 처리방침에 보유 기간을 적어야 하므로 실사용자에게 작성을 열기 전에 정한다. NSU-167 뒤 탈퇴한 계정의 새 요청은 `401`이다(07 §4, ADR authentication/02 D3. 14 §2) 작성자 조회는 유니크 인덱스 앞 열이 맡는다. 탈퇴 트랜잭션은 `users`를 먼저 잠근다 |
| NSU-133, NSU-165 | 실사용자에게 작성을 열기 전에 처리방침에 수집 항목(작성자 계정, 분류, 제목, 본문, 작성 시각)·목적·보유 기간을 더한다. 다른 회원에게 보이는 작성자 표시 이름은 NSU-59를 열기 전에 더한다(14 §9) |
| 처리방침 9번(ADR demo_environment/00) | 프론트가 게시판을 서버에 연결할 때 브라우저 저장 목록에서 게시판을 뺀다(#358이 행사를 뺀 것과 같다) |
| 프론트(이성범 님) | 계약 요약은 PR 요청 때 보낸다. 작성·삭제 연결, `Idempotency-Key`와 화면 규칙(14 §5), 수정 버튼 숨김(NSU-220 전), 입력창 위의 표시 이름 안내, `PROFILE_REQUIRED`·`IDENTITY_VERIFICATION_REQUIRED` 안내, 텍스트 노드로 넣기, 키를 계정과 재전송 본문(그 키로 마지막에 보낸 본문)에 묶고 계정이 바뀌면 재전송 중단, 응답 없음·`5xx` 뒤 입력 잠금, `422`면 다시 보내지 않고 본문의 `postId`로 "이미 저장된 글" 안내와 [삭제](14 §5. 같은 종류 지적이 두 번 나와 개별 경로 대신 "재전송 본문 = 마지막에 보낸 본문" 불변식 하나로 일반화했다), 공개 범위 안내(14 §9), `429` 화면 규칙(14 §7.1), 삭제 재시도(14 §6) |
| 용어집 (CONTEXT) | "게시글"과 "분류(모집·자유)"를 더하자고 제안한다 |
| SSOT `BOARD-141` | 다음 리비전(minor)에서 작성 자격(`CMT-045` 준용)·분류·길이·작성자 삭제를 적자고 제안한다. 그때까지 `BOARD-141` 본문은 바뀌지 않는다 |
| NSU-129 | 시연 시드 계정이 글을 쓰려면 프로필이 있어야 하고(`403 PROFILE_REQUIRED`), ARTIST는 실명 본인확인(`VERIFIED_ARTIST`)도 마쳐야 한다(`403 IDENTITY_VERIFICATION_REQUIRED`). 댓글과 같다. SSOT v1.31 초안의 시드 면제는 이메일·휴대폰 인증과 만 18세 확인뿐이다 |

## Excluded

| 뺀 것 | 이유 | 다시 볼 때 |
|---|---|---|
| 수정, 신고 | 2026-12-07 사용자 결정 | NSU-220(수정, 신고 처리 절차). 신고 API는 NSU-193(2026-12-12 사용자 결정) |
| 관리자 삭제, 사용자 차단 | 관리 기능의 범위다 | 관리 후속 이슈 |
| 목록, 상세, `Location` 헤더 | NSU-52의 범위 밖이다 | NSU-59 |
| 탈퇴한 작성자의 글 | 탈퇴 정책이 정한다 | NSU-167 |
| 모집 글에 응할 연락 수단 | SSOT에 없다. 외부 연락처 공유와 플랫폼 밖 거래의 책임 범위는 `LEGAL-137`이 출시 전 외부 검토 항목으로 둔다. 본문에 쓴 연락처는 작성자가 공개한 것이고, 화면은 공개 범위를 안내한다(14 §9) | `LEGAL-137` 검토 뒤 |
| 작성자 id(`author.id`) | 이어 갈 공개 프로필 화면이 없다(댓글과 같다) | 프로필 공개(NSU-79) 때 필드 추가로 |
| 수정 시각(`editedAt`) | 수정이 없다 | NSU-220 |
| 첨부·이미지, 서식(마크다운) | SSOT에 없다 | 필요해지면 |
| 지운 행의 완전 삭제와 보관 기간 | 탈퇴·관리 정책이 정한다 | NSU-167, 관리 후속 이슈 |
| `55P03` 판별 공용 helper | 다른 8곳을 고치는 리팩터링이다 | 따로 이슈 |
| 외부 공개 API(`public-api-scout`) | 외부 데이터·서비스가 필요 없는 기능이라 찾지 않았다 | - |

## Reused

| 쓴 것 | 쓰는 곳 |
|---|---|
| `AccountWriteAccess.requireActive`(identity, NSU-128) | `requireWriter`의 계정 잠금과 상태 확인 |
| `IdentityVerifications.isVerifiedArtist`, `ArtistProfiles.findByArtistIds`, `EventPartnerProfiles.displayNames`, `UserRepository.findAllByIdIn` | 쓰기 자격과 표시 이름(댓글에서 옮긴 코드가 그대로 쓴다) |
| 댓글의 작성자 파일 6개 | `community.author`로 옮겨 합친다 |
| `UserText.required`(`global/text`, NSU-119) | 제목, 본문(`requiredMultiline` 안에서) |
| `CommentBody`의 여러 줄 규칙 | `UserText.requiredMultiline`으로 올려 댓글과 게시판이 쓴다 |
| `JsonStringOnlyDeserializer`(NSU-120) | 세 필드의 문자열 전용 검사 |
| 03 §5.3.1 멱등 키 규칙과 화면 규칙, ADR event_management/03 | 헤더·값 형식, `400`·`422`, 지운 대상의 `404`(03 §5.6) |
| `EventController`의 키 형식 검사 | `BoardPostController`의 같은 private 검사(아래) |
| 잠금 상한과 `55P03` → `503 *_BUSY` 변환(10 §8.1, 09 §5) | `BOARD_POST_BUSY` |
| `UuidV7Generator`(`identity/support`) | 게시글 id |
| `JdbcClient` 저장소 모양(`EventCommentStore`) | `BoardPostStore` |
| 컨트롤러의 경로 id 검사(`INVALID_{대상}`) | `INVALID_BOARD_POST_ID` |
| `@UserRequestLimit`, `RequestBudget`(NSU-100) | `BOARD_POST`. 이 작업은 상수, 설정 두 줄, 시험 기본값(`UserRequestLimitPropertiesTest`, `RedisFixture`)을 더한다 |
| `ErrorCode`, `BusinessException`, ADR-007 오류 형식 | 오류 응답 |
| music·verification의 `PublicSurfaceTest` | 세 패키지의 공개 타입 고정 |
| `CommentSchemaIntegrationTest`의 모양 | enum·길이 상수와 SQL의 대조 |

새로 만든 것은 셋이다.

- `board` 모듈: 서버에 게시판 코드가 없다(`backend/src/main`에서 `board` 검색 결과 없음). 프론트 체험 화면만 있다.
- `CommunityAuthors`와 `AuthorDisplay`: 새 규칙이 아니라 댓글 파일 6개를 옮겨 합친 입구다.
- `BoardPostController`의 키 형식 검사: `EventController`의 private 메서드와 같은 내용이다. 두 번째 사용이라 공용으로 뽑지 않고 `shortcut:` 주석을 단다. 세 번째 API가 멱등 키를 받을 때 `global/web`으로 뽑는다.

## Rejected Alternatives

- **게시판 안에 작성자 규칙 복제**: 위 "작성자 규칙을 두는 곳".
- **게시글과 댓글을 한 콘텐츠 테이블에**: 생명주기(행사에 매인 댓글, 홀로 있는 게시글)와 제약(답글 FK, 멱등 키)이 달라 빈 칸과 조건부 제약이 는다.
- **중복 허용(키 없음)**: 위 "중복 제출을 막는 방법".
- **행사 등록처럼 트랜잭션 분리**: 위 "트랜잭션 모양".
- **해시 없이 내용을 직접 비교**: 위 "내용 해시".
- **행 삭제(`DELETE`)**: 위 "삭제 모양".
- **분류를 DTO의 enum으로 받기**: 위 "글자 규칙". 검사 순서가 깨진다.
- **후보 1의 10분 창과 advisory 잠금**: 위 "Synthesis decision".
- **`422` 뒤 글 id를 받아들일 위험으로 둠**: 위 "`422`에 글 id를 담는 것". 화면 규칙에 기대는 한 같은 문제가 남는다.
- **지금은 id를 주지 않고 화면 연결을 NSU-59 뒤로 고정, NSU-59 AC에 목록에서 자기 글 id 회수**: 같은 곳. 목록에서 어느 글인지 고르기 어렵고, 연결 순서를 따로 묶어 관리해야 한다.
- **`422`에 `Location` 헤더**: 같은 곳. 상세 GET이 NSU-59 전에는 없어 가리킬 곳이 없다.

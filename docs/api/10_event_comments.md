# 행사 댓글 API

PUBLIC 행사에 댓글과 1단계 답글을 쓰고, 읽고, 고치고, 지우는 API다.

- 구현 이슈: NSU-128
- 요구사항: SSOT v1.17.1(최종 승인) `EVT-043`(PUBLIC 행사는 댓글 사용 가능), `CMT-045`(작성자, 익명 금지), `CMT-046`(작성·수정·삭제·답글, 1단계 Reply 권장. 같은 요구사항의 신고·관리자 삭제·사용자 차단은 §0대로 후속 이슈로 미룬다), `SEC-118`(Rate Limiting. 쓰기·답글·수정·삭제는 계정별 요청 한도 `COMMENT`를 쓴다, §7.1), `SEC-120`(필요 없는 개인정보를 모으지 않는다. 작성자 이름을 댓글에 복사하지 않는다)
- 결정 기록: [event_comments/00 PUBLIC 행사 댓글](../adr/event_comments/00_public_event_comments.md)
- 관련 계약: [03 행사 API](./03_events.md) §3.5(`eventPartnerId`)·§4(열람 권한), [05 EVENT_PARTNER 프로필 API](./05_event_partner_profile.md) §2(담당자 이름·소속, 문자열 정규화), [09 아티스트 프로필 API](./09_artist_profile.md)(활동명, 쓰기의 계정 상태 잠금), [08 실명 본인확인 API](./08_identity_verification.md)(`VERIFIED_ARTIST`)
- 용어: [용어집 (CONTEXT)](https://linear.app/nsu-capstone/document/용어집-context-475370673105)
- 공통 규칙: [00_conventions.md](./00_conventions.md). 에러 형식과 공통 `code`는 [ADR-007](../adr/ADR-007-spring-backend-global-exception-handling.md)을 따른다

> 상태: 2026-11-22 NSU-128 설계 세션에서 정했다.

---

## 0. 범위

| 이 문서가 정한다 | 이 문서가 정하지 않는다 |
|---|---|
| 댓글·답글의 작성, 목록, 수정, 삭제(§1~§6) | 신고, 관리자 삭제, 사용자 차단(`CMT-046`·`CMT-047`), 관리자 화면의 댓글 신고 처리와 행사 숨김(`ADMIN-097`). 후속 이슈이며 운영 공개 전에 끝낸다(2026-11-22 지휘 세션 결정) |
| 누가 쓰고 읽는지(§2), 작성자 표시 이름(§4.1) | 답글·신고 결과 알림(`NOTIFY-093`, 알림 기능 이슈), 댓글 화면(프론트 이슈) |
| 목록의 cursor 규칙(§5.3) | 요청 한도의 숫자와 장애 동작([ADR user_request_limit/00](../adr/user_request_limit/00_per_account_request_limits.md), NSU-100. 이 API의 `429`는 §7.1) |
| 응답 상태와 검사 순서(§7), 저장과 동시성(§8) | 탈퇴한 사용자의 댓글 처리([ADR authentication/02](../adr/authentication/02_account_withdrawal.md) D4가 정한다). SSOT에는 댓글 본문의 보관·파기 기준이 없다 |
| 테스트 기준(§10) | PRIVATE 행사의 댓글(SSOT에 없다) |

## 1. 엔드포인트

| 동작 | 메서드·경로 | 호출 주체 | 성공 |
|---|---|---|---|
| 댓글 쓰기 | `POST /api/v1/events/{eventId}/comments` | 쓰기 자격(§2) | `201` + 댓글(§4) |
| 스레드 목록 | `GET /api/v1/events/{eventId}/comments` | 로그인 사용자 | `200` + 목록(§5) |
| 답글 목록 | `GET /api/v1/comments/{commentId}/replies` | 로그인 사용자 | `200` + 목록(§5) |
| 답글 쓰기 | `POST /api/v1/comments/{commentId}/replies` | 쓰기 자격(§2) | `201` + 댓글(§4) |
| 수정 | `PUT /api/v1/comments/{commentId}` | 작성자(쓰기 자격 포함) | `200` + 댓글(§4) |
| 삭제 | `DELETE /api/v1/comments/{commentId}` | 작성자 | `204` |

- 모든 요청에 `Authorization: Bearer {accessToken}`이 필요하다(00 §7).
- `eventId`·`commentId`는 소문자 하이픈 표기 UUID다(00 §6). 형식이 틀리면 `400 INVALID_EVENT_ID`·`400 INVALID_COMMENT_ID`다.
- 댓글 하나를 조회하는 API는 없다. 그래서 `201`에 `Location`을 붙이지 않는다(06 §1과 같다).
- 태그 이름은 `댓글`이다(00 §10.1).

## 2. 누가 쓰고 읽나

| 동작 | 조건 |
|---|---|
| 읽기(목록 2개) | 로그인한 모든 사용자. 실명 본인확인을 하지 않은 아티스트도 읽는다. 호출자의 계정 상태는 보지 않는다(EVENT_PARTNER 프로필·행사 API 05 §4, 아티스트 프로필 열람 09 §4.2와 같다) |
| 쓰기(댓글·답글 작성, 수정) | 계정이 `ACTIVE`이고, ARTIST면 `VERIFIED_ARTIST`이며, 자기 프로필이 있다 |
| 삭제 | 작성자 본인. 계정 상태, 행사 상태, 행사 공개 여부를 보지 않는다 |

- 쓰기 자격은 요청마다 DB로 확인한다. Access Token에는 계정 상태가 없어서, 정지된 계정의 토큰도 만료(최대 30분)까지 살아 있기 때문이다.
- 계정 상태 확인은 저장과 같은 트랜잭션에서 호출자의 `users` 행을 `FOR SHARE`로 잠그며 한다(09 §5와 같다). 그래서 쓰기와 탈퇴·정지가 겹치면 먼저 잠근 쪽이 끝날 때까지 다른 쪽이 기다린다(§8.2).
- `VERIFIED_ARTIST`는 실명 본인확인을 마친 `ACTIVE` ARTIST다(SSOT v1.17, 08).
- 프로필이 있어야 쓰는 이유는 `CMT-045`가 익명 댓글을 지원하지 않기 때문이다. 표시 이름은 프로필에서 온다(§4.1). ARTIST는 아티스트 프로필(09), EVENT_PARTNER는 EVENT_PARTNER 프로필(05)이다.
- EVENT_PARTNER는 자기 행사가 아니어도 PUBLIC 행사에 쓸 수 있다(`CMT-045`). 행사 등록자의 댓글은 `author.isEventOwner`로 구별된다(§4).
- 삭제가 계정 상태를 보지 않는 것은 09 §4의 프로필 삭제와 같은 이유다. 자기 글을 지우는 요구(개인정보보호법 §36)를 막지 않는다.

**행사 조건**

- 댓글을 쓰고 읽으려면 행사가 PUBLIC이고, 삭제되지 않았고, 호출자가 볼 수 있어야 한다(03 §4). 아니면 `404`다.
- 행사 등록자도 자기 PRIVATE 행사에는 댓글을 쓰거나 읽지 못한다. `EVT-043`은 PUBLIC 행사에만 댓글을 두고 PRIVATE 행사의 댓글은 정하지 않았다. 그래서 PRIVATE 행사에는 댓글을 열지 않는다.
- 취소한 행사(`CANCELLED`)와 시작한 행사도 PUBLIC이면 댓글을 쓰고 읽는다. `EVT-043`이 행사 상태로 예외를 두지 않는다.
- 행사가 PRIVATE으로 바뀌거나 삭제되면 그 댓글은 숨는다. 지우지는 않는다. 다시 PUBLIC이 되면 다시 보인다.
- 시연 서버(`DEMO`)의 쓰기 차단(`403 DEMO_WRITE_NOT_ALLOWED`, 00 §8)은 전역 필터(NSU-158)가 맡는다. 이 API는 따로 막지 않는다.

## 3. 요청 본문 (작성·답글·수정)

```json
{ "body": "리허설은 몇 시부터인가요?\n음향 장비도 궁금합니다." }
```

| 필드 | 타입 | 필수 | 규칙 |
|---|---|---|---|
| `body` | 문자열 | O | 정규화한 뒤 1~1000자 |

서버는 다음 순서로 본문을 검사하고 정규화한다. 정규화한 결과를 저장하고 응답으로 돌려준다.

1. 줄바꿈 `CRLF`·`CR`을 `LF`로 바꾼다.
2. NUL 문자나 짝 없는 서로게이트가 있으면 `400 VALIDATION_ERROR`다(05 §2와 같다).
3. `LF`·`TAB` 밖의 제어 문자(유니코드 일반 범주 `Cc`)가 있으면 `400 VALIDATION_ERROR`다.
4. 앞뒤의 공백 문자를 지운다. 지우는 문자는 05 §2와 같다(공백·공백 구분자, U+200B·U+2060·U+FEFF). 줄바꿈과 탭도 공백이라 앞뒤에서 지운다. 가운데 것은 그대로 둔다.
5. 보이는 글자가 하나도 없으면 `400 VALIDATION_ERROR`다. 보이는 글자의 정의는 05 §2와 같다.
6. 길이는 유니코드 코드포인트 수다(이모지 하나 = 1자, PostgreSQL `VARCHAR(n)`과 같은 기준). 1000자를 넘으면 `400 VALIDATION_ERROR`다.

- 본문은 일반 텍스트다. 서버는 HTML·마크다운을 해석하거나 지우지 않는다. 화면은 본문을 텍스트로 넣는다. HTML로 넣지 않는다.
- 줄 수는 제한하지 않는다. 긴 댓글은 화면이 접어서 보인다.
- `body`가 빠지거나 `null`이면 `400 VALIDATION_ERROR`다.
- JSON 문법 오류, 요청 본문 자체가 없음, 문자열로 바꿀 수 없는 값(객체·배열)은 Spring 표준 400(`ProblemDetail`)이다(00 §8, 05 §2와 같다).
- 모르는 필드는 무시한다.

## 4. 응답 본문 (댓글)

```json
{
  "id": "01a201e0-32c0-7b10-9a77-2f4c1d0e8b52",
  "parentId": null,
  "body": "주차 가능한가요?",
  "author": { "role": "EVENT_PARTNER", "name": "남서울문화재단", "isEventOwner": true },
  "isMine": false,
  "isDeleted": false,
  "createdAt": "2026-11-22T15:10:00+09:00",
  "editedAt": "2026-11-22T15:12:40+09:00",
  "replyCount": 2
}
```

| 필드 | 타입 | 설명 |
|---|---|---|
| `id` | UUID 문자열 | 댓글 식별자 |
| `parentId` | UUID 문자열 \| `null` | 답글이면 최상위 댓글의 `id`. 최상위 댓글이면 `null` |
| `body` | 문자열 \| `null` | 본문(§3) |
| `author` | 객체 \| `null` | 작성자 |
| `author.role` | enum | `ARTIST` / `EVENT_PARTNER` |
| `author.name` | 문자열 \| `null` | 표시 이름(§4.1) |
| `author.isEventOwner` | 불리언 | 작성자가 이 행사의 등록자(03 §3.5 `eventPartnerId`)면 `true` |
| `isMine` | 불리언 | 호출자가 쓴 댓글이면 `true`. 화면은 이 값으로 수정·삭제 버튼을 보인다 |
| `isDeleted` | 불리언 | 지운 최상위 댓글이 자리로 남았으면 `true`(§5.1) |
| `createdAt` | 시각(00 §4) | 작성 시각 |
| `editedAt` | 시각 \| `null` | 마지막으로 수정한 시각 |
| `replyCount` | 정수 \| `null` | 최상위 댓글이면 지우지 않은 답글 수. 답글이면 `null` |

불변식:

- `isDeleted = true` ⇔ `body = null` ⇔ `author = null`.
- `isDeleted = true`이면 `parentId = null`, `isMine = false`, `editedAt = null`, `replyCount ≥ 1`이다. 지운 댓글이 자리로 남는 것은 지우지 않은 답글이 있는 최상위 댓글뿐이다.
- `parentId = null` ⇔ `replyCount ≠ null`.
- `editedAt = null` ⇔ 한 번도 수정하지 않았거나 지운 댓글이다.
- 작성·답글·수정의 응답은 `isMine = true`, `isDeleted = false`다. 새로 쓴 최상위 댓글은 `replyCount = 0`이다.
- 모든 키는 항상 있다(00 §3).

### 4.1 작성자 표시 이름

| 역할 | `author.name` |
|---|---|
| ARTIST | 활동명(09 `name`) |
| EVENT_PARTNER | 소속(05 `organization`)이 있으면 소속, 없으면 담당자 이름(05 `name`) |

- 이름은 읽을 때마다 지금 프로필에서 가져온다. 댓글에 복사해 두지 않는다. 그래서 프로필 이름을 바꾸면 지난 댓글에도 새 이름이 보인다.
- `author.name`이 `null`인 경우는 둘이다. 작성자가 쓴 뒤에 프로필을 지웠거나, 탈퇴했다(`WITHDRAWN`). 화면은 고정 문구(예: "알 수 없는 사용자")를 보인다.
- 정지(`SUSPENDED`)된 작성자의 댓글과 이름은 그대로 보인다. 정지된 계정의 글을 숨길지는 관리 기능(후속 이슈)에서 정한다.
- 이 이름은 그 행사를 볼 수 있는 로그인 사용자 모두에게 보인다. 보이는 것은 이름 하나다. 프로필 열람 권한(09 §4.2의 다른 ARTIST `403`, 05 §0)은 바뀌지 않는다. 개인정보처리방침의 이용 항목(NSU-133, NSU-165)에 이 표시를 넣는다.
- 이름은 읽을 때마다 가져오므로, 프로필을 바꾸면 이미 쓴 댓글의 표시 이름도 바뀐다. EVENT_PARTNER가 소속을 지우면 지난 댓글 전체에 담당자 이름이 보인다. 그래서 프로필 수정 화면(05, 09)은 표시 이름이 바뀌는 저장 전에 "지금까지 쓴 댓글과 게시글에 'OO'로 표시됩니다" 같은 안내를 보인다. 게시글 작성자 이름도 같은 규칙으로 보이기 때문이다([14 게시판 API](./14_board_posts.md) §4.1, NSU-59). 쓴 글의 개수는 서버가 세어 주지 않는다. 이 안내는 프론트 이슈의 인수 기준이다. 서버 계약(05 §2, 09)은 바뀌지 않는다.
- 화면은 댓글 입력창 위에 "댓글에 'OO'로 표시됩니다"를 보인다. 쓰기 전에 표시 이름을 확인하게 하기 위해서다. 내 표시 이름은 내 프로필 조회(05 §3, 09 §3)의 값으로 같은 규칙에 따라 만든다.

## 5. 목록

두 목록은 같은 응답 모양과 cursor 규칙(§5.3)을 쓴다.

```json
{ "items": [ { "...": "댓글(§4)" } ], "nextCursor": "djE6MTc5NTMyMzc5MTAwMDAwMDowMWEyMDFhMy0..." }
```

### 5.1 스레드 목록

- `GET /api/v1/events/{eventId}/comments`는 최상위 댓글을 최신순으로 준다. 정렬은 `createdAt` 내림차순이고, 같으면 `id` 내림차순이다.
- 정렬에 쓰는 `createdAt`은 서버가 저장한 마이크로초 단위 값이다. 응답의 `createdAt`은 초로 자른다(00 §4). 그래서 같은 초에 쓴 두 댓글은 응답 값이 같아도 저장한 시각 순서를 따르고, 저장한 시각까지 같을 때만 `id` 순서다. 답글 목록(§5.2)도 같다.
- 항목마다 `replyCount`가 있다. 화면은 "답글 N개"를 눌렀을 때 답글 목록(§5.2)을 부른다.
- 지운 최상위 댓글은 지우지 않은 답글이 있으면 자리(`isDeleted: true`, §4 불변식)로 남는다. 답글이 없으면 목록에서 빠진다.
- 답글은 이 목록에 들어 있지 않다.

### 5.2 답글 목록

- `GET /api/v1/comments/{commentId}/replies`는 한 최상위 댓글의 답글을 오래된순으로 준다. 정렬은 `createdAt` 오름차순이고, 같으면 `id` 오름차순이다.
- 지운 답글은 빠진다. 자리로 남지 않는다.
- 최상위 댓글을 지웠어도 그 답글은 읽는다.
- 경로의 `commentId`가 답글이면 `200`과 `items: []`다. 답글에는 답글이 없기 때문이다.
- 경로의 댓글을 지웠어도 행이 남아 있으므로 `404`가 아니다. 지운 최상위 댓글은 지우지 않은 답글을 주고(없으면 `items: []`), 지운 답글은 `items: []`다.

### 5.3 cursor 규칙

| 항목 | 규칙 |
|---|---|
| 요청 파라미터 | `cursor`(선택, 문자열), `size`(선택, 기본 `20`, 최대 `100`) |
| 응답 | `{"items": [...], "nextCursor": "..."}`. `items`는 `size`개 이하다 |
| 다음 페이지 | 받은 `nextCursor`를 같은 목록 요청의 `cursor`에 그대로 넣는다. 첫 페이지는 `cursor` 없이 부른다 |
| 끝 | `nextCursor = null`이면 더 볼 항목이 없다 |
| 범위를 벗어난 값 | `size`가 정수가 아니거나 1보다 작거나 100보다 크면 `400 VALIDATION_ERROR`. 형식이 틀린 `cursor`도 `400 VALIDATION_ERROR` |
| 전체 수 | 주지 않는다(`totalElements` 없음) |

- `cursor`는 불투명 문자열이다. 클라이언트는 해석하거나 만들지 않는다. 형식은 예고 없이 바뀔 수 있다.
- `cursor`는 그것을 준 목록에서만 쓴다. 다른 목록(다른 행사의 스레드 목록, 답글 목록)에 넣은 결과는 계약이 아니다.
- `cursor`는 위치(마지막 항목의 작성 시각과 `id`)만 담는다. 그래서 스크롤하는 사이에 앞쪽 항목이 지워져도 다음 페이지의 항목이 밀리거나 겹치지 않는다.
- `nextCursor`가 있어도 다음 페이지가 빌 수 있다. 그사이 남은 항목이 지워진 경우다.
- 스크롤하는 사이에 새로 쓴 최상위 댓글은 첫 페이지 위쪽에 들어간다. 새로 고침해야 보인다. 자기가 쓴 댓글은 작성 응답(`201`)으로 화면 맨 위에 넣는다.
- 드물게, 작성 시각보다 저장(커밋)이 늦게 끝난 댓글은 이미 지나간 위치에 들어간다. 이 댓글은 새로 고침해야 보인다.
- 공통 부분은 00 §5.1 cursor 방식으로 옮겼다. 이 절은 댓글 목록에만 있는 것(위치의 뜻, 새 댓글의 자리)을 더한다.

## 6. 수정과 삭제

**수정**

- 작성자만 고친다. `body` 전체를 바꾼다.
- 정규화한 본문이 저장된 본문과 같으면 아무것도 바꾸지 않고 `200`이다. `editedAt`도 그대로다.
- 수정 이력은 남기지 않는다. `editedAt`은 마지막 수정 시각이다.
- 지운 댓글과, 숨은 행사(§2)의 댓글은 고칠 수 없다(`404`).

**삭제**

- 작성자만 지운다. 삭제는 행사 공개 여부와 계정 상태를 보지 않으므로 댓글 id를 알면 언제든 지울 수 있다(§2).
- 행사가 PRIVATE이 되거나 삭제되면 두 목록이 `404`라 작성자도 목록에서 id를 다시 찾을 수 없다. 그 댓글은 누구에게도 보이지 않는다. 행사가 다시 PUBLIC이 되면 목록에서 찾아 지운다. 숨은 채로 남은 자기 댓글을 찾는 "내 댓글" 조회는 후속 관리 이슈가 정하고, 탈퇴하면 그 회원의 댓글은 본문을 비운다(authentication/02 D4). 화면은 작성 응답의 `id`를 기억해 두지 않아도 된다.
- 다시 지워도 `204`다.
- 지우면 본문과 수정 시각(`editedAt`)을 바로 비운다. 되살릴 수 없다.
- 지운 답글은 답글 목록에서 빠진다. 지운 최상위 댓글은 §5.1대로 자리로 남거나 빠진다.

**다시 보낸 요청**

- `PUT`과 `DELETE`는 다시 보내도 결과가 같다.
- `POST`는 멱등 키를 받지 않는다. 같은 본문을 다시 보내면 댓글이 하나 더 생긴다. 화면은 응답을 기다리는 동안 보내기 버튼을 막는다.
- 응답을 받지 못하면(시간 초과, 연결 끊김) 화면은 자동으로 다시 보내지 않는다. 목록을 새로 고쳐 저장됐는지 확인한다. 중복으로 생긴 댓글은 작성자가 지운다.

## 7. 응답 상태와 오류

### 7.1 검사 순서

| 요청 | 순서 |
|---|---|
| 댓글 쓰기 | `401` → `403 DEMO_WRITE_NOT_ALLOWED` → `400`(JSON 문법·타입, `ProblemDetail`) → `429 TOO_MANY_REQUESTS` → `400 INVALID_EVENT_ID` → `403` 쓰기 자격(아래) → `400 VALIDATION_ERROR`(본문) → `404 EVENT_NOT_FOUND` → `201` |
| 스레드 목록 | `401` → `400 INVALID_EVENT_ID` → `400 VALIDATION_ERROR`(`cursor`·`size`) → `404 EVENT_NOT_FOUND` → `200` |
| 답글 목록 | `401` → `400 INVALID_COMMENT_ID` → `400 VALIDATION_ERROR`(`cursor`·`size`) → `404 COMMENT_NOT_FOUND` → `200` |
| 답글 쓰기 | `401` → `403 DEMO_WRITE_NOT_ALLOWED` → `400`(JSON 문법·타입, `ProblemDetail`) → `429 TOO_MANY_REQUESTS` → `400 INVALID_COMMENT_ID` → `403` 쓰기 자격 → `400 VALIDATION_ERROR`(본문) → `404 COMMENT_NOT_FOUND` → `409 COMMENT_NOT_REPLYABLE` → `201` |
| 수정 | `401` → `403 DEMO_WRITE_NOT_ALLOWED` → `400`(JSON 문법·타입, `ProblemDetail`) → `429 TOO_MANY_REQUESTS` → `400 INVALID_COMMENT_ID` → `403` 쓰기 자격 → `400 VALIDATION_ERROR`(본문) → `404 COMMENT_NOT_FOUND` → `403 ACCESS_DENIED`(작성자 아님) → `200` |
| 삭제 | `401` → `403 DEMO_WRITE_NOT_ALLOWED` → `429 TOO_MANY_REQUESTS` → `400 INVALID_COMMENT_ID` → `404 COMMENT_NOT_FOUND`(행 없음) → 작성자면 `204`. 작성자가 아니면 `404 COMMENT_NOT_FOUND`(숨은 행사, 지운 댓글) → `403 ACCESS_DENIED` |

쓰기 자격은 다음 순서로 본다. `403 ACCESS_DENIED`(계정이 `ACTIVE`가 아님) → `403 IDENTITY_VERIFICATION_REQUIRED`(ARTIST가 `VERIFIED_ARTIST`가 아님) → `403 PROFILE_REQUIRED`(프로필 없음).

- `403 DEMO_WRITE_NOT_ALLOWED`는 시연 서버에서만 난다(00 §8).
- 쓰기 자격은 행사와 댓글을 읽기 전에 정한다. 그래서 자격이 없는 사용자는 행사나 댓글이 있는지 알 수 없다. 본문 형식 검사를 행사 조회보다 먼저 하는 03 §9, `403`을 대상 조회보다 먼저 정하는 09 §4.2와 같은 원칙이다.
- 쓰기·답글·수정·삭제는 잠금 하나를 3초까지만 기다린다. 넘으면 그 단계(쓰기 자격 확인, 저장)에서 `503 COMMENT_BUSY`이고 아무것도 바뀌지 않는다. 자세한 것은 §8.1에 있다.
- 수정은 `404 COMMENT_NOT_FOUND`와 `403 ACCESS_DENIED`(작성자 아님)를 댓글 행을 잠그기 전에 정한다. 그래서 숨은 행사의 댓글이나 남의 댓글에 걸린 잠금은 `503`으로 드러나지 않는다. 댓글 행은 작성자의 수정만 잠그고, 잠근 뒤 지워졌는지와 최신 본문을 다시 본다(§8.2).
- 계정 상태는 본문 검사보다 먼저다. 정지된 사용자가 틀린 본문을 보내도 `400`이 아니라 `403`이다(04 §2.2, 09 §4와 같다).
- JSON 문법·타입 오류(빈 요청 본문 포함)는 Spring 표준 400(`ProblemDetail`)이다. 본문을 메서드 인자로 바꾸는 단계에서 거절되므로 요청 한도와 그 뒤의 모든 검사보다 먼저다(00 §8).
- 쓰기·답글·수정·삭제는 계정별 요청 한도 "댓글"(`COMMENT`)을 함께 쓴다([ADR user_request_limit/00](../adr/user_request_limit/00_per_account_request_limits.md), NSU-100). 연달아 10건, 그 뒤 1분마다 1건이다. 숫자는 설정값이다. 두 목록은 한도를 쓰지 않는다.
  - 한도 확인은 컨트롤러 메서드가 불리기 직전에 한다. 그래서 `429`보다 앞의 거절(`401`, 시연 서버 `403`, JSON 문법·타입 오류)은 한도를 쓰지 않는다. 그 뒤의 거절(경로·본문 `400`, 쓰기 자격 `403`, `404`, `409`, `503 COMMENT_BUSY`)은 1회를 쓴다. `429`로 거절된 요청은 세지 않는다.
  - Redis를 쓸 수 없으면 서버 메모리로 센다. 그래서 이 API는 `503 RATE_LIMIT_UNAVAILABLE`을 내지 않는다.
  - `429`를 받으면 화면은 입력을 그대로 두고 `Retry-After`의 남은 시간을 보여 준다. 자동으로 다시 보내지 않는다.
- 삭제의 순서는 행사가 숨은 뒤에도 작성자가 자기 댓글을 지울 수 있게 하면서, 다른 사람에게는 숨은 댓글이 있는지 드러내지 않게 정했다.

### 7.2 오류 표

| 상황 | 상태 | `code` |
|---|---|---|
| 토큰이 없거나 만료됨 | 401 | `AUTHENTICATION_REQUIRED` |
| 시연 서버에서 허용 목록 밖 계정의 쓰기·삭제 | 403 | `DEMO_WRITE_NOT_ALLOWED` |
| 경로의 `eventId` 형식 오류 | 400 | `INVALID_EVENT_ID` |
| 경로의 `commentId` 형식 오류 | 400 | `INVALID_COMMENT_ID` |
| 쓰기·답글·수정에서 계정이 `ACTIVE`가 아님(`SUSPENDED`, 또는 인증을 통과한 뒤 탈퇴와 겹침). 탈퇴가 커밋된 뒤 시작한 요청은 인증 단계에서 `401` | 403 | `ACCESS_DENIED` |
| 쓰기·답글·수정에서 ARTIST가 실명 본인확인을 하지 않음 | 403 | `IDENTITY_VERIFICATION_REQUIRED` |
| 쓰기·답글·수정에서 자기 프로필이 없음 | 403 | `PROFILE_REQUIRED` |
| 본문 규칙 위반(§3), `cursor`·`size` 오류(§5.3) | 400 | `VALIDATION_ERROR` |
| JSON 문법 오류, 문자열로 바꿀 수 없는 `body` | 400 | Spring 표준 `ProblemDetail` |
| 행사가 없음, 삭제됨, 볼 수 없음, PUBLIC이 아님 | 404 | `EVENT_NOT_FOUND` |
| 댓글이 없음. 또는 그 행사가 위 404 조건에 해당함 | 404 | `COMMENT_NOT_FOUND` |
| 지운 댓글을 수정함. 작성자가 아닌 사람이 지운 댓글을 지우려 함 | 404 | `COMMENT_NOT_FOUND` |
| 답글에 답글을 씀. 지운 댓글에 답글을 씀 | 409 | `COMMENT_NOT_REPLYABLE` |
| 다른 사람의 댓글을 수정·삭제함 | 403 | `ACCESS_DENIED` |
| 쓰기·답글·수정·삭제가 계정의 요청 한도를 넘음(§7.1). `Retry-After`를 붙인다 | 429 | `TOO_MANY_REQUESTS` |
| 쓰기·답글·수정·삭제에서 잠금 하나를 3초 안에 잡지 못함. 같은 사용자의 탈퇴·상태 변경, 같은 댓글의 다른 쓰기, 행사·부모 댓글 행을 `FOR UPDATE`로 잡거나 지우는 트랜잭션(운영자 `psql` 등)이 끝나지 않았거나 DB가 느림. 행사 수정·취소·삭제는 행사 행을 `FOR NO KEY UPDATE`로 잠가 댓글 쓰기와 서로 기다리지 않는다(§8.1). 아무것도 바뀌지 않는다. `Retry-After`는 붙이지 않는다 | 503 | `COMMENT_BUSY` |

- 새 `code`: `INVALID_COMMENT_ID`, `COMMENT_NOT_FOUND`, `COMMENT_NOT_REPLYABLE`, `PROFILE_REQUIRED`, `COMMENT_BUSY`. `IDENTITY_VERIFICATION_REQUIRED`는 곡 업로드(04 §2.2)가 먼저 정한 code이고, 코드에는 NSU-89가 더하기로 했다(ADR identity_verification/01). 이 작업이 머지될 때 main에 없으면 이 작업이 더하고, 나중에 머지되는 쪽이 중복 선언을 뺀다.
- `PROFILE_REQUIRED`를 받으면 화면은 내 프로필 화면(05·09)으로 안내한다.
- `COMMENT_NOT_REPLYABLE`을 받으면 화면은 목록을 새로 고친다. 정상 화면은 답글 버튼을 최상위 댓글에만 달고, 답글의 답글도 그 최상위 댓글로 보낸다.

## 8. 저장과 동시성

### 8.1 저장

- 새 테이블 `event_comments`에 최상위 댓글과 답글을 함께 둔다. DDL 스케치와 근거는 [ADR event_comments/00](../adr/event_comments/00_public_event_comments.md)에 있다.
- 답글이 1단계이고 부모와 같은 행사라는 것은 DB가 강제한다(복합 FK). 앱의 검사가 빠져도 답글의 답글은 저장되지 않는다.
- 작성자 이름, 본인확인 여부, 답글 수는 저장하지 않는다. 읽을 때 그 주인(프로필, 본인확인, 답글 행)에서 계산한다.
- 스레드 목록의 자리 표시 판정과 `replyCount`는 한 SQL 문장에서 계산한다. 한 문장은 한 시점의 데이터를 보므로, 자리로 남은 댓글의 `replyCount`가 0이 되지 않는다(§4 불변식).
- 두 목록(§5)은 읽기 전용 `REPEATABLE READ` 트랜잭션 하나에서 행사 판정, 댓글, 작성자 계정, 프로필을 읽는다. 모든 조회가 같은 시점을 보므로, 행사를 PUBLIC으로 판정한 시점 뒤에 커밋된 댓글(예: PRIVATE 전환 뒤에 저장된 댓글)은 그 응답에 들어가지 않는다.
- 삭제는 행을 지우지 않는다. `deleted_at`을 채우고 본문을 비운다. 답글 관계와 자리 표시를 지키기 위해서다.
- 쓰기·답글·수정 트랜잭션은 먼저 호출자의 `users` 행을 `FOR SHARE`로 잠근다(§2). 탈퇴와 저장이 겹쳐도, 탈퇴 처리가 정리할 댓글을 놓치지 않게 하기 위해서다. 탈퇴하면 그 회원의 댓글은 삭제 처리하고 본문을 비운다([ADR authentication/02](../adr/authentication/02_account_withdrawal.md) D4).
- 쓰기·답글·수정·삭제 트랜잭션은 잠금 하나를 3초까지만 기다린다(`SET LOCAL lock_timeout = '3s'`, 06 §11.3·09 §5와 같은 방식). 잠금 하나를 3초 안에 잡지 못하면 `503 COMMENT_BUSY`다. 잠금 대기는 잠금마다 따로 3초까지이고, 한 요청이 여러 번 기다릴 수 있다. 기다릴 수 있는 잠금은 작성·답글이 `users` 행과 FK 검사 대상 행(행사, 답글이면 부모 댓글. 그 행을 `FOR UPDATE`로 잡거나 지우는 트랜잭션이 있을 때만 기다린다)으로 최대 3번(약 9초), 수정이 `users` 행과 댓글 행(작성자의 수정만, §7.1)으로 2번, 삭제가 댓글 행 1번이다. 계약이 보장하는 것은 잠금 하나당 3초다. 요청 전체의 상한은 두지 않는다. 클라이언트가 먼저 시간 초과를 내면 서버에서는 그 뒤에 저장될 수 있으므로, 화면은 시간 초과를 실패로 보지 않고 목록을 새로 불러 확인한다(§6). 운영자 `psql`이나 탈퇴 트랜잭션이 행을 오래 잡아도 요청이 연결과 스레드를 무한정 쥐지 않게 하기 위해서다.

### 8.2 동시에 일어나는 일

| 겹치는 일 | 결과 |
|---|---|
| 댓글 쓰기·수정과 행사의 PRIVATE 전환·삭제 | 댓글이 저장되거나 본문이 바뀔 수 있다. 쓰기와 수정은 행사 행을 잠그지 않고 공개 여부를 한 번만 보기 때문이다(수정은 댓글 행 잠금을 기다리기 전에 본다, §7.1). 그 댓글은 숨은 상태다. 다시 PUBLIC이 되면 보인다 |
| 답글 쓰기와 부모 삭제 | `409 COMMENT_NOT_REPLYABLE`이거나, 답글이 저장되고 부모가 자리로 남는다. 둘 다 올바른 상태다 |
| 수정과 삭제 | 삭제가 이긴다. 삭제 뒤에 도착한 수정은 `404 COMMENT_NOT_FOUND`다 |
| 같은 댓글을 두 곳에서 수정 | 수정은 댓글 행을 잠그고 최신 본문과 비교한다. 그래서 나중 저장이 이기고, 앞 저장과 같은 본문이면 `editedAt`을 바꾸지 않는다(§6). 이력은 없다 |
| 같은 댓글을 두 번 삭제 | 둘 다 `204`다 |
| 자리로 남은 최상위 댓글의 마지막 답글 삭제 | 그 스레드가 목록에서 빠진다. 따로 맞출 값이 없다(읽을 때 계산) |
| 프로필 이름 변경·삭제, 탈퇴 | 지난 댓글에 새 이름이 보이거나 `author.name = null`이다 |
| 쓰기와 그 작성자의 정지·탈퇴 | 쓰기가 먼저 `users` 행을 잡으면 정지·탈퇴가 그 커밋을 기다린다. 댓글은 저장된 채로 남고, 탈퇴 처리(NSU-167)는 그 댓글까지 본다. 정지·탈퇴가 먼저 잡으면 쓰기는 그 커밋을 기다린 뒤 `403 ACCESS_DENIED`이고 아무것도 저장되지 않는다 |
| 쓰기 자격 확인 뒤, 저장 전에 작성자가 프로필을 지움 | 댓글이 저장되고 `author.name = null`로 보인다. 프로필 삭제는 계정 상태를 보지 않아 `users` 행을 잠그지 않는다(05 §4, 09 §4.1). 받아들인 위험이다 |

## 9. 로그와 개인정보

- 본문과 작성자 이름은 개인정보다. 로그에 남기지 않는다. 로그에는 `commentId`·`eventId`·`userId`만 남긴다(ADR logging/00 Decision 7·8).
- 작성자 이름은 댓글 테이블에 복사하지 않는다. 그래서 프로필을 지우거나 탈퇴하면 댓글에서도 이름이 사라진다.
- 지운 댓글의 본문은 지울 때 바로 비운다(§6).
- 표시 이름 공개(§4.1)는 개인정보처리방침 갱신(NSU-133, NSU-165)이 함께 가야 한다. 두 이슈는 실사용자에게 서비스를 열기 전에 끝낸다(ADR event_partner_profile/00).

## 10. 테스트 기준

DB가 관여하는 경우(FK, `CHECK`, cursor, 동시 요청)는 실제 PostgreSQL(Testcontainers)로 확인한다.

| 대상 | 경우 |
|---|---|
| 인증 | 토큰 없이 6개 요청 모두 `401` |
| 쓰기 자격 | 정지된 EVENT_PARTNER, 본인확인 안 한 ARTIST, 프로필 없는 사용자의 작성·답글·수정은 각각 `403 ACCESS_DENIED`·`403 IDENTITY_VERIFICATION_REQUIRED`·`403 PROFILE_REQUIRED`이고 행이 생기거나 바뀌지 않는다 |
| 자격 순서 | 정지되고 본인확인도 안 한 ARTIST는 `ACCESS_DENIED`다. 본인확인 안 하고 프로필도 없는 ARTIST는 `IDENTITY_VERIFICATION_REQUIRED`다. 쓰기 자격이 없는 사용자가 없는 행사·틀린 본문으로 보내도 `403`이다 |
| 읽기 자격 | 본인확인 안 한 ARTIST, 정지된 사용자도 두 목록을 읽는다 |
| 행사 조건 | PRIVATE 행사(등록자 포함), 삭제한 행사, 없는 행사에 쓰기·목록은 `404 EVENT_NOT_FOUND`. 취소한 행사와 시작한 행사에는 쓰고 읽는다 |
| 숨은 행사 | PUBLIC 행사에 쓴 댓글은 행사가 PRIVATE이 되면 목록·답글 목록·답글 쓰기·수정이 `404`이고, 다시 PUBLIC이 되면 그대로 보인다. 작성자는 숨은 동안에도 지울 수 있다(`204`). 작성자가 아니면 `404`다 |
| 다른 EVENT_PARTNER | 자기 행사가 아닌 PUBLIC 행사에 쓸 수 있고 `isEventOwner = false`다. 등록자의 댓글은 `isEventOwner = true`다 |
| 본문 | 0자, 공백·줄바꿈·NBSP만, 1001자, NUL, 짝 없는 서로게이트, `LF`·`TAB` 밖의 제어 문자(예: U+0007)는 `400 VALIDATION_ERROR`. 1000자(이모지 1000개 포함)는 통과한다. 앞뒤 공백·줄바꿈은 지워 저장되고, `CRLF`는 `LF`로 저장된다. 가운데 줄바꿈·탭은 남는다 |
| 본문 키 | `body`가 빠지거나 `null`이면 `VALIDATION_ERROR`이며 `ProblemDetail`이 아니다. 깨진 JSON과 빈 요청 본문은 `ProblemDetail`이다 |
| 표시 이름 | ARTIST는 활동명, 소속 있는 EVENT_PARTNER는 소속, 소속 없는 EVENT_PARTNER는 담당자 이름이다. 쓴 뒤 프로필 이름을 바꾸면 목록에 새 이름이 보인다. 프로필을 지우거나 탈퇴하면 `name = null`이다 |
| 답글 1단계 | 답글에 답글은 `409 COMMENT_NOT_REPLYABLE`. 지운 최상위 댓글에 답글도 `409`. DB에 직접 답글의 답글, 다른 행사의 부모를 넣으면 FK가 거절한다 |
| 스레드 목록 | 최신순이고 같은 시각이면 `id` 내림차순이다. 답글은 들어 있지 않다. `replyCount`는 지우지 않은 답글 수다 |
| 자리 표시 | 답글이 있는 최상위 댓글을 지우면 `isDeleted: true`, `body`·`author`·`editedAt`이 `null`, `isMine = false`로 남는다. 자리의 `replyCount`는 남은 답글 수(1 이상)다. 그 답글을 모두 지우면 목록에서 빠진다. 답글 없는 최상위 댓글을 지우면 바로 빠진다 |
| 답글 목록 | 오래된순이다. 지운 답글은 빠진다. 최상위 댓글을 지운 뒤에도 남은 답글을 읽는다. 답글 id로 부르면 `200`, `items: []`. 지운 답글 id와, 남은 답글이 없는 지운 최상위 댓글 id도 `200`, `items: []` |
| cursor | 25개를 `size=10`으로 넘기면 10·10·5개이고 마지막 `nextCursor = null`이다. 빠지거나 겹치는 항목이 없다. 페이지 사이에 앞쪽 항목을 지워도 다음 페이지가 밀리지 않는다. 저장한 시각이 같은 항목이 페이지 경계에 걸려도 `id`로 이어진다(테스트는 저장값을 직접 넣어 만든다). 같은 초 안에서 마이크로초가 다른 두 항목은 저장한 시각 순서다. 형식이 틀린 `cursor`, `size` 0·101·`abc`는 `400 VALIDATION_ERROR`. `size` 없으면 20개 |
| 수정 | 작성자의 수정은 `200`이고 `editedAt`이 채워진다. 같은 본문이면 `editedAt`이 바뀌지 않는다. 다른 사람의 수정은 `403 ACCESS_DENIED`, 지운 댓글 수정은 `404` |
| 삭제 | 작성자의 삭제는 `204`이고, 다시 지워도 `204`다. 다른 사람의 삭제는 `403`이다. 지운 행의 본문과 `edited_at`은 DB에서 `NULL`이다(수정한 뒤 지운 댓글 포함). 정지된 작성자도 자기 댓글을 지운다 |
| 동시 수정·삭제 | 수정과 삭제를 같은 순간에 출발시키면 삭제가 남고, 수정은 `200` 또는 `404`다. 지운 행에 본문이 다시 생기지 않는다 |
| 같은 본문 동시 수정 | 같은 새 본문으로 두 수정을 같은 순간에 출발시키면 둘 다 `200`이고 같은 `editedAt`을 돌려준다. 저장된 `editedAt`은 먼저 저장한 수정의 시각이다 |
| 쓰기와 탈퇴의 겹침 | 두 연결로 확인한다. 다른 연결이 작성자의 `users.status`를 `WITHDRAWN`으로 바꾸고 커밋하지 않은 동안 댓글 쓰기는 기다리고, 그 커밋 뒤 `403 ACCESS_DENIED`이며 행이 생기지 않는다. 반대로 댓글 쓰기 트랜잭션이 `users` 행을 잡은 동안 다른 연결의 상태 `UPDATE`는 그 커밋을 기다린다 |
| 목록의 한 시점 | 두 연결로 확인한다. 목록 GET이 행사를 PUBLIC으로 읽은 뒤(테스트 훅에서 멈춤) 다른 연결이 행사를 PRIVATE으로 바꾸고 댓글을 직접 넣어 커밋해도, 그 GET의 응답에는 새 댓글이 없다 |
| 요청 한도 | 쓰기·답글·수정·삭제를 섞은 11번째는 `429`이고 `Retry-After`는 남은 초(60 이하)다. 시각을 고정한 테스트에서만 `Retry-After: 60`을 기대한다. 깨진 JSON은 한도를 쓰지 않고, 본문 검증 `400`은 1회를 쓴다. 두 목록은 한도를 쓰지 않는다 |
| 잠금 상한 | 다른 연결이 작성자의 `users` 행이나 그 댓글 행을 잠근 채 두면 쓰기·답글·수정·삭제는 약 3초 뒤 `503 COMMENT_BUSY`이고 아무것도 바뀌지 않는다. 연결은 풀로 돌아간다. 행사 수정이 쓰는 잠금(`EventRepository`의 `PESSIMISTIC_WRITE`)으로 행사 행을 잡은 동안에도 댓글 쓰기는 기다리지 않고 `201`이다 |
| 숨은 댓글과 남의 댓글의 잠금 | 다른 연결이 댓글 행을 잠근 채 두어도, 그 댓글의 행사가 PRIVATE이면 수정은 기다리지 않고 바로 `404 COMMENT_NOT_FOUND`이고, 작성자가 아닌 사람의 수정은 바로 `403 ACCESS_DENIED`다(§7.1). 작성자의 수정은 약 3초 뒤 `503 COMMENT_BUSY`다 |
| 쿼리 수 | 스레드 목록 한 페이지(20개, 작성자 20명)의 SQL 수가 항목 수와 관계없이 일정하다 |
| 로그 | 작성·수정·삭제 로그에 본문과 이름이 남지 않는다 |
| 문서 | 에러 표의 상태·`code`가 컨트롤러의 `@ApiResponse`와 같다(`OpenApiDocsIntegrationTest`) |

## 11. 예시

댓글 쓰기:

```http
POST /api/v1/events/01a1f677-aa80-7c2a-9b11-5d6f0e2a9c01/comments
Authorization: Bearer {ARTIST, 본인확인 완료, 프로필 있음}
Content-Type: application/json

{"body": "리허설은 몇 시부터인가요?"}
```

```http
HTTP/1.1 201 Created

{"id": "01a201a3-0698-7f60-8c13-6a5e9d2f1b07", "parentId": null, "body": "리허설은 몇 시부터인가요?",
 "author": {"role": "ARTIST", "name": "달빛밴드", "isEventOwner": false},
 "isMine": true, "isDeleted": false, "createdAt": "2026-11-22T14:03:11+09:00", "editedAt": null, "replyCount": 0}
```

스레드 목록(두 번째 항목은 답글이 남은 지운 댓글):

```http
GET /api/v1/events/01a1f677-aa80-7c2a-9b11-5d6f0e2a9c01/comments?size=2
```

```json
{
  "items": [
    {"id": "01a201e0-32c0-7b10-9a77-2f4c1d0e8b52", "parentId": null, "body": "주차 가능한가요?",
     "author": {"role": "EVENT_PARTNER", "name": "남서울문화재단", "isEventOwner": true},
     "isMine": false, "isDeleted": false, "createdAt": "2026-11-22T15:10:00+09:00",
     "editedAt": "2026-11-22T15:12:40+09:00", "replyCount": 2},
    {"id": "01a201a3-0698-7f60-8c13-6a5e9d2f1b07", "parentId": null, "body": null, "author": null,
     "isMine": false, "isDeleted": true, "createdAt": "2026-11-22T14:03:11+09:00", "editedAt": null, "replyCount": 1}
  ],
  "nextCursor": "djE6MTc5NTMyMzc5MTAwMDAwMDowMWEyMDFhMy0wNjk4LTdmNjAtOGMxMy02YTVlOWQyZjFiMDc"
}
```

답글에 답글:

```http
POST /api/v1/comments/01a201e9-cfb0-7c3d-8e44-0b9c7d6e5f13/replies
```

```json
{"code": "COMMENT_NOT_REPLYABLE", "message": "이 댓글에는 답글을 달 수 없습니다."}
```

## 12. 함께 바뀌는 문서

| 문서 | 바꾸는 것 | 시점 |
|---|---|---|
| 00 §5·§9 | §5.3 cursor 규칙을 §5.1 cursor 방식으로 더하고, §9의 "cursor 방식 페이지네이션" 행을 지운다 | 이 PR(2026-12-02 지휘 세션에 알림) |
| 00 §10.1 | 태그 목록에 `댓글`을 더한다 | 이 PR |
| 05 §0 | "다른 사용자에게 보여 주는 프로필 조회"는 여전히 범위 밖이고, 댓글 작성자 표시 이름(10 §4.1)만 보인다는 한 줄 | 이 PR |
| 09 §0 | 활동명이 댓글 작성자 표시로 로그인 사용자 모두에게 보인다는 한 줄 | 이 PR |
| `RequestBudget`, `config/user-request-limit.properties` | `COMMENT(MEMORY_FALLBACK)` 상수, `capacity=10`·`refill-every=PT1M` 설정 | 이 PR |
| `ErrorCode` | `INVALID_COMMENT_ID`, `COMMENT_NOT_FOUND`, `COMMENT_NOT_REPLYABLE`, `PROFILE_REQUIRED`, `COMMENT_BUSY`, (main에 없으면) `IDENTITY_VERIFICATION_REQUIRED` | 이 PR |

# 관심 아티스트 API

EVENT_PARTNER가 추천 결과나 아티스트 프로필에서 본 아티스트를 저장하고, 마이페이지에서 목록으로 다시 보고, 해제하는 API다. 목록은 저장한 EVENT_PARTNER 본인만 본다.

- 구현 이슈: NSU-235(GitHub #404)
- 요구사항: SSOT 초안 `SEARCH-163`(관심 아티스트. v1.33 초안으로 제안, ADR "넘기는 것"), `EVT-041`(EVENT_PARTNER 주요 기능), `MVP-125`(마이페이지), `ART-028`(출연료는 EVENT_PARTNER에게만 공개), `AUTH-162`(탈퇴 때 DB 개인정보 즉시 파기, `SUSPENDED`는 파기하지 않음), `SEC-120`(개인정보 최소화)
- 결정 기록: [saved_artists/00 관심 아티스트 API](../adr/saved_artists/00_saved_artists_api.md)
- 관련 계약: [02 추천 응답](./02_recommendation_trust_and_new_artist.md) §2.1(`artistId`·`artist`·`trustProfile`), [09 아티스트 프로필](./09_artist_profile.md) §3(프로필 필드와 빈 값)·§4.2(열람 대상 규칙), [01 Trust Profile](./01_trust_profile.md) §4, [16 프로필 이미지](./16_profile_image.md) §5(`profileImageUrl`), [11 공연 가능 일정](./11_artist_schedules.md)(잠금과 삽입 가드의 본보기)
- 용어: [용어집 (CONTEXT)](https://linear.app/nsu-capstone/document/용어집-context-475370673105). "관심 아티스트(Saved Artist)" 항목은 이 PR과 함께 더하도록 요청한다(ADR "넘기는 것")
- 공통 규칙: [00_conventions.md](./00_conventions.md). 에러 형식과 공통 `code`는 [ADR-007](../adr/ADR-007-spring-backend-global-exception-handling.md)을 따른다. Scalar 태그 이름은 `관심 아티스트`다(00 §10.1 목록에 더한다)

> 상태: Proposed. 2026-12-10 NSU-235 설계 세션(design-nsu-235)에서 정했다. 탈퇴할 때 계정 상태 트리거로 지우는 것(§6.3)은 2026-12-10 지휘 세션 결정이다. 문서 번호는 18이다(17은 NSU-234가 쓴다).

---

## 0. 범위

| 이 문서가 정한다 | 이 문서가 정하지 않는다 |
|---|---|
| 관심 아티스트의 목록·저장·해제(§1~§4) | 아티스트에게 저장 사실이나 저장한 사람 수를 알리기(만들지 않는다, §7) |
| 목록 항목의 필드, 정렬, 목록에 보이는 대상(§2) | 추천 순위·Eligibility·Trust Profile에 쓰기(쓰지 않는다, §7) |
| 응답 상태와 오류, 검사 순서, 요청 한도(§5) | 메모·폴더·정렬 바꾸기 같은 정리 기능(ADR Excluded) |
| 저장 개수 상한, 동시성, 정지·탈퇴 처리(§6) | 탈퇴 기능 자체(탈퇴 API, 상태 변경, 토큰 무효화. NSU-167) |
| 로그와 개인정보(§7), 화면이 바꿀 것(§9), 테스트 기준(§10) | ARTIST·비로그인 사용자의 관심 아티스트(두지 않는다) |

## 1. 엔드포인트

| 동작 | 메서드·경로 | 호출 주체 | 성공 |
|---|---|---|---|
| 목록 | `GET /api/v1/me/saved-artists?page={page}&size={size}` | EVENT_PARTNER(계정 상태 무관) | `200` + 페이지(§2) |
| 저장 | `PUT /api/v1/me/saved-artists/{artistId}` | `ACTIVE` EVENT_PARTNER | `204` |
| 해제 | `DELETE /api/v1/me/saved-artists/{artistId}` | EVENT_PARTNER(계정 상태 무관) | `204` |

- 모든 요청에 `Authorization: Bearer {accessToken}`이 필요하다(00 §7).
- `/me` 경로의 대상은 토큰의 `sub` 사용자다(00 §1).
- `artistId`는 `role = ARTIST`인 사용자의 `users.id`다(00 §6). 추천 응답의 `recommendations[].artistId`(02 §2.1), 아티스트 프로필 열람(09)과 Trust Profile(01)의 `artistId`와 같은 값이다.
- `artistId`는 정규형 UUID(8-4-4-4-12자리, 대소문자 구분 없음)만 받는다. `1-2-3-4-5` 같은 축약형은 `400 INVALID_ARTIST_ID`다(09 §1과 같다).
- 저장과 해제는 요청 본문을 받지 않는다. 본문을 보내도 읽지 않는다. 본문 크기 상한은 00 §12 그대로다.
- 저장은 멱등이다. `ACTIVE` EVENT_PARTNER가 이미 저장한 `ACTIVE` 아티스트를 다시 저장하면 `204`이고, 처음 저장한 시각(`savedAt`)과 목록의 순서가 그대로다. 그래서 멱등 키(`Idempotency-Key`) 없이 다시 보내도 된다.
  - 호출자나 대상의 상태는 기존 저장 여부보다 먼저 본다(§3의 1·2번). 첫 저장 뒤 호출자가 정지되면 다시 저장은 `403 ACCESS_DENIED`, 대상이 정지되면 `404 ARTIST_NOT_FOUND`다. 어느 쪽이든 기존 행은 그대로 남는다.
- 해제도 멱등이다. 저장하지 않은 아티스트, 없는 사용자, 지금 볼 수 없는 아티스트를 해제해도 `204`다.
- 저장·해제의 응답에는 본문이 없다. 처음 저장과 다시 저장을 응답으로 구분하지 않는다.
- 아티스트 한 명을 저장했는지만 묻는 API는 없다. 화면은 목록으로 저장한 아티스트의 집합을 만든다(§9).
- 이 API는 REST 성숙도 2단계로 설계한다. 응답에 링크(HATEOAS)를 넣지 않는다.

## 2. 목록

### 2.1 요청

| 파라미터 | 규칙 |
|---|---|
| `page` | 0부터 시작하는 정수. 기본 `0` |
| `size` | 1~100 정수. 기본 `20` |

- 정수가 아니거나 범위를 벗어나면 `400 VALIDATION_ERROR`다(00 §5, 03 §6 내 행사 목록과 같다).
- 마지막 페이지를 넘긴 `page`는 `200`과 `items: []`다(00 §5).

### 2.2 응답

00 §5의 offset 페이지다. `{"items": [...], "page": 0, "size": 20, "totalElements": 2, "totalPages": 1}`

`items[]`:

| 필드 | 타입 | 설명 |
|---|---|---|
| `artistId` | UUID 문자열 | 저장한 아티스트의 `users.id` |
| `savedAt` | 시각(00 §4) | 처음 저장한 시각. 다시 저장해도 바뀌지 않는다 |
| `artist.name` | 문자열 또는 `null` | 활동명. 프로필이 없으면 `null`(09 §3) |
| `artist.profileImageUrl` | 문자열 또는 `null` | 프로필 이미지 서명 주소(16 §5). 이미지가 없거나 주소를 만들지 못하면 `null` |
| `artist.artistTypes` | enum 배열 | 공연 형태. 09 §3과 같은 순서. 없으면 `[]` |
| `artist.genres` | enum 배열 | 장르. 09 §3과 같은 순서. 없으면 `[]` |
| `artist.regionCodes` | 문자열 배열 | 공연 가능 지역. 09 §3과 같은 규칙. 없으면 `[]` |
| `artist.feeMin` | 정수 또는 `null` | 출연료 최소(원). 09 §3 |
| `artist.feeMax` | 정수 또는 `null` | 출연료 최대(원). 09 §3 |
| `trustProfile` | 객체 | 그 아티스트의 Trust Profile. 01 §4와 같은 객체이고, 추천 응답(02 §2.1)의 `trustProfile`과 같은 모양이다 |

- 정렬: DB에 기록한 저장 시각(`saved_at`, 마이크로초) 내림차순(최근에 저장한 아티스트가 먼저), 그 시각이 정확히 같을 때만 `artistId` 내림차순이다.
  - 응답의 `savedAt`은 00 §4대로 초 단위다. 그래서 같은 초에 저장한 항목은 `savedAt`이 같아도 `artistId` 순서가 아닐 수 있다.
  - 화면은 서버가 준 순서를 그대로 쓴다. `savedAt`이나 `artistId`로 다시 정렬하지 않는다.
- 목록과 `totalElements`에는 지금 `ACTIVE`인 ARTIST만 들어간다.
  - 정지(`SUSPENDED`)된 아티스트의 저장은 지우지 않고 목록과 개수에서만 뺀다. 정지가 풀리면 원래 `savedAt` 자리로 다시 나온다.
  - 탈퇴한 아티스트의 저장은 탈퇴할 때 지워진다(§6.3).
  - 빠진 아티스트를 "볼 수 없음" 같은 자리 표시로 남기지 않는다. 남기면 그 아티스트가 정지됐다는 사실이 드러난다. 09 §4.2가 정지와 탈퇴를 같은 `404`로 감추는 것과 같은 이유다.
- 프로필이 없는 `ACTIVE` 아티스트도 나온다. 그 항목의 `artist`는 09 §3 불변식의 빈 값이다(`name`·`feeMin`·`feeMax`가 `null`, 목록은 `[]`). `profileImageUrl`은 프로필과 따로 있다.
- `artist`는 마이페이지 카드를 추가 호출 없이 그리기 위한 요약이다. 소개(`bio`)와 프로필 저장 시각(`updatedAt`)은 넣지 않는다. 자세한 프로필은 09 열람 API로 본다.
- 목록, 개수, 프로필, Trust Profile은 같은 DB 스냅숏에서 읽은 한 시점의 값이다. 이미지 주소는 그 읽기가 끝난 뒤 DB 트랜잭션 밖에서 만든다(16 §5).
- 응답은 서명 주소를 담으므로 캐시하지 않는다. `Cache-Control`에 `no-store`가 들어간다(Spring Security 기본 머리글, 16 §5와 같다).
- 항목에는 이메일·휴대폰과 EVENT_PARTNER의 식별자를 담지 않는다.

## 3. 저장

`PUT /api/v1/me/saved-artists/{artistId}`는 다음 순서로 판단한다.

1. 호출자 계정이 `ACTIVE`가 아니면 `403 ACCESS_DENIED`다.
2. 대상이 `ACTIVE` ARTIST가 아니면 `404 ARTIST_NOT_FOUND`다. 없는 사용자, ARTIST가 아닌 사용자, 정지·탈퇴한 아티스트를 구분하지 않는다(09 §4.2와 같다).
3. 이미 저장했으면 아무것도 바꾸지 않고 `204`다.
4. 처음 저장이고 보이는 저장(목록의 `totalElements`)이 이미 100명이면 `409 SAVED_ARTIST_LIMIT_EXCEEDED`다.
5. 저장하고 `204`다. `savedAt`은 서버 시계로 정한다.

- 상한 100명은 목록에 보이는 저장만 센다. 정지된 아티스트의 숨은 저장은 세지 않는다. 세면 화면에는 99명인데 `409`가 나와, 그 차이로 정지 사실이 드러나기 때문이다.
- 정지가 풀리면 보이는 저장이 100명을 넘을 수 있다. 그때도 목록은 모두 보여 준다(페이지를 넘겨서). 새 저장은 100명 아래로 줄 때까지 `409`다.
- 이미 저장한 아티스트는 상한 검사보다 먼저 `204`다. 그래서 100명을 채운 뒤에도 같은 요청을 다시 보내면 `204`다.
- 정지된 아티스트는 새로 저장할 수 없다(2번의 `404`). 이미 저장해 둔 정지 아티스트의 행은 그대로 둔다.

## 4. 해제

- `DELETE /api/v1/me/saved-artists/{artistId}`는 그 저장 행을 지우고 `204`다. 행이 없어도 `204`다.
- 대상 아티스트가 있는지, 어떤 상태인지 확인하지 않는다. 그래서 정지된 아티스트의 숨은 저장도 지울 수 있고, 응답으로 대상의 상태를 알 수 없다.
- 호출자 계정 상태를 보지 않는다. 정지된 EVENT_PARTNER도 해제할 수 있다. 정보주체가 자기 정보를 지우는 요구(개인정보보호법 §36)를 막지 않기 위해서다. 해제는 정보를 줄이기만 하므로 정지된 계정에 허용해도 위험이 없다(09 §4.1 삭제와 같다).
- 전체 해제나 여러 명을 한 번에 해제하는 요청은 없다.
- 정지된 아티스트의 숨은 저장은 목록에 나오지 않으므로, 다른 기기에서는 화면이 그 `artistId`를 모를 수 있다. 이때 EVENT_PARTNER는 처리방침의 개인정보 열람·삭제 요구 창구로 관심 아티스트 삭제를 요구할 수 있다. 운영자는 본인 확인 뒤 그 EVENT_PARTNER의 저장 행을 지운다(숨은 행 포함, 정지 여부는 알리지 않는다). 지울 행은 탈퇴 트리거와 같은 `(event_partner_id, artist_id)` 순서로 잠그고, 잠근 키만 지운다(한 문장, ADR "넘기는 것"). 잠근 뒤 커밋된 새 저장은 지우지 않는다. 같은 계정의 탈퇴와 교착하지 않게 하기 위해서다(§6.3). 절차는 ADR "넘기는 것"(운영 절차)에 있다. 탈퇴하면 모두 지워진다.

## 5. 응답 상태와 오류

오류 본문은 ADR-007의 `{code, message}`다. 새 `code`는 `SAVED_ARTIST_LIMIT_EXCEEDED`(409)와 `SAVED_ARTIST_BUSY`(503) 둘이다.

프로필 이미지 정보를 읽거나 주소를 만들지 못해도 오류가 아니다. 목록은 그대로이고 그 항목의 `profileImageUrl`만 `null`이다(16 §5).

| 상황 | HTTP | `code` |
|---|---|---|
| 토큰 없음·만료·서명 오류 | 401 | `AUTHENTICATION_REQUIRED` |
| 시연 서버(`DEMO`)에서 허용 목록 밖 계정의 저장·해제 | 403 | `DEMO_WRITE_NOT_ALLOWED` |
| ARTIST가 부름(세 경로 모두) | 403 | `ACCESS_DENIED` |
| 저장에서 호출자 계정이 `ACTIVE`가 아님. `SUSPENDED`이거나, 인증을 통과한 뒤 저장 트랜잭션이 계정을 잠그고 다시 볼 때 탈퇴가 이미 커밋됨 | 403 | `ACCESS_DENIED` |
| 탈퇴(`WITHDRAWN`)가 커밋된 뒤 기존 토큰으로 새로 시작한 요청(세 경로 모두). NSU-167의 공통 인증 검사가 정한다([authentication/02](../adr/authentication/02_account_withdrawal.md) D3, 07 §6) | 401 | `AUTHENTICATION_REQUIRED` |
| 목록의 `page`·`size`가 정수가 아니거나 범위 밖 | 400 | `VALIDATION_ERROR` |
| 저장·해제의 `artistId`가 정규형 UUID가 아님 | 400 | `INVALID_ARTIST_ID` |
| 저장 대상이 없음, ARTIST가 아님, `ACTIVE`가 아님 | 404 | `ARTIST_NOT_FOUND` |
| 처음 저장인데 보이는 저장이 이미 100명 | 409 | `SAVED_ARTIST_LIMIT_EXCEEDED` |
| 저장·해제가 계정의 요청 한도를 넘음(아래). `Retry-After`를 붙인다 | 429 | `TOO_MANY_REQUESTS` |
| 저장·해제에서 잠금 하나를 3초 안에 잡지 못했거나 교착으로 끊김. 같은 사용자의 탈퇴·상태 변경이나 운영자 작업이 끝나지 않았거나 DB가 느림. 아무것도 바뀌지 않는다. `Retry-After`는 붙이지 않는다 | 503 | `SAVED_ARTIST_BUSY` |
| 서버 오류 | 500 | `INTERNAL_SERVER_ERROR` |

검사 순서:

- 목록: `401` → `403 ACCESS_DENIED`(역할) → `400 VALIDATION_ERROR` → `200`
- 저장: `401` → `403 DEMO_WRITE_NOT_ALLOWED` → `403 ACCESS_DENIED`(역할) → `429 TOO_MANY_REQUESTS` → `400 INVALID_ARTIST_ID` → `403 ACCESS_DENIED`(계정 상태) → `404 ARTIST_NOT_FOUND` → `204`(이미 저장함) → `409 SAVED_ARTIST_LIMIT_EXCEEDED` → `204`. 계정 상태 확인부터 저장까지 잠금 하나라도 3초 안에 잡지 못하면 `503 SAVED_ARTIST_BUSY`다
- 해제: `401` → `403 DEMO_WRITE_NOT_ALLOWED` → `403 ACCESS_DENIED`(역할) → `429 TOO_MANY_REQUESTS` → `400 INVALID_ARTIST_ID` → `204`. 삭제 문장이 행 잠금을 3초 안에 잡지 못하면 `503 SAVED_ARTIST_BUSY`다

순서의 이유:

- 역할은 `SecurityConfig`의 URL 규칙이 컨트롤러 전에 막는다. 컨트롤러의 `@PreAuthorize`는 두 번째 방어선이다.
- 계정 상태(`403`)는 대상 확인(`404`)보다 먼저다. 호출자 자신의 조건을 먼저 보는 것은 09 §4.1(계정 상태 → 본문 검증)과 같다. 그래서 정지된 EVENT_PARTNER는 대상이 있는지 알 수 없다.
- 대상 확인(`404`)은 상한(`409`)보다 먼저다. 볼 수 없는 아티스트를 저장하려는 요청에 상한을 알려 줄 이유가 없다.
- 이미 저장했는지는 상한보다 먼저 본다. 같은 요청을 다시 보내면 같은 결과(`204`)여야 하기 때문이다.
- 해제는 계정 상태와 대상을 보지 않는다(§4).
- 목록은 계정 상태를 보지 않는다. 본인 정보 조회가 계정 상태를 보지 않는 기존 규칙(01 §3, 09 §4.1의 본인 조회)과 같다. 정지된 EVENT_PARTNER도 만료 전 토큰(최대 30분)으로 자기 목록을 볼 수 있다(09 §6과 같은 받아들인 위험).
- 이 문서에서 "계정 상태를 보지 않는다"는 정지(`SUSPENDED`)를 말한다. 탈퇴가 커밋된 뒤 새로 시작한 요청은 세 경로 모두 인증 단계에서 `401`이다(authentication/02 D3, NSU-167이 구현). NSU-167 전에는 탈퇴한 호출자의 저장이 계정 상태 확인에서 `403`이다. 탈퇴와 겹쳐 인증을 이미 통과한 저장도 계정 상태 확인에서 `403`이다(§6.3 표).
- 시연 서버 검사(00 §8)는 인증 바로 다음이다. 전역 필터(NSU-158)가 `GET`·`HEAD`·`OPTIONS`가 아닌 요청을 거른다. 목록은 이 검사를 받지 않는다.
- 저장·해제는 새 계정별 요청 한도 "관심 아티스트"(`SAVED_ARTIST`)를 함께 쓴다([ADR user_request_limit/00](../adr/user_request_limit/00_per_account_request_limits.md) 표, NSU-100). 연달아 20건, 그 뒤 10초마다 1건이다(1시간 최대 380건). 숫자는 설정값이다.
  - `429`보다 앞의 거절(`401`, 시연 서버 `403`, 역할 `403`)은 한도를 쓰지 않는다.
  - `400 INVALID_ARTIST_ID`, 계정 상태 `403`, `404`, `409`, `503 SAVED_ARTIST_BUSY`는 1회를 쓴다. `429`로 거절된 요청은 세지 않는다.
  - `Retry-After`는 1건을 다시 보낼 수 있을 때까지 남은 초다.
  - Redis를 쓸 수 없으면 서버 메모리로 센다(`MEMORY_FALLBACK`). 그래서 이 한도 때문에 `503`이 나지는 않는다.
  - 목록은 한도를 쓰지 않는다.

## 6. 저장과 동시성

### 6.1 표

- 저장은 `saved_artists` 표 한 행이다. 행은 (EVENT_PARTNER, 아티스트) 쌍과 처음 저장한 시각이다.
- 기본 키가 `(event_partner_id, artist_id)`라서 같은 쌍은 동시 요청에서도 한 행이다.
- 두 열은 모두 `users.id`를 참조한다. FK에 `ON DELETE`는 없다. `users` 행은 탈퇴해도 남기 때문이다.
- 목록 정렬과 같은 순서의 인덱스(`event_partner_id, saved_at DESC, artist_id DESC`)를 둔다(00 §5). 아티스트가 탈퇴할 때 그 아티스트의 행을 찾는 인덱스(`artist_id, event_partner_id`)도 둔다.
- 새 행은 `ACTIVE` EVENT_PARTNER가 `ACTIVE` ARTIST를 저장할 때만 들어간다. 삽입 가드 트리거(`BEFORE INSERT`)가 같은 트랜잭션에서 두 `users` 행을 EVENT_PARTNER, 아티스트 순서로 `FOR SHARE` 잠그고 확인한다. 어기면 SQLSTATE `23514`다.
  - API 밖의 작성 경로(운영자 SQL)에도 걸린다.
  - API 응답은 바뀌지 않는다. 앞의 확인(§3의 1·2번)이 `403`·`404`로 먼저 막는다.
- 행의 EVENT_PARTNER나 아티스트를 바꾸는 UPDATE는 쌍 고정 트리거가 `users`를 잠그지 않고 거절한다(`23514`).

### 6.2 저장·해제 트랜잭션

저장은 한 트랜잭션(`READ COMMITTED`)에서 다음 순서로 한다.

1. 호출자 `users` 행을 `FOR SHARE`로 잠그고 `ACTIVE`인지 본다.
2. 대상 `users` 행을 `FOR SHARE`로 잠그고 `ACTIVE` ARTIST인지 본다.
3. EVENT_PARTNER별 잠금 `pg_advisory_xact_lock(hashtextextended('saved_artists:' || event_partner_id, 0))`을 잡는다.
4. 그 쌍의 행이 있으면 끝낸다.
5. 보이는 저장 수를 센다.
6. `INSERT … ON CONFLICT DO NOTHING`으로 넣는다.

- 같은 EVENT_PARTNER의 저장은 3번 잠금에서 차례로 처리된다. 그래서 동시에 보내도 상한 100명을 넘지 않는다.
  - 이 보장은 5번이 3번 잠금 뒤의 새 스냅숏으로 앞선 저장의 커밋을 세는 데 기댄다. 그래서 격리 수준을 DB 기본값에 맡기지 않고 저장 트랜잭션에 `READ COMMITTED`를 지정한다. DB 기본값이 `REPEATABLE READ`여도 같다.
- 다른 EVENT_PARTNER끼리는 서로 기다리지 않는다. 같은 아티스트를 여러 EVENT_PARTNER가 저장해도 2번은 공유 잠금이라 서로 기다리지 않는다.
- 상한은 API만 지킨다. DB 제약이 아니므로 운영자 SQL은 상한을 넘을 수 있다.
- 해제는 `DELETE … WHERE event_partner_id = ? AND artist_id = ?` 한 문장이다. EVENT_PARTNER별 잠금은 잡지 않는다.
  - 해제 트랜잭션도 `READ COMMITTED`를 지정한다. DB 기본값이 `REPEATABLE READ`면 같은 행을 먼저 지운 해제나 탈퇴가 커밋된 뒤 기다리던 `DELETE`가 `40001`로 실패해 `500`이 된다. `READ COMMITTED`에서는 이미 지워진 행을 건너뛰고 `204`다.
- 저장·해제 트랜잭션은 잠금 하나를 3초까지만 기다린다(`SET LOCAL lock_timeout = '3s'`, 09 §5와 같은 방식).
  - 상한은 잠금 획득 시도마다 따로 걸린다. 행 잠금과 EVENT_PARTNER별 잠금 모두 같다. 요청 전체의 대기 시간에는 상한을 두지 않는다.
  - 한 잠금이라도 3초를 넘거나 교착(`40P01`)으로 끊기면 `503 SAVED_ARTIST_BUSY`이고 아무것도 바뀌지 않는다.

### 6.3 정지와 탈퇴

- 정지(`SUSPENDED`)는 저장 행을 지우지 않는다(SSOT `AUTH-162`: `SUSPENDED`는 파기하지 않는다). 정지된 아티스트는 목록에서 빠지고(§2.2), 정지된 EVENT_PARTNER는 새로 저장할 수 없다(§3).
- 탈퇴하면 그 사용자의 저장 행을 즉시 지운다.
  - 저장한 EVENT_PARTNER가 탈퇴하면 그 사람의 목록 전체를 지운다.
  - 저장된 아티스트가 탈퇴하면 그 아티스트를 저장한 모든 행을 지운다.
- 지우는 장치는 계정 상태 트리거다. `users.status`가 `WITHDRAWN`으로 바뀌는 UPDATE의 같은 트랜잭션에서 트리거(`AFTER UPDATE OF status`, V31)가 지운다.
  - 조건은 프로필 이미지(V29)와 같다: `NEW.status = 'WITHDRAWN' AND OLD.status IS DISTINCT FROM 'WITHDRAWN'`.
  - 탈퇴 기능은 NSU-167이 만든다. 탈퇴 절차가 이 표를 따로 지울 필요는 없다.
- 탈퇴 트랜잭션이 `READ COMMITTED`가 아니면 트리거가 예외를 던져 탈퇴를 롤백한다. `REPEATABLE READ` 스냅숏은 탈퇴 직전에 커밋된 저장을 보지 못해 행이 남을 수 있기 때문이다.
- 트리거는 지울 행을 먼저 `(event_partner_id, artist_id)` 순서로 잠근 뒤 지운다. 그래서 탈퇴끼리 겹쳐도 교착하지 않는다.

| 동시에 일어난 일 | 결과 |
|---|---|
| 같은 아티스트의 저장 두 개 | 둘 다 `204`이고 행은 하나다. `savedAt`은 먼저 처리된 요청의 시각이다 |
| 보이는 저장 99명에서 다른 아티스트 두 명의 저장 | 하나는 `204`, 하나는 `409`다. 보이는 저장은 100명이다 |
| 같은 아티스트의 저장과 해제 | 보장하는 것은 하나다. 저장 성공 응답을 받은 뒤 보낸 해제는 그 행을 지운다. 두 요청이 겹치면 해제가 `204`를 받아도 저장이 남을 수 있다. 저장의 INSERT가 커밋되기 전에 시작한 `DELETE` 문장은 그 행을 보지 못하기 때문이다(09 §5와 같다). 화면은 같은 아티스트의 다음 요청을 앞 요청의 응답 뒤에 보낸다(§9) |
| 저장과 저장한 EVENT_PARTNER의 탈퇴 | 탈퇴가 먼저 `users` 행을 잡으면 저장은 탈퇴의 커밋을 기다린 뒤 `403 ACCESS_DENIED`이고 행이 생기지 않는다. 저장이 먼저 잡으면 탈퇴가 저장의 커밋을 기다린 뒤 트리거가 그 행을 지운다 |
| 저장과 대상 아티스트의 탈퇴 | 탈퇴가 먼저면 저장은 기다린 뒤 `404 ARTIST_NOT_FOUND`이고 행이 생기지 않는다. 저장이 먼저면 탈퇴가 기다린 뒤 트리거가 그 행을 지운다 |
| 저장과 대상 아티스트의 정지 | 정지가 먼저면 저장은 기다린 뒤 `404`다. 저장이 먼저면 정지가 저장의 커밋을 기다리고, 행은 남아 목록에서 빠진다 |
| 탈퇴 여럿(같은 행을 함께 지우는 경우 포함) | 각 탈퇴는 자기 `users` 행 하나를 잡고, 저장 행은 같은 순서로 잠근다. 교착 없이 모두 끝나고 관련 행이 모두 지워진다 |
| 목록 조회 중 저장·해제·정지 | 목록은 한 스냅숏의 값이다. 바뀐 것은 다음 조회에 나온다 |

## 7. 로그와 개인정보

- 관심 아티스트 목록은 저장한 EVENT_PARTNER의 관심 정보다. 그 EVENT_PARTNER만 본다.
- 아티스트와 다른 회원은 누가 자기를 저장했는지, 몇 명이 저장했는지 알 수 없다. 이 정보를 내보내는 API·알림·순위·통계를 만들지 않는다. Trust Profile, 추천 순위, Eligibility, 관리자 화면에도 쓰지 않는다.
- 저장 쌍(누가 누구를)은 로그에 남지 않는다.
  - 요청 완료 줄은 원본 주소가 아니라 경로 패턴(`/api/v1/me/saved-artists/{artistId}`)을 남긴다([ADR logging/00](../adr/logging/00_structured_logs_and_request_id.md) Decision 5).
  - 이 모듈의 로그 문장은 잠금 대기 초과·교착 WARN 하나다. 사용자·아티스트 식별자 없이 SQLSTATE만 남긴다.
  - 배포 nginx 접근 로그는 메서드, 실제 경로, 상태를 남긴다(`nsu_access`). 그래서 어떤 아티스트 UUID에 저장·해제 요청이 있었는지는 nginx 줄에 남는다. 이것은 요청 줄의 경로를 남기기로 한 [logging/00](../adr/logging/00_structured_logs_and_request_id.md) Decision 7의 경계(사람 결정)를 따른 것이다. nginx 줄에는 계정 식별자가 없고, 같은 요청 ID로 이어지는 이 흐름의 앱 로그 줄에도 없다. 그래서 "누가" 저장했는지는 로그로 이어지지 않는다. 이 PR에서는 이 기록을 그대로 둔다(2026-12-11 사용자 결정). 접근 로그의 ID 경로 가림 여부와 보관 기간은 실사용자 공개 전에 NSU-244가 정한다.
- 출연료는 EVENT_PARTNER에게만 공개한다(`ART-028`). 이 API는 EVENT_PARTNER만 부르므로 09 열람과 같은 범위다.
- 새로 모으는 개인정보(저장한 EVENT_PARTNER, 아티스트, 저장 시각)는 처리방침에 적는다(NSU-165, ADR "넘기는 것"). 해제하거나 탈퇴하면 바로 지운다.

## 8. 예시

목록:

```http
GET /api/v1/me/saved-artists?page=0&size=20
Authorization: Bearer {accessToken}
```

```json
{
  "items": [
    {
      "artistId": "0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e6f",
      "savedAt": "2026-12-10T14:05:00+09:00",
      "artist": {
        "name": "활동명",
        "profileImageUrl": "https://...",
        "artistTypes": ["SOLO"],
        "genres": ["POP", "TROT"],
        "regionCodes": ["11", "26"],
        "feeMin": 500000,
        "feeMax": 1500000
      },
      "trustProfile": { }
    },
    {
      "artistId": "0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e70",
      "savedAt": "2026-12-09T20:31:12+09:00",
      "artist": {
        "name": null,
        "profileImageUrl": null,
        "artistTypes": [],
        "genres": [],
        "regionCodes": [],
        "feeMin": null,
        "feeMax": null
      },
      "trustProfile": { }
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 2,
  "totalPages": 1
}
```

`trustProfile`은 01 §4 예시와 같은 객체다. 두 번째 항목은 프로필을 아직 저장하지 않은 `ACTIVE` 아티스트다.

저장과 해제:

```http
PUT /api/v1/me/saved-artists/0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e6f
Authorization: Bearer {accessToken}

HTTP/1.1 204 No Content
```

```http
DELETE /api/v1/me/saved-artists/0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e6f
Authorization: Bearer {accessToken}

HTTP/1.1 204 No Content
```

상한:

```json
{ "code": "SAVED_ARTIST_LIMIT_EXCEEDED", "message": "관심 아티스트는 100명까지 저장할 수 있습니다." }
```

볼 수 없는 아티스트(없음, 정지, 탈퇴, ARTIST가 아님):

```json
{ "code": "ARTIST_NOT_FOUND", "message": "아티스트를 찾을 수 없습니다." }
```

## 9. 화면이 바꿀 것

- 저장 값을 브라우저 저장소(`hm-mvp-saved-v1`)에서 이 API로 옮긴다.
  - 브라우저에 저장한 화면용 id는 서버의 `artistId`가 아니고 계정에 묶여 있지도 않다. 그래서 서버로 옮기지 않는다. 연결한 뒤 브라우저 값은 지우고, 사용자는 다시 저장한다.
- 저장 버튼 상태: 저장 버튼이 있는 화면에 들어올 때 `GET ?page=0&size=100`으로 저장한 `artistId` 집합을 만든다. `totalPages`가 1보다 크면(정지가 풀려 100명을 넘은 경우) 다음 페이지도 읽는다.
- 저장: 추천 카드의 `artistId`(02 §2.1)로 `PUT`한다. `204`면 집합에 더한다.
- 해제: `DELETE`가 `204`면 집합에서 뺀다.
- 같은 아티스트의 저장·해제는 앞 요청의 응답을 받은 뒤 다음 요청을 보낸다(§6.3 표).
- 오류:
  - `404 ARTIST_NOT_FOUND`: 지금 그 아티스트를 볼 수 없다고 알리고 집합에서 뺀다.
  - `409 SAVED_ARTIST_LIMIT_EXCEEDED`: 100명까지 저장할 수 있으니 해제한 뒤 저장하라고 알린다.
  - `429 TOO_MANY_REQUESTS`: `Retry-After`초 뒤에 다시 할 수 있다고 알린다.
  - `503 SAVED_ARTIST_BUSY`: 잠시 뒤 다시 시도하게 한다.
  - `403 DEMO_WRITE_NOT_ALLOWED`: 시연 서버 안내(00 §8)를 보여 준다.
- 카드:
  - `artist.name`이 `null`이면 프로필을 아직 채우지 않은 아티스트다.
  - 확인 배지는 `trustProfile.verifications`로 그린다. 표시 문구는 01 §4 규칙을 따른다.
  - 출연료는 원 단위다.
  - 대표 곡은 이 응답에 없다.
- 처리방침 문구: 가입 화면 처리방침(`signup-terms.js`)의 "아직 서버에 연결하지 않은 화면(…관심 아티스트)" 문구에서 관심 아티스트를 빼고, 처리 항목 표에 관심 아티스트 행을 더한다. 문안은 ADR "넘기는 것"(NSU-165)에 있다. 이 연결과 함께 바꾼다.

## 10. 테스트 기준

DB가 관여하는 경우(동시 요청, 트리거, 상한, 조회 횟수)는 실제 PostgreSQL(Testcontainers)로 확인한다.

**목록 API**

| 대상 | 경우 |
|---|---|
| 역할 | 토큰이 없으면 `401`. ARTIST는 `403 ACCESS_DENIED` |
| 빈 목록 | 저장이 없으면 `200`, `items: []`, `totalElements: 0`, `totalPages: 0` |
| 항목 | 프로필·이미지·확인 항목이 있는 아티스트를 저장하면, 항목의 `artist`가 09 열람 응답의 같은 필드와 같고 `trustProfile`이 01 조회 응답 전체와 같다 |
| 프로필 없음 | 프로필이 없는 `ACTIVE` 아티스트가 나온다. `name`·`feeMin`·`feeMax`가 `null`, 목록이 `[]`이고 키가 모두 있다 |
| 정렬 | 세 명을 다른 시각(앱 `Clock`)으로 저장하면 최근 순이다. 저장 시각이 같으면 `artistId` 내림차순이다. 기대 순서는 PostgreSQL `uuid` 비교(바이트 순서)로 만든다. Java `UUID.compareTo`는 부호 있는 `long` 비교라 순서가 다를 수 있다 |
| 다시 저장 | 이미 저장한 아티스트를 나중 시각에 다시 저장해도 `savedAt`과 순서가 그대로다 |
| 정지 | 저장한 아티스트를 `SUSPENDED`로 바꾸면 목록과 `totalElements`에서 빠지고 행은 남는다. `ACTIVE`로 되돌리면 원래 자리로 나온다 |
| 본인만 | 두 EVENT_PARTNER가 각자 저장하면 서로의 목록에 상대의 저장이 나오지 않는다 |
| 페이지 | `size=1`로 끝까지 넘기면 겹치거나 빠지는 항목이 없다. 마지막을 넘긴 `page`는 `200`과 `[]`다. `page=-1`, `size=0`, `size=101`, `size=abc`는 `400 VALIDATION_ERROR`다. 기본값은 `page=0`, `size=20`이다 |
| 조회 횟수 | 항목 1개와 100개의 목록이 같은 수의 SQL 문장을 실행한다(`StatementCountingConfiguration`, N+1 없음) |
| 이미지 | 이미지 주소를 만들지 못하면 그 항목의 `profileImageUrl`만 `null`이고 `200`이다. `ProfileImages.ofArtists`는 트랜잭션 밖에서 불린다(그 메서드의 실행 시 검사가 통과한다) |
| 캐시 | 응답의 `Cache-Control`에 `no-store`가 있다 |
| 계정 상태 | 정지된 EVENT_PARTNER의 유효한 토큰으로 한 목록은 `200`이다 |

**저장 API**

| 대상 | 경우 |
|---|---|
| 역할 | 토큰이 없으면 `401`. ARTIST는 `403 ACCESS_DENIED`이고 행이 생기지 않는다 |
| 첫 저장 | `204`이고 목록에 나온다. `savedAt`은 앱 `Clock`의 시각이다 |
| 멱등 | 같은 저장을 두 번 하면 둘 다 `204`, 행은 하나, `savedAt`은 첫 시각이다 |
| 대상 | 없는 사용자, EVENT_PARTNER, `SUSPENDED`·`WITHDRAWN` 아티스트는 모두 `404 ARTIST_NOT_FOUND`이고 행이 생기지 않는다. 응답 본문이 서로 같다 |
| 형식 | `1-2-3-4-5`와 UUID가 아닌 값은 `400 INVALID_ARTIST_ID` |
| 계정 상태 | `SUSPENDED` EVENT_PARTNER의 유효한 토큰으로 한 저장은 `403 ACCESS_DENIED`이고 행이 생기지 않는다. 없는 아티스트를 저장해도 `404`가 아니라 `403`이다 |
| 상한 | 보이는 저장 100명에서 새 저장은 `409 SAVED_ARTIST_LIMIT_EXCEEDED`이고 행이 생기지 않는다. 그 상태에서 이미 저장한 아티스트의 저장은 `204`다. 100명 중 한 명을 정지시키면(보이는 99명) 새 저장이 `204`다. 그 뒤 정지를 풀면 목록이 101명이고 새 저장은 `409`다 |
| 동시 저장(상한) | 보이는 99명에서 서로 다른 아티스트 두 명의 저장을 배리어로 같은 순간에 출발시키고 20번 되풀이한다(매번 행을 되돌린다). 매번 `204` 하나와 `409` 하나이고 보이는 저장은 100명이다. DB 기본 격리 수준을 `REPEATABLE READ`로 바꾼 뒤 같은 시험을 해도 결과가 같다 |
| 동시 저장(같은 쌍) | 같은 아티스트의 저장 두 개를 같은 순간에 출발시키고 20번 되풀이한다. 매번 둘 다 `204`이고 행은 하나다 |
| 요청 한도 | 저장·해제를 섞은 21번째는 `429`이고 `Retry-After`는 남은 초(10 이하)다. ARTIST의 요청(`403`)은 한도를 쓰지 않고, `404`·`409`·`400 INVALID_ARTIST_ID`는 1회를 쓴다. 목록은 한도를 쓰지 않는다 |
| 시연 서버 | 시연 프로필에서 허용 목록 밖 EVENT_PARTNER의 저장·해제는 `403 DEMO_WRITE_NOT_ALLOWED`이고 행이 바뀌지 않는다. 목록은 `200`이다 |
| 잠금 대기 | 다른 연결이 호출자 `users` 행을 `FOR NO KEY UPDATE`로 쥐고 있으면 저장은 약 3초 뒤 `503 SAVED_ARTIST_BUSY`이고 행이 없다. 다른 연결이 같은 EVENT_PARTNER별 잠금을 쥐고 있어도 같다. WARN 한 줄이 남고 식별자가 없다 |

**해제 API**

| 대상 | 경우 |
|---|---|
| 역할 | 토큰이 없으면 `401`. ARTIST는 `403 ACCESS_DENIED` |
| 해제 | 저장한 뒤 해제하면 `204`이고 목록에서 빠진다. 저장하지 않은 아티스트, 없는 사용자, 정지된 아티스트를 해제해도 `204`다 |
| 숨은 행 | 정지된 아티스트의 숨은 저장을 해제하면 행이 지워지고, 정지를 풀어도 목록에 나오지 않는다. `artistId`를 모르는 경우의 운영 절차 SQL(정렬 `FOR UPDATE`로 잠근 키만 지우는 한 문장)로 지운 뒤에도 정지를 풀면 목록에 나오지 않는다 |
| 운영자 삭제와 탈퇴 겹침 | 저장 행이 여럿인 EVENT_PARTNER에 대해 운영 절차 SQL과 그 계정의 탈퇴 UPDATE를 배리어로 같은 순간에 출발시키고 20번 되풀이한다. 교착(`40P01`) 없이 둘 다 끝나고 행이 없다. 순서를 고정한 경우도 본다: 운영 SQL이 행 B를 잠근 채 멈춘 사이(테스트는 같은 잠금을 다른 연결로 재현한다) 그 계정이 정렬상 B보다 앞선 A를 저장해 커밋하고, 탈퇴가 A를 잠그고 B를 기다린 뒤 운영 SQL이 진행해도 교착이 없다. 운영 SQL은 A를 지우지 않고 끝나며, 탈퇴가 커밋된 뒤 행이 없다 |
| 계정 상태 | `SUSPENDED` EVENT_PARTNER의 해제는 `204`이고 행이 지워진다 |
| 본인만 | 한 EVENT_PARTNER의 해제가 다른 EVENT_PARTNER의 같은 아티스트 저장을 지우지 않는다 |
| 겹친 해제 | DB 기본 격리 수준을 `REPEATABLE READ`로 바꾼 뒤, 다른 트랜잭션이 같은 행을 지우고 커밋하기 전에 해제를 보내 행 잠금을 기다리게 한다. 그 트랜잭션이 커밋하면 해제는 `204`이고 행이 없다 |
| 형식 | `1-2-3-4-5`는 `400 INVALID_ARTIST_ID` |

**저장과 DB**

| 대상 | 경우 |
|---|---|
| 기본 키 | 같은 쌍을 SQL로 두 번 INSERT하면 두 번째는 `23505`다 |
| 삽입 가드 | SQL INSERT에서 EVENT_PARTNER 쪽이 `SUSPENDED`·`WITHDRAWN`·ARTIST이거나, 아티스트 쪽이 `SUSPENDED`·`WITHDRAWN`·EVENT_PARTNER이면 `23514`이고 행이 없다. 둘 다 `ACTIVE`이고 역할이 맞으면 들어간다. 같은 이름의 임시 표(`CREATE TEMP TABLE users`)에 두 사람을 `ACTIVE`로 넣고 `search_path`를 바꾼 연결에서도 거절된다 |
| 쌍 고정 | 행의 `artist_id`나 `event_partner_id`를 다른 `ACTIVE` 사용자로 바꾸는 UPDATE는 `23514`이고 행이 그대로다. `saved_at`만 바꾸거나 `SET`에 같은 값을 넣은 UPDATE는 성공한다 |
| 탈퇴 파기 | EVENT_PARTNER의 `status`를 `WITHDRAWN`으로 바꾸고 커밋하면 그 사람의 행이 모두 없다. 아티스트를 바꾸면 그 아티스트를 저장한 모든 EVENT_PARTNER의 행이 없다. 롤백하면 남는다. `SUSPENDED`로 바꾸면 남는다. 다른 사용자의 행은 그대로다. 이미 `WITHDRAWN`인 사용자를 다시 `WITHDRAWN`으로 바꾸는 `READ COMMITTED` UPDATE는 성공하고 행 변화가 없다. V31 트리거 정의(`pg_get_triggerdef`)에 `OLD.status IS DISTINCT FROM 'WITHDRAWN'` 조건이 있다. 같은 UPDATE를 `REPEATABLE READ`에서 하면 V11·V25 트리거(조건 `NEW.status = 'WITHDRAWN'`)가 거절해 전체가 롤백된다(기존 스키마 동작, V31이 바꾸지 않는다). 같은 이름의 임시 표(`CREATE TEMP TABLE saved_artists`)를 만들고 `search_path`를 바꾼 연결에서 탈퇴해도 실제 표의 행이 지워지고 임시 표는 그대로다 |
| 격리 수준 | `REPEATABLE READ` 트랜잭션에서 `ACTIVE` 사용자를 `WITHDRAWN`으로 바꾸면 예외이고 상태와 행이 그대로다 |
| 저장과 탈퇴 겹침 | 두 DB 연결로 EVENT_PARTNER 탈퇴와 아티스트 탈퇴를 각각 본다. (1) 탈퇴 UPDATE의 커밋을 보류한 채 저장을 다른 스레드에서 시작하면 기다린다. 탈퇴를 커밋하면 저장은 `ACCESS_DENIED`(EVENT_PARTNER 탈퇴) 또는 `ARTIST_NOT_FOUND`(아티스트 탈퇴)이고 행이 없다. (2) 저장이 두 `users` 행을 잡은 뒤 커밋을 보류한 채 탈퇴 UPDATE를 시작하면 기다린다. 저장을 커밋하면 탈퇴가 끝나고 행이 없다. 어느 경우도 교착(`40P01`)이 없다 |
| 탈퇴끼리 | 행 (P1, A1), (P1, A2), (P2, A1), (P2, A2)를 둔다(PostgreSQL `uuid` 비교로 A1 < A2, P1 < P2가 되게 UUID를 고른다). 다른 연결이 정렬 순서상 뒤의 행 (P1, A2)를 `FOR UPDATE`로 쥔 채 P1을 탈퇴시키면, 탈퇴는 앞의 행 (P1, A1)을 잠근 채 기다린다(세 번째 연결의 `FOR UPDATE SKIP LOCKED`가 (P1, A1)을 건너뛴다). 앞의 행을 쥐면 탈퇴는 뒤의 행을 잠그지 않은 채 기다린다. 네 사용자의 탈퇴를 배리어로 동시에 출발시키고 20번 되풀이해도 교착 없이 모두 끝나고 행이 없다 |
| 인덱스 | `enable_seqscan = off`에서 트리거의 두 문장(잠금, 삭제)과 같은 SQL의 `EXPLAIN`에 `Seq Scan`이 없다. 목록 SQL은 `(event_partner_id, saved_at DESC, artist_id DESC)` 인덱스를 쓴다 |
| 운영자 SQL과 탈퇴 겹침 | (1) 탈퇴 UPDATE의 커밋을 보류한 채 다른 연결에서 SQL INSERT하면 기다리고, 탈퇴를 커밋하면 `23514`이고 행이 없다. (2) SQL INSERT의 커밋을 보류한 채 탈퇴를 시작하면 기다리고, INSERT를 커밋하면 탈퇴가 끝나고 행이 없다 |

**문서와 관측**

| 대상 | 경우 |
|---|---|
| OpenAPI | 세 operation이 태그 `관심 아티스트`로 나온다. `page`는 정수·최소 0·기본 0, `size`는 정수·1~100·기본 20이다. 에러 표의 상태마다 `@ApiResponse`(`ErrorResponse`)가 있고, 저장·해제에는 `429`(`Retry-After`)가 자동으로 나온다. 항목의 `artist.name`·`artist.profileImageUrl`·`artist.feeMin`·`artist.feeMax`는 `null`을 허용한다. `trustProfile`은 추천 응답(02)과 같은 스키마 컴포넌트를 참조한다 |
| 요청 한도 범위 | `UserRequestLimitCoverageIntegrationTest`가 저장·해제 핸들러의 `@UserRequestLimit(SAVED_ARTIST)`를 확인한다 |
| 운영 관측 | 저장·목록·해제와 잠금 대기 초과 흐름에서, 배포 설정 인코더의 실제 출력 바이트에 대상 `artistId`가 없다(`LogPrivacyIntegrationTest`와 같은 방식). 잠금 대기 초과 WARN은 남는다(양성 대조) |

## 11. 함께 바뀌는 문서

| 문서·파일 | 바꿀 내용 |
|---|---|
| `docs/api/00_conventions.md` §10.1 | 태그 목록에 `관심 아티스트`를 더한다(머지 직전, 줄 추가만) |
| [ADR user_request_limit/00](../adr/user_request_limit/00_per_account_request_limits.md) | Decision 표에 `SAVED_ARTIST` 행, 5번에 근거 한 줄(이 PR) |
| `ErrorCode` | `SAVED_ARTIST_LIMIT_EXCEEDED`, `SAVED_ARTIST_BUSY`(다른 사람 파일, PR 특이사항) |
| `SecurityConfig` | `/api/v1/me/saved-artists`와 그 아래를 EVENT_PARTNER로(다른 사람 파일, PR 특이사항) |
| [ADR authentication/02](../adr/authentication/02_account_withdrawal.md) D4 | 이 PR은 고치지 않는다. NSU-167에 행 추가를 요청한다(ADR "넘기는 것") |
| SSOT | `SEARCH-163` 초안(v1.33)과 `EVT-041`·`MVP-125` 항목. 지휘 세션이 올린다 |
| 용어집 | "관심 아티스트(Saved Artist)" 항목 |
| 처리방침(NSU-165), `signup-terms.js`(프론트), [demo_environment/00](../adr/demo_environment/00_demo_signup_screen_and_notices.md)(강석윤 님) | 처리 항목 표에 관심 아티스트 행 추가, 브라우저 저장 문구에서 관심 아티스트 빼기 |

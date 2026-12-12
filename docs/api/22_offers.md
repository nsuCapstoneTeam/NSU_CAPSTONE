# 22 섭외 API (지원·섭외 요청)

> 상태: 2026-12-12 NSU-256 설계 세션에서 정한 초안이다(설계 리뷰 전). 결정과 근거는 [ADR offers/00](../adr/offers/00_offers_and_applications.md)에 있다.

- 공통 규칙: [00](./00_conventions.md). 행사: [03](./03_events.md). 아티스트 카드: [18](./18_saved_artists.md) §2.2. Trust Profile: [01](./01_trust_profile.md) §4. 본문 정리: [10](./10_event_comments.md) §3.
- 요구사항: SSOT `APP-057`(Application), `BOOKING-058`(Direct Offer), `DOMAIN-109`(Offer 상태), `EVT-041`, `EVT-044`, `RIGHTS-024`, `DM-060`.
- 용어
  - 지원(Application): 아티스트가 행사에 보내는 것.
  - 섭외 요청(Direct Offer): 행사 등록자가 아티스트에게 보내는 것.
  - 섭외 건(Offer): 지원과 섭외 요청을 합친 말. 행사 하나와 아티스트 한 명 사이의 보내기 한 번이다. 보낸 쪽은 `initiator`로 가른다.
  - 보낸 쪽·받은 쪽: 지원은 아티스트가 보낸 쪽이고 등록자가 받은 쪽이다. 섭외 요청은 그 반대다.

## 0. 범위

| 이 문서가 정한다 | 이 문서가 정하지 않는다 |
|---|---|
| 지원·섭외 요청 보내기(§2) | 수락(매칭 성사), Counter Offer, 계약·정산(후속, ADR Excluded) |
| 목록 둘(§3), 취소·거절(§4) | 알림, DM |
| 응답 상태와 오류, 검사 순서, 요청 한도(§5) | 행사 상태 전이(`DOMAIN-108`) |
| 저장, 동시성, 정지·탈퇴·행사 삭제와의 관계(§6), 로그와 개인정보(§7) | 행사 상세의 열람 규칙(03 §4, 바뀌지 않는다) |

## 1. 엔드포인트

OpenAPI 태그는 `섭외`다.

| 동작 | 메서드·경로 | 호출 주체 | 성공 |
|---|---|---|---|
| 지원 | `POST /api/v1/events/{eventId}/applications` | `ACTIVE` ARTIST. 실명 본인확인(`VERIFIED_ARTIST`)과 아티스트 프로필이 있어야 한다 | `201` + 섭외 건(§2.3) |
| 섭외 요청 | `POST /api/v1/events/{eventId}/offers` | 그 행사의 등록자(`ACTIVE` EVENT_PARTNER) | `201` + 섭외 건(§2.3) |
| 행사의 섭외 건 목록 | `GET /api/v1/events/{eventId}/offers?initiator={initiator}&page={page}&size={size}` | 그 행사의 등록자(계정 상태 무관) | `200` + 페이지(§3.1) |
| 내 섭외 건 목록 | `GET /api/v1/me/offers?initiator={initiator}&eventId={eventId}&page={page}&size={size}` | ARTIST(계정 상태 무관) | `200` + 페이지(§3.2) |
| 취소 | `PUT /api/v1/offers/{offerId}/cancellation` | 보낸 쪽(`ACTIVE`) | `204` |
| 거절 | `PUT /api/v1/offers/{offerId}/rejection` | 받은 쪽(`ACTIVE`) | `204` |

- `GET …/events/{eventId}/offers`는 지원과 섭외 요청을 모두 돌려주고, 같은 경로의 `POST`는 섭외 요청만 만든다. 지원은 `…/applications`로 만든다(ADR offers/00 D3). 역할을 URL 규칙으로 가르기 위해서다.
- 상태를 바꾸는 요청은 00 §2대로 하위 자원 `PUT`이다. 본문은 없다. 보내면 무시한다.
- `201`에 `Location`은 붙이지 않는다. 섭외 건 하나를 조회하는 API가 없기 때문이다. 화면은 응답 본문과 목록을 쓴다.
- 역할 검사는 URL 규칙이다. 지원과 내 섭외 건 목록은 ARTIST만, 섭외 요청과 행사의 섭외 건 목록은 EVENT_PARTNER만 부른다. 취소·거절은 로그인한 사용자 누구나 부르고, 당사자인지는 서버가 섭외 건으로 확인한다(§4).
- 목록 둘은 호출자 계정 상태로 항목을 거르지 않는다(18 목록과 같다). 정지된 사용자도 자기 기록을 읽는다. 다만 정지된 아티스트에게는 PRIVATE 행사 요약이 줄어든다(§3.2).

## 2. 보내기

### 2.1 지원 본문

```http
POST /api/v1/events/0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e6f/applications
Authorization: Bearer {accessToken}
Content-Type: application/json

{"fee": 500000, "message": "토요일 저녁 공연 가능합니다.\n장비는 직접 가져갑니다."}
```

| 필드 | 타입 | 필수 | 규칙 |
|---|---|---|---|
| `fee` | 정수 | O | 보내는 쪽이 적는 출연료(원). 0 이상 1,000,000,000 이하. 양측 협의를 위한 금액이고 결제·정산을 뜻하지 않는다(`BOOKING-058`) |
| `message` | 문자열 \| `null` | | 정리(아래) 뒤 1,000자 이하. 정리 뒤 비면 `null`로 저장한다 |

### 2.2 섭외 요청 본문

```http
POST /api/v1/events/0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e6f/offers
Authorization: Bearer {accessToken}
Content-Type: application/json

{"artistId": "0193a1b2-c3d4-7e5f-8a6b-7c8d9e0f1a2b", "fee": 500000, "message": null}
```

| 필드 | 타입 | 필수 | 규칙 |
|---|---|---|---|
| `artistId` | UUID 문자열 | O | 받을 아티스트의 `users.id`. 정규형 UUID(00 §6) |
| `fee` | 정수 | O | §2.1과 같다 |
| `message` | 문자열 \| `null` | | §2.1과 같다 |

### 2.3 검증과 정리

- `fee`의 정수 규칙은 03 §3.1과 같다. 소수(`40.9`)는 `400 VALIDATION_ERROR`다. 정수로 바꿀 수 없는 문자열(`"abc"`)은 Spring 표준 400(`ProblemDetail`)이다. 바꿀 수 있는 문자열(`"40"`)은 받는다. 빠지거나 `null`이거나 범위 밖이면 `400 VALIDATION_ERROR`다.
- `artistId`가 빠지거나 `null`이거나 정규형 UUID가 아니면 `400 VALIDATION_ERROR`다. 본문 필드라 경로의 `INVALID_ARTIST_ID`(18)를 쓰지 않는다.
- `message`는 10 §3과 같은 규칙으로 정리한다(줄바꿈은 LF로 맞춤, NUL·짝 없는 서로게이트·LF와 TAB 밖의 제어 문자는 `400 VALIDATION_ERROR`, 앞뒤 공백 제거, 글자 수는 코드포인트로 셈). 10 §3과 다른 점은 둘이다.
  - 선택 항목이다. 빠지거나 `null`이거나 정리 뒤 보이는 글자가 없으면 `null`로 저장한다.
  - 상한이 1,000자다.
- 메시지에 연락처를 적는 것은 막지 않는다(`DM-060`).
- 서버가 정하는 필드(`id`, `eventId`, `initiator`, `status`, `createdAt`, `closedAt`)를 본문에 넣으면 무시한다(03 §3.1과 같다).
- 본문은 00 §12의 64KiB 상한을 따른다.

### 2.4 응답 본문 (섭외 건)

```json
{
  "id": "0193f0aa-1b2c-7d3e-9f40-5a6b7c8d9e0f",
  "eventId": "0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e6f",
  "artistId": "0193a1b2-c3d4-7e5f-8a6b-7c8d9e0f1a2b",
  "initiator": "ARTIST",
  "status": "SENT",
  "fee": 500000,
  "message": "토요일 저녁 공연 가능합니다.\n장비는 직접 가져갑니다.",
  "createdAt": "2026-12-12T16:20:05+09:00",
  "closedAt": null,
  "isEventUpdated": false
}
```

| 필드 | 타입 | 설명 |
|---|---|---|
| `id` | UUID 문자열 | 섭외 건 식별자 |
| `eventId` | UUID 문자열 | 행사 |
| `artistId` | UUID 문자열 | 아티스트의 `users.id` |
| `initiator` | enum | 보낸 쪽. `ARTIST`(지원) / `EVENT_PARTNER`(섭외 요청) |
| `status` | enum | `SENT`(보냄) / `CANCELLED`(보낸 쪽이 취소) / `REJECTED`(받은 쪽이 거절). 수락을 만들면 값이 더해진다(00 §3). 화면은 모르는 값을 "알 수 없음"으로 보여 준다 |
| `fee` | 정수 | 보낼 때 적은 출연료(원). 보낸 뒤 바뀌지 않는다 |
| `message` | 문자열 \| `null` | 정리한 메시지. 보낸 뒤 바뀌지 않는다 |
| `createdAt` | 시각(00 §4) | 보낸 시각. 서버가 보내기에 필요한 잠금을 모두 얻은 뒤의 시각이다 |
| `closedAt` | 시각 \| `null` | 섭외 건이 끝난 시각. 지금은 취소·거절을 저장한 시각이다. `SENT`면 `null` |
| `isEventUpdated` | 불리언 | 보낸 뒤 행사가 수정·취소됐는지. 행사의 `revision`(03 §3.5)을 보낼 때의 값과 비교한다. 이름·장소·선택정보·설명의 수정도 `true`이고, 값을 되돌려도 `true`다. 같은 내용으로 고친 수정에도 `true`일 수 있다. 추천 응답의 `isEventChanged`(03 §8.3)와 규칙이 다르다 |

- 행사가 취소되거나 시작해도 `status`는 바뀌지 않는다. 행사 상태는 아티스트 목록의 행사 요약(§3.2)과 행사 상세로 본다.

## 3. 목록

두 목록 모두 00 §5의 offset 페이지다. `{"items": [...], "page": 0, "size": 20, "totalElements": 2, "totalPages": 1}`

공통 규칙:

| 파라미터 | 값 | 기본값 |
|---|---|---|
| `initiator` | `ARTIST`(지원만) / `EVENT_PARTNER`(섭외 요청만) | 없으면 둘 다 |
| `page` | 0 이상의 정수 | `0` |
| `size` | 1~100 | `20` |

- 파라미터는 서버가 문자열로 받아 직접 검사한다(03 §6, 15 §3.2와 같다). 목록에 없는 값, 소문자(`artist`), 빈 값(`initiator=`)은 `400 VALIDATION_ERROR`다. 조건을 쓰지 않으려면 파라미터를 뺀다. `page`·`size`가 정수가 아니거나 범위 밖이면 `400 VALIDATION_ERROR`다. 마지막 페이지를 넘긴 `page`는 `200`에 `items: []`다.
- 정렬: 보낸 시각(`created_at`, 마이크로초) 내림차순, 같으면 `id` 내림차순이다. 응답의 `createdAt`은 초 단위라 같은 초의 항목은 `createdAt`만으로 순서를 알 수 없다. 화면은 서버가 준 순서를 그대로 쓴다.
- 상태와 관계없이 모든 섭외 건이 나온다(`SENT`·`CANCELLED`·`REJECTED`).
- 목록, 개수, 카드·Trust Profile·행사 요약은 같은 DB 스냅숏에서 읽은 한 시점의 값이다. 카드의 `profileImageUrl`만 예외다. 목록을 읽은 뒤 따로 만들므로(18과 같다) 그 사이 바뀐 이미지일 수 있고, 그 사이 정지된 아티스트는 `null`이다.

### 3.1 행사의 섭외 건 목록 (등록자)

```http
GET /api/v1/events/0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e6f/offers?initiator=ARTIST&page=0&size=20
Authorization: Bearer {accessToken}
```

- 등록자가 아니면 03 §9와 같다. PUBLIC 행사는 `403 ACCESS_DENIED`, PRIVATE 행사와 없거나 삭제된 행사는 `404 EVENT_NOT_FOUND`다.
- 행사가 취소됐거나 시작했어도 읽는다.
- 아티스트 계정이 `ACTIVE`인 섭외 건만 항목과 `totalElements`에 들어간다. 정지된 아티스트의 섭외 건은 지우지 않고 숨긴다. 정지가 풀리면 원래 자리로 돌아온다. "볼 수 없음" 같은 자리 표시는 두지 않는다(18 §2.2와 같은 이유).

`items[]`: §2.4의 필드 전부와 아래 둘.

| 필드 | 타입 | 설명 |
|---|---|---|
| `artist` | 객체 | 18 §2.2의 `artist`와 같다(`name`, `profileImageUrl`, `artistTypes`, `genres`, `regionCodes`, `feeMin`, `feeMax`). 프로필이 없는 아티스트는 18처럼 빈 값이다 |
| `trustProfile` | 객체 | 그 아티스트의 Trust Profile. 01 §4와 같은 객체다(18 §2.2와 같다) |

- 항목에는 아티스트의 이메일·휴대폰을 담지 않는다.
- 이미지 주소는 목록을 읽은 뒤 DB 트랜잭션 밖에서 만든다(16 §5). 응답은 서명 주소를 담으므로 캐시하지 않는다. `Cache-Control`에 `no-store`가 들어간다(Spring Security 기본 머리글, 18 §2.2와 같다).

### 3.2 내 섭외 건 목록 (아티스트)

```http
GET /api/v1/me/offers?initiator=EVENT_PARTNER&page=0&size=20
Authorization: Bearer {accessToken}
```

| 추가 파라미터 | 값 | 기본값 |
|---|---|---|
| `eventId` | 행사 UUID(00 §6) | 없으면 모든 행사 |

- `eventId`가 정규형 UUID가 아니거나 빈 값이면 `400 VALIDATION_ERROR`다. `eventId`는 이 목록(아래 규칙대로 보이는 내 섭외 건)을 행사 id로 거를 뿐이다. 맞는 섭외 건이 없으면 `200`과 빈 목록이고, 없는 행사인지 내 섭외 건이 없는 행사인지 드러내지 않는다. 행사 상세가 `404`인 PRIVATE 행사라도 내 섭외 건이 있으면 나오고, 요약은 `eventId` 없이 읽을 때와 같다(줄인 요약 포함).
- 행사 상세 화면은 `?eventId={eventId}`(`initiator` 없이)로 그 행사와의 섭외 건을 두 방향 모두 읽는다. 내 지원이 `SENT`면 지원 버튼 대신 상태를, 받은 섭외 요청이 `SENT`면 그 요청을 보여 준다. 받은 섭외 요청이 진행 중이면 지원은 `409 OFFER_ALREADY_EXISTS`이기 때문이다. 행사 상세 응답(03)은 바뀌지 않는다.
- 행사가 삭제되지 않았고 등록자 계정이 `ACTIVE`인 섭외 건만 항목과 `totalElements`에 들어간다. 등록자가 정지되면 숨기고, 풀리면 돌아온다.
- PRIVATE 행사도 자기 섭외 건이면 요약이 보인다. 행사 상세(`GET /api/v1/events/{eventId}`)의 열람 규칙은 그대로라, 상세로 가면 `404`일 수 있다.
- **줄인 요약**: 섭외 건이 `CANCELLED`·`REJECTED`이고, 행사가 PRIVATE이고, 내가 그 행사의 열람 판정(상세 조회와 같은 판정, 03 §4)을 통과하지 못하면 `venue`와 `details`가 `null`이다. 필드는 빠지지 않는다. 행사명·일정·공연시간·지역·상태·공개 범위는 그대로다.
- 내 계정이 `ACTIVE`가 아니면(정지 뒤 남은 Access Token) PRIVATE 행사의 요약은 섭외 건 상태와 관계없이 모두 줄인 요약이다. 항목과 `totalElements`는 그대로다.
- 내 계정이 `ACTIVE`일 때 `SENT`인 섭외 건과 PUBLIC 행사의 요약은 판정 없이 모든 필드를 준다. 예: PUBLIC 행사에 지원했다가 거절된 아티스트는, 등록자가 PRIVATE으로 바꾸며 장소를 고치고 그 아티스트가 조건에 맞지 않으면 `venue: null`을 받는다. 지원이 아직 `SENT`면 새 `venue`를 받는다.

`items[]`: §2.4의 필드 전부와 아래 행사 요약.

| 필드 | 타입 | 설명 |
|---|---|---|
| `event.id` | UUID 문자열 | 행사 |
| `event.name` | 문자열 | 행사명 |
| `event.status` | enum | `OPEN` / `CANCELLED`(03 §3.5) |
| `event.visibility` | enum | `PUBLIC` / `PRIVATE` |
| `event.startDate`, `event.startTime`, `event.endDate`, `event.endTime` | 03 §3.2 | 행사 시간대(Asia/Seoul 벽시계 값) |
| `event.performanceMinutes` | 정수 | 공연시간 |
| `event.regionCode` | 문자열 | 시·군·구 코드(03 §7) |
| `event.venue` | 문자열 또는 `null` | 장소. 줄인 요약(아래)이면 `null`이다. 행사의 장소는 비어 있을 수 없으므로 `null`이면 줄인 요약이다 |
| `event.details` | 객체 또는 `null` | 선택정보(03 §3.4). 하위 필드는 `null`일 수 있다. 줄인 요약이면 객체 대신 `null`이다 |

- 요약은 지금의 행사 값이다. 보낸 뒤 행사가 바뀌었는지는 `isEventUpdated`로 안다.
- 예산, 설명, 등록자 식별자·프로필은 담지 않는다. NSU-257이 더하는 주소(`venueAddress`)도 지금은 담지 않는다(ADR 결정 11).
- 행사가 시작했는지는 화면이 `startDate`·`startTime`과 지금 시각(Asia/Seoul)으로 판단한다.

## 4. 취소·거절

```http
PUT /api/v1/offers/0193f0aa-1b2c-7d3e-9f40-5a6b7c8d9e0f/rejection
Authorization: Bearer {accessToken}
```

- 취소는 보낸 쪽만, 거절은 받은 쪽만 한다. 지원(`initiator = ARTIST`)은 아티스트가 취소하고 등록자가 거절한다. 섭외 요청은 그 반대다.
- `SENT`만 `CANCELLED`·`REJECTED`로 바뀐다. 이미 같은 상태면 바꾸지 않고 `204`다. 응답을 받지 못해 다시 보낸 요청도 `204`다. 다른 끝 상태면 `409 OFFER_ALREADY_CLOSED`이다(예: 거절된 지원을 취소).
- 행사 상태와 관계없이 된다. 취소한 행사나 시작한 행사의 섭외 건도 정리할 수 있다.
- 당사자가 아니거나, 섭외 건이 숨었으면(행사 삭제, 상대 계정이 `ACTIVE`가 아님) `404 OFFER_NOT_FOUND`다. 섭외 건이 있는지 드러내지 않는다.
- 당사자가 반대쪽 연산을 부르면(보낸 쪽의 거절, 받은 쪽의 취소) `403 ACCESS_DENIED`다.
- 거절당한 방향으로는 다시 보낼 수 없다(`409 OFFER_REJECTED`). 거절한 쪽은 반대 방향으로 보낼 수 있다. 자기가 취소한 방향은 다시 보낼 수 있다(새 섭외 건이 생긴다).

## 5. 응답 상태와 오류

오류 본문은 ADR-007의 `{code, message}`다. `VALIDATION_ERROR`는 어느 필드가 틀렸는지 알려 주지 않는다(ADR-007 §4.2).

| 상황 | HTTP | `code` |
|---|---|---|
| 토큰 없음·만료·서명 오류 | 401 | `AUTHENTICATION_REQUIRED` |
| 시연 서버(`DEMO`)에서 허용 목록 밖 계정의 쓰기 넷(00 §8) | 403 | `DEMO_WRITE_NOT_ALLOWED` |
| 역할이 맞지 않음(§1. EVENT_PARTNER의 지원·내 섭외 건 목록, ARTIST의 섭외 요청·행사의 섭외 건 목록) | 403 | `ACCESS_DENIED` |
| JSON 문법 오류, 필드 타입으로 바꿀 수 없는 값(`fee`에 `"abc"`) | 400 | 없음. Spring 표준 `ProblemDetail` |
| 쓰기 넷이 계정의 요청 한도를 넘음(아래). `Retry-After`를 붙인다 | 429 | `TOO_MANY_REQUESTS` |
| 경로의 `eventId`가 정규형 UUID가 아님 | 400 | `INVALID_EVENT_ID` |
| 경로의 `offerId`가 정규형 UUID가 아님 | 400 | `INVALID_OFFER_ID` |
| 쓰기 넷에서 호출자 계정이 `ACTIVE`가 아님. 인증을 통과한 뒤 트랜잭션이 계정을 잠그고 다시 볼 때 정지·탈퇴가 이미 커밋된 경우를 포함한다 | 403 | `ACCESS_DENIED` |
| 지원: 실명 본인확인을 하지 않은 아티스트 | 403 | `IDENTITY_VERIFICATION_REQUIRED` |
| 지원: 아티스트 프로필이 없음 | 403 | `PROFILE_REQUIRED` |
| 본문·파라미터 검증 실패(§2.3, §3) | 400 | `VALIDATION_ERROR` |
| 행사가 없음·삭제됨. 지원에서 PRIVATE 열람 판정(03 §4)을 통과하지 못함. 지원에서 등록자 계정이 `ACTIVE`가 아님. 등록자가 아닌 사람의 PRIVATE 행사 섭외 요청·목록 | 404 | `EVENT_NOT_FOUND` |
| 등록자가 아닌 EVENT_PARTNER의 PUBLIC 행사 섭외 요청·목록 | 403 | `ACCESS_DENIED` |
| 취소한 행사에 보내기 | 409 | `EVENT_CANCELLED` |
| 시작한 행사에 보내기 | 409 | `EVENT_ALREADY_STARTED` |
| 섭외 요청 대상이 없음, ARTIST가 아님, `ACTIVE`가 아님 | 404 | `ARTIST_NOT_FOUND` |
| 같은 행사·같은 아티스트 사이에 `SENT`인 섭외 건이 있음(방향 무관) | 409 | `OFFER_ALREADY_EXISTS` |
| 상대가 거절한 방향으로 다시 보냄 | 409 | `OFFER_REJECTED` |
| 취소·거절: 섭외 건이 없음, 당사자가 아님, 숨음 | 404 | `OFFER_NOT_FOUND` |
| 취소·거절: 당사자의 반대쪽 연산 | 403 | `ACCESS_DENIED` |
| 취소·거절: 섭외 건이 다른 끝 상태 | 409 | `OFFER_ALREADY_CLOSED` |
| 쓰기 넷에서 잠금 하나를 3초 안에 잡지 못했거나, 교착으로 끊겼거나, 지원이 동시에 커밋된 변경(행사 수정·취소·삭제, 상대의 거절·취소, 계정 상태 변경)과 겹침. 아무것도 바뀌지 않는다. `Retry-After`는 붙이지 않는다 | 503 | `OFFER_BUSY` |
| 서버 오류 | 500 | `INTERNAL_SERVER_ERROR` |

- `EVENT_CANCELLED`·`EVENT_ALREADY_STARTED`·`ARTIST_NOT_FOUND`·`IDENTITY_VERIFICATION_REQUIRED`·`PROFILE_REQUIRED`의 `message`는 기존 문구 그대로다. 화면은 `code`로 안내 문구를 고른다.
- 이 표에 없는 공통 오류(DB 연결 대기 등)는 [00 §8](./00_conventions.md#8-에러-형식)을 따른다. `503 OFFER_BUSY`는 DB 연결을 빌린 뒤 잠금이나 동시 변경과 겹친 경우다.
- 행사 삭제(03 §5.6)도 섭외 건 확인이 상대 계정의 잠금을 3초 안에 잡지 못하면 `503 OFFER_BUSY`다.
- `503 OFFER_BUSY`를 받으면 잠시 뒤 다시 보낸다. 다시 보낸 요청은 그때의 상태로 답한다(예: 그사이 행사가 취소됐으면 `409 EVENT_CANCELLED`).
- 섭외 건이 있는 행사의 삭제(`409 EVENT_HAS_OFFERS`)는 03 §5.6·§9에 있다.

검사 순서:

| 요청 | 순서 |
|---|---|
| 지원 | `401` → `403 DEMO_WRITE_NOT_ALLOWED` → `403 ACCESS_DENIED`(역할) → `400`(JSON, `ProblemDetail`) → `429` → `400 INVALID_EVENT_ID` → `403 ACCESS_DENIED`(계정) → `403 IDENTITY_VERIFICATION_REQUIRED` → `403 PROFILE_REQUIRED` → `400 VALIDATION_ERROR` → `404 EVENT_NOT_FOUND` → `409 EVENT_CANCELLED`·`EVENT_ALREADY_STARTED` → `404 EVENT_NOT_FOUND`(등록자 계정) → `409 OFFER_ALREADY_EXISTS` → `409 OFFER_REJECTED` → `201` |
| 섭외 요청 | `401` → `403 DEMO_WRITE_NOT_ALLOWED` → `403 ACCESS_DENIED`(역할) → `400`(JSON, `ProblemDetail`) → `429` → `400 INVALID_EVENT_ID` → `403 ACCESS_DENIED`(계정) → `400 VALIDATION_ERROR` → `404 EVENT_NOT_FOUND`·`403 ACCESS_DENIED`(등록자 아님) → `409 EVENT_CANCELLED`·`EVENT_ALREADY_STARTED` → `404 ARTIST_NOT_FOUND` → `409 OFFER_ALREADY_EXISTS` → `409 OFFER_REJECTED` → `201` |
| 행사의 섭외 건 목록 | `401` → `403 ACCESS_DENIED`(역할) → `400 INVALID_EVENT_ID` → `400 VALIDATION_ERROR` → `404 EVENT_NOT_FOUND`·`403 ACCESS_DENIED`(등록자 아님) → `200` |
| 내 섭외 건 목록 | `401` → `403 ACCESS_DENIED`(역할) → `400 VALIDATION_ERROR` → `200` |
| 취소·거절 | `401` → `403 DEMO_WRITE_NOT_ALLOWED` → `429` → `400 INVALID_OFFER_ID` → `403 ACCESS_DENIED`(계정) → `404 OFFER_NOT_FOUND` → `403 ACCESS_DENIED`(반대쪽) → `204`(이미 같은 상태) → `409 OFFER_ALREADY_CLOSED` → `204` |

- 쓰기 넷은 계정 확인부터 끝까지 한 트랜잭션이고, 그 안의 어느 단계에서든 `503 OFFER_BUSY`가 날 수 있다.
- 역할은 URL 규칙이라 JSON 오류보다 먼저다(00 §8). 본문 검사(`400 VALIDATION_ERROR`)는 행사를 읽기 전에 한다. `400`이 행사가 있는지 드러내지 않게 하기 위해서다(03 §9 수정과 같다).
- 지원의 자격 검사(`403`)는 본문 검사보다 먼저다. 자격이 없는 아티스트가 본문을 고쳐 보내도 같은 답을 받게 하기 위해서다(10 §7.1과 같은 순서).
- `429`보다 앞의 거절은 요청 한도를 쓰지 않고, 뒤의 거절은 1회를 쓴다(03 §5.7과 같다).

요청 한도(`OFFER`, [user_request_limit/00](../adr/user_request_limit/00_per_account_request_limits.md)):

- 계정마다 연달아 20건, 그 뒤 1분마다 1건이다. 지원, 섭외 요청, 취소, 거절이 함께 쓴다. 목록은 쓰지 않는다.
- Redis를 쓸 수 없으면 서버 메모리로 센다(`MEMORY_FALLBACK`).

## 6. 저장과 동시성

- 같은 행사·같은 아티스트 사이에 `SENT`인 섭외 건은 하나다. DB의 부분 유일 인덱스가 지킨다. 같은 쌍을 동시에 보내면 하나만 `201`이고 나머지는 `409 OFFER_ALREADY_EXISTS`다.
- 멱등 키는 쓰지 않는다. 응답을 받지 못해 다시 보낸 보내기는 앞 요청이 아직 `SENT`면 `409 OFFER_ALREADY_EXISTS`다. 그 사이 앞 요청이 취소됐으면 새 섭외 건이 `201`로 생긴다. 그래서 화면은 응답을 받지 못한 보내기를 자동으로 다시 보내지 않고, 목록을 다시 읽어 상태를 보여 준다. 사용자가 목록을 본 뒤 다시 보내기로 하면 새 요청이다.
- 지원은 행사 행을 고치지 않는다. 그래서 등록자의 행사 수정·취소·삭제는 지원 때문에 실패하지 않는다. 진행 중인 지원이 끝날 때까지 잠깐 기다릴 수 있다.
- 지원이 행사를 읽은 뒤 등록자가 행사를 바꾸면, 지원은 `503 OFFER_BUSY`로 끝나고 아무것도 저장하지 않는다. 다시 보내면 바뀐 행사로 판단한다.
- 섭외 요청은 행사 행을 잠근다. 같은 행사의 섭외 요청과 등록자의 행사 수정·취소·삭제는 차례로 처리된다.
- 보내기와 같은 쌍의 취소·거절이 겹치면 먼저 시작한 쪽이 끝난 뒤 다른 쪽이 판단한다. 예를 들어 등록자가 지원을 거절하는 순간 아티스트가 다시 지원하면, 거절이 끝난 뒤 `409 OFFER_REJECTED`다(지원 쪽은 `503 OFFER_BUSY`일 수 있고, 다시 보내면 `409 OFFER_REJECTED`다).
- 거절당한 방향으로 다시 보내지 않는 규칙은 DB가 지킨다. 지원이 진행되는 사이 같은 방향의 섭외 건이 생기고 거절돼도 새 섭외 건은 생기지 않고 `409 OFFER_REJECTED`다.
- 정지: 섭외 건을 지우지 않고 상대 목록에서 숨긴다(§3). 숨은 섭외 건은 취소·거절할 수 없다(`404`).
- 탈퇴: 탈퇴한 사람이 보낸 것과 받은 것을 탈퇴 트랜잭션에서 모두 지운다.
- 행사 삭제: 등록자 목록에 보이는 섭외 건이 상태와 관계없이 하나라도 있으면 삭제는 `409 EVENT_HAS_OFFERS`다(03 §5.6). 행사 취소는 된다. 취소는 섭외 건 상태를 바꾸지 않는다.
- 보낸 뒤에는 출연료·메시지·대상을 바꿀 수 없다. 바꾸려면 취소하고 새로 보낸다.

## 7. 로그와 개인정보

- 출연료와 메시지는 로그에 남기지 않는다. 이 API가 남기는 로그는 `503 OFFER_BUSY`가 될 때의 WARN 한 줄이고, SQLSTATE만 담는다.
- 지원에서 PRIVATE 열람 판정이 거부하면 판정이 남기는 거부 로그가 그대로 남는다(ADR event_management/06 결정 8).
- 상대에게 보이는 것: 등록자는 아티스트 카드와 Trust Profile을, 아티스트는 행사 요약을 본다. 이메일·휴대폰은 어느 쪽에도 없다.
- 섭외 건은 탈퇴할 때 지운다. 그 밖의 보관 기간은 개인정보처리방침이 정한다(NSU-165·NSU-133).

## 8. 예시

등록자의 지원자 목록(`GET /api/v1/events/0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e6f/offers?initiator=ARTIST`):

```json
{
  "items": [
    {
      "id": "0193f0aa-1b2c-7d3e-9f40-5a6b7c8d9e0f",
      "eventId": "0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e6f",
      "artistId": "0193a1b2-c3d4-7e5f-8a6b-7c8d9e0f1a2b",
      "initiator": "ARTIST",
      "status": "SENT",
      "fee": 500000,
      "message": "토요일 저녁 공연 가능합니다.",
      "createdAt": "2026-12-12T16:20:05+09:00",
      "closedAt": null,
      "isEventUpdated": false,
      "artist": {
        "name": "새벽기타",
        "profileImageUrl": null,
        "artistTypes": ["SOLO"],
        "genres": ["POP"],
        "regionCodes": ["11"],
        "feeMin": 300000,
        "feeMax": 800000
      },
      "trustProfile": { }
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1
}
```

- `trustProfile`은 01 §4의 객체이고 예시에서는 줄였다(18 §8과 같다).

아티스트의 받은 섭외 요청(`GET /api/v1/me/offers?initiator=EVENT_PARTNER`):

```json
{
  "items": [
    {
      "id": "0193f0ab-2c3d-7e4f-8a51-6b7c8d9e0f1a",
      "eventId": "0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e6f",
      "artistId": "0193a1b2-c3d4-7e5f-8a6b-7c8d9e0f1a2b",
      "initiator": "EVENT_PARTNER",
      "status": "REJECTED",
      "fee": 450000,
      "message": null,
      "createdAt": "2026-12-12T16:25:40+09:00",
      "closedAt": "2026-12-12T17:02:11+09:00",
      "isEventUpdated": true,
      "event": {
        "id": "0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e6f",
        "name": "2026 가을 축제 1일차 밴드 공연",
        "status": "OPEN",
        "visibility": "PRIVATE",
        "startDate": "2026-12-26",
        "startTime": "18:00",
        "endDate": "2026-12-26",
        "endTime": "21:00",
        "performanceMinutes": 40,
        "regionCode": "11680",
        "venue": "강남구 야외무대",
        "details": {
          "rehearsal": "17:00",
          "stageSize": null,
          "isPaProvided": true,
          "microphones": null,
          "instruments": null,
          "isWaitingRoomProvided": null,
          "isMealProvided": false,
          "isTransportationFeeProvided": null,
          "isAccommodationProvided": false,
          "otherConditions": null
        }
      }
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1
}
```

오류:

```json
{ "code": "OFFER_ALREADY_EXISTS", "message": "이 행사와 아티스트 사이에 진행 중인 지원이나 섭외 요청이 있습니다." }
```

| 요청 | 응답 |
|---|---|
| 같은 행사에 두 번 지원 | `409 OFFER_ALREADY_EXISTS` |
| 등록자가 거절한 지원을 같은 아티스트가 다시 보냄 | `409 OFFER_REJECTED` |
| 거절된 지원을 아티스트가 취소 | `409 OFFER_ALREADY_CLOSED` |
| 이미 거절한 지원을 등록자가 다시 거절 | `204` |
| 아티스트가 자기 지원을 거절 | `403 ACCESS_DENIED` |
| 다른 아티스트의 섭외 건을 취소 | `404 OFFER_NOT_FOUND` |
| 조건에 맞지 않는 아티스트가 PRIVATE 행사에 지원 | `404 EVENT_NOT_FOUND`(없는 행사와 같은 본문) |
| `{"fee": 40.9}` | `400 VALIDATION_ERROR` |
| `{"fee": "abc"}` | `400` `ProblemDetail` |
| `GET /api/v1/me/offers?initiator=artist` | `400 VALIDATION_ERROR`(소문자) |
| `GET /api/v1/me/offers?eventId=` | `400 VALIDATION_ERROR`(빈 값) |

새 오류 code의 `message`:

| `code` | HTTP | `message` |
|---|---|---|
| `INVALID_OFFER_ID` | 400 | 섭외 건 식별자 형식이 올바르지 않습니다. |
| `OFFER_NOT_FOUND` | 404 | 섭외 건을 찾을 수 없습니다. |
| `OFFER_ALREADY_EXISTS` | 409 | 이 행사와 아티스트 사이에 진행 중인 지원이나 섭외 요청이 있습니다. |
| `OFFER_REJECTED` | 409 | 상대가 거절한 요청은 다시 보낼 수 없습니다. |
| `OFFER_ALREADY_CLOSED` | 409 | 이미 취소되었거나 거절된 요청입니다. |
| `OFFER_BUSY` | 503 | 다른 변경을 처리하고 있습니다. 잠시 후 다시 시도해 주세요. |
| `EVENT_HAS_OFFERS` | 409 | 지원이나 섭외 요청 기록이 있는 행사는 삭제할 수 없습니다. |

## 9. 화면이 할 일

화면 모양은 프론트 담당이 정한다. 서버 쪽에서 필요한 연결만 적는다.

- 행사 상세 "이 행사에 지원하기": `POST …/applications`. 들어올 때 `GET /api/v1/me/offers?eventId={eventId}`(`initiator` 없이)로 이 행사와의 섭외 건(내 지원, 받은 섭외 요청)을 본다. `403 IDENTITY_VERIFICATION_REQUIRED`는 본인확인 화면으로, `403 PROFILE_REQUIRED`는 프로필 화면으로 안내한다.
- 아티스트 "섭외 요청" 탭:
  - 받은 섭외 요청: `GET /api/v1/me/offers?initiator=EVENT_PARTNER`로 읽고, 항목의 `id`로 `PUT /api/v1/offers/{offerId}/rejection`을 부른다.
  - 내 지원(보낸 목록): `GET /api/v1/me/offers?initiator=ARTIST`로 읽고, 항목의 `id`로 `PUT /api/v1/offers/{offerId}/cancellation`을 부른다.
  - `initiator`를 빼면 둘 다 온다.
- 등록자:
  - 받은 지원(지원자 목록): `GET /api/v1/events/{eventId}/offers?initiator=ARTIST`로 읽고, 항목의 `id`로 `PUT /api/v1/offers/{offerId}/rejection`을 부른다.
  - 보낸 섭외 요청: 같은 경로를 `initiator=EVENT_PARTNER`로 읽고, 항목의 `id`로 `PUT /api/v1/offers/{offerId}/cancellation`을 부른다.
  - 섭외 요청은 아티스트 카드(추천 결과, 관심 아티스트)에서 `POST /api/v1/events/{eventId}/offers`로 보낸다.
- 행사 삭제가 `409 EVENT_HAS_OFFERS`면 지원·섭외 요청 기록이 있어 지울 수 없다고 안내한다. 취소는 시작 전 `OPEN` 행사에서만 제안한다. 이미 시작했거나 취소된 행사는 기록으로 남는다고 안내한다.
- PRIVATE을 고르거나 PRIVATE으로 바꾸는 화면에, 진행 중인 지원·섭외 요청의 아티스트는 행사 요약(장소·선택정보 포함)을 계속 본다는 안내를 둔다(§3.2).
- 아티스트 목록에서 `event.venue`가 `null`이면 줄인 요약이다. 장소·선택정보 자리에 "볼 수 없는 정보"처럼 안내한다(§3.2).
- `503 OFFER_BUSY`는 잠시 뒤 다시 시도하라고 안내한다.
- 보내기 응답을 받지 못하면(연결 끊김, 시간 초과) 자동으로 다시 보내지 않고 목록을 다시 읽는다(§6).
- `409 OFFER_ALREADY_EXISTS`를 받으면 목록을 다시 읽는다. 아티스트 쪽은 `initiator` 없이 읽어야 받은 섭외 요청도 보인다.

## 10. 테스트 기준

동작마다 테스트 하나를 먼저 쓴다(`tdd`). 설계 원칙 테스트는 ADR offers/00 "원칙을 지키는 테스트"에 있다.

- §5 오류 표의 각 행과 검사 순서 표의 이웃한 두 단계마다, 둘 다 어긋난 요청이 앞 단계의 응답을 받는지 본다.
- §8 오류 예시 표의 각 행.
- 줄인 요약(§3.2): 끝난 섭외 건 + PRIVATE + 판정 미통과면 `venue`·`details`가 `null`. 판정을 통과하는 당사자, `SENT`인 섭외 건, PUBLIC 행사는 모든 필드. 정지된 계정의 남은 토큰이면 PRIVATE은 모두 줄인 요약. `eventId`로 걸러도 같은 요약.
- 취소·거절과 상대 정지가 겹치면: 정지가 먼저면 `404 OFFER_NOT_FOUND`이고 섭외 건은 그대로, 취소·거절이 먼저면 정지가 기다린다.
- 보내기 `201`의 본문이 §2.4와 같고 `isEventUpdated`가 `false`다. 메시지 정리(CRLF, 앞뒤 공백, 보이는 글자 없음 → `null`, 1,000자 경계, 1,001자 `400`, NUL `400`).
- `fee` 경계: `0`과 `1000000000`은 `201`, `-1`과 `1000000001`은 `400`, `"40"`은 받는다.
- 목록: 정렬(같은 초 두 건), `initiator` 거르기, `eventId` 거르기, 페이지 경계, 숨김과 개수, 두 목록의 필드 집합, 문장 수가 항목 수와 무관하다.
- 취소·거절: 같은 상태 `204`, 다른 끝 상태 `409`, 반대쪽 `403`, 남 `404`, 숨은 섭외 건 `404`, 취소한 행사의 섭외 건도 거절된다.
- OpenAPI: 태그 `섭외`와 operation 6개, 오류 응답이 §5 표와 같다.

## 11. 함께 바뀌는 문서

| 문서 | 바뀌는 곳 |
|---|---|
| [03 행사 API](./03_events.md) | §0 범위 표 두 줄, §4 판정 연산 한 문장, §5.6 삭제 규칙 한 줄, §9 오류 표 한 행(`EVENT_HAS_OFFERS`)과 검사 순서 표의 삭제 행 |
| [00 공통 규칙](./00_conventions.md) | §10.1 태그 목록에 `섭외` |
| [ADR event_management/06](../adr/event_management/06_private_event_access_policy.md) | 결정 15: 판정을 `VIEW`와 `APPLY`에서 한다 |
| [ADR event_management/04](../adr/event_management/04_event_content_invariants_and_access.md) | 판정을 부르는 연산에 `APPLY` |
| [ADR user_request_limit/00](../adr/user_request_limit/00_per_account_request_limits.md) | 한도 표에 `OFFER` |
| ADR authentication/02 D4 | 표에 `offers` 행(NSU-167에 요청, 이 PR에서는 고치지 않는다) |

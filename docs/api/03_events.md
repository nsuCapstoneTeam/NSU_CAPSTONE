# 행사 API

EVENT_PARTNER가 행사를 등록·조회·수정·취소·삭제하는 API와, 저장된 행사를 추천 요청의 입력으로 쓰는 규칙이다.

- 구현 이슈: NSU-54 (행사 일정·행사 정보 CRUD), NSU-58 (행사 정보와 추천 요청 연동), NSU-99 (등록 멱등 키, 선택정보 불리언 이름), NSU-121 (음악 조건 선택값 저장), NSU-127 (PRIVATE 열람 판정), NSU-191 (행사 찾기, 장소 종류, 수정 버전 비교), NSU-257 (장소 주소)
- 요구사항: SSOT v1.16(2026-10-18 문서 전체 최종 승인) `EVT-041`~`EVT-044`, `SEC-100`, `DOMAIN-108`, `AI-MATCH-050`·`051`, `ART-028`·`029`. 음악 조건(§3.1·§3.3)은 `EVT-042` v1.17(승인)과 v1.20(초안)을 따른다. 지금 문서 전체 최종 승인 리비전은 v1.17.1이다. 장소 종류(§3.1·§3.3)는 2026-12-08 사용자 결정(`EVT-042` 개정 초안, NSU-191)을 따른다. 장소 주소(§3.1·§3.5)는 2026-12-12 사용자 결정(NSU-257, `EVT-042` 개정 초안 예정)을 따른다
- 결정 기록: [00 행사 단위와 시간대](../adr/event_management/00_event_unit_and_time_window.md), [01 지역 코드 표준](../adr/event_management/01_region_code_standard.md), [02 행사 소프트 삭제](../adr/event_management/02_event_soft_delete.md), [03 행사 등록 멱등 키](../adr/event_management/03_event_registration_idempotency_key.md), [05 행사 음악 조건](../adr/event_management/05_event_music_conditions.md), [06 PRIVATE 행사 열람 조건](../adr/event_management/06_private_event_access_policy.md), [07 행사 찾기와 수정 버전 비교](../adr/event_management/07_event_search_and_update_revision.md), [08 행사 장소 종류](../adr/event_management/08_event_venue_type.md), [09 행사 장소 주소](../adr/event_management/09_event_venue_address.md)
- 관련 계약: [15 행사 찾기](./15_event_search.md), [02 추천 응답](./02_recommendation_trust_and_new_artist.md), 서버 협의 [012](https://linear.app/nsu-capstone/document/012-clap-음악-유사도-기반-곡-추천-흐름-c7c809f92cba)·[014](https://linear.app/nsu-capstone/document/014-추천-생성-잠금재생-동의-확인행사-snapshot-f9e2dfcf426f)·[016](https://linear.app/nsu-capstone/document/016-spring-canonical-검색-입력-생성-및-ai-입력-책임-분리-29ac49c33ada)·[017](https://linear.app/nsu-capstone/document/017-spring-canonical-검색-입력-기반-ai-recommend-server-요청응답-계약-f96a57425124). 검색 문구의 재료(§8.2)와 지문(§8.3)은 SSOT v1.17(2026-11-05 승인) `AI-MATCH-050`·`EVT-042`와 [ADR recommendation_search_input/00](../adr/recommendation_search_input/00_canonical_keyphrase.md)을 따른다
- 용어: [용어집 (CONTEXT)](https://linear.app/nsu-capstone/document/용어집-context-475370673105)
- 공통 규칙: [00_conventions.md](./00_conventions.md). 에러 형식과 공통 `code`는 [ADR-007](../adr/ADR-007-spring-backend-global-exception-handling.md)을 따른다

> 상태: 2026-10-18 NSU-54·58 설계 세션에서 정했다. 같은 날 Codex 설계 리뷰의 지적 4건(PRIVATE 열람, 동시 수정, 생성 중 행사 변경, 오류 형식)을 반영했다(§4, §5.4, §8.4, §12). PR 리뷰의 지적 2건(취소 검사 순서, 수정·취소 동시 요청)도 반영했다(§5.4, §9). 같은 날 NSU-99 설계 세션에서 이 문서의 검토 지적 4건을 반영해 등록 멱등 키(§5.3.1), 선택정보 불리언 이름(§3.4), 다시 보낸 삭제(§5.6), 지역 목록의 페이지네이션 예외(§7)를 더했다. 이름 변경과 키 필수화는 breaking change다(§12.1). 2026-11-22 NSU-121 설계 세션에서 음악 조건 선택 필드 `mood`·`tempo`·`vocal`을 더했다(§3.1·§3.3·§3.5·§5.3.1·§8). 선택 필드 추가라 breaking change가 아니다. 2026-12-02 NSU-127 설계 세션에서 PRIVATE 열람 조건(§4)을 정하고, 등록자가 아닌 사람의 수정·취소·삭제가 행을 잠그지 않게 했다(§5.4). 응답 모양과 오류 코드는 그대로라 breaking change가 아니다(§12.3). 2026-12-08 NSU-191 설계 세션에서 행사 찾기([15](./15_event_search.md))를 더하고, 장소 종류 선택 필드 `venueType`(§3.1·§3.3·§3.5)과 행사 수정의 버전 비교(`revision`, `409 EVENT_CHANGED`, §3.1·§3.5·§5.4·§9)를 넣었다. 선택 필드·응답 필드·오류 코드 추가라 breaking change가 아니다. 2026-12-09 강석윤 님 PR 리뷰에 따라 행사 찾기 공개 스위치를 더했다. 스위치를 켠 뒤 `revision` 없는 수정이 `400`인 것과, 꺼진 동안에도 `revision` 없이 PRIVATE 행사를 PUBLIC으로 바꾸는 수정이 `400`인 것이 breaking change다(§5.4·§12.4). 2026-12-12 NSU-257 설계 세션에서 장소 주소 선택 필드 `venueAddress`(§3.1·§3.5)를 더했다. 카카오 로컬 API 결과는 저장할 수 없어 좌표는 저장하지 않고 응답에도 두지 않는다([ADR 09](../adr/event_management/09_event_venue_address.md) 결정 3). 선택 필드 추가라 breaking change가 아니다(§12.5).

---

## 0. 범위

| 이 문서가 정한다 | 이 문서가 정하지 않는다 |
|---|---|
| 행사의 단위와 필드, 시간대 규칙, 분류 값(§2·§3) | 행사 찾기(`SEARCH-049`, [15](./15_event_search.md)), 댓글(CMT-045~047), Offer·지원(BOOKING-058·059, [22](./22_offers.md)) |
| 열람 권한과 PRIVATE 열람 조건(§4), 상태·취소·삭제(§5) | 섭외 건 당사자가 보는 행사 요약([22](./22_offers.md) §3.2. 상세 열람 규칙은 §4 그대로) |
| 내 행사 목록(§6), 지역 목록(§7) | `DOMAIN-108`의 나머지 상태(`DRAFT`·`MATCHING`·`NEGOTIATING`·`MATCHED`·`CLOSED`)의 전이(Offer 설계) |
| 추천 요청이 저장된 행사를 입력으로 쓰는 방법(§8) | 추천 결과 응답, 다시 보기, 동시 생성 잠금, 생성 횟수 제한(02) |
| 응답 상태와 오류 코드(§9) | 관리자의 행사 숨김(ADMIN-097) |

## 1. 엔드포인트

| 동작 | 메서드·경로 | 호출 주체 | 성공 |
|---|---|---|---|
| 등록 | `POST /api/v1/events` | EVENT_PARTNER | `201` + `Location` + 행사(§3.5) |
| 상세 | `GET /api/v1/events/{eventId}` | 로그인 사용자(§4) | `200` + 행사 |
| 수정 | `PUT /api/v1/events/{eventId}` | 등록자 | `200` + 행사 |
| 취소 | `PUT /api/v1/events/{eventId}/cancellation` | 등록자 | `200` + 행사 |
| 삭제 | `DELETE /api/v1/events/{eventId}` | 등록자 | `204` |
| 내 행사 목록 | `GET /api/v1/me/events` | EVENT_PARTNER | `200` + 페이지(§6) |
| 행사 찾기 | `GET /api/v1/events` | 로그인 사용자 | `200` + 목록([15](./15_event_search.md)) |
| 지역별 행사 수 | `GET /api/v1/events/region-counts` | 로그인 사용자 | `200`(15 §6) |
| 지역 목록 | `GET /api/v1/regions` | 로그인 사용자 | `200`(§7) |

- 모든 요청에 `Authorization: Bearer {accessToken}`이 필요하다(00 §7). 등록에는 `Idempotency-Key` 헤더도 필요하다(§5.3.1).
- `eventId`는 서버가 만드는 UUIDv7이다. 소문자 하이픈 표기이며, 형식이 아니면 `400 INVALID_EVENT_ID`다.
- 취소는 동사 경로 대신 단수형 명사의 1:1 하위 자원(`cancellation`)에 `PUT`으로 둔다(00 §2). 같은 요청을 다시 보내도 결과가 같다. 취소는 되돌릴 수 없으므로 `DELETE …/cancellation`은 없다.
- 이 API는 REST 성숙도 2단계(리소스 + HTTP 메서드·상태 코드)로 설계한다. 응답에 링크(HATEOAS)를 넣지 않는다.

## 2. 행사의 단위

**행사 1건은 EVENT_PARTNER가 아티스트 1팀을 섭외하려고 등록하는 공연 1건이다.** 행사는 이어진 시간대 하나를 갖는다([ADR 00](../adr/event_management/00_event_unit_and_time_window.md)).

- NSU-54의 "행사 일정"은 따로 만드는 리소스가 아니라 행사의 시간대 필드(§3.2)다.
- 여러 날이나 여러 팀이 필요한 행사는 행사를 여러 건 등록한다. 예: 이틀 축제의 1일차 밴드와 2일차 DJ는 2건이다.
- 근거: `EVT-042`의 Event Date는 1개다. `DOMAIN-108`의 `MATCHED`와 `BOOKING-059`의 매칭 성사는 행사와 아티스트 한 쌍의 상태다. 추천 snapshot(서버 협의 014 결정 4)과 Eligibility(`AI-MATCH-051`)도 행사의 시간대 하나를 쓴다.

## 3. 행사 표현

### 3.1 요청 본문 (등록·수정)

등록(`POST`)과 수정(`PUT`)은 같은 본문을 쓴다. 수정은 전체 교체다(§5.4).

| 필드 | 타입 | 필수 | 규칙 | SSOT `EVT-042` |
|---|---|---|---|---|
| `name` | 문자열 | O | 1~100자 | 행사명 |
| `eventType` | enum | O | §3.3 행사 종류 | 행사 종류 |
| `startDate` | `YYYY-MM-DD` | O | §3.2 | Event Date |
| `startTime` | `HH:mm` | O | §3.2 | 공연 시작시간 |
| `endDate` | `YYYY-MM-DD` | O | §3.2 | (v1.16에서 추가) |
| `endTime` | `HH:mm` | O | §3.2 | 공연 종료시간 |
| `performanceMinutes` | 정수 | O | 1 이상, 시간대 길이(분) 이하 | 공연시간 |
| `venue` | 문자열 | O | 1~200자 | 장소 |
| `venueType` | enum \| `null` | | §3.3 장소 종류. 하나만. `null`이거나 빠지면 "정하지 않음" | 장소 종류 (NSU-191, 개정 초안) |
| `venueAddress` | 문자열 \| `null` | | 앞뒤 공백을 지운 뒤 200자 이하. NUL 문자 불가. 빈 문자열·공백만 있으면 `null`로 저장한다. `null`이거나 빠지면 "주소 없음" | 장소 주소 (NSU-257, 개정 초안 예정) |
| `regionCode` | 문자열 | O | 지역 목록(§7)에 있는 시·군·구 코드 5자리 | 지역 |
| `artistType` | enum \| `null` | | §3.3 공연 형태. `null`이거나 빠지면 "상관없음" | 희망 Artist Type |
| `genres` | enum 배열 | O | §3.3 장르. 1~3개, 중복 불가 | 희망 Genre |
| `mood` | enum \| `null` | | §3.3 분위기. 하나만. `null`이거나 빠지면 "고르지 않음" | 분위기 (v1.20 초안) |
| `tempo` | enum \| `null` | | §3.3 템포. 하나만. `null`이거나 빠지면 "고르지 않음" | 템포 (v1.20 초안) |
| `vocal` | enum \| `null` | | §3.3 보컬. 하나만. `null`이거나 빠지면 "고르지 않음" | 보컬 (v1.20 초안) |
| `budgetMin` | 정수 | O | 원 단위. 0 이상 | 예산 Min |
| `budgetMax` | 정수 | O | 원 단위. `budgetMin` 이상, 1,000,000,000 이하 | 예산 Max |
| `expectedAudience` | 정수 | O | 1~1,000,000 | 예상 관객수 |
| `description` | 문자열 | O | 1~2,000자 | 행사 설명 |
| `visibility` | enum | O | `PUBLIC` / `PRIVATE` | 공개 타입 |
| `details` | 객체 \| `null` | | §3.4. `null`이거나 빠지면 선택정보를 모두 비운다 | 선택정보 |
| `revision` | 정수 \| `null` | | 수정에서 버전 비교에 쓴다(§5.4). 0 이상. 빠지거나 `null`이면 행사 찾기 공개 스위치가 꺼진 서버에서는 비교하지 않고, 켠 서버에서는 수정이 `400 VALIDATION_ERROR`다. JSON 숫자만 받는다. 문자열(`""`, `"3"`)은 숫자로 바꾸지 않고 Spring 표준 400(`ProblemDetail`)이다. 등록도 형식은 검사하지만 값은 쓰지 않는다 | (없음, NSU-191) |

- 글자 수는 앞뒤 공백을 지운 뒤 센다. 필수 문자열이 비면 `400 VALIDATION_ERROR`다.
- 날짜·시각·enum 값은 서버가 문자열로 받아 직접 검사한다. 형식이 틀리거나 목록에 없는 값은 `400 VALIDATION_ERROR`다. JSON 변환 단계에서 실패해 Spring 표준 400(`ProblemDetail`)이 나가지 않게 하기 위해서다(ADR-007 §4.4).
- 정수 필드(`performanceMinutes`, `budgetMin`, `budgetMax`, `expectedAudience`, `revision`)에 소수(`40.9`)를 보내면 `400 VALIDATION_ERROR`다. 잘라서 저장하지 않는다.
- JSON 문법이 깨졌거나, 요청 값을 필드 타입으로 바꿀 수 없으면(정수 필드에 `"abc"` 등) 역직렬화가 실패해 Spring 표준 400(`ProblemDetail`)이다(ADR-007 §4.4). 이때는 `code`가 없으므로 클라이언트는 HTTP 상태로 판단한다. 정상 화면에서는 생기지 않는 클라이언트 오류다(2026-10-18 결정).
- Jackson 기본 설정은 바꿀 수 있는 값은 변환해 받는다(예: 정수 필드에 문자열 `"40"`). 이렇게 역직렬화에 성공한 값은 위 경우가 아니며, 이 문서의 검증 규칙을 그대로 거친다. 예외는 `revision`이다. 빈 문자열이 `null`로 읽혀 버전 비교를 건너뛰지 않도록 JSON 숫자만 받는다(위 표).
- 서버가 정하는 필드(`id`, `eventPartnerId`, `status`, `createdAt`, `updatedAt`)를 본문에 넣으면 무시한다. 상태는 취소 API로만 바뀐다. 등록은 `revision`의 형식만 검사하고 값은 쓰지 않는다(멱등 키의 본문 비교에도 넣지 않는다). 수정의 `revision`은 저장하지 않고 비교에만 쓴다(§5.4).
- 예산이 0~0이면 무보수 행사다. 아티스트 설문(2026-10-17)에서 출연료를 받지 않은 공연이 많아, 무보수 여부를 예산으로 표현한다.
- 예산의 단위는 아티스트 출연료(`ART-028`)·Offer 금액(`BOOKING-059`)과 같은 원이다. 화면이 만 원 단위로 입력받으면 10,000을 곱해 보낸다.
- 분위기·템포·보컬은 행사에서 선택 항목이다([ADR 05](../adr/event_management/05_event_music_conditions.md)). "상관없음"을 나타내는 코드는 없고, 고르지 않으면 필드를 빼거나 `null`로 보낸다. 고르지 않은 칸은 검색 문구에서 빠진다([ADR recommendation_search_input/00](../adr/recommendation_search_input/00_canonical_keyphrase.md) 결정 4).
- 세 값은 §3.3의 코드와 대소문자까지 같아야 한다. 빈 문자열 `""`, 소문자(`"energetic"`), 앞뒤 공백이 있는 값(`" CALM"`), 목록에 없는 값은 `400 VALIDATION_ERROR`다. 빈 문자열은 "고르지 않음"이 아니다. 숫자·불리언은 Jackson이 문자열로 바꾼 뒤 목록에 없는 값이라 같은 `400 VALIDATION_ERROR`다.
- 세 필드에는 값 하나만 보낸다. 배열·객체를 보내면 필드 타입으로 바꿀 수 없어 Spring 표준 400(`ProblemDetail`)이다(위 역직렬화 규칙).
- 장소 종류(`venueType`)도 선택 항목이다([ADR 08](../adr/event_management/08_event_venue_type.md)). 고르지 않으면 필드를 빼거나 `null`로 보낸다. 값 규칙(대소문자, 빈 문자열, 배열·객체)은 위 세 값과 같다. 장소(`venue`)는 그대로 필수이고, 장소 종류가 장소 글을 대신하지 않는다.
- 장소 주소(`venueAddress`)도 선택 항목이다([ADR 09](../adr/event_management/09_event_venue_address.md)). 화면은 카카오 우편번호 서비스에서 고른 도로명 주소를 보내고, 도로명 주소가 없으면 지번 주소를 보낸다. `regionCode`는 같은 검색 결과의 시군구 코드로 만든다. 일반구는 끝자리를 0으로 바꿔 시로 올린다([ADR 09](../adr/event_management/09_event_venue_address.md) 결정 1). 서버는 주소가 실제로 있는지, `regionCode`와 맞는지 검사하지 않고, 주소로 `regionCode`를 고치지도 않는다. 좌표는 받지도 저장하지도 않는다(본문의 `venueLat`·`venueLng`는 계약에 없는 필드라 무시한다). 장소(`venue`)는 그대로 필수이고 상세 위치(건물 안 무대 등)를 적는다. 지번·우편번호·상세 주소 칸은 따로 없다.

### 3.2 시간대

**시간대는 아티스트가 비워 둬야 하는 시작~종료 구간이고, 공연시간은 그 안에서 실제로 무대에 서는 길이다.**

```text
시작 = startDate + startTime   (Asia/Seoul 벽시계 값, 오프셋 없음)
종료 = endDate + endTime
0 < 종료 − 시작 ≤ 24시간
1 ≤ performanceMinutes ≤ (종료 − 시작)의 분
```

| 예 | 시간대 | `performanceMinutes` |
|---|---|---|
| 결혼식 축가 | 2026-05-23 12:00 ~ 2026-05-23 13:00 | 5 |
| 기업 만찬 공연 | 2026-12-18 18:00 ~ 2026-12-18 21:00 | 30 |
| 축제 밴드 공연 | 2026-11-06 19:00 ~ 2026-11-06 19:40 | 40 |
| 클럽 심야 DJ | 2026-11-07 22:00 ~ 2026-11-08 02:00 | 120 |

- 자정을 넘기는 시간대는 `endDate`를 다음 날로 적는다. 같은 날 행사는 `endDate = startDate`다.
- 시간대 길이가 24시간을 넘으면 `400 VALIDATION_ERROR`다. 여러 날 머무는 공연은 날마다 행사를 나눠 등록한다.
- 등록·수정한 값의 시작이 지금(서버 시계, Asia/Seoul)과 같거나 이르면 `400 EVENT_START_IN_PAST`다. 화면을 열어 둔 사이에 시작 시각이 지나는 경우를 화면이 알아보고 안내할 수 있게 별도 코드로 둔다.
- 가용 일정 판정(`ART-029`, `AI-MATCH-051`)은 시간대 전체를 쓴다. 아티스트는 시간대 전체가 비어 있어야 후보가 된다. 판정 규칙은 NSU-34·48에서 정한다.

### 3.3 분류 값

분류 값은 UPPER_SNAKE 코드로 주고받는다. 아래 표의 한국어 이름은 화면 표시에 쓴다. 검색 문구(§8.2)에 쓰는 영어 문구는 [ADR recommendation_search_input/00](../adr/recommendation_search_input/00_canonical_keyphrase.md)이 정한다. enum 규칙(00 §3)을 따르므로 값은 추가될 수 있고, 삭제와 의미 변경은 breaking change다.

**행사 종류** `eventType` — 행사와 [EVENT_PARTNER 프로필](./05_event_partner_profile.md)의 주요 행사 종류가 쓴다. 값을 더할 때는 두 테이블의 `CHECK`를 같은 마이그레이션에서 고친다.

| 코드 | 이름 |
|---|---|
| `UNIVERSITY_FESTIVAL` | 대학 축제 |
| `CAMPUS_EVENT` | 동아리·학과 행사 |
| `LOCAL_FESTIVAL` | 지역 축제·공공 행사 |
| `CORPORATE_EVENT` | 기업 행사 |
| `CONCERT` | 공연·콘서트 |
| `SMALL_VENUE` | 카페·소규모 공연 |
| `WEDDING` | 결혼식 |
| `OTHER` | 기타 |

**장소 종류** `venueType` — 공연하는 공간의 종류다. 행사 종류는 행사의 성격(무슨 행사인가)이고, 장소 종류는 공간의 종류(어디서 하는가)다. 둘은 따로 고르고, 조합을 검사하지 않는다. 예: 결혼식(`WEDDING`)은 호텔·웨딩홀에서도 야외에서도 열린다.

| 코드 | 이름 |
|---|---|
| `PERFORMANCE_HALL` | 실내 공연장 |
| `OUTDOOR` | 야외 |
| `CAFE_BAR` | 카페·바 |
| `HOTEL_WEDDING_HALL` | 호텔·웨딩홀 |
| `SCHOOL_AUDITORIUM` | 학교 강당 |
| `OTHER` | 기타 |

- 고르지 않으면 `null`이다. NSU-191 전에 등록한 행사는 `null`이다. 행사 찾기에서 장소 종류 조건을 보내면 `null`인 행사는 나오지 않는다([15](./15_event_search.md) §3.3).
- 값은 v1 안에서 더해질 수 있다(00 §3). 화면은 모르는 값을 받으면 일반 문구로 보이고, 수정할 때 그 값을 그대로 보낸다.
- 추천에 쓰지 않는다. 검색 문구, Eligibility, PRIVATE 열람 조건(§4), 지문(§8.3)에 들어가지 않는다([ADR 08](../adr/event_management/08_event_venue_type.md) 결정 6).
- 값을 더할 때는 enum과 `events`의 `CHECK`(`ck_events_venue_type`)를 같은 마이그레이션에서 고친다.

**공연 형태** `artistType` — 아티스트 프로필의 공연 형태와 같은 목록이다. 값을 더할 때는 `artist_profiles`의 `CHECK`도 같은 마이그레이션에서 고친다.

| 코드 | 이름 |
|---|---|
| `SOLO` | 솔로 |
| `DUO_GROUP` | 듀오·그룹 |
| `BAND` | 밴드 |
| `DJ` | DJ |

- 행사의 `artistType = null`은 "상관없음"이다. 이때 Eligibility는 공연 형태를 평가하지 않는다(`AI-MATCH-051`). 형태를 지정하면 아티스트 프로필의 공연 형태와 일치해야 하고, 형태를 입력하지 않은 아티스트는 통과하지 못한다.

**장르** `genres` — 아티스트 프로필의 장르와 같은 목록이다. 값을 더할 때는 `artist_profiles`의 `CHECK`도 같은 마이그레이션에서 고친다.

| 코드 | 이름 |
|---|---|
| `POP` | 팝·대중가요 |
| `BALLAD` | 발라드 |
| `ROCK` | 록 |
| `HIPHOP` | 힙합·랩 |
| `RNB_SOUL` | R&B·소울 |
| `JAZZ` | 재즈 |
| `ELECTRONIC` | EDM·일렉트로닉 |
| `ACOUSTIC` | 어쿠스틱·포크 |
| `CLASSICAL` | 클래식 |
| `TROT` | 트로트 |

- 행사는 1~3개를 고른다. 순서에는 뜻이 없다. 응답은 위 표의 순서로 돌려준다(요청 `["ROCK", "POP"]` → 응답 `["POP", "ROCK"]`).

**지역** `regionCode` — 시·군·구 코드다. 목록과 규칙은 §7에 있다.

**음악 조건** `mood`·`tempo`·`vocal` — 추천 검색 문구의 재료다(§8.2). 축마다 하나만 고르거나 고르지 않는다. 화면 이름과 검색 문구는 [ADR recommendation_search_input/00](../adr/recommendation_search_input/00_canonical_keyphrase.md) 결정 3이 정한다. 화면은 아래 코드를 보내고, 영어 문구는 서버 안에서만 쓴다(SSOT `AI-MATCH-050` v1.20 초안).

분위기 `mood`

| 코드 | 이름 |
|---|---|
| `ENERGETIC` | 신나는 |
| `CHEERFUL` | 밝은 |
| `EMOTIONAL` | 감성적인 |
| `CALM` | 차분한 |
| `ROMANTIC` | 로맨틱한 |
| `GRAND` | 웅장한 |

템포 `tempo`

| 코드 | 이름 |
|---|---|
| `SLOW` | 느림 |
| `MEDIUM` | 보통 |
| `FAST` | 빠름 |

보컬 `vocal` — 곡에 들리는 목소리를 고르는 값이다. 아티스트의 성별을 고르는 값이 아니다. 화면 문구도 이 뜻이 드러나게 쓴다.

| 코드 | 이름 |
|---|---|
| `INSTRUMENTAL` | 연주곡 |
| `WITH_VOCALS` | 보컬 있음 |
| `MALE_VOCALS` | 남성 보컬 |
| `FEMALE_VOCALS` | 여성 보컬 |

- 고르지 않으면 `null`이다. NSU-121 전에 등록한 행사는 세 값이 모두 `null`이다.
- 값을 더할 때는 enum과 `events`의 `CHECK`(`ck_events_mood`·`ck_events_tempo`·`ck_events_vocal`)를 같은 마이그레이션에서 고친다. 값 삭제와 의미 변경은 breaking change다(위 머리 문단). 절차는 [ADR 05](../adr/event_management/05_event_music_conditions.md) 결정 7에 있다.

### 3.4 선택정보 `details`

`EVT-042` 선택정보 10개다. 모두 `null`일 수 있다. 제공 여부는 `true`(제공)·`false`(제공 안 함)·`null`(정하지 않음)이고, 내용은 짧은 텍스트다.

| 필드 | 타입 | 규칙 | SSOT 항목 |
|---|---|---|---|
| `rehearsal` | 문자열 \| `null` | 100자 이하 | 리허설시간 |
| `stageSize` | 문자열 \| `null` | 100자 이하 | 무대크기 |
| `isPaProvided` | 불리언 \| `null` | | PA |
| `microphones` | 문자열 \| `null` | 100자 이하 | 마이크 |
| `instruments` | 문자열 \| `null` | 100자 이하 | 악기 |
| `isWaitingRoomProvided` | 불리언 \| `null` | | 대기실 |
| `isMealProvided` | 불리언 \| `null` | | 식사 |
| `isTransportationFeeProvided` | 불리언 \| `null` | | 교통비 |
| `isAccommodationProvided` | 불리언 \| `null` | | 숙박 |
| `otherConditions` | 문자열 \| `null` | 500자 이하 | 기타 조건 |

- 선택정보는 화면에 보여 주는 정보다. 지문·추천·Eligibility에 쓰지 않는다(§8).
- 빈 문자열은 `null`로 저장한다.
- 불리언 필드 이름은 `is`로 시작한다(00 §2). 2026-10-18에 `paProvided` 등에서 바꿨다. 옛 이름으로 보내면 모르는 필드로 무시되어 `null`로 저장된다. 서버에는 2026-10-20 NSU-99 구현 PR(#142)로 반영됐다(§12.1).

### 3.5 응답 본문 (행사)

| 필드 | 타입 | 설명 |
|---|---|---|
| `id` | UUID 문자열 | 행사 식별자 |
| `eventPartnerId` | UUID 문자열 | 등록한 EVENT_PARTNER의 `users.id` |
| `status` | enum | `OPEN` / `CANCELLED`(§5.1) |
| 요청 필드 전부 | §3.1 | `details`는 항상 객체다. `artistType`·`mood`·`tempo`·`vocal`·`venueType`은 고르지 않았으면, `venueAddress`는 주소가 없으면 `null`이다(필드를 생략하지 않는다) |
| `createdAt` | 시각(00 §4) | 등록 시각 |
| `updatedAt` | 시각(00 §4) | 마지막으로 수정·취소한 시각 |
| `revision` | 정수 | 행사의 버전. 등록하면 `0`이다. 수정·취소로 행사가 바뀌면 커진다. 이미 취소한 행사를 다시 취소하면 그대로다. 증가 폭과, 같은 내용으로 고친 수정에서 커지는지는 약속하지 않는다. 화면은 값을 계산하거나 비교하지 않고 받은 값을 수정 본문에 그대로 넣는다(§5.4) |

- 응답 모양은 보는 사람과 관계없이 같다.
- PUBLIC 행사는 다른 사용자에게도 예산을 포함해 모두 보인다. 행사 찾기([15](./15_event_search.md), `SEARCH-049`)가 Price를 검색 조건으로 쓰기 때문이다.
- 삭제 정보(`deletedAt` 등)는 내보내지 않는다.
- 음악 조건은 코드로만 내보낸다. 검색 문구와 매핑 버전은 내보내지 않는다.
- 장소 주소의 공개 범위는 다른 필드와 같다. PRIVATE 행사의 주소는 상세 조회가 `200`인 사람에게만 나간다(§4). 지역별 행사 수([15](./15_event_search.md) §6)에는 없다.

### 3.6 불변식

테스트는 아래 불변식을 기준으로 쓴다.

1. `0 < 종료 − 시작 ≤ 24시간`, `1 ≤ performanceMinutes ≤ (종료 − 시작)의 분`.
2. `0 ≤ budgetMin ≤ budgetMax ≤ 1,000,000,000`.
3. `1 ≤ genres의 개수 ≤ 3`, 중복이 없고 §3.3 표의 순서다. DB도 개수·허용 값(`ck_events_genres`)과 1차원·중복 없음(`ck_events_genres_distinct`)을 막는다.
4. `artistType = null` ⇔ 공연 형태 "상관없음".
5. `details`는 객체이고 `null`이 아니다. 하위 필드는 `null`일 수 있다.
6. `status`는 v1에서 `OPEN`·`CANCELLED`이며 값이 추가될 수 있다(00 §3). 클라이언트는 모르는 값을 받아도 실패하지 않는다.
7. `updatedAt ≥ createdAt`.
8. `mood`·`tempo`·`vocal`은 각각 `null`이거나 §3.3 목록의 코드 하나다. `null` ⇔ 고르지 않음.
9. `venueType`은 `null`이거나 §3.3 목록의 코드 하나다. `null` ⇔ 정하지 않음.
10. `revision`은 0 이상의 정수이고 같은 행사에서 줄지 않는다.
11. `venueAddress`는 `null`이거나, 앞뒤 공백이 없고 NUL 문자가 없는 1~200자 글이다.

## 4. 열람 권한

`EVT-043`·`EVT-044`·`SEC-100`에 따라 백엔드가 판정한다([ADR 06](../adr/event_management/06_private_event_access_policy.md)).

| 호출자 | PUBLIC 행사 | PRIVATE 행사 |
|---|---|---|
| 등록자 | 볼 수 있다 | 볼 수 있다 |
| 아래 조건에 모두 맞는 사용자 | 볼 수 있다 | 볼 수 있다 |
| 그 밖의 로그인 사용자(ARTIST·EVENT_PARTNER) | 볼 수 있다 | 볼 수 없다(`404`) |
| 로그인하지 않음 | `401` | `401` |

**등록자가 아닌 사용자는 아래 조건을 모두 만족해야 PRIVATE 행사를 본다.**

| 조건 | 통과 기준 |
|---|---|
| 실명 본인확인 | 실명 본인확인([08](./08_identity_verification.md))을 마친 `ACTIVE` ARTIST(`VERIFIED_ARTIST`)다. EVENT_PARTNER, 정지·탈퇴한 계정, 실명 본인확인을 하지 않은 ARTIST는 볼 수 없다 |
| 프로필 | 아티스트 프로필([09](./09_artist_profile.md))이 있고 공연 가능 지역과 출연료 최소를 입력했다. 행사가 공연 형태(`artistType`)를 정했으면 공연 형태도 입력했다 |
| 행사 시간대 일정 | 아티스트 일정([11](./11_artist_schedules.md))의 `AVAILABLE`이 행사 시간대 `[시작, 끝)` 전체를 덮는다. 끝과 시작이 같은 두 일정은 이어진 것으로 본다. 행사 시간대와 겹치는 `HOLD`·`BOOKED`·`UNAVAILABLE` 일정이 없다. 끝이 맞닿기만 한 일정은 겹치지 않는다 |
| 지역 | 공연 가능 지역에 행사의 시·군·구 코드나 그 시·도 코드가 있다 |
| 예산 | 출연료 최소 ≤ 행사 예산 최대다(같으면 통과). 출연료 최대와 예산 최소는 보지 않는다 |
| 공연 형태 | 행사가 `artistType`을 정했을 때만 본다. 그 값이 프로필 공연 형태에 있다 |
| 장르 | 행사 장르와 프로필 장르가 하나 이상 겹친다. 프로필 장르가 비었으면 볼 수 없다 |

- 프로필부터 공연 형태까지는 추천 후보의 아티스트 조건(`AI-MATCH-051`, [ADR recommendation_eligibility/00](../adr/recommendation_eligibility/00_eligibility_rules.md))과 같은 식이고, 같은 코드로 판정한다. 장르는 열람에만 쓴다.
- 판정은 요청마다 지금 저장된 값으로 한다. 아티스트가 프로필·일정을 바꾸거나 등록자가 행사를 바꾸면 다음 요청부터 결과가 바뀐다. 한 요청의 행사와 판정 값은 같은 시점의 값이다(ADR 06 결정 3).
- 볼 수 없으면 행사가 없을 때와 같은 `404 EVENT_NOT_FOUND`이고 본문도 같다. 어느 조건에서 떨어졌는지 알려 주지 않는다. 응답 시간은 같다고 약속하지 않는다(판정 조회 수가 다르다, ADR 06 Consequences).
- 판정에 필요한 값을 읽다 실패해도 같은 `404 EVENT_NOT_FOUND`다. 볼 수 있다고 판정하지 않고, 서버는 ERROR 로그로 장애를 남긴다. 행사 자체를 읽지 못하면 누구에게나 `500`이다. DB 연결을 연결 대기 상한(약 1초) 안에 빌리지 못하면 행사를 읽기 전이므로 누구에게나 `503 SERVER_BUSY`다(§9). 판정 도중 DB 연결이 끊겨 롤백까지 실패하면 `500`일 수 있다(ADR 06 결정 2의 경계).
- 행사 상태와 관계없다. 조건에 맞으면 취소한 행사, 시작한 행사, 지난 행사도 본다(§5.2). 단, 행사 시간대의 일정이 `HOLD`·`BOOKED`로 바뀐 아티스트는 더 보지 못한다. Offer·섭외 당사자가 PRIVATE 행사를 보는 규칙은 Offer 설계에서 정한다.
- 행사 찾기 목록([15](./15_event_search.md))은 이 조건을 통과한 PRIVATE 행사만 보여 준다. 목록 범위(`OPEN`, 시작 전) 안에서 목록에 나오는 것과 상세 조회가 `200`인 것은 같다(15 §2).
- 화면은 PRIVATE을 고를 때 "실명 본인확인을 마친 아티스트 중 일정·지역·예산·장르·공연 형태가 이 행사와 맞는 아티스트만 볼 수 있어요"처럼 안내한다.

예: 결혼식 PRIVATE 행사(장르 `BALLAD`·`ACOUSTIC`, 지역 `11680` 서울 강남구, 예산 500,000~1,000,000원, 공연 형태 정하지 않음, 토요일 12:00~13:00). 기준 아티스트는 실명 본인확인을 마친 `ACTIVE` ARTIST다. 프로필은 공연 가능 지역 `11`(서울), 출연료 300,000~800,000원, 장르 `BALLAD`이고, 일정은 토요일 10:00~14:00 `AVAILABLE` 하나다. 표는 기준에서 한 가지만 바꾼 결과다.

| 바꾼 것 | 결과 |
|---|---|
| 없음 | `200` |
| 장르 `ROCK` | `404` |
| 장르 없음(`[]`) | `404` |
| 출연료 200,000~400,000원 | `200`(예산보다 싸도 본다) |
| 출연료 1,000,000~2,000,000원 | `200`(출연료 최소 = 예산 최대) |
| 출연료 1,200,000~2,000,000원 | `404` |
| 일정이 10:00~12:30 `AVAILABLE` 하나 | `404`(행사 시간대를 다 덮지 못함) |
| 일정이 10:00~12:30, 12:30~14:00 `AVAILABLE` 두 개 | `200`(맞닿은 일정은 이어진다) |
| 일정이 10:00~12:30 `AVAILABLE`, 12:30~13:30 `BOOKED` | `404` |
| 일정이 10:00~13:00 `AVAILABLE`, 13:00~14:00 `BOOKED` | `200`(끝이 맞닿기만 한 `BOOKED`) |
| 공연 가능 지역 `26`(부산) | `404` |
| 공연 가능 지역 `11680`(강남구) | `200` |
| 행사가 공연 형태 `BAND`를 정했고 프로필 공연 형태가 `[]` | `404` |
| 실명 본인확인 기록 없음 | `404` |
| 호출자가 이 행사의 등록자가 아닌 EVENT_PARTNER | `404` |
| 행사를 취소함 | `200` |

- 삭제한 행사는 등록자에게도 `404`다(§5.6).
- 02 §5의 추천 API `403`/`404`도 이 규칙을 쓴다. 등록자가 아니면 PUBLIC 행사는 `403`, PRIVATE 행사는 `404`다.
- 수정·취소·삭제는 다르다. 등록자가 아닌 사람이 PUBLIC 행사를 바꾸려 하면 `403`이다. PRIVATE 행사면 위 조건에 맞는 사용자도 `404`다. 조건 판정은 상세 조회와 지원([22](./22_offers.md))에서만 한다([ADR 06](../adr/event_management/06_private_event_access_policy.md) 결정 15). 등록자가 아닌 사람의 요청은 행을 잠그지 않는다(§5.4).

## 5. 상태, 수정, 취소, 삭제

### 5.1 상태

| 상태 | 뜻 |
|---|---|
| `OPEN` | 등록된 행사. 등록하면 바로 이 상태다 |
| `CANCELLED` | EVENT_PARTNER가 행사를 열지 않기로 한 상태. 되돌릴 수 없다 |

- `DOMAIN-108`의 나머지 상태(`DRAFT`, `MATCHING`, `NEGOTIATING`, `MATCHED`, `CLOSED`)는 Offer·추천 설계에서 전이를 정한다. `CLOSED`가 "모집 마감"인지 "행사 종료"인지도 그때 정한다.
- 임시 저장(`DRAFT`)은 두지 않는다. 등록할 때 필수 항목을 모두 검사한다.

### 5.2 시작 시각 기준 잠금

**행사가 시작하면(시작 ≤ 지금) 수정·취소·추천 생성을 막는다.** 상태는 `OPEN` 그대로 둔다.

| 행사 | 수정 | 취소 | 추천 생성 | 조회·삭제·추천 다시 보기·재생 주소 |
|---|---|---|---|---|
| 시작 전, `OPEN` | `200` | `200` | 허용(02) | 허용 |
| 시작 후, `OPEN` | `409 EVENT_ALREADY_STARTED` | `409 EVENT_ALREADY_STARTED` | `409 EVENT_ALREADY_STARTED` | 허용 |
| `CANCELLED` | `409 EVENT_CANCELLED` | `200`(변화 없음) | `409 EVENT_CANCELLED` | 허용 |
| 삭제됨 | `404` | `404` | `404` | `404` |

- "지금"은 서버 시계의 Asia/Seoul 시각이다.
- 취소됐으면서 시작한 행사는 `EVENT_CANCELLED`를 먼저 쓴다. 취소 요청은 `200`이다.
- 시작한 행사를 수정해 시작을 미래로 바꾸는 것도 `409`다. 저장된 행사의 상태를 먼저 본다.
- 재생 주소는 지금처럼 서버 협의 014 결정 3의 동의·저작권 확인을 거친다.

### 5.3 등록

- EVENT_PARTNER만 등록한다. ARTIST는 `403 ACCESS_DENIED`다.
- 요청마다 멱등 키(`Idempotency-Key` 헤더)를 보낸다(§5.3.1).
- 응답은 `201 Created`, `Location: /api/v1/events/{eventId}`, 본문은 행사(§3.5)다.
- 등록 요청 수는 계정마다 제한한다(§5.7, SSOT `SEC-118`). 키를 바꿔 가며 보내도 연달아 5건 뒤에는 3분마다 1건이다. 남은 위험은 다음과 같다.
  - 여러 계정이 동시에 같은 키로 몰리면 기다리는 요청들이 DB 연결 풀(기본 10개)을 다 쓸 수 있다. 계정 간 동시 처리 상한은 후속 이슈 NSU-175에서 정한다.
  - Redis 장애 동안은 서버 메모리로 센다. 서버를 다시 시작하면 그 카운터가 사라지고, 메모리로 넘어갈 때와 Redis로 돌아올 때 각각 계정마다 최대 5건이 더 들어올 수 있다.

#### 5.3.1 멱등 키

> 구현 상태: 이 절과 §3.4의 이름 변경은 2026-10-20 NSU-99 구현 PR(#142)로 서버에 반영됐다. 서버는 이 헤더가 없으면 등록을 받지 않고, 선택정보 불리언은 새 이름만 읽는다(§12.1).

**응답이 끊겨 다시 보낸 등록이 행사를 하나 더 만들지 않도록, 등록 요청마다 멱등 키를 받는다**([ADR 03](../adr/event_management/03_event_registration_idempotency_key.md)). 같은 키로 다시 오면 행사를 새로 만들지 않고, 그 키로 만든 행사를 돌려준다.

```http
POST /api/v1/events
Authorization: Bearer {accessToken}
Idempotency-Key: 8e03978e-40d5-43e8-bc93-6894a57f9324
Content-Type: application/json
```

| 항목 | 규칙 |
|---|---|
| 필수 | 등록 요청마다 보낸다. 없으면 `400 VALIDATION_ERROR`다 |
| 값 | 소문자 하이픈 표기 UUID(00 §6)이며 버전은 묻지 않는다. 따옴표로 감싸지 않는다. 형식이 틀리면 `400 VALIDATION_ERROR`다 |
| 범위 | 키는 등록자마다 따로다. 다른 사용자가 같은 값을 보내도 서로 영향이 없다 |
| 기록 | 행사를 저장할 때 키와 본문 해시를 함께 기록한다. 행사를 저장하지 못한 요청의 키는 기록하지 않는다 |
| 기억하는 기간 | 그 키로 만든 행사 행이 있는 동안이다. 행사를 삭제한 뒤에도 기억한다(§5.6) |

- 등록 외의 API는 이 헤더를 읽지 않는다. 수정·취소는 다시 보내도 결과가 같고, 다시 보낸 삭제는 §5.6을 따른다.
- 상태 코드(키 없음 `400`, 다른 본문 `422`)는 IETF `Idempotency-Key` 헤더 초안(draft-07)을 따른다. 값을 따옴표로 감싸는 초안의 문법과, 처리 중인 요청에 대한 `409`는 따르지 않는다(ADR 03).

**같은 키로 다시 보낸 요청**

| 같은 키로 먼저 보낸 요청 | 다시 보낸 요청의 응답 |
|---|---|
| 행사를 저장했고, 그 행사를 삭제했다 | `404 EVENT_NOT_FOUND`(§5.6). 본문은 비교하지 않는다 |
| 행사를 저장했고, 본문이 같다 | `201`, 처음과 같은 `Location`, **지금의** 행사(§3.5). 그 사이 수정·취소했으면 바뀐 값이다 |
| 행사를 저장했고, 본문이 다르다 | `422 IDEMPOTENCY_KEY_REUSED`. 행사는 바뀌지 않는다 |
| 행사를 저장하지 못했다(검증 실패, 서버 오류 등) | 기록된 키가 없으므로 처음 보낸 요청처럼 처리한다 |
| 아직 처리 중이다 | 먼저 보낸 요청이 끝날 때까지 기다린 뒤 위 행 가운데 하나로 응답한다. 기다림이 상한을 넘으면 `503 EVENT_REGISTRATION_UNAVAILABLE`이다 |

- 같은 키의 요청이 동시에 와도 행사는 하나만 만들어진다. DB가 (등록자, 키)의 중복을 막는다.
- 등록의 SQL 문장마다 잠금 대기와 실행 시간에 상한(설정값, 기본 3초)이 있다. 같은 키의 처리 중인 요청을 기다리는 INSERT도 여기에 든다. 넘으면 행사를 저장하지 않고 `503 EVENT_REGISTRATION_UNAVAILABLE`이다. 먼저 보낸 요청이 멈춰도 기다리는 요청들이 DB 연결을 붙잡고 있지 않게 하기 위해서다.
- 상한은 트랜잭션 전체가 아니라 문장마다 걸린다. 등록에서 오래 기다릴 수 있는 문장은 같은 키의 INSERT 하나라서, 실제 대기는 상한 남짓이다.
- `503`에는 `Retry-After`를 붙이지 않는다. 서버도 언제 풀릴지 모르기 때문이다. 화면은 다른 `5xx`처럼 아래 간격 규칙에 따라 같은 키로 다시 보낸다.
- 본문은 검증과 정규화(§3.1·§3.3·§3.4)를 마친 값으로 비교한다. 앞뒤 공백, 필드 순서, `genres`의 순서, `artistType`·`mood`·`tempo`·`vocal`·`venueType`·`venueAddress`나 `details`를 뺐는지 `null`로 보냈는지, 선택정보와 `venueAddress`의 빈 문자열과 `null`만 다른 본문은 같은 본문이다. 서버가 무시하는 필드(§3.1, 등록의 `revision` 포함)는 비교하지 않는다.
- 시작 시각 검사(`EVENT_START_IN_PAST`)는 같은 키의 요청을 정리한 뒤, 행사를 새로 만드는 요청에만 한다(§9). 먼저 보낸 요청이 이미 저장했거나 아직 처리 중이면 다시 보낸 요청은 그 결과를 받으므로, 그사이 시작 시각이 지나도 `201`이다.
- 본문 해시는 §8.3의 `isEventChanged` 지문과 다르다. 지문은 추천 입력 필드만 담고, 본문 해시는 본문 전체를 담는다.
- 본문 해시는 필드가 늘어도 이미 저장된 값과 맞게 만든다([ADR 05](../adr/event_management/05_event_music_conditions.md) 결정 4·5). 음악 조건처럼 나중에 더한 선택 필드는 고른 값만 해시에 들어간다.
  - NSU-121 전에 저장된 키로 음악 조건 없이 같은 본문을 다시 보내면 `201`이다.
  - NSU-121 전에는 `mood` 등이 모르는 필드로 무시됐다. 그때의 키로 음악 조건을 담아 다시 보내면 저장된 행사와 본문이 달라 `422 IDEMPOTENCY_KEY_REUSED`다. 배포 전에 저장된 키라면 처음과 똑같은 JSON이어도 그렇다.
  - NSU-121 전 서버는 음악 조건을 모르는 필드로 버린다. 그 서버가 음악 조건을 담은 등록·수정을 받으면 값을 저장하지 않고 `201`·`200`을 돌려줄 수 있고, 새 서버가 저장한 키에는 `422`를 돌려줄 수 있다. 화면이 아니어도 Scalar나 다른 클라이언트가 음악 조건을 보낼 수 있다. 그래서 NSU-121 서버를 배포한 뒤에는 서버를 NSU-121 전으로 되돌리지 않고, 음악 조건을 보내는 화면은 모든 서버가 NSU-121 이상일 때만 연다(ADR 05 R5).
  - 장소 종류(NSU-191)도 같다. NSU-191 전에 저장된 키로 장소 종류 없이 같은 본문을 다시 보내면 `201`, 장소 종류를 더해 보내면 `422 IDEMPOTENCY_KEY_REUSED`다. NSU-191 서버를 배포한 뒤에는 서버를 NSU-191 전으로 되돌리지 않는다([ADR 08](../adr/event_management/08_event_venue_type.md) 결정 7).
  - 장소 주소(NSU-257)도 같다. NSU-257 전에 저장된 키로 주소 없이 같은 본문을 다시 보내면 `201`, 주소를 더해 보내면 `422 IDEMPOTENCY_KEY_REUSED`다. NSU-257 서버를 배포한 뒤에는 서버를 NSU-257 전으로 되돌리지 않는다([ADR 09](../adr/event_management/09_event_venue_address.md) 결정 5).

**화면이 할 일**

- 등록 화면을 열 때 키를 하나 만든다(`crypto.randomUUID()`). 그 키의 결과가 확정될 때까지(`201`·`422`·`404`) 같은 키를 쓰고, 확정되면 키를 버린다. 다음 등록에는 새 키를 만든다. `400`·`5xx`·응답 없음은 결과가 확정되지 않았으므로 같은 키를 계속 쓴다.
- `422`·`404` 뒤에도 키를 남겨 두면, 같은 탭에서 하는 다음 등록이 계속 `422`·`404`가 된다. 보낼 때마다 새 키를 만들면 다시 보낸 요청이 새 행사를 만든다. 새로고침 뒤에도 같은 키를 쓰려면 결과가 확정될 때까지 키를 `sessionStorage`에 둔다.
- 응답을 받기 전에는 다시 보내지 않는다. [등록] 버튼을 막고, 여러 번 누른 것은 한 번으로 친다.
- 응답을 받지 못했거나(네트워크 오류, 시간 초과) `5xx`를 받으면 같은 키와 같은 본문으로 다시 보낸다.
- 자동으로 다시 보낼 때는 간격을 늘려 가며(예: 1초, 2초, 4초) 3번까지만 보내고, 그 뒤에는 사용자가 [다시 시도]를 누르게 한다. 서버가 느려졌을 때 다시 보낸 요청이 한꺼번에 몰리지 않게 하기 위해서다.
- `400`을 받으면 입력을 고쳐 같은 키로 다시 보내도 된다. 그 키는 기록되지 않았다.
- `422 IDEMPOTENCY_KEY_REUSED`는 응답을 받지 못한 요청이 이미 행사를 만들었는데, 본문을 바꿔 같은 키로 보낸 경우다. "이미 등록된 행사가 있어요"라고 안내하고 내 행사 목록(§6)으로 보낸다. 바꾼 내용은 그 행사를 수정해 반영한다.

### 5.4 수정

- `PUT`으로 전체를 교체한다. 등록과 같은 본문을 보내며, 선택정보, `artistType`, `mood`·`tempo`·`vocal`, `venueType`, `venueAddress`를 빼거나 `null`로 보내면 지운다.
- **버전 비교**: 본문에 `revision`을 넣으면 서버가 저장된 행사의 `revision`과 비교한다. 다르면 다른 화면이 먼저 저장한 것이라 `409 EVENT_CHANGED`이고 행사를 바꾸지 않는다([ADR 07](../adr/event_management/07_event_search_and_update_revision.md) 결정 10).
  - `revision`을 빼거나 `null`로 보낸 수정은 행사 찾기 공개 스위치([15 §1](./15_event_search.md#1-엔드포인트))를 따른다. 꺼진 서버에서는 비교하지 않고 나중 저장이 이긴다(이 필드를 모르는 화면이 깨지지 않게). 다만 저장된 `PRIVATE` 행사를 `PUBLIC`으로 바꾸는 수정은 `400 VALIDATION_ERROR`이고 행사를 바꾸지 않는다. 꺼진 동안 옛 화면이 되돌린 행사가 켠 뒤 목록에 나오지 않게 하기 위해서다. 켠 서버에서는 `revision` 없는 수정이 모두 `400 VALIDATION_ERROR`이고 행사를 바꾸지 않는다. 행사 찾기가 열린 뒤에는 `revision`을 보내지 않는 오래된 화면의 저장을 막기 위해서다([ADR 07](../adr/event_management/07_event_search_and_update_revision.md) 결정 13).
  - 비교는 등록자의 행을 잠근 뒤 상태 검사(`409 EVENT_ALREADY_STARTED`·`EVENT_CANCELLED`) 다음, 시작 시각 검사(`400 EVENT_START_IN_PAST`) 전에 한다. 다른 화면이 행사를 취소했으면 `409 EVENT_CANCELLED`다.
  - 성공 응답의 `revision`이 다음 수정에 쓸 값이다.
  - 응답을 받지 못한 수정은 결과를 모른다. 서버에서 아직 처리 중일 수도 있다. 같은 `revision`으로 다시 보내면, 먼저 보낸 수정이 저장돼 `revision`이 커졌으면 `409 EVENT_CHANGED`다. 내용을 바꾼 수정은 `revision`을 키운다. 서버는 다시 보낸 요청과 다른 화면의 저장을 구분하지 않는다.
  - 취소·삭제는 `revision`을 받지 않는다. 한 방향 변경이라 덮어쓸 내용이 없다.
  - 추천에 쓴 값이 바뀐 것은 따로 지문(§8.3)이 알려 준다.
- 등록자의 수정·취소·삭제는 행을 잠근 뒤(`SELECT … FOR UPDATE`) 상태를 검사하고 바꾼다. 수정과 취소가 동시에 들어오면 먼저 잠근 요청이 끝난 뒤 다른 요청이 바뀐 상태를 본다. 취소가 먼저 끝나면 수정은 `409 EVENT_CANCELLED`이고, 수정이 취소된 행사를 덮어쓰거나 `OPEN`으로 되돌리지 못한다. 이 행 잠금은 동시에 처리되는 요청만 차례로 세우며, 오래된 화면이 보낸 본문은 막지 못한다(아래 공개 범위 항목).
- 등록자가 아닌 사람의 수정·취소·삭제는 행을 잠그지 않는다. 잠금 조회에 등록자 조건을 넣어, 등록자가 아니면 행을 잠그지도 등록자의 잠금을 기다리지도 않고 `403`·`404`로 끝난다([ADR 06](../adr/event_management/06_private_event_access_policy.md) 결정 7).
- 나중에 필드를 더하면, 그 필드를 모르는 이전 화면이 저장할 때 새 필드가 지워질 수 있다. 예를 들어 음악 조건(NSU-121)을 모르는 화면이 저장하면 고른 분위기·템포·보컬이 지워진다. 화면과 서버를 함께 배포한다. 장소 종류(`venueType`, NSU-191)와 장소 주소(`venueAddress`, NSU-257)도 같다. 등록 화면과 수정 화면에 함께 더하고, 수정 화면은 받은 값을 그대로 보낸다. 버전 비교는 다른 화면이 먼저 저장한 경우만 막는다. 새 필드를 모르는 화면이 최신 `revision`으로 저장하면 새 필드가 지워진다.
- 공개 범위도 같다. 한 화면에서 PRIVATE으로 바꾼 뒤 이를 모르는 다른 화면에서 저장하면 PUBLIC으로 돌아가, 숨기려던 행사가 다른 사용자에게 보일 수 있다. 행사 찾기([15](./15_event_search.md))가 생기면 이 행사는 주소를 모르는 사용자의 목록에도 나온다. 그래서 서버가 두 겹으로 막는다. 수정 화면이 `revision`을 보내면 이 저장은 `409 EVENT_CHANGED`다. `revision`이 없으면 PRIVATE → PUBLIC 수정은 공개 스위치와 관계없이 `400`이다(위 항목). 두 경우 모두 행사는 PRIVATE으로 남는다. 행사 찾기 화면 연결과 함께 수정 화면이 `revision`을 보내게 한다(§12.4). 남는 경우는 행사 조건(장르·지역·예산 등)이 오래된 화면의 값으로 돌아가 PRIVATE 행사를 볼 수 있는 아티스트가 넓어지는 것이다. 스위치가 꺼진 동안은 이것을 막지 않고, 켠 뒤에는 `revision` 없는 저장이 모두 `400`이라 막힌다([ADR 07](../adr/event_management/07_event_search_and_update_revision.md) 결정 11·13).

**화면이 할 일**

- 상세나 내 행사 목록에서 받은 `revision`을 수정 본문에 그대로 넣는다.
- 성공하면 응답의 행사(`revision` 포함)로 화면을 바꾼다. 이어서 고칠 때 새 값을 쓴다.
- `409 EVENT_CHANGED`면 "다른 곳에서 행사가 바뀌었습니다. 행사를 다시 불러와 주세요."를 보여 주고 행사를 다시 불러온다. 입력한 내용을 자동으로 다시 보내지 않는다. 사용자가 새 값을 보고 다시 고친다.
- 응답을 받지 못한 수정(시간 초과, 연결 끊김)은 "저장됐는지 확인하지 못했습니다"로 보여 주고 자동으로 다시 보내지 않는다. 다시 불러온 행사는 불러온 때의 상태다. 먼저 보낸 수정이 그 뒤에 저장될 수 있다. 그래도 다시 불러온 `revision`으로 보낸 다음 수정은 늦게 저장된 수정을 덮어쓰지 않고 `409 EVENT_CHANGED`가 된다.

### 5.5 취소

- `PUT /api/v1/events/{eventId}/cancellation`, 본문 없음. 응답은 `200`과 행사(`status = CANCELLED`)다.
- 이미 취소된 행사에 다시 보내도 `200`이다. 응답이 끊겨 다시 보낸 요청이 실패처럼 보이지 않게 하기 위해서다.
- **행사 취소는 공연 결과의 취소와 다르다.** 행사 취소는 EVENT_PARTNER가 행사를 열지 않기로 하는 것이다. 공연 결과의 취소는 매칭 성사 뒤 공연이 이행되지 않았을 때 판정으로 정하는 결과다(신뢰 설계 05 §4). 지금은 매칭 성사 전의 행사 취소만 있다.

### 5.6 삭제

**삭제는 소프트 삭제다**([ADR 02](../adr/event_management/02_event_soft_delete.md)).

- `DELETE`는 `204`이고, 행에 삭제 시각을 남긴다.
- 삭제한 뒤에는 조회·수정·취소·추천을 누가 하든 `404 EVENT_NOT_FOUND`다. 등록자도 같고, 다시 `DELETE`해도 `404`다.
- 응답을 받지 못해 다시 보낸 `DELETE`가 `404 EVENT_NOT_FOUND`를 받으면, 앞서 보낸 요청이 이미 지운 것이다. 화면은 삭제 성공으로 처리한다. 서버 동작은 그대로다.
- 그 행사를 만든 멱등 키로 다시 보낸 등록도 `404`다(§5.3.1).
- 시작 전후, `OPEN`·`CANCELLED`와 관계없이 지울 수 있다.
- 추천 결과는 지우지 않는다. 02 §5.2의 생성 횟수(같은 행사 1분 간격, 사용자당 하루 5회)는 저장된 추천 결과로 세므로, 결과를 지우면 "등록 → 추천 5회 → 삭제"를 반복해 제한을 피할 수 있기 때문이다.
- 등록자에게 보이는 섭외 건(지원·섭외 요청, [22](./22_offers.md))이 상태와 관계없이 하나라도 있는 행사는 지울 수 없다. `409 EVENT_HAS_OFFERS`이고 행사를 바꾸지 않는다. 시작 전 `OPEN` 행사는 취소할 수 있다. 상대 계정이 정지돼 등록자에게 보이지 않는 섭외 건은 세지 않는다([ADR offers/00](../adr/offers/00_offers_and_applications.md) 결정 17). 이 확인이 상대 계정의 잠금을 3초 안에 잡지 못하면 `503 OFFER_BUSY`이고 행사를 바꾸지 않는다. 잠시 뒤 다시 보낸다.
- 정하지 않은 것: 삭제한 행사의 보관 기간과 완전 삭제. EVENT_PARTNER가 탈퇴할 때의 행사 처리는 [ADR authentication/02](../adr/authentication/02_account_withdrawal.md) D8이다.

### 5.7 요청 한도

등록·수정·취소·삭제는 계정마다 요청 한도를 받는다([00 §8](./00_conventions.md#8-에러-형식), [ADR user_request_limit/00](../adr/user_request_limit/00_per_account_request_limits.md), NSU-100). 넘으면 `429 TOO_MANY_REQUESTS`이고 `Retry-After`를 붙인다.

| 한도 | 요청 | 연달아 | 그 뒤 | 어떤 1시간에도 |
|---|---|---|---|---|
| 행사 등록(`EVENT_REGISTRATION`) | 등록 | 5건 | 3분마다 1건 | 25건 이하 |
| 행사 변경(`EVENT_CHANGE`) | 수정·취소·삭제가 함께 쓴다 | 10건 | 1분마다 1건 | 70건 이하 |

- 숫자는 설정값이고 측정한 최적값이 아니다.
- "어떤 1시간에도" 상한은 이 서버가 Redis로 세는 동안이다. 서버 메모리로 세는 동안(Redis 장애, 서버가 뜬 직후 첫 탐침 전, 한도 확인 한 번이 1초를 넘긴 뒤 10초, 동시 호출 상한에 걸린 요청)은 보장되지 않는다([가입 계약 §1.6](./signup-terms-and-send-limits.md), [ADR user_request_limit/00](../adr/user_request_limit/00_per_account_request_limits.md) 6번).
- `Retry-After`는 1건을 다시 보낼 수 있을 때까지 남은 초다(올림, 최소 1). 예: 연달아 5건을 등록하면 6번째는 `429`이고 `Retry-After`는 180 이하다(첫 등록부터 1초 안에 6번째를 보내면 180).
- 세는 것: 역할·JSON 문법·타입 검사를 통과한 요청은 결과와 관계없이 1회다. 형식이 틀린 `eventId`(`400 INVALID_EVENT_ID`), 본문 검증 `400`, 없는 행사(`404`), 남의 행사(`403`), `409`도 센다.
- 세지 않는 것: `401`, 시연 서버의 `403`, ARTIST의 등록(`403`, 역할), JSON 문법·타입 오류(`ProblemDetail` `400`), `429`로 거절된 요청.
- 같은 멱등 키로 다시 보낸 등록도 1회다. 화면이 자동 재시도 3번(§5.3.1)을 다 쓰면 등록 한 번에 최대 4회다. 연달아 5건 안이라 평소 등록은 걸리지 않는다.
- 같은 키로 50건을 한꺼번에 보내면(한도가 비어 있을 때) 5건만 같은 키 확인까지 가고, 45건은 같은 키 확인에 닿지 않고 `429`다(시연 서버 쓰기 검사의 계정 조회는 그 앞이다).
- Redis를 쓸 수 없으면 서버 메모리로 센다. 이 한도 때문에 `503`이 나지는 않는다([signup §1.6](./signup-terms-and-send-limits.md#16-redis를-쓸-수-없을-때)).

**화면이 할 일**

- `429`는 행사를 만들지 않은 응답이다. 결과가 확정되지 않았으므로 같은 키와 같은 본문을 그대로 둔다.
- 자동으로 다시 보내지 않는다. 남은 자동 재시도(§5.3.1)도 멈춘다.
- `Retry-After`로 남은 시간을 보여 주고, 사용자가 [다시 시도]를 누르면 같은 키와 같은 본문으로 보낸다.
- 수정·취소·삭제의 `429`도 자동으로 다시 보내지 않고 남은 시간을 보여 준다.

## 6. 내 행사 목록

```http
GET /api/v1/me/events?period=UPCOMING&page=0&size=20
Authorization: Bearer {accessToken}
```

| 파라미터 | 값 | 기본값 |
|---|---|---|
| `period` | `UPCOMING`(시작 > 지금) / `PAST`(시작 ≤ 지금) | `UPCOMING` |
| `page` | 0 이상의 정수 | `0` |
| `size` | 1~100 | `20` |

- 호출자가 등록한 행사 중 삭제하지 않은 것을 돌려준다. `OPEN`과 `CANCELLED`가 모두 들어간다.
- `UPCOMING`은 시작이 빠른 순, `PAST`는 시작이 늦은 순이다. 시작이 같으면 `id` 순이다.
- 진행 중인 행사는 `PAST`에 들어간다. 경계를 §5.2의 잠금과 같은 시작 시각으로 맞췄다.
- 응답은 00 §5의 페이지 형식이다. `items`의 원소는 행사(§3.5)다.
- ARTIST는 `403 ACCESS_DENIED`다. `period`·`page`·`size`가 규칙을 벗어나면 `400 VALIDATION_ERROR`다. 마지막 페이지를 넘긴 `page`는 `200`에 `items: []`다.

```json
{
  "items": [ { "id": "0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e6f", "name": "2026 가을 축제 1일차 밴드 공연", "...": "행사 필드(§3.5)" } ],
  "page": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1
}
```

## 7. 지역 목록

```http
GET /api/v1/regions
Authorization: Bearer {accessToken}
```

**지역은 행정안전부 법정동코드의 앞 5자리(시·군·구 코드)로 나타낸다**([ADR 01](../adr/event_management/01_region_code_standard.md)).

- 단위는 자치구·시·군, 세종특별자치시, 제주의 행정시(제주시·서귀포시)다. 일반구가 있는 시(수원시 등)는 시 하나로 본다. 약 230개다.
- 코드의 앞 2자리가 시·도다. 예: `11680`(강남구)의 시·도는 `11`(서울특별시)이다.
- 행사의 `regionCode`는 이 목록의 시·군·구 코드만 받는다. 시·도 코드(2자리)만으로는 등록할 수 없다. 목록에 없으면 `400 VALIDATION_ERROR`다.
- 아티스트 프로필의 이동 가능 지역도 이 목록을 쓴다. "서울 전체" 같은 시·도 단위 선택은 09 아티스트 프로필 API §2(NSU-119)가 받고, 판정 규칙(`REGION_REACHABLE`)은 [ADR recommendation_eligibility/00](../adr/recommendation_eligibility/00_eligibility_rules.md)이 정했다.
- EVENT_PARTNER 프로필의 주요 활동 지역도 이 목록을 쓴다. 시·군·구 코드와 함께 시·도 코드(2자리, "그 시·도 전체")도 받고, 서버가 정규화해 저장한다([05 §2](./05_event_partner_profile.md#2-요청-본문-수정)). FK가 없는 배열이라, 개편 때 코드 이전과 점검을 05 §5대로 한다.
- 목록은 법정동코드 전체자료로 만들고, 그 기준일을 목록과 함께 기록한다. 행정구역이 개편되면 목록 변경과 저장된 코드 이전을 마이그레이션 하나로 처리한다([ADR 01](../adr/event_management/01_region_code_standard.md)). 한 지역이 둘 이상으로 나뉠 때 기존 코드를 어느 코드로 옮길지는 그런 개편이 생길 때 정한다.
- 이 코드는 UPPER_SNAKE가 아닌 숫자 문자열이다. 00 §2의 enum 규칙에 대한 예외다.

```json
{
  "provinces": [
    {
      "code": "11",
      "name": "서울특별시",
      "districts": [
        { "code": "11110", "name": "종로구" },
        { "code": "11680", "name": "강남구" }
      ]
    },
    {
      "code": "50",
      "name": "제주특별자치도",
      "districts": [
        { "code": "50110", "name": "제주시" },
        { "code": "50130", "name": "서귀포시" }
      ]
    }
  ]
}
```

- 시·도와 시·군·구는 코드 순이다. 이름은 공식 이름이며, 화면은 줄여 표시할 수 있다.
- 목록은 페이지 없이 한 번에 전부 준다(시·도 16개, 시·군·구 230개). 행정구역이 개편될 때만 바뀌는 작은 목록이고, 화면이 두 단계 선택에 전부를 쓰기 때문이다. 00 §5의 페이지네이션 규칙에 대한 예외다.
- 최상위를 배열이 아닌 객체로 둔다. 나중에 기준일 같은 필드를 깨지 않고 더하기 위해서다.

| 시·도 코드 | 이름 | 시·도 코드 | 이름 |
|---|---|---|---|
| `11` | 서울특별시 | `41` | 경기도 |
| `12` | 전남광주통합특별시 | `43` | 충청북도 |
| `26` | 부산광역시 | `44` | 충청남도 |
| `27` | 대구광역시 | `47` | 경상북도 |
| `28` | 인천광역시 | `48` | 경상남도 |
| `30` | 대전광역시 | `50` | 제주특별자치도 |
| `31` | 울산광역시 | `51` | 강원특별자치도 |
| `36` | 세종특별자치시 | `52` | 전북특별자치도 |

- 위 표는 법정동코드 전체자료(2026-10-01 파일) 기준이다. 시·도 16개, 시·군·구 230개다.
- 2026년 7월 1일 광주광역시(`29`)와 전라남도(`46`)가 전남광주통합특별시(`12`)로 합쳐졌다. 지금 목록에는 `29`와 `46`이 없다.

## 8. 추천 요청과의 연동 (NSU-58)

**추천 요청은 요청 본문이 없고, 입력은 저장된 행사뿐이다**(`AI-MATCH-050`).

```http
POST /api/v1/events/{eventId}/recommendations
Authorization: Bearer {accessToken}
```

- NSU-58의 "매칭 요청"은 이 추천 요청이다. 문서에서는 "추천 요청"으로 쓴다. "매칭"은 Offer 수락(매칭 성사)과 헷갈리기 때문이다.
- 조건을 바꿔 추천받으려면 행사를 고친 뒤 다시 요청한다. 행사 설명은 추천 검색 입력에 쓰지 않는다(SSOT `EVT-042` v1.17). 음악 조건은 행사 필드 `eventType`·`genres`·`mood`·`tempo`·`vocal`이다(§3.3, 서버 협의 016). 화면은 선택지 코드를 보내고, Spring이 그 코드로 영문 검색 문구를 만든다.
- 추천 결과 응답, 다시 보기, 재생 주소, 잠금과 생성 횟수 제한은 02를 따른다.

### 8.1 추천을 만들 수 있는 조건

| 순서 | 검사 | 실패 |
|---|---|---|
| 1 | 계정별 요청 한도(02 §5.3) | `429 TOO_MANY_REQUESTS` / `503 RATE_LIMIT_UNAVAILABLE` |
| 2 | 열람과 등록자(§4) | `404 EVENT_NOT_FOUND` / `403 ACCESS_DENIED` |
| 3 | 행사 상태(§5.2) | `409 EVENT_CANCELLED` / `409 EVENT_ALREADY_STARTED` |
| 4 | 사용자 잠금(02 §5.1) | `409 RECOMMENDATION_IN_PROGRESS` / `503 RECOMMENDATION_UNAVAILABLE` |
| 5 | 생성 횟수(02 §5.2) | `429 TOO_MANY_REQUESTS` |

- 1은 `eventId` 형식 검사와 2보다 먼저다. 한도를 다 쓴 계정은 행사가 있는지와 상관없이 `429`를 받는다(02 §5).
- 3을 잠금보다 먼저 검사한다. 취소했거나 시작한 행사로 잠금을 잡거나 AI를 호출하지 않기 위해서다.

### 8.2 snapshot

생성을 시작할 때 행사를 한 번 읽어 고정한다(서버 협의 014 결정 4). Eligibility, 검색 문구, 지문을 모두 이 snapshot으로 만든다.

| 용도 | 행사 필드 |
|---|---|
| Eligibility 입력(`AI-MATCH-051`) | 시간대(`startDate`·`startTime`·`endDate`·`endTime`), `performanceMinutes`, `regionCode`, `budgetMin`·`budgetMax`, `artistType` |
| 검색 문구의 재료(서버 협의 016) | `eventType`, `genres`, `mood`, `tempo`, `vocal` (음악 조건) |

- Spring은 이 값으로 영문 검색 문구를 만들어 AI에 보낸다(02 §1.0, [ADR recommendation_search_input/00](../adr/recommendation_search_input/00_canonical_keyphrase.md)). AI 요청의 필드는 서버 협의 017(Accepted)을 따르고, 구현은 NSU-63이 한다.
- 예산을 어떻게 판정할지(범위가 겹치는지, 출연료 최소가 예산 최대 이하인지)는 NSU-48에서 정한다.
- 검색 문구는 행사에 저장하지 않는다. 행사를 고치면 다음 추천 요청이 새 snapshot으로 검색 문구를 다시 만든다. 저장된 추천 결과의 검색 문구는 다시 계산하지 않는다(서버 협의 016이 넘긴 "수정 시 재계산 시점", ADR 05).
- 행사의 미선택 정책(서버 협의 016 후속): 장르는 1~3개 필수다. 분위기·템포·보컬은 고르지 않을 수 있고, 고르지 않은 칸은 문장에서 빠진다.

```text
화면 선택      →  행사 등록·수정 본문의 코드(mood: "ENERGETIC" …)
              →  Spring이 코드를 검증해 events에 저장(목록 밖 값은 400)
추천 생성 시작  →  행사를 한 번 읽어 snapshot 고정: Eligibility 입력, 음악 조건, 지문
              →  Spring이 음악 조건으로 영문 검색 문구를 만든다(매핑 버전 함께)
              →  AI 요청(서버 협의 017). 검색 문구·매핑 버전·음악 조건은 결과와 함께 저장(NSU-63)
```

### 8.3 `isEventChanged` 지문

02 §4.3의 "Event 스키마가 정해지면 같은 분류로 대응시킨다"를 아래 표로 정한다.

| 바뀌면 `true` | 바뀌어도 `false` |
|---|---|
| `startDate`, `startTime`, `endDate`, `endTime`, `performanceMinutes`, `regionCode`, `budgetMin`, `budgetMax`, `artistType`, `eventType`, `genres`, `mood`, `tempo`, `vocal` | `name`, `venue`, `venueType`, `venueAddress`, `expectedAudience`, `visibility`, `details`, `description` |

- `genres`는 순서와 관계없이 같은 집합이면 같은 값이다.
- 값을 바꿨다가 원래대로 되돌리면 `false`다(02 §4.3).
- `mood`·`tempo`·`vocal`을 고르지 않음에서 값으로 바꾸거나, 값을 지우거나, 다른 값으로 바꾸면 `true`다.
- 지문에는 검색 문구가 아니라 고른 코드가 들어간다. 매핑 버전(문구)만 바뀌면 `false`다.
- 음악 조건을 하나도 고르지 않은 행사의 지문은 NSU-121 전과 같다. 지문에 선택 필드를 더할 때는 그 필드를 고르지 않은 행사의 지문이 바뀌지 않게 더한다([ADR 05](../adr/event_management/05_event_music_conditions.md) 결정 5).

### 8.4 생성하는 동안 행사가 바뀔 때

AI 서버의 응답을 기다리는 동안 등록자가 행사를 고치거나 취소·삭제할 수 있고, 시작 시각이 지날 수도 있다. **결과는 저장하고, 응답만 저장 시점의 행사 상태에 맞춘다.** 예외는 저장 직전의 생성 횟수 재확인(02 §5.2)에서 한도를 넘은 경우 하나다.

| 생성하는 동안 생긴 일 | 결과 저장 | 생성 응답 |
|---|---|---|
| 행사 필드 수정 | 저장한다 | `201`. 지문 대상 필드(§8.3)가 바뀌었으면 `isEventChanged = true`, `name`·`details`처럼 대상이 아닌 필드만 바뀌었으면 `false`(02 §4.3) |
| 행사 취소 | 저장한다 | `201`. 취소한 행사의 결과도 다시 볼 수 있다(§5.2) |
| 시작 시각이 지남 | 저장한다 | `201` |
| 행사 삭제 | 저장한다 | `404 EVENT_NOT_FOUND`. 삭제한 행사는 모두 `404`다(§5.6) |
| 저장 직전 횟수 재확인에서 한도 초과(잠금이 저장 전에 만료된 경우, 02 §5.2) | 저장하지 않는다 | `429 TOO_MANY_REQUESTS`. 행사가 취소·삭제됐어도 이 응답이 먼저다 |

- 횟수 재확인이 행사 상태보다 먼저다. 한도를 넘었으면 이미 한도에 닿은 것이므로, 저장하지 않아도 제한을 피하는 길이 생기지 않는다.
- 그 밖에는 저장하기 직전에 행사 상태를 다시 검사해 결과를 버리지 않는다. 이미 AI를 호출했으므로 결과를 저장해야 생성 횟수(02 §5.2)에 들어간다. 버리면 "등록 → 추천 요청 → 생성 중 삭제"를 반복해 하루 5회 제한을 피할 수 있다.
- 행사 상태(`status`)는 지문에 넣지 않는다. 지문은 추천의 입력이 바뀌었는지 알리는 장치이고, 상태는 행사 응답의 `status`로 보인다.
- 취소·삭제한 행사의 추천 결과도 저장된다. 삭제한 행사의 결과는 다시 볼 수 없다.

## 9. 응답 상태와 오류

오류 본문은 ADR-007의 `{code, message}`다. `VALIDATION_ERROR`는 어느 필드가 틀렸는지 알려 주지 않는다(ADR-007 §4.2).

| 상황 | HTTP | `code` |
|---|---|---|
| 토큰 없음·만료·서명 오류 | 401 | `AUTHENTICATION_REQUIRED` |
| `eventId`가 UUID 형식이 아님 | 400 | `INVALID_EVENT_ID` |
| 본문·파라미터 검증 실패. 형식·필수·길이·범위, 목록에 없는 코드(`mood`·`tempo`·`vocal`·`venueType`의 빈 문자열·소문자 포함), 종료 ≤ 시작, 24시간 초과, 공연시간 초과, 예산 최소 > 최대, 장르 0개·4개 이상·중복, 정수 필드의 소수, 음수 `revision`, 공개 스위치를 켠 서버에서 수정 본문의 `revision`이 없거나 `null`(§5.4). 등록의 `Idempotency-Key`가 없거나 형식이 틀림(따옴표로 감싼 값 포함) | 400 | `VALIDATION_ERROR` |
| JSON 문법 오류, 필드 타입으로 바꿀 수 없는 값(정수 필드에 `"abc"` 등, `revision`의 문자열)이라 역직렬화가 실패함 | 400 | 없음. Spring 표준 `ProblemDetail`(ADR-007 §4.4) |
| 등록·수정한 값의 시작이 지금과 같거나 지금보다 앞섬(시작 ≤ 지금) | 400 | `EVENT_START_IN_PAST` |
| ARTIST의 등록·내 행사 목록. 등록자가 아닌 사람의 PUBLIC 행사 수정·취소·삭제·추천 생성 | 403 | `ACCESS_DENIED` |
| 행사가 없음, 삭제됨. 상세 조회에서 §4의 조건에 맞지 않는 사용자의 PRIVATE. 등록자가 아닌 사람의 PRIVATE 수정·취소·삭제·추천 생성(§4 조건에 맞아도, [ADR 06](../adr/event_management/06_private_event_access_policy.md) 결정 15). 같은 멱등 키로 다시 보낸 등록인데 그 키로 만든 행사를 삭제함 | 404 | `EVENT_NOT_FOUND` |
| 시작한 행사의 수정·취소·추천 생성 | 409 | `EVENT_ALREADY_STARTED` |
| 취소한 행사의 수정·추천 생성 | 409 | `EVENT_CANCELLED` |
| 등록자에게 보이는 섭외 건(지원·섭외 요청)이 있는 행사의 삭제(§5.6, [22](./22_offers.md)) | 409 | `EVENT_HAS_OFFERS` |
| 삭제가 섭외 건 상대 계정의 잠금을 3초 안에 잡지 못했거나 교착으로 끊김(§5.6). 행사를 바꾸지 않는다. `Retry-After` 없음 | 503 | `OFFER_BUSY` |
| 수정 본문의 `revision`이 저장된 행사의 `revision`과 다름(§5.4) | 409 | `EVENT_CHANGED` |
| 공개 스위치가 꺼진 서버에서 `revision` 없는 수정이 저장된 `PRIVATE` 행사를 `PUBLIC`으로 바꿈(§5.4). 행을 잠근 뒤 검사한다 | 400 | `VALIDATION_ERROR` |
| 같은 `Idempotency-Key`로 먼저 저장한 등록과 다른 본문을 보냄(§5.3.1) | 422 | `IDEMPOTENCY_KEY_REUSED` |
| 계정의 요청 한도를 넘음(§5.7). `Retry-After`를 붙인다 | 429 | `TOO_MANY_REQUESTS` |
| 서버 오류 | 500 | `INTERNAL_SERVER_ERROR` |
| 등록의 SQL 문장이 잠금 대기·실행 시간 상한을 넘음. 같은 키의 처리 중인 요청을 기다린 경우를 포함한다(§5.3.1). `Retry-After` 없음 | 503 | `EVENT_REGISTRATION_UNAVAILABLE` |
| DB 연결을 연결 대기 상한(약 1초) 안에 빌리지 못함. 어느 요청·단계든 같다. `Retry-After: 1`([00 §8](./00_conventions.md#8-에러-형식)). 위 줄의 `503`과 달리 SQL 문장을 실행하기 전이다 | 503 | `SERVER_BUSY` |

검사 순서는 다음과 같다.

| 요청 | 순서 |
|---|---|
| 등록 | `401` → `400`(JSON 문법·타입, `ProblemDetail`) → `403`(역할) → `429` → `400 VALIDATION_ERROR`(키·본문) → 같은 키 확인(처리 중이면 기다리고, 상한을 넘으면 `503`). 저장된 행사가 있으면 `404`(삭제됨)·`422`(다른 본문)·`201`(같은 본문) → 새로 만드는 요청만 `400 EVENT_START_IN_PAST` → `201` |
| 상세 | `401` → `400 INVALID_EVENT_ID` → `404` → `200` |
| 수정 | `401` → `400`(JSON 문법·타입, `ProblemDetail`) → `429` → `400`(경로·본문 형식) → `404` → `403` → `409 EVENT_ALREADY_STARTED`·`EVENT_CANCELLED` → `409 EVENT_CHANGED`(`revision`을 보냄) 또는 `400 VALIDATION_ERROR`(꺼진 서버, `revision` 없이 PRIVATE → PUBLIC) → `400 EVENT_START_IN_PAST` → `200` |
| 취소 | `401` → `429` → `400 INVALID_EVENT_ID` → `404` → `403` → `200`(이미 취소됨, 시작 여부와 관계없음) → `409 EVENT_ALREADY_STARTED` → `200` |
| 삭제 | `401` → `429` → `400 INVALID_EVENT_ID` → `404` → `403` → `409 EVENT_HAS_OFFERS`·`503 OFFER_BUSY` → `204` |
| 추천 생성(§8.1) | `401` → `429`·`503 RATE_LIMIT_UNAVAILABLE`(계정별 요청 한도) → `400 INVALID_EVENT_ID` → `404` → `403` → `409` → 생성 잠금(`409 RECOMMENDATION_IN_PROGRESS`·`503 RECOMMENDATION_UNAVAILABLE`, 02 §5.1) → `429`(생성 횟수, 02 §5.2) → `201`. 그 뒤의 실패(매핑, AI, 저장)는 02 §5 |
| 내 행사 목록 | `401` → `403`(역할) → `400 VALIDATION_ERROR` → `200` |
| 행사 찾기·지역별 행사 수 | [15](./15_event_search.md) §7 |

- 수정에서 본문 형식 검사(`400`)는 행사를 조회하기 전에 한다. `400`은 행사가 있는지 드러내지 않는다. `revision`의 형식(음수, 소수)과, 공개 스위치를 켠 서버에서 `revision`이 있는지도 이때 검사한다. 값 비교(`409 EVENT_CHANGED`)는 등록자의 행을 잠근 뒤라, 등록자가 아닌 사람은 `403`·`404`를 받고 `revision`이 맞는지 알 수 없다.
- `429`보다 앞의 거절은 요청 한도를 쓰지 않고, 뒤의 거절은 1회를 쓴다(§5.7). JSON 문법·타입 오류는 본문을 메서드 인자로 바꾸는 단계에서 나므로 역할 검사(`@PreAuthorize`)와 요청 한도보다 먼저다. 지금 동작이며 이번에 처음 적는다.
- 시연 서버(`DEMO`)에서는 등록·수정·취소·삭제 모두 `401` 바로 다음에 `403 DEMO_WRITE_NOT_ALLOWED`(허용 목록 밖 계정)를 먼저 검사한다([00 §8](./00_conventions.md#8-에러-형식)). §8.1 추천 생성도 같다.
- 등록에서 같은 키의 확인은 처리 중인 요청을 기다리는 것까지 포함해 `EVENT_START_IN_PAST`보다 먼저 한다. 먼저 보낸 요청이 행사를 저장한 뒤(커밋 전 포함) 시작 시각이 지나도, 다시 보낸 요청이 `400`을 받아 실패로 보이지 않게 하기 위해서다(§5.3.1).
- `503 SERVER_BUSY`(DB 연결 대기, [00 §8](./00_conventions.md#8-에러-형식))는 위 순서와 상관없이 DB를 쓰는 단계 어디서든 날 수 있고, 그 뒤의 검사는 하지 않는다. 상세 조회는 행사를 읽기 전에 연결을 빌리므로, 있는 PRIVATE 행사와 없는 행사의 응답이 같다. 등록은 같은 `Idempotency-Key`로 다시 보내면 된다. 앞 요청이 저장까지 마쳤으면 같은 행사로 `201`이다(§5.3.1).

```json
{
  "code": "EVENT_ALREADY_STARTED",
  "message": "이미 시작한 행사는 바꿀 수 없습니다."
}
```

## 10. 예시

### 10.1 등록

```http
POST /api/v1/events
Authorization: Bearer {accessToken}
Idempotency-Key: 8e03978e-40d5-43e8-bc93-6894a57f9324
Content-Type: application/json
```

```json
{
  "name": "2026 가을 축제 1일차 밴드 공연",
  "eventType": "UNIVERSITY_FESTIVAL",
  "startDate": "2026-11-06",
  "startTime": "18:00",
  "endDate": "2026-11-06",
  "endTime": "19:00",
  "performanceMinutes": 40,
  "venue": "대운동장 특설 무대",
  "venueType": "OUTDOOR",
  "venueAddress": "서울 강남구 테헤란로 152",
  "regionCode": "11680",
  "artistType": "BAND",
  "genres": ["ROCK", "POP"],
  "mood": "ENERGETIC",
  "tempo": "FAST",
  "vocal": "WITH_VOCALS",
  "budgetMin": 300000,
  "budgetMax": 500000,
  "expectedAudience": 800,
  "description": "축제 첫날 저녁 무대를 여는 밴드 공연이에요. 관객이 함께 뛰며 즐길 수 있는 신나는 곡을 원해요.",
  "visibility": "PUBLIC",
  "details": {
    "rehearsal": "공연 2시간 전 30분",
    "stageSize": "8m × 6m",
    "isPaProvided": true,
    "microphones": "무선 2개, 유선 4개",
    "instruments": "드럼 세트, 베이스 앰프",
    "isWaitingRoomProvided": true,
    "isMealProvided": true,
    "isTransportationFeeProvided": false,
    "isAccommodationProvided": null,
    "otherConditions": null
  }
}
```

```http
HTTP/1.1 201 Created
Location: /api/v1/events/0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e6f
```

```json
{
  "id": "0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e6f",
  "eventPartnerId": "0192e1b0-55aa-7c3d-9e10-2b3c4d5e6f70",
  "status": "OPEN",
  "name": "2026 가을 축제 1일차 밴드 공연",
  "eventType": "UNIVERSITY_FESTIVAL",
  "startDate": "2026-11-06",
  "startTime": "18:00",
  "endDate": "2026-11-06",
  "endTime": "19:00",
  "performanceMinutes": 40,
  "venue": "대운동장 특설 무대",
  "venueType": "OUTDOOR",
  "venueAddress": "서울 강남구 테헤란로 152",
  "regionCode": "11680",
  "artistType": "BAND",
  "genres": ["POP", "ROCK"],
  "mood": "ENERGETIC",
  "tempo": "FAST",
  "vocal": "WITH_VOCALS",
  "budgetMin": 300000,
  "budgetMax": 500000,
  "expectedAudience": 800,
  "description": "축제 첫날 저녁 무대를 여는 밴드 공연이에요. 관객이 함께 뛰며 즐길 수 있는 신나는 곡을 원해요.",
  "visibility": "PUBLIC",
  "details": {
    "rehearsal": "공연 2시간 전 30분",
    "stageSize": "8m × 6m",
    "isPaProvided": true,
    "microphones": "무선 2개, 유선 4개",
    "instruments": "드럼 세트, 베이스 앰프",
    "isWaitingRoomProvided": true,
    "isMealProvided": true,
    "isTransportationFeeProvided": false,
    "isAccommodationProvided": null,
    "otherConditions": null
  },
  "createdAt": "2026-10-18T14:03:12+09:00",
  "updatedAt": "2026-10-18T14:03:12+09:00",
  "revision": 0
}
```

### 10.2 취소

```http
PUT /api/v1/events/0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e6f/cancellation
Authorization: Bearer {accessToken}
```

`200 OK`, 본문은 `status = CANCELLED`인 행사다. 같은 요청을 다시 보내도 `200`이고 행사는 바뀌지 않는다.

### 10.3 같은 키로 다시 보낸 등록

§10.1의 응답을 받지 못해 같은 `Idempotency-Key`와 같은 본문으로 다시 보내면, 행사를 새로 만들지 않고 `201`과 같은 `Location`, 같은 `id`의 행사를 돌려준다. 같은 키로 `name`만 바꿔 보내면 다음과 같다.

```http
HTTP/1.1 422 Unprocessable Content
```

```json
{
  "code": "IDEMPOTENCY_KEY_REUSED",
  "message": "같은 멱등 키로 다른 내용의 등록을 보냈습니다."
}
```

### 10.4 음악 조건을 고르지 않은 등록

§10.1의 본문에서 `mood`·`tempo`·`vocal`을 빼고 보내면 `201`이고, 응답에는 세 필드가 `null`로 있다. 응답의 다른 필드는 §10.1과 같아 줄였다.

```json
{
  "genres": ["POP", "ROCK"],
  "mood": null,
  "tempo": null,
  "vocal": null
}
```

소문자로 보내면(`"mood": "energetic"`) 다음과 같다.

```http
HTTP/1.1 400 Bad Request
```

```json
{
  "code": "VALIDATION_ERROR",
  "message": "요청 값이 올바르지 않습니다."
}
```

## 11. 테스트 기준

| 대상 | 경우 |
|---|---|
| 시간대 | 정확히 24시간은 통과, 24시간 1분은 `400`. 종료 = 시작은 `400`. 자정을 넘기는 22:00~다음 날 02:00은 통과 |
| 공연시간 | 시간대 길이와 같으면 통과, 1분 더 길면 `400`. 0은 `400` |
| 시작 시각 | 시작 = 지금이면 `EVENT_START_IN_PAST`. 1분 뒤면 통과(시계를 고정해 테스트) |
| 형식 | `"22:00:00"`, `"2026/11/07"`, `"24:00"`은 `VALIDATION_ERROR`이며 `ProblemDetail`이 아니다. 모르는 `eventType`도 같다. 정수 필드의 `40.9`는 `VALIDATION_ERROR`, 숫자 자리의 `"abc"`는 `ProblemDetail` 400이다 |
| 예산 | 0~0 통과, 최소 > 최대 `400`, 1,000,000,001 `400` |
| 장르 | 0개·4개·중복은 `400`. `["ROCK","POP"]` 요청은 `["POP","ROCK"]`으로 응답 |
| 지역 | 목록에 없는 코드, 시·도 코드 2자리, 일반구 코드(`41111`)는 `400` |
| 수정 | `details`를 빼면 선택정보가 모두 `null`. 본문의 `status`는 무시 |
| 버전 | 새 행사의 `revision`은 0이다. 내용을 바꾼 수정과 취소 뒤에는 커진다. 이미 취소한 행사를 다시 취소하면 그대로다. 수정 본문의 `revision`이 저장된 값과 같으면 `200`, 다르면 `409 EVENT_CHANGED`이고 행사는 바뀌지 않는다. 빼거나 `null`이면 공개 스위치가 꺼진 서버에서는 비교하지 않고 `200`이다. 켠 서버에서는 `400 VALIDATION_ERROR`이고 행사가 바뀌지 않는다. 꺼진 서버에서도 `revision` 없이 PRIVATE 행사를 PUBLIC으로 바꾸면 `400 VALIDATION_ERROR`이고 행사는 PRIVATE 그대로다. `revision`을 보내면 같은 전환이 `200`이고, PUBLIC → PRIVATE은 `revision` 없이도 `200`이다. 등록은 스위치와 관계없이 `revision` 없이 `201`이다. `-1`, `1.5`는 `VALIDATION_ERROR`, `""`·`"3"`은 `ProblemDetail` 400이고 등록 본문도 같다. 오래된 본문에 `"revision": ""`을 넣은 수정은 저장된 행사를 바꾸지 않는다. 등록 본문의 `"revision": 3`은 쓰지 않아 새 행사는 0이다. 내용을 바꾼 수정이 성공한 뒤 같은 본문·같은 `revision`을 다시 보내면 `409 EVENT_CHANGED`다. 취소된 행사를 옛 `revision`으로 고치면 `EVENT_CANCELLED`, 시작한 행사는 `EVENT_ALREADY_STARTED`다. 같은 `revision`의 수정 두 개를 동시에 보내면 하나는 `200`, 다른 하나는 `409 EVENT_CHANGED`다. 등록자가 아닌 사람이 보낸 수정은 `revision`과 관계없이 `403`·`404`다. 마이그레이션 전 행사는 0이다. 상세·내 행사 목록·행사 찾기의 `revision`이 같다 |
| 잠금 | 시작한 `OPEN` 행사의 수정·취소·추천은 `409 EVENT_ALREADY_STARTED`. 취소된 행사의 수정·추천은 `EVENT_CANCELLED`, 취소는 `200`. 시작 전에 취소한 행사를 시작 뒤에 다시 취소해도 `200`. 시작한 행사의 시작을 미래로 바꾸는 수정도 `409` |
| 삭제 | 삭제 뒤 등록자의 조회·수정·취소·추천·삭제가 모두 `404`. 삭제해도 추천 결과는 남고 하루 5회 계산에 들어간다 |
| 열람 | 다른 사용자의 PUBLIC 조회 `200`. §4 조건에 맞지 않는 사용자의 PRIVATE 조회 `404`, 조건에 맞는 ARTIST의 PRIVATE 조회 `200`. 다른 사용자의 PUBLIC 수정 `403`. PRIVATE 수정·취소·삭제·추천 생성은 조건에 맞는 ARTIST도 `404` |
| 역할 | ARTIST의 등록·내 행사 목록은 `403`. ARTIST가 멱등 키 없이 등록해도 `403`(역할을 키보다 먼저 검사) |
| 목록 | 시작 = 지금인 행사는 `PAST`. `UPCOMING` 오름차순, `PAST` 내림차순. `size = 101`은 `400`, 끝을 넘은 `page`는 `items: []` |
| 지문 | `name`·`details`·`description` 수정은 `isEventChanged = false`, `endDate`·`regionCode` 수정은 `true`. `genres` 순서만 바꾸면 `false`. `mood`만 바꾸면 `true`, 고르지 않음 → 값도 `true`. 음악 조건을 고르지 않은 행사의 지문은 NSU-121 전 값과 같다. `venueType`만 바꾸면 `false`다. `venueAddress`만 바꿔도 `false`다 |
| 음악 조건 | 세 값을 보내면 같은 값으로 저장·응답한다(상세·내 행사 목록 포함). 빼거나 `null`이면 응답에 `null`. `""`, `"energetic"`, `" CALM"`, `"NOISE"`는 `VALIDATION_ERROR`이며 `ProblemDetail`이 아니다. `["CALM"]`은 `ProblemDetail` 400. `PUT`에서 빼면 지워진다. 생성된 OpenAPI 스키마에서 `mood`·`tempo`·`vocal`·`artistType`은 요청·응답 모두 enum 값과 `null`을 허용한다 |
| 장소 종류 | 6개 값마다 같은 값으로 저장·응답한다(상세·내 행사 목록·행사 찾기 포함). 빼거나 `null`이면 응답에 `null`. `""`, `"outdoor"`, `" OUTDOOR"`, `"HALL"`은 `VALIDATION_ERROR`이며 `ProblemDetail`이 아니다. `["OUTDOOR"]`는 `ProblemDetail` 400. `PUT`에서 빼면 지워진다. 추천 snapshot·검색 문구에 들어가지 않는다. 생성된 OpenAPI 스키마에서 요청·응답 모두 enum 값과 `null`을 허용한다. 마이그레이션 전 행사는 `null`이다 |
| 장소 주소 | 보낸 주소가 앞뒤 공백을 지운 값으로 저장·응답된다(상세·내 행사 목록·행사 찾기 포함). 빼거나 `null`·`""`·공백만 보내면 응답에 `null`. 201자와 NUL 문자는 `VALIDATION_ERROR`이며 `ProblemDetail`이 아니다. `PUT`에서 빼면 지워진다. 본문에 `venueLat`·`venueLng`를 넣어도 성공하고 응답에 좌표 필드가 없다. 추천 snapshot·검색 문구에 들어가지 않는다. 생성된 OpenAPI 스키마에서 요청·응답 모두 문자열과 `null`을 허용한다. 마이그레이션 전 행사는 `null`이다 |
| 음악 조건 추천 입력 | 저장한 세 값이 snapshot의 음악 조건과 검색 문구에 들어간다(DB를 거쳐 확인) |
| DB 제약 | `mood`·`tempo`·`vocal`·`venue_type`에 목록 밖 값·빈 문자열·소문자를 SQL로 넣으면 DB가 거절한다. 장르의 중복·2차원·하한이 1이 아닌 배열도 거절한다. `Event`의 enum 열마다 `CHECK`의 허용 값이 enum 값 전체와 같다 |
| 생성 중 변경 | AI 응답을 기다리는 동안 행사를 취소하면 결과가 저장되고 `201`. 삭제하면 결과가 저장되고 `404`이며, 그 결과가 하루 5회 계산에 들어간다. `name`만 고치면 생성 응답의 `isEventChanged = false`, `endDate`를 고치면 `true`. 저장 직전 횟수 재확인에서 한도를 넘으면 행사를 지웠어도 `429`이고 저장하지 않는다 |
| 비공개 | PRIVATE으로 등록할 수 있다. 등록자는 `200`, §4 조건에 맞지 않는 사용자는 `404`. 시작 전 `OPEN` 행사에서 `revision` 없이 PRIVATE을 PUBLIC으로 바꾸는 수정은 공개 스위치와 관계없이 `400 VALIDATION_ERROR`이고 행사는 PRIVATE 그대로다. 오래된 `revision`을 보내면 `409 EVENT_CHANGED`다. 취소·시작한 행사는 이 `400`보다 `409 EVENT_CANCELLED`·`EVENT_ALREADY_STARTED`가 먼저다. 켠 서버에서 `revision`이 없으면 행사 상태를 보기 전에 `400`이다(§5.4·§9) |
| PRIVATE 열람 조건 | §4 예시 표의 경우마다 결과가 같다. 조건마다 하나만 어긋나면 `404`: 실명 본인확인 없음(같은 아티스트가 본인확인을 마친 뒤에는 `200`), EVENT_PARTNER, 정지된 ARTIST, 프로필 없음, 지역·출연료 미입력, 행사가 정한 공연 형태의 미입력·불일치, 행사 시간대를 다 덮지 못한 `AVAILABLE`, 겹치는 `HOLD`·`BOOKED`·`UNAVAILABLE`, 지역 밖, 출연료 최소 > 예산 최대, 장르가 겹치지 않음, 프로필 장르 없음. 경계는 `200`: 출연료 최소 = 예산 최대, 맞닿은 `AVAILABLE` 두 개가 시간대를 덮음, 끝이 맞닿기만 한 `BOOKED`, 프로필에 행사의 시·도 코드만 있음. 취소·시작한 행사도 조건에 맞으면 `200`. 거부한 `404`의 본문은 없는 행사의 `404`와 같다. 판정 조회만 실패해도 `404`이고 본문이 같다. 행사를 읽은 뒤 삭제와 본인확인이 차례로 커밋되면 `404`다(한 스냅숏) |
| 쓰기 잠금 | 등록자의 요청이 행을 잠근 동안 등록자가 아닌 사람의 수정·취소·삭제는 기다리지 않고 PUBLIC이면 `403`, PRIVATE이면 `404`다. 등록자의 다른 요청은 지금처럼 기다린다 |
| 멱등 키 형식 | 키가 없으면 `VALIDATION_ERROR`이며 `ProblemDetail`이 아니다. 따옴표로 감싼 값, 대문자 UUID, UUID가 아닌 값도 `VALIDATION_ERROR`다. UUIDv4와 UUIDv7은 통과 |
| 다시 보낸 등록 | 같은 키·같은 본문이면 `201`, 같은 `id`와 `Location`이며 행사는 1건이다. 앞뒤 공백·`genres` 순서·`details` 생략만 다른 본문도 같은 본문이다. `mood`·`tempo`·`vocal`을 뺀 본문과 `null`로 보낸 본문도 같은 본문이다. NSU-121 전에 저장한 키로 음악 조건 없이 다시 보내면 `201`, 음악 조건을 더해 보내면 `422`다. `venueType`도 같다(빼거나 `null`이면 같은 본문, NSU-191 전에 저장한 키로 장소 종류를 더해 보내면 `422`). `venueAddress`도 같다(빼거나 `null`·`""`·공백만이면 같은 본문, NSU-257 전에 저장한 키로 주소를 더해 보내면 `422`). 등록 본문의 `revision`은 비교하지 않는다 |
| 키 재사용 | 같은 키로 `name`만 바꿔 보내면 `422 IDEMPOTENCY_KEY_REUSED`이고 행사는 바뀌지 않는다. 다른 사용자가 같은 키로 등록하면 각자 `201`이다 |
| 다시 보낸 시점 | 등록 뒤 수정했으면 수정된 행사로 `201`, 취소했으면 `status = CANCELLED`인 행사로 `201`. 삭제했으면 본문이 달라도 `404`. 시작 시각이 지난 뒤 다시 보내도 `201`(시계를 고정해 테스트). `400`으로 실패한 요청의 키로 고친 본문을 보내면 `201` |
| 동시 등록 | 같은 키·같은 본문의 등록 두 개를 동시에 보내면 행사는 1건이고, 두 응답 모두 `201`과 같은 `id`다. 같은 키에 본문이 다른 등록 두 개를 동시에 보내면 하나는 `201`, 다른 하나는 `422`다. 어느 경우도 `500`이 아니다 |
| 커밋 전 시작 시각 | 먼저 보낸 요청이 행사를 저장하고 커밋하기 전에 시계를 시작 시각 뒤로 넘긴 뒤 같은 키로 보내면, 먼저 보낸 요청이 커밋한 뒤 `201`과 같은 `id`다(`EVENT_START_IN_PAST` 아님) |
| 대기 상한 | 먼저 보낸 요청의 트랜잭션을 상한보다 오래 붙잡아 두면, 같은 키로 보낸 요청은 상한 안에 `503 EVENT_REGISTRATION_UNAVAILABLE`로 끝나고 DB 연결을 돌려준다(연결 풀을 작게 둔 테스트에서 다른 API 요청이 성공). 그 뒤 먼저 보낸 요청이 커밋하고 같은 키로 다시 보내면 `201` |
| 불리언 이름 | 요청의 `isPaProvided` 등 새 이름이 저장되고, 응답 `details`에는 새 이름만 있다(`paProvided` 없음) |
| 요청 한도 | 새 키로 6번째 등록은 `429`이고 `Retry-After`는 남은 초(180 이하)이며 행사는 5건이다. 시각을 고정한 테스트에서만 `Retry-After: 180`을 기대한다. ARTIST의 등록 10번과 JSON 문법·타입 오류는 한도를 쓰지 않는다. 같은 키 등록 8건을 동시에 보내면 `429`가 아닌 응답 5건, 행사 1건이다. 형식이 틀린 `eventId`의 수정은 `400 INVALID_EVENT_ID`이고 1회를 쓴다. 수정·취소·삭제를 섞은 11번째는 `429`다. Redis를 멈추면 서버 메모리로 세어 같은 결과다 |

## 12. 함께 바뀌는 문서

| 문서 | 바뀌는 내용 | 상태 |
|---|---|---|
| SSOT v1.16 (minor) | `EVT-042`의 Event Date를 시작·종료 날짜로 나누고, 지역 단위(시·군·구)와 희망 Genre 1~3개를 적는다. `AI-MATCH-051`의 "행사 날짜 공연 가능 여부"를 "행사 시간대 공연 가능 여부"로 바꾼다 | 승인(2026-10-18 Human Confirm) |
| [02 추천 응답](./02_recommendation_trust_and_new_artist.md) | §0의 미정 항목 2개(요청 본문, 취소·삭제된 행사)를 이 문서 §5.2·§8로 넘기고, §0.1·§1·§4.3·§5·§5.2에 행사 상태, 필드 이름, 검사 순서, 생성 중 변경(§8.4)을 반영한다 | 이 변경에 포함 |
| [00 공통 규칙](./00_conventions.md) | `/me` 경로, 상태 전이용 1:1 하위 자원, 지역 코드 예외, 날짜·시:분 형식, 페이지네이션 | 이 변경에 포함 |
| 용어집 (Linear) | 행사, 행사 시간대·공연시간, 행사 취소·행사 삭제, 추천 요청(피할 표현: 매칭 요청) | 설계 리뷰 뒤 반영 |
| 프런트 | `date`를 시작·종료 날짜로 나누고 예산을 원 단위로 바꾼다. 한국어 값을 코드로, 지역을 두 단계 선택으로 바꾸고 선택정보 칸을 더한다. PRIVATE 안내 문구를 그때의 동작("등록한 사람만 볼 수 있어요")으로 바꿨다(NSU-125). NSU-127이 §4의 새 동작으로 다시 바꾼다(§12.3). localStorage 대신 API를 쓴다. 행사 등록·수정 화면에 음악 조건 선택(분위기·템포·보컬, 각 하나 또는 고르지 않음, §3.3)을 더하고 코드로 보낸다. "무관"·"상관없음"은 필드를 빼서 보낸다. 매칭 화면 체험판의 리듬 입력은 v1에 없다(NSU-125) | 프런트 담당과 협의 |
| SSOT `EVT-042` | "행사에서 필수인지는 NSU-121이 정한다"를 "행사에서 선택 항목이며, 고르지 않으면 검색 문구에서 빠진다"로 바꾼다(NSU-121). v1.20을 고치지 않고 새 minor 초안 리비전으로 올린다(리비전 규칙 0.4절) | 지휘 세션이 반영 |
| SSOT `EVT-044` (minor) | 판정식 예시를 §4의 조건으로 바꾼다. 계정은 `VERIFIED_ARTIST`, 출연료는 범위 겹침이 아니라 출연료 최소 ≤ 예산 최대이고, 행사가 정한 공연 형태를 더한다 | 지휘 세션이 반영(NSU-127) |
| [02 추천 응답](./02_recommendation_trust_and_new_artist.md) §5·§7 | PRIVATE 행사의 추천 생성·다시 보기는 §4 조건에 맞는 ARTIST도 `404`다(등록자가 아니면) | 이 변경에 포함(NSU-127) |
| [09 아티스트 프로필 API](./09_artist_profile.md) §3·§8 | §3 표에 PRIVATE 열람 열을, §8에 장르 안내를 더한다 | 이 변경에 포함(NSU-127) |
| 프런트 | 등록 화면의 PRIVATE 안내 문구를 §4의 동작으로 바꾼다(`frontend/src/features/my-page/organizer-events.js`) | 이 변경에 포함(NSU-127, 이성범 님 파일) |
| [15 행사 찾기](./15_event_search.md) | 새 문서. 행사 찾기와 지역별 행사 수 | 이 변경에 포함(NSU-191) |
| SSOT `EVT-042` (minor) | 장소 종류를 선택 항목으로 더한다(§3.3의 6개 값). `SEARCH-049`는 그대로다 | 지휘 세션이 반영(NSU-191) |
| 프런트 | 등록·수정 화면에 장소 종류 선택을 함께 더한다. 수정 화면이 받은 `revision`을 보내고 `409 EVENT_CHANGED`를 안내한다(§5.4). 행사 찾기 화면을 15에 연결한다 | 이성범 님께 요청(지휘 세션, NSU-191) |
| SSOT `EVT-042` (minor) | 장소 주소를 선택 항목으로 더한다. 좌표는 두지 않는다 | 지휘 세션이 반영(NSU-257) |
| 프런트 | 등록·수정 화면에 카카오 우편번호 서비스를 붙여 `venueAddress`와 `regionCode`를 같은 검색 결과로 보낸다. 수정 화면은 받은 주소를 그대로 보낸다. `venueAddress`는 고른 검색 결과로만 채우고 검색 칸에 적은 글은 보내지 않는다([ADR 09](../adr/event_management/09_event_venue_address.md) 결정 1의 표). [주소 찾기] 옆에 카카오로 전송된다는 안내를 두고, 처리방침에 그 전송이 들어간 뒤 배포한다. 지도는 지금처럼 지역만 보여 준다(핀은 후속) | 이성범 님께 요청(지휘 세션, NSU-257) |

### 12.1 등록 멱등 키와 불리언 이름 (NSU-99, 2026-10-18)

**이미 구현된 행사 API를 바꾸는 breaking change다.** 00 §1은 v1 안에서 기존 클라이언트를 깨는 변경을 하지 않고 `/api/v2`를 열도록 정한다. 지금 이 API를 호출하는 화면이 없어 깨지는 클라이언트가 없으므로, `/api/v2`를 열지 않고 v1을 바꾼다(00 §1의 예외).

- 서버 반영: 2026-10-20 NSU-99 구현 PR(#142)로 반영됐다. 화면은 아래처럼 바꾼다.

| 바뀌는 것 | 전 | 후 | 화면이 할 일 |
|---|---|---|---|
| 선택정보 불리언 이름(§3.4) | `paProvided`, `waitingRoomProvided`, `mealProvided`, `transportationFeeProvided`, `accommodationProvided` | `isPaProvided`, `isWaitingRoomProvided`, `isMealProvided`, `isTransportationFeeProvided`, `isAccommodationProvided` | 새 이름으로 보내고 읽는다. 옛 이름으로 보내면 모르는 필드로 무시되어 `null`로 저장된다 |
| 등록의 멱등 키(§5.3.1) | 없음 | `Idempotency-Key` 필수 | 등록 화면을 열 때 키를 만들고, 응답을 받지 못했을 때 같은 키로 다시 보낸다. 결과가 확정되면(`201`·`422`·`404`) 키를 버린다. `422 IDEMPOTENCY_KEY_REUSED`를 안내한다 |
| 다시 보낸 삭제(§5.6) | 정하지 않음 | `404`는 삭제 성공으로 처리 | 화면 처리만 바뀐다. 서버 동작은 그대로다 |

### 12.2 요청 한도 (NSU-100, 2026-11-28)

요청·응답 본문은 그대로다. 등록·수정·취소·삭제에 오류 상태 `429 TOO_MANY_REQUESTS`가 하나 는다. 00 §8에 이미 있는 `code`다(§5.7, [ADR user_request_limit/00](../adr/user_request_limit/00_per_account_request_limits.md)).

| 바뀌는 것 | 전 | 후 | 화면이 할 일 |
|---|---|---|---|
| 등록 요청 수(§5.3·§5.7) | 제한 없음(알려진 위험) | 연달아 5건, 그 뒤 3분마다 1건 | `429`면 자동 재시도를 멈추고 `Retry-After`를 보여 준다. 같은 키·본문으로 [다시 시도] |
| 수정·취소·삭제 요청 수(§5.7) | 제한 없음 | 함께 연달아 10건, 그 뒤 1분마다 1건 | 같다 |
| 검사 순서(§9) | `429` 없음. JSON 문법·타입 오류의 위치를 적지 않음 | `429`를 넣고, JSON 문법·타입 오류가 역할 검사보다 먼저인 지금 동작을 적는다 | 없음 |

### 12.3 PRIVATE 열람 판정 (NSU-127, 2026-12-02)

요청·응답 본문과 오류 코드는 그대로다. 결과가 바뀌는 경우만 있어 breaking change가 아니다([ADR 06](../adr/event_management/06_private_event_access_policy.md)).

| 바뀌는 것 | 전 | 후 | 화면이 할 일 |
|---|---|---|---|
| PRIVATE 상세 조회(§4) | 등록자만 `200`, 다른 사용자는 `404` | §4 조건에 맞는 `VERIFIED_ARTIST`도 `200` | 없음 |
| 등록자가 아닌 사람의 수정·취소·삭제(§5.4) | 등록자의 행 잠금이 풀릴 때까지 기다린다 | 기다리지 않는다 | 없음 |
| 등록 화면의 PRIVATE 안내(§4) | "지금은 아티스트 정보가 없어 등록한 사람만 볼 수 있어요. …" | "실명 본인확인을 마친 아티스트 중 일정·지역·예산·장르·공연 형태가 이 행사와 맞는 아티스트만 볼 수 있어요." | 이 PR이 바꾼다 |
| 아티스트 프로필의 장르(09 §3) | PRIVATE 열람과 관계없음 | 비었으면 PRIVATE 행사를 볼 수 없다 | 프로필 화면을 서버에 연결할 때 장르 안내를 넣는다(09 §8) |

- 이미 PRIVATE으로 등록한 행사도 머지 뒤 조건에 맞는 아티스트에게 보인다. 배포 환경이 없어 실제 등록자는 없으므로 따로 알리지 않고, 머지 공지(`#dev`)에 한 줄 넣는다.

### 12.4 행사 찾기, 장소 종류, 수정 버전 비교 (NSU-191, 2026-12-08)

새 API와 선택 필드, 응답 필드, 오류 코드를 더한다. 공개 스위치가 꺼진 동안 지금 화면의 요청은 전과 같은 결과다. 예외는 등록 본문의 잘못된 `revision`과, `revision` 없이 PRIVATE 행사를 PUBLIC으로 바꾸는 수정이다. 스위치를 켠 뒤 `revision` 없는 수정이 `400`인 것과 이 공개 전환의 `400`은 breaking change다(아래 표와 끝 줄, 00 §1·§3, [ADR 07](../adr/event_management/07_event_search_and_update_revision.md), [ADR 08](../adr/event_management/08_event_venue_type.md)).

| 바뀌는 것 | 전 | 후 | 화면이 할 일 |
|---|---|---|---|
| 행사 찾기·지역별 행사 수([15](./15_event_search.md)) | 없음 | `GET /api/v1/events`, `GET /api/v1/events/region-counts`. 공개 스위치를 켜기 전에는 `503 EVENT_SEARCH_UNAVAILABLE` | 행사 찾기 화면을 연결한다 |
| 장소 종류(§3.1·§3.3·§3.5) | 없음 | 선택 필드 `venueType`. 응답에는 항상 있다(값이 없으면 `null`) | 등록·수정 화면에 함께 더한다. 두 화면 모두 꼭 고르게 한다(권장, 맞는 값이 없으면 "기타"). 수정 화면은 받은 값을 그대로 보낸다 |
| 행사 버전(§3.5) | 없음 | 응답 필드 `revision` | 받은 값을 보관한다 |
| 수정의 버전 비교(§5.4) | 나중 저장이 이긴다 | 본문에 `revision`을 넣으면 비교하고, 다르면 `409 EVENT_CHANGED` | 받은 `revision`을 보내고, `409`면 안내한 뒤 다시 불러온다 |
| 수정의 `revision` 필수(§5.4) | 없음 | 공개 스위치를 켠 서버에서 `revision` 없는 수정은 `400 VALIDATION_ERROR` | 스위치를 켜기 전에 위 줄을 배포한다. 켜기 전에 연 탭은 새로고침한다 |
| 공개 전환의 `revision` 필수(§5.4) | 나중 저장이 이긴다 | 공개 스위치가 꺼진 서버에서도 `revision` 없이 PRIVATE → PUBLIC으로 바꾸는 수정은 `400 VALIDATION_ERROR` | `revision`을 보내는 화면(NSU-229)에서 바꾼다. 그 전의 화면으로는 PRIVATE 행사를 PUBLIC으로 바꿀 수 없다 |
| 등록 본문의 `revision` | 모르는 필드로 무시 | 형식(0 이상 정수)만 검사하고 값은 쓰지 않는다. 같은 키의 본문 비교에도 넣지 않는다 | 없음 |

- 되돌리기: NSU-191 서버를 배포한 뒤에는 서버를 NSU-191 전으로 되돌리지 않는다. 이전 서버는 `venueType`과 `revision`을 모르는 필드로 버리고 성공을 돌려준다([ADR 08](../adr/event_management/08_event_venue_type.md) 결정 7). 문제가 생기면 고쳐서 앞으로 배포한다.
- 배포 경계: 이전 서버와 NSU-191 서버가 함께 행사를 쓰는 때가 없어야 한다. 이전 서버의 수정·취소는 `revision`을 올리지 않아, 그 사이 새 서버가 준 `revision`이 이전 서버의 변경 뒤에도 맞기 때문이다. 이전 서버를 멈춘 뒤 새 서버를 띄운다([ADR 08](../adr/event_management/08_event_venue_type.md) 결정 7).
- 공개 범위를 되돌리는 저장은 서버가 `409`·`400`으로 막는다(§5.4). 행사 조건을 되돌려 PRIVATE 행사를 볼 수 있는 아티스트가 넓어지는 저장은 스위치가 꺼진 동안 막지 않고, 켠 뒤에는 `revision` 없는 저장이 모두 `400`이라 막힌다. 그래서 켜기 전에 수정 화면이 `revision`을 보내야 한다. 행사 찾기 화면 연결과 수정 화면의 `revision` 전송을 한 요청(NSU-229)으로 보낸다. 서버는 그 화면을 배포·확인한 뒤 공개 스위치를 켠다([ADR 07](../adr/event_management/07_event_search_and_update_revision.md) 결정 13, runbook S17).
- 이미 등록된 행사는 장소 종류가 `null`이고 `revision`이 0이다.
- 등록 본문의 잘못된 `revision`(음수, 소수, 글자)은 전에는 무시했고 이제 `400`이다. 지금 화면은 등록에 `revision`을 보내지 않아 영향이 없다.

### 12.5 장소 주소 (NSU-257, 2026-12-12)

선택 필드를 더한다. 지금 화면의 요청은 전과 같은 결과라 breaking change가 아니다(00 §3, [ADR 09](../adr/event_management/09_event_venue_address.md)).

| 바뀌는 것 | 전 | 후 | 화면이 할 일 |
|---|---|---|---|
| 장소 주소(§3.1·§3.5) | 없음 | 선택 필드 `venueAddress`. 응답에는 항상 있다(값이 없으면 `null`) | 등록·수정 화면에 우편번호 서비스를 붙여 함께 더한다. 수정 화면은 받은 값을 그대로 보낸다 |

- 되돌리기: NSU-257 서버를 배포한 뒤에는 서버를 NSU-257 전으로 되돌리지 않는다. 이전 서버는 `venueAddress`를 모르는 필드로 버리고 성공을 돌려준다([ADR 09](../adr/event_management/09_event_venue_address.md) 결정 5). 문제가 생기면 고쳐서 앞으로 배포한다.
- 배포 경계: 이전 서버를 멈춘 뒤 새 서버를 띄운다. 화면은 모든 서버가 NSU-257 이상이 된 뒤 주소를 보낸다. 이 되돌리기 경계는 시연 서버 배포 절차(런북 `demo_aws_setup.md` §9-3~§9-5, `deploy-backend.sh`)에 들어 있다. NSU-257을 담은 첫 태그를 배포하기 전에 롤백 경계 태그(`NSU_BACKEND_BOUNDARY_TAG`, 런북 §9-4)를 그 태그로 바꾼다([ADR 09](../adr/event_management/09_event_venue_address.md) 결정 5).
- 탈퇴: 이 변경은 탈퇴 기능(NSU-167, PR #428) 뒤에 머지하고, 같은 변경에서 탈퇴 절차(`withdraw_account()`)가 탈퇴한 EVENT_PARTNER의 행사 주소를 비우게 한다. 주소를 쓰는 서버와 주소를 비우는 절차가 함께 배포되게 하기 위해서다(ADR 09 결정 7).
- 좌표는 두지 않는다. 카카오 로컬 API 결과는 저장할 수 없다. 지도 핀은 후속이다([ADR 09](../adr/event_management/09_event_venue_address.md) 결정 3).
- 이미 등록된 행사는 주소가 `null`이다. 채워 넣지 않는다.

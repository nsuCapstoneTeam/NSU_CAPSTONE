# 행사 찾기 API

로그인한 사용자가 조건에 맞는 행사를 찾는 목록과, 지도에 쓰는 지역별 행사 수다. PRIVATE 행사는 그 사용자의 상세 조회(03 §4)가 `200`인 것만 나온다.

- 구현 이슈: NSU-191
- 요구사항: SSOT `SEARCH-049`(검색 조건, "PRIVATE는 Access Policy를 통과한 Event만 반환한다"), `EVT-043`·`EVT-044` v1.27(열람 권한과 Access Policy), `EVT-042` 개정 초안(장소 종류, 2026-12-08 사용자 결정)
- 결정 기록: [ADR event_management/07 행사 찾기와 수정 버전 비교](../adr/event_management/07_event_search_and_update_revision.md), [ADR event_management/06 PRIVATE 행사 열람 조건](../adr/event_management/06_private_event_access_policy.md), [ADR event_management/08 행사 장소 종류](../adr/event_management/08_event_venue_type.md), [ADR event_management/09 행사 장소 주소](../adr/event_management/09_event_venue_address.md)(NSU-257: 목록 원소에 `venueAddress`가 함께 나온다. 지역별 행사 수에는 없다)
- 관련 계약: [03 행사 API](./03_events.md) §3.3(분류 값)·§3.5(행사 응답)·§4(열람 권한)·§7(지역 목록), [11 공연 가능 일정 API](./11_artist_schedules.md) §2.1(날짜 범위), [10 행사 댓글 API](./10_event_comments.md) §5.3(cursor)
- 용어: 이 기능은 "행사 찾기"다. 추천 입력의 "검색 문구"(03 §8.2)와 다르다. [용어집 (CONTEXT)](https://linear.app/nsu-capstone/document/용어집-context-475370673105)
- 공통 규칙: [00_conventions.md](./00_conventions.md) §5.1(cursor 방식). 에러 형식은 [ADR-007](../adr/ADR-007-spring-backend-global-exception-handling.md)을 따른다. Scalar 태그는 기존 `행사`를 쓴다

> 상태: 2026-12-08 NSU-191 설계 세션 초안. 설계 리뷰 전이다. 장소 종류(Venue Type) 조건은 2026-12-08 사용자 결정대로 이번에 넣는다(§3.3).

---

## 0. 범위

| 이 문서가 정한다 | 이 문서가 정하지 않는다 |
|---|---|
| 행사 찾기에 나오는 행사, 검색 조건, 정렬과 페이지(§1~§5) | 행사 응답의 필드(03 §3.5)와 PRIVATE 열람 조건(03 §4) |
| 지역별 행사 수(§6) | 장소 종류 항목과 값 목록(03 §3.1·§3.3, ADR 08) |
| 오류, 로그, 성능(§7~§9) | 행사 수정의 버전 비교(`revision`, 03 §5.4) |
| 예시와 테스트 기준(§10·§11) | 행사 찾기 화면의 설계(프런트, §12) |

## 1. 엔드포인트

| 동작 | 메서드·경로 | 호출 주체 | 성공 |
|---|---|---|---|
| 행사 찾기 | `GET /api/v1/events` | 로그인 사용자(ARTIST·EVENT_PARTNER) | `200` + 목록(§5) |
| 지역별 행사 수 | `GET /api/v1/events/region-counts` | 로그인 사용자 | `200` + 지역별 수(§6) |

- **두 API는 공개 스위치 `event.search.enabled`(환경 변수 `EVENT_SEARCH_ENABLED`, 기본 `false`)를 켠 서버에서만 열린다.** 꺼져 있으면 `503 EVENT_SEARCH_UNAVAILABLE`이다(§7). 켜면 행사 수정의 `revision`이 필수가 된다(03 §5.4). 켜는 순서와 확인은 [ADR 07](../adr/event_management/07_event_search_and_update_revision.md) 결정 13이다.
- 모든 요청에 `Authorization: Bearer {accessToken}`이 필요하다(00 §7). 없으면 `401`이다.
- 역할로 거절하지 않는다(`403` 없음). 호출자마다 보이는 행사가 다를 뿐이다(§2).
- 읽기 요청이라 계정별 요청 한도(03 §5.7)를 쓰지 않는다. 시연 서버의 쓰기 제한(`403 DEMO_WRITE_NOT_ALLOWED`)도 해당하지 않는다.
- 행사 찾기는 등록(`POST /api/v1/events`)과 경로가 같고 메서드만 다르다.
- `/api/v1/events/region-counts`는 고정 경로라 상세 조회(`/api/v1/events/{eventId}`)보다 먼저 맞는다. Spring은 여러 패턴이 맞으면 경로 변수가 적은 패턴을 고른다. 그래서 `400 INVALID_EVENT_ID`가 나지 않는다.

## 2. 나오는 행사

**목록 범위 안에서 검색 조건(§3)에 맞고, 호출자가 상세 조회로 볼 수 있는 행사만 나온다.**

| 목록 범위 | 기준 |
|---|---|
| 상태 | `OPEN`이다. 취소한 행사는 나오지 않는다 |
| 시작 | 지금보다 늦다(시작 > 지금). 시작한 행사와 지난 행사는 나오지 않는다 |
| 삭제 | 삭제하지 않았다 |

| 호출자 | PUBLIC 행사 | 자기가 등록한 PRIVATE 행사 | 다른 사람의 PRIVATE 행사 |
|---|---|---|---|
| 실명 본인확인을 마친 `ACTIVE` ARTIST(`VERIFIED_ARTIST`) | 나온다 | 해당 없음 | 03 §4 조건을 통과한 것만 나온다 |
| 그 밖의 ARTIST(본인확인 전, 정지) | 나온다 | 해당 없음 | 나오지 않는다 |
| EVENT_PARTNER | 나온다 | 나온다 | 나오지 않는다 |

- **목록과 상세는 같다.** 목록 범위 안에서 검색 조건에 맞는 행사가 목록에 나오는 것과, 같은 시점에 그 호출자의 상세 조회가 `200`인 것은 같다. 목록에 나온 행사는 상세가 `200`이고, 상세가 `200`인 행사가 범위와 조건에 맞으면 목록에 나온다.
- 판정은 상세 조회와 같은 코드로 한다(ADR 07 결정 6). 요청마다 지금 저장된 값으로 하고, 한 요청의 판정 값과 행사는 같은 시점(스냅숏)의 값이다(03 §4).
- "지금"은 요청마다 한 번 읽은 서버 시각이다. 한 요청의 목록 범위와 판정에 같은 값을 쓴다.
- 판정에서 떨어진 PRIVATE 행사는 오류 없이 빠진다. 몇 건이 빠졌는지, 어느 조건에서 떨어졌는지 알리지 않는다. 지역별 행사 수(§6)에도 세지 않는다.
- 응답 시간은 같다고 약속하지 않는다. 실명 본인확인을 마친 ARTIST의 요청은 판정할 PRIVATE 행사(볼 수 없는 것 포함)를 더 읽으므로, 그 수를 따라 시간이 달라질 수 있다(03 §4와 같다).
- 범위 밖의 행사(취소, 시작함)도 상세 조회로는 본다(03 §4). 이 목록은 지원할 행사를 찾는 곳이라 뺐다. 등록자는 자기 행사를 내 행사 목록(03 §6)에서 본다.

## 3. 검색 조건

**모든 조건은 선택이다. 여러 조건을 보내면 모두 맞는 행사만 나온다(AND).** 조건을 보내지 않으면 §2의 행사가 모두 나온다.

| 파라미터 | 값 | 맞는 행사 | `SEARCH-049` |
|---|---|---|---|
| `regionCode` | 지역 코드 하나. 시·도 2자리 또는 시·군·구 5자리 | 시·도면 그 시·도 안의 행사, 시·군·구면 그 시·군·구의 행사 | Region |
| `startDateFrom` | 날짜(`YYYY-MM-DD`) | 시작 날짜가 이 날이거나 그 뒤 | Date |
| `startDateTo` | 날짜(`YYYY-MM-DD`) | 시작 날짜가 이 날이거나 그 전 | Date |
| `genres` | 장르 코드 여러 개(03 §3.3) | 행사 장르와 하나라도 겹친다 | Genre |
| `eventTypes` | 행사 종류 코드 여러 개(03 §3.3) | 행사 종류가 이 중 하나다 | Event Type |
| `venueTypes` | 장소 종류 코드 여러 개(03 §3.3) | 장소 종류가 이 중 하나다. 장소 종류가 없는 행사는 나오지 않는다(§3.3) | Venue Type |
| `feeMin` | 정수(원). 0~1,000,000,000 | 예산 최대(`budgetMax`) ≥ `feeMin` | Price |
| `visibility` | `PUBLIC` 또는 `PRIVATE` | 공개 범위가 이 값이다 | Public/Private |

### 3.1 값의 뜻

- 지역: 시·도 코드는 지역 목록(03 §7)의 시·도 코드여야 하고, 시·군·구 코드는 지역 목록의 코드여야 한다. 일반구 코드(`41111`)처럼 목록에 없는 코드는 `400 VALIDATION_ERROR`다.
- 날짜: 시작 날짜는 행사의 `startDate`(`Asia/Seoul`, 03 §3.2)다. 자정을 넘기는 행사는 시작한 날에 든다. `startDateFrom`과 `startDateTo`가 같으면 그날 시작하는 행사다. 한쪽만 보내도 된다.
- 날짜 범위는 `2000-01-01`~`2099-12-31`이다(11 §2.1과 같다). 지난 날짜도 받는다. 다만 시작한 행사는 나오지 않는다(§2). `startDateFrom`이 `startDateTo`보다 늦으면 `400`이다.
- 장르: 행사 장르(1~3개) 중 하나라도 보낸 목록에 있으면 맞는다. 03 §4의 장르 조건과 같은 식이다.
- 장소 종류: 행사의 `venueType`이 보낸 목록에 있으면 맞는다. `venueType`이 `null`인 행사는 어떤 값을 보내도 맞지 않는다(§3.3).
- `feeMin`: 아티스트가 받으려는 출연료의 최소다. 예산 최대가 이보다 작은 행사를 뺀다. 03 §4의 예산 조건(출연료 최소 ≤ 예산 최대)과 같은 식이다. `0`이면 모든 행사가 맞는다. 화면이 만 원 단위로 받으면 10,000을 곱해 보낸다(03 §3.1).
- `visibility=PRIVATE`이면 호출자가 볼 수 있는 PRIVATE 행사만 나온다(§2). `visibility=PUBLIC`이면 PRIVATE 판정을 하지 않는다.

### 3.2 보내는 형식

- 파라미터는 서버가 문자열로 받아 직접 검사한다. 형식이 틀리거나 목록에 없는 값은 `400 VALIDATION_ERROR`이고, Spring 표준 400(`ProblemDetail`)은 나지 않는다(03 §6의 `period`와 같은 방식). 이 보장은 쿼리 문자열을 디코딩한 뒤의 값 검사에 한한다. 잘못된 퍼센트 인코딩(`genres=%zz`)은 파라미터를 읽을 때 Spring MVC가 거절해 00 §8의 `ProblemDetail` 400이다.
- 코드값은 03 §3.3의 코드와 대소문자까지 같아야 한다. 소문자(`ballad`), 앞뒤 공백(`" BALLAD"`), 목록에 없는 값은 `400`이다.
- 여러 값 파라미터(`genres`, `eventTypes`, `venueTypes`)는 이름을 반복해도 되고(`genres=BALLAD&genres=ROCK`), 쉼표로 이어도 되고(`genres=BALLAD,ROCK`), 둘을 섞어도 된다. 서버가 값마다 쉼표로 나누므로 결과가 같다. 같은 값은 한 번으로 본다.
- 빈 값(`genres=`, `regionCode=`)과 쉼표 사이의 빈 값(`genres=BALLAD,,ROCK`, `genres=BALLAD,`)은 `400`이다. 조건을 쓰지 않으려면 파라미터를 뺀다.
- 값 하나 파라미터(`regionCode`, `startDateFrom`, `startDateTo`, `feeMin`, `visibility`, 행사 찾기의 `cursor`·`size`)를 두 번 보내면 같은 값이어도 `400`이다.
- 여러 값의 개수에는 상한이 없다. 같은 값을 한 번으로 보므로 코드 수를 넘지 않는다.
- 이 표와 §4에 없는 파라미터는 무시한다. 나중에 조건을 선택 파라미터로 더해도 지금 클라이언트가 깨지지 않는다. 대신 이름을 틀리게 보내면(`genre=BALLAD`, 단수 `venueType=OUTDOOR`) 오류 없이 그 조건이 빠진다. 화면은 파라미터 이름을 이 표와 맞춘다.

### 3.3 장소 종류와 행사 종류

- 행사 종류는 행사의 성격이고, 장소 종류는 공간의 종류다(03 §3.3). 둘은 따로 고른다. 예: `eventTypes=WEDDING&venueTypes=OUTDOOR`는 야외에서 하는 결혼식이다.
- 장소 종류는 행사의 선택 항목이다. 고르지 않은 행사와 NSU-191 전에 등록한 행사는 `venueType`이 `null`이다. 이런 행사는 `venueTypes`를 보내면 나오지 않고, 보내지 않으면 다른 조건대로 나온다.
- "정하지 않음"을 고르는 조건 값은 없다. 장소 종류와 관계없이 찾으려면 `venueTypes`를 뺀다.
- 결정 기록: [ADR 08](../adr/event_management/08_event_venue_type.md) 결정 5·9.

## 4. 정렬과 페이지

- 정렬은 시작이 빠른 순(`startDate`·`startTime` 오름차순)이다. 시작이 같으면 `id` 오름차순이다. 다른 정렬은 없다.
- 페이지는 00 §5.1의 cursor 방식이다. `cursor`(선택), `size`(선택, 기본 `20`, 1~100)를 받는다.
  - 시간이 지나면 시작한 행사가 앞에서 빠지는 목록이라 offset 방식(00 §5)을 쓰지 않는다. offset이면 넘길 때마다 행사를 건너뛸 수 있다.
- `cursor`는 마지막 행사의 위치(시작 시각과 `id`)만 담는다. 그래서 넘기는 사이에 앞쪽 행사가 시작하거나 취소·삭제되어 빠져도 다음 페이지가 밀리거나 겹치지 않는다.
- 다음 페이지는 첫 페이지와 같은 검색 조건에 받은 `nextCursor`를 더해 부른다. 검색 조건을 바꾸면 `cursor` 없이 첫 페이지부터 부른다.
  - `cursor`는 위치만 담으므로 다른 조건과 함께 와도 오류가 아니다. 그 위치 뒤의 행사만 나와 앞쪽 행사를 놓친다.
- 형식이 틀린 `cursor`와 다른 목록(댓글 목록 등)의 `cursor`는 `400 VALIDATION_ERROR`다.
- 넘기는 사이에 생긴 변화:
  - 등록자가 시작을 바꾼 행사는 두 번 나오거나 나오지 않을 수 있다.
  - 이미 지나간 위치에 새로 등록된 행사는 첫 페이지부터 다시 불러야 보인다.
  - PRIVATE 판정 결과가 바뀌면(아티스트가 일정·프로필을 바꿈 등) 다음 페이지부터 반영된다.
- `nextCursor`가 있어도 다음 페이지가 빌 수 있다(00 §5.1). 남은 행사가 그사이 빠진 경우다.

## 5. 응답

```json
{
  "items": [ { "id": "019b0c3e-5f20-7a11-8b00-3c4d5e6f7a81", "name": "12월 결혼식 축가", "...": "행사 필드(03 §3.5)" } ],
  "nextCursor": "ZTE6MTc5NjYxMjQwMDAwMDAwMDowMTliMGMzZS01ZjIw..."
}
```

| 필드 | 타입 | 설명 |
|---|---|---|
| `items` | 행사 배열 | 03 §3.5의 행사. `size`개 이하 |
| `nextCursor` | 문자열 \| `null` | 다음 페이지의 `cursor`. `null`이면 더 볼 행사가 없다 |

- 원소는 상세 조회의 응답과 같은 모양이다(03 §3.5, `revision` 포함). 응답 모양은 보는 사람과 관계없이 같다.
- 맞는 행사가 없으면 `200`에 `{"items": [], "nextCursor": null}`이다.
- 전체 수는 주지 않는다. 총 건수는 지역별 행사 수(§6)의 `total`을 쓴다.

## 6. 지역별 행사 수

```http
GET /api/v1/events/region-counts?genres=BALLAD,ACOUSTIC&startDateFrom=2026-12-19
Authorization: Bearer {accessToken}
```

```json
{
  "total": 3,
  "regions": [
    { "regionCode": "11440", "count": 1 },
    { "regionCode": "11680", "count": 2 }
  ]
}
```

| 필드 | 타입 | 설명 |
|---|---|---|
| `total` | 정수 | 맞는 행사 수. `regions`의 `count`를 더한 값과 같다 |
| `regions` | 배열 | 행사가 1건 이상인 시·군·구. `regionCode` 오름차순 |
| `regions[].regionCode` | 문자열 | 시·군·구 코드 5자리(03 §7) |
| `regions[].count` | 정수 | 그 시·군·구의 행사 수. 1 이상 |

- 파라미터는 §3과 같다. `cursor`·`size`는 이 API의 파라미터가 아니라 무시한다(§3.2).
- 세는 행사는 같은 조건의 목록을 끝까지 넘겨 받는 행사와 같다. 목록 범위, 공개 범위, PRIVATE 판정이 같다(§2).
- 시·도별 수는 화면이 `regionCode`의 앞 두 자리로 더한다. 지역 이름은 지역 목록(03 §7)으로 바꾼다.
- 지도는 `regionCode` 없이 부른다. `regionCode`를 보내면 그 지역 안의 행사만 센다.
- 맞는 행사가 없으면 `{"total": 0, "regions": []}`이다.
- 목록과 따로 부르는 요청이다. 두 요청 사이에 행사가 바뀌면 수와 목록이 다를 수 있다. 한 요청 안에서는 한 시점의 값으로 센다.

**화면이 할 일**

- 조건을 바꾸면 행사 찾기 첫 페이지(`cursor` 없이)와 지역별 행사 수를 함께 다시 부른다.
- "더 보기"는 같은 조건에 받은 `nextCursor`를 더해 부른다. `nextCursor`가 `null`이면 버튼을 숨긴다.
- 쓰지 않는 조건은 파라미터를 뺀다. 빈 값은 `400`이다.
- 예산 칸이 만 원 단위면 10,000을 곱해 `feeMin`으로 보낸다.

## 7. 응답 상태와 오류

오류 본문은 ADR-007의 `{code, message}`다. `VALIDATION_ERROR`는 어느 파라미터가 틀렸는지 알려 주지 않는다(ADR-007 §4.2).

| 상황 | HTTP | `code` |
|---|---|---|
| 토큰 없음·만료·서명 오류 | 401 | `AUTHENTICATION_REQUIRED` |
| 파라미터 검증 실패(§3.1·§3.2). 형식, 목록에 없는 코드, 지역 목록에 없는 지역 코드, 범위 밖 날짜, `startDateFrom` > `startDateTo`, 범위 밖이거나 정수가 아닌 `feeMin`, 빈 값, 값 하나 파라미터의 반복. 행사 찾기의 `size`·`cursor`(00 §5.1) | 400 | `VALIDATION_ERROR` |
| 쿼리 문자열의 잘못된 퍼센트 인코딩(`%zz`). 디코딩 전에 거절된다(00 §8) | 400 | 없음. Spring 표준 `ProblemDetail` |
| 서버 오류. PRIVATE 판정에 필요한 값을 읽지 못한 경우를 포함한다 | 500 | `INTERNAL_SERVER_ERROR` |
| 공개 스위치가 꺼져 있다(§1) | 503 | `EVENT_SEARCH_UNAVAILABLE` |

| 요청 | 순서 |
|---|---|
| 행사 찾기 | `401` → `503 EVENT_SEARCH_UNAVAILABLE` → `400 VALIDATION_ERROR` → `200` |
| 지역별 행사 수 | `401` → `503 EVENT_SEARCH_UNAVAILABLE` → `400 VALIDATION_ERROR` → `200` |

- `403`·`404`는 없다. 볼 수 없는 행사는 빠질 뿐이다.
- 파라미터를 모두 검사한 뒤에 행사를 읽는다. 그래서 `400`은 행사가 있는지 드러내지 않는다. 지역 코드 검사는 공개된 지역 목록만 읽는다.
- **PRIVATE 판정에 필요한 값(본인확인, 프로필, 일정, 판정할 행사)을 읽다 실패하면 `500`이다.** PRIVATE 행사만 빼고 `200`을 주지 않는다. 빠진 목록을 정상 결과로 보여 주지 않기 위해서다.
  - 상세 조회는 같은 실패를 `404`로 바꾼다(03 §4). 행사 하나의 `500`과 `404`가 그 행사가 있는지 알려 주기 때문이다.
  - 목록은 판정 조회의 순서와 횟수가 호출자의 상태와 파라미터로만 정해지고, 숨은 PRIVATE 행사가 있는지와 관계없다. 같은 장애에서 같은 요청은 PRIVATE 행사가 있든 없든 `500`이라, `500`이 드러내는 것이 없다(ADR 07 결정 7).
  - 행사 한 건의 판정이 예외로 끝나면 그 행사만 빠진다. 상세 조회에서 그 행사가 `404`인 것과 같다. 서버는 ERROR 로그를 남긴다(§8).

```json
{
  "code": "VALIDATION_ERROR",
  "message": "요청 값이 올바르지 않습니다."
}
```

## 8. 로그

| 언제 | 수준 | 메시지 |
|---|---|---|
| 행사 찾기 응답에 호출자가 등록하지 않은 PRIVATE 행사가 있다 | INFO | `PRIVATE 행사 목록 노출을 허용했다: viewerId={}, eventIds={}` |
| 판정할 PRIVATE 행사가 1,000건을 넘는다 | WARN | `PRIVATE 행사 목록 판정 후보가 많다: candidates={}` |
| 행사 한 건의 판정이 예외로 끝났다 | ERROR | `PRIVATE 행사 목록 판정에 실패해 그 행사를 뺐다: eventId={}, viewerId={}`(원인 예외 포함) |
| 판정에 필요한 값을 읽지 못했다(§7의 `500`) | ERROR | 전역 예외 처리의 서버 오류 로그(ADR-007) |

- 허용 로그는 페이지마다 한 줄이다. `eventIds`는 그 페이지에 실린 행사만이다. 뜻은 상세 조회의 허용 로그(ADR 06 결정 8)와 같은 "열람 허가"다.
- 판정에서 떨어진 행사마다 거부 로그를 남기지 않는다. 한 요청에 수백 줄이 될 수 있다. 상세 조회의 거부·허용 로그는 그대로다.
- 지역별 행사 수는 허용 로그를 남기지 않는다. 행사 내용이 나가지 않는다.
- 프로필·일정 값과 검색 조건 값은 로그에 넣지 않는다.

## 9. 성능

- 인덱스: `events (start_at, id) WHERE deleted_at IS NULL AND status = 'OPEN'`. 정렬과 `cursor` 위치를 인덱스 순서로 읽는다(ADR 07 결정 9).
- 한 요청의 SQL 문장 수는 판정할 행사 수와 `size`와 관계없이 일정하다. 행사 찾기는 지역 확인, 본인확인, 프로필, 판정할 행사, 일정, 페이지를 한 번씩 읽는다. 지역별 행사 수는 마지막이 세기 한 문장이다.
- PRIVATE 판정은 호출자의 본인확인·프로필·일정을 한 번씩 읽고, 판정할 PRIVATE 행사를 한 번에 읽어 메모리에서 판정한다. 판정할 행사는 목록 범위 안에서 검색 조건에 맞고, `cursor` 뒤에 있고, 호출자가 등록하지 않은 PRIVATE 행사다. 일정은 판정할 행사의 시간대와 겹치거나 맞닿는 것만 읽는다. 몇 년 뒤의 행사 하나가 그 사이 일정 전체를 읽게 하지 않는다(ADR 07 결정 6).
- 본인확인 전 ARTIST와 EVENT_PARTNER는 판정할 행사와 일정을 읽지 않는다. `visibility=PUBLIC`이면 판정하지 않는다.
- 판정할 행사가 1,000건을 넘으면 WARN을 남기고 모두 판정한다. 그 경고가 보이면 판정을 SQL로 옮긴다(ADR 07 후속 이슈).
- 행사 찾기는 전체 수를 세지 않는다.

## 10. 예시

### 10.1 행사 찾기

03 §4 예시의 기준 아티스트(실명 본인확인, 공연 가능 지역 `11`, 출연료 300,000~800,000원, 장르 `BALLAD`, 2026-12-19 토요일 10:00~14:00 `AVAILABLE`)가 서울의 발라드·어쿠스틱 행사를 찾는다.

```http
GET /api/v1/events?regionCode=11&genres=BALLAD,ACOUSTIC&startDateFrom=2026-12-19&startDateTo=2026-12-31&size=2
Authorization: Bearer {accessToken}
```

```json
{
  "items": [
    {
      "id": "019b0c3e-5f20-7a11-8b00-3c4d5e6f7a81",
      "name": "12월 결혼식 축가",
      "eventType": "WEDDING",
      "venueType": "HOTEL_WEDDING_HALL",
      "startDate": "2026-12-19",
      "startTime": "12:00",
      "regionCode": "11680",
      "genres": ["BALLAD", "ACOUSTIC"],
      "budgetMin": 500000,
      "budgetMax": 1000000,
      "visibility": "PRIVATE",
      "revision": 0,
      "...": "행사 필드(03 §3.5)"
    },
    {
      "id": "019b0c40-1a2b-7c3d-8e4f-5a6b7c8d9e01",
      "name": "연남동 어쿠스틱 라이브",
      "eventType": "SMALL_VENUE",
      "venueType": "CAFE_BAR",
      "startDate": "2026-12-20",
      "startTime": "19:00",
      "regionCode": "11440",
      "genres": ["ACOUSTIC"],
      "budgetMin": 100000,
      "budgetMax": 300000,
      "visibility": "PUBLIC",
      "revision": 2,
      "...": "행사 필드(03 §3.5)"
    }
  ],
  "nextCursor": "ZTE6MTc5NjgxMjAwMDAwMDAwMDowMTliMGM0MC0xYTJi..."
}
```

다음 페이지는 같은 조건에 `cursor`를 더한다.

```http
GET /api/v1/events?regionCode=11&genres=BALLAD,ACOUSTIC&startDateFrom=2026-12-19&startDateTo=2026-12-31&size=2&cursor=ZTE6MTc5NjgxMjAwMDAwMDAwMDowMTliMGM0MC0xYTJi...
Authorization: Bearer {accessToken}
```

```json
{
  "items": [ { "id": "019b0c41-77aa-7b10-9c00-2d3e4f5a6b7c", "startDate": "2026-12-24", "...": "행사 필드(03 §3.5)" } ],
  "nextCursor": null
}
```

### 10.2 같은 PRIVATE 행사를 누가 보나

위 결혼식 PRIVATE 행사(03 §4 예시의 행사)를 같은 조건으로 찾을 때다.

| 호출자 | 행사 찾기 | 상세 조회 |
|---|---|---|
| 기준 아티스트 | 나온다 | `200` |
| 기준 아티스트에서 프로필 장르만 `ROCK` | 나오지 않는다 | `404` |
| 실명 본인확인을 하지 않은 아티스트 | 나오지 않는다 | `404` |
| 이 행사를 등록한 EVENT_PARTNER | 나온다 | `200` |
| 다른 EVENT_PARTNER | 나오지 않는다 | `404` |
| 기준 아티스트가 `visibility=PUBLIC`을 더함 | 나오지 않는다(조건에 맞지 않음) | `200` |

### 10.3 잘못된 파라미터

| 요청 | 결과 |
|---|---|
| `GET /api/v1/events?genres=ballad` | `400 VALIDATION_ERROR`(소문자) |
| `GET /api/v1/events?regionCode=11&regionCode=26` | `400 VALIDATION_ERROR`(값 하나 파라미터의 반복) |
| `GET /api/v1/events?startDateFrom=2026-12-31&startDateTo=2026-12-19` | `400 VALIDATION_ERROR` |
| `GET /api/v1/events?venueTypes=outdoor` | `400 VALIDATION_ERROR`(소문자) |
| `GET /api/v1/events?venueType=OUTDOOR` | `200`. 단수 `venueType`은 모르는 파라미터라 무시하고 장소 종류로 거르지 않는다 |

## 11. 테스트 기준

| 대상 | 경우 |
|---|---|
| 목록 범위 | 취소한 행사, 시작 = 지금인 행사, 지난 행사, 삭제한 행사는 나오지 않는다. 시작이 지금보다 1분 늦은 행사는 나온다(시계를 고정해 테스트) |
| 목록 = 상세 | 등록자, 다른 EVENT_PARTNER, 본인확인 전 ARTIST, 정지된 ARTIST, 03 §4 조건에 맞는 ARTIST, 맞지 않는 ARTIST마다, 범위와 조건에 맞는 행사 중 목록에 나온 것은 상세 `200`, 빠진 것은 상세 `404`다 |
| PRIVATE 판정 | 03 §4 예시 표의 행마다, 그 아티스트의 목록에 행사가 나오는지가 표의 결과(`200`이면 나옴, `404`면 빠짐)와 같다. 표의 행사를 한 요청에서 함께 판정해도 같다 |
| 여러 행사의 일정 | 한 요청에서 시간대가 다른 PRIVATE 행사 여러 건을 판정할 때, 각 행사는 그 시간대와 겹치거나 맞닿는 일정만으로 판정한다. 다른 행사 시간대의 `BOOKED`가 이 행사를 막지 않는다 |
| 지역 | `regionCode=11`은 서울의 모든 시·군·구 행사, `11680`은 강남구 행사만 나온다. `99`, `99999`, `41111`, `1`, `116800`, `1168O`는 `400` |
| 날짜 | 두 날짜가 같으면 그날 시작하는 행사만 나온다. 23:30에 시작해 다음 날 끝나는 행사는 시작한 날에 든다. 한쪽만 보내도 된다. `startDateFrom` > `startDateTo`, `2026-02-30`, `2026/12/19`, `1999-12-31`, `2100-01-01`은 `400`. `2000-01-01`과 `2099-12-31`은 통과 |
| 장르·행사 종류 | 장르 `[BALLAD, ROCK]`인 행사는 `genres=ROCK`에 나오고 `genres=POP`에 나오지 않는다. `genres=BALLAD&genres=POP`, `genres=BALLAD,POP`, `genres=POP,BALLAD&genres=BALLAD`의 결과가 같다. `ballad`, `" BALLAD"`, `NOISE`, `genres=`, `genres=BALLAD,`, `genres=,`는 `400`. `eventTypes`도 같은 규칙이다 |
| 장소 종류 | 장소 종류 `OUTDOOR`인 행사는 `venueTypes=OUTDOOR`와 `venueTypes=CAFE_BAR,OUTDOOR`에 나오고 `venueTypes=CAFE_BAR`에 나오지 않는다. 장소 종류가 `null`인 행사는 `venueTypes`를 보내면 어떤 값이든 나오지 않고, 빼면 나온다. 지역별 행사 수도 같다. `outdoor`, `" OUTDOOR"`, `HALL`, `venueTypes=`, `venueTypes=OUTDOOR,`는 `400`. 반복·쉼표 규칙은 `genres`와 같다 |
| 예산 | `feeMin`이 예산 최대와 같으면 나오고, 1 크면 빠진다. `0`은 모든 행사. `-1`, `1000000001`, `1.5`, `abc`는 `400` |
| 공개 범위 | `visibility=PUBLIC`이면 PRIVATE이 나오지 않고 판정 조회(본인확인 등)를 하지 않는다. `visibility=PRIVATE`이면 볼 수 있는 PRIVATE만 나온다. `public`, `ALL`은 `400` |
| 반복과 모르는 파라미터 | `regionCode=11&regionCode=11`, `feeMin=0&feeMin=0`, 행사 찾기의 `size=10&size=10`은 `400`. 단수 `venueType=OUTDOOR`, `sort=name`, `genre=BALLAD`는 무시하고 `200`이다. 단수 `venueType`을 보내도 장소 종류로 거르지 않는다 |
| 조합 | 조건 여러 개를 보내면 모두 맞는 행사만 나온다 |
| 정렬 | 시작 오름차순이고, 시작이 같으면 `id` 오름차순이다 |
| 페이지 | `size=2`로 끝까지 넘기면 맞는 행사가 정렬 순서대로 한 번씩 나오고 마지막 `nextCursor`는 `null`이다. 남은 행사가 정확히 `size`개인 페이지의 `nextCursor`는 `null`이다. 기본 `size`는 20이다. `size` `0`·`101`·`abc`, 형식이 틀린 `cursor`, 댓글 목록의 `cursor`는 `400`. 넘기는 사이에 첫 페이지의 행사를 취소해도 다음 페이지가 밀리지 않는다 |
| 지역별 행사 수 | 같은 조건으로 행사 찾기를 끝까지 넘긴 결과를 시·군·구별로 센 것과 같다. 판정에서 떨어진 PRIVATE은 세지 않는다. 행사가 없는 시·군·구는 없고, `regionCode` 오름차순이며, `total`은 `count`의 합이다. 맞는 행사가 없으면 `{"total": 0, "regions": []}`. `cursor=abc`·`size=abc`는 무시한다 |
| 경로 | `GET /api/v1/events/region-counts`는 상세 조회로 가지 않는다(`400 INVALID_EVENT_ID` 아님). 등록(`POST /api/v1/events`)은 그대로다 |
| 인증 | 두 API 모두 토큰이 없으면 `401`이다 |
| 공개 스위치 | 꺼진 서버에서 두 API는 토큰이 있으면 `503 EVENT_SEARCH_UNAVAILABLE`, 없으면 `401`이다. 틀린 파라미터를 보내도 `503`이다. 켠 서버에서는 위 경우들이 그대로다. 꺼진 서버에서 시작 전 `OPEN` 행사를 `revision` 없이 PRIVATE → PUBLIC으로 수정하면 `400`이고(취소·시작한 행사는 `409`가 먼저) 행사는 PRIVATE으로 남는다(03 §12.4). 켠 서버에서 그렇게 남은 PRIVATE 행사는 판정을 통과하지 못하는 사용자의 목록과 지역별 수에 없다. 스위치는 시작할 때 읽으므로 두 설정을 한 테스트에서 번갈아 띄우지 않고 설정마다 따로 확인한다 |
| 한 스냅숏 | 요청 중간에 다른 트랜잭션이 커밋한 변경(행사 삭제, 본인확인, 일정 변경)은 그 요청의 결과에 섞이지 않는다. 목록 범위와 판정이 모두 첫 문장 시점의 값이다 |
| 판정 실패 | 본인확인·프로필·판정할 행사·일정 조회가 예외면 `500 INTERNAL_SERVER_ERROR`다. 같은 장애에서 PRIVATE 행사가 있을 때와 없을 때 상태와 본문이 같다. 행사 한 건의 판정이 예외면 그 행사만 빠지고 ERROR 로그가 남는다 |
| 문장 수 | 판정할 행사 0·1·50건, `size` 1·20에서 SQL 문장 수가 같다 |
| 로그 | 남의 PRIVATE이 실린 페이지만 허용 INFO 한 줄이고, `eventIds`는 그 페이지의 행사뿐이다. PUBLIC과 자기 PRIVATE만 실린 페이지와 지역별 행사 수는 허용 로그가 없다. 행사마다 거부 로그가 없다. 판정할 행사가 1,001건이면 WARN 한 줄 |
| 문서 | 생성된 OpenAPI에 두 연산이 있다. `genres`·`eventTypes`·`venueTypes`·`visibility`의 허용 값은 enum을 가리킨다. `nextCursor`는 문자열과 `null`을 허용한다. 두 연산에 `400`·`401`·`503` 오류 응답이 있다 |

## 12. 함께 바뀌는 문서

| 문서 | 바뀌는 내용 | 상태 |
|---|---|---|
| [03 행사 API](./03_events.md) | §0·§1에 이 문서를 가리키고, §4의 "목록이 아직 없다"를 고친다. 행사 수정의 버전 비교(`revision`, §3.1·§3.5·§5.4·§9·§11·§12.4)와 장소 종류 `venueType`(§3.1·§3.3·§3.5·§3.6·§5.3.1·§5.4·§8.3·§9·§11·§12.4)을 더한다 | 이 변경에 포함 |
| [00 공통 규칙](./00_conventions.md) | 바꾸지 않는다. cursor 방식(§5.1)을 그대로 쓰고 새 태그가 없다 | 없음 |
| SSOT `EVT-042` | 장소 종류를 선택 항목으로 더한다(03 §3.3의 여섯 개 값). `SEARCH-049`는 이미 Venue Type을 두어 그대로다 | 설계 리뷰 뒤 지휘 세션이 반영 |
| 용어집 (Linear) | "행사 찾기": 조건으로 행사를 찾는 목록(`SEARCH-049`). 추천 입력의 "검색 문구"와 다르다 | 설계 리뷰 뒤 지휘 세션이 반영 |
| 프런트 | 행사 찾기 화면을 두 API에 연결한다. 조건은 §3의 파라미터, "더 보기"는 `cursor`와 `size=8`, 지도와 총 건수는 §6이다. 조건에 장소 종류(`venueTypes`)를 더한다. 수정 화면이 `revision`을 보내고 `409 EVENT_CHANGED`를 안내한다(03 §5.4). 등록·수정 화면에 장소 종류 선택을 함께 더한다(03 §12.4). 서버의 공개 스위치(§1)는 이 화면을 배포하고 확인한 뒤 켠다 | 이성범 님께 요청(지휘 세션), NSU-229 |

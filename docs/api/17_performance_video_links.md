# 공연 영상 링크 API

ARTIST가 YouTube·Vimeo에 올린 자기 공연 영상의 주소를 등록·삭제하고, 본인과 EVENT_PARTNER가 그 목록을 보는 API다. 서버는 영상 파일을 받지 않고 주소에서 뽑은 플랫폼과 영상 ID, 아티스트가 붙인 제목만 저장한다.

- 구현 이슈: NSU-234(GitHub #403)
- 요구사항: SSOT v1.17.1(최종 승인) `ART-027`(Artist Profile의 "외부 Portfolio", 관리 주체 `ACTIVE` ARTIST. 공연 영상 링크를 이 항목의 하나로 본다. SSOT에 적는 요청은 "남은 일"), `EVT-041`(EVENT_PARTNER의 Artist Profile 열람), `SEC-120`(개인정보 최소화)
- 결정 기록: [external_links/01 공연 영상 링크](../adr/external_links/01_performance_video_links.md). 바깥 링크 원칙은 [external_links/00](../adr/external_links/00_external_account_links.md) 1·2번을 잇는다
- 관련 계약: [11 공연 가능 일정 API](./11_artist_schedules.md)(같은 모양의 본인 목록 추가·삭제, 잠금, 탈퇴 파기), [09 아티스트 프로필 API](./09_artist_profile.md) §4.2(열람 접근 규칙), [06 외부 계정 API](./06_external_accounts.md)(외부 계정이 고른 YouTube 영상. 이 API와 다른 데이터다), [05 EVENT_PARTNER 프로필 API](./05_event_partner_profile.md) §2(문자열 규칙)
- 용어: [용어집 (CONTEXT)](https://linear.app/nsu-capstone/document/용어집-context-475370673105). 이 문서는 "공연 영상 링크"라고 부른다. 코드와 경로는 `performance-video-links`다. 외부 계정이 고른 영상은 "작업물"(06)이고 이 API와 섞어 부르지 않는다
- 공통 규칙: [00_conventions.md](./00_conventions.md). 에러 형식과 공통 `code`는 [ADR-007](../adr/ADR-007-spring-backend-global-exception-handling.md)을 따른다. Scalar 태그 이름은 `공연 영상 링크`다(00 §10.1 목록에 더한다)

> 상태: 2026-12-10 NSU-234 설계 세션(design-nsu-234)에서 정했다. 설계 리뷰 전이다.

---

## 0. 범위

| 이 문서가 정한다 | 이 문서가 정하지 않는다 |
|---|---|
| 목록 조회, 추가, 삭제(§1~§4) | 다른 ARTIST·비로그인에게 공개(NSU-173) |
| 받는 주소의 해석 규칙, 제목 규칙(§2) | 화면 안 재생기(ADR 01 3번: 모든 화면에서 링크만. 재생기는 NSU-239) |
| 응답 상태와 오류, 검사 순서(§4) | 영상이 플랫폼에 실제로 있는지 확인(ADR 01 9번, 하지 않는다) |
| 저장, 개수 상한·중복, 동시성, 탈퇴할 때 파기(§5) | 탈퇴 기능 자체(NSU-167), 신고 접수(runbook) |
| 로그(§6), 화면이 바꿀 것(§8), 테스트 기준(§9) | 영상 파일 업로드, 썸네일, 제목 수정, 순서 바꾸기(ADR 01 Excluded) |

## 1. 엔드포인트

| 동작 | 메서드·경로 | 호출 주체 | 성공 |
|---|---|---|---|
| 목록 조회 | `GET /api/v1/artists/{artistId}/performance-video-links` | 본인 ARTIST, EVENT_PARTNER | `200` + 목록(§3) |
| 추가 | `POST /api/v1/me/performance-video-links` | `ACTIVE` ARTIST | `201` + 링크 하나(§3) |
| 삭제 | `DELETE /api/v1/me/performance-video-links/{performanceVideoLinkId}` | ARTIST(계정 상태 무관) | `204` |

- 모든 요청에 `Authorization: Bearer {accessToken}`이 필요하다(00 §7).
- `/me` 경로의 대상은 토큰의 `sub` 사용자다. 본문에 `artistId`·`userId`를 넣어도 무시한다.
- `artistId`는 `role = ARTIST`인 사용자의 `users.id`다(00 §6). 정규형 UUID(8-4-4-4-12자리, 대소문자 구분 없음)만 받는다. 아니면 `400 INVALID_ARTIST_ID`다(01 §1과 같다). `performanceVideoLinkId`도 같은 형식이고, 아니면 `400 INVALID_PERFORMANCE_VIDEO_LINK_ID`다.
- 본인 목록도 열람 경로로 읽는다(06 §1의 외부 계정 조회와 같다). 화면은 자기 `artistId`를 이미 안다. 본인 전용 조회 경로는 두지 않는다.
- 추가는 한 번에 하나다. 수정과 순서 바꾸기는 없다. 제목을 고치려면 지우고 다시 추가한다.
- 추가는 멱등하지 않다. 응답을 받지 못해 다시 보냈는데 앞 요청이 저장됐으면 `409 PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS`다. 화면은 이 `409`를 받으면 목록을 다시 읽는다(§8).
- 삭제는 다시 보내도 결과가 같다. 없는 ID와 다른 아티스트의 ID도 `204`이고 아무것도 지우지 않는다(11 §4와 같다).
- 성공 응답에 `Location` 헤더는 붙이지 않는다(11과 같다). 응답에 링크(HATEOAS)를 넣지 않는다.

## 2. 추가 요청 본문

```json
{
  "url": "https://youtu.be/dQw4w9WgXcQ?si=abc",
  "title": "2026 대학 축제 라이브"
}
```

| 필드 | 타입 | 필수 | 설명 |
|---|---|---|---|
| `url` | 문자열 | O | 사용자가 넣은 영상 주소 그대로. 서버가 §2.1 규칙으로 해석한다 |
| `title` | 문자열 | O | 영상 제목. 아티스트가 직접 쓴다(§2.2) |

- 두 필드에 숫자·불리언·객체·배열을 보내면 문자열로 바꾸지 않고 Spring 표준 400(`ProblemDetail`)이다(11 §2와 같다).
- 필드가 빠지거나 `null`이면 `400 VALIDATION_ERROR`다.
- 모르는 필드는 무시한다.

### 2.1 주소 해석

서버는 화면 `frontend/src/features/my-page/video-link.js`의 `parseVideoUrl`과 같은 규칙으로 주소를 해석한다. 해석하지 못하면 `400 PERFORMANCE_VIDEO_LINK_URL_INVALID`다.

1. 앞뒤 공백을 지운다. 지우는 글자는 화면의 `trim()`과 같다(ECMAScript의 공백·줄 끝 문자. 탭, 줄바꿈, NBSP, BOM 포함). 지운 뒤 2,048자를 넘으면 해석하지 않는다.
2. RFC 3986 URI로 읽는다. scheme은 `http`·`https`만 받는다(대소문자 무시).
3. 호스트를 소문자로 바꾸고, 맨 앞의 `www.`나 `m.` 하나를 뗀다.
4. 경로를 `/`로 나누고 빈 조각을 뺀다. 조각은 퍼센트 인코딩을 풀지 않은 채로 본다.
5. 아래 표대로 영상 ID와 Vimeo 해시를 뽑는다. 쿼리 값(`v`, `h`)은 같은 이름의 첫 값이고 퍼센트 인코딩을 푼다.

| 호스트(3 뒤) | 플랫폼 | 영상 ID | Vimeo 해시 |
|---|---|---|---|
| `youtu.be` | `YOUTUBE` | 첫 조각 | 없음 |
| `youtube.com`, `youtube-nocookie.com` | `YOUTUBE` | 첫 조각이 `shorts`·`embed`·`live`면 둘째 조각, 아니면 쿼리 `v` | 없음 |
| `vimeo.com` | `VIMEO` | 첫 조각 | 둘째 조각, 없으면 쿼리 `h` |
| `player.vimeo.com`(첫 조각이 `video`) | `VIMEO` | 둘째 조각 | 쿼리 `h` |

6. YouTube 영상 ID는 `^[A-Za-z0-9_-]{11}$`, Vimeo 영상 ID는 `^[0-9]{6,12}$`여야 한다. 표에 없는 호스트이거나 ID가 맞지 않으면 `400 PERFORMANCE_VIDEO_LINK_URL_INVALID`다.
7. Vimeo 해시가 `^[0-9a-f]{6,20}$`가 아니면 해시 없이 저장한다. 오류가 아니다(화면과 같다).
8. 사용자 정보(`user@`), 포트, 조각(`#`), 그 밖의 쿼리(`si`, `t`, `list` 등)는 보지 않고 저장하지 않는다. 원래 주소도 저장하지 않는다(ADR 01 4번).

화면과 다른 점:

- 화면은 WHATWG URL로 읽어 비정상 주소를 고쳐 읽는다. 예: `https:youtu.be/ID`(빗금 없음), 역슬래시, 주소 안의 탭·줄바꿈, 전각 문자 호스트. 서버는 RFC 3986으로 읽어 이런 주소를 `400 PERFORMANCE_VIDEO_LINK_URL_INVALID`로 거절한다. 공유 버튼이나 주소창에서 복사한 주소에는 나오지 않는 모양이다.
- 화면은 경로의 점 조각(`.`, `..`과 그 퍼센트 인코딩 `%2e`·`%2e%2e`·`.%2e`·`%2e.`, 대소문자 무시)을 정리해 읽는다. 예: `https://vimeo.com/123456/../654321`을 화면은 `654321`로 읽는다. 서버는 4의 조각에 점 조각이 하나라도 있으면 `400 PERFORMANCE_VIDEO_LINK_URL_INVALID`로 거절한다. 화면과 다른 영상을 저장하지 않기 위해서다.
- 화면의 `\w`는 ASCII 영문자·숫자·`_`이다. 서버와 DB는 `\w` 대신 같은 집합을 `[A-Za-z0-9_]`로 적는다(YouTube ID는 여기에 `-`를 더한 `[A-Za-z0-9_-]`. DB 정규식의 `\w`는 로캘에 따라 다른 글자를 포함할 수 있다).
- 화면의 플랫폼 값(`youtube`·`vimeo`)과 해시 이름(`hash`)은 응답에서 `YOUTUBE`·`VIMEO`와 `vimeoHash`다(00 §2, §8).

### 2.2 제목

- 05 §2의 문자열 규칙과 같다(`UserText.required`). 앞뒤 공백·보이지 않는 글자를 지운 뒤 유니코드 코드포인트 수로 센다.
- 1~60자다. 보이는 글자가 없거나 61자 이상이면 `400 VALIDATION_ERROR`다. 지운 결과를 저장하고 응답한다.
- 화면 입력 칸(`maxLength={60}`)은 UTF-16 단위로 세므로 서버보다 엄격하다. 그대로 둬도 `400`이 나지 않는다.
- 플랫폼의 실제 영상 제목을 가져오지 않는다. 아티스트가 쓴 제목을 그대로 보여 준다(ADR 01 9번).

## 3. 응답 본문

공연 영상 링크 하나:

```json
{
  "id": "0193b0c2-7d4e-7a10-9f3e-2b6c1d8e4f50",
  "platform": "YOUTUBE",
  "videoId": "dQw4w9WgXcQ",
  "vimeoHash": null,
  "title": "2026 대학 축제 라이브",
  "url": "https://www.youtube.com/watch?v=dQw4w9WgXcQ"
}
```

| 필드 | 타입 | 설명 |
|---|---|---|
| `id` | 문자열(UUID) | 서버가 만든 공연 영상 링크 ID. 삭제 경로의 `performanceVideoLinkId`다 |
| `platform` | 문자열 | `YOUTUBE` 또는 `VIMEO`. v1 안에서 값이 늘 수 있다(00 §3) |
| `videoId` | 문자열 | 플랫폼의 영상 ID |
| `vimeoHash` | 문자열 \| `null` | 일부 공개 Vimeo 영상의 해시 |
| `title` | 문자열 | 아티스트가 쓴 제목(§2.2로 정리한 값). 일반 텍스트다. 화면은 HTML로 해석하지 않는다 |
| `url` | 문자열 | 서버가 만든 원래 사이트 주소(아래) |

불변식:

- `platform = YOUTUBE` ⇒ `vimeoHash = null`.
- `url`은 저장 값으로 만든다. `YOUTUBE`는 `https://www.youtube.com/watch?v={videoId}`, `VIMEO`는 `https://vimeo.com/{videoId}`이고 해시가 있으면 `https://vimeo.com/{videoId}/{vimeoHash}`다. 사용자가 보낸 주소의 쿼리(`si` 등)는 들어가지 않는다.
- `url`의 호스트는 `www.youtube.com`·`vimeo.com` 둘뿐이다. 화면은 06의 `safe-link.js`처럼 허용 호스트를 한 번 더 확인한다.

목록:

```json
{
  "items": [ /* 공연 영상 링크 0~10개 */ ]
}
```

- 최근에 추가한 것이 앞이다(등록 번호 `seq` 내림차순). 화면이 새 항목을 맨 앞에 넣는 순서와 같다. 등록 번호는 DB가 아티스트별 잠금 안에서 매기므로 나중에 저장된 링크가 앞이다. 추가 시각(`created_at`)은 트랜잭션 시작 시각이라, 같은 아티스트의 추가 두 건이 겹치면 먼저 시작해 나중에 저장된 링크의 시각이 더 이르다. 그래서 순서에 쓰지 않는다(PR #420 Codex 지적).
- 없으면 `items: []`다.
- 많아야 10개라 페이지네이션은 없다(§5.1, 00 §5).
- 본인과 EVENT_PARTNER에게 같은 본문을 준다. 호출자에 따라 필드를 바꾸지 않는다.
- 링크 항목에 필드가 더해질 수 있다(예: NSU-239가 재생기를 넣으면 어린이용 여부). 있는 필드의 이름·타입·뜻은 v1 안에서 바꾸지 않는다. 화면은 모르는 필드를 무시한다.

## 4. 응답 상태와 오류

오류 본문은 ADR-007의 `{code, message}`다. `VALIDATION_ERROR`는 어느 필드가 틀렸는지 알려 주지 않는다(ADR-007 §4.2). 새 `code`는 다섯 개다.

| `code` | HTTP | 뜻 |
|---|---|---|
| `INVALID_PERFORMANCE_VIDEO_LINK_ID` | 400 | `performanceVideoLinkId`가 정규형 UUID가 아니다(00 §8 `INVALID_{대상}`) |
| `PERFORMANCE_VIDEO_LINK_URL_INVALID` | 400 | `url`이 받는 YouTube·Vimeo 영상 주소가 아니다(§2.1) |
| `PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS` | 409 | 같은 영상(플랫폼과 영상 ID가 같음)을 이미 등록했다. Vimeo 해시만 다른 주소도 같은 영상이다 |
| `PERFORMANCE_VIDEO_LINK_LIMIT_EXCEEDED` | 409 | 이미 10개를 등록했다(§5.1) |
| `PERFORMANCE_VIDEO_LINK_BUSY` | 503 | 잠금을 3초 안에 잡지 못했다(§5.2). `Retry-After`는 붙이지 않는다 |

### 4.1 목록 조회

| 상황 | HTTP | `code` |
|---|---|---|
| 토큰 없음·만료·서명 오류 | 401 | `AUTHENTICATION_REQUIRED` |
| `artistId`가 정규형 UUID가 아님 | 400 | `INVALID_ARTIST_ID` |
| ARTIST가 다른 아티스트의 목록을 부름 | 403 | `ACCESS_DENIED` |
| 대상이 없음, ARTIST가 아님, `ACTIVE`가 아님(EVENT_PARTNER가 부를 때) | 404 | `ARTIST_NOT_FOUND` |
| 서버 오류 | 500 | `INTERNAL_SERVER_ERROR` |

검사 순서는 `401` → `400` → `403` → `404` → `200`이다. 09 §4.2·01 §3과 같은 접근 규칙(`ArtistReadAccess`)이다.

- 여러 역할이 부르므로 URL 규칙으로 역할을 거르지 않는다.
- `403`은 대상을 조회하기 전에 정한다. 다른 아티스트가 있는지 드러내지 않는다.
- 본인 ARTIST는 계정 상태와 관계없이 자기 목록을 본다(09 §4.2와 같다).
- 대상 확인과 목록 조회는 다른 문장이다. 그 사이 대상이 탈퇴하면 트리거가 행을 지워 `items: []`가 될 수 있다. 정지되면 확인 시점의 목록이 한 번 보일 수 있다. 둘 다 받아들인 위험이다. 빈 목록은 아무것도 드러내지 않고, 정지 직전의 공개 범위와 같은 값이기 때문이다.
- 조회는 요청 한도를 쓰지 않고 시연 서버 검사를 받지 않는다.

### 4.2 추가

| 상황 | HTTP | `code` |
|---|---|---|
| 토큰 없음·만료·서명 오류 | 401 | `AUTHENTICATION_REQUIRED` |
| 시연 서버(`DEMO`)에서 허용 목록 밖 계정 | 403 | `DEMO_WRITE_NOT_ALLOWED` |
| EVENT_PARTNER가 부름 | 403 | `ACCESS_DENIED` |
| JSON 문법 오류, 필드 타입으로 바꿀 수 없는 값 | 400 | 없음. Spring 표준 `ProblemDetail`(ADR-007 §4.4) |
| 계정의 요청 한도를 넘음(§4.4). `Retry-After`를 붙인다 | 429 | `TOO_MANY_REQUESTS` |
| 계정이 `ACTIVE`가 아님(`SUSPENDED`, 아래의 `WITHDRAWN`) | 403 | `ACCESS_DENIED` |
| `url`·`title`이 빠지거나 `null`, 제목 규칙 위반(§2.2) | 400 | `VALIDATION_ERROR` |
| 받는 영상 주소가 아님(§2.1) | 400 | `PERFORMANCE_VIDEO_LINK_URL_INVALID` |
| 같은 영상을 이미 등록함 | 409 | `PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS` |
| 이미 10개를 등록함 | 409 | `PERFORMANCE_VIDEO_LINK_LIMIT_EXCEEDED` |
| 잠금 하나를 3초 안에 잡지 못함. 아무것도 바뀌지 않는다 | 503 | `PERFORMANCE_VIDEO_LINK_BUSY` |
| 서버 오류 | 500 | `INTERNAL_SERVER_ERROR` |

검사 순서: `401` → `403 DEMO_WRITE_NOT_ALLOWED` → `403 ACCESS_DENIED`(역할) → `400`(JSON 문법·타입, `ProblemDetail`) → `429` → `403 ACCESS_DENIED`(계정 상태) → `400 VALIDATION_ERROR` → `400 PERFORMANCE_VIDEO_LINK_URL_INVALID` → `409 PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS` → `409 PERFORMANCE_VIDEO_LINK_LIMIT_EXCEEDED` → `201`. 잠금을 잡는 곳(계정 상태 확인, 아티스트별 잠금, 저장 문장)에서 3초를 넘으면 그 자리에서 `503 PERFORMANCE_VIDEO_LINK_BUSY`다.

### 4.3 삭제

| 상황 | HTTP | `code` |
|---|---|---|
| 토큰 없음·만료·서명 오류 | 401 | `AUTHENTICATION_REQUIRED` |
| 시연 서버(`DEMO`)에서 허용 목록 밖 계정 | 403 | `DEMO_WRITE_NOT_ALLOWED` |
| EVENT_PARTNER가 부름 | 403 | `ACCESS_DENIED` |
| 계정의 요청 한도를 넘음 | 429 | `TOO_MANY_REQUESTS` |
| `performanceVideoLinkId`가 정규형 UUID가 아님 | 400 | `INVALID_PERFORMANCE_VIDEO_LINK_ID` |
| 지울 행이나 요청한 계정의 `users` 행이 다른 트랜잭션에 3초 넘게 잡혀 있음(없는 ID여도 같다) | 503 | `PERFORMANCE_VIDEO_LINK_BUSY` |
| 지움. 없는 ID, 다른 아티스트의 ID도 같다 | 204 | 없음 |

검사 순서: `401` → `403 DEMO_WRITE_NOT_ALLOWED` → `403 ACCESS_DENIED`(역할) → `429` → `400 INVALID_PERFORMANCE_VIDEO_LINK_ID` → `204`.

### 4.4 순서의 이유

- 역할은 `SecurityConfig`의 URL 규칙이 본문을 읽기 전에 막는다. EVENT_PARTNER가 깨진 JSON을 보내도 `403`이다. 컨트롤러의 `@PreAuthorize`는 두 번째 방어선이다(09 §4.1, 11 §4와 같다).
- 계정 상태는 본문 검증보다 먼저다(09 §4.1과 같다). 정지된 아티스트가 틀린 본문을 보내도 `403`이다.
- 중복이 상한보다 먼저다. 10번째 링크를 추가한 응답을 받지 못해 다시 보낸 요청이 "10개 초과"가 아니라 "이미 등록함"을 받게 하기 위해서다. 화면은 이 응답으로 앞 요청이 저장된 것을 안다.
- 다른 아티스트의 링크는 없는 링크와 같은 응답(`204`)이다. 다른 사람의 링크 ID가 있는지 드러내지 않는다.
- 삭제와 조회는 계정 상태를 보지 않는다. 정보주체가 자기 정보를 지우는 요구(개인정보보호법 §36)를 막지 않기 위해서다(09 §4.1과 같다).
- 시연 서버 검사(00 §8)는 인증 바로 다음이고 전역 필터(`DemoWriteFilter`)가 한다.
- 추가·삭제는 계정별 요청 한도 "공연 영상 링크"(`PERFORMANCE_VIDEO_LINK`)를 함께 쓴다([ADR user_request_limit/00](../adr/user_request_limit/00_per_account_request_limits.md)). 연달아 20건, 그 뒤 30초마다 1건이다. 숫자는 설정값이다. 근거는 ADR 01 8번이다.
  - 한도 확인은 컨트롤러 메서드가 불리기 직전이다(00 §8). `429`보다 앞의 거절은 한도를 쓰지 않는다. `400 INVALID_PERFORMANCE_VIDEO_LINK_ID`, 계정 상태 `403`, 본문 `400`, `409`, `503`은 1회를 쓴다. `429`로 거절된 요청은 세지 않는다.
  - Redis를 쓸 수 없으면 서버 메모리로 센다(`MEMORY_FALLBACK`). 이 한도 때문에 `503`이 나지는 않는다.

탈퇴한 계정(`WITHDRAWN`):

- 탈퇴가 커밋된 뒤 시작한 요청은 추가·삭제·조회 모두 인증 단계에서 `401`이다([ADR authentication/02](../adr/authentication/02_account_withdrawal.md) D3).
- `403 ACCESS_DENIED`(계정 상태)는 인증을 통과한 뒤 `users` 행 잠금에서 탈퇴를 본 추가다. 탈퇴와 겹친 요청(§5.3)이 여기에 해당한다.

## 5. 저장과 동시성

### 5.1 저장

- 저장은 `performance_video_links` 테이블이고 한 행이 링크 하나다(마이그레이션 `V41`). `artist_id`가 `users.id`를 참조한다(FK에 `ON DELETE` 없음). 칸은 ID, 등록 번호(`seq`, 응답에 없음), 아티스트, 플랫폼, 영상 ID, Vimeo 해시, 제목, 추가 시각이다. 원래 주소는 저장하지 않는다.
- DB가 지키는 것:
  - 모든 칸의 `NOT NULL`(Vimeo 해시 빼고)
  - 플랫폼 2개, 플랫폼별 영상 ID 형식, 해시는 `VIMEO`에만 있고 형식이 맞음(`CHECK`)
  - 제목이 보이는 글자를 담음(`CHECK`, 11 §5.1과 같은 식), 60자 이하(`VARCHAR(60)`)
  - 같은 아티스트의 같은 영상은 하나(`UNIQUE (artist_id, platform, video_id)`)
  - 새 행은 `ACTIVE` ARTIST에게만 들어가고, 아티스트당 10개까지다(`BEFORE INSERT` 트리거, §5.3). 트리거가 아티스트별 잠금을 잡은 뒤 세고, 등록 번호를 매긴다(넣은 값은 덮어씀, ADR 01 15번). 세기가 잠금 뒤의 새 스냅숏에 기대므로 `READ COMMITTED`가 아닌 트랜잭션의 추가는 거절한다(11 §5.1과 같다). 그래서 앱의 추가와 삭제 트랜잭션은 격리 수준을 DB 기본값에 맡기지 않고 `READ COMMITTED`를 지정한다(18 §6.2와 같다). DB 기본값이 `REPEATABLE READ`여도 추가는 거절되지 않고, 같은 링크를 겹쳐 지운 뒤쪽 삭제는 `40001`이 아니라 `204`다
  - 행의 `id`·아티스트·플랫폼·영상 ID·등록 번호·추가 시각을 바꾸는 UPDATE는 거절한다(고정 트리거, ADR 01 15번). 영상을 바꾸려면 지우고 다시 넣는다. 지운 링크 기록은 지운 시각만, 신고 처리 기록은 어느 칸도 바꿀 수 없다
  - 행이 지워지면 그 링크의 `id`, 소유 아티스트, 플랫폼·영상 ID, 등록 번호(DB가 매기는 `seq`), 지운 시각을 `performance_video_link_deletions`에 남긴다(`AFTER DELETE` 트리거, 기본키 `(id, artist_id)`). 본인 삭제, runbook 신고 처리, 탈퇴 트리거, 운영자 SQL 모두 같다. 기록에 제목은 없다. 이 기록은 잘못 지운 링크의 문의 확인에 쓰고, 이 표만 백업에서 되돌리는 후속 절차가 백업 뒤에 지운 링크를 빼는 근거로 둔다(표 복원 절차는 이 계약 범위 밖, ADR 01 15번). 잘못 지운 링크는 그 아티스트 본인이 문의하면 운영자가 기록을 확인하고, 아티스트가 앱으로 다시 넣는다(runbook "공연 영상 링크 문의 처리", ADR 01 16번). 사고로 행이 사라진 동안의 삭제는 트리거가 돌지 않으므로, 앱의 삭제가 0행이고 그 `id`의 행이 표에 없으면 앱이 같은 트랜잭션에서 그 `id`와 요청한 아티스트를 기록한다(플랫폼·영상 ID·등록 번호는 비어 있다. 같은 `id`·아티스트의 기록이 있으면 지운 시각을 기존 시각과 이번 시각 중 늦은 쪽으로 바꾸고, 다른 아티스트의 기록은 건드리지 않는다). 그래서 다른 아티스트의 삭제 요청은 소유자의 기록을 대신하거나 바꾸지 못한다. 요청한 아티스트가 탈퇴했으면 기록하지 않는다(삭제는 링크 표보다 먼저 `users` 행을 `FOR SHARE`로 잡는다). 응답은 그대로 `204`다. 기록은 35일 동안 두고, 기록을 쓴 트랜잭션이 커밋할 때 35일보다 오래된 기록을 지운다(지연 제약 트리거, 잠긴 기록은 건너뜀). 탈퇴하면 그 아티스트의 기록을 지운다(`artist_id` 색인으로 찾는다). 두 기록 표에 쓴 트랜잭션은 시작 뒤 1시간이 지나 커밋하면 DB가 커밋을 거절하고 전체를 롤백한다(지연 제약 트리거). 링크 추가 트랜잭션은 같은 장치로 1분이다. 이 장치는 `transaction_timeout`을 바꾸지 않는다(ADR 01 15번)
  - runbook으로 신고를 처리할 때는 신고 처리 SQL 한 문장이 지울 대상(플랫폼, 영상 ID, 사칭이면 대상 아티스트)을 `performance_video_link_takedowns`에 기록하고(영상 ID는 링크 표와 같은 형식 `CHECK`), 같은 트랜잭션에서 그 기록의 조건으로 링크를 지운다. 확인도 기록 ID로 건다. 이 기록은 문의 확인과 후속 표 복원의 제외 근거다. 사고로 행이 사라진 동안 지운 줄이 0개여도 기록은 남는다. 신고 처리 SQL은 대상 아티스트의 `users` 행, 링크 표, 기록 표 순으로 잠가 앱 삭제·탈퇴와 잠금 순서가 같다. 대상 ID가 아티스트가 아니거나, 없는 계정이거나, 이미 탈퇴했으면 기록하지 않는다(0줄, runbook은 "대상 재확인" 또는 "대상 탈퇴"). 기록은 35일 뒤, 또는 대상 아티스트가 탈퇴하면 지운다(ADR 01 15번)
- 서버만 지키는 것: 주소 해석(§2.1), 제목의 보이지 않는 글자 규칙(§2.2), 중복 확인을 상한보다 먼저 하는 순서(§4.4).
- 상한 10개는 화면(`MAX_VIDEOS`)과 같다. 모든 작성 경로(API, 운영자 SQL)에 같아서 목록 응답이 10개를 넘지 않는다. 페이지네이션을 두지 않는 근거다.
- 추가는 한 트랜잭션에서 차례로 다음을 한다.
  1. `SET LOCAL lock_timeout = '3s'`
  2. `ArtistWriteAccess.require(me)`: `users` 행을 `FOR SHARE`로 잠그며 `ACTIVE` ARTIST인지 확인한다
  3. 본문 검증(§2)
  4. 아티스트별 잠금: `SELECT pg_advisory_xact_lock(hashtextextended('performance_video_links:' || :me, 0))`
  5. 같은 영상이 있는지 읽는다. 있으면 `409 PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS`
  6. `INSERT`. 트리거가 상한을 넘으면 SQLState `23514`·제약 이름 `ck_performance_video_links_limit`으로 거절하고, 서버는 `409 PERFORMANCE_VIDEO_LINK_LIMIT_EXCEEDED`로 바꾼다. 유일 제약 위반(`23505`, `uq_performance_video_links_video`)은 5를 지나친 경우의 마지막 방어선이고 `409 PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS`다
- 삭제는 1 다음에 요청한 계정의 `users` 행을 `FOR SHARE`로 잡고(지울 행이 있든 없든), `DELETE … WHERE id = :performanceVideoLinkId AND artist_id = :me`를 한다. 잠금 순서를 추가·탈퇴·신고 처리와 같게(`users` → 링크 표 → 기록 표) 맞추고, 탈퇴와 겹친 0행 삭제의 기록 여부를 정하기 위해서다(ADR 01 15번). 아티스트별 잠금은 잡지 않는다. 지우기는 개수를 늘리지 않기 때문이다. `users` 행이나 지울 행을 3초 안에 잡지 못하면 `503 PERFORMANCE_VIDEO_LINK_BUSY`다(§4.3).
- ID는 서버가 UUIDv7로 만든다(`UuidV7Generator`). 추가 시각은 서버 시각이다.

### 5.2 잠금과 동시성

- 잠금 순서는 모든 추가에서 `users` → 아티스트별 잠금 → `performance_video_links`다. 운영자 SQL의 INSERT도 트리거가 같은 순서로 잡는다. 탈퇴는 `users` → `performance_video_links`이고 아티스트별 잠금을 잡지 않는다. 방향이 같아 교착이 없다.
- 잠금 하나를 3초까지 기다린다. 보장하는 것은 잠금 획득 시도 하나당 3초다(09 §5와 같다). 넘으면(SQLState `55P03`) `503 PERFORMANCE_VIDEO_LINK_BUSY`이고 아무것도 바뀌지 않는다. 교착으로 끊겨도(`40P01`) 같다. 다른 DB 오류는 `500`이다.

| 동시에 일어난 일 | 결과 |
|---|---|
| 9개인 아티스트의 두 추가 | 아티스트별 잠금으로 차례로 진행한다. 하나는 `201`(10개), 다른 하나는 `409 PERFORMANCE_VIDEO_LINK_LIMIT_EXCEEDED`다. 11개가 되지 않는다 |
| 같은 영상의 두 추가 | 하나는 `201`, 다른 하나는 앞 요청이 커밋된 뒤 5에서 보고 `409 PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS`다. 앞 요청이 롤백되면 뒤 요청이 저장된다 |
| 10개일 때 삭제와 추가 | 삭제는 아티스트별 잠금을 잡지 않는다. 추가가 셀 때 삭제가 커밋되지 않았으면 `409`다. 화면은 삭제 응답을 받은 뒤 추가한다(§8) |
| 같은 링크의 두 삭제 | 둘 다 `204`다 |
| 추가와 정지 | 정지가 먼저 `users` 행을 잡으면 추가가 기다린 뒤 `403`이다. 추가가 먼저 잡으면 정지 UPDATE가 추가의 커밋을 기다린다. 저장은 남고, EVENT_PARTNER에게는 `404`로 보이지 않는다 |
| 추가·삭제와 탈퇴 | §5.3. 어느 순서든 탈퇴한 사용자의 행은 남지 않는다 |
| 운영자 삭제(runbook)와 본인 삭제 | 같은 행이면 나중 문장이 0행을 지운다. 둘 다 끝난다 |
| 저장 중의 조회 | 커밋된 값만 본다 |

### 5.3 탈퇴할 때 파기

- 탈퇴하면 링크를 즉시 지운다(NSU-167 D2). `users.status`가 `WITHDRAWN`으로 바뀌는 UPDATE의 같은 트랜잭션에서 DB 트리거가 그 사용자의 행을 지운다(V11 아티스트 프로필, V25 재생 기록, V29 프로필 이미지와 같은 방식, ADR 01 7번). 탈퇴 코드(NSU-167)는 따로 부르지 않는다.
- 트리거는 `READ COMMITTED`가 아닌 탈퇴 트랜잭션에서 예외를 던져 탈퇴를 롤백한다. `REPEATABLE READ`에서는 탈퇴 스냅숏 뒤에 커밋된 링크를 보지 못해 남길 수 있기 때문이다.
- "탈퇴한 사용자의 링크가 남지 않는다"는 두 장치가 함께 지킨다.
  - 삽입 가드(§5.1의 `BEFORE INSERT` 트리거): 같은 트랜잭션에서 `users` 행을 `FOR SHARE`로 잠그고 `ACTIVE` ARTIST가 아니면 거절한다(SQLState `23514`). API는 `ArtistWriteAccess`가 먼저 같은 행을 잠그므로 트리거가 기다리지 않는다.
  - 탈퇴 트리거: 상태 UPDATE가 `users` 행을 잡은 뒤 같은 트랜잭션에서 지운다.
- 그래서 추가와 탈퇴가 겹쳐도 행이 남지 않는다. 추가가 먼저 `users` 행을 잡으면 탈퇴 UPDATE가 추가의 커밋을 기다리고, 트리거의 `DELETE`가 커밋된 행을 지운다. 탈퇴가 먼저 잡으면 추가가 탈퇴의 커밋을 기다린 뒤 `403`이다.
- 정지(`SUSPENDED`)는 지우지 않는다. EVENT_PARTNER에게 `404`로 보이지 않고, 본인은 보고 지울 수 있다(09 §4와 같다).
- 같은 트리거가 그 사용자의 지운 링크 기록(`performance_video_link_deletions`)과 그 사용자를 대상으로 한 신고 처리 기록(`performance_video_link_takedowns`, §5.1)도 지운다.
- 이 표는 NSU-167의 파기 표(authentication/02 D4)에 행을 더해야 한다. 이 PR은 그 문서를 고치지 않고 담당자에게 요청한다(ADR 01 "남은 일").

## 6. 로그와 개인정보

- 제목과 주소는 아티스트가 넣은 값이다. 로그에 남기지 않는다. 장치는 새로 만들지 않고 09 §6과 같은 장치(로그 ADR `logging/00` Decision 7·8)를 쓴다. 이 모듈의 로그 문장은 잠금 대기 초과·교착 WARN 둘이다. API의 WARN은 아티스트 ID와 SQLState만, 기록 예약 정리의 WARN은 SQLState만 남긴다. runbook SQL은 영상 ID와 대상 회원 번호를 `\prompt`로 받아 `\bind` 매개변수로 넘기고, 형식을 먼저 확인해 변환·제약 오류 문구에도 값이 실리지 않게 한다(ADR 01 13번). 외부 계정 절도 같다. 검증은 실제 출력 바이트로 한다(§9 "운영 관측").
- 응답은 이메일·휴대폰을 담지 않는다.
- 서버는 YouTube·Vimeo를 부르지 않는다. 그래서 YouTube API Data가 생기지 않고, 외부 계정 ADR 14번의 30일 보관 제한이 걸리지 않는다(ADR 01 9번).
- 공연 영상 링크는 표시 전용이다. 추천·Trust Profile·AI 입력에 쓰지 않는다. 모듈 밖 운영 코드가 이 표와 패키지 이름을 쓰면 실패하는 테스트로 강제한다(ADR 01 10번, §9 "표시 전용").
- 처리방침(NSU-165)의 수집 항목에 공연 영상 링크(플랫폼, 영상 ID, 제목)를 더한다. 보관 기간은 "회원이 지우거나 탈퇴할 때까지"다. 신고 처리 기록(대상 아티스트의 회원 번호, 플랫폼, 영상 ID, 기록 시각)과 지운 링크 기록(회원 번호, 지운 링크의 ID, 플랫폼, 영상 ID, 지운 시각)도 더한다. 보관 기간은 35일이고 그 회원이 탈퇴하면 바로 지운다. 뒤따르는 삭제·신고가 없어도 서버의 예약 정리가 1시간마다 35일보다 오래된 기록을 지운다(ADR 01 15번). 앱만 이전 버전으로 되돌린 동안에는 운영자가 runbook으로 하루 한 번 34일보다 오래된 기록을 지운다. 실사용자에게 열기 전에 끝낸다(ADR 01 "남은 일").
- 이 표만 백업에서 되돌리는 절차는 이 계약 범위 밖이다(후속 문서, ADR 01 15번 "표 복원 절차는 후속 문서로"). 그 전에 표가 망가지면 데이터베이스 전체를 RDS 스냅샷이나 시점 복원으로 되돌리고, 다른 표와 같이 ADR demo_environment/02 "백업과 복구"를 따른다. 잘못된 `DELETE`로 지운 링크는 한꺼번에 되살리지 않고, 아티스트 본인의 문의가 오면 기록을 확인해 다시 넣게 한다(ADR 01 16번). 지운 링크 기록은 이 문의 확인에 쓰고, 후속 표 복원 절차가 백업 뒤에 지운 링크를 빼는 근거로 둔다. 기록은 링크 `id`, 소유 아티스트, 플랫폼·영상 ID, 지운 시각만 담고 제목은 담지 않는다.

## 7. 예시

추가(YouTube 공유 주소, 추적 쿼리 `si`는 버림):

```http
POST /api/v1/me/performance-video-links
Authorization: Bearer {accessToken}
Content-Type: application/json

{"url": "  https://youtu.be/dQw4w9WgXcQ?si=Xy12  ", "title": "  2026 대학 축제 라이브 "}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json

{
  "id": "0193b0c2-7d4e-7a10-9f3e-2b6c1d8e4f50",
  "platform": "YOUTUBE",
  "videoId": "dQw4w9WgXcQ",
  "vimeoHash": null,
  "title": "2026 대학 축제 라이브",
  "url": "https://www.youtube.com/watch?v=dQw4w9WgXcQ"
}
```

추가(일부 공개 Vimeo):

```json
{"url": "https://vimeo.com/123456789/abcdef1234", "title": "단독 공연 하이라이트"}
```

```json
{
  "id": "0193b0c3-1a2b-7c3d-8e4f-5a6b7c8d9e0f",
  "platform": "VIMEO",
  "videoId": "123456789",
  "vimeoHash": "abcdef1234",
  "title": "단독 공연 하이라이트",
  "url": "https://vimeo.com/123456789/abcdef1234"
}
```

거절:

| 보낸 `url` | 결과 |
|---|---|
| `https://www.instagram.com/p/abc/` | `400 PERFORMANCE_VIDEO_LINK_URL_INVALID`(받지 않는 호스트) |
| `https://www.youtube.com/watch?v=short` | `400 PERFORMANCE_VIDEO_LINK_URL_INVALID`(ID 형식) |
| `javascript:alert(1)` | `400 PERFORMANCE_VIDEO_LINK_URL_INVALID`(scheme) |
| `https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=30s`(이미 등록함) | `409 PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS` |

목록(EVENT_PARTNER가 부름):

```http
GET /api/v1/artists/0192f3a4-0000-7000-8000-000000000001/performance-video-links
Authorization: Bearer {accessToken}
```

```json
{
  "items": [
    {
      "id": "0193b0c3-1a2b-7c3d-8e4f-5a6b7c8d9e0f",
      "platform": "VIMEO",
      "videoId": "123456789",
      "vimeoHash": "abcdef1234",
      "title": "단독 공연 하이라이트",
      "url": "https://vimeo.com/123456789/abcdef1234"
    },
    {
      "id": "0193b0c2-7d4e-7a10-9f3e-2b6c1d8e4f50",
      "platform": "YOUTUBE",
      "videoId": "dQw4w9WgXcQ",
      "vimeoHash": null,
      "title": "2026 대학 축제 라이브",
      "url": "https://www.youtube.com/watch?v=dQw4w9WgXcQ"
    }
  ]
}
```

## 8. 화면이 바꿀 것

프론트 코드는 이성범 님이 고친다. 요청 초안은 설계 세션이 지휘 세션에 넘긴다.

- 서버 모드(`VITE_AUTH_API=server`)에서만 이 API를 쓴다. 체험(demo) 모드는 서버와 토큰이 없으므로 지금처럼 브라우저 저장을 쓴다. 재생기를 걷어내고 링크만 두는 것은 두 모드가 같다. 체험 모드의 브라우저 항목에는 `url`이 없으므로, 화면이 항목을 읽을 때 `platform`·`videoId`·`hash`로 §3 불변식의 정규 주소를 만든다. 브라우저 항목의 `platform`은 `parseVideoUrl`이 저장한 소문자 값이다(`youtube` → `https://www.youtube.com/watch?v={videoId}`, `vimeo` → `https://vimeo.com/{videoId}`, 해시가 있으면 `https://vimeo.com/{videoId}/{hash}`). 기존 소문자 항목을 다시 읽었을 때 두 주소가 만들어지는지 화면 테스트로 확인한다.
- 서버 모드의 마이페이지 "공연 영상"(`video-links.jsx`)은 브라우저 저장(`profile.videos`) 대신 이 API를 쓴다. 브라우저에 남은 옛 목록은 옮기지 않는다(공개 전 시험 데이터, ADR 01 Excluded).
- 목록은 `GET /api/v1/artists/{내 artistId}/performance-video-links`로 읽고, 서버 순서 그대로 그린다.
- 추가는 사용자가 넣은 주소를 그대로 `url`에 보낸다. 화면의 `parseVideoUrl` 검사는 빠른 안내로 남겨도 된다. 서버가 `400 PERFORMANCE_VIDEO_LINK_URL_INVALID`를 주면 지금의 주소 오류 문구를 보여 준다.
- `409 PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS`는 "이미 등록한 영상이에요.", `409 PERFORMANCE_VIDEO_LINK_LIMIT_EXCEEDED`는 "영상은 10개까지 등록할 수 있어요."를 보여 주고 목록을 다시 읽는다.
- 삭제는 응답(`204`)을 받은 뒤 목록에서 뺀다. 삭제가 끝나기 전에 같은 화면에서 추가를 보내지 않는다(§5.2 표 3행).
- 응답의 `platform`은 대문자(`YOUTUBE`·`VIMEO`), 해시는 `vimeoHash`, ID는 `id`(서버 UUID)다. `PLATFORM_LABEL`이 쓰는 키를 맞춘다. `embedUrl`은 재생기와 함께 지운다.
- `429`는 `Retry-After`초 뒤에 다시 시도하게 하고, `503 PERFORMANCE_VIDEO_LINK_BUSY`는 잠시 뒤 다시 시도하게 한다.
- 링크를 열 때는 `url`을 06의 `safe-link.js`와 같은 방식(https, 허용 호스트 `www.youtube.com`·`vimeo.com`)으로 한 번 더 거른다.
- 항목은 `title`과 `url`만으로 그린다. `platform`이 모르는 값이어도 깨지지 않는다(아이콘만 기본 모양으로 둔다). `url`은 허용 호스트를 확인한 뒤에만 연다.
- 재생기(iframe)를 넣지 않는다. 마이페이지 "공연 영상"의 지금 재생기를 걷어내고, 항목을 누르면 `url`을 새 탭(`target="_blank"`, `rel="noopener noreferrer"`)으로 연다(ADR 01 3번, 2026-12-10 사용자 결정). 화면 안 재생은 NSU-239가 다룬다.

## 9. 테스트 기준

| 묶음 | 기준 |
|---|---|
| 주소 해석 | 화면 `video-link.test.js`의 사례를 서버 단위 테스트에 그대로 옮겨 같은 결과(플랫폼, 영상 ID, 해시)를 낸다. 다음 사례도 넣는다: `youtu.be`(쿼리 `si` 포함), `m.youtube.com/watch?v=`(`&t=` 포함), `youtube.com/shorts/`·`/embed/`·`/live/`, `youtube-nocookie.com/embed/`, `vimeo.com/{id}`, `vimeo.com/{id}/{hash}`, `vimeo.com/{id}?h=`, `player.vimeo.com/video/{id}?h=`, 경로 없는 `youtube.com/?v=`, 틀린 해시는 해시 없이 받음, 앞뒤 공백·NBSP. 거절: 다른 호스트(`music.youtube.com` 포함), `ftp:`·`javascript:` scheme, 10자·12자 YouTube ID, 5자·13자 Vimeo ID, `%`가 든 ID, 2,049자 주소, `https:youtu.be/ID`, 경로 없는 `youtube.com`(`500`이 아니라 `400`), 점 조각(`vimeo.com/123456/../654321`, `%2E%2E` 포함) |
| 정규 주소 | 응답 `url`은 §3 불변식의 세 모양뿐이고 보낸 쿼리(`si`, `t`)가 없다 |
| 제목 | 60자는 통과, 61자는 `VALIDATION_ERROR`. 앞뒤 공백은 지워 저장된다. 공백만·폭 없는 공백만·빠짐·`null`은 `VALIDATION_ERROR`. 이모지 60개는 통과. NUL 문자는 `VALIDATION_ERROR` |
| 형식 오류 | 깨진 JSON, `url`·`title` 자리의 숫자·불리언·객체는 Spring 표준 400(`ProblemDetail`)이고 행을 만들지 않는다 |
| 추가와 조회 | `201` 본문과 이어서 한 조회의 값이 같다. 최근 추가가 앞이다. 같은 아티스트의 추가 두 건이 겹쳐 먼저 시작한 트랜잭션이 잠금을 나중에 얻어 저장하면, 그 링크가 목록 앞이다(두 연결 시험). 없으면 `items: []`. 키가 모두 있다(`vimeoHash: null` 포함) |
| 중복과 상한 | 같은 영상(`youtu.be`와 `watch?v=` 주소, Vimeo 해시만 다른 주소)은 `409 PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS`. 10개 다음 추가는 `409 PERFORMANCE_VIDEO_LINK_LIMIT_EXCEEDED`. 10개일 때 이미 있는 영상을 보내면 `ALREADY_EXISTS`(중복이 먼저). 다른 아티스트의 같은 영상은 `201` |
| 동시성 | 두 연결 테스트: 9개에서 동시 추가 두 개는 `201` 하나와 `LIMIT_EXCEEDED` 하나이고 10개다. 같은 영상 동시 추가는 `201` 하나와 `ALREADY_EXISTS` 하나. 앞 트랜잭션이 아티스트별 잠금을 3초 넘게 쥐면 `503 PERFORMANCE_VIDEO_LINK_BUSY`이고 행이 없다. DB 기본 격리 수준을 `REPEATABLE READ`로 바꾼 뒤에도 추가는 `201`이고, 다른 트랜잭션이 같은 링크를 지우고 커밋하기 전에 보낸 삭제는 그 커밋 뒤 `204`다 |
| 삭제 | 자기 링크는 지워진다. 없는 ID와 다른 아티스트의 ID는 `204`이고 다른 아티스트의 행이 그대로다. 축약형 UUID는 `400 INVALID_PERFORMANCE_VIDEO_LINK_ID` |
| 접근 | EVENT_PARTNER는 `ACTIVE` ARTIST의 목록을 본다. 대상이 `SUSPENDED`·`WITHDRAWN`·EVENT_PARTNER·없음이면 `404 ARTIST_NOT_FOUND`. ARTIST가 남의 목록을 부르면 `403`(대상이 없어도 `403`). 본인은 `SUSPENDED`여도 자기 목록을 본다. EVENT_PARTNER의 추가·삭제는 `403`(깨진 JSON도 `403`). 축약형 `artistId`는 `400 INVALID_ARTIST_ID` |
| 계정 상태 | `SUSPENDED` 아티스트의 추가는 `403`(틀린 본문도 `403`), 삭제는 `204`. 탈퇴가 커밋된 뒤 그 계정의 토큰으로 보낸 추가·삭제·본인 조회는 `401`(§4.4) |
| 탈퇴와 트리거 | 상태를 `WITHDRAWN`으로 바꾸면 같은 트랜잭션에서 그 아티스트의 행만 지워진다. `REPEATABLE READ`의 탈퇴는 예외로 롤백된다. 추가 트랜잭션이 `users`를 잡은 동안 탈퇴 UPDATE는 기다리고, 추가 커밋 뒤 트리거가 새 행을 지운다. 탈퇴가 먼저 커밋되면 추가는 `403`이다. 운영자 직접 INSERT도 탈퇴·정지 계정과 EVENT_PARTNER에게는 `23514`로 거절된다. `REPEATABLE READ`의 INSERT는 거절된다. `artist_id`를 바꾸는 UPDATE는 거절된다. 같은 이름의 임시 표(`users`·`performance_video_links`)를 만든 연결에서도 실제 표에 적용된다(V11·V29와 같은 검사). 트리거를 거치지 않고 상태만 `WITHDRAWN`으로 바꾼 계정에 링크, 그 아티스트를 대상으로 한 신고 처리 기록, 지운 링크 기록이 남아 있으면 `withdraw_account()`가 `ALREADY_WITHDRAWN`을 돌려주고 세 표에서 그 아티스트의 행을 지운다. 대상이 빈 신고 처리 기록과 다른 아티스트의 행은 남는다. 한 번 더 불러도 오류가 없다 |
| DB 제약 | 운영자 INSERT로 넣은 형식 밖 ID, `YOUTUBE` 행의 해시, 공백만인 제목, 61자 제목, 11번째 행은 거절된다 |
| 요청 한도 | 추가·삭제가 `PERFORMANCE_VIDEO_LINK`를 함께 쓴다. 연달아 20건 다음은 `429`와 `Retry-After`. 조회는 세지 않는다. `UserRequestLimitCoverageIntegrationTest`가 두 매핑을 덮는다 |
| 시연 서버 | 허용 목록 밖 계정의 추가·삭제는 `403 DEMO_WRITE_NOT_ALLOWED`, 조회는 통과. 전역 `DemoWriteBlockIntegrationTest`가 모든 쓰기 매핑을 훑어 두 경로도 덮는다 |
| 표시 전용 | 모듈 밖 `src/main` 파일(Java, SQL, 설정)에 패키지 이름이나 테이블 이름 `performance_video_links`가 나오면 실패하는 소스 스캔 테스트(`ExternalAccountDisplayOnlyScanTest`와 같은 방식). `V41` 마이그레이션만 예외. 스캔이 모듈 안에서는 찾는지도 확인한다 |
| 외부 호출 없음 | 이 패키지의 컴파일된 클래스를 ClassFile API로 읽어 허용 목록 밖 네트워크 타입·메서드(`URI.toURL()` 포함)를 참조하면 실패한다. 예시 클래스로 검사를 검증한다: `URI` 해석만 하는 클래스는 통과, `URI.toURL().openStream()`을 부르는 클래스는 실패(ADR 01 9번) |
| 롤백 | 앱 없이 `users` UPDATE만으로 탈퇴 트리거가 링크를 지운다(롤백 동안의 탈퇴). 링크의 플랫폼·영상 ID·등록 번호·추가 시각·`id`를 바꾸는 UPDATE, 지운 링크 기록의 지운 시각 밖의 칸을 바꾸는 UPDATE, 신고 처리 기록의 UPDATE는 `23514`로 거절되고 행이 그대로다. 제목만 바꾸는 UPDATE는 성공한다. 이 표만 백업에서 되돌리는 절차는 후속 문서라 그 시험은 두지 않는다(ADR 01 15번 "표 복원 절차는 후속 문서로"). runbook "공연 영상 링크 기록 만료 정리(앱 롤백 중)" SQL을 실제 PostgreSQL에서 돌리면 두 기록 표에서 34일보다 오래된 기록만 지워지고 그 안의 기록은 남는다. 다른 트랜잭션이 잠근 기록은 기다리지 않고 건너뛴다. 문서 검사: 롤백한 날부터 하루 한 번 실행하고 새 앱을 배포하면 멈춘다고 적는다. `BEGIN`이 있는 "공연 영상 링크" 절(신고 처리, 앱 롤백 중 만료 정리)과 외부 계정 "삭제 SQL" 절은 모두 실패하면 Ctrl-D로 접속을 끝내고 새 접속에서 처음부터 다시 실행한다고 적는다(같은 접속의 `ROLLBACK;` 재시도 안내는 없다) |
| 지운 링크 기록 | API 삭제, runbook 신고 처리 SQL, 탈퇴 트리거, 운영자 `DELETE`가 지운 행마다 기록 한 줄(`id`, 소유 아티스트, 플랫폼·영상 ID, 지운 시각)을 남긴다. 기록 표에는 `id`·`artist_id`·`platform`·`video_id`·`deleted_at` 다섯 칸뿐이고 제목 칸은 없다. 플랫폼과 영상 ID는 둘 다 있거나 둘 다 없다(`CHECK`). API 0행 삭제의 기록은 둘 다 비어 있다. 탈퇴하면 새 칸을 포함한 그 아티스트의 기록이 모두 지워지고, 35일 정리도 행 단위다. API 삭제가 0행이고 그 `id`의 행이 표에 없으면 요청한 아티스트로 기록을 남기고(같은 `id`·아티스트의 기록이 있으면 지운 시각을 기존 시각과 이번 시각 중 늦은 쪽으로 바꾸고, 다른 아티스트의 기록은 시각이 그대로다. 두 연결의 같은 `id` 삭제가 겹쳐 먼저 시작한 쪽이 나중에 기록해도 지운 시각은 늦은 쪽으로 남는다), 행이 다른 아티스트의 것으로 남아 있으면 남기지 않는다. 탈퇴가 커밋된 뒤 그 토큰으로 지우면 `401`이다. 인증을 통과한 뒤 탈퇴가 커밋된 삭제(겹침)는 `204`이고 기록이 없다(서비스 삭제를 직접 불러 확인). 탈퇴하면 그 아티스트의 기록만 지워진다. 0행 삭제의 기록도 35일보다 오래된 기록을 지운다. 삭제가 일어나면 `deleted_at`이 35일보다 오래된 기록은 지워지고 35일 안의 기록은 남는다. 정리는 커밋 때 돈다(지연 제약 트리거, 카탈로그로 지연 가능·처음부터 지연 확인). 트랜잭션 도중에는 만료 기록이 남아 있고 커밋 뒤에 지워진다. 정리는 `deleted_at` 색인을 쓰고(카탈로그 확인), 한 번에 100개까지 지운다. 다른 연결이 잠근 만료 기록은 기다리지 않고 건너뛴다: 한 연결이 만료된 기록의 시각을 바꾼 채(같은 `id` 재삭제) 커밋하지 않은 동안 다른 연결의 삭제가 `lock_timeout` 없이 바로 끝나고, 두 연결이 서로의 만료 기록을 바꾼 뒤 각자 삭제해도 둘 다 커밋된다(교착 없음). 만료 기록이 100개를 넘을 때 링크가 남은 두 아티스트가 동시에 탈퇴해도 둘 다 커밋되고 두 아티스트의 기록이 모두 지워진다. 삭제가 롤백되면 기록도 없다. 같은 이름의 임시 표(`performance_video_link_deletions`)를 만든 연결에서도 실제 표에 기록한다. 커밋 검사: 두 기록 표(`INSERT OR UPDATE`, 1시간)와 링크 표(`INSERT`, 1분)에 지연 제약 트리거가 있다(카탈로그로 지연 가능·처음부터 지연·인자를 확인한다). 같은 검사 함수를 짧은 한도로 건 시험 트리거에서, 한도 안에 커밋하면 통과하고, 한도 안에 쓴 뒤 한도를 넘겨 커밋하면 거절되어 전체가 롤백된다. 1시간 안의 여러 행 삭제(30행)와 신고 처리 SQL은 거절되지 않는다. 운영자가 `SET LOCAL transaction_timeout`을 줄이거나 늘린 뒤 기록을 써도(첫 기록 → 단축 → 다음 기록 포함) `SHOW transaction_timeout`은 운영자 값 그대로다. 탈퇴도 `transaction_timeout`을 바꾸지 않는다. 만료 기록 정리는 트랜잭션당 한 번이다: 만료 기록이 100개 넘게 밀린 상태에서 한 트랜잭션이 링크 여럿을 지워도(신고 처리, 탈퇴) 그 커밋은 만료 기록을 100개까지만 지운다 |
| 신고 처리 기록 | runbook "공연 영상 링크 신고 처리 SQL"을 실제 PostgreSQL에서 돌린다. 앱의 추가는 `created_at`을 DB 시각으로 넣는다: 앱 `Clock`을 DB보다 1시간 앞이나 뒤로 돌려도, 신고 처리 전에 추가한 링크는 신고 처리·확인에서 지워지고 신고 처리 뒤에 추가한 링크는 남는다. `target_artist_id`가 `ALL`이면 `artist_id`가 NULL이고 그 영상의 기록 이전 행이 모두 지워진다. 값이 있으면 그 ID로 남고 그 아티스트의 행만 지워진다. 지운 줄이 0개여도 기록이 남고 결과에 `takedown_id`가 한 줄 나온다. 기록 시각 뒤에 추가된 같은 영상의 행은 남는다(첫 실행과 다시 실행 모두). 신고 처리 ID는 운영자가 넣는다: 같은 ID로 다시 실행하면 새 기록을 만들지 않고 첫 기록 시각으로 지운다(첫 실행 뒤 다시 넣은 링크는 남고, 기록 시각 이전에 추가된 남은 행은 지워진다). 같은 ID에 다른 플랫폼·영상·대상을 넣으면 되돌리고 아무것도 바뀌지 않는다. 같은 영상·대상의 다른 신고 처리 ID 기록은 이번 실행의 기준 시각에 섞이지 않는다. 알림 대상 결과는 앞선 실행이 지운 링크를 다시 낸다(첫 결과를 놓친 경우). 같은 ID의 앞선 실행이 커밋되지 않고 열려 있으면 다시 실행은 잠금 대기로 실패하고 아무것도 바뀌지 않는다. 대상이 아티스트가 아니면 기록 없이 되돌리고, 같은 ID로 대상을 바로잡아 다시 실행할 수 있다. 35일보다 오래된 기록은 지워지고 35일 안의 기록은 남는다. 정리는 링크를 지운 뒤 마지막 문장이다: 대상이 빈 신고 처리와 그 영상의 링크를 가진 아티스트(만료 신고 기록 있음)의 탈퇴가 겹쳐도 교착 없이 둘 다 커밋된다. 없는 아티스트 ID는 FK로 실패하고 아무것도 지워지지 않는다. 이미 탈퇴한 아티스트를 대상으로 주면 기록도 삭제도 없고 결과가 0줄이다. 대상 아티스트가 탈퇴하면 그 아티스트의 기록만 지워진다. 신고 처리 SQL이 대상의 `users` 행을 잡은 동안 탈퇴는 기다리고, 커밋 뒤 탈퇴 트리거가 기록을 지운다 |
| runbook | `docs/runbook/external_account_takedown.md`의 "공연 영상 링크 찾기"·"공연 영상 링크 신고 처리 SQL"·"공연 영상 링크 신고 처리 기록 찾기" 절 SQL을 실제 PostgreSQL에서 돌린다. 공연 영상 링크의 링크 ID별 삭제 SQL 절은 없다. 문서 전체(외부 계정 절 포함) 문서 검사: `\set` 줄은 `ON_ERROR_STOP`과 판정 변수의 `false` 초기화(`input_ok`, 신고 처리의 `record_exists`·`same_record`)뿐이고(`\unset`은 받을 변수 지우기에만 쓴다) 값은 모두 `\prompt`로 받는다. 형식 확인 문장 바로 앞에 `\set input_ok false`가 있다(같은 접속에서 확인 문장이 취소돼도 앞 블록의 참이 남지 않는다). `\prompt`로 받는 변수마다 같은 블록의 `\prompt` 앞에 `\unset <변수>` 한 줄이 있다(취소된 `\prompt`가 앞 값을 남기지 않는다). "접속과 값 넣기" 절에 붙여 넣기 전 한 줄 확인 명령이 있다(개행·탭·제어 문자만 세고 UTF-8 글자는 통과). "공연 영상 링크 신고 처리 기록 찾기"는 그 영상의 기록을 대상(빈 칸 또는 아티스트)과 함께 낸다. 신고 처리 ID는 실행 전에 접수 기록에 적는다고 적는다. 문의 첫 조회의 형식 확인은 320자·비ASCII 이메일을 받고 321자·제어 문자는 거절한다. 모든 형식 확인은 빈 값과, 취소된 `\prompt`가 넘기는 `:이름` 글자를 거절한다(실제 PostgreSQL). 신고 처리의 영상 전체 대상은 `ALL`이다. 실패 뒤 안내는 `ROLLBACK;`이 아니라 Ctrl-D와 새 접속이다. `\bind`·`\if` 줄 밖에 `:이름` 꼴 변수 치환이 없다. `\prompt`가 있는 sql 블록은 모두 값의 형식을 `input_ok`로 확인하고(`\gset`) `\if :input_ok` 안에서만 조회·삭제한다. 쓰기 절("삭제 SQL", 신고 처리, 앱 롤백 중 기록 만료 정리)은 `psql.sh --write` 접속을, 조회 절은 읽기 전용 기본 접속을 적는다("접속과 값 넣기" 표). 실제 PostgreSQL 실행: 외부 계정 "대상 찾기" 두 조회, "삭제 SQL", "삭제 뒤 확인"도 돌린다(시험은 `\bind` 인자를 매개변수로 넣는다). 형식이 틀린 값(작은따옴표·역슬래시가 든 ID, UUID가 아닌 대상 ID)이면 `input_ok`가 거짓이고 그 뒤 문장은 실행되지 않는다. 문서 검사: YouTube 영상 신고는 "영상 링크" 조회 결과와 상관없이 "공연 영상 링크 신고 처리 SQL"을 실행한 뒤에 회신한다고 적는다(처리 순서 2단계와 "영상 링크" 절 모두). 조회가 0줄이면 회신하고 끝낸다는 문장이 없다. 사칭 신고는 대상 아티스트의 줄만 지우고, 24시간 안에 대상을 특정하지 못하면 그 영상 ID의 줄을 모두 지운다고 적는다(ADR 01 11번). 처리 순서 2단계가 YouTube 영상 신고는 두 절을 모두 처리하고, Vimeo 영상 신고는 "공연 영상 링크" 절로 바로 보낸다고 적는다. "공연 영상 링크 찾기"는 이 계약 §2.1을 링크하고, 경로 없는 `youtube.com/?v=`와 쿼리 `v`의 퍼센트 인코딩을 푸는 법을 적는다. 쿼리 이름도 인코딩을 푼 뒤 비교한다(`%76`은 `v`). 신고 처리 SQL이 대상 `users` 행, 링크 표, 기록 표 순으로 잠근다. 신고 처리 SQL은 2분 뒤 같은 신고 처리 ID로 다시 실행하고, 지운 링크가 있든 없든 다시 실행에서 `link_id` 빈 한 줄을 본 뒤에 회신한다고 적는다. "기록하지 않았다"이고 대상이 `WITHDRAWN`이면 "대상 탈퇴"로 끝낸다고 적는다(PR #420 재확인 지적). 외부 계정 "삭제 뒤 확인"은 연결 ID와 아티스트 ID로 그 연결의 감사 기록만 낸다(같은 아티스트의 다른 연결 기록은 나오지 않는다, 실제 PostgreSQL). `INSERT 0 0`이면 "대상 찾기"부터 다시 하지 않고 "삭제 뒤 확인"으로 가린다고 적는다. 표 복원 뒤 신고를 다시 조회하는 단계는 적지 않는다. "공연 영상 링크 문의 처리" 절 SQL도 실제 PostgreSQL에서 돌린다: 첫 조회는 가입 이메일의 계정을 찾고, 둘째 조회는 첫 조회의 `artist_id`로 그 아티스트의 35일 안 기록만 낸다(다른 아티스트, 같은 이메일로 다시 가입한 새 계정, 35일보다 오래된 기록, 플랫폼이 빈 0행 기록은 나오지 않는다), 같은 영상을 여러 번 지웠으면 한 줄이다. 신고 처리 기록(대상이 비었거나 그 아티스트)에 있는 영상은 `taken_down`이 참이고, 다른 아티스트를 대상으로 한 신고 처리 기록은 영향이 없다. 지금 목록에 있는 영상은 `listed_now`가 참이다. 문서 검사: 운영자가 링크 표에 넣지 않고 아티스트가 앱으로 다시 넣는다고 적고, 결과는 본인 확인한 연락처로만 보낸다고 적고, `taken_down`이 참이거나 접수 기록에 일치하는 신고 처리가 있으면 되살리지 않는다고 적고, 접수 기록의 일치는 플랫폼·영상 ID가 같고 사칭 대상이 없거나 문의한 아티스트일 때라고 적고, 둘째 조회가 이메일이 아니라 `artist_id`로 찾는다고 적는다. 둘째 조회가 0줄이면 "신고 처리 기록 찾기"(DB)를 먼저 보고 접수 기록은 보완이라고 적는다 |
| 운영 관측 | 추가·조회·실패 경로에서 로그 출력 바이트에 제목과 주소(`videoId` 포함)가 없다. 잠금 초과 WARN에는 아티스트 ID와 SQLState만 있다. 예약 정리의 잠금 초과 WARN에는 SQLState만 있다 |
| 기록 예약 정리 | 예약 정리는 전용 스케줄러 `performanceVideoLinkRecordSweepScheduler`(스레드 1개)에서 돈다(애너테이션의 `scheduler`와 빈 확인). 첫 실행은 간격이 아니라 `performance-video-link.record-sweep-initial-delay`(기본 `PT1M`)를 기다린다: 간격을 길게 두고 첫 지연만 짧게 준 컨텍스트에서 간격보다 먼저 한 번 돈다. `PerformanceVideoLinkRecordSweeper`를 직접 부른다. 새 삭제·신고 없이도 두 기록 표에서 35일보다 오래된 기록이 지워지고 35일 안의 기록은 남는다. 만료 기록이 100개를 넘어도(250개) 한 실행에서 모두 지워진다. 다른 연결이 잠근 만료 기록은 기다리지 않고 건너뛰고 나머지는 지운다. 다른 연결이 링크 표를 `SHARE ROW EXCLUSIVE`로 잡고 있으면 아무 기록도 지우지 않고 끝나며(`lock_timeout`) SQLState만 담은 WARN을 남긴다. 두 실행이 동시에 돌아도 둘 다 끝나고 만료 기록이 모두 지워진다. 예약 주기는 `performance-video-link.record-sweep-interval`(기본 `PT1H`)이다 |
| API 문서 | 세 동작이 태그 `공연 영상 링크`로 묶인다. 추가·삭제 응답에 `400`·`401`·`403`·`409`(추가)·`429`·`503`이 문서화되고 `429`에 `Retry-After` 헤더가 있다. 요청 본문의 두 필드가 필수다. `vimeoHash`는 `string`과 `null`을 허용 타입으로 적는다 |

## 10. 함께 바뀌는 문서

| 문서 | 바꿀 것 | 이 PR |
|---|---|---|
| [09](./09_artist_profile.md) §1 | "외부 링크는 이 API에 없다" 문장에 이 계약 링크를 더한다 | 함 |
| [00](./00_conventions.md) §10.1 | 태그 목록에 `공연 영상 링크`를 더한다 | 함 |
| [ADR user_request_limit/00](../adr/user_request_limit/00_per_account_request_limits.md) | 한도 표에 `PERFORMANCE_VIDEO_LINK` 행, 5번 근거, 6번 PostgreSQL 전용 목록, enum 스케치, 구현 표 행 | 함 |
| [ADR external_links/00](../adr/external_links/00_external_account_links.md) | Excluded "기존 공연 영상 서버 저장"과 1번에 ADR 01 링크 | 함 |
| [runbook external_account_takedown](../runbook/external_account_takedown.md) | 공연 영상 링크 절(찾기, 신고 처리 ID 만들기, 신고 처리 SQL, 신고 처리 기록 찾기, 알림 문구), 문서 전체의 "접속과 값 넣기"(읽기·쓰기 접속, 절마다 새 접속, `\prompt`·`\bind`, 형식 확인, 실패·취소 뒤 Ctrl-D와 새 접속, 실패 모드 표) | 함 |
| authentication/02 D4 표 | 공연 영상 링크 행 | 안 함. 담당자(NSU-167)에게 요청 |
| 처리방침(NSU-165), SSOT `AUTH-162`·`ART-027` | 수집 항목, 파기 대상과 외부 Portfolio에 공연 영상 링크 | 안 함. 지휘 세션이 Linear에 올린다 |

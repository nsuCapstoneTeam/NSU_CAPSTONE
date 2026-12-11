# 프로필 이미지 API

ARTIST·EVENT_PARTNER가 자기 프로필 이미지를 올리고, 바꾸고, 지우는 API다. 이미지를 보는 주소(`profileImageUrl`)는 이 API가 아니라 기존 프로필·추천 응답이 준다(§5).

- 구현 이슈: NSU-130
- 요구사항: SSOT `ART-027`(아티스트 프로필의 프로필 이미지), `MVP-125`(마이페이지 EVENT_PARTNER 프로필 관리), `STORAGE-101`(Object Storage에 두고 DB에는 키와 메타데이터만), `SEC-118`(파일 형식 검사, Signed URL, 요청 한도), `SEC-120`(개인정보 최소화)
- 결정 기록: [profile_image/00 프로필 이미지](../adr/profile_image/00_profile_image_api.md)
- 관련 계약: [05 EVENT_PARTNER 프로필](./05_event_partner_profile.md) §3, [09 아티스트 프로필](./09_artist_profile.md), [02 추천 응답](./02_recommendation_trust_and_new_artist.md) §2.1, [04 곡 API](./04_music.md) §2.2(같은 multipart 규칙)
- 용어: [용어집 (CONTEXT)](https://linear.app/nsu-capstone/document/용어집-context-475370673105)
- 공통 규칙: [00_conventions.md](./00_conventions.md). 에러 형식과 공통 `code`는 [ADR-007](../adr/ADR-007-spring-backend-global-exception-handling.md)을 따른다

> 상태: Proposed. 2026-12-08 NSU-130 설계 세션에서 정했다. 보는 사람과 주소(§5), 원본을 남기지 않음(§2.3), 탈퇴 때 파기(§3)는 2026-12-08 사용자 결정이다. 문서 번호는 16이다(#367이 14, #386이 15를 쓴다).

---

## 0. 범위

| 이 문서가 정한다 | 이 문서가 정하지 않는다 |
|---|---|
| 이미지 올리기·교체(§2)와 검사(§2.2), 저장 형식(§2.3) | 비로그인 공개, EVENT_PARTNER 이미지를 다른 사용자에게 보이기(NSU-173) |
| 이미지 지우기(§3) | 프로필 글 항목(05·09) |
| 응답 상태와 오류(§4) | 화면의 자르기·편집, 기본 이미지(프론트) |
| `profileImageUrl`의 뜻과 규칙(§5) | 악성 파일 검사(NSU-194), 처리방침 문구(NSU-133·NSU-165) |

## 1. 엔드포인트

| 동작 | 메서드·경로 | 호출 주체 | 성공 |
|---|---|---|---|
| 이미지 올리기·교체 | `PUT /api/v1/me/profile-image` | ARTIST·EVENT_PARTNER, 계정 `ACTIVE` | `200` + `{profileImageUrl}`(§2.4) |
| 이미지 지우기 | `DELETE /api/v1/me/profile-image` | ARTIST·EVENT_PARTNER, 계정 상태는 보지 않음 | `204` |

- 모든 요청에 `Authorization: Bearer {accessToken}`이 필요하다(00 §7). `PUT` 본문은 `multipart/form-data`이고, `DELETE`는 본문이 없다.
- 회원마다 이미지는 한 장이다. `/me/artist-profile`과 같은 1:1 하위 자원이라 `PUT`으로 두고(00 §2), 있으면 바꾸고 없으면 만든다.
- 멱등 키를 받지 않는다. `PUT`을 다시 보내도 이미지는 한 장이다(주소는 바뀐다). `DELETE`는 이미지가 없어도 `204`라 다시 보내도 된다. `500`이나 연결 끊김처럼 결과를 모르면 프로필(05·09)을 다시 받아 확인한다.
- 이미지만 조회하는 API는 없다. 주소는 기존 응답이 준다(§5).

## 2. 올리기·교체

### 2.1 요청

| 파트 | 타입 | 필수 | 규칙 |
|---|---|---|---|
| `image` | 파일 | 예 | JPEG·PNG. 10MiB 이하. 긴 변 8,192px 이하, 픽셀 수 50MP 이하. 진행형 JPEG는 scan 50개 이하 |

- 다른 파트는 받지 않는다. `image`를 두 번 보내거나 텍스트 파트로 보내면 `400 VALIDATION_ERROR`다.
- 형식은 파일 앞 바이트로 판별한다. 파일 이름과 파트의 `Content-Type`은 판정에 쓰지 않는다.
- HEIC·WebP·GIF는 받지 않는다. 휴대폰 사진(HEIC)은 화면이 JPEG로 바꿔 올린다. 화면에서 긴 변을 2,048px 정도로 줄여 올리면 전송이 빠르다(권장).

### 2.2 검사

| 순서 | 검사 | 실패하면 |
|---|---|---|
| 1 | 로그인 | `401 AUTHENTICATION_REQUIRED` |
| 1-1 | 시연 서버(`DEMO`)에서 허용 목록 계정([00 §8](./00_conventions.md#8-에러-형식)) | `403 DEMO_WRITE_NOT_ALLOWED` |
| 1-2 | 본문이 `multipart/form-data` | `415`(Spring 표준 `ProblemDetail`). 요청 한도를 쓰지 않는다 |
| 2 | 역할이 ARTIST·EVENT_PARTNER | `403 ACCESS_DENIED` |
| 2-1 | 프로필 요청 한도([user_request_limit/00](../adr/user_request_limit/00_per_account_request_limits.md) `PROFILE`, 설정값). 05·09의 글 프로필 수정과 함께 센다 | `429 TOO_MANY_REQUESTS`, `Retry-After` |
| 2-2 | 계정이 `ACTIVE` | `403 ACCESS_DENIED` |
| 2-3 | 이미지 저장소가 켜져 있음(설정값) | `503 PROFILE_IMAGE_UNAVAILABLE` |
| 2-4 | 이미지를 처리할 자리가 3초 안에 남(서버마다 2개, 설정값) | `503 PROFILE_IMAGE_BUSY` |
| 3 | 파트 검증(§2.1) | `400 VALIDATION_ERROR` |
| 4 | 형식: 파일 앞 바이트가 JPEG·PNG | `400 UNSUPPORTED_PROFILE_IMAGE_FORMAT` |
| 5 | 크기: 파일 머리말의 가로·세로가 긴 변 8,192px 이하, 50MP 이하 | `400 PROFILE_IMAGE_DIMENSIONS_OUT_OF_RANGE` |
| 6 | 디코딩: 진행형 JPEG의 scan이 50개 이하(디코딩 전에 센다), 끝까지 읽을 수 있음, CMYK·YCCK JPEG가 아님 | `400 UNSUPPORTED_PROFILE_IMAGE_FORMAT` |
| 7 | 저장(§2.3)에서 저장소 오류 | `503 PROFILE_IMAGE_UNAVAILABLE` |
| 7-1 | 저장에서 잠금 대기 3초 초과·교착 | `503 PROFILE_IMAGE_BUSY` |
| 7-2 | 저장하는 사이에 계정이 `ACTIVE`가 아니게 됨 | `403 ACCESS_DENIED` |

- **크기**: 파일이 10MiB를 넘거나 요청 전체가 36MiB를 넘으면 서버가 다 받기 전에 끊는다. 응답은 `413`이고 본문은 Spring 표준 `ProblemDetail`이다(ADR-007 §4.4, 04 §2.2와 같은 전역 상한). 이 검사는 검사 3에서 파트를 읽을 때 나온다. 배포 nginx는 이 경로에 11MiB를 권장값으로 두고(00 §12), nginx가 먼저 거절한 `413`은 본문이 `{code, message}`가 아니다. 화면은 `413`을 상태 코드로 분기한다.
- **처리 자리**: 자리는 파트를 읽을 때부터 다시 그리기를 마칠 때까지 잡는다. `PROFILE_IMAGE_BUSY`에는 `Retry-After`가 없다. 화면은 몇 초 뒤 다시 보낼 수 있다.

### 2.3 저장

- 서버는 받은 파일을 다시 그려 JPEG 한 장으로 저장한다.
  - JPEG는 EXIF 방향대로 바로 세운다. PNG는 이미지 메타데이터를 읽지 않으므로(압축 텍스트가 상한 없이 풀린다) `eXIf` 방향을 반영하지 않고 저장된 픽셀 그대로 둔다.
  - 투명한 부분은 흰색으로 채운다.
  - 긴 변을 512px 이하로 줄인다. 작은 이미지는 키우지 않는다.
  - 품질 0.85, sRGB이고 메타데이터(EXIF·GPS·ICC·코멘트)를 남기지 않는다.
- 원본은 남기지 않는다. 더 큰 크기가 필요해지면 사용자가 다시 올려야 한다(2026-12-08 사용자 결정).
- 화면 표시 크기는 256px 이하를 기준으로 한다.
- 바꾸면 이전 이미지를 지운다. 이전 주소는 바로 실패할 수 있다.

### 2.4 응답

| 필드 | 타입 | 뜻 |
|---|---|---|
| `profileImageUrl` | 문자열 \| `null` | 방금 저장한 이미지의 서명 주소(§5). `null`이면 저장은 됐지만 주소를 만들지 못한 것이다. 화면은 프로필을 다시 받는다 |

- 응답 모양은 늘 같다. 키를 빼지 않는다.
- 응답 머리글은 `Cache-Control: no-store`다.

## 3. 지우기

- 본문이 없고 `204`를 준다. 이미지가 없어도 `204`다.
- 검사 순서: `401` → `403 DEMO_WRITE_NOT_ALLOWED` → `403 ACCESS_DENIED`(역할) → `429`(`PROFILE`) → 잠금 대기 3초 초과·교착이면 `503 PROFILE_IMAGE_BUSY`.
- 계정 상태를 보지 않는다. 정지(`SUSPENDED`)된 회원도 지울 수 있다. 개인정보 삭제 요구(개인정보 보호법 제36조)를 막지 않기 위해서다.
- 저장소를 끈 서버에서도 `204`다. 이미지는 바로 보이지 않게 되고, 파일은 저장소가 켜진 뒤 지운다.
- multipart 본문을 실은 `DELETE`는 인증보다 먼저 `415`다(00 §12).
- 글 프로필 삭제(05 §1·09의 `DELETE`)는 이미지를 지우지 않는다. 이미지는 이 API나 탈퇴로만 지운다.
- 탈퇴하면 탈퇴 처리와 같은 트랜잭션에서 이미지가 지워진다(ADR D9).

## 4. 응답 상태와 오류

오류 본문은 ADR-007의 `{code, message}`다. 표준 `413`(10MiB·36MiB 초과)과 `415`만 Spring 표준 `ProblemDetail`이다(ADR-007 §4.4, 00 §12).

| 상황 | HTTP | `code` |
|---|---|---|
| 토큰 없음·만료·서명 오류 | 401 | `AUTHENTICATION_REQUIRED` |
| 시연 서버에서 허용 목록 밖 계정 | 403 | `DEMO_WRITE_NOT_ALLOWED` |
| 역할이 ARTIST·EVENT_PARTNER가 아님. `PUT`에서 계정이 `ACTIVE`가 아님 | 403 | `ACCESS_DENIED` |
| `image` 파트가 없음, 두 번 보냄, 텍스트 파트로 보냄, 다른 파트가 있음, multipart 본문을 읽을 수 없음 | 400 | `VALIDATION_ERROR` |
| JPEG·PNG가 아님, 디코딩 실패, CMYK·YCCK JPEG, scan이 50개를 넘는 JPEG | 400 | `UNSUPPORTED_PROFILE_IMAGE_FORMAT` |
| 긴 변 8,192px 초과 또는 50MP 초과 | 400 | `PROFILE_IMAGE_DIMENSIONS_OUT_OF_RANGE` |
| 파일이 10MiB를 넘거나 요청 전체가 36MiB를 넘음 | 413 | 없음. Spring 표준 `ProblemDetail` |
| multipart가 아닌 `PUT` 본문이 64KiB를 넘음(인증 전) | 413 | `REQUEST_BODY_TOO_LARGE`(00 §12) |
| `PUT` 본문이 multipart가 아님. multipart 본문을 실은 `DELETE` | 415 | 없음. Spring 표준 `ProblemDetail` |
| 프로필 요청 한도를 넘음 | 429 | `TOO_MANY_REQUESTS`, `Retry-After` 헤더 |
| 서버 오류(디코딩 중 메모리 부족 같은 JVM 오류 포함). 저장 결과를 확인하지 못함 | 500 | `INTERNAL_SERVER_ERROR` |
| 저장소를 쓰지 않게 설정한 서버(`PUT`). 저장소 오류 | 503 | `PROFILE_IMAGE_UNAVAILABLE` |
| 처리 자리 대기나 잠금 대기가 3초를 넘음, 교착. `Retry-After` 없음 | 503 | `PROFILE_IMAGE_BUSY` |

- 크기를 넘은 이미지(`PROFILE_IMAGE_DIMENSIONS_OUT_OF_RANGE`)는 화면이 줄여서 다시 올리면 된다. 형식 오류(`UNSUPPORTED_PROFILE_IMAGE_FORMAT`)는 다른 파일을 골라야 한다. 그래서 두 `code`를 나눈다.
- `PROFILE_IMAGE_UNAVAILABLE`는 기다려도 풀리지 않을 수 있는 상태(저장소 꺼짐·오류)이고, `PROFILE_IMAGE_BUSY`는 잠시 붐빈 상태다.

## 5. 이미지 주소 (`profileImageUrl`)

주소를 주는 곳은 지금 계약이 그 프로필을 보여 주는 곳뿐이다(2026-12-08 사용자 결정).

| 응답 | 받는 사람 | 이미지 |
|---|---|---|
| 이 문서 §2.4 | 본인 | 방금 올린 이미지 |
| [05](./05_event_partner_profile.md) §3 프로필 조회·수정 | EVENT_PARTNER 본인 | 자기 이미지 |
| [09](./09_artist_profile.md) 아티스트 프로필 | ARTIST 본인, EVENT_PARTNER | 본인 이미지, `ACTIVE` ARTIST의 이미지 |
| [02](./02_recommendation_trust_and_new_artist.md) §2.1 추천 결과의 `artist` | EVENT_PARTNER | `ACTIVE` ARTIST의 이미지 |

- 09의 칸 설명은 이 PR에서 더했다. 02의 칸 설명(§2.1·§8.3)은 이 PR 뒤에 머지된 #369가 더했다.
- 주소는 불투명한 문자열이다. 화면은 `<img src>`에 그대로 넣는다. 주소의 모양(호스트, 쿼리 매개변수, 만료 시각)을 읽거나 기대지 않는다.
- 주소는 길어야 10분(설정값) 쓸 수 있다. 최소 유효 시간은 약속하지 않는다.
- 불러오기에 실패하면 화면은 기본 이미지를 보여 준다. 새 주소가 필요하면 그 이미지 주인의 프로필만 한 번 다시 받는다. 자기 이미지는 05 조회나 09 자기 프로필, 추천 카드의 아티스트는 `GET /api/v1/artists/{artistId}/profile`(09)이다. 추천(02)은 다시 요청하지 않는다. 즉시 추천은 다시 요청할 때마다 검색을 새로 하고 한도를 쓰며, 행사 추천 생성도 한도를 쓰고 결과를 새로 저장하기 때문이다.
- 같은 이미지는 몇 분 동안 같은 주소를 받을 수 있다. 다시 볼 때 브라우저 캐시를 쓰게 하려는 것이다. 화면은 주소가 같은지 다른지에 기대지 않는다.
- `null`이 되는 경우: 이미지가 없음, 저장소를 끈 서버, 이미지 정보를 읽지 못함, 주소를 만들지 못함. 이때도 그 칸만 `null`이고 나머지 응답은 상태 코드와 본문이 그대로다. 화면은 기본 이미지를 보여 준다.
- 정지·탈퇴한 ARTIST의 이미지는 다른 사람에게 주지 않는다.
- 이미지를 지우거나 바꾸면 이전 주소는 바로 실패할 수 있다. 이미 받은 이미지는 브라우저가 최대 10분 보여 줄 수 있다.
- 주소를 복사해 넘기면 받은 사람도 남은 시간 동안 볼 수 있다. 주소와 서명 값은 서버 로그에 남기지 않는다.
- 동시 요청
  - 같은 사용자의 `PUT` 두 개가 겹치면 둘 다 `200`이고 나중에 저장된 것이 남는다. 먼저 받은 응답의 주소는 곧 실패할 수 있다. `409`를 쓰지 않는 이유는 05 §5의 "나중 저장이 이김"과 같다.
  - `PUT`과 `DELETE`: 보장하는 것은 하나다. 올리기 성공 응답(`200`)을 받은 뒤 보낸 `DELETE`는 그 이미지를 지운다. 두 요청이 겹치면 `DELETE`가 `204`를 받아도 이미지가 남을 수 있다. 첫 `PUT`의 저장이 커밋되기 전에 시작한 삭제는 그 행을 보지 못하고 0행을 지우기 때문이다(PostgreSQL `READ COMMITTED`, 09 §5와 같다). `DELETE`가 나중에 커밋돼도 같다. 화면은 삭제를 보낼 때 진행 중인 올리기가 끝나기를 기다린다.

## 6. 테스트 기준

| # | 기준 |
|---|---|
| 1 | ARTIST·EVENT_PARTNER의 `PUT`은 `200`이고 응답 필드가 `profileImageUrl` 하나다. 응답 머리글이 `Cache-Control: no-store`다 |
| 2 | 검사 순서(§2.2): 토큰 없음 `401`, 시연 허용 목록 밖 `403 DEMO_WRITE_NOT_ALLOWED`, JSON 본문 `415`(한도를 쓰지 않음), 다른 역할 `403`, 한도 초과 `429`, `SUSPENDED` `403`, 저장소 꺼짐 `503 PROFILE_IMAGE_UNAVAILABLE`, 자리 없음 `503 PROFILE_IMAGE_BUSY` |
| 3 | §4의 `400` 경우마다 그 `code`다. 10MiB + 1바이트 파일은 `413`(`ProblemDetail`)이다 |
| 4 | 저장된 이미지는 JPEG이고 긴 변이 512px 이하이며 메타데이터가 없다. JPEG의 EXIF 방향 8가지가 모두 바로 선다. 디코딩 중 JVM 오류(`OutOfMemoryError` 등)는 `400`이 아니라 `500`이다 |
| 5 | `DELETE`는 이미지가 있어도 없어도 `204`다. `SUSPENDED` 회원과 저장소를 끈 서버에서도 `204`다. multipart 본문을 실으면 토큰이 없어도 `415`다 |
| 6 | 05·09 응답에 `profileImageUrl` 키가 늘 있다. 이미지가 없으면 `null`이다. 주소 만들기에 실패해도 `200`이고 그 칸만 `null`이다 |
| 7 | EVENT_PARTNER는 `ACTIVE` ARTIST의 주소를 받고, `SUSPENDED` ARTIST의 주소는 받지 않는다 |
| 8 | 같은 사용자의 `PUT` 두 개를 동시에 보내면 둘 다 `200`이고 이미지는 한 장이다 |
| 9 | 글 프로필 `DELETE`(05·09)는 이미지를 지우지 않는다 |
| 10 | (두 연결) 첫 `PUT`의 저장이 커밋되기 전에 시작한 `DELETE`는 `204`이고 이미지가 남는다. `PUT`의 `200` 뒤에 보낸 `DELETE`는 이미지를 지운다 |
| 11 | 이미지 정보 조회나 주소 만들기가 실패해도 각 응답의 원래 상태 코드(05·09 조회·수정, 즉시 추천은 `200`, 행사 추천 생성은 `201`)와 본문이 그대로이고 그 칸만 `null`이다. 추천 다시 보기(`GET …/latest`)는 아직 없어 NSU-86의 테스트 기준이 같은 경우를 맡는다 |
| 12 | 서명 주소로 받은 이미지 응답이 `Cache-Control: private, must-revalidate`와 주소 만료 시각의 `Expires`를 가져, 주소 만료 뒤에는 재검증 없이 다시 쓰이지 않는다(`max-age` 없음) |

- 저장·대기열·탈퇴 트리거의 세부 경우는 [ADR profile_image/00](../adr/profile_image/00_profile_image_api.md) "테스트 기준"(P·E·I·Q·W·R·M·O)에 있다.

## 7. 예시

```http
PUT /api/v1/me/profile-image HTTP/1.1
Authorization: Bearer {accessToken}
Content-Type: multipart/form-data; boundary=b

--b
Content-Disposition: form-data; name="image"; filename="me.jpg"
Content-Type: image/jpeg

(JPEG 바이트)
--b--
```

```json
200 OK
{
  "profileImageUrl": "https://storage.example/opaque-signed-url"
}
```

```json
200 OK (저장은 됐고 주소를 만들지 못함)
{
  "profileImageUrl": null
}
```

```json
400 Bad Request
{
  "code": "UNSUPPORTED_PROFILE_IMAGE_FORMAT",
  "message": "읽을 수 있는 JPEG·PNG 이미지만 올릴 수 있습니다."
}
```

```json
503 Service Unavailable
{
  "code": "PROFILE_IMAGE_BUSY",
  "message": "이미지를 처리하는 요청이 많습니다. 잠시 뒤 다시 시도해 주세요."
}
```

```http
DELETE /api/v1/me/profile-image HTTP/1.1
Authorization: Bearer {accessToken}

HTTP/1.1 204 No Content
```

## 8. 함께 바뀌는 문서

| 문서 | 바꿀 것 | 시점 |
|---|---|---|
| [05](./05_event_partner_profile.md) | §3에 `profileImageUrl`, §0·§4·§6·§7·§8 | 이 PR |
| [09](./09_artist_profile.md) | §0의 "프로필 사진(NSU-130)" 행, 응답에 `profileImageUrl`, §8 | #372 머지 뒤 이 PR |
| [02](./02_recommendation_trust_and_new_artist.md) | §0의 URL 형식을 이 문서로, §2.1 칸 설명, §8.3 즉시 추천 | #369(이 PR 뒤에 머지) |
| [00](./00_conventions.md) | §12 세 번째 업로드 경로와 nginx 11MiB, §8 새 `code` | 이 PR(#362 머지 뒤) |
| [recommendation_generation/00](../adr/recommendation_generation/00_recommendation_generation.md) | 프로필 이미지 주소 형식을 이 문서로 가리킴 | 머지 직전 |
| 프론트(이성범 님) | 마이페이지 올리기·지우기, 프로필·추천 카드 표시, HEIC → JPEG 변환, 오류 처리 | 지휘 세션이 요청 |
| 처리방침(NSU-133·NSU-165) | 수집 항목 "프로필 사진(선택)", 보관 "회원이 지우거나 탈퇴할 때까지" | 지휘 세션이 전달함 |

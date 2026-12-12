# 20. 행사 무대 도면 API

> 상태: 2026-12-12 NSU-258 설계 세션(design-nsu-258)에서 정한 초안이다. 결정 근거는 [ADR event_stage_plan/00](../adr/event_stage_plan/00_event_stage_plan_api.md)에 있다.
> 받는 사람(§3)과 받는 형식(§2.1, 악성 파일 검사 전까지 JPG·PNG만)은 2026-12-12 사용자가 정했다(지휘 세션 경유).

## 0. 범위

- EVENT_PARTNER가 자기 행사에 무대 도면 한 장을 올리고, 바꾸고, 지운다.
- 행사 상세를 볼 수 있는 사람([03](./03_events.md) §4)이 도면을 받는다.
- 도면은 행사 본문(03)과 따로 다루는 하위 자원이다. 행사 등록·수정 본문과 행사 상세 응답에는 도면 칸이 없다.
- 화면: 행사 등록·수정 화면의 "무대 도면" 칸, 행사 상세의 도면 칸.
- 다루지 않는 것: PDF(악성 파일 검사 NSU-194 뒤에 다시 정한다), 한 행사에 여러 장, 원래 파일 이름, 썸네일, 관리자 화면.

## 1. 엔드포인트

| 메서드 | 경로 | 하는 일 | 성공 |
|---|---|---|---|
| `PUT` | `/api/v1/events/{eventId}/stage-plan` | 올리기·교체(multipart) | `200` |
| `GET` | 같음 | 받기 | `200` |
| `DELETE` | 같음 | 지우기 | `204` |

- 셋 다 로그인이 필요하다. 역할은 따로 보지 않는다. 누가 할 수 있는지는 행사 판정(§2.1·§3·§4)이 정한다.
- `eventId` 형식은 03과 같다(소문자 하이픈 UUID). 틀리면 `400 INVALID_EVENT_ID`다.
- `PUT`·`GET` 응답의 머리글은 `Cache-Control: no-store`다. 본문에 10분짜리 서명 주소가 들기 때문이다.

## 2. 올리기·교체 (`PUT`)

### 2.1 요청

| 파트 | 타입 | 필수 | 규칙 |
|---|---|---|---|
| `file` | 파일 | 예 | JPEG·PNG 한 개. 10MiB 이하. 긴 변 8,192px 이하, 5,000만 화소 이하. 진행형 JPEG는 scan 50개 이하 |

- 다른 파트는 받지 않는다. `file`을 두 번 보내거나 파일 이름 없이(텍스트 파트로) 보내면 `400 VALIDATION_ERROR`다.
- 형식은 파일 앞 바이트로 판별한다. 파일 이름과 파트의 `Content-Type`은 판정에 쓰지 않는다. 프로필 이미지([16](./16_profile_image.md) §2.1)와 같은 판별이다.
  - **PDF는 받지 않는다.** 내용이 PDF면 파일 이름이 `.jpg`이거나 파트 `Content-Type`이 `image/jpeg`여도 `400 UNSUPPORTED_STAGE_PLAN_FORMAT`이다. 반대로 내용이 JPEG면 파일 이름이 `.pdf`여도 받는다.
  - PDF는 악성 파일 검사(NSU-194)가 이 경로에 붙은 뒤 다시 정한다(ADR D3).
  - HEIC·WebP·GIF·SVG도 받지 않는다.
- 큰 사진은 화면에서 긴 변을 2,048px로 줄여 올리기를 권한다. 전송이 빠르고, 서버가 픽셀을 건너뛰며 읽을 때(§2.3) 가는 선이 흐려지는 일을 피한다.
- 올릴 수 있는 사람은 그 행사의 등록자다. 취소하지 않았고 시작하지 않은 행사만 바꿀 수 있다(03 §5.2·§5.4의 수정과 같은 판정).

### 2.2 검사

| 순서 | 검사 | 실패하면 |
|---|---|---|
| 1 | 로그인 | `401 AUTHENTICATION_REQUIRED` |
| 1-1 | 시연 서버에서 허용 목록 계정([00 §8](./00_conventions.md#8-에러-형식)) | `403 DEMO_WRITE_NOT_ALLOWED` |
| 1-2 | 본문이 `multipart/form-data` | `415`(Spring 표준 `ProblemDetail`). 요청 한도를 쓰지 않는다 |
| 2 | 행사 변경 요청 한도(`EVENT_CHANGE`, §7). 여기부터 1회를 쓴다 | `429 TOO_MANY_REQUESTS`, `Retry-After` |
| 3 | `eventId` 형식 | `400 INVALID_EVENT_ID` |
| 4 | 행사: 없음, 삭제됨, 등록자가 아닌 사람의 PRIVATE 행사 | `404 EVENT_NOT_FOUND` |
| 4-1 | 행사: 등록자가 아닌 사람의 PUBLIC 행사 | `403 ACCESS_DENIED` |
| 4-2 | 등록자의 행사: 행사 행을 3초 안에 잠그지 못함, 교착. 상태(4-3)보다 먼저 본다. 그래서 취소한 행사라도 다른 요청이 3초 넘게 잠그고 있으면 `409`가 아니라 이 응답이다 | `503 STAGE_PLAN_BUSY` |
| 4-3 | 행사: 취소함 → 시작함(이 순서) | `409 EVENT_CANCELLED` → `409 EVENT_ALREADY_STARTED` |
| 5 | 도면 저장소가 켜져 있음(설정값) | `503 STAGE_PLAN_UNAVAILABLE` |
| 6 | 도면 올리기 자리(서버마다 4개, 설정값)와 파일을 처리할 자리(서버마다 2개, 프로필 이미지 올리기와 함께 쓴다, 설정값)가 각각 3초 안에 남 | `503 STAGE_PLAN_BUSY` |
| 7 | 파트 읽기와 검증(§2.1) | `400 VALIDATION_ERROR`. 크기를 넘으면 `413`(아래) |
| 8 | 형식: 파일 앞 바이트가 JPEG·PNG(PDF는 여기서 거절) | `400 UNSUPPORTED_STAGE_PLAN_FORMAT` |
| 9 | 크기: 파일 머리말의 가로·세로가 긴 변 8,192px 이하, 5,000만 화소 이하 | `400 STAGE_PLAN_DIMENSIONS_OUT_OF_RANGE` |
| 10 | 디코딩: 진행형 JPEG의 scan이 50개 이하, 끝까지 읽을 수 있음, CMYK·YCCK JPEG가 아님 | `400 UNSUPPORTED_STAGE_PLAN_FORMAT` |
| 11 | 저장소에 파일을 쓰다 오류 | `503 STAGE_PLAN_UNAVAILABLE` |
| 12 | 저장 직전에 행사를 다시 확인(4~4-3과 같은 판정). 그사이 행사를 지웠거나 취소했거나 시작했으면 올린 파일을 지운다 | `404`·`409` |
| 12-1 | 저장에서 잠금 대기 3초 초과·교착 | `503 STAGE_PLAN_BUSY` |

- 4~4-3은 본문(파일)을 읽기 전에 한다. 등록자가 아니거나 바꿀 수 없는 행사면 파일을 읽지 않고 거절한다.
- **크기**: 파일이 10MiB를 넘거나 요청 전체가 36MiB를 넘으면 서버가 다 받기 전에 끊는다. 응답은 `413`이고 본문은 Spring 표준 `ProblemDetail`이다(16 §2.2와 같은 전역 상한). 이 검사는 7에서 파트를 읽을 때 나온다. 배포 nginx는 이 경로에 11MiB를 권장값으로 둔다(00 §12). nginx가 먼저 거절한 `413`은 본문이 `{code, message}`가 아니다. 화면은 `413`을 상태 코드로 분기한다.
- **처리 자리**: 자리는 7에서 파트를 읽기 시작할 때부터 다시 그린 JPEG를 만들 때까지(7~10) 잡는다. 저장소에 쓰는 동안(11)과 저장(12)에서는 잡지 않는다. `STAGE_PLAN_BUSY`에는 `Retry-After`가 없다. 화면은 몇 초 뒤 사용자가 다시 시도하게 한다.
- **올리기 자리**: 올리기 자리는 처리 자리보다 먼저 잡고, 저장소에 쓰기(11)가 끝날 때까지 잡는다. 처리 자리를 기다리다 `503`이 되거나 7~10에서 거절되는 등 11 전에 끝나는 요청도 자리를 돌려준다. 다시 그린 파일이 저장을 기다리며 서버 메모리에 쌓이지 않게 하려는 것이다.

### 2.3 저장

- 서버가 다시 그려 JPEG 한 장으로 저장한다. 올린 파일의 바이트는 남지 않는다.
  - JPEG는 EXIF 방향대로 바로 세운다. PNG는 이미지 메타데이터를 읽지 않으므로 `eXIf` 방향을 반영하지 않는다(16 §2.3과 같다).
  - 투명한 부분은 흰색으로 채운다.
  - 긴 변을 2,048px 이하로 줄인다. 작은 이미지는 키우지 않는다.
  - 품질 0.85, sRGB이고 메타데이터(EXIF·GPS·ICC·코멘트)를 남기지 않는다.
  - 서버는 이미지를 펼칠 때 픽셀 버퍼를 48MiB 이하로 묶는다. 그래서 다음 이미지는 픽셀을 일정 간격으로 건너뛰며 읽는다: 약 1,250만 화소(예: 4,096×3,072)를 넘는 이미지, 16비트 PNG나 회색+투명 PNG처럼 픽셀 하나가 큰 이미지 중 그보다 작은 일부, 긴 변이 8,192px인 이미지. 이때 1px 굵기의 선이 흐려지거나 끊길 수 있다.
- 원래 파일 이름은 저장하지 않는다.
- 행사마다 한 장이다. 바꾸면 이전 파일을 지운다. 이전 주소는 바로 실패할 수 있다.
- 도면을 올리거나 지워도 행사의 `revision`·`updatedAt`(03 §3.5)은 바뀌지 않는다. 도면은 행사 본문이 아니다.

### 2.4 응답

- `200`과 §5의 본문이다. 방금 저장한 도면이고 `stagePlan`은 `null`이 아니다.
- `url`이 `null`이면 저장은 됐지만 주소를 만들지 못한 것이다. 화면은 `GET`을 다시 받는다.

## 3. 받기 (`GET`)

- 받을 수 있는 사람은 그 행사의 상세를 볼 수 있는 사람이다(03 §4). 등록자, PUBLIC 행사면 로그인한 모든 사용자, PRIVATE 행사면 03 §4의 조건을 모두 만족한 아티스트다.
- 행사 상태와 관계없다. 볼 수 있으면 취소한 행사, 시작한 행사, 지난 행사의 도면도 받는다.
- 검사 순서: `401` → `400 INVALID_EVENT_ID` → `404 EVENT_NOT_FOUND`(없음, 삭제됨, 볼 수 없는 PRIVATE) → `200`.
- 도면이 없으면 `200`과 `{"stagePlan": null}`이다. `404`는 행사를 볼 수 없을 때만 쓴다.
- 요청 한도를 쓰지 않는다.
- 행사 판정과 도면 조회는 한 시점의 값이다. 행사를 지우는 트랜잭션이 도면도 함께 지우므로 지운 행사의 도면이 보이는 순간은 없다.
- multipart 본문을 실은 `GET`은 인증보다 먼저 `415`다(00 §12).

## 4. 지우기 (`DELETE`)

- 본문이 없고 `204`를 준다. 도면이 없어도 `204`다.
- 지울 수 있는 사람은 그 행사의 등록자다. 행사 상태와 시작 여부는 보지 않는다(03 §5.6의 삭제와 같은 판정). 취소했거나 시작한 행사의 도면도 지울 수 있다.
- 검사 순서: `401` → `403 DEMO_WRITE_NOT_ALLOWED` → `429`(`EVENT_CHANGE`) → `400 INVALID_EVENT_ID` → `404 EVENT_NOT_FOUND` → `403 ACCESS_DENIED` → 잠금 대기 3초 초과·교착이면 `503 STAGE_PLAN_BUSY` → `204`.
- 저장소를 끈 서버에서도 `204`다. 도면은 바로 보이지 않게 되고, 파일은 저장소가 켜진 뒤 지운다.
- multipart 본문을 실은 `DELETE`는 인증보다 먼저 `415`다(00 §12).

## 5. 응답 본문과 주소

`PUT`·`GET`의 본문은 같은 모양이다.

| 필드 | 타입 | 뜻 |
|---|---|---|
| `stagePlan` | 객체 \| `null` | 무대 도면. 없으면 `null`(`GET`만) |
| `stagePlan.contentType` | 문자열 | 저장된 형식. 지금은 늘 `"image/jpeg"`다(PNG를 올려도 다시 그린 JPEG). 나중에 값이 늘 수 있다 |
| `stagePlan.byteSize` | 정수 | 저장된 파일의 바이트 수. 다시 그린 파일의 크기라 올린 파일과 다르다 |
| `stagePlan.url` | 문자열 \| `null` | 파일을 받을 서명 주소. `null`이면 주소를 만들지 못한 것이다 |

- 응답 모양은 늘 같다. 키를 빼지 않는다.
- 원래 파일 이름은 주지 않는다. 화면은 "무대 도면"과 형식(JPG), 크기를 보여 준다.
- `contentType`이 `image/`로 시작하면 `<img src>`에 넣는다. 모르는 값이면 그림으로 그리지 않고 새 탭으로 여는 링크만 둔다.
- 주소의 성질은 프로필 이미지 주소(16 §5)와 같다.
  - 불투명한 문자열이다. 화면은 주소의 모양(호스트, 쿼리 매개변수, 만료 시각)을 읽거나 기대지 않는다.
  - 길어야 10분(설정값) 쓸 수 있다. 최소 유효 시간은 약속하지 않는다. 열기에 실패하면 `GET`을 한 번 다시 받는다.
  - 같은 파일은 몇 분 동안 같은 주소를 받을 수 있다. 다시 볼 때 브라우저 캐시를 쓰게 하려는 것이다. 화면은 주소가 같은지 다른지에 기대지 않는다.
  - `null`이 되는 경우: 저장소를 끈 서버, 주소 만들기 실패. 이때도 상태 코드는 그대로이고 `contentType`·`byteSize`는 있다. 화면은 "지금은 열 수 없어요"처럼 열기를 막는다.
  - 주소로 받은 파일 응답은 `Cache-Control: private, must-revalidate`와 주소 만료 시각의 `Expires`를 가진다. 주소가 만료되면 브라우저는 재검증 없이 다시 쓰지 않는다.
  - 주소를 복사해 넘기면 받은 사람도 남은 시간 동안 볼 수 있다. 주소와 서명 값은 서버 로그에 남기지 않는다.
  - 도면을 지우거나 바꾸면 이전 주소는 바로 실패할 수 있다. 이미 받은 파일은 브라우저가 최대 10분 보여 줄 수 있다.

## 6. 응답 상태와 오류

오류 본문은 ADR-007의 `{code, message}`다. 표준 `413`(10MiB·36MiB 초과)과 `415`만 Spring 표준 `ProblemDetail`이다(ADR-007 §4.4, 00 §12).

| 상황 | HTTP | `code` |
|---|---|---|
| 토큰 없음·만료·서명 오류 | 401 | `AUTHENTICATION_REQUIRED` |
| 시연 서버에서 허용 목록 밖 계정의 `PUT`·`DELETE` | 403 | `DEMO_WRITE_NOT_ALLOWED` |
| `eventId`가 소문자 하이픈 UUID가 아님 | 400 | `INVALID_EVENT_ID` |
| `file` 파트가 없음, 두 번 보냄, 텍스트 파트로 보냄, 다른 파트가 있음, multipart 본문을 읽을 수 없음 | 400 | `VALIDATION_ERROR` |
| JPEG·PNG가 아님(PDF 포함. 파일 이름·`Content-Type`과 관계없음), 디코딩 실패, CMYK·YCCK JPEG, scan이 50개를 넘는 JPEG | 400 | `UNSUPPORTED_STAGE_PLAN_FORMAT` |
| 긴 변 8,192px 초과 또는 5,000만 화소 초과 | 400 | `STAGE_PLAN_DIMENSIONS_OUT_OF_RANGE` |
| 등록자가 아닌 사람의 PUBLIC 행사 `PUT`·`DELETE` | 403 | `ACCESS_DENIED` |
| 행사가 없음, 삭제됨. 볼 수 없는 PRIVATE 행사의 `GET`. 등록자가 아닌 사람의 PRIVATE 행사 `PUT`·`DELETE` | 404 | `EVENT_NOT_FOUND` |
| 취소한 행사의 `PUT` | 409 | `EVENT_CANCELLED` |
| 시작한 행사의 `PUT` | 409 | `EVENT_ALREADY_STARTED` |
| 파일이 10MiB를 넘거나 요청 전체가 36MiB를 넘음 | 413 | 없음. Spring 표준 `ProblemDetail` |
| multipart가 아닌 `PUT` 본문이나 `GET`·`DELETE` 본문이 64KiB를 넘음(인증 전) | 413 | `REQUEST_BODY_TOO_LARGE`(00 §12) |
| `PUT` 본문이 multipart가 아님. multipart 본문을 실은 `GET`·`DELETE` | 415 | 없음. Spring 표준 `ProblemDetail` |
| 행사 변경 요청 한도를 넘음 | 429 | `TOO_MANY_REQUESTS`, `Retry-After` 헤더 |
| 서버 오류(디코딩 중 메모리 부족 같은 JVM 오류 포함). 저장 결과를 확인하지 못함 | 500 | `INTERNAL_SERVER_ERROR` |
| 저장소를 쓰지 않게 설정한 서버(`PUT`). 저장소 오류 | 503 | `STAGE_PLAN_UNAVAILABLE` |
| 처리 자리 대기나 잠금 대기가 3초를 넘음, 교착. `Retry-After` 없음 | 503 | `STAGE_PLAN_BUSY` |

- 크기를 넘은 사진(`STAGE_PLAN_DIMENSIONS_OUT_OF_RANGE`)은 화면이 줄여서 다시 올리면 된다. 형식 오류(`UNSUPPORTED_STAGE_PLAN_FORMAT`)는 다른 파일을 골라야 한다. 그래서 두 `code`를 나눈다.
- PDF에 따로 `code`를 두지 않는다. 사용자가 할 일(JPG·PNG로 바꿔 올리기)이 다른 형식 오류와 같기 때문이다.
- `STAGE_PLAN_UNAVAILABLE`은 기다려도 풀리지 않을 수 있는 상태(저장소 꺼짐·오류)이고, `STAGE_PLAN_BUSY`는 잠시 붐빈 상태다.
- 위 표에 없는 공통 응답(예: DB 연결을 얻지 못함)은 00 §8을 따른다.

## 7. 요청 한도

- `PUT`·`DELETE`는 행사 변경 한도(`EVENT_CHANGE`, 03 §5.7)를 행사 수정·취소·삭제와 함께 쓴다. 연달아 10건, 그 뒤 1분마다 1건이다(설정값).
- 세는 시점은 00 §8과 03 §5.7과 같다. `401`, `403 DEMO_WRITE_NOT_ALLOWED`, multipart가 아닌 `PUT`의 `415`, `429`는 세지 않는다. 그 뒤의 거절(`400`·`403`·`404`·`409`·`413`·`503`)은 1회로 센다.
- `GET`은 한도가 없다.
- 등록 화면에서 행사를 등록하고 도면을 올리면 등록 한도 1회와 변경 한도 1회를 쓴다.
- `429`는 자동으로 다시 보내지 않고 `Retry-After`로 남은 시간을 보여 준다.

## 8. 동시 요청과 행사 변경

- 같은 행사의 `PUT` 두 개가 겹치면 둘 다 `200`이고 나중에 저장된 것이 남는다. 먼저 받은 응답의 주소는 곧 실패할 수 있다.
- `PUT`과 `DELETE`: `PUT`의 `200`을 받은 뒤 보낸 `DELETE`는 그 도면을 지운다. `PUT`이 파일을 처리하는 동안 `DELETE`가 끝나면, 그 뒤 `PUT`이 저장한 도면이 남는다. 화면은 올리기가 끝난 뒤 지우기를 보낸다.
- 행사 취소·수정과 `PUT`: 저장 직전에 행사 행을 잠그고 다시 판정한다. `PUT`이 저장하기 전에 취소가 끝나면 `409 EVENT_CANCELLED`이고 올린 파일은 지운다. 행사 수정은 도면에 영향이 없다.
- 행사 삭제: 행사를 지우면(EVENT_PARTNER 탈퇴로 지워지는 경우 포함) 같은 트랜잭션에서 도면도 지운다. 파일은 그 뒤 정리 작업이 따로 지운다. 보통 몇 분 안이지만, 저장소 장애나 대기열이 밀리면 더 늦어진다(실패하면 1·2·4…분, 최대 1시간 간격으로 다시 시도한다). 삭제가 먼저 끝나면 `PUT`은 `404 EVENT_NOT_FOUND`이고 올린 파일은 지운다.
- 행사 취소: 도면을 남긴다. 볼 수 있는 사람은 계속 받는다. 바꾸기(`PUT`)는 `409`이고 지우기(`DELETE`)는 된다.

## 9. 화면 흐름

1. 등록: `POST /api/v1/events`(03 §5.3)가 `201`을 받고 고른 파일이 있으면 `PUT …/stage-plan`을 보낸다.
   - `PUT`이 실패해도 행사는 등록됐다. 화면은 "행사는 등록됐어요. 무대 도면은 수정 화면에서 다시 올려 주세요"처럼 알리고, 행사 등록을 다시 보내지 않는다.
2. 수정: 화면을 열 때 `GET`으로 지금 도면을 보여 준다. 바꾸면 `PUT`, 지우면 `DELETE`다. 행사 수정(`PUT /api/v1/events/{eventId}`)과 따로 보낸다.
   - 시작했거나 취소한 행사는 `PUT`이 `409`다. 바꾸기 버튼을 막고 지우기만 둔다.
   - 공개 범위(03의 `visibility`)와 도면을 함께 바꾸면 보내는 순서를 지킨다. 좁힐 때(PUBLIC → PRIVATE)는 행사 수정이 `200`을 받은 뒤 도면 `PUT`·`DELETE`를 보낸다. 넓힐 때(PRIVATE → PUBLIC)는 도면 `PUT`·`DELETE`가 성공한 뒤 행사 수정을 보낸다. 거꾸로 보내면 그사이 바뀌기 전 공개 범위로 도면이 보인다.
   - 앞 요청이 실패하거나 응답을 받지 못하면 뒤 요청을 보내지 않는다. 행사 상세와 `GET …/stage-plan`을 다시 받아 지금 상태를 보여 주고 사용자가 다시 저장하게 한다.
3. 상세: `GET`을 부른다. `stagePlan`이 `null`이면 도면 칸을 숨긴다. 이름은 "무대 도면", 종류는 `contentType`(지금은 JPG), 크기는 `byteSize`로 보여 준다.
4. 파일 고르기: 고를 수 있는 형식과 안내는 JPG·PNG, 10MB 이하다. PDF를 고르게 하지 않는다.
5. 오류 안내 예시:

| 응답 | 안내 |
|---|---|
| `413` | "10MB 이하 파일만 올릴 수 있어요" |
| `400 UNSUPPORTED_STAGE_PLAN_FORMAT` | "JPG·PNG 파일만 올릴 수 있어요. PDF 도면은 이미지로 바꿔 올려 주세요" |
| `400 STAGE_PLAN_DIMENSIONS_OUT_OF_RANGE` | "사진이 너무 커요. 줄여서 올려 주세요" |
| `409 EVENT_CANCELLED`·`EVENT_ALREADY_STARTED` | "취소했거나 시작한 행사의 도면은 바꿀 수 없어요" |
| `503 STAGE_PLAN_BUSY` | "잠시 뒤 다시 시도해 주세요" |
| `503 STAGE_PLAN_UNAVAILABLE` | "지금은 도면을 저장할 수 없어요" |

6. 자동으로 다시 보내지 않는다. 응답을 받지 못한 `PUT`을 사용자가 다시 보내면 마지막에 저장된 파일 한 장이 남는다. 응답을 받지 못한 `DELETE`는 다시 보내도 `204`다.

## 10. 테스트 기준

| # | 기준 |
|---|---|
| 1 | 등록자의 JPEG·PNG `PUT`은 `200`이고 본문이 `stagePlan` 하나(`contentType` `image/jpeg`, `byteSize`, `url`)다. 응답 머리글이 `Cache-Control: no-store`다 |
| 2 | PDF(`%PDF-`로 시작하는 파일)는 파일 이름 `stage.jpg`·파트 `Content-Type: image/jpeg`로 보내도 `400 UNSUPPORTED_STAGE_PLAN_FORMAT`이고 저장소에 객체를 만들지 않는다. JPEG 바이트를 `stage.pdf`·`application/pdf`로 보내면 `200`이다 |
| 3 | 검사 순서(§2.2): 토큰 없음 `401`, 허용 목록 밖 `403 DEMO_WRITE_NOT_ALLOWED`, JSON 본문 `415`(한도를 쓰지 않음), 한도 초과 `429`, `INVALID_EVENT_ID`, 없는·삭제한·남의 PRIVATE 행사 `404`, 남의 PUBLIC 행사 `403`, 취소 `409 EVENT_CANCELLED`, 시작 `409 EVENT_ALREADY_STARTED`. 4~4-3의 거절은 파트를 읽지 않고 저장소에 객체를 만들지 않는다 |
| 4 | §6의 `400` 경우마다 그 `code`다. 10MiB + 1바이트 파일은 `413`(`ProblemDetail`)이다 |
| 5 | 저장소 꺼짐 `503 STAGE_PLAN_UNAVAILABLE`, 처리 자리 없음 `503 STAGE_PLAN_BUSY`. 프로필 이미지 올리기가 자리 2개를 잡고 있으면 도면 `PUT`이 `503 STAGE_PLAN_BUSY`다 |
| 6 | 저장된 사진은 JPEG이고 긴 변이 2,048px 이하이며 메타데이터가 없다. 디코딩 중 JVM 오류는 `400`이 아니라 `500`이다 |
| 7 | `GET`: 등록자, PUBLIC 행사의 다른 로그인 사용자, 조건을 만족한 아티스트(PRIVATE)는 `200`이다. 조건에 맞지 않는 PRIVATE, 지운 행사는 `404`다. 취소·시작한 행사도 `200`이다. 도면이 없으면 `{"stagePlan": null}`이다. 한도를 쓰지 않는다 |
| 8 | `DELETE`는 도면이 있어도 없어도 `204`다. 취소·시작한 행사도 `204`, 남의 PUBLIC 행사는 `403`, 남의 PRIVATE 행사는 `404`다. 저장소를 끈 서버에서도 `204`다. multipart 본문을 실으면 토큰이 없어도 `415`다 |
| 9 | 행사를 지우면 같은 트랜잭션에서 도면이 사라지고 파일이 저장소에서 지워진다. 행사를 취소하면 도면이 남는다 |
| 10 | 같은 행사의 `PUT` 두 개를 동시에 보내면 둘 다 `200`이고 도면은 한 장이다 |
| 11 | 주소 만들기가 실패해도 `PUT`·`GET`은 `200`이고 `url`만 `null`이다. 주소로 받은 파일 응답이 `Cache-Control: private, must-revalidate`와 주소 만료 시각의 `Expires`를 가진다 |
| 12 | 행사 수정과 도면 `PUT`·`DELETE`를 섞은 11번째 요청은 `429`와 `Retry-After`다 |

- 저장·대기열·트리거의 세부 경우는 [ADR event_stage_plan/00](../adr/event_stage_plan/00_event_stage_plan_api.md) "테스트 기준"에 있다.

## 11. 예시

올리기:

```http
PUT /api/v1/events/0193f0a2-6c1d-7b5e-9a3f-2c4d5e6f7a8b/stage-plan
Authorization: Bearer <access token>
Content-Type: multipart/form-data; boundary=x

--x
Content-Disposition: form-data; name="file"; filename="stage.png"
Content-Type: image/png

(PNG 바이트)
--x--
```

```json
{
  "stagePlan": {
    "contentType": "image/jpeg",
    "byteSize": 482113,
    "url": "https://<서명 주소>"
  }
}
```

도면이 없는 행사의 받기:

```json
{
  "stagePlan": null
}
```

PDF를 올린 경우(파일 이름·`Content-Type`과 관계없음):

```json
{
  "code": "UNSUPPORTED_STAGE_PLAN_FORMAT",
  "message": "읽을 수 있는 JPEG·PNG 이미지만 올릴 수 있습니다."
}
```

## 12. 함께 바뀌는 문서

- [00 API 공통 규칙](./00_conventions.md) §8·§12: 이 경로를 파일 업로드 API에 더하는 줄(이 PR).
- [03 행사 API](./03_events.md): 바꾸지 않는다. 도면은 별도 자원이고 행사 본문·응답에 칸이 없다.
- SSOT `EVT-042` 선택정보에 "무대 도면" 행, `authentication/02` D4 표의 행, 배포·초기화 runbook, 악성 파일 검사(NSU-194)에 넣을 문장은 ADR "넘기는 것"에 있다. 각 담당이 반영한다.
- 악성 파일 검사(NSU-194) 뒤 PDF를 받기로 하면 §2.1·§2.2·§2.3·§5·§6·§9와 화면 안내가 바뀐다(ADR D3).

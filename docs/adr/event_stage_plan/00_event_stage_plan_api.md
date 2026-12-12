# ADR event_stage_plan/00: 행사 무대 도면 API

- 상태: 확정(2026-12-12, NSU-258, 설계 세션 design-nsu-258). Codex 설계 리뷰 grill 20261212T053452Z-3fc83f17: 1차 지적 8건, 확인 2건 반영 뒤 승인.
- 계약: [docs/api/20_event_stage_plan.md](../../api/20_event_stage_plan.md)
- 선례: [ADR profile_image/00](../profile_image/00_profile_image_api.md)(이하 "프로필 ADR"), 계약 [16](../../api/16_profile_image.md)
- 관련: 계약 [03](../../api/03_events.md) §4·§5.6·§5.7, SSOT `STORAGE-101`·`SEC-118`(v1.28)·`SEC-120`·`EVT-042`, NSU-194(악성 파일 검사), [authentication/02](../authentication/02_account_withdrawal.md) D4·D8, PR #428(NSU-167 회원 탈퇴)
- 사람이 정한 것: Q1 보는 사람, Q2 PDF(2026-12-12 사용자 결정, 지휘 세션 경유). 나머지는 근거 문서와 아래 비교표로 설계 세션이 정했다.

## Decision

| # | 결정 |
|---|---|
| D1 | 무대 도면은 행사의 하위 자원 `/api/v1/events/{eventId}/stage-plan`(`PUT` 올리기·교체, `GET` 받기, `DELETE` 지우기)이다. 행사 본문·행사 상세 응답(03)에는 칸을 두지 않고, 도면을 바꿔도 행사 `revision`은 그대로다. 코드는 새 패키지 `com.nsu.capstone.stageplan`이다 |
| D2 | 받는 사람은 행사 상세를 볼 수 있는 사람(`EventAccess` `VIEW`)이다. 올리기는 수정 판정(`UPDATE`: 등록자, 취소·시작 전), 지우기는 삭제 판정(`DELETE`: 등록자, 상태 무관)을 그대로 쓴다(사용자 결정 Q1) |
| D3 | 악성 파일 검사(NSU-194) 전까지 JPEG·PNG만 받는다. PDF는 내용으로 판별해 `400 UNSUPPORTED_STAGE_PLAN_FORMAT`으로 거절한다(사용자 결정 Q2). NSU-194 뒤에 다시 정한다 |
| D4 | 사진은 서버가 다시 그려 긴 변 2,048px 이하 JPEG(품질 0.85, 메타데이터 없음)로 저장한다. 펼친 픽셀 버퍼는 48MiB 이하로 묶고, 넘으면 픽셀을 건너뛰며 읽는다 |
| D5 | 프로필 이미지의 코덱·디코딩 자리를 `global/image`로 옮겨 함께 쓴다. 디코딩 자리는 서버마다 2개를 두 기능이 나눈다 |
| D6 | 저장소·서명·정리 작업 코드는 `stageplan`에 복사한다(`shortcut:`). 같은 버킷의 `private/event-stage-plans/` prefix, 설정과 켜고 끄기는 따로다 |
| D7 | 표 `event_stage_plans`와 삭제 대기열 `event_stage_plan_deletions`(V37)를 만든다. 도면 행이 지워지거나 키가 바뀌면 트리거가 옛 키를 대기열에 넣고, 행사를 소프트 삭제하면 `events` 트리거가 같은 트랜잭션에서 도면 행을 지운다(READ COMMITTED만 허용) |
| D8 | 올리기는 본문을 읽기 전에 짧은 트랜잭션으로 행사를 판정하고, 저장은 프로필 ADR D7의 순서(의도 기록 → 저장소 PUT → 짧은 트랜잭션에서 재판정·의도 회수·upsert → 옛 객체 삭제)를 따른다 |
| D9 | `GET`은 도면이 없으면 `200 {"stagePlan": null}`이다. 판정과 행 조회는 한 스냅숏(REPEATABLE READ 읽기 전용)이고 서명은 트랜잭션 밖에서 한다 |
| D10 | `PUT`·`DELETE`는 행사 변경 한도 `EVENT_CHANGE`를 행사 수정·취소·삭제와 함께 쓴다. `GET`은 한도가 없다 |
| D11 | 새 오류 `code`는 4개다: `UNSUPPORTED_STAGE_PLAN_FORMAT`·`STAGE_PLAN_DIMENSIONS_OUT_OF_RANGE`(400), `STAGE_PLAN_UNAVAILABLE`·`STAGE_PLAN_BUSY`(503). PDF 전용 `code`는 두지 않는다 |

### 배포 때 필요한 것

| # | 할 일 | 담당 |
|---|---|---|
| H1 | 환경 변수 `STAGE_PLAN_STORAGE_ENABLED`(기본 `false`), `STAGE_PLAN_STORAGE_BUCKET`(프로필 이미지와 같은 버킷), `STAGE_PLAN_STORAGE_REGION`(기본 `ap-northeast-2`). `.env.example`에 넣을 줄은 "넘기는 것" N4 | 강석윤 님 |
| H2 | 앱 IAM 역할에 `private/event-stage-plans/*`의 `PutObject`·`GetObject`·`DeleteObject`. 기동 검사가 버킷의 `GetBucketVersioning`을 부르므로 그 권한도 필요하다(프로필 이미지 저장소를 켠 역할이면 이미 있다). 초기화 운영자 역할도 이 prefix를 지울 수 있어야 한다 | 강석윤 님 |
| H3 | nginx에 이 경로 블록을 더한다: `location ~ ^/api/v1/events/[^/]+/stage-plan$ { client_max_body_size 11m; client_body_timeout 10s; proxy_pass $nsu_backend; }`. 정규식 location은 `/api/` 블록의 `proxy_pass`를 이어받지 않으므로 `proxy_pass`를 꼭 넣는다(곡 업로드 블록과 같은 모양, 버퍼링은 기본값 on). 배포 뒤 nginx를 거쳐 `PUT`·`GET`·`DELETE`가 각각 `200`·`200`·`204`인지 확인한다 | 강석윤 님 |
| H4 | 시연 초기화 3단계에서 `private/event-stage-plans/` prefix를 비운다(`demo_reset`) | 강석윤 님 |
| H5 | 저장소를 켜기 전에 메모리를 잰다(D4 "메모리"). 구현 세션이 잰 값을 PR에 적는다 | 구현 세션 |
| H6 | 마이그레이션은 PostgreSQL 18 이상이 필요하다(프로필 이미지 V29와 같은 조건, 시연 RDS 18.7) | 확인만 |

### 범위 밖

- PDF(D3, NSU-194 뒤), 한 행사에 여러 장, 원래 파일 이름, 썸네일, 관리자 화면, 악성 파일 검사 자체(NSU-194).
- 행사 상세 응답에 도면 칸 넣기(D9), 범용 첨부 API(D1), 공용 저장소 모듈(D6).

## Context

- 화면은 이미 있다. 행사 등록·수정 화면의 `stage-plan-field.jsx`(한 장, JPG·PNG·PDF, 10MB, 바꾸기·지우기·크게 보기)와 행사 상세 `event-detail.jsx`의 도면 칸(이름·종류·크기·열기)이다. 서버 모드에서는 칸을 숨기고 있다(`event-form.jsx` 574행 안내).
- SSOT `EVT-042`의 선택 정보에는 무대 크기만 있고 무대 도면이 없다. 초안 행은 지휘 세션이 Linear에 반영한다("넘기는 것" N1).
- `STORAGE-101`: 파일은 Object Storage에, DB에는 키와 메타데이터만 둔다. `SEC-118` v1.28: 시연 동안은 바이러스 검사 대신 형식 판별·비공개 저장소로 막고, 검사는 허용 목록 밖 사용자가 파일을 올리기 전 등에 붙인다(NSU-194).
- 선례는 프로필 이미지다. 다시 그리는 코덱, 디코딩 자리 2개, 의도 기록과 삭제 대기열, 10분 서명 주소, 버킷 버전 관리 기동 검사, 탈퇴 트리거(V29)가 이미 운영 중이다. 코드는 `profileimage` 패키지 안에 package-private으로 있다.
- 행사 판정은 `EventAccess.load(eventId, userId, Operation)` 하나다. `VIEW`(잠금 없음, PRIVATE 판정 포함), `UPDATE`(행 `FOR UPDATE`, 등록자, 취소 → 시작 순서로 409), `DELETE`(행 `FOR UPDATE`, 등록자, 상태 무관). 호출자의 트랜잭션을 쓴다. 이 ADR은 `EventAccess`를 고치지 않는다.
- 행사 삭제는 소프트 삭제(`events.deleted_at`)다. 지금 쓰는 곳은 `EventService.delete`(READ COMMITTED) 하나이고, PR #428의 탈퇴 함수 `withdraw_account`가 EVENT_PARTNER의 행사를 소프트 삭제하는 두 번째 길을 더한다(READ COMMITTED 검사 포함).
- 시연 서버는 t3.small(메모리 2GiB) 한 대이고 JVM 힙은 기본값(약 512MiB)이다(`JAVA_TOOL_OPTIONS` 금지, demo_environment L4).
- 다른 세션과 나눈 것: 행사 엔티티·DTO·`EventController`·03 본문은 design-nsu-257이 고친다. 그래서 별도 하위 자원·별도 표로 파일이 겹치지 않게 했다.
- Linear priority가 Medium이라 `/pstack:architect`는 돌리지 않았다(engineering-router 2.2절). 열린 축은 "공용 코드로 옮길 범위" 하나였고 D5·D6의 비교표로 정했다.
- 외부 API 검토(`public-api-scout`): 외부 데이터·서비스가 필요 없다. 이미 쓰는 S3, Apache Tika, JDK ImageIO로 충분하다.

## Rationale

### D1 별도 하위 자원

| 관점 | 가. 하위 자원 `/events/{id}/stage-plan` (채택) | 나. 행사 등록·수정 본문에 multipart로 함께 | 다. 범용 첨부 API(먼저 올리고 id를 행사에 연결) |
|---|---|---|---|
| 정확성 | 행사 판정(`UPDATE`·`DELETE`·`VIEW`)을 그대로 쓴다. 행사 본문의 `revision`과 엮이지 않는다 | 파일 처리 실패가 행사 수정까지 실패시킨다. 03의 등록(JSON)·수정(`revision`) 계약이 바뀐다 | 연결 안 된 업로드와 연결 때의 소유자 판정을 따로 정해야 한다 |
| 보안 | 쓰기는 등록자, 받기는 행사 상세와 같은 사람 | 같다 | 업로드한 사람과 행사 등록자가 같은지 연결 때 다시 봐야 한다 |
| 성능 | 행사 수정 요청은 가볍게 남는다. 도면 요청만 무겁다 | 행사 수정마다 multipart 파싱과 큰 본문 상한 | 요청 2번(업로드, 연결) |
| 메모리 | 디코딩은 도면 요청에서만 | 행사 수정이 디코딩 자리를 다툰다 | 가와 같다 |
| 확장성 | 여러 장이 필요하면 하위 컬렉션으로 넓힌다 | 행사 본문이 계속 커진다 | 다른 첨부에도 쓸 수 있다(지금 수요 없음) |
| 운영 부담 | 차이 없음 | 03·design-nsu-257과 파일이 겹친다 | 연결 안 된 업로드를 정리하는 작업이 하나 더 |
| 사용자 경험 | 행사를 등록한 뒤 도면을 올린다. 도면이 실패해도 행사 등록은 남는다 | 한 번에 저장. 도면이 실패하면 행사도 저장되지 않는다 | 고를 때 바로 올려 진행률을 보일 수 있다 |
| 구현량 | 중간 | 많다(03·257 조정) | 많다 |

- 권장안이 이기는 관점: 정확성(행사 본문의 낙관적 잠금과 독립), 운영 부담(257과 파일이 겹치지 않음), 사용자 경험(도면 실패가 행사 등록을 막지 않음).
- 전문가라면: 수명과 크기가 다른 바이너리는 본 자원의 하위 자원으로 떼어 따로 쓴다. 프로필 이미지(`/me/profile-image`)도 같은 모양이다.
- `PUT`은 처음 올리기와 교체 모두 `200`이다. 화면이 둘을 가를 일이 없어 `201`을 쓰지 않는다(16과 같다).

### D2 보는 사람 (사용자 결정 Q1)

| 관점 | 가. 행사 상세를 볼 수 있는 사람 (결정) | 나. 등록자만 | 다. 등록자 + 지원·섭외 상대 |
|---|---|---|---|
| 정확성 | 03 §4 열람 규칙 하나(`EventAccess` `VIEW`) | 가장 단순 | 지원·섭외(NSU-256)가 아직 없어 지금은 나와 같고, 256 뒤 판정이 늘어난다 |
| 보안·개인정보 | 행사를 보는 사람 모두에게 보인다. 10분 서명 주소, 위치 정보 제거(D4) | 노출이 가장 작다 | 가와 나 사이 |
| 성능 | 상세 화면에서 요청 1번 더(DB 조회 1번 + 서버 안 서명) | 차이 없음 | 판정 조회가 더 붙는다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 전송은 S3가, 서버는 서명만 | 차이 없음 | 차이 없음 |
| 운영 부담 | 차이 없음 | 차이 없음 | 256과 계약을 맞춰야 한다 |
| 사용자 경험 | 아티스트가 지원 전에 무대를 보고 판단한다. 화면이 이미 이렇게 그려져 있다 | 아티스트 화면의 도면 칸이 늘 비어 기능 목적이 사라진다 | 지원 전에는 못 본다 |
| 구현량 | 적다 | 가장 적다 | 많다(256 뒤) |

- 권장안이 이기는 관점: 사용자 경험(화면이 이미 아티스트에게 보여 주는 구조), 정확성(행사 정보와 같은 열람 규칙 하나).
- 전문가라면: 도면은 행사 정보의 일부이므로 행사 상세와 같은 규칙을 따르고, 개인정보는 업로드 단계에서 위치 정보를 지워 줄인다.
- 등록자가 아닌 사람이 PRIVATE 행사의 도면을 받으면 행사 상세 열람과 같은 INFO 로그를 남긴다(ADR event_management/06 결정 8과 같은 기록).
- 공개 범위(03의 `visibility`)와 도면은 따로 바뀐다(D1). 서버는 두 요청을 묶지 않으므로 계약 20 §9가 화면의 순서를 정한다. 좁힐 때(PUBLIC → PRIVATE)는 행사 수정이 성공한 뒤 도면을 보내고, 넓힐 때(PRIVATE → PUBLIC)는 도면 교체·삭제가 성공한 뒤 행사 수정을 보낸다. 앞 요청이 실패하거나 결과를 모르면 뒤 요청을 보내지 않고 두 자원을 다시 읽는다. 이미 발급한 주소는 공개 범위를 좁혀도 남은 시간(최대 10분) 동안 열린다(16과 같은 한계).

### D3 형식: 검사 전까지 JPEG·PNG만 (사용자 결정 Q2)

| 관점 | 가. PDF를 받고 다른 사용자도 연다 | 나. NSU-194 전까지 JPG·PNG만 (결정) | 다. PDF를 받되 NSU-194 전까지 등록자만 연다 |
|---|---|---|---|
| 정확성 | `SEC-118` v1.28의 시점 규칙을 쓰기 허용 목록으로 지킨다는 해석이 필요하다 | 해석이 필요 없다 | 해석이 필요 없다 |
| 보안 | 올린 바이트가 검사 없이 다른 사용자에게 간다. 받은 사람이 내려받아 외부 PDF 프로그램으로 여는 것은 막지 못한다 | 사용자가 보낸 바이트가 남에게 가지 않는다(모두 다시 그린 JPEG) | 남에게는 가지 않지만 PDF를 저장한다 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | NSU-194가 이미 저장된 PDF도 검사해야 한다 | NSU-194 뒤 PDF를 여는 변경을 한 번 더 낸다. 소급 검사할 파일이 없다 | 가와 같은 소급 검사 + 형식별 열람 규칙 |
| 사용자 경험 | 정식 도면(CAD 출력)을 그대로 올린다 | PDF 도면은 이미지로 바꿔 올려야 한다. 화면 안내를 바꾼다 | 아티스트가 PDF 도면을 못 본다 |
| 구현량 | 적다 | 가장 적다 | 많다 |

- 결정 이유: 사진은 서버가 다시 그려 사용자가 보낸 바이트가 남지 않는다. PDF는 다시 만들 라이브러리가 없어 올린 바이트가 그대로 다른 사용자에게 전달되고, 그 바이트를 검사하는 장치(NSU-194)가 아직 없다.
- 판별: 형식은 내용(앞 바이트)으로만 가른다. 파일 이름과 파트의 `Content-Type`은 보지 않는다. 프로필 이미지와 같은 판별(Tika)을 쓰므로 PDF는 JPEG·PNG가 아닌 다른 파일과 같이 `UNSUPPORTED_STAGE_PLAN_FORMAT`이다.
- 다시 여는 조건: NSU-194의 업로드 검사가 이 경로(`PUT …/stage-plan`)에 붙어, 검사에 걸린 파일을 저장 전에 거절할 수 있을 때. 그때 PDF를 받을지(이 표의 가·다)를 사용자에게 다시 묻는다.
- 그때 바꿀 것:
  1. 계약 20 §2.1·§2.2·§2.3·§5·§6·§9: 허용 형식, PDF 판별(첫 5바이트 `%PDF-`만 PDF로 본다), 바이트 그대로 저장, `contentType` 값 `application/pdf`, 오류 안내.
  2. 표: `event_stage_plans`에 `content_type` 열(기존 행은 `image/jpeg`). 객체 메타데이터에 `Content-Disposition: inline`.
  3. 처리: PDF는 다시 그리지 않으므로 디코딩 자리 대신 검사 결과를 기다린다. 지금은 PDF를 저장하지 않으므로 소급 검사할 파일이 없다.
  4. 화면: 안내 "JPG · PNG · PDF, 10MB 이하", 파일 고르기의 `accept`, PDF 미리 보기 분기를 되살린다(이성범 님).
  5. 한계 기록: 받은 사람이 내려받아 외부 PDF 프로그램으로 여는 것은 서버가 막지 못한다. 그때의 ADR에 받아들인 위험으로 적는다.

### D4 사진을 다시 그려 긴 변 2,048px JPEG로

| 관점 | 가. 다시 그려 긴 변 2,048px (채택) | 나. 원본 그대로 저장(형식 판별만) | 다. 다시 그리되 크기 유지(긴 변 최대 8,192px) |
|---|---|---|---|
| 정확성 | 올린 형식과 관계없이 JPEG 하나. EXIF 방향을 바로 세운다 | 형식이 섞이고 방향 처리가 브라우저마다 다르다 | 가와 같다 |
| 보안 | 사용자가 보낸 바이트가 남지 않는다(EXIF·GPS, 여러 형식을 겹친 파일, 숨긴 데이터 제거). 검사 전에도 남에게 건넬 수 있는 형태다 | 보낸 바이트가 검사 없이 다른 사용자에게 간다. 위치 정보가 남는다 | 가와 같다 |
| 성능 | 큰 사진은 다시 그리기에 수백 ms. 받는 파일이 작다(대개 1MB 안팎) | 처리 없음. 받는 파일이 최대 10MiB | 인코딩이 느리고 받는 파일이 수 MB |
| 메모리 | 자리 하나에 약 80~90MiB(아래 "메모리") | 거의 없음 | 출력 버퍼만 최대 256MiB(8,192²×4). 2GiB 서버에서 위험 |
| 확장성 | 저장·전송량이 작다 | 크다 | 크다 |
| 운영 부담 | 코덱을 프로필 이미지와 함께 유지한다 | 적다 | 가와 같다 |
| 사용자 경험 | 노트북·휴대폰 화면에서 도면을 읽기에 충분하다. 아주 촘촘한 도면의 작은 글자는 흐려질 수 있어, 화면이 2,048px로 줄여 올리기를 권한다 | 원본 해상도 | 원본에 가깝다 |
| 구현량 | 적다(코덱 재사용) | 가장 적다 | 적다 |

- 권장안이 이기는 관점: 보안(검사 없이 남에게 건넬 수 있는 유일한 형태), 메모리(2GiB 서버), 성능(받는 파일 크기).
- 전문가라면: 신뢰하지 않는 이미지는 서버에서 다시 그려 픽셀만 남기고, 출력 크기는 화면 표시 크기에 맞춘다.
- 2,048px인 이유: 노트북 화면 너비(1,920~2,560px)의 전체 화면 보기에 맞는다. 4,096px이면 출력 버퍼가 64MiB로 늘어 자리 두 개에서 96MiB를 더 쓴다.

**픽셀 버퍼 상한(48MiB)**. 입력 상한(긴 변 8,192px, 5,000만 화소)은 프로필 이미지와 같다. 프로필 이미지는 출력이 512px이라 건너뛰는 간격(step)이 `max(1, ⌊긴 변 / 1,024⌋)`이고, 펼친 이미지가 늘 2,047×2,047 이하였다. 도면은 출력이 2,048px이라 같은 식이면 5,000만 화소를 그대로 펼친다(16비트 RGBA PNG면 약 400MB). 그래서 간격을 다음처럼 정한다.

- `step₀ = max(1, ⌊긴 변 / (2 × 출력 긴 변)⌋)`
- `⌈W / step⌉ × ⌈H / step⌉ × b ≤ 48MiB`가 될 때까지 step을 1씩 늘린다. `b`는 디코더가 실제로 만들 출력 이미지의 픽셀 하나의 바이트 수다. 머리말의 원본 형식이 아니라, `ImageReader`가 기본 출력으로 쓸 타입(`getImageTypes(0)`의 첫 값)의 샘플 모델에서 읽는다(4보다 작으면 4로 센다). PNG의 `tRNS`는 메타데이터를 생략해도 읽히므로, 투명색이 있는 16비트 RGB PNG는 원본 6바이트가 아니라 출력 8바이트로 센다. 회색+투명 PNG는 밝기 보존 변환(`keepGrayBrightness`)이 4바이트 사본을 하나 더 만들므로 그만큼 더한다.
- 프로필 이미지는 2,047²×8 = 약 33.5MB라 늘 `step₀`에서 끝난다. 동작이 바뀌지 않는다(테스트 C2).
- 건너뛰어 읽으면 1px 굵기의 선이 흐려지거나 끊길 수 있다. 계약 20 §2.1이 화면에 2,048px로 줄여 올리기를 권하는 이유다.

**메모리**. 자리 하나의 힙은 원본 바이트 10MiB + 펼친 픽셀 48MiB 이하 + 출력 16MiB(2,048²×4) + 인코딩 버퍼로 약 80~90MiB다. 자리 2개가 모두 도면이면 약 160~180MiB다(프로필 이미지만 쓸 때는 프로필 ADR D4 실측 64~96MiB). 진행형 JPEG의 네이티브 메모리(프로필 ADR D4 실측: 2개 동시 461MiB(4:2:0)·746MiB(4:4:4))는 자리 수가 그대로라 늘지 않는다(D5). 다시 그린 JPEG는 저장소 PUT이 끝날 때까지 힙에 남는다. PUT이 끝나면 길이만 남기고 배열을 놓아, DB 저장과 옛 객체 삭제를 기다리는 동안에는 잡지 않는다. 그래서 자리를 놓은 뒤 저장을 기다리는 도면 수를 "올리기 자리"(서버마다 4개, 3초 대기 뒤 `503 STAGE_PLAN_BUSY`)로 묶는다. 올리기 자리는 디코딩 자리보다 먼저 잡고 저장소 PUT이 끝나면 놓는다. 저장을 기다리는 바이트는 4 × JPEG 한 장(실제로는 수 MB, CHECK 상한 10MiB)으로 40MiB 이하다. 구현 세션은 50MP JPEG·16비트 PNG 두 장을 동시에 올리고, 저장소 응답을 늦춘 채 여러 장이 디코딩을 마치는 경우까지 힙 최대치와 RSS를 재고(H5), 기준선(앱이 뜬 뒤 GC 후 힙)을 뺀 증가분이 200MiB를 넘으면 설계 세션에 알린다. 2026-12-12 구현 세션 실측(-Xmx256m, PUT 2초 지연, 50MP JPEG·16비트 RGBA PNG 8장 동시): 증가분 147MiB(GC 후 최대 226MiB − 기준선 79MiB), RSS 최대 668~710MiB, OOM 없음, 5장 200·3장 503 BUSY. 그때의 대안은 상한을 32MiB로 낮추기다.

### D5 코덱과 디코딩 자리를 `global/image`로 옮겨 함께 쓰기

| 관점 | 가. 옮겨서 함께 쓰고 자리 2개 공유 (채택) | 나. 코덱 복사, 자리도 따로(2+2) | 다. 코덱 복사, 자리만 공유 |
|---|---|---|---|
| 정확성 | 판별·디코딩·방향 규칙이 한 곳이다. 프로필 이미지 테스트가 공용 코드를 그대로 검사한다 | 두 사본이 갈라질 수 있다 | 나와 같다 |
| 보안 | 디코더 방어(scan 상한, 메타데이터를 읽지 않음, CMYK 거절, JVM 오류의 500)를 한 번 고치면 둘 다 고쳐진다 | 사본마다 고쳐야 한다 | 나와 같다 |
| 성능 | 둘이 몰리면 서로 기다린다(3초 뒤 503) | 서로 기다리지 않는다 | 가와 같다 |
| 메모리 | 서버 전체 동시 디코딩이 2개로 남는다. 진행형 JPEG 네이티브 최대치가 늘지 않는다 | 동시 4개. 네이티브 최대치가 약 1.5GiB로 2GiB 서버를 넘을 수 있다 | 가와 같다 |
| 확장성 | 다음 이미지 기능도 같은 자리를 쓴다 | 기능마다 메모리 상한이 늘어난다 | 가와 같다 |
| 운영 부담 | 자리 설정 하나(`image-decode.*`) | 설정 둘 | 가와 같다 |
| 사용자 경험 | 두 기능이 동시에 몰리는 일은 시연 규모에서 드물다. 몰리면 몇 초 뒤 다시 시도 | 덜 기다린다 | 가와 같다 |
| 구현량 | 중간(옮기기, 오류 코드를 인자로, 프로필 테스트의 import 수정) | 적다 | 적다 |

- 권장안이 이기는 관점: 메모리(2GiB 서버의 네이티브 최대치 유지), 보안(디코더 방어가 한 곳).
- 전문가라면: 신뢰하지 않는 입력을 펼치는 디코더는 한 벌만 두고, 동시성은 기능별이 아니라 서버 자원 기준으로 묶는다.
- 옮기는 것: `ProfileImageCodec` → `ImageNormalizer`(출력 긴 변·형식 오류·크기 오류를 생성자로), `JpegStructure`, `NormalizedImage`, `DecodeSlots`(바쁨 오류를 호출마다 받는다). 설정 `profile-image.decode-slots`·`decode-slot-wait`와 그 기동 검사(1 이상, 음수 아님)는 `image-decode.slots`·`slot-wait`로 옮긴다. 기본값(2, 3초)은 그대로다. 옛 키가 환경(속성 파일, 환경 변수 `PROFILE_IMAGE_DECODE_SLOTS` 등)에 남아 있으면 서버를 띄우지 않고 새 키 이름을 안내한다. 낮춰 둔 값이 조용히 기본값 2로 바뀌지 않게 하려는 것이다. 지금 저장소의 설정·배포 문서에는 옛 키를 덮어쓰는 곳이 없다.
- 프로필 이미지 파일은 김동엽이 만든 파일이다. 옮겨도 프로필 이미지 동작과 계약 16은 바뀌지 않는다.

### D6 저장소·서명·정리 작업은 복사

| 관점 | 가. `stageplan`에 복사 (채택, `shortcut:`) | 나. 지금 공용 저장소 모듈로 일반화 | 다. 프로필 이미지 클래스를 공개해 그대로 쓰기 |
|---|---|---|---|
| 정확성 | 운영 중인 코드를 옮기고 표 이름·prefix만 바꾼다 | 일반화하며 운영 중인 프로필 이미지 경로가 바뀔 위험이 있다 | 표 이름·prefix가 박혀 있어 그대로는 못 쓴다 |
| 보안 | 같은 버킷, 다른 prefix. 같은 기동 검사(버전 관리 꺼짐) | 같다 | 같다 |
| 성능 | 정리 작업 2개가 1분마다(각 쿼리 1번) | 1개 | 가와 같다 |
| 메모리 | S3 클라이언트 2개(각 수 MB) | 1개 | 1개 |
| 확장성 | 세 번째 파일 기능 때 합친다 | 바로 넓힐 수 있다 | 낮다 |
| 운영 부담 | 설정·환경 변수가 따로라 기능마다 켜고 끈다 | 설정 하나 | 가와 같다 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 적다(복사 약 400줄과 테스트) | 많다(프로필 이미지 리팩터링과 회귀 테스트) | 중간 |

- 권장안이 이기는 관점: 정확성(운영 중인 경로를 건드리지 않음), 운영 부담(따로 켜고 끔), 구현량.
- 전문가라면: 두 번째 사례는 복사하고 차이를 기록한 뒤, 세 번째 사례에서 공통점이 확인될 때 추상화한다.
- 복사한 클래스 머리에 `shortcut: 프로필 이미지 저장·서명·정리 코드를 복사했다, 세 번째 파일 기능을 만들 때 global로 합친다`를 단다.
- 프로필 이미지와 다른 점: 키 prefix `private/event-stage-plans/`, 표 이름, 설정 접두어 `stage-plan`, 대기열 넣기를 앱이 아니라 트리거가 한다(D7).

### D7 표와 트리거

| 관점 | 가. `events` 트리거가 같은 트랜잭션에서 도면 행을 지움 (채택) | 나. 행사를 지우는 코드마다 명시 호출 | 다. 지우지 않고 정리 작업이 지운 행사의 도면을 찾음 |
|---|---|---|---|
| 정확성 | 행사를 지우는 모든 길(`EventService.delete`, PR #428 탈퇴, 앞으로 생길 길)에 걸린다. 지운 행사의 도면 행이 남는 순간이 없다 | 길마다 빠뜨릴 수 있다. 탈퇴 함수는 다른 PR의 SQL이다 | 다음 주기까지 행이 남는다(열람은 행사 판정이 막는다) |
| 보안 | 탈퇴한 등록자의 파일이 같은 트랜잭션에서 파기 대기열로 간다 | 빠뜨리면 파일이 남는다 | 주기만큼 늦다 |
| 성능 | 행사 삭제에 DELETE 1번(기본키) | 같다 | 주기마다 조인 쿼리 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 행사 수에 비례하는 조회 |
| 운영 부담 | 행사 소프트 삭제는 READ COMMITTED여야 한다(트리거가 검사해 실패시킨다) | `EventService`(257 영역 옆)·#428과 파일이 겹친다 | 작업이 하나 더 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 적다(함수 1개) | 중간 | 중간 |

- 권장안이 이기는 관점: 정확성(모든 삭제 길), 운영 부담(다른 세션·PR과 파일이 겹치지 않음).
- 전문가라면: 부모 행의 생명주기를 따르는 파생 데이터는 부모의 상태 변화와 같은 트랜잭션에서 DB가 정리하고, 그 전제(격리 수준)는 트리거 안에서 검사한다.
- READ COMMITTED만 허용하는 이유: REPEATABLE READ의 소프트 삭제는 스냅숏 뒤에 커밋된 도면 행을 보지 못해 남길 수 있다(V29와 같은 장치). 검사는 도면이 없어도 한다. 잘못된 격리 수준이 도면이 있을 때만 드러나지 않게 하려는 것이다.
- [authentication/02](../authentication/02_account_withdrawal.md) D4는 "V11만 트리거, 나머지는 명시 절차"이고 프로필 ADR D9가 첫 예외였다. 이 ADR이 두 번째 예외다. D4 표에 넣을 문장은 "넘기는 것" N2다.
- 대기열 넣기도 트리거로 한다(V29는 앱이 넣었다). 도면 행은 `events`의 `ON DELETE CASCADE`로도 지워지기 때문이다(테스트 정리, 앞으로의 하드 삭제). 어떤 길로 지워지거나 키가 바뀌어도 옛 키가 대기열에 남는다.
- `ON DELETE CASCADE`인 이유: 여러 테스트 베이스가 `DELETE FROM events`로 정리한다(`EventIntegrationTestBase`, PR #428의 `AccountWithdrawalIntegrationTestBase`). `NO ACTION`이면 도면 행이 남은 테스트 뒤에 그 정리가 실패한다. 운영 코드는 행사를 하드 삭제하지 않는다.
- 행사 취소는 도면을 남긴다. 취소한 행사도 상세를 볼 수 있기 때문이다(03 §4).

### D8 올리기의 사전 판정과 쓰기 순서

| 관점 | 가. 본문을 읽기 전 짧은 판정 + 저장 직전 재판정 (채택) | 나. 저장 직전에만 판정 | 다. 판정부터 저장까지 행사 행을 잠근 채로 |
|---|---|---|---|
| 정확성 | 재판정이 그사이의 취소·삭제를 잡는다 | 같다 | 가장 단순하다 |
| 보안 | 남의 행사에는 파일을 읽지 않는다 | 남의 행사에도 파싱·디코딩 자리·메모리를 쓴다(자원 소모 공격 면) | 가와 같다 |
| 성능 | 행사 행 잠금은 수 ms씩 두 번 | 잠금 한 번 | 파싱·디코딩·S3 PUT(최대 수십 초) 동안 행사 수정·삭제가 막힌다 |
| 메모리 | 거절할 요청에 메모리를 쓰지 않는다 | 쓴다 | 가와 같다 |
| 확장성 | 차이 없음 | 차이 없음 | DB 연결을 오래 잡는다 |
| 운영 부담 | 차이 없음 | 차이 없음 | 잠금 대기 장애가 생긴다 |
| 사용자 경험 | 거절이 빠르다(파일 처리 전) | 거절이 파일 처리 뒤 | 행사 수정이 느려질 수 있다 |
| 구현량 | 트랜잭션 2개 | 1개 | 1개(하지만 저장소 호출이 트랜잭션 안) |

- 권장안이 이기는 관점: 보안·메모리(거절할 요청의 본문을 읽지 않음), 성능(긴 잠금 없음).
- 전문가라면: 비싼 처리 전에 권한·상태를 싸게 걸러내고, 외부 호출은 트랜잭션 밖에 두며, 커밋 직전에 다시 확인한다.
- 사전 판정은 `EventAccess` `UPDATE`를 짧은 READ COMMITTED 트랜잭션에서 부르고 바로 커밋한다. `UPDATE`가 행을 `FOR UPDATE`로 읽어 읽기 전용 트랜잭션에서는 부를 수 없다.
- 저장 순서는 프로필 ADR D7을 그대로 따른다. 저장소에 올린 키는 모두 먼저 DB(의도 행)에 적히므로 어느 단계에서 끊겨도 정리 작업이 객체를 지운다.
- 잠금 실패(55P03 `lock_timeout`, 40P01 교착)는 `503 STAGE_PLAN_BUSY`다. `EventAccess`가 JPA로 잠그므로 예외 종류(`DataAccessException`, JPA `PersistenceException`)가 아니라 원인 사슬의 SQL state로 가른다.

### D9 `GET`의 모양

| 관점 | 가. `200 {"stagePlan": null}` (채택) | 나. 도면이 없으면 `404 STAGE_PLAN_NOT_FOUND` | 다. 행사 상세 응답(03)에 칸 추가 |
|---|---|---|---|
| 정확성 | `404`는 "행사를 볼 수 없음" 한 뜻이다 | `404`가 두 뜻이 되어 화면이 `code`로 갈라야 한다 | 응답 하나 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 상세 화면에서 요청 1번 더 | 같다 | 요청 1번. 상세를 쓰는 모든 응답이 서명을 부른다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 03 응답이 커진다 |
| 운영 부담 | 차이 없음 | 오류 지표에 정상 상태의 404가 섞인다 | 257과 파일이 겹친다 |
| 사용자 경험 | 칸을 숨길지 바로 안다 | 브라우저 콘솔에 404가 찍힌다 | 요청이 하나 적다 |
| 구현량 | 적다 | 적다 | 중간(257 뒤) |

- 권장안이 이기는 관점: 정확성(404의 뜻이 하나), 운영 부담(257과 겹치지 않음).
- 전문가라면: "없음"이 정상인 하위 자원은 `null` 본문으로 표현하고, 상세 응답에 넣을지는 요청 수가 문제가 될 때 다시 본다.
- 저장소를 끈 서버도 DB의 도면 행을 읽어 `contentType`·`byteSize`를 주고 `url`만 `null`이다. 판정에 DB를 읽어야 하므로 비용이 같고, 화면은 "지금은 열 수 없어요"로 정확히 안내한다.
- 판정과 행 조회를 한 스냅숏으로 읽어, 행사 삭제 트랜잭션과 겹쳐도 "지운 행사의 도면"이 나가지 않는다.

### D10 요청 한도

| 관점 | 가. `EVENT_CHANGE` 함께 (채택) | 나. 새 예산 `STAGE_PLAN` | 다. 한도 없음 |
|---|---|---|---|
| 정확성 | 행사를 바꾸는 쓰기 한 묶음 | 따로 센다 | 해당 없음 |
| 보안 | 반복 업로드(디코딩 자리·저장소 쓰기)를 행사 변경과 함께 막는다 | 같다 | 반복 업로드를 디코딩 자리 대기로만 막는다 |
| 성능 | Redis 조회 1번 | 같다 | 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 설정 그대로 | `RequestBudget`·설정 파일(공유 파일)에 줄이 는다 | 없음 |
| 사용자 경험 | 연달아 10건이라 일반 사용에서 닿지 않는다 | 같다 | 같다 |
| 구현량 | 가장 적다 | 적다 | 가장 적다 |

- 권장안이 이기는 관점: 운영 부담(공유 파일을 늘리지 않음), 보안(반복 업로드 제한).
- 전문가라면: 같은 자원 주인의 쓰기는 한 예산으로 묶고, 남용 모양이 다를 때만 나눈다.

### D11 오류 코드

| 관점 | 가. 기능별 `code` 4개 (채택) | 나. 프로필 이미지 `code` 재사용 | 다. 공통 `code`만(`VALIDATION_ERROR` 등) |
|---|---|---|---|
| 정확성 | 기능 이름이 `code`에 있어 로그·화면이 헷갈리지 않는다 | 도면 요청에 "프로필 이미지" 문구가 나간다 | 크기 초과(줄이면 됨)와 형식 오류(다른 파일)를 가를 수 없다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 기능별로 문구를 바꿀 수 있다 | 묶인다 | 차이 없음 |
| 운영 부담 | `ErrorCode`(공유 파일)에 4줄 | 없음 | 없음 |
| 사용자 경험 | 화면이 할 일을 정확히 안내한다 | 문구가 맞지 않는다 | 안내가 뭉뚱그려진다 |
| 구현량 | 적다 | 가장 적다 | 적다 |

- 권장안이 이기는 관점: 사용자 경험, 정확성.
- 전문가라면: 클라이언트 행동이 달라지는 경우에만 `code`를 나누고, 이름에 도메인을 담는다.
- PDF 전용 `code`는 두지 않는다. 사용자가 할 일(JPG·PNG로 올리기)이 다른 형식 오류와 같고, NSU-194 뒤에 없어질 `code`를 계약에 남기지 않기 위해서다.
- 문구 초안: `UNSUPPORTED_STAGE_PLAN_FORMAT` "읽을 수 있는 JPEG·PNG 이미지만 올릴 수 있습니다.", `STAGE_PLAN_DIMENSIONS_OUT_OF_RANGE` "이미지가 너무 큽니다. 긴 변 8,192px, 5천만 화소 이하로 줄여 올려 주세요.", `STAGE_PLAN_UNAVAILABLE` "지금은 무대 도면을 저장할 수 없습니다. 잠시 뒤 다시 시도해 주세요.", `STAGE_PLAN_BUSY` "이미지를 처리하는 요청이 많습니다. 잠시 뒤 다시 시도해 주세요."

## 설계 상세

### 요청 흐름

```text
PUT /api/v1/events/{eventId}/stage-plan (multipart, 파트 file)
  1  401 인증
  2  403 DEMO_WRITE_NOT_ALLOWED (시연 서버, 허용 목록 밖)
  3  415 ProblemDetail (본문이 multipart가 아님. MVC 매핑 단계, 한도를 쓰지 않음)
  4  429 TOO_MANY_REQUESTS + Retry-After (EVENT_CHANGE. 여기부터 1회를 쓴다)
  5  400 INVALID_EVENT_ID (경로 값을 문자열로 받아 검사)
  6  사전 판정 트랜잭션(READ COMMITTED):
       SET LOCAL lock_timeout = '3s'
       EventAccess.load(eventId, 나, UPDATE)   events FOR UPDATE
         404 EVENT_NOT_FOUND / 403 ACCESS_DENIED / 409 EVENT_CANCELLED → 409 EVENT_ALREADY_STARTED
       55P03·40P01 → 503 STAGE_PLAN_BUSY
     커밋(잠금을 놓는다)
  7  503 STAGE_PLAN_UNAVAILABLE (저장소 꺼짐)
  8  503 STAGE_PLAN_BUSY (도면 올리기 자리 4개, 이어서 공유 디코딩 자리 2개가 각각 3초 안에 비지 않음.
                         디코딩 자리는 9~12, 올리기 자리는 9~13의 저장소 PUT이 끝날 때까지 잡는다)
  9  파트 읽기: 400 VALIDATION_ERROR (본문 오류, file 없음·두 번·텍스트 파트, 다른 파트)
              413 ProblemDetail (파일 10MiB 초과, 요청 36MiB 초과)
 10  400 UNSUPPORTED_STAGE_PLAN_FORMAT (앞 바이트가 JPEG·PNG가 아님, Tika. PDF도 여기)
 11  400 STAGE_PLAN_DIMENSIONS_OUT_OF_RANGE (머리말의 가로·세로: 변 8,192 초과 또는 50MP 초과)
 12  400 UNSUPPORTED_STAGE_PLAN_FORMAT (디코딩 실패, CMYK·YCCK, scan 50 초과)
     → step 계산(48MiB), EXIF 방향, 흰 배경, 긴 변 2,048 이하, JPEG 0.85. 임시 파일을 지우고 자리를 놓는다
 13  의도 기록: INSERT event_stage_plan_deletions(새 키, due = now + grace) 자동 커밋
     저장소 PUT(트랜잭션 밖, Content-Type·Cache-Control 메타데이터). 실패 → 503 STAGE_PLAN_UNAVAILABLE
     올리기 자리는 8에서 얻은 직후부터 이 PUT이 끝날 때까지 try/finally 한 블록으로 감싼다.
     8의 디코딩 자리 대기 만료, 9~12의 거절, 13의 의도 기록 실패, PUT 성공·실패 어느 쪽이든 블록을 나가면 자리를 놓고 JPEG 참조를 버린다
 14  트랜잭션(READ COMMITTED):
       SET LOCAL lock_timeout = '3s'
       EventAccess.load(eventId, 나, UPDATE) → 404·403·409(6과 같다)
       DELETE deletions WHERE object_key = 새 키 AND attempts = 0 AND deleted_at IS NULL
         → 지운 행이 1개가 아님(정리 작업이 먼저 빌림) → 503 STAGE_PLAN_UNAVAILABLE
       INSERT event_stage_plans … ON CONFLICT (event_id) DO UPDATE … RETURNING old.object_key
         (옛 키는 트리거가 deletions에 넣는다, due = now)
       55P03·40P01 → 503 STAGE_PLAN_BUSY
     확실한 롤백이면 새 키를 바로 지워 본다(실패해도 의도 행이 남아 정리 작업이 지운다)
 15  커밋 결과를 모름 → 500 (화면은 GET으로 다시 받는다)
 16  커밋 뒤: 옛 키를 지워 본다. 성공하면 deleted_at = now, due = now + grace
 17  200 {"stagePlan": {"contentType": "image/jpeg", "byteSize": …, "url": "…"}}  (서명 실패면 url null)

GET /api/v1/events/{eventId}/stage-plan
  401 → 400 INVALID_EVENT_ID → 트랜잭션(REPEATABLE READ, 읽기 전용):
        EventAccess.load(eventId, 나, VIEW) → 404 EVENT_NOT_FOUND
        SELECT object_key, byte_size FROM event_stage_plans WHERE event_id = :eventId
  등록자가 아닌 사람의 PRIVATE 행사면 INFO 로그(eventId, viewerId)
  트랜잭션 밖: 저장소가 켜져 있으면 서명(메모 재사용), 꺼져 있거나 실패하면 url null
  200 {"stagePlan": null | {…}}
  multipart 본문이면 00 §12대로 인증보다 먼저 415

DELETE /api/v1/events/{eventId}/stage-plan
  401 → 403 DEMO_WRITE_NOT_ALLOWED → 429(EVENT_CHANGE) → 400 INVALID_EVENT_ID → 트랜잭션(READ COMMITTED):
        SET LOCAL lock_timeout = '3s'
        EventAccess.load(eventId, 나, DELETE) → 404 / 403
        DELETE FROM event_stage_plans WHERE event_id = :eventId RETURNING object_key
          (키는 트리거가 deletions에 넣는다)
        55P03·40P01 → 503 STAGE_PLAN_BUSY
  커밋 뒤 키를 지워 본다(저장소가 꺼져 있으면 건너뜀) → 204
  multipart 본문이면 00 §12대로 인증보다 먼저 415

행사 소프트 삭제(EventService.delete, PR #428 탈퇴)
  UPDATE events SET deleted_at = …           READ COMMITTED가 아니면 트리거가 예외
    → 트리거: DELETE FROM event_stage_plans WHERE event_id = NEW.id
    → 트리거: 지운 행의 키를 deletions에 넣는다(due = now)
  같은 트랜잭션에서 커밋. 객체는 정리 작업이 1분 안팎에 지운다

정리 작업(1분마다, 저장소가 켜져 있을 때만. 프로필 이미지와 같은 규칙, 표만 다르다)
  UPDATE event_stage_plan_deletions SET attempts = attempts + 1,
         due_at = now() + least(1분 × 2^least(attempts, 6), 1시간)
   WHERE object_key IN (SELECT … WHERE due_at <= now() ORDER BY due_at LIMIT 1000 FOR UPDATE SKIP LOCKED)
   RETURNING object_key, deleted_at
  DeleteObjects(최대 1,000개)
  지워진 키: 빌릴 때 deleted_at이 null → deleted_at = now, due = now + grace / 있으면 행 삭제(두 번째 확인)
  실패한 키: 다음 시도까지 대기. 첫 삭제가 5번 넘게 실패하면 WARN(키만)
```

잠금 순서는 다음과 같고 순환이 없다. 모든 쓰기 길이 `events` 행을 먼저 잡는다.

| 경로 | 순서 |
|---|---|
| 올리기(사전 판정) | `events`(`FOR UPDATE`) → 커밋 |
| 올리기(저장) | `events`(`FOR UPDATE`) → 대기열의 의도 행 → 도면 행(삽입 트리거의 `events` `FOR SHARE`는 이미 잡은 행) → 대기열 새 행 |
| 지우기 | `events`(`FOR UPDATE`) → 도면 행 → 대기열 새 행 |
| 행사 삭제·탈퇴 | `events`(`UPDATE`) → 도면 행 → 대기열 새 행 |
| 정리 작업 | 대기열 행만(`SKIP LOCKED`) |

### 바뀌는 파일

| 파일 | 변경 | 비고 |
|---|---|---|
| `stageplan/`(새 패키지) | `StagePlanController`, `StagePlanWriter`(사전 판정·쓰기 순서·지우기), `StagePlanReader`(받기), `StagePlanTable`(JDBC), `StagePlanStore`(S3 구현과 꺼짐 구현), `StagePlanSigner`, `StagePlanSweeper`, `StagePlanConfig`, `StagePlanProperties`, `StagePlanResponse` | 전부 package-private. 복사한 클래스에 `shortcut:` |
| `global/image/`(새 패키지) | `ImageNormalizer`(← `ProfileImageCodec`), `JpegStructure`, `NormalizedImage`, `DecodeSlots`, `ImageDecodeConfig`, `ImageDecodeProperties` | 두 기능이 쓰는 공개 타입 |
| `profileimage/` | 코덱·자리를 `global/image`에서 받도록 바꾼다. 동작은 그대로 | 김동엽 파일 |
| `config/stage-plan.properties`(새), `config/image-decode.properties`(새), `config/profile-image.properties` | 아래 "설정". 프로필 이미지의 자리 두 줄은 `image-decode`로 옮긴다 | |
| `db/migration/V37__create_event_stage_plans.sql` | 표 2개, 함수 4개, 트리거 5개, PostgreSQL 18 검사 | 번호는 #428(V36) 머지 뒤 정했다 |
| 공유 파일(머지 직전 한 커밋) | `ErrorCode`(+4), `OpenApiDocsIntegrationTest`(이 경로의 multipart 분기, 프로필 이미지 분기와 같은 모양), `lombok-style-files.txt`(옮긴 경로와 새 파일) | `ErrorCode`는 강석윤 님 파일(PR 특이사항). `SecurityConfig`(`anyRequest().authenticated()`가 덮음)·`RequestBudget`은 바꾸지 않는다 |
| 문서 | 이 ADR, 계약 20, 00 §8·§12(줄만 더함) | 03은 바꾸지 않는다 |

### 타입 스케치

```java
package com.nsu.capstone.global.image;

/** 신뢰하지 않는 JPEG·PNG를 다시 그린다. 형식은 앞 바이트로만 가른다(ADR profile_image/00 D4, event_stage_plan/00 D4·D5). */
public class ImageNormalizer {
    /** 펼친 픽셀 버퍼의 상한. 넘으면 건너뛰는 간격을 늘린다 */
    static final long PIXEL_BUFFER_BUDGET = 48L * 1024 * 1024;

    public ImageNormalizer(int maxOutputSide, ErrorCode formatError, ErrorCode dimensionsError) { … }

    /** @throws BusinessException formatError·dimensionsError. JVM 오류는 IllegalStateException(500) */
    public NormalizedImage normalize(byte[] source) { … }

    /** step₀ = max(1, ⌊긴 변 / (2 × maxOutputSide)⌋)에서 시작해 버퍼가 상한 이하가 될 때까지 늘린다 */
    static int subsamplingStep(int width, int height, int bytesPerPixel, int maxOutputSide) { … }
}

/** 다시 그린 JPEG. global/image 밖에서는 만들 수 없고(생성자가 패키지 전용) 바이트를 바꿀 수 없다.
 *  내부 배열의 참조를 밖으로 주지 않는다: 읽기 전용 스트림과 길이만 연다(사본을 만들지 않아 메모리가 늘지 않는다). */
public final class NormalizedImage {
    public InputStream openStream() { … }   // new ByteArrayInputStream(jpeg)
    public int byteSize() { … }  public int width() { … }  public int height() { … }
}

/** 서버 전체에서 동시에 파싱·디코딩하는 수를 묶는다. 프로필 이미지와 무대 도면이 함께 쓴다 */
public class DecodeSlots {
    public <T> T within(ErrorCode busyError, Supplier<T> work) { … }
}
```

```java
package com.nsu.capstone.stageplan;

@RestController
@RequestMapping("/api/v1/events/{eventId}/stage-plan")
class StagePlanController {
    @PutMapping(consumes = MULTIPART_FORM_DATA_VALUE) @MultipartEndpoint @UserRequestLimit(RequestBudget.EVENT_CHANGE)
    StagePlanResponse replace(@AuthenticationPrincipal Jwt caller, @PathVariable String eventId, MultipartHttpServletRequest request);

    @GetMapping
    StagePlanResponse read(@AuthenticationPrincipal Jwt caller, @PathVariable String eventId);

    @DeleteMapping @UserRequestLimit(RequestBudget.EVENT_CHANGE) @ResponseStatus(NO_CONTENT)
    void remove(@AuthenticationPrincipal Jwt caller, @PathVariable String eventId);
}

record StagePlanResponse(@Schema(types = {"object", "null"}) StagePlan stagePlan) {
    record StagePlan(String contentType, int byteSize, @Schema(types = {"string", "null"}) StagePlanUrl url) {}
}

/** 서명 주소. JSON에는 문자열 하나로 나가고 toString은 주소를 가린다(ProfileImageUrl과 같은 장치) */
record StagePlanUrl(@JsonValue String value) { @Override public String toString() { return "StagePlanUrl[***]"; } }

interface StagePlanStore {
    /** 다시 그린 이미지만 받는다. 올린 바이트를 그대로 넘길 길이 없다(D3) */
    void put(String objectKey, NormalizedImage image);
    void requirePermanentDeletes();
    Optional<SignedUrl> presign(String objectKey, Duration ttl);
    Set<String> deleteAll(Collection<String> objectKeys);
}

class StagePlanTable {
    void limitLockWait();                                              // SET LOCAL lock_timeout = '3s'
    void recordIntent(String objectKey, Duration grace);
    boolean reclaimIntent(String objectKey);
    Optional<String> save(UUID eventId, String objectKey, int byteSize); // RETURNING old.object_key
    Optional<String> remove(UUID eventId);                               // RETURNING object_key
    Optional<StoredStagePlan> find(UUID eventId);
    void markDeleted(Collection<String> objectKeys, Duration grace);
    List<ClaimedDeletion> claimDue();
    void forget(Collection<String> objectKeys);
}
```

- 두 기능의 `ImageNormalizer`는 출력 크기와 오류 코드가 다르다. 빈 이름이 섞이지 않게 각 모듈 설정이 만들고 그 모듈에만 넘긴다(예: `@Bean(defaultCandidate = false)`와 `@Qualifier`). `DecodeSlots`는 빈 하나다.
- 저장소 클래스와 서명은 트랜잭션 안에서 부르면 `IllegalStateException`을 던진다(`ProfileImages.requireNoTransaction`과 같은 검사).

### 표 V37

```sql
-- 행사 무대 도면 (API 20, ADR event_stage_plan/00).
-- FK를 만들고 events에 트리거를 걸 때 events 잠금이 필요하다. 3초 안에 얻지 못하면 마이그레이션을 실패시킨다.
SET LOCAL lock_timeout = '3s';

-- upsert가 RETURNING old로 옛 객체 키를 받는다. 18 미만이면 여기서 멈춘다.
DO $$
BEGIN
    IF current_setting('server_version_num')::int < 180000 THEN
        RAISE EXCEPTION '무대 도면 표는 PostgreSQL 18 이상이 필요하다(RETURNING old)';
    END IF;
END $$;

CREATE TABLE event_stage_plans (
    event_id   UUID        PRIMARY KEY REFERENCES events (id) ON DELETE CASCADE,
    object_key TEXT        NOT NULL,
    byte_size  INTEGER     NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_event_stage_plans_object_key UNIQUE (object_key),
    CONSTRAINT ck_event_stage_plans_object_key
        CHECK (object_key ~ '^private/event-stage-plans/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'),
    CONSTRAINT ck_event_stage_plans_byte_size CHECK (byte_size BETWEEN 1 AND 10485760)
);

-- 지울 저장소 키. 행사와 잇지 않는다(행사를 지운 뒤에도 남아 객체를 지운다)
CREATE TABLE event_stage_plan_deletions (
    object_key TEXT        PRIMARY KEY,
    due_at     TIMESTAMPTZ NOT NULL,
    attempts   INTEGER     NOT NULL DEFAULT 0,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT ck_event_stage_plan_deletions_object_key
        CHECK (object_key ~ '^private/event-stage-plans/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'),
    CONSTRAINT ck_event_stage_plan_deletions_attempts CHECK (attempts >= 0)
);

CREATE INDEX ix_event_stage_plan_deletions_due_at ON event_stage_plan_deletions (due_at);

-- 트리거 함수는 search_path를 고정하고 표를 트리거가 걸린 표의 스키마(TG_TABLE_SCHEMA)로 한정한다(V11·V29와 같은 장치).

-- 저장(upsert 포함)은 지우지 않은 행사에만. 행사 삭제 UPDATE와 순서를 정하려고 events를 FOR SHARE로 읽는다
CREATE FUNCTION event_stage_plans_require_live_event() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
    live_id UUID;
BEGIN
    EXECUTE format('SELECT id FROM %I.events WHERE id = $1 AND deleted_at IS NULL FOR SHARE', TG_TABLE_SCHEMA)
        INTO live_id USING NEW.event_id;
    IF live_id IS NULL THEN
        RAISE EXCEPTION '지운 행사에는 무대 도면을 저장하지 않는다' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_event_stage_plans_require_live_event
    BEFORE INSERT ON event_stage_plans
    FOR EACH ROW EXECUTE FUNCTION event_stage_plans_require_live_event();

-- 행사 검사는 INSERT에만 있으므로 행사를 바꾸는 UPDATE는 막는다
CREATE FUNCTION event_stage_plans_keep_event() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF NEW.event_id <> OLD.event_id THEN
        RAISE EXCEPTION '무대 도면의 행사는 바꿀 수 없다' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_event_stage_plans_keep_event
    BEFORE UPDATE OF event_id ON event_stage_plans
    FOR EACH ROW EXECUTE FUNCTION event_stage_plans_keep_event();

-- 도면 행이 지워지거나(지우기, 행사 삭제, CASCADE) 키가 바뀌면 옛 키를 대기열에 넣는다
CREATE FUNCTION event_stage_plans_enqueue_old_object() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    EXECUTE format('INSERT INTO %I.event_stage_plan_deletions (object_key, due_at) VALUES ($1, now())'
                   ' ON CONFLICT (object_key) DO NOTHING', TG_TABLE_SCHEMA)
        USING OLD.object_key;
    RETURN NULL;
END $$;

CREATE TRIGGER trg_event_stage_plans_enqueue_on_delete
    AFTER DELETE ON event_stage_plans
    FOR EACH ROW EXECUTE FUNCTION event_stage_plans_enqueue_old_object();

CREATE TRIGGER trg_event_stage_plans_enqueue_on_replace
    AFTER UPDATE OF object_key ON event_stage_plans
    FOR EACH ROW
    WHEN (OLD.object_key IS DISTINCT FROM NEW.object_key)
    EXECUTE FUNCTION event_stage_plans_enqueue_old_object();

-- 행사 소프트 삭제(D7): 같은 트랜잭션에서 도면 행을 지운다. 키는 위 트리거가 대기열에 넣는다
CREATE FUNCTION event_stage_plans_erase_on_event_delete() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    -- REPEATABLE READ에서는 삭제 스냅숏 뒤에 커밋된 도면 행을 보지 못해 남길 수 있다
    IF current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION '행사 삭제는 READ COMMITTED에서만 처리한다(무대 도면 파기): %',
            current_setting('transaction_isolation');
    END IF;
    EXECUTE format('DELETE FROM %I.event_stage_plans WHERE event_id = $1', TG_TABLE_SCHEMA) USING NEW.id;
    RETURN NULL;
END $$;

CREATE TRIGGER trg_events_erase_stage_plan_on_delete
    AFTER UPDATE OF deleted_at ON events
    FOR EACH ROW
    WHEN (OLD.deleted_at IS NULL AND NEW.deleted_at IS NOT NULL)
    EXECUTE FUNCTION event_stage_plans_erase_on_event_delete();
```

- 행사 수정(Hibernate는 모든 열을 `UPDATE`한다)도 `deleted_at`을 SET 목록에 넣지만, `WHEN`이 NULL → 값으로 바뀔 때만 함수를 부른다. 그래서 행사 수정·취소의 격리 수준에는 영향이 없다.
- 이미 지운 행사를 다시 `UPDATE`하는 탈퇴(#428의 `COALESCE(deleted_at, now())`)는 `WHEN`이 거짓이다. 그 행사의 도면은 처음 지울 때 이미 지웠다.

### 설정

```properties
# config/stage-plan.properties (StagePlanConfig가 @PropertySource로 읽는다)
stage-plan.storage.enabled=${STAGE_PLAN_STORAGE_ENABLED:false}
stage-plan.storage.bucket=${STAGE_PLAN_STORAGE_BUCKET:}
stage-plan.storage.region=${STAGE_PLAN_STORAGE_REGION:ap-northeast-2}
stage-plan.storage.endpoint=
stage-plan.storage.api-call-attempt-timeout=PT5S
stage-plan.storage.api-call-timeout=PT15S
stage-plan.url-ttl=PT10M
stage-plan.intent-grace=PT15M
stage-plan.sweep-interval=PT1M
stage-plan.upload-slots=4
stage-plan.upload-slot-wait=PT3S

# config/image-decode.properties (ImageDecodeConfig가 읽는다. profile-image.decode-slots·decode-slot-wait를 옮긴 것)
image-decode.slots=2
image-decode.slot-wait=PT3S
```

기동 검사는 프로필 이미지와 같다: `url-ttl` 1~10분, `intent-grace ≥ 4 × (api-call-timeout + Hikari connection-timeout + 6초)`, 켜면 버킷 이름 필수, 버킷 버전 관리가 한 번도 켜지지 않았음(`GetBucketVersioning` 빈 응답), `image-decode.slots ≥ 1`, `slot-wait` 음수 아님, `stage-plan.upload-slots ≥ 1`, `upload-slot-wait` 음수 아님, 옛 키 `profile-image.decode-slots`·`decode-slot-wait`가 없음(D5). 정리 작업은 전용 스케줄러 빈(`defaultCandidate = false`)에서 돈다.

### 테스트 기준

계약 20 §10의 12개에 더해 다음을 확인한다. 계약 번호는 "계약 n"으로 적는다.

| # | 기준 |
|---|---|
| P1 | 사전 판정의 거절(`404`·`403`·`409`·`503`)은 파트를 읽지 않는다. 깨진 multipart 본문을 남의 행사에 보내면 `400`이 아니라 `403`·`404`다. 디코딩 자리를 잡지 않는다 |
| P2 | PDF 거절은 컨트롤러를 거치지 않고 `StagePlanWriter`를 직접 불러도 같다. 대기열에 의도 행이 생기지 않는다 |
| P3 | 사전 판정과 저장 사이에 행사를 취소·삭제하면 `409`·`404`이고, 올린 객체가 지워지고 의도 행이 남지 않는다(지우기 실패를 흉내 내면 의도 행이 남는다) |
| P4 | 정리 작업이 의도 행을 먼저 빌리면 `503 STAGE_PLAN_UNAVAILABLE`이고 도면 행이 생기지 않는다 |
| P5 | 다른 트랜잭션이 행사 행을 `FOR UPDATE`로 3초 넘게 잡으면 사전 판정·저장·지우기가 각각 `503 STAGE_PLAN_BUSY`다 |
| P6 | 저장소 PUT이 실패하면 `503 STAGE_PLAN_UNAVAILABLE`이고 의도 행이 남는다 |
| P7 | 교체하면 옛 키가 대기열에 들어가고 커밋 뒤 바로 지워진다(`deleted_at`이 찍히고 `due`가 유예만큼 뒤) |
| G1 | 등록자가 아닌 사람의 PRIVATE 행사 열람은 INFO 로그 1줄(eventId, viewerId)이고, 키·주소·서명 값은 로그에 없다 |
| G2 | 저장소를 끈 서버의 `GET`은 도면 행이 있으면 `contentType`·`byteSize`와 `url: null`이다. 저장소를 부르지 않는다 |
| E1 | `EventService.delete`가 도면 행을 같은 트랜잭션에서 지우고 키를 대기열에 넣는다. 롤백하면 둘 다 남지 않는다 |
| E2 | REPEATABLE READ에서 행사를 소프트 삭제하면 도면이 없어도 트리거가 실패시킨다. READ COMMITTED는 통과한다 |
| E3 | 지운 행사에 도면 행을 직접 `INSERT`하면 실패한다. 도면 행의 `event_id`를 바꾸는 `UPDATE`는 실패한다 |
| E4 | 행사를 하드 삭제(`DELETE FROM events`)하면 도면 행이 지워지고 키가 대기열에 들어간다 |
| E5 | 행사 취소·수정은 도면 행과 대기열을 건드리지 않는다 |
| Q1 | 정리 작업은 프로필 이미지 정리 작업과 같은 규칙(1,000개, `SKIP LOCKED`, 지수 대기, 두 번 지우기, 5번 넘게 실패하면 WARN)을 이 표에 적용한다. 저장소가 꺼져 있으면 아무것도 하지 않는다 |
| W1 | 같은 행사의 `PUT` 두 개를 동시에 보내면 도면 행은 하나이고, 진 쪽의 객체 키는 대기열에 있다 |
| W2 | `PUT` 저장과 행사 삭제가 겹쳐도 지운 행사에 도면 행이 남지 않는다(어느 쪽이 먼저든) |
| C1 | `ImageNormalizer(2048, …)`: 긴 변 2,048 이하 출력, 메타데이터 없음, EXIF 방향, 투명 → 흰색. 8,000×6,000 RGB·16비트 RGBA PNG·`tRNS`가 있는 16비트 RGB PNG·회색+투명 PNG에서 실제로 디코딩된 `BufferedImage`의 래스터 바이트(회색 변환 사본 포함)가 48MiB 이하다. 매개변수가 아니라 디코딩 결과의 크기로 확인한다 |
| C2 | `ImageNormalizer(512, …)`의 step은 모든 크기에서 옮기기 전 식(`max(1, ⌊긴 변 / 1,024⌋)`)과 같다. 프로필 이미지의 기존 코덱 테스트가 그대로 통과한다 |
| C3 | 자리는 하나를 함께 쓴다. 프로필 이미지가 2개를 잡으면 도면이 `STAGE_PLAN_BUSY`, 도면이 2개를 잡으면 프로필 이미지가 `PROFILE_IMAGE_BUSY`다 |
| S1 | 기동 검사: `stage-plan.url-ttl` 범위, `intent-grace` 하한, 켰는데 버킷이 없음, 버전 관리가 켜진 버킷, `image-decode.slots` 0이면 서버가 뜨지 않는다 |
| M1 | (수동, H5) 50MP JPEG·16비트 PNG 두 장 동시 올리기와, 저장소 응답을 늦춘 채 6장 이상을 연달아 올리는 경우의 힙 최대치와 RSS를 PR에 적는다 |
| P8 | 올리기 자리 4개가 모두 저장소 PUT을 기다리는 동안 다섯 번째 `PUT`은 3초 뒤 `503 STAGE_PLAN_BUSY`이고 파트를 디코딩하지 않는다. PUT이 실패해도 자리가 돌아온다. 올리기 자리를 얻은 뒤 디코딩 자리 대기가 만료된 요청, 형식 오류(`400`)로 거절된 요청, 의도 기록이 실패한 요청을 각각 4번 넘게 보낸 다음에도 정상 `PUT`이 `200`이다(자리가 새지 않음) |
| G3 | 서명 주소가 든 `StagePlanResponse`의 `toString()`에 주소·서명 값이 없다. JSON에는 주소 문자열이 그대로 나간다 |
| C4 | `NormalizedImage`는 `byte[]`를 돌려주는 공개 메서드가 없다(리플렉션). `openStream()`으로 읽은 바이트를 바꿔도 다시 연 스트림과 저장소가 받는 바이트가 같다 |
| S2 | `profile-image.decode-slots`(속성이나 환경 변수)가 남아 있으면 서버가 뜨지 않고, 메시지에 `image-decode.slots`가 있다 |

### API 계약 검토 (`api-and-interface-design`)

| 항목 | 결과 |
|---|---|
| 계약 먼저 | 계약 20을 구현 전에 쓴다. 응답 타입(`StagePlanResponse`)과 오류 `code`가 계약에 있다 |
| 오류 형식 하나 | `{code, message}`(ADR-007). `413`·`415`만 Spring 표준 `ProblemDetail`이고 00 §12와 같다 |
| 경계에서 검증 | 경로 값, 파트 개수·이름, 내용 기반 형식 판별, 크기를 컨트롤러·쓰기 클래스 입구에서 한다. DB의 CHECK·트리거는 두 번째 방어다 |
| 응답 모양 | `stagePlan` 키를 늘 둔다(`null` 포함). 조건마다 모양이 바뀌지 않는다 |
| 더하기만 하는 변경 | `contentType` 값은 늘 수 있다고 계약에 적고, 모르는 값의 화면 처리를 정했다(NSU-194 뒤 PDF가 더해져도 깨지지 않음) |
| Hyrum의 법칙 | 주소는 불투명, 같은 주소 재사용에 기대지 말 것, `byteSize`는 다시 그린 크기, 원래 파일 이름은 주지 않음을 계약에 적었다 |
| 이름 | 단수 하위 자원(`/stage-plan`, `/me/profile-image`와 같은 모양), 필드 camelCase, `code`는 UPPER_SNAKE |
| 재시도 안전 | `PUT`은 전체 교체라 다시 보내도 마지막 한 장이 남는다. `DELETE`는 멱등(`204`). 멱등 키는 받지 않는다(계약 20 §9) |
| 페이지네이션 | 해당 없음(행사마다 한 장) |
| 반영한 지적 | 처음 올리기와 교체를 같은 `200`으로 둔 이유를 적었다(D1). PDF 전용 `code`를 빼고 형식 오류에 합쳤다(D11) |

### DB 검토 (`supabase-postgres-best-practices`)

| 항목 | 결과 |
|---|---|
| FK 인덱스 | `event_stage_plans.event_id`는 기본키라 CASCADE와 트리거의 `DELETE … WHERE event_id`가 인덱스를 쓴다 |
| 대기열 인덱스 | `due_at` 인덱스로 `ORDER BY due_at LIMIT 1000 FOR UPDATE SKIP LOCKED`를 읽는다(lock-skip-locked) |
| upsert | `INSERT … ON CONFLICT (event_id) DO UPDATE … RETURNING old.object_key` 한 문장(data-upsert). 조회 뒤 쓰기 경쟁이 없다 |
| 짧은 트랜잭션 | 저장소 호출은 트랜잭션 밖. 트랜잭션은 `lock_timeout` 3초(lock-short-transactions) |
| 잠금 순서 | 모든 쓰기 길이 `events` 행 → 도면 행 → 대기열 순서(lock-deadlock-prevention, 위 표) |
| 자료형 | `TEXT`, `TIMESTAMPTZ`, `INTEGER`(10MiB 이하). 소문자 식별자 |
| 제약 | 키 모양·크기 CHECK, 키 UNIQUE. 새 표라 기존 행 검사·잠금 문제가 없다(schema-constraints) |
| 함수 보안 | `SECURITY DEFINER`를 쓰지 않는다. `search_path` 고정, `TG_TABLE_SCHEMA`로 표를 한정한다 |
| 마이그레이션 잠금 | FK와 `events` 트리거가 `events`에 `SHARE ROW EXCLUSIVE`를 잡는다. `lock_timeout` 3초로 오래 막지 않는다. 데이터 이관이 없다 |
| 롤백 | 앱을 이전 버전으로 되돌려도 표·트리거는 남아도 된다(행사 삭제가 빈 표에서 `DELETE` 1번). 표를 지우려면: (1) `STAGE_PLAN_STORAGE_ENABLED=false`로 새 올리기를 막고 `api-call-timeout` + 진행 중 요청 시간이 지나기를 기다린다. (2) `event_stage_plans.object_key`와 `event_stage_plan_deletions.object_key`의 합집합을 뽑아 저장소에서 지우고, 지워졌는지는 초기화 운영자 역할(목록 조회 권한)로 `private/event-stage-plans/` prefix의 객체 목록을 끝까지 조회해, 그 목록과 두 표의 키 집합의 교집합이 비었는지로 확인한다. `HeadObject`는 쓰지 않는다(앱 역할에는 목록 권한이 없어 지운 키도 `403`이고, 운영자 역할에는 `GetObject`가 없다). 현재 도면의 키는 대기열에 없고 도면 표에만 있다. (3) 교집합이 비었을 때만 트리거 → 함수 → 표 순으로 `DROP`한다. 지우는 대상은 그 환경의 DB 키로만 한정한다 |
| 반영한 지적 | 없음(검토 항목을 모두 만족) |

### 원칙을 지키는 테스트

| 원칙 | 테스트 |
|---|---|
| 사용자가 보낸 바이트를 다른 사용자에게 건네지 않는다(D3·D4) | `StagePlanStore.put`의 매개변수가 `(String, NormalizedImage)`이고 `NormalizedImage`의 생성자가 public이 아님을 리플렉션으로 확인. PDF·JPEG 위장 파일 HTTP 테스트(계약 2) |
| 트랜잭션 안에서 저장소·서명을 부르지 않는다 | 트랜잭션 안에서 `put`·`deleteAll`·`presign`을 부르면 `IllegalStateException` |
| 도면 행이 사라지거나 키가 바뀌면 옛 키가 대기열에 있다 | SQL로 직접 `DELETE`·`UPDATE`·행사 하드 삭제를 해도 대기열 행이 생긴다(E4) |
| 행사 소프트 삭제는 READ COMMITTED에서만 | E2 |
| 원래 파일 이름을 저장하거나 로그에 남기지 않는다 | 눈에 띄는 파일 이름으로 올린 뒤 로그 출력과 표의 열 목록(스키마 테스트)에 없음을 확인 |
| 프로필 이미지 동작은 그대로 | C2와 프로필 이미지 기존 테스트 |
| 서명 주소가 로그에 나가지 않는다 | 응답의 주소 칸 타입이 `toString`을 가리는 `StagePlanUrl`이다(G3) |
| 저장할 JPEG는 만든 뒤 바뀌지 않는다 | `NormalizedImage`가 배열 참조를 주지 않는다(C4) |
| 디코딩 자리는 서버 전체에 하나 | C3, `DecodeSlots` 빈이 하나 |
| 새 `src/main` 파일은 Lombok 규칙 | 기존 `codestyle` 검사(`lombok-style-files.txt`에 옮긴 경로와 새 파일) |

## Consequences

- 좋아지는 것: 등록자가 도면을 올리고 아티스트가 행사 상세에서 본다. 저장되는 파일은 모두 서버가 다시 그린 JPEG라, 검사 장치 없이도 사용자 바이트가 남에게 가지 않는다.
- 받아들인 한계:
  - PDF 도면은 이미지로 바꿔 올려야 한다(D3). NSU-194 뒤에 다시 정한다.
  - 큰 이미지는 건너뛰어 읽어 가는 선이 흐려질 수 있다(D4). 화면이 줄여 올리기를 권한다.
  - 두 기능이 디코딩 자리 2개를 나눠, 몰리면 몇 초 뒤 다시 시도해야 한다(D5).
  - 저장소·서명·정리 코드가 두 벌이다(D6, `shortcut:`).
  - 행사를 소프트 삭제하는 모든 코드는 READ COMMITTED여야 한다(D7). 어기면 트리거가 실패시켜 테스트에서 드러난다.
  - 지운 도면도 이미 받은 브라우저에서는 최대 10분 보일 수 있고, 주소를 복사해 넘기면 남은 시간 동안 열린다(16과 같다).
  - 힙 사용 최대치가 프로필 이미지만 쓸 때보다 약 90MiB(+저장 대기 40MiB 이하) 늘 수 있다. 저장소를 켜기 전에 잰다(H5).
  - 공개 범위와 도면을 함께 바꿀 때의 순서는 화면이 지킨다(D2). 서버는 두 요청을 하나로 묶지 않는다.

## 넘기는 것

| # | 내용 | 받는 곳 |
|---|---|---|
| N1 | SSOT `EVT-042` 선택 정보에 행 추가 초안: "무대 도면: 행사당 한 장, JPG·PNG 10MB 이하, 서버가 긴 변 2,048px JPEG로 다시 그려 저장, 행사 상세를 볼 수 있는 사람이 본다. PDF는 악성 파일 검사(NSU-194) 뒤 결정" | 지휘 세션(Linear) |
| N2 | authentication/02 D4 표 행: "행사 소프트 삭제(탈퇴 포함): V37 트리거가 같은 트랜잭션에서 `event_stage_plans` 행을 지우고 키를 `event_stage_plan_deletions`에 넣는다. 객체는 정리 작업이 지운다. 행사 소프트 삭제는 READ COMMITTED여야 한다" | 반영함. #428 뒤 PR이 각자 D4 행과 탈퇴 시험을 더하기로 강석윤 님과 합의(2026-12-12 #dev)해 이 PR이 D4 표 행, runbook 확인 조회, 탈퇴 시험을 더했다 |
| N3 | NSU-194에 넣을 문장(파일: `/Users/dy/dev/NSU/nsu-command/work/design-nsu-258/nsu-194-sentence.md`) | 지휘 세션(Linear 댓글) |
| N4 | `.env.example`: `STAGE_PLAN_STORAGE_ENABLED=false`, `STAGE_PLAN_STORAGE_BUCKET=`, `STAGE_PLAN_STORAGE_REGION=ap-northeast-2`. 배포 runbook의 nginx(H3)·IAM(H2)·초기화(H4) 문장 | 강석윤 님 |
| N5 | 화면 요청(안내 문구 "JPG · PNG, 10MB 이하", `accept`, PDF 미리 보기 분기 제거, 등록·수정·상세 흐름, 오류 안내). 파일: `/Users/dy/dev/NSU/nsu-command/work/design-nsu-258/frontend-request.md` | 지휘 세션(Slack, 이성범 님) |
| N6 | 용어집 행: "무대 도면 (Stage Plan): EVENT_PARTNER가 행사에 붙이는 무대 배치 그림 한 장. 행사 상세를 볼 수 있는 사람이 본다. _Avoid_: 첨부파일, 배치도 파일" | 지휘 세션(Linear "용어집 (CONTEXT)") |
| N7 | PR #428의 `AccountWithdrawalIntegrationTestBase`는 `events`를 지울 때 `event_stage_plan_deletions`를 비우지 않는다. 도면을 만드는 테스트가 그 베이스를 쓰지 않는 한 문제없다. 이 PR의 테스트는 자기 표를 스스로 비운다 | 기록만 |

## 머지 직전 할 일

1. 마이그레이션 번호: 끝남. #428(V36) 머지 뒤 지휘 세션이 정한 순서(#437 V37 → #439 V38 → #441 V39 → #436 V40 → #420 V41)에 따라 V37로 바꿨다. ADR·코드 주석과 N2 문장도 V37이다.
2. 공유 파일 커밋 하나: `ErrorCode`(+4), `OpenApiDocsIntegrationTest`, `lombok-style-files.txt`. 같은 파일을 바꾸는 열린 PR과 3-way 병합(`git merge-file`)으로 충돌을 본다.
3. `00_conventions.md`: #389·#420·#428도 바꾼다. 줄만 더했으므로 병합 때 §8·§12 줄의 자리만 맞춘다.
4. design-nsu-257이 먼저 머지되면 행사 판정(`EventAccess`)·삭제 코드가 바뀌었는지 보고 E1·E2를 다시 돌린다.
5. 끝남. PR #428이 먼저 머지되어 `withdraw_account()`로 탈퇴할 때 도면 행·저장소 파일이 정리되는지 시험을 더했다.
6. NSU-256(ADR D17)이 `EventService.delete`에 "요청·지원이 있는 행사는 `409 EVENT_HAS_OFFERS`" 검사를 넣는다. 이 PR은 `EventService`를 고치지 않고, 도면은 `events.deleted_at` 트리거(D7)가 지우므로 순서는 "409 검사 → 행사 소프트 삭제(트리거가 도면 삭제)"가 된다. 나중에 머지하는 PR이 "409면 도면 행과 대기열이 그대로"를 테스트로 확인한다. 이 PR이 먼저 머지되므로 NSU-256(#441)이 넣는다.

## 설계 리뷰 반영 (grill 20261212T053452Z-3fc83f17, 1차)

| 지적 | 처리 |
|---|---|
| 공개 범위와 도면을 함께 바꿀 때 순서에 따라 비공개 도면이 노출 | 고침. 계약 20 §9에 좁힐 때·넓힐 때 순서와 실패 시 다시 읽기를 정했다(D2) |
| 철거 절차가 현재 도면의 객체를 빠뜨림 | 고침. DB 검토 "롤백"에 쓰기 중단 → 두 표 키의 합집합 삭제·확인 → `DROP` 순서를 적었다 |
| nginx 예시에 `proxy_pass`가 없음 | 고침. H3에 `proxy_pass $nsu_backend`와 배포 뒤 확인을 넣었다 |
| PNG `tRNS`로 실제 버퍼가 머리말 계산보다 큼 | 고침. `b`를 디코더의 기본 출력 타입에서 읽고, C1을 디코딩 결과 크기로 확인한다(D4) |
| 디코딩 뒤 저장을 기다리는 JPEG에 상한이 없음 | 고침. 도면 올리기 자리 4개(3초 대기 뒤 BUSY)를 디코딩 자리보다 먼저 잡고 저장소 PUT 뒤 놓는다(D4, P8, M1) |
| 응답 record의 `toString`이 서명 주소를 노출 | 고침. 주소 칸을 `StagePlanUrl`(가리는 `toString`)로 바꿨다(G3) |
| `NormalizedImage`의 배열이 바뀔 수 있음 | 고침. 배열 참조 대신 읽기 전용 스트림과 길이만 연다(C4) |
| 설정 키 이전이 낮춘 값을 조용히 기본값으로 되돌림 | 고침. 옛 키가 남아 있으면 기동 실패와 새 키 안내(D5, S2) |
| (확인 리뷰) PUT 전에 끝난 요청이 올리기 자리를 돌려주지 않음 | 고침. 얻은 직후부터 PUT 끝까지 try/finally 한 블록(요청 흐름 13), P8에 대기 만료·거절·의도 기록 실패 뒤에도 자리가 새지 않는 사례 |
| (확인 리뷰) 철거 확인 `HeadObject`를 문서의 권한으로 할 수 없음 | 고침. 운영자 역할의 prefix 목록과 두 표 키 집합의 교집합이 빈지로 확인한다(DB 검토 "롤백") |

## PR 리뷰 반영 (#437, 강석윤 님 리뷰 2026-12-12)

| 지적 | 처리 |
|---|---|
| [P2] 저장소 PUT 뒤에도 다시 그린 JPEG 배열을 DB 저장·옛 객체 삭제가 끝날 때까지 잡는다. 올리기 자리 4개와 겹치면 D4 메모리 계산을 벗어난다 | 고침. 올리기 자리 안에서 PUT까지 끝내고 길이만 넘긴다(D4 "메모리") |
| [P2] 프로필 이미지 ADR 설정 예시에 옛 키 `profile-image.decode-slots`·`decode-slot-wait`가 남아 있다 | 고침. 예시를 `image-decode.slots`·`slot-wait`로 바꾸고, PR Breaking Change에 전환 방법을 적었다(D5) |
| [P3] `StagePlanSigner.signAll`은 호출이 하나뿐이다 | 고침. `sign` 하나로 줄였다. 실패하면 오류 로그 한 번과 빈 결과다(D6) |

## Excluded

| 뺀 것 | 이유 |
|---|---|
| PDF | 사용자 결정 Q2. 검사 없이 사용자 바이트를 남에게 건넨다(D3) |
| 한 행사에 여러 장 | 화면이 한 장이다 |
| 원래 파일 이름 | 개인정보가 들 수 있고 헤더에 넣기 위험하다. 화면은 "무대 도면"으로 보여 준다 |
| 썸네일 | 상세 화면은 한 장을 크게 본다. 2,048px로 충분하다 |
| HEIC·WebP·GIF·SVG | 프로필 이미지와 같은 판별을 쓴다. SVG는 스크립트를 담을 수 있다 |
| 행사 `revision` 올리기 | 도면은 행사 본문이 아니다. 올리면 행사 수정 화면이 이유 없이 `409`를 받는다 |
| 행사 상세 응답에 칸 | D9 |
| 멱등 키 | `PUT`은 전체 교체, `DELETE`는 멱등이라 다시 보내도 결과가 같다 |
| `Content-Disposition: attachment`, 내려받기 API | 화면은 보여 주기만 한다 |
| CDN | 시연 규모. 서명 주소로 S3가 바로 보낸다 |
| 브라우저가 S3로 바로 올리기(presigned PUT) | 서버가 다시 그려야 한다(D4) |
| 공용 저장소 모듈 | D6 |
| 관리자 화면 | 요구 없음 |

## Reused

| 재사용 | 어디서 |
|---|---|
| 행사 판정 `EventAccess`(`VIEW`·`UPDATE`·`DELETE`) | `event/application` |
| 코덱·`JpegStructure`·디코딩 자리 | `profileimage` → `global/image`(D5) |
| 저장소·서명·정리 작업·대기열 규칙 | 프로필 이미지(복사, D6) |
| multipart 읽기 `MultipartParts`, `@MultipartEndpoint`, 파일 10MiB·요청 36MiB | `global/web`, 00 §12 |
| 요청 한도 `@UserRequestLimit(EVENT_CHANGE)` | 03 §5.7 |
| 시연 서버 쓰기 차단 `DemoWriteFilter` | `identity`(설정 없이 걸린다) |
| V29의 트리거 장치(`search_path` 고정, `TG_TABLE_SCHEMA`, READ COMMITTED 검사, PG 18 검사) | V29 |
| 경로 값 검사(`INVALID_EVENT_ID`) | `EventController`·`EventCommentController`와 같은 방식 |
| 테스트 베이스 | `EventIntegrationTestBase`, `ProfileImageStorageIntegrationTestBase`(LocalStack) |

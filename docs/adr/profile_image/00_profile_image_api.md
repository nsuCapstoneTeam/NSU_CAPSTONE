# ADR: 프로필 이미지 — 올리기·교체·삭제와 10분 서명 주소 (NSU-130)

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-08** (김동엽, NSU-130 설계 세션 design-nsu-130). Linear priority가 High라 설계 후보 경쟁(architect, checkpoint)을 거쳤다(Synthesis decision 절). 사람 판단 H1(보는 사람과 주소), H2(탈퇴 파기 장치), H3(처리방침), H4(원본과 저장 크기)와 배포 항목 H5는 2026-12-08 사용자 결정이다(지휘 세션 nsu-command가 전달). 나머지는 architect의 기술 확정과 이 세션의 비교표로 정했다
- 요구사항: SSOT `ART-027`(아티스트 프로필 항목에 프로필 이미지), `MVP-125`(마이페이지 EVENT_PARTNER 프로필 관리), `STORAGE-101`(Profile Image는 DB가 아니라 Object Storage에 두고 DB에는 Storage Key와 Metadata만), `SEC-118`(File Type Validation, Malware Scan, Signed URL, Rate Limiting. Malware Scan 적용 시점은 v1.28 초안), `SEC-120`(개인정보 최소화), `AUTH-162`(v1.25 초안, 2026-11-27 Slack Human Confirm: 탈퇴 때 DB 개인정보 즉시 파기, `SUSPENDED`는 파기하지 않음)
- 관련
  - 이슈: [NSU-130](https://linear.app/nsu-capstone/issue/NSU-130). 뒤에 붙는 이슈: NSU-173(프로필 공개 범위 확대), NSU-167(회원 탈퇴, 강석윤 님), NSU-194(업로드 파일 Malware Scan), NSU-133·NSU-165(개인정보처리방침), NSU-86(추천 다시 보기), NSU-151(시연 배포)
  - 계약: [16 프로필 이미지 API](../../api/16_profile_image.md)(새 문서), [05 EVENT_PARTNER 프로필](../../api/05_event_partner_profile.md) §0·§3(이 브랜치에서 고침), [09 아티스트 프로필](../../api/09_artist_profile.md) §0·§1·§3·§4·§8(이 브랜치에서 고침), [02 추천 응답](../../api/02_recommendation_trust_and_new_artist.md)(열린 PR #369가 고치는 파일이고 #369가 이 PR 뒤에 머지되므로, 프로필 사진 칸 설명은 #369가 더한다. "머지 직전 할 일" 8), [00 공통 규칙](../../api/00_conventions.md) §3·§8·§12
  - ADR: [recommendation_generation/03](../recommendation_generation/03_event_recommendation_playback.md)(PR #370, NSU-87. D8 서명은 트랜잭션 밖, D9 탈퇴 트리거, D11 주소 가림과 캐시의 선례), [authentication/02](../authentication/02_account_withdrawal.md) D4, [music_upload/01](../music_upload/01_music_rights_verification.md)(버킷 하나), [music_upload/04](../music_upload/04_music_upload_write_path.md) §5·§7·§8(multipart·자리·저장소), [user_request_limit/00](../user_request_limit/00_per_account_request_limits.md), [identity_verification/00](../identity_verification/00_mvp_sandbox_identity_verification.md)(시연 공개 쓰기), [request_body_limit/00](../request_body_limit/00_request_body_size_limit.md), [artist_profile/00](../artist_profile/00_artist_profile_api.md)·[event_partner_profile/00](../event_partner_profile/00_event_partner_profile_api.md)(사진을 NSU-130에 넘김), [recommendation_generation/00](../recommendation_generation/00_recommendation_generation.md) 546·931행(`profileImageUrl`은 저장소가 생길 때까지 `null`)
  - 배포: [runbook](../../runbook/demo_deployment.md), [초기화 runbook](../../runbook/demo_reset.md)
- 확인한 버전: Spring Boot 4.1.1, Java 25, AWS SDK for Java v2 BOM 2.59.15(`S3Presigner`는 이미 쓰는 `s3` artifact에 있다. Context7로 `presignGetObject`·`signatureDuration`을 확인했다), Apache Tika core 3.4.0(이미 씀), JDK ImageIO, PostgreSQL 18(`INSERT … ON CONFLICT DO UPDATE … RETURNING old.*`, Context7로 확인), LocalStack 4.12.0(테스트)

---

## Decision

**ARTIST와 EVENT_PARTNER는 프로필 이미지 한 장을 `PUT`·`DELETE /api/v1/me/profile-image`로 올리고 지운다. 서버는 받은 JPEG·PNG를 다시 그려 긴 변 512px 이하 JPEG 한 장만 비공개 저장소에 두고 원본은 버린다. 이미지는 기존 프로필·추천 응답의 `profileImageUrl`(10분 서명 주소)로만 보이고, 보는 사람은 지금 계약이 그 프로필을 보여 주는 사람뿐이다. 저장소 객체는 DB 삭제 대기열에 적힌 키만 지우고, 탈퇴하면 계정 상태 트리거가 같은 트랜잭션에서 이미지 행을 지운다.**

| # | 항목 | 결정 | 근거 |
|---|---|---|---|
| D1 | 범위 | 올리기·교체(`PUT`), 삭제(`DELETE`), 기존 응답 세 곳의 `profileImageUrl`(05 자기 EVENT_PARTNER 프로필, 09 아티스트 프로필, 02 추천 결과의 `artist`)을 만든다. 이미지만 따로 조회하는 API는 두지 않는다. 회원마다 이미지는 한 장이다 | SSOT `ART-027`·`MVP-125`, 기존 계약의 보는 사람(05 §0, 09 §4.2, 02 §2) |
| D2 | 보는 사람과 주소 (H1) | 비공개 버킷에 두고, 응답마다 서명 주소(기본 10분)를 준다. 주소를 주는 곳은 지금 계약이 그 프로필을 보여 주는 곳뿐이다. 본인은 자기 이미지를 05·09에서, EVENT_PARTNER는 `ACTIVE` ARTIST의 이미지를 09 §4.2와 02에서 본다. EVENT_PARTNER의 이미지는 본인만 본다. 비로그인 공개, 다른 사용자에게 EVENT_PARTNER 이미지 보이기 같은 더 넓은 공개는 NSU-173이 정한다 | 2026-12-08 사용자 결정(H1), SSOT `SEC-118` Signed URL(재확인) |
| D3 | 저장 형식과 원본 (H4) | 원본을 남기지 않는다. 긴 변 512px 이하(확대하지 않음) JPEG(품질 0.85, sRGB, 메타데이터 없음) 한 장만 저장한다. 2026-12-08 사용자 결정이며, 원본을 버려 더 큰 크기가 필요해지면 사용자가 다시 올려야 한다(알려진 한계) | 2026-12-08 사용자 결정(H4) |
| D4 | 받는 입력 | multipart 파트 `image` 하나. JPEG·PNG만 받고 형식은 파일 앞 바이트로 판별한다. 파일 크기는 전역 multipart 상한(10MiB) 그대로다. 긴 변 8,192px 이하, 픽셀 수 50MP 이하(2026-12-08 실측으로 확정, 디코딩은 source subsampling). 진행형 JPEG의 scan(SOS 마커)이 50개를 넘으면 디코딩하지 않고 형식 오류다. JPEG의 EXIF 방향을 반영한다(PNG `eXIf`는 메타데이터를 읽지 않아 반영하지 않는다. PR #387 리뷰, 2026-12-10). 투명 영역은 흰 배경에 합친다. 디코딩 중 JVM 오류는 파일 문제가 아니라 `500`이다. CMYK·YCCK JPEG는 형식 오류다. 최소 크기는 없다. HEIC는 화면이 JPEG로 바꿔 보낸다 | Rationale D4 |
| D5 | 모듈과 공개 포트 | 새 패키지 `com.nsu.capstone.profileimage`. 다른 모듈이 쓰는 공개 타입은 `ProfileImages`(`mine(Jwt)`, `ofArtists(Collection<UUID>)`)와 `ProfileImageUrl` 둘이다. 저장·검사·정리·서명은 모듈 안에 둔다. music 저장소(`PrivateObjectStore`)는 공개하지 않는다 | architect 기반 후보 1, Rationale D5 |
| D6 | 표 | 역할 공용 `profile_images`(회원마다 한 행)와 삭제 대기열 `profile_image_deletions`를 새로 만든다(Flyway V29). 기존 프로필 표에 칸을 더하지 않는다. 객체 키는 `private/profile-images/<UUID v4>`이다 | Rationale D6 |
| D7 | 쓰기 순서 | 의도 기록(대기열에 새 키, 자동 커밋) → 저장소 PUT(트랜잭션 밖) → 짧은 트랜잭션(잠금 대기 3초, 계정 `ACTIVE` 확인, 의도 회수, upsert `RETURNING old.object_key`, 옛 키를 대기열에) → 커밋 뒤 옛 객체를 바로 지움. 결과를 모르는 커밋은 `500`이고 화면은 프로필을 다시 받는다 | Rationale D7 |
| D8 | 삭제 대기열과 정리 작업 | 정리 작업은 대기열에 적힌 키만 지운다. 1분마다 `FOR UPDATE SKIP LOCKED`로 최대 1,000개를 빌려 한 번에 지우고, 실패하면 1분부터 두 배씩 최대 1시간 뒤 다시 한다. 지운 키는 바로 잊지 않고 유예 시간(`intent-grace`, 기본 15분) 뒤 한 번 더 지운 다음 잊는다. 저장소 목록 권한(`ListBucket`)은 쓰지 않는다 | Rationale D8, 교차 심판 High 지적 |
| D9 | 탈퇴 (H2) | `users.status`가 `WITHDRAWN`이 되면 마이그레이션의 DB 트리거가 같은 트랜잭션에서 이미지 행을 지우고 키를 대기열에 넣는다. 탈퇴 코드(NSU-167)는 따로 부르지 않는다. 이는 authentication/02 D4의 예외이며, #370 D9와 같은 이유(잠금 순서·보존 조건·삭제 순서가 없는 표)로 고른 2026-12-08 사용자 결정이다. 강석윤 님이 #370 리뷰에서 D9 트리거에 반대하면 이 결정도 다시 묻는다 | 2026-12-08 사용자 결정(H2), SSOT `AUTH-162` 5항 |
| D10 | 정지와 글 프로필 삭제 | `SUSPENDED`는 이미지를 지우지 않고, 남에게 주소를 주지 않는다(D11의 `ACTIVE` 조인). 글 프로필 `DELETE`(05·09)는 이미지를 지우지 않는다. 이미지는 이 API의 `DELETE`나 탈퇴로만 지운다 | SSOT `AUTH-162` 5항, Rationale D10 |
| D11 | 읽기와 서명 | 읽기는 트랜잭션 밖에서만 한다. 트랜잭션 안에서 부르면 `IllegalStateException`이다. `mine(Jwt)`는 호출자 자신의 이미지라 계정 상태를 보지 않는다. `ofArtists`는 `ANY(uuid[])` 한 번으로 읽고 `users.role = 'ARTIST' AND status = 'ACTIVE'`인 회원만 돌려준다. 저장소가 꺼져 있으면 DB를 읽지 않고 빈 결과다. 이미지 키 조회(DB 오류)나 서명에 실패하면 그 칸만 `null`이고 ERROR 로그는 호출 한 번에 한 줄이다(여러 키가 실패하면 실패 개수를 적고 키·주소는 남기지 않는다). 이미지 때문에 프로필·추천 응답이 실패하지 않는다 | #370 D8, Rationale D11 |
| D12 | 주소 재사용과 캐시 | 서명 기간 `profile-image.url-ttl`(기본 10분, 1~10분, 기동 때 검사). 같은 키의 주소는 실제로 쓸 수 있는 남은 시간이 서명 기간의 절반 이상이면 다시 준다(서버마다 크기 상한이 있는 메모). 실제 만료는 주소의 만료와 서명에 쓴 자격 증명의 만료 중 이른 시각이고, 만료를 알 수 없는 임시 자격 증명이면 다시 주지 않는다. 객체 메타데이터는 `Content-Type: image/jpeg`, `Cache-Control: private, no-cache`다. 서명할 때 응답 머리글 `Cache-Control: private, must-revalidate`와 `Expires: 주소의 만료 시각`을 함께 서명해(`response-cache-control`·`response-expires`) 브라우저가 주소 만료 뒤에는 캐시 응답을 재검증 없이 쓰지 않게 한다. 최소 유효 시간은 약속하지 않는다. 지운 뒤에도 이미 받은 이미지는 브라우저가 최대 10분(지우기 전에 받은 주소의 만료까지) 보여 줄 수 있다. API 응답의 `Cache-Control: no-store`는 그대로 둔다 | Rationale D12 |
| D13 | 오류 코드·요청 한도·시연 필터 | 새 `code` 4개: `PROFILE_IMAGE_UNAVAILABLE`(503), `PROFILE_IMAGE_BUSY`(503), `UNSUPPORTED_PROFILE_IMAGE_FORMAT`(400), `PROFILE_IMAGE_DIMENSIONS_OUT_OF_RANGE`(400). 크기 초과는 전역 표준 `413`(`ProblemDetail`)이고 이미지 전용 코드를 두지 않는다. 요청 한도는 글 프로필과 같은 `PROFILE`(10건 연달아, 그 뒤 2분마다 1건)을 함께 쓴다. 시연 서버 쓰기 필터(`403 DEMO_WRITE_NOT_ALLOWED`)는 예외 없이 적용한다 | Rationale D13 |
| D14 | multipart 읽기 | music의 지연 파서와 실패 분류를 `global/web`의 공개 클래스 `MultipartParts`로 옮기고 music과 이 모듈이 함께 쓴다. 업로드 매핑은 `@MultipartEndpoint`로 등록한다. "파일 파트 하나만"은 이 모듈이 검사한다 | Rationale D14 |
| D15 | 개인정보와 보안 (H3) | 프로필 이미지를 개인정보로 다루고 처리방침에 넣는다. 수집 항목: 프로필 사진(선택), 보관: 회원이 지우거나 탈퇴할 때까지, 2026-12-08 사용자 결정. 원본과 위치 정보(EXIF·GPS)는 남기지 않는다(다시 그리며 버림). Malware Scan은 곡과 같은 시점 규칙으로 NSU-194가 붙이고, 저장 객체는 서버가 다시 그린 JPEG라 사용자가 보낸 바이트가 남지 않는다 | 2026-12-08 사용자 결정(H3), SSOT `SEC-118`·`SEC-120` |
| D16 | 로그 | 주소는 로그에 남기지 않는다(`ProfileImageUrl.toString` 가림). 서명 실패는 ERROR, 잠금 대기 초과·교착은 WARN, 대기열에서 5번 넘게 실패한 키는 WARN(키만)이다 | #370 D11, Rationale D16 |

### 배포 때 필요한 것 (H5)

머지는 2026-12-12 시연 전이다(2026-12-09 사용자 결정). 순서는 #362 → #386 → 이 PR이다(#367·#370은 머지됨). 배포할 때 아래가 필요하며, PR의 "특이사항"(설정·배포 영향)에 같은 목록을 적는다.

| 항목 | 내용 |
|---|---|
| 저장소 권한 | 곡과 같은 버킷(music_upload/01의 버킷 하나 결정)에 새 prefix `private/profile-images/`를 쓴다. 서버 역할에 그 prefix만 `s3:PutObject`·`s3:GetObject`·`s3:DeleteObject`를 주고, 버킷에 `s3:GetBucketVersioning`을 준다. `s3:ListBucket`은 필요 없다 |
| 환경 변수 | `PROFILE_IMAGE_STORAGE_ENABLED`(기본 `false`), `PROFILE_IMAGE_STORAGE_BUCKET`, `PROFILE_IMAGE_STORAGE_REGION`(기본 `ap-northeast-2`) |
| nginx | `location = /api/v1/me/profile-image`에 `client_max_body_size 11m`(파일 10MiB + multipart 경계). 다른 경로의 권장값은 그대로. [배포 요구사항](../../runbook/demo_deployment.md) N4에 설정과 10MiB 경계 확인을 적었다 |
| 메모리·처리 시간 | 저장소를 켜기 전에 배포 환경에서 진행형 JPEG(4:4:4, 50MP 가까이, scan 50개) 2건을 동시에 올려 앱 전체 RSS와 처리 시간을 잰다. 호스트 메모리 안에 들지 않으면 켜지 않고 `image-decode.slots`나 픽셀 상한을 다시 정한다(Rationale D4) |
| 버킷 버전 관리 | 켠 적이 없어야 한다. 켠 적이 있으면 서버가 시작하지 않는다(지운 사진이 이전 버전으로 남기 때문) |
| 운영 DB | PostgreSQL 18이어야 한다(`RETURNING old`). 18 미만이면 마이그레이션이 실패한다. 시연 DB는 [ADR demo_environment/02](../demo_environment/02_aws_demo_infrastructure.md) D5(#342)가 RDS PostgreSQL 18.7로 정했다. 서울 리전 주문 가능 여부는 NSU-151이 확인한다 |
| CSP | 지금은 CSP 머리글이 없다. 나중에 넣으면 `img-src`에 버킷 주소를 더한다 |
| 시연 초기화 | 시연 버킷은 시연 환경 전용이다([ADR demo_environment/02](../demo_environment/02_aws_demo_infrastructure.md), #342). 그래서 초기화 3단계가 `private/profile-images/`를 다른 업로드 접두어와 함께 통째로 비운다. 회원 한 명의 사진은 탈퇴 트리거가 지우고, 운영자가 행을 지울 때는 같은 트랜잭션에서 키를 삭제 대기열에 넣는다([demo_reset](../../runbook/demo_reset.md)) |
| 요청 본문 버퍼링 | nginx의 이 경로에서 `proxy_request_buffering`을 켠 채로 둔다(nginx 기본값). 서버는 파트를 읽을 때부터 디코딩 자리를 잡으므로(계약 16 §2.2), 버퍼링을 끄면 본문을 천천히 보내는 요청 2개가 자리를 모두 잡아 다른 올리기가 `PROFILE_IMAGE_BUSY`가 된다(보안 리뷰 LOW, 2026-12-08). NSU-151에 같은 요구를 적는다 |
| 저장소 끄기 | 켠 적이 있는 환경에서 `PROFILE_IMAGE_STORAGE_ENABLED=false`로 바꾸려면 삭제 대기열이 빈 뒤에 끈다. 꺼진 동안은 정리 작업이 돌지 않는다 |

### 범위 밖

| 항목 | 맡는 곳 |
|---|---|
| 비로그인 공개, EVENT_PARTNER 이미지를 다른 사용자에게 보이기 | NSU-173 |
| 탈퇴 절차와 authentication/02 D4 표 행 | NSU-167(강석윤 님). 이 ADR은 행 추가 요청만 한다 |
| Malware Scan | NSU-194 |
| 처리방침 문구 | NSU-133·NSU-165 |
| 마이페이지·추천 카드 화면 | 이성범 님(프론트). 요청은 지휘 세션이 Slack으로 보낸다 |
| 추천 다시 보기(`GET …/latest`) 응답의 이미지 | NSU-86. 아직 구현되지 않았고, 만들 때 같은 `ofArtists`를 쓴다 |
| 여러 크기(썸네일) 만들기, CDN | 필요해질 때. 원본이 없으므로 512px보다 큰 크기는 다시 올려야 한다(D3) |

## Context

### 요구사항과 이미 정한 것

- SSOT `ART-027`은 아티스트 프로필 항목에 프로필 이미지를 두고, `MVP-125`는 마이페이지에서 EVENT_PARTNER 프로필을 관리하게 한다. 이미지를 누가 볼 수 있는지는 SSOT가 따로 정하지 않았다.
- `STORAGE-101`은 Profile Image를 DB에 Binary로 두지 않고 Object Storage에 두며, DB에는 Storage Key와 Metadata만 두게 한다. `SEC-118`은 File Type Validation, Malware Scan, Signed URL, Rate Limiting을 요구한다. Malware Scan의 적용 시점은 v1.28 초안이 정했다(허용 목록 밖 사용자가 파일을 올릴 수 있게 되기 전, NSU-194).
- `AUTH-162`(v1.25 초안) 5항은 탈퇴 때 DB의 개인정보를 탈퇴 처리 안에서 즉시 파기하고, `SUSPENDED`는 파기하지 않게 한다. 파기 순서·잠금 같은 구현 방식은 GitHub 탈퇴 ADR(authentication/02)이 관리한다. 그 D4는 "DB 트리거는 V11(아티스트 프로필)만, 나머지는 탈퇴 절차 코드가 지운다"이다(2026-11-27 Slack 확정, 문서 상태 Proposed).
- 계약은 사진을 이 이슈에 넘겼다. 05 §0과 09 §0은 "프로필 사진(NSU-130)"을 범위 밖에 두었다. 02 §2.1은 `artist.profileImageUrl`을 "문자열 또는 `null`, 이미지가 없으면 `null`"로 이미 정했고 주소 형식은 정하지 않았다(02 §0). recommendation_generation/00은 저장소가 생길 때까지 이 칸을 `null`로 둔다(546·931행).
- 시연 서버의 공개 쓰기 필터는 기능 목록이 아니라 기본 거절이라, 프로필 이미지를 따로 막을 필요가 없다(identity_verification/00. 필터 코드는 열린 PR #372에 있다).
- PR #370(NSU-87, recommendation_generation/03)은 같은 저자의 2026-12-07 설계다. 서명은 트랜잭션 밖(D8), 재생 기록은 계정 상태 트리거로 탈퇴 트랜잭션에서 지움(D9, authentication/02 D4 표에 행만 요청), 주소를 담는 타입은 `toString`을 가리고 API 응답은 `no-store`(D11)이다.
- multipart 규칙은 music_upload/04 §7·§8과 00 §12다. 업로드 매핑(`@MultipartEndpoint`)이 아닌 경로의 multipart 요청은 인증보다 먼저 `415`이고, 업로드 매핑은 지연 파싱·파일 10MiB·요청 36MiB다.

### 지금 코드 (2026-12-08 `main` a5ea0510)

- 이미지 코드·표·저장소가 없다. 프론트 체험판은 사진을 브라우저에 저장한다(09 §8, event_partner_profile/00 Context).
- 저장소는 music만 쓴다. `MusicConfig`가 `S3Client`와 `S3PrivateObjectStore`를 만들고, 저장소가 켜져 있으면 기동 때 버킷 버전 관리를 검사한다(`requirePermanentDeletes`). 자격 증명은 AWS SDK 기본 provider chain(IAM 역할)이고, 호출 상한은 시도별 5초·전체 15초다(`config/music.properties`).
- multipart는 `config/web.properties`가 지연 파싱, 파일 10MB, 요청 36MB로 둔다. `MultipartEndpoints`는 `@MultipartEndpoint` 매핑의 메서드와 경로를 함께 대조한다. 파서는 `music/MultipartFormParts`(`FormParts.read()`·`close()`)이고, 실패 분류는 `FormFields.invalid()`·`CLIENT_CAUSES`·`serverFailure()`에 기댄다.
- 요청 한도 `RequestBudget.PROFILE(MEMORY_FALLBACK)`은 10건 연달아, 그 뒤 2분마다 1건이다(`user-request-limit.properties`). 05·09의 수정·삭제가 함께 쓴다.
- `ArtistReadAccess`(`identity/application`)는 ARTIST에게 자기 프로필만, EVENT_PARTNER에게 `ACTIVE` ARTIST만 보여 주고, 그 밖에는 `ARTIST_NOT_FOUND`다. `ArtistProfileController.view`(54~66행)가 쓴다.
- `users`는 `role IN ('ARTIST', 'EVENT_PARTNER')`, `status IN ('ACTIVE', 'SUSPENDED', 'WITHDRAWN')` 검사가 있다(V2). 마이그레이션은 모두 `SET LOCAL lock_timeout = '3s'`로 시작한다. 스케줄러(`SchedulingConfig`)가 있다. Hikari `connection-timeout`은 기본값(30초)이다.
- 테스트(Testcontainers)와 compose의 DB는 `pgvector/pgvector:0.8.6-pg18`이다.

### 시연 배포

2026-12-12 공개 배포는 EC2 한 대에 nginx와 Spring Boot 컨테이너다. 이 기능은 시연 전에 머지하므로(2026-12-09 사용자 결정) 표와 트리거(마이그레이션)는 그 배포에 들어간다. 저장소 스위치의 기본값은 꺼짐이라, 켜기 전에는 `PUT`이 `503 PROFILE_IMAGE_UNAVAILABLE`이고 모든 `profileImageUrl`이 `null`이다.

## Synthesis decision (architect)

- 실행: 2026-12-08 19:13~19:43, checkpoint 모드(후보와 스케치는 `/tmp/arena-nsu-130/`에만). 조사(Phase A)는 how explorer 3개와 why investigator 2개(Sonnet high)였다. 후보(Phase B)는 Opus high 둘이고, 관점은 후보 1 "공개 인터페이스를 가장 작게", 후보 2 "데이터 모델과 소유권 경계 먼저"였다.
- 교차 심판: **Codex**(gpt-6.2-astra high, `arena-judge.sh` exit 0). 후보를 A·B로만 가렸다. 판정은 A(후보 1) 18/30, B(후보 2) 17/30이고 기반으로 A를 권했다. 이 세션의 채점도 같다(후보 1: 데이터 5, 보안 4, 경계 5, 성능 4, 운영 3, 계약 4 / 후보 2: 4, 4, 4, 4, 4, 5).
- **기반: 후보 1.** 새 키를 현재 이미지로 확정하는 일과 의도 기록을 없애는 일이 같은 DB 커밋에 있다. 정리 작업은 DB에 적힌 키만 지운다. 후보 2의 "행이 가리키지 않는 객체를 목록으로 찾아 지움"은 오래 멈춘 업로드의 살아 있는 객체를 지울 수 있고(심판 High), 같은 버킷·prefix를 다른 DB(로컬·다른 환경)가 쓰면 그 환경의 이미지까지 지우며, `s3:ListBucket` 권한이 새로 필요하다.

받아들인 접목(후보 2와 심판에서):

1. 읽기는 트랜잭션 밖, `ACTIVE` ARTIST만(D11). 추천은 스냅숏이 끝난 뒤 한 번 부른다(#370 D8과 같은 순서). `CurrentFacts`는 바꾸지 않는다.
2. 디코더 메모리 실측(D4). 프로그레시브 JPEG의 계수 버퍼까지 넣어 최대 입력 × 자리 2개에서 힙과 네이티브 메모리의 최대치를 잰다. 결과로 픽셀 상한(초안 50MP)과 자리 수를 정한다.
3. 오류 코드에서 "꺼짐"과 "혼잡"을 나눔(D13). 기존 `ARTIST_PROFILE_BUSY`(`ErrorCode` 102행) 선례와 같다.
4. 업로드 상한은 전역 multipart 상한(파일 10MiB) 그대로(D13). 이미지 전용 크기 속성과 `413` 코드를 두지 않는다. 따로 둔 속성은 비교 코드가 빠지면 조용히 무시된다(심판 지적).
5. multipart 읽기를 하나로(D14). 두 경로가 따로 파싱하지 않게 한다(심판 경고).

버린 것:

| 후보 | 버린 이유 |
|---|---|
| 탈퇴를 공개 메서드 `eraseOnWithdrawal`로(후보 2, 심판 접목 1) | 심판은 #370 D9를 보지 않고 판정했다. 사람 판단 H2로 올려 트리거로 정했다(D9) |
| 응답마다 새 주소(후보 2) | 추천을 다시 볼 때마다 이미지 100장을 다시 받는다. 남은 시간이 절반 이상이면 같은 주소를 준다(D12) |
| 최소 변 128px(후보 1) | 작은 이미지를 거절할 근거가 약하다. 확대하지 않고 그대로 저장한다(D4) |
| 이미지 전용 5MB 상한과 `PHOTO_TOO_LARGE`(후보 1) | 접목 4 |
| `If-None-Match: *` 조건부 PUT(후보 1) | 키가 UUID v4라 덮어쓸 다른 객체가 없다. 막을 것이 없는 조건이다 |
| "최소 5분 유효" 약속(후보 1) | 서명 기간 하한 1분과 모순이고(심판 Medium), 임시 자격 증명이 먼저 바뀌면 지킬 수 없다. "최대 10분, 실패하면 다시 받는다"로 바꿨다(D12) |

후보 1에서 더 바꾼 것: `mine(UUID)` → `mine(Jwt)`(심판 High: 인증 주체에 묶이지 않음), 출력 1024px → 512px(H4), 자리 대기 초과는 `UNAVAILABLE`이 아니라 `BUSY`, 삭제 대기열에 `deleted_at`과 두 번 삭제(심판 High), 저장소가 꺼졌을 때 빈이 `null`이 아니라 꺼짐 구현(심판 Medium), 롤백 순서(심판 Medium, 설계 상세), 이름 profile-photo → profile-image(SSOT 용어 Profile Image와 응답 칸 `profileImageUrl`에 맞춤).

### 사용 예시

다른 모듈은 아래 두 줄만 안다. 저장·검사·정리·서명은 보이지 않는다.

```java
// 09 자기 아티스트 프로필 조회(05도 같다). 서비스의 트랜잭션이 끝난 뒤 부른다
ArtistProfileResponse body = profiles.mine(caller);
return body.withProfileImageUrl(profileImages.mine(caller).orElse(null));

// 02 추천 결과. 스냅숏(tx1)이 끝난 뒤 한 번 부른다
Map<UUID, ProfileImageUrl> images = profileImages.ofArtists(snapshot.artistIds());
return RecommendationResponse.of(snapshot, images); // 없는 아티스트는 null
```

### 심판·후보의 사실 오류 바로잡기

| 오류 | 바로잡은 내용 |
|---|---|
| 키 생성에 `ids.next()` | 그런 메서드는 없다(실제 생성기는 `generate()`). 이 설계는 객체 키에 UUID v4(`UUID.randomUUID()`)를 쓴다(D6) |
| EVENT_PARTNER의 첫 저장을 글 프로필 행에 붙임 | `event_partner_profiles.name`은 `NOT NULL`이고 05 §3은 "`updatedAt = null` ⇔ 프로필 없음 ⇔ `name = null`"이다. 이미지를 그 표에 두면 이름 없는 행이 생겨 불변식이 깨진다. 따로 표를 둔다(D6) |
| `PROFILE` 충전 속도 | 2분마다 1건이다(`refill-every=PT2M`) |
| 시연 쓰기 필터가 `main`에 있음 | 필터 코드는 열린 PR #372에 있다. 이 기능은 #372 뒤에 머지되므로 계약에는 그대로 적는다 |
| `MultipartFormParts`만 옮기면 됨 | 실패 분류가 `FormFields.invalid()`·`CLIENT_CAUSES`·`serverFailure()`에 기댄다. 함께 옮기고 music은 위임한다(D14) |
| 프로필 응답 필드 집합 테스트가 없음 | 있다(`ArtistProfileApiIntegrationTest` 38행, `EventPartnerProfileApiIntegrationTest` 37행). 칸을 더할 때 함께 고친다 |
| `CurrentFacts`·`RecommendationViewTest`를 고침 | 해당 없음. `CurrentFacts`는 바꾸지 않고, 이미지는 스냅숏 뒤에 붙인다 |
| 새 경로를 `SecurityConfig`에 더함 | 경로는 기존 `authenticated()` 규칙에 떨어진다. 역할은 `@PreAuthorize`로 본다. `SecurityConfig`는 고치지 않는다 |
| `415`가 역할 검사 뒤 | multipart가 아닌 본문의 `415`는 MVC 매핑 단계라 `@PreAuthorize`보다 먼저 날 수 있다. 계약의 검사 순서에 반영했다 |
| 공용 `IntegrationTestBase` | 없다. 모듈별 베이스(`EventIntegrationTestBase` 등)를 본떠 이 모듈의 베이스를 만든다 |
| 다시 보기(`/latest`)에 이미지를 붙임 | 아직 구현되지 않았다(NSU-86) |
| OpenAPI 개수 테스트 | 병합 기준 개수 + 2(`PUT`·`DELETE`)다. 열린 PR이 먼저 머지되면 그 수가 바뀐다 |
| 바뀌는 파일 목록 | runbook을 넣어 9묶음이다(설계 상세) |

## Rationale

비교표의 관점은 정확성, 보안, 성능, 메모리, 확장성, 운영 부담, 사용자 경험, 구현량이다. 차이가 없는 관점도 행을 남긴다. D1(범위)은 SSOT와 기존 계약이 정해 비교표가 없다.

### D2 보는 사람과 주소 (H1, 2026-12-08 사용자 결정)

아티스트가 이미지를 올리면 행사관계자가 아티스트 프로필 화면과 추천 카드(최대 100장)에서 본다. 화면은 받은 주소를 `<img src>`에 넣기만 한다.

| 관점 | 가. 비공개 버킷 + 10분 서명 주소, 기존 계약 대상만 (채택) | 나. 공개 주소(비로그인 포함 누구나) | 다. 서버가 이미지를 직접 전달 |
|---|---|---|---|
| 정확성 | SSOT `SEC-118`의 Signed URL과 맞다 | `SEC-118`과 어긋난다 | 맞다(서버가 매번 권한 확인) |
| 보안 | 주소를 복사해 넘기면 최대 10분 볼 수 있다. 지우면 주소가 바로 실패한다. 이미 받은 이미지는 브라우저가 최대 10분 보여 줄 수 있다 | 주소가 퍼지면 지울 때까지 누구나 본다. "EVENT_PARTNER 이미지는 본인만"이 깨진다 | 회수가 즉시다. `<img>`는 Bearer 토큰을 못 보내 쿠키 로그인이나 주소에 토큰을 넣어야 한다(토큰이 서버 기록에 남음) |
| 성능 | 서명은 서버 안 계산이라 외부 호출이 없다. 추천 100명도 DB 조회 1번. 전송은 S3가 한다 | 가장 빠르다(CDN 캐시) | 추천 화면 1번에 이미지 요청 최대 100개가 서버 스레드를 쓴다 |
| 메모리 | 같은 이미지의 주소를 몇 분 기억(항목당 1KB 미만) | 차이 없음 | 이미지 전달 버퍼 |
| 확장성 | 전송을 S3가 맡는다 | CDN이 맡는다 | 서버를 늘려야 한다 |
| 운영 부담 | prefix 권한(H5) | 버킷 공개 설정을 풀어야 한다(보안 검토) | 새 인증 방식 |
| 사용자 경험 | `<img src>` 그대로. 같은 주소를 재사용해 다시 볼 때 빠르다 | 가장 단순하고 링크 공유가 된다 | 쿠키 로그인 준비 필요 |
| 구현량 | 중간 | 적다 | 많다 |

- 가를 고른 이유: 개인정보 노출이 가장 작고 SSOT와 맞는다. 나중에 공개(나)로 넓히기는 쉽지만, 공개로 시작하면 이미 퍼진 주소는 되돌릴 수 없다. 더 넓은 공개는 NSU-173이 정한다.

### D3 저장 형식과 원본 (H4, 2026-12-08 사용자 결정)

| 관점 | 가. 원본 버림, 긴 변 512px JPEG (채택) | 나. 원본 버림, 긴 변 1024px JPEG | 다. 원본도 보관 |
|---|---|---|---|
| 정확성 | 저장 형식이 하나다 | 같다 | 두 벌을 맞춰 관리한다 |
| 보안 | 위치정보와 숨긴 데이터가 남지 않는다 | 같다 | 원본에 위치정보가 남고 파기 대상이 두 배다 |
| 성능 | 한 장 약 40~80KB, 추천 100장 약 4~8MB | 약 150~250KB, 100장 약 15~25MB | 원본은 몇 MB |
| 메모리 | 차이 거의 없음(디코딩이 대부분) | 같다 | 같다 |
| 확장성 | 저장·전송 비용이 가장 적다 | 약 3배 | 가장 많다 |
| 운영 부담 | 차이 없음 | 차이 없음 | 파기 대상이 늘어난다 |
| 사용자 경험 | 카드·프로필(표시 256px 이하)에 선명하다 | 큰 화면에서 더 선명하다 | 나중에 큰 크기를 다시 만들 수 있다 |
| 구현량 | 차이 없음 | 차이 없음 | 키 두 개 관리 |

- 가를 고른 이유: 저장·전송이 가장 작고 화면 표시 크기(256px 이하)의 2배라 고해상도 화면에서도 선명하다. 원본이 없어 더 큰 크기는 다시 올려야 하는 것은 알려진 한계다. 프론트 요청에 "서버는 긴 변 512px JPEG만 저장한다, 프로필 화면 표시 크기는 256px 이하 기준"을 넣는다.

### D4 받는 입력

| 관점 | 가. JPEG·PNG만, 서버가 다시 그림, HEIC는 화면이 변환 (채택) | 나. HEIC·WebP까지 서버가 받음 |
|---|---|---|
| 정확성 | JDK ImageIO가 읽는 형식만 받아 판별·디코딩이 한 라이브러리다 | 형식마다 디코더가 달라 방향·색 처리가 갈린다 |
| 보안 | 자바 디코더만 쓴다. 헤더의 가로·세로로 픽셀 폭탄을 디코딩 전에 막는다 | 네이티브 디코더(libheif 등)의 취약점 표면이 생긴다 |
| 성능 | 차이 없음(다시 그리기가 대부분) | HEIC 디코딩 비용이 더 든다 |
| 메모리 | 50MP × 자리 2개의 디코딩 버퍼(실측으로 확정) | 네이티브 메모리가 JVM 밖에서 늘어난다 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 없음 | 네이티브 라이브러리 배포·패치 |
| 사용자 경험 | 아이폰 HEIC는 화면이 JPEG로 바꿔 보낸다(브라우저가 바꿔 주지 않는 경우 대비) | 아무 사진이나 올린다 |
| 구현량 | EXIF 방향 파서(APP1·TIFF 0x0112, 손으로 씀) | 새 의존성과 형식별 처리 |

- 가를 고른 이유: 새 네이티브 의존성 없이 보안 표면을 가장 작게 둔다. HEIC 변환은 화면이 이미 이미지 크기를 줄이는 김에 한다.
- 최소 크기를 두지 않는다. 작은 이미지는 확대하지 않고 그대로 저장한다. 거절할 근거가 약하다.
- 투명 영역은 흰 배경에 합친다. JPEG는 투명을 담지 못한다.
- CMYK·YCCK JPEG는 형식 오류다. ImageIO가 색을 바르게 읽지 못한다. ICC 프로필은 버린다(sRGB로 가정). 색이 조금 달라질 수 있는 것은 알려진 한계다.
- 픽셀 상한 50MP와 자리 2개는 실측으로 확정했다(2026-12-08, impl-nsu-130. 7,071×7,071 입력 2개 동시, temurin 25, G1, CPU 2개). 통째 디코딩은 RGBA8 PNG 2개에 힙 1,200MiB가 들고 RGBA16 PNG은 1개에 896MiB가 들어 맞지 않는다. `ImageReadParam.setSourceSubsampling`(배율 = 긴 변 / 1,024)으로 읽으면 모든 형식이 2개 동시에 힙 64~96MiB다. 그래서 상한을 낮추지 않고 코덱은 subsampling으로 읽는다. 출력은 긴 변 512px이라 화질 차이가 없다.
- 진행형 JPEG의 계수 버퍼는 네이티브 메모리라 subsampling으로 줄지 않는다. 2개 동시 최대 RSS는 4:2:0이 461MiB, 4:4:4가 746MiB(JVM 자체 약 40MiB 포함)다. 이 값은 디코딩 실험 프로세스의 최대 RSS다. 배포 앱 전체와 같은 호스트의 다른 서비스를 합친 메모리가 시연 서버(t3.small, 2GiB) 안에 드는지는 이 값으로 판단할 수 없다. 그래서 저장소를 켜기 전에 배포 환경에서 동시 업로드의 앱 전체 RSS와 처리 시간을 잰다("배포 때 필요한 것"). 앱 전체 RSS는 아직 재지 않았다(알려진 한계).
- 같은 scan을 반복해 붙인 진행형 JPEG는 작은 파일로 디코딩 시간을 끝없이 늘린다(실측: 369KB, scan 1,010개, 1개에 145초). 그래서 디코딩 전에 SOS 마커(`FF DA`)를 세어 50개를 넘으면 형식 오류로 거절한다. 일반 진행형 JPEG는 scan이 10개 안팎이다. 상한은 실측으로 정했다(7,071×7,071 1개, 실제 코덱, CPU 2개): scan 10개 1.1~1.7초, 32개 3.2~3.7초, 50개 5.9~8.2초, 100개 9.3~13.7초. 100개는 자리 하나를 10초 넘게 잡고, 32개는 드문 인코더의 정상 파일을 거절할 여지가 커 50개로 정했다. 시연 서버(t3.small)에서는 재지 못해 더 느릴 수 있다(알려진 한계). 디코딩 시간 상한 뒤 중단하는 안은 ImageIO의 `abort`가 진행형 입력을 읽는 중에 듣는지 확인되지 않아 고르지 않았다. 새 `code`·설정 없이 기존 `UNSUPPORTED_PROFILE_IMAGE_FORMAT`을 쓴다. 화면은 다른 파일을 고르게 하면 된다.
- 구현 감사(2026-12-08)로 방어를 두 겹으로 했다. 사전 검사는 SOS 마커와 함께 예약 마커(`FF DE`·`FF DF`·`FF F0`~`FF FD`)가 있는 JPEG를 거절한다(그 뒤에 scan을 숨겨 세기를 피할 수 있기 때문). 디코더에도 같은 scan 상한을 건다(`setSourceProgressivePasses`). 이미지 메타데이터는 읽지 않는다(PNG 압축 텍스트를 풀지 않음). EXIF 방향만 손으로 쓴 파서로 읽는다.

### D5 모듈과 공개 포트

| 관점 | 가. 새 모듈, 공개 타입 2개 (채택) | 나. music의 `PrivateObjectStore`를 공개해 함께 씀 | 다. 두 프로필 모듈이 각자 구현 |
|---|---|---|---|
| 정확성 | 저장·삭제 규칙이 한 곳이다 | 곡 서류 저장소의 규칙(보관 주기 등)과 이미지 규칙이 섞인다 | 두 벌이 갈라진다 |
| 보안 | 호출자는 키를 볼 수 없고 주소만 받는다 | 다른 모듈이 서류 prefix 키를 다룰 길이 생긴다 | 두 벌 모두 검사해야 한다 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 새 소비자(댓글 작성자 등)는 같은 두 메서드를 쓴다 | 소비자마다 키 규칙을 안다 | 소비자마다 중복 |
| 운영 부담 | `S3Client` 하나 더(빈 아님) | 차이 없음 | 많다 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 중간 | 적다 | 많다 |

- 가를 고른 이유: 호출자가 알아야 할 개념이 "내 이미지"와 "아티스트들의 이미지" 둘뿐인 깊은 모듈이다. `S3Client`·`S3Presigner`는 모듈 안에서 만들고 빈으로 내놓지 않아 다른 모듈이 같은 버킷을 다룰 길이 없다.

### D6 표

| 관점 | 가. 역할 공용 새 표 + 삭제 대기열 (채택) | 나. `artist_profiles`·`event_partner_profiles`에 칸 추가 |
|---|---|---|
| 정확성 | 글 프로필이 없어도 이미지가 있을 수 있다. 05 §3 불변식이 그대로다 | EVENT_PARTNER는 `name NOT NULL`이라 이름 없이 이미지만 올릴 수 없다 |
| 보안 | 키 형식을 `CHECK`로 막는다 | 같다 |
| 성능 | 추천 100명도 `ANY(uuid[])` 한 번 | 표마다 조회 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 역할이 늘어도 표가 하나다 | 표마다 칸 |
| 운영 부담 | 트리거 3개 | 표마다 트리거 |
| 사용자 경험 | 이미지부터 올려도 된다 | 글 프로필을 먼저 저장해야 한다 |
| 구현량 | 표 2개 | 칸 추가 2번과 글 프로필 코드 수정 |

- 가를 고른 이유: 이미지와 글 프로필의 생명주기가 다르다(D10). 객체 키의 UUID는 v4다. 주소를 보는 사람에게 올린 시각을 드러내지 않는다(UUIDv7은 시각을 담는다).

### D7 쓰기 순서

| 관점 | 가. 의도 기록 → 저장소 PUT → 짧은 트랜잭션 (채택) | 나. 트랜잭션 안에서 저장소 PUT | 다. 저장소 PUT → 트랜잭션, 고아는 목록으로 정리 |
|---|---|---|---|
| 정확성 | 저장소에 올린 모든 키가 먼저 DB에 적힌다. 멈춘 요청의 키도 대기열이 지운다 | 커밋 실패 뒤 객체가 남을 수 있다 | 목록 정리가 살아 있는 객체를 지울 수 있다(심판 High) |
| 보안 | 탈퇴·삭제 뒤 남는 객체가 없다 | 고아 객체에 개인정보가 남는다 | 같은 버킷을 쓰는 다른 환경의 객체를 지울 수 있다 |
| 성능 | DB 연결은 트랜잭션 동안만 잡는다 | 업로드(최대 15초) 동안 연결과 잠금을 잡는다 | 가와 같다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 연결 풀을 오래 잡지 않는다 | 동시 업로드가 풀을 비운다 | 가와 같다 |
| 운영 부담 | 대기열 감시(WARN) | 고아 수동 정리 | `ListBucket` 권한 |
| 사용자 경험 | 차이 없음 | 혼잡 때 다른 API까지 느려진다 | 차이 없음 |
| 구현량 | 중간 | 적다 | 중간 |

- 가를 고른 이유: 저장소 호출을 트랜잭션 밖에 두면서도 DB가 모르는 객체가 생기지 않는다. 트랜잭션은 계정 확인, 의도 회수, upsert, 옛 키 기록만 하고 네트워크 호출이 없다.
- 결과를 모르는 커밋(커밋 응답 전 연결 끊김)은 `500`이다. 화면은 프로필을 다시 받아 실제 상태를 본다. 다시 올려도 안전하다(나중 것이 남고 앞 것은 대기열이 지운다).

### D8 삭제 대기열과 정리 작업

| 관점 | 가. DB에 적힌 키만, 확인 삭제 두 번 (채택) | 나. 저장소 목록과 표를 대조해 고아 삭제(후보 2) |
|---|---|---|
| 정확성 | 지울 키는 DB가 안다. 멈췄다 깨어난 요청이 유예 시간 뒤에 객체를 올려도 두 번째 삭제가 지운다 | 업로드 중인 객체를 고아로 볼 수 있다 |
| 보안 | 다른 환경의 객체를 건드리지 않는다 | 같은 prefix를 쓰는 다른 DB의 이미지를 지운다 |
| 성능 | 1분마다 최대 1,000개, `DeleteObjects` 한 번 | 전체 목록 조회(객체 수에 비례) |
| 메모리 | 한 번에 1,000개 | 목록 크기 |
| 확장성 | `SKIP LOCKED`로 서버 여러 대가 나눠 처리 | 목록 조회가 서버마다 겹친다 |
| 운영 부담 | 5번 넘게 실패한 키 WARN | `ListBucket` 권한, 목록 비용 |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | 중간 | 중간 |

- 가를 고른 이유: 심판의 High 지적(정리가 늦은 PUT을 앞지르면 영구 고아)을 막는다. 회수는 "아직 정리 작업이 건드리지 않은 의도 행"(`attempts = 0 AND deleted_at IS NULL`)만 지운다. 정리 작업이 먼저 빌린 키라면 요청은 회수에 실패해 `503`이고 자기 키를 지운다. 그 직후 멈춰도 두 번째 삭제가 지운다.
- 남는 위험: 의도 기록과 저장소 PUT 사이에서 유예 시간의 약 2배보다 오래 멈춘 뒤 PUT하고 바로 죽으면 객체가 남는다. 기동 검사(`intent-grace ≥ 4 × (api-call-timeout + Hikari connection-timeout + 2 × 3초)`, 기본값으로 15분 ≥ 88초. Hikari `connection-timeout`은 #381로 1초)가 정상 경로가 유예 시간 안에 끝나게 한다. 자리 대기는 의도 기록 전이라 넣지 않는다. 이렇게 DB에 기록 없이 남은 객체는 지울 수 없다. 철거·시연 초기화도 그 환경 DB가 적은 키만 지우므로(설계 상세의 롤백, 배포 표의 시연 초기화) 같은 prefix를 다른 환경과 함께 쓰면 이 객체는 남는다(알려진 한계).
- 정리 작업은 전용 스케줄러(스레드 1개)에서 돈다. 앱의 예약 작업이 스레드 하나를 함께 쓰므로, 저장소 장애 때 `DeleteObjects`가 호출 상한(15초)까지 걸려 다른 예약 작업을 밀지 않게 하려는 것이다(구현 감사 LOW, 2026-12-08). 앱 전체 `spring.task.scheduling.pool.size`는 바꾸지 않는다.

### D9 탈퇴 (H2, 2026-12-08 사용자 결정)

| 관점 | 가. 계정 상태 트리거(#370 D9와 같은 방식) (채택) | 나. 탈퇴 절차 코드가 이 모듈을 부름(D4 문구 그대로) |
|---|---|---|
| 정확성 | 앱을 이전 버전으로 되돌려도, 운영자가 SQL로 바꿔도, 시연 창구에서 탈퇴해도 지운다 | NSU-167 절차를 거친 탈퇴만 지운다 |
| 보안 | 파기가 빠지는 길이 적다. 객체는 정리 작업이 1분 안에 지운다 | 절차 밖 상태 변경이면 이미지가 남는다 |
| 성능 | 차이 없음(행 삭제 1번) | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | authentication/02 D4의 "V11만 트리거"에 예외가 하나 더 생긴다(#370과 같은 예외) | NSU-167 담당이 호출 한 줄을 넣는다 |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | 트리거 1개와 테스트 | 공개 메서드 1개와 테스트, NSU-167 쪽 호출 |

- 가를 고른 이유: 파기 누락 경로가 적고 같은 코드베이스의 #370과 방식이 같다. D4가 절차 코드를 고른 이유(잠금 순서·보존 조건·삭제 순서가 있는 표)가 이 표에는 없다. 이 결정은 authentication/02 D4의 예외이고, #370 D9와 같은 이유이며, 2026-12-08 사용자 결정이다.
- 강석윤 님(NSU-167)께 D4 표에 행을 더해 달라고 요청했다(2026-12-09, PR #387 리뷰 답글. 행 문안 포함). 이 PR은 authentication/02를 고치지 않는다. 강석윤 님이 #370 리뷰에서 D9 트리거에 반대하면 이 결정을 다시 묻는다. 그때는 트리거를 지우고 공개 메서드 하나를 더한다.
- 트리거는 READ COMMITTED에서만 동작한다(아니면 예외). REPEATABLE READ에서는 탈퇴 트랜잭션의 스냅숏 뒤에 커밋된 업로드 행을 보지 못해 남길 수 있다.

### D10 정지와 글 프로필 삭제

| 관점 | 가. 정지는 숨김만, 글 프로필 삭제와 독립 (채택) | 나. 정지 때 지움, 글 프로필 삭제 때 함께 지움 |
|---|---|---|
| 정확성 | `AUTH-162` 5항("`SUSPENDED`는 파기하지 않음")과 맞다 | 정지를 풀면 이미지가 사라져 있다 |
| 보안 | 정지 계정의 이미지는 남에게 주소가 나가지 않는다(D11) | 같다 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 차이 없음 | 정지 해제 때 복구 요청 |
| 사용자 경험 | 글 프로필을 다시 쓰려고 지워도 이미지는 남는다 | 글을 지우면 이미지도 다시 올려야 한다 |
| 구현량 | 적다 | 글 프로필 삭제 코드 수정 |

- 가를 고른 이유: 정지는 되돌릴 수 있는 상태다. 이미지는 이 API의 `DELETE`와 탈퇴로만 지운다. `DELETE`는 계정 상태를 보지 않는다. 정지된 사람도 자기 개인정보 삭제를 요구할 수 있기 때문이다(개인정보 보호법 제36조).

### D11 읽기와 서명

| 관점 | 가. 트랜잭션 밖, 실패면 그 칸만 `null` (채택) | 나. 스냅숏 트랜잭션 안에서 서명, 실패면 응답 실패 |
|---|---|---|
| 정확성 | 이미지 유무와 상관없이 프로필·추천은 늘 나온다 | 이미지 하나 때문에 추천 전체가 실패한다 |
| 보안 | `ACTIVE` ARTIST 조인으로 정지·탈퇴 아티스트에게 주소를 주지 않는다 | 같다 |
| 성능 | 자격 증명 갱신(IMDS·STS 호출)이 DB 연결을 잡지 않는다 | 갱신 동안 연결을 잡는다(#370 D8 지적) |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 연결 풀 점유가 짧다 | 길다 |
| 운영 부담 | 서명 실패 ERROR 로그로 알아챈다 | 실패가 사용자 오류로 보인다 |
| 사용자 경험 | 이미지 자리만 비고 나머지는 보인다 | 화면 전체가 실패한다 |
| 구현량 | 실행 시 트랜잭션 검사 | 적다 |

- 가를 고른 이유: #370 D8과 같은 규칙이다. "트랜잭션 밖에서 부른다"는 호출자가 알아야 하는 정보라 실행 시 검사(`TransactionSynchronizationManager.isActualTransactionActive()`)로 강제한다.
- `mine(Jwt)`는 계정 상태를 보지 않는다. 05·09의 자기 프로필 조회도 상태를 보지 않는다(05 §4).
- 아티스트가 `/artists/{id}/profile`로 자기를 보면 `mine`을 쓴다(`ArtistReadAccess`가 ARTIST에게 자기만 허용).
- 이미지 때문에 본 응답이 실패하지 않는다는 원칙은 한 장치로 지킨다. 저장소가 꺼져 있으면 DB를 읽지 않고 빈 결과를 주고, 켜져 있으면 이미지 키 조회의 `DataAccessException`(연결 획득 실패 포함)을 ERROR 로그 1번 뒤 빈 결과로 바꾼다. 서명 실패도 같은 결과다. 글 프로필 수정이나 추천 생성이 이미 커밋된 뒤라 이미지 조회 실패가 `500`이 되면 안 되기 때문이다(리뷰 지적, 2026-12-08). `IllegalStateException`(트랜잭션 안 호출)은 프로그래밍 오류라 바꾸지 않는다.

### D12 주소 재사용과 캐시

| 관점 | 가. 남은 시간이 절반 이상이면 같은 주소 (채택) | 나. 응답마다 새 주소 |
|---|---|---|
| 정확성 | 주소는 최대 10분 산다. 최소 유효 시간은 약속하지 않는다 | 같다 |
| 보안 | 노출 시간은 최대 10분으로 같다 | 같다 |
| 성능 | 같은 주소라 브라우저 캐시가 맞는다. 추천을 다시 봐도 이미지를 다시 받지 않는다 | 다시 볼 때마다 이미지 100장을 다시 받는다 |
| 메모리 | 서버마다 상한이 있는 메모(항목당 1KB 미만, 만료 항목 정리) | 없다 |
| 확장성 | S3 GET 요청이 줄어든다 | 많다 |
| 운영 부담 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 화면 전환이 빠르다 | 이미지가 깜빡인다 |
| 구현량 | 메모 하나 | 없다 |

- 가를 고른 이유: 보안 차이 없이 전송과 화면 경험이 낫다.
- 메모의 재사용 기한은 주소의 만료와 서명에 쓴 자격 증명의 만료 중 이른 시각으로 계산한다. 서버 역할의 임시 자격 증명이 주소보다 먼저 만료되면 S3가 그 주소를 거절하므로, 주소 만료만 보면 프로필을 다시 받아도 옛 주소가 나온다. 만료 시각을 알 수 없는 임시 자격 증명이면 재사용하지 않는다. 장기 키는 만료가 없어 주소 만료만 본다. SDK가 주는 만료 정보는 구현 첫 단계에서 Context7로 확인한다(리뷰 지적, 2026-12-08).
- 브라우저 캐시 기한은 주소의 만료 시각에 맞춘다. 객체에 고정 `max-age`를 두면 주소 만료 직전에 처음 받은 응답이 그 뒤로 `max-age`만큼 더 쓰여, 지운 뒤 10분을 넘길 수 있다(RFC 9111 §4.2). 그래서 서명할 때 응답 머리글 `Cache-Control: private, must-revalidate`(`max-age` 없음)와 `Expires: 주소 만료 시각`을 함께 서명하고, 객체 메타데이터는 `private, no-cache`로 둔다. 같은 주소를 재사용하므로 다시 볼 때 브라우저 캐시는 그대로 맞는다(리뷰 지적, 2026-12-08).
- 같은 종류 지적이 두 번 나와 장치를 넓혔다(2026-12-08 설계 리뷰 2차). 캐시 규칙은 "주소 만료 뒤에는 재검증 없이 캐시 응답을 쓰지 않는다" 하나로 정한다. 서명 응답 머리글은 `Cache-Control: private, must-revalidate`와 `Expires: 주소 만료 시각`이다. `must-revalidate`가 있으면 만료된 응답을 원 서버 확인 없이 쓰지 않고(RFC 9111 §5.2.2.2), 만료된 주소의 확인은 S3가 거절하므로 지운 이미지가 다시 나오지 않는다. 경계: 이미 열려 있는 화면에 그려진 이미지(같은 문서의 메모리 이미지)는 HTTP 캐시가 아니라 이 규칙 밖이다. 화면을 다시 불러오면 사라진다.
- 화면은 이미지를 못 받으면 기본 이미지를 보여 주고, 그 이미지 주인의 프로필만 한 번 다시 받는다(계약 16 §5). 추천을 다시 요청하지 않는다.
- API 응답의 `Cache-Control: no-store`는 Spring Security 기본 머리글이 넣고 테스트가 지킨다(#370 D11).

### D13 오류 코드·요청 한도·시연 필터

| 관점 | 가. 꺼짐·혼잡 분리, 형식·크기 2개, 전역 413, `PROFILE` 공유 (채택) | 나. 503 하나, 이미지 전용 413 코드, 이미지 전용 한도 |
|---|---|---|
| 정확성 | 화면이 "나중에 다시"(`BUSY`)와 "지금은 안 됨"(`UNAVAILABLE`)을 나눈다 | 둘을 가리지 못한다 |
| 보안 | 한도가 글 프로필과 합쳐 1시간 40건 상한 | 따로 세면 프로필 쓰기 상한이 늘어난다 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 새 코드 4개(`ErrorCode`는 강석윤 님 파일이라 PR 특이사항) | 새 코드와 새 한도 설정 |
| 사용자 경험 | 기존 `ARTIST_PROFILE_BUSY`와 같은 분기 | 같은 문구 |
| 구현량 | 적다 | 많다 |

- 가를 고른 이유: 크기 초과는 이미 표준 `413`이 있고(04 §2.2), 따로 둔 상한은 비교 코드가 빠지면 조용히 무시된다. `503`에는 `Retry-After`를 붙이지 않는다(`MUSIC_UPLOAD_UNAVAILABLE`와 같다).
- 시연 쓰기 필터는 기본 거절이라 예외가 필요 없다. 허용 목록 밖 계정의 `PUT`·`DELETE`는 `403 DEMO_WRITE_NOT_ALLOWED`다.

### D14 multipart 읽기

| 관점 | 가. `global/web/MultipartParts` 하나를 함께 씀 (채택) | 나. 이 모듈이 따로 파싱 |
|---|---|---|
| 정확성 | 실패 분류(클라이언트 `400`·표준 `413`·서버 오류)가 한 곳이다 | 두 경로의 분류가 갈라진다(심판 경고) |
| 보안 | 파트 수·머리말·임시 파일 정리가 같다 | 빠뜨리면 임시 파일이 남는다 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 세 번째 업로드 경로도 같은 클래스 | 경로마다 복사 |
| 운영 부담 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 같은 오류 형식 | 갈라질 수 있다 |
| 구현량 | music 파서 이동, `MultipartFormParts`는 위임, `MusicController`는 그대로 | 새 파서 |

- 가를 고른 이유: 같은 일을 하는 두 방법을 만들지 않는다. 공개 메서드는 `read()`와 `close()`뿐이고, `close()`가 임시 파일을 지운다. `MultipartFailureTest` 등 기존 테스트는 옮기거나 맞춘다.

### D15 개인정보와 보안 (H3, 2026-12-08 사용자 결정)

| 관점 | 가. 개인정보로 다룸, 처리방침에 추가 (채택) | 나. 공개 콘텐츠로 보고 처리방침에 넣지 않음 |
|---|---|---|
| 정확성 | 얼굴 사진은 개인정보 보호법의 "알아볼 수 있는 정보"와 맞다 | 얼굴 사진이면 법 기준과 어긋날 수 있다 |
| 보안 | 원본과 위치정보(EXIF·GPS)를 남기지 않는다(D3) | 같은 처리를 하지만 고지가 없다 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 처리방침 문구 수정(NSU-133·NSU-165) | 없다 |
| 사용자 경험 | 무엇을 모으는지 알 수 있다 | 차이 없음 |
| 구현량 | 문서만 | 없다 |

- 처리방침: 수집 항목: 프로필 사진(선택), 보관: 회원이 지우거나 탈퇴할 때까지, 2026-12-08 사용자 결정. 지휘 세션이 NSU-133·NSU-165에 "원본과 위치 정보는 남기지 않음, 비공개 저장소 + 10분 주소"로 이미 적었고, 이 설계는 그 문구와 같다.
- Malware Scan(`SEC-118`): 저장 객체는 서버가 디코딩해 다시 인코딩한 JPEG라 사용자가 보낸 바이트가 남지 않는다. 그래도 적용 시점 규칙은 곡과 같다(허용 목록 밖 사용자가 올릴 수 있게 되기 전). NSU-194의 범위에 이 경로를 넣어 달라고 요청한다.

### D16 로그

| 관점 | 가. 주소 타입이 `toString`을 가림, 키만 로그 (채택) | 나. 문자열로 두고 로그에 넣지 않게 주의 |
|---|---|---|
| 정확성 | 차이 없음 | 차이 없음 |
| 보안 | 실수로 로그에 찍어도 서명이 남지 않는다 | 한 번 실수하면 10분 동안 쓸 수 있는 주소가 로그에 남는다 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 차이 없음 | 리뷰 때마다 확인 |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | record 하나 | 없다 |

- 가를 고른 이유: #370 D11과 같다. 로그에는 키만 쓰고 사용자 ID는 기존 로그 규칙을 따른다.

## 설계 상세

### 요청 흐름

```text
PUT /api/v1/me/profile-image (multipart, 파트 image)
  1  401 인증
  2  403 DEMO_WRITE_NOT_ALLOWED (시연 서버, 허용 목록 밖)
  3  415 ProblemDetail (본문이 multipart가 아님. MVC 매핑 단계, 한도를 쓰지 않음)
  4  403 ACCESS_DENIED (역할: @PreAuthorize ARTIST·EVENT_PARTNER)
  5  429 TOO_MANY_REQUESTS + Retry-After (PROFILE. 여기부터 1회를 쓴다)
  6  403 ACCESS_DENIED (계정이 ACTIVE가 아님. 잠그지 않는 사전 확인)
  7  503 PROFILE_IMAGE_UNAVAILABLE (저장소 꺼짐)
  8  503 PROFILE_IMAGE_BUSY (디코딩 자리 2개가 3초 안에 비지 않음. 자리는 9~12 동안 잡는다)
  9  파트 읽기: 400 VALIDATION_ERROR (본문 오류, image 없음·두 번·텍스트 파트, 다른 파트)
             413 ProblemDetail (파일 10MiB 초과, 요청 36MiB 초과)
 10  400 UNSUPPORTED_PROFILE_IMAGE_FORMAT (앞 바이트가 JPEG·PNG가 아님, Tika)
 11  400 PROFILE_IMAGE_DIMENSIONS_OUT_OF_RANGE (헤더의 가로·세로: 변 8,192 초과 또는 50MP 초과)
 12  400 UNSUPPORTED_PROFILE_IMAGE_FORMAT (디코딩 실패, CMYK·YCCK)
     → EXIF 방향, 흰 배경 합성, 긴 변 512 이하로 축소, JPEG 0.85 인코딩. 자리를 놓는다
 13  의도 기록: INSERT deletions(새 키, due = now + grace) 자동 커밋
     저장소 PUT(트랜잭션 밖, Content-Type·Cache-Control 메타데이터). 실패 → 503 PROFILE_IMAGE_UNAVAILABLE
 14  트랜잭션(READ COMMITTED):
       SET LOCAL lock_timeout = '3s'
       users FOR SHARE → ACTIVE 아님 → 403 ACCESS_DENIED
       DELETE deletions WHERE object_key = 새 키 AND attempts = 0 AND deleted_at IS NULL
         → 지운 행이 1개가 아님(정리 작업이 먼저 빌림) → 503 PROFILE_IMAGE_UNAVAILABLE
       INSERT profile_images … ON CONFLICT (user_id) DO UPDATE … RETURNING old.object_key
       옛 키가 있으면 INSERT deletions(옛 키, due = now)
       55P03·40P01 → 503 PROFILE_IMAGE_BUSY
     확실한 롤백이면 자기 새 키를 바로 지워 본다(실패해도 의도 행이 남아 정리 작업이 지움)
 15  커밋 결과를 모름 → 500 (화면은 프로필을 다시 받는다)
 16  커밋 뒤: 옛 키를 지워 본다. 성공하면 deleted_at = now, due = now + grace
 17  200 {"profileImageUrl": "…"}  (서명에 실패하면 null: 저장은 됐다)

DELETE /api/v1/me/profile-image
  401 → 403 DEMO_WRITE_NOT_ALLOWED → 403 ACCESS_DENIED(역할) → 429 → 트랜잭션:
       SET LOCAL lock_timeout = '3s'
       DELETE profile_images WHERE user_id = 나 RETURNING object_key
       키가 있으면 INSERT deletions(키, due = now)
       55P03·40P01 → 503 PROFILE_IMAGE_BUSY
  커밋 뒤 키를 지워 본다(저장소가 꺼져 있으면 건너뜀) → 204
  계정 상태는 보지 않는다. multipart 본문이면 00 §12대로 인증보다 먼저 415

정리 작업(1분마다, 저장소가 켜져 있을 때만)
  UPDATE deletions SET attempts = attempts + 1,
         due_at = now() + least(1분 × 2^least(attempts, 6), 1시간)
   WHERE object_key IN (SELECT … WHERE due_at <= now() ORDER BY due_at LIMIT 1000 FOR UPDATE SKIP LOCKED)
   RETURNING object_key, deleted_at
  DeleteObjects(최대 1,000개)
  지워진 키: 빌릴 때 deleted_at이 null → deleted_at = now, due = now + grace
             빌릴 때 deleted_at이 있음 → 행 삭제(두 번째 확인)
  실패한 키: 다음 시도까지 대기. 첫 삭제가 5번 넘게 실패하면 WARN(키만)

읽기(트랜잭션 밖에서만)
  저장소 꺼짐      DB를 읽지 않고 빈 결과
  mine(Jwt)        SELECT object_key FROM profile_images WHERE user_id = sub → 서명
  ofArtists(ids)   SELECT … FROM profile_images p JOIN users u ON u.id = p.user_id
                   WHERE p.user_id = ANY(:ids) AND u.role = 'ARTIST' AND u.status = 'ACTIVE' → 서명
  키 조회의 DataAccessException → ERROR 로그 1번, 빈 결과
  서명: 메모의 주소가 실제 만료(주소 만료와 자격 증명 만료 중 이른 시각)까지 TTL/2 이상 남았으면 그것,
        아니면 presignGetObject(TTL, 응답 머리글 Cache-Control: private, must-revalidate, Expires: 주소 만료 시각)
        실패하면 그 칸만 null, ERROR 로그 1번
```

잠금 순서는 다음과 같고 순환이 없다.

| 경로 | 순서 |
|---|---|
| 올리기 | `users`(`FOR SHARE`) → 대기열의 의도 행 → 이미지 행 → 대기열 새 행 |
| 탈퇴 트리거 | `users`(탈퇴 `UPDATE`) → 이미지 행 → 대기열 새 행 |
| 지우기 | 이미지 행 → 대기열 새 행 |
| 정리 작업 | 대기열 행만(`SKIP LOCKED`) |

### 바뀌는 파일

| 파일 | 변경 | 비고 |
|---|---|---|
| `profileimage/`(새 패키지) | 공개 `ProfileImages`·`ProfileImageUrl`, 패키지 안 `ProfileImageController`·`ProfileImageWriter`(쓰기 트랜잭션)·`ProfileImageCodec`(판별·디코딩·EXIF 방향·다시 그리기)·`ProfileImageStore`(S3 구현과 꺼짐 구현)·`ProfileImageSweeper`·`ProfileImageConfig`·`ProfileImageProperties` | 테스트 베이스는 `EventIntegrationTestBase`를 본뜬다 |
| `global/web/MultipartParts`(새) | music의 지연 파서와 실패 분류(`FormFields.invalid()`·`CLIENT_CAUSES`·`serverFailure()`)를 옮긴다. `music/MultipartFormParts`는 위임한다 | `MusicController`는 그대로. 기존 multipart 테스트는 옮기거나 맞춘다 |
| `db/migration/V29__create_profile_images.sql` | 표 2개, 함수 3개, 트리거 3개, PostgreSQL 18 검사 | #386(V26~V28) 다음 번호 |
| `config/profile-image.properties`(새) | 저장소·서명 기간·자리·유예 시간 | 아래 "설정" |
| 05 응답·컨트롤러(`partner/profile`) | `profileImageUrl` 칸(`ProfileImageUrl` 타입), 조회·수정 응답에서 `mine` | 필드 집합 테스트(`EventPartnerProfileApiIntegrationTest` 37행) |
| 09 응답·컨트롤러(`artist/profile`) | 같은 칸. `view`(54~66행)는 ARTIST면 `mine`, EVENT_PARTNER면 `ofArtists(List.of(id))` | 필드 집합 테스트(`ArtistProfileApiIntegrationTest` 38행). 계약 09는 #372 뒤 |
| 추천 응답(#370 뒤) | `RecommendationResponse.Artist`의 칸을 `ProfileImageUrl`로. 행사 기준(`assemble`·`showNow`)과 즉시 추천(`RecommendationResponse::item`을 함께 씀)에서 스냅숏 뒤 `ofArtists` 한 번 | `CurrentFacts`는 그대로 |
| 공유 파일(머지 직전 한 커밋) | `ErrorCode`(+4), `OpenApiDocsIntegrationTest`(병합 기준 + 2), `lombok-style-files.txt`, `.env.example`, `README.md` | `ErrorCode`는 강석윤 님 파일(PR 특이사항). `SecurityConfig`·`RequestBudget`·`user-request-limit.properties`는 바꾸지 않는다 |
| 문서·runbook | 이 ADR, 계약 16·05(이 브랜치), 09·02·00 §8·§12, recommendation_generation/00 546·931행(머지 직전), runbook `demo_deployment`(nginx·IAM·환경 변수·PG 18·롤백 순서)·`demo_reset`(3단계 prefix 비우기, 회원 한 명 삭제, 창구 탈퇴) | 함(`demo_reset`은 #342 머지 뒤) |

### 타입 스케치

```java
package com.nsu.capstone.profileimage;

/** 다른 모듈이 프로필 이미지 주소를 얻는 유일한 길. 트랜잭션 밖에서만 부른다(ADR profile_image/00 D11). */
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ProfileImages {

    private final ProfileImageTable table;
    private final ProfileImageSigner signer;
    private final boolean storageEnabled; // 꺼져 있으면 DB를 읽지 않는다

    /** 호출자 자신의 이미지. 계정 상태는 보지 않는다. 이미지 조회·서명 실패는 빈 결과다(D11). */
    public Optional<ProfileImageUrl> mine(Jwt caller) {
        requireNoTransaction();
        if (!storageEnabled) {
            return Optional.empty();
        }
        return readSafely(() -> table.keyOf(UUID.fromString(caller.getSubject())), Optional.<String>empty())
                .flatMap(signer::sign);
    }

    /** ACTIVE ARTIST의 이미지만 돌려준다. 이미지가 없거나 조회·서명에 실패한 아티스트는 맵에 없다. 조회는 1번이다. */
    public Map<UUID, ProfileImageUrl> ofArtists(Collection<UUID> artistIds) {
        requireNoTransaction();
        // 저장소 꺼짐 → Map.of(). readSafely(() -> table.activeArtistKeys(artistIds), Map.of()) → 키마다 signer.sign
    }

    /** 이미지 키 조회의 DataAccessException을 ERROR 로그 1번 뒤 빈 결과로 바꾼다. 본 응답을 실패시키지 않는다. */
    private <T> T readSafely(Supplier<T> read, T empty) { … }

    private static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("프로필 이미지 주소는 트랜잭션 밖에서만 만든다");
        }
    }
}

/** 서명 주소. JSON에는 문자열 하나로 나가고 toString은 주소를 가린다. 응답 record의 칸 타입으로 쓴다. */
public record ProfileImageUrl(@JsonValue String value) {
    @Override
    public String toString() {
        return "ProfileImageUrl[가림]";
    }
}

// 패키지 안
@RestController
@RequestMapping("/api/v1/me/profile-image")
@RequiredArgsConstructor
class ProfileImageController {

    @MultipartEndpoint
    @PutMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('ARTIST', 'EVENT_PARTNER')")
    @UserRequestLimit(RequestBudget.PROFILE)
    ProfileImageResponse replace(@AuthenticationPrincipal Jwt caller, HttpServletRequest request) { … }

    @DeleteMapping
    @PreAuthorize("hasAnyRole('ARTIST', 'EVENT_PARTNER')")
    @UserRequestLimit(RequestBudget.PROFILE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@AuthenticationPrincipal Jwt caller) { … }
}

record ProfileImageResponse(ProfileImageUrl profileImageUrl) {}

interface ProfileImageStore {           // S3 구현과 꺼짐 구현. 빈으로 내놓는 것은 이 인터페이스뿐이다
    void put(String key, byte[] jpeg);  // Content-Type, Cache-Control 메타데이터를 함께 쓴다
    Set<String> deleteAll(Collection<String> keys); // 지워진(또는 원래 없던) 키
    Optional<SignedUrl> presign(String key, Duration ttl);
}

record NormalizedImage(byte[] jpeg, int width, int height) {}
```

### 표 (V29)

```sql
SET LOCAL lock_timeout = '3s';

DO $$
BEGIN
    IF current_setting('server_version_num')::int < 180000 THEN
        RAISE EXCEPTION '프로필 이미지 표는 PostgreSQL 18 이상이 필요하다(RETURNING old)';
    END IF;
END $$;

CREATE TABLE profile_images (
    user_id    UUID        PRIMARY KEY REFERENCES users (id),
    object_key TEXT        NOT NULL,
    width      SMALLINT    NOT NULL,
    height     SMALLINT    NOT NULL,
    byte_size  INTEGER     NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_profile_images_object_key UNIQUE (object_key),
    CONSTRAINT ck_profile_images_object_key
        CHECK (object_key ~ '^private/profile-images/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'),
    CONSTRAINT ck_profile_images_width CHECK (width BETWEEN 1 AND 512),
    CONSTRAINT ck_profile_images_height CHECK (height BETWEEN 1 AND 512),
    CONSTRAINT ck_profile_images_byte_size CHECK (byte_size BETWEEN 1 AND 1048576)
);

-- 지울 저장소 키. 사용자와 잇지 않는다(탈퇴 뒤에도 남아 객체를 지운다)
CREATE TABLE profile_image_deletions (
    object_key TEXT        PRIMARY KEY,
    due_at     TIMESTAMPTZ NOT NULL,
    attempts   INTEGER     NOT NULL DEFAULT 0,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT ck_profile_image_deletions_object_key
        CHECK (object_key ~ '^private/profile-images/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'),
    CONSTRAINT ck_profile_image_deletions_attempts CHECK (attempts >= 0)
);

CREATE INDEX ix_profile_image_deletions_due_at ON profile_image_deletions (due_at);

-- 세 함수는 search_path를 고정하고, 표를 트리거가 걸린 표의 스키마(TG_TABLE_SCHEMA)로 한정한다.
-- 탈퇴를 실행한 세션의 search_path나 같은 이름의 임시 표에 기대지 않기 위해서다(V11과 같은 장치).

-- 저장(upsert 포함)은 ACTIVE 회원만. 탈퇴 UPDATE와 순서를 정하려고 users를 FOR SHARE로 읽는다
CREATE FUNCTION profile_images_require_active_owner() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
    owner_id UUID;
BEGIN
    EXECUTE format('SELECT id FROM %I.users WHERE id = $1 AND status = ''ACTIVE'' FOR SHARE', TG_TABLE_SCHEMA)
        INTO owner_id USING NEW.user_id;
    IF owner_id IS NULL THEN
        RAISE EXCEPTION '활성 회원만 프로필 이미지를 저장한다' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_profile_images_require_active_owner
    BEFORE INSERT ON profile_images
    FOR EACH ROW EXECUTE FUNCTION profile_images_require_active_owner();

-- 행의 주인은 바뀌지 않는다
CREATE FUNCTION profile_images_keep_owner() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF NEW.user_id <> OLD.user_id THEN
        RAISE EXCEPTION '프로필 이미지의 주인은 바꿀 수 없다' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_profile_images_keep_owner
    BEFORE UPDATE OF user_id ON profile_images
    FOR EACH ROW EXECUTE FUNCTION profile_images_keep_owner();

-- 탈퇴(D9): 같은 트랜잭션에서 행을 지우고 키를 대기열에 넣는다
CREATE FUNCTION profile_images_erase_on_withdrawal() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
    erased TEXT;
BEGIN
    IF current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION '탈퇴는 READ COMMITTED에서만 처리한다(프로필 이미지 파기)';
    END IF;
    EXECUTE format('DELETE FROM %I.profile_images WHERE user_id = $1 RETURNING object_key', TG_TABLE_SCHEMA)
        INTO erased USING NEW.id;
    IF erased IS NOT NULL THEN
        EXECUTE format('INSERT INTO %I.profile_image_deletions (object_key, due_at) VALUES ($1, now()) ON CONFLICT (object_key) DO NOTHING', TG_TABLE_SCHEMA)
            USING erased;
    END IF;
    RETURN NULL;
END $$;

CREATE TRIGGER trg_users_erase_profile_image_on_withdrawal
    AFTER UPDATE OF status ON users
    FOR EACH ROW
    WHEN (NEW.status = 'WITHDRAWN' AND OLD.status IS DISTINCT FROM 'WITHDRAWN')
    EXECUTE FUNCTION profile_images_erase_on_withdrawal();
```

- upsert는 `INSERT … ON CONFLICT (user_id) DO UPDATE SET object_key = EXCLUDED.object_key, … RETURNING old.object_key` 한 문장이다. 첫 저장이면 `old.object_key`가 `null`이다. `BEFORE INSERT` 트리거는 충돌로 `UPDATE`가 되는 경우에도 먼저 돈다.
- 역할은 `users`의 `CHECK`가 이미 ARTIST·EVENT_PARTNER로 막아 트리거가 보지 않는다.
- 롤백(runbook): 앱만 되돌리면 표·트리거·객체가 남고 이미지가 보이지 않는다. 그동안 탈퇴한 회원의 키는 트리거가 대기열에 쌓고, 다시 배포하면 정리 작업이 지운다. 기능을 걷어 낼 때는 ① 앱을 되돌려 쓰기를 멈추고 ② 이 환경 DB의 두 표(`profile_images.object_key`와 `profile_image_deletions.object_key`)에 적힌 키만 지운 뒤 남은 키가 없는지 확인하고 ③ 앞으로 가는 마이그레이션으로 트리거 3개·함수 3개·표 2개를 지운다. `private/profile-images/` prefix 전체를 지우지 않는다. 같은 버킷·prefix를 다른 환경의 DB가 쓰면 그 환경의 이미지까지 지우고, 버전 관리가 없어 되살릴 수 없기 때문이다(리뷰 지적, 2026-12-08). prefix 전체 삭제는 그 prefix를 이 환경만 쓴다고 확인한 때만 한다. 정리 작업과 철거가 지우는 대상은 그 환경 DB가 적은 키뿐이다. 시연 초기화는 버킷이 시연 환경 전용이라([ADR demo_environment/02](../demo_environment/02_aws_demo_infrastructure.md), #342) 이 조건을 만족하므로 prefix를 비운다([demo_reset](../../runbook/demo_reset.md) 3단계).

### 설정

```properties
# 프로필 이미지(ADR profile_image/00). ProfileImageConfig가 읽는다. 저장소는 기본으로 꺼 둔다.
profile-image.storage.enabled=${PROFILE_IMAGE_STORAGE_ENABLED:false}
profile-image.storage.bucket=${PROFILE_IMAGE_STORAGE_BUCKET:}
profile-image.storage.region=${PROFILE_IMAGE_STORAGE_REGION:ap-northeast-2}
# 비우면 AWS 기본 endpoint다. LocalStack 테스트만 채운다.
profile-image.storage.endpoint=
profile-image.storage.api-call-attempt-timeout=PT5S
profile-image.storage.api-call-timeout=PT15S
# 서명 기간. 1분~10분(기동 때 검사)
profile-image.url-ttl=PT10M
# 서버마다 두는 디코딩 자리와 기다림 상한(구현 첫 단계의 메모리 실측으로 확정).
# 무대 도면과 함께 쓰므로 config/image-decode.properties에 있다(NSU-258, ADR event_stage_plan/00 D5).
image-decode.slots=2
image-decode.slot-wait=PT3S
# 기동 검사: image-decode.slots ≥ 1, image-decode.slot-wait ≥ 0. 위 상한은 두지 않는다(실측은 2개 기준, Rationale D4)
# 옛 키 profile-image.decode-slots·decode-slot-wait(환경 변수 PROFILE_IMAGE_DECODE_SLOTS 등)가 남아 있으면 서버가 뜨지 않는다
# 의도 행을 정리 작업이 건드리기까지의 시간. 기동 검사: ≥ 4 × (api-call-timeout + Hikari connection-timeout + 6초)
profile-image.intent-grace=PT15M
profile-image.sweep-interval=PT1M
```

- 출력 크기(512px), 입력 상한(8,192px, 50MP), 품질(0.85), 메모 크기 상한은 설정값이 아니라 상수다. 출력 크기는 DB `CHECK`와 같아야 하고, 입력 상한은 메모리 실측과 계약이 함께 바뀐다.
- 기동 검사: 서명 기간 범위, 유예 시간 식, 저장소가 켜져 있으면 버킷 이름이 있고 버전 관리를 켠 적이 없음(`GetBucketVersioning` 상태가 비어 있음). 하나라도 어긋나면 서버가 시작하지 않는다.

### 테스트 기준

DB·동시성·저장소가 관여하는 경우는 실제 PostgreSQL 18(Testcontainers)과 LocalStack으로 확인한다. 이미지 처리는 단위 테스트로 확인한다.

**P. 올리기(`PUT`)**

| # | 경우 |
|---|---|
| P1 | 토큰이 없으면 `401`. 시연 서버의 허용 목록 밖 계정은 `403 DEMO_WRITE_NOT_ALLOWED`(#372 뒤). JSON 본문은 `415`(`ProblemDetail`)이고 한도를 쓰지 않는다 |
| P2 | ARTIST·EVENT_PARTNER의 첫 `PUT`은 `200`이고 `profileImageUrl`이 있다. 행 1개, 객체 1개이며 객체 메타데이터가 `image/jpeg`·`private, no-cache`다. 이어서 한 05·09 조회의 칸에도 주소가 있다 |
| P3 | 두 번째 `PUT`은 행의 키를 바꾸고, 응답 뒤 옛 객체가 없거나 대기열에서 `deleted_at`이 채워져 있다 |
| P4 | 이미지 `PUT`·`DELETE`와 글 프로필 수정을 섞은 11번째 요청은 `429`와 `Retry-After`다 |
| P5 | `SUSPENDED` 계정은 `403 ACCESS_DENIED`이고 저장소에 객체가 없다 |
| P6 | 저장소가 꺼져 있으면 `503 PROFILE_IMAGE_UNAVAILABLE`이고 의도 행이 없다 |
| P7 | 디코딩 자리 2개를 잡아 둔 채 세 번째 요청은 기다림 상한 뒤 `503 PROFILE_IMAGE_BUSY`다 |
| P8 | `image` 없음, `image`를 텍스트 파트로, `image` 두 번, 다른 파트가 있음, 깨진 본문은 `400 VALIDATION_ERROR`(`{code, message}`). 10MiB + 1바이트 파일은 `413`(`ProblemDetail`) |
| P9 | 저장소 PUT이 실패하면 `503 PROFILE_IMAGE_UNAVAILABLE`, 이미지 행은 그대로, 의도 행이 남는다 |
| P10 | 다른 연결이 그 이미지 행을 잡고 있으면 `503 PROFILE_IMAGE_BUSY`이고 걸린 시간이 2.9초 이상 5초 이하다 |
| P11 | 의도 행을 정리 작업이 먼저 빌린 상태(`attempts = 1`)로 만들면 `503 PROFILE_IMAGE_UNAVAILABLE`, 이미지 행은 그대로, 새 객체는 지워진다 |
| P12 | 같은 사용자의 `PUT` 두 개를 배리어로 같은 순간에 20번 출발시킨다. 매번 둘 다 `200`, 행 1개이고, 정리 작업을 돌린 뒤 prefix의 객체 수가 행 수와 같다 |

**E. 지우기(`DELETE`)**

| # | 경우 |
|---|---|
| E1 | 이미지가 있으면 `204`, 행이 없고 객체가 지워졌다. 이미지가 없어도 `204`다 |
| E2 | `SUSPENDED` 계정도 `204`다(상태를 보지 않음) |
| E3 | 저장소가 꺼져 있어도 `204`, 행이 없고 키가 대기열에 남는다 |
| E4 | multipart 본문의 `DELETE`는 토큰이 없어도 `415`다(00 §12) |
| E5 | 다른 연결이 이미지 행을 잡고 있으면 `503 PROFILE_IMAGE_BUSY`다 |
| E6 | 글 프로필 `DELETE`(05·09)는 이미지 행을 지우지 않는다 |
| E7 | (두 연결) 첫 `PUT`의 INSERT가 커밋되기 전에 시작한 `DELETE`는 0행을 지우고 `204`이며, `PUT` 커밋 뒤 이미지가 남는다(계약 16 §5의 한계를 고정). `PUT`의 `200` 뒤에 보낸 `DELETE`는 그 이미지를 지운다 |

**I. 이미지 처리(단위)**

| # | 경우 |
|---|---|
| I1 | JPEG·PNG는 통과한다. GIF·WebP·HEIC·PDF·텍스트는 `UNSUPPORTED_PROFILE_IMAGE_FORMAT`. 파일 이름·`Content-Type`은 판정에 쓰지 않는다 |
| I2 | 8,192×1은 통과, 8,193×1은 `PROFILE_IMAGE_DIMENSIONS_OUT_OF_RANGE`. 7,071×7,071(약 49.99MP)은 통과, 7,072×7,071은 거절. 거절은 헤더만 읽고 디코딩하지 않는다 |
| I3 | EXIF 방향 1~8 fixture 8개가 모두 바로 선 결과가 된다 |
| I4 | 투명 PNG는 흰 배경이 된다. CMYK·YCCK JPEG와 잘린 JPEG는 `UNSUPPORTED_PROFILE_IMAGE_FORMAT`. scan이 51개인 진행형 JPEG는 디코더를 부르지 않고 `UNSUPPORTED_PROFILE_IMAGE_FORMAT`이고, 50개는 통과한다 |
| I5 | 출력은 JPEG이고 긴 변이 512 이하다. 100×50 입력은 100×50 그대로다. 출력에 EXIF·GPS·ICC·코멘트 세그먼트가 없다 |
| I6 | (측정) 50MP 입력 2개를 자리 2개로 동시에 처리할 때 subsampling으로 힙이 상한 안에 든다(2026-12-08 실측 반영). scan 상한(50개)·최대 크기 진행형 JPEG 1개의 처리 시간은 Rationale D4의 실측을 따른다 |

**Q. 삭제 대기열과 정리 작업**

| # | 경우 |
|---|---|
| Q1 | 정리 작업 두 개가 겹쳐 돌아도 같은 키를 두 번 빌리지 않는다(`SKIP LOCKED`) |
| Q2 | 첫 확인 삭제 뒤 `deleted_at`이 채워지고 다음 시각이 유예 시간 뒤다. 두 번째 확인 뒤 행이 없다 |
| Q3 | 정리 작업이 의도 행의 키를 지운 뒤 같은 키로 객체를 올려도(늦게 깨어난 요청) 두 번째 삭제가 지운다 |
| Q4 | 실패하면 다음 시각이 1·2·4…분이고 1시간을 넘지 않는다. 첫 삭제가 5번 넘게 실패하면 WARN에 키만 남는다 |
| Q5 | 한 번에 1,000개까지만 빌린다 |

**W. 탈퇴와 트리거**

| # | 경우 |
|---|---|
| W1 | `users.status`를 `WITHDRAWN`으로 바꾸면 같은 트랜잭션에서 이미지 행이 지워지고 키가 대기열에 들어간다 |
| W2 | REPEATABLE READ 트랜잭션에서 탈퇴하면 예외로 롤백된다 |
| W3 | `SUSPENDED`로 바꾸면 행이 그대로다 |
| W4 | 업로드 트랜잭션이 `users`를 `FOR SHARE`로 잡은 동안 탈퇴 `UPDATE`는 기다리고, 업로드 커밋 뒤 탈퇴 트리거가 새 행을 지운다. 탈퇴가 먼저 커밋되면 업로드는 `403`이다 |
| W5 | `ACTIVE`가 아닌 회원의 `INSERT`와 주인을 바꾸는 `UPDATE`는 DB가 거절한다(SQLSTATE `23514`) |
| W6 | 같은 이름의 임시 표(`users`·`profile_images`·`profile_image_deletions`)를 만든 연결에서 탈퇴하면 실제 이미지 행이 지워지고 실제 대기열에 키가 들어가며, 임시 표는 그대로다. 임시 `users`에 `ACTIVE` 행을 둔 연결에서도 실제로 `SUSPENDED`인 회원의 `INSERT`는 거절된다 |
| W7 | 이 마이그레이션이 만든 함수 3개 모두 `pg_proc.proconfig`에 `search_path=pg_catalog, pg_temp`가 있다(새 함수가 장치를 빠뜨리면 실패) |

**R. 읽기와 주소**

| # | 경우 |
|---|---|
| R1 | 트랜잭션 안에서 `mine`·`ofArtists`를 부르면 `IllegalStateException`이다 |
| R2 | `ofArtists`는 `ACTIVE` ARTIST만 돌려준다. `SUSPENDED`·`WITHDRAWN` ARTIST와 EVENT_PARTNER의 ID는 맵에 없다. 100명이어도 문장은 1개다(`StatementCounting`) |
| R3 | 서명기에 예외를 넣으면 프로필 조회는 `200`, `profileImageUrl`은 `null`, ERROR 로그가 1번이다. 이미지 표 조회에 예외(연결 획득 실패)를 넣어도 각 응답의 원래 상태 코드(05·09 조회·수정, 즉시 추천은 `200`, 행사 추천 생성은 `201`, 02 §0.1)와 본문이 그대로이고 그 칸만 `null`이다. 추천 다시 보기(`GET …/latest`)는 아직 없어 NSU-86의 테스트 기준이 같은 경우를 맡는다. 저장소가 꺼져 있으면 이미지 표를 읽지 않는다(문장 수로 확인) |
| R4 | 같은 키를 두 번 읽으면 같은 주소다. 시각을 서명 기간의 절반 넘게 옮기면 새 주소다. 서명에 쓴 자격 증명의 만료가 주소 만료보다 이르면, 남은 시간이 서명 기간의 절반 아래로 내려간 뒤의 조회는 새 자격 증명으로 만든 새 주소다. 만료를 알 수 없는 임시 자격 증명이면 늘 새 주소다 |
| R5 | `PUT` 응답과 05·09 조회 응답의 `Cache-Control`이 `no-store`다 |
| R6 | 05·09 응답의 필드 집합 테스트에 `profileImageUrl`이 있다. 글 프로필이 없고 이미지만 있으면 05 조회는 `name = null`, `updatedAt = null`, `profileImageUrl`은 주소다 |
| R7 | EVENT_PARTNER가 `/artists/{id}/profile`로 `ACTIVE` ARTIST를 보면 주소가 있다. ARTIST가 자기를 보면 주소가 있다 |
| R8 | `ProfileImageUrl.toString()`에 주소가 없다. OpenAPI 스키마에서 `profileImageUrl`은 `null`이 될 수 있는 문자열이다 |
| R9 | (#370 뒤) 추천 결과의 `artist.profileImageUrl`이 채워지고 추천 응답의 문장 수는 1개 늘어난다 |
| R10 | (LocalStack) 서명 주소로 받은 이미지 응답에 `Cache-Control: private, must-revalidate`와 주소 만료 시각과 같은 `Expires`가 있고 `max-age`가 없다. 주소 만료 뒤 같은 주소로 다시 요청하면 S3가 거절한다(캐시가 재검증하면 실패한다) |

**M·O. 마이그레이션과 운영**

| # | 경우 |
|---|---|
| M1 | `CHECK`가 키 형식 위반, 가로·세로 0과 513, 크기 0과 1,048,577을 거절한다 |
| M2 | 다른 연결이 `users`를 잡고 있으면 마이그레이션이 `lock timeout`으로 실패한다(2.9초 이상 5초 이하) |
| O1 | 서명 기간 0분·11분, 유예 시간이 하한보다 짧으면(기본 설정에서 87초) 서버가 시작하지 않는다. 하한과 같으면(88초) 시작한다. 저장소가 켜졌는데 버킷 이름이 없거나 버전 관리 상태가 `Enabled`·`Suspended`면 시작하지 않는다 |
| O2 | 로그(`OutputCapture`)에 서명 주소의 서명 값이 남지 않는다 |
| O3 | `MultipartEndpointCoverageIntegrationTest`가 새 `PUT` 매핑의 등록을 확인한다. `HttpServletRequest#getParts` 호출이 `global/web` 밖에 없다(소스 검사) |

### API 계약 검토 (api-and-interface-design, 2026-12-08)

| 관점 | 확인 | 반영 |
|---|---|---|
| 입력·출력 타입 | `PUT`은 파트 `image` 하나와 `{profileImageUrl}`, `DELETE`는 본문 없는 `204`, 기존 응답에는 칸 하나 | 16 §2·§3 |
| 오류 형식 하나 | ADR-007 `{code, message}`. 표준 `413`·`415`만 `ProblemDetail`(04와 같음) | 16 §4 |
| 경계에서 검증 | 파트·형식·크기는 요청 진입에서, DB 트리거·`CHECK`는 마지막 방어 | D4·D6 |
| 페이지네이션 | 목록 API가 없다. `ofArtists`는 모듈 안 포트이고 추천은 최대 100명 | 해당 없음 |
| 추가는 하위 호환 | `profileImageUrl`은 늘 키가 있고 `null`일 수 있다. 02는 같은 칸이 이미 있다. **지적 1**: 주소의 모양(쿼리 매개변수, 만료)에 기대는 화면이 생기면 바꿀 수 없다(Hyrum) | 16 §3에 "주소는 불투명한 문자열, 주소에서 만료를 읽지 않음"을 적었다 |
| 이름 | `/me/profile-image`는 `/me/artist-profile`과 같은 단수 하위 자원이다. SSOT 용어 Profile Image, 응답 칸 `profileImageUrl`, `code`는 UPPER_SNAKE | 16 §1 |
| 다시 보내기 | `PUT`은 전체 교체라 다시 보내도 이미지는 한 장이다(주소는 바뀐다). `DELETE`는 멱등이다. **지적 2**: 결과를 모를 때 화면이 할 일이 없었다 | 16 §1에 "멱등 키 없음, `500`·연결 끊김이면 프로필을 다시 받아 확인"을 적었다 |
| 진행 중 중복 | **지적 3**: 같은 사용자의 동시 `PUT` 결과가 계약에 없었다 | 16 §5에 "둘 다 `200`, 나중에 커밋된 것이 남고 먼저 받은 주소는 곧 실패할 수 있음"을 적었다. `409`를 쓰지 않는 이유는 05 §5의 "나중 저장이 이김"과 같다 |
| 조건에 따라 다른 모양 | `PUT` 응답 모양은 늘 같다. **지적 4**: `200`인데 `null`인 경우의 뜻이 없었다 | 16 §3에 "저장은 됐고 주소를 만들지 못함, 프로필을 다시 받음"을 적었다 |

지적 4건을 모두 반영했다.

### DB 검토 (supabase-postgres-best-practices, 2026-12-08)

| 규칙 | 확인 | 반영 |
|---|---|---|
| 자료형(`schema-data-types`) | UUID, `TIMESTAMPTZ`, `SMALLINT`·`INTEGER`. 키는 길이 제한이 필요 없어 `TEXT` + 정규식 `CHECK` | 후보의 `VARCHAR(64)`를 `TEXT`로 바꿨다 |
| FK 인덱스(`schema-foreign-key-indexes`) | `profile_images.user_id`는 PK라 인덱스가 있다. 대기열은 FK가 없다(탈퇴 뒤에도 남아야 함) | 그대로 |
| 제약(`schema-constraints`) | 이름 붙은 `CHECK`·`UNIQUE`. Flyway 버전 마이그레이션이라 `IF NOT EXISTS`가 필요 없다 | 그대로 |
| 짧은 트랜잭션(`lock-short-transactions`) | 트랜잭션 안에 네트워크 호출이 없다. `lock_timeout` 3초 | D7 |
| 교착 예방(`lock-deadlock-prevention`) | 잠금 순서 표에 순환이 없다 | 설계 상세 |
| 대기열(`lock-skip-locked`) | 빌리기를 `UPDATE … WHERE … IN (SELECT … FOR UPDATE SKIP LOCKED) RETURNING` 한 문장으로 | D8 |
| upsert(`data-upsert`) | `ON CONFLICT DO UPDATE … RETURNING old` 한 문장. "조회 뒤 INSERT"로 나누지 않는다 | D7 |
| 묶음(`data-batch-inserts`) | 빌리기와 `DeleteObjects` 모두 1,000개 단위 | D8 |
| 인덱스(`query-missing-indexes`·`query-partial-indexes`) | 빌리기의 `due_at <= now() ORDER BY due_at`에 `due_at` 인덱스. 모든 행이 결국 대상이라 부분 인덱스는 이득이 없다 | 그대로 |

- Postgres MCP(`postgres_readonly`)는 `CONNECT_TIMEOUT`(Docker 꺼짐)이라 실제 스키마는 보지 못했다. 마이그레이션 파일(V2·V7·V11)과 compose 이미지로 확인했다. 구현 세션이 Testcontainers로 확인한다.

## 원칙을 지키는 테스트

| 원칙 | 장치 | 테스트 |
|---|---|---|
| 읽기·서명은 트랜잭션 밖 | 실행 시 검사 | R1 |
| 저장소에 올린 모든 키는 먼저 DB에 적힌다 | 의도 기록과 대기열 | P11, P12, Q3 |
| 남에게는 `ACTIVE` ARTIST의 이미지만 | `ofArtists` 조인 | R2 |
| 탈퇴하면 같은 트랜잭션에서 파기 | 트리거 | W1, W2, W4 |
| 주소는 로그에 남지 않는다 | `toString` 가림 | O2, R8 |
| DB 함수는 세션의 search_path·임시 표에 기대지 않는다 | 함수마다 `SET search_path` 고정과 `TG_TABLE_SCHEMA` 한정 | W6, W7 |
| 이미지 장애가 본 응답을 실패시키지 않는다 | `readSafely`와 서명 실패 `null`, 저장소 꺼짐이면 DB를 읽지 않음 | R3 |
| 다른 환경의 이미지를 지우지 않는다 | 지우는 대상은 그 환경 DB가 적은 키뿐(정리 작업·철거). 시연 초기화는 시연 전용 버킷이라 prefix를 비운다(#342). 같은 종류 지적이 두 번 나와(설계 리뷰 1·2차) ADR 안의 삭제 지시를 이 한 규칙으로 맞추고 prefix 전체 삭제는 "그 환경 전용 확인" 조건에서만 둔다 | Q1~Q5. 철거·초기화는 runbook 절차(테스트 밖) |
| API 응답은 캐시하지 않는다 | Spring Security 기본 머리글 | R5 |
| multipart 파서는 하나 | `MultipartParts` | O3 |
| 원본·메타데이터를 남기지 않고 512px 이하만 | 다시 그리기, DB `CHECK` | I5, M1 |

## 외부 API 검토

public-api-scout를 생략했다. 이미지 저장은 기존 S3 버킷, 형식 판별은 이미 쓰는 tika-core, 디코딩·인코딩은 JDK ImageIO라 외부 공개 API가 필요 없다. 얼굴 인식·이미지 검열 API는 사진을 외부로 보내야 해 쓰지 않는다.

## Consequences

- 좋아지는 것
  - SSOT의 Object Storage(`STORAGE-101`)와 Signed URL(`SEC-118`)을 만족한다. DB가 모르는 객체가 생기지 않고, 탈퇴 파기가 빠지는 길이 적다.
  - 추천 100명도 DB 조회 1번이고, 이미지 전송은 S3가 한다. 같은 주소를 재사용해 다시 볼 때 이미지를 다시 받지 않는다.
  - multipart 읽기가 한 곳이라 세 번째 업로드 경로도 같은 규칙을 쓴다.
- 받아들인 한계
  - 원본이 없어 512px보다 큰 크기는 다시 올려야 한다(H4). ICC 프로필을 버려 색이 조금 달라질 수 있다.
  - 서명 주소를 복사하면 최대 10분 볼 수 있고, 지운 뒤에도 이미 받은 이미지는 브라우저가 최대 10분 보여 줄 수 있다.
  - authentication/02 D4에 예외가 하나 더 생긴다(H2). 운영 DB가 PostgreSQL 18이어야 한다.
  - 첫 `PUT`과 겹친 `DELETE`는 `204`여도 이미지를 남길 수 있다(09 §5와 같은 READ COMMITTED 한계). 화면이 진행 중인 올리기를 기다린 뒤 지운다.
- 진행형 JPEG 2개 동시 디코딩 실험의 최대 RSS는 746MiB다(실험 프로세스, JVM 약 40MiB 포함, Rationale D4). 배포 앱 전체 RSS와 처리 시간은 재지 않았고, 저장소를 켜기 전에 배포 환경에서 잰다.
  - 유예 시간의 약 2배보다 오래 멈춘 요청이 PUT 직후 죽으면 객체가 남는다. 저장소를 끄면 정리 작업도 멈춘다.

## 넘기는 것

| 대상 | 넘기는 내용 |
|---|---|
| NSU-173 | 비로그인 공개, EVENT_PARTNER 이미지를 다른 사용자에게 보이기 |
| NSU-167(강석윤 님) | authentication/02 D4 표에 "프로필 이미지: 계정 상태 트리거(profile_image/00 D9)" 행 추가. PR #387 리뷰 답글로 요청함(2026-12-09). 이 PR은 authentication/02를 고치지 않는다 |
| NSU-194 | Malware Scan 범위에 `PUT /api/v1/me/profile-image` 추가 |
| NSU-133·NSU-165 | 처리방침 문구(D15). 지휘 세션이 댓글로 이미 전달했다 |
| 이성범 님(프론트) | 마이페이지 이미지 올리기·지우기, 추천 카드·프로필 화면 표시, HEIC → JPEG 변환과 화면 쪽 축소, 오류 코드, 불러오기 실패 때 프로필 다시 받기. "서버는 긴 변 512px JPEG만 저장한다, 프로필 화면 표시 크기는 256px 이하 기준" |
| 용어집(CONTEXT) | "프로필 이미지(Profile Image): ARTIST·EVENT_PARTNER가 프로필에 두는 사진 한 장, 회원마다 하나, 서버가 다시 그린 JPEG로만 저장" 항목 추가 요청 |
| NSU-86 | 다시 보기 응답에 같은 `ofArtists`를 쓴다 |
| NSU-151·#342 | 운영 DB PostgreSQL 18 확인, nginx location, IAM, 환경 변수(배포 때 필요한 것) |

## 머지 직전 할 일

2026-12-09에 main(b386b84f)을 병합하며 1~5·7·9·11~13과 10의 추천 응답 코드를 했다(병합 1d00e8ff, 정리 커밋 b37c9a88~1cbb1d84). 남은 것은 다른 열린 PR이 고치는 파일이다.

| # | 할 일 | 상태 |
|---|---|---|
| 1 | 마이그레이션 번호를 `main`의 가장 큰 번호 다음으로 바꾼다 | 함. V29(main 최대 V25, #386이 V26~V28) |
| 2 | 계약 번호를 16으로 바꾼다(#386이 `15_event_search.md`를 쓴다). ADR·05·코드 주석·PR 본문의 참조도 | 함 |
| 3 | `ErrorCode`에 4개를 한 커밋으로 더한다(강석윤 님 파일, PR 특이사항) | 함. 병합 충돌은 양쪽 코드를 모두 남겼다 |
| 4 | `OpenApiDocsIntegrationTest`의 개수를 병합 기준 + 2로, `profileImageUrl` 스키마를 `nullable` 문자열로 확인한다 | 함. 추천 응답의 `artist.profileImageUrl`도 nullable로 고쳤다 |
| 5 | `lombok-style-files.txt`에 새 `src/main` 파일을 더한다 | 함 |
| 6 | 00 §12에 세 번째 업로드 경로(이 경로)와 nginx 권장값(이 경로 11MiB)을, §8에 새 `code` 언급을 더한다 | 함(#362 머지 뒤 main e4ecdbb3 병합에서) |
| 7 | 09: §0·§1·§3·§4·§8에 `profileImageUrl`과 이미지 삭제 규칙 | 함 |
| 8 | 02: §0의 "`artist.profileImageUrl`의 URL 형식"을 16을 가리키게, §2.1 칸 설명, §8.3 즉시 추천 | 이 PR에서 하지 않는다. #369가 이 PR 뒤에 머지되므로 그 PR이 맞춘다(2026-12-09 지휘 결정). 코드는 이미 02 §2.1(문자열 또는 `null`)대로다 |
| 9 | recommendation_generation/00 546·931행을 16을 가리키게 | 함 |
| 10 | 추천 응답 코드와 `demo_reset` | 함. 추천 응답(행사 추천·즉시 추천)은 1d00e8ff 병합 때, `demo_reset`(3단계 prefix 비우기, 회원 한 명 삭제, 창구 탈퇴)은 #342 머지 뒤 |
| 11 | `backend/.env.example`·`backend/README.md`에 환경 변수 | 함(강석윤 님 파일, PR 특이사항) |
| 12 | 유예 시간 하한을 다시 계산한다. #381로 4 × (15 + 1 + 6) = 88초 | 함. 테스트가 87초 실패, 88초 시작을 고정한다 |
| 13 | 시연 쓰기 차단(#372)이 이미지 올리기·지우기를 `403 DEMO_WRITE_NOT_ALLOWED`로 막는지 테스트로 확인한다 | 함 |
| 14 | #386(V26~V28)을 이 PR보다 먼저 머지한다. 이 PR이 먼저 배포되면 Flyway 기본 설정(out-of-order 꺼짐)이 V26~V28을 거절할 수 있다. 순서가 바뀌면 머지 직전에 번호를 main 최대+1로 다시 정한다 | 머지 때 확인 |

## Excluded

| 뺀 것 | 이유 |
|---|---|
| 이미지만 조회하는 `GET` | 주소는 기존 응답이 준다. 같은 정보를 두 경로로 내면 권한 규칙이 두 벌이 된다 |
| 응답의 `expiresAt` 칸 | `<img>`는 쓰지 않고, 재사용 메모로 값이 매번 다르다. 불러오기 실패 때 다시 받기로 충분하다 |
| `If-None-Match: *` 조건부 PUT | 키가 UUID v4라 막을 덮어쓰기가 없다 |
| 공개 메서드 `eraseOnWithdrawal` | H2로 트리거를 골랐다 |
| 응답마다 새 주소 | D12 |
| 최소 변 128px | D4 |
| 이미지 전용 크기 속성과 `413` 코드 | D13 |
| 기존 프로필 표에 칸 | D6 |
| 저장소 목록 스캔 정리(`ListBucket`) | D8 |
| HEIC·WebP 서버 디코딩 | D4 |
| 원본 보관, 여러 크기, CDN | H4. 필요해질 때 |
| 출력 크기·입력 상한 설정값 | DB `CHECK`·계약과 함께 바뀌어야 하는 값이라 상수다 |

## Reused

- AWS SDK v2 `s3` artifact(`S3Client`·`S3Presigner`). 새 의존성이 없다.
- tika-core(형식 판별, music과 같은 방식), JDK ImageIO(디코딩·인코딩).
- music의 multipart 파서와 실패 분류(D14로 옮겨 함께 씀), `@MultipartEndpoint` 등록, `RequestBodyLimitFilter`.
- `RequestBudget.PROFILE`과 `@UserRequestLimit`, `SchedulingConfig`, 시연 쓰기 필터(#372).
- #370의 규칙(D8 트랜잭션 밖 서명, D9 탈퇴 트리거, D11 주소 가림과 `no-store`).
- 버킷 버전 관리 기동 검사는 music `requirePermanentDeletes`와 같은 규칙이다. music 저장소를 공개하지 않으려고 이 모듈 안에 같은 검사를 둔다.
- 테스트 기반: Testcontainers(PostgreSQL 18), LocalStack, `StatementCounting`.
- 새로 만든 것: 공개 포트 `ProfileImages`·`ProfileImageUrl`(이미지 모듈이 없었다), EXIF 방향 파서(메타데이터 라이브러리 의존성이 없고 필요한 태그가 하나라 손으로 씀), 저장소 객체 삭제 대기열과 정리 작업(곡 원본 삭제는 NSU-103이 아직 만들지 않아 재사용할 장치가 없다).

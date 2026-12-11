# ADR: 관심 아티스트 — EVENT_PARTNER의 저장·목록·해제 (NSU-235)

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-10** (김동엽, NSU-235 설계 세션 design-nsu-235). Linear priority가 Medium이라 설계 후보 경쟁(architect)은 하지 않았다(engineering-router 2.2절). 탈퇴 파기 장치(D11)는 2026-12-10 지휘 세션이 정했고 2026-12-11 사용자가 결정했다(공연 영상 링크와 같은 D4 예외). 근거는 V25·V29와 2026-12-08 사용자 결정(NSU-130 H2)이다. 나머지는 근거 문서와 이 문서의 비교표로 정했다
- 요구사항: SSOT 초안 `SEARCH-163`(관심 아티스트. 이 ADR과 함께 v1.33 초안으로 제안), `EVT-041`(EVENT_PARTNER 주요 기능), `MVP-125`(마이페이지), `ART-028`(출연료는 EVENT_PARTNER에게만 공개), `AUTH-162`(v1.25 초안, 2026-11-27 Slack Human Confirm: 탈퇴 때 DB 개인정보 즉시 파기, `SUSPENDED`는 파기하지 않음), `SEC-120`(개인정보 최소화)
- 관련
  - 이슈: [NSU-235](https://linear.app/nsu-capstone/issue/NSU-235)(GitHub #404). 뒤에 붙는 이슈: NSU-167(회원 탈퇴, 강석윤 님), NSU-165·NSU-133(개인정보처리방침), NSU-173(프로필 공개 범위)
  - 계약: [18 관심 아티스트 API](../../api/18_saved_artists.md)(새 문서), [02 추천 응답](../../api/02_recommendation_trust_and_new_artist.md) §2.1, [09 아티스트 프로필](../../api/09_artist_profile.md) §3·§4·§5, [01 Trust Profile](../../api/01_trust_profile.md) §3·§4, [16 프로필 이미지](../../api/16_profile_image.md) §5, [00 공통 규칙](../../api/00_conventions.md) §5·§6·§8·§10.1·§12
  - ADR: [authentication/02](../authentication/02_account_withdrawal.md) D4(이 ADR이 예외를 하나 더한다), [profile_image/00](../profile_image/00_profile_image_api.md) D9·D11(탈퇴 트리거, 서명은 트랜잭션 밖), [artist_schedule/00](../artist_schedule/00_artist_schedule_api.md)(삽입 가드와 사용자별 잠금), [user_request_limit/00](../user_request_limit/00_per_account_request_limits.md)(새 한도), [logging/00](../logging/00_structured_logs_and_request_id.md)(경로 패턴 로그)
- 확인한 버전: Spring Boot 4.1.1, Java 25, PostgreSQL 18. PostgreSQL 문서(Context7)로 두 가지를 확인했다. `lock_timeout`은 행·표뿐 아니라 "다른 DB 객체"의 잠금 획득 시도마다 걸린다(advisory lock 포함). `SELECT … ORDER BY … FOR UPDATE`는 정렬한 뒤 그 순서로 잠근다(정렬 열이 바뀌지 않으면 순서가 유지된다)

---

## Decision

1. **저장하는 사람은 EVENT_PARTNER뿐이다.** URL 규칙(`SecurityConfig`)과 `@PreAuthorize("hasRole('EVENT_PARTNER')")`가 막는다. ARTIST는 세 경로 모두 `403 ACCESS_DENIED`다.
2. **저장 대상의 식별자는 `artistId`(= ARTIST의 `users.id`)다.** 추천 응답 `recommendations[].artistId`(02 §2.1)와 같은 값이다. 화면이 브라우저에 저장한 값은 서버로 옮기지 않는다.
3. **엔드포인트는 셋이다.**
   - `GET /api/v1/me/saved-artists?page&size`: 00 §5 offset 페이지, `PageResponse` 재사용. 정렬은 DB에 기록한 저장 시각 내림차순, 그 시각이 정확히 같을 때만 `artistId` 내림차순(응답 `savedAt`은 초 단위라 화면은 서버 순서를 그대로 쓴다).
   - `PUT /api/v1/me/saved-artists/{artistId}`: 멱등. 새로 저장했든 이미 있었든 `204`. 처음 저장 시각을 지킨다. 본문 없음.
   - `DELETE /api/v1/me/saved-artists/{artistId}`: 멱등. 행이 없어도 `204`. 계정 상태와 대상을 보지 않는다(개인정보보호법 §36).
   - 한 명만 묻는 조회와 추천 응답의 `isSaved`는 두지 않는다. 화면은 목록(`size=100`)으로 집합을 만든다.
4. **목록 항목은 카드 요약을 한 번에 준다.** `artistId`, `savedAt`, `artist`(09 §3의 `name`·`artistTypes`·`genres`·`regionCodes`·`feeMin`·`feeMax`와 `profileImageUrl`), `trustProfile`(01 §4).
   - 목록·개수·프로필·Trust Profile은 한 읽기 트랜잭션(`readOnly`, `REPEATABLE READ`)의 일괄 조회다. 항목 수와 상관없이 SQL 문장 수가 같다.
   - 이미지 주소는 그 트랜잭션이 끝난 뒤 `ProfileImages.ofArtists`로 만든다. 실패한 항목만 `null`이다.
   - 소개(`bio`)와 프로필 저장 시각(`updatedAt`)은 넣지 않는다.
5. **목록에는 지금 `ACTIVE`인 ARTIST만 보인다.** 정지된 아티스트의 저장은 지우지 않고 숨긴다. 정지가 풀리면 다시 보인다. "볼 수 없음" 자리 표시는 두지 않는다. 프로필이 없는 `ACTIVE` 아티스트는 09 §3의 빈 값으로 보인다.
6. **저장 사실은 저장한 EVENT_PARTNER만 안다.** 아티스트와 다른 회원에게 저장 사실·저장 수를 알리는 API·알림·순위·통계를 만들지 않는다. 추천 순위, Eligibility, Trust Profile, 관리자 화면에도 쓰지 않는다.
7. **보이는 저장은 계정당 100명까지다.** 넘으면 `409 SAVED_ARTIST_LIMIT_EXCEEDED`다. 숨은 저장(정지된 아티스트)은 세지 않는다. 앱이 EVENT_PARTNER별 잠금 안에서 센다. DB 제약으로 두지 않는다.
8. **요청 한도는 새 `SAVED_ARTIST`다.** 연달아 20건, 그 뒤 10초마다 1건(1시간 최대 380건), Redis 장애 때 `MEMORY_FALLBACK`. 저장·해제가 함께 쓰고 목록은 쓰지 않는다. 시연 서버 쓰기 차단은 기존 전역 필터가 저장·해제에 건다.
9. **표는 `saved_artists`(V31)다.** 기본 키 `(event_partner_id, artist_id)`, `users(id)`를 참조하는 FK 둘(`ON DELETE` 없음), 저장 시각 `saved_at`(서버 `Clock`). 인덱스는 목록용 `(event_partner_id, saved_at DESC, artist_id DESC)`와 아티스트 쪽 `(artist_id, event_partner_id)` 둘이다. 삽입 가드 트리거와 쌍 고정 트리거를 둔다.
10. **저장은 `users` 두 행 → EVENT_PARTNER별 잠금 → INSERT 순서의 한 트랜잭션이다.** `READ COMMITTED`, `lock_timeout = '3s'`. `55P03`·`40P01`은 `503 SAVED_ARTIST_BUSY`다. 대상 확인은 이 모듈의 `FOR SHARE` 쿼리로 하고 `404 ARTIST_NOT_FOUND`를 낸다. `403`을 던지는 `ArtistWriteAccess`는 쓰지 않는다.
11. **탈퇴하면 계정 상태 트리거가 같은 트랜잭션에서 지운다.** [authentication/02](../authentication/02_account_withdrawal.md) D4의 예외다(V25·V29와 같은 이유, 2026-12-11 사용자 결정). 저장한 쪽과 저장된 쪽 모두 지운다. 조건은 V29와 같은 `NEW.status = 'WITHDRAWN' AND OLD.status IS DISTINCT FROM 'WITHDRAWN'`이다. `READ COMMITTED`가 아니면 예외다. 지울 행은 `(event_partner_id, artist_id)` 순서로 먼저 잠근다. authentication/02는 이 PR에서 고치지 않고 NSU-167에 표 행 추가를 요청한다.
12. **OpenAPI 태그는 `관심 아티스트`다.** 00 §10.1 태그 목록에 더하고 `OpenApiDocsIntegrationTest`의 operation 수를 3 늘린다.

## Context

### 요구사항과 이미 정한 것

- 2026-12-10 사용자 지시: "화면은 있는데 API가 없는 것 권장 순서대로 작업 시작해. 내일까지 다 끝내는것이 목표야", "공연 영상 링크·관심 아티스트 API를 지금 띄워"(지휘 세션 전달).
- SSOT(v1.32 초안, 최종 승인 v1.17.1)에는 관심 아티스트 Requirement가 없다. `MVP-125`의 마이페이지는 "프로필·일정 관리"뿐이다. 그래서 `SEARCH-163` 초안을 지휘 세션에 넘긴다(넘기는 것). 번호는 지휘 세션이 올릴 때 다시 확인한다.
- Linear NSU-235 완료 조건: 다시 들어와도 남는다, 두 번 저장해도 한 번이다, 해제하면 빠지고 남의 목록은 보거나 고칠 수 없다, 계약과 ADR이 같다.
- `AUTH-162`: 탈퇴 때 DB 개인정보를 즉시 파기하고, `SUSPENDED`는 파기하지 않는다.
- 00 §5(offset 페이지, 정렬과 같은 인덱스), §6(`artistId` = `users.id`), §8(오류, `DEMO_WRITE_NOT_ALLOWED`, 요청 한도), §12(64KiB).
- 09 §4.2: EVENT_PARTNER에게 `ACTIVE`가 아닌 아티스트는 없음·역할 차이와 같은 `404`다. 01 §3도 같은 규칙(`ArtistReadAccess`)이다.
- authentication/02 D4: 파기 트리거는 V11(아티스트 프로필)만 두고 나머지 표는 명시적 탈퇴 절차가 지운다. 그 뒤 V25(재생 주소 발급 기록)와 V29(프로필 이미지)가 예외로 계정 상태 트리거를 두었다. 2026-12-08 사용자 결정(NSU-130 H2)이 V29를 정했다.

### 화면 (2026-12-10 `main` d6bab647)

- 마이페이지 `frontend/src/features/my-page/my-page.jsx`의 `saved` 탭은 EVENT_PARTNER(`organizer`)에게만 있다. 설명은 "추천 결과에서 저장한 아티스트예요. 섭외 제안을 보내기 전에 다시 비교해 보세요."다.
- 저장 값은 브라우저 저장소(`app.jsx` `useStoredState('hm-mvp-saved-v1')`)의 화면용 id 배열이다. 서버 `artistId`가 아니다.
- 카드(`saved-artists.js` `savedArtistCards`)는 이름, 확인 배지(사업자등록 확인·작업물 권리 확인), 장르, 활동 지역, 기준 출연료(만 원)를 그린다. 체험 결과 아티스트는 대표 곡도 그린다.
- 가입 화면 처리방침(`signup-terms.js` 300행)은 관심 아티스트를 "아직 서버에 연결하지 않은 화면"으로 브라우저에 저장한다고 적는다.

### 지금 코드 (2026-12-10 `main`)

- 일괄 조회가 이미 있다: `ArtistProfiles.findByArtistIds`(아티스트 프로필), `TrustProfileQueryService.findByArtistIds`(Trust Profile, 추천 응답 조합용), `ProfileImages.ofArtists`(`ACTIVE` ARTIST의 이미지 주소, 트랜잭션 안에서 부르면 실행 시 검사가 막는다).
- 접근 확인이 이미 있다: `AccountWriteAccess.requireActive`(호출자 `users` 행 `FOR SHARE`, `ACTIVE`가 아니면 `403`), `ArtistReadAccess.parseArtistId`(정규형 UUID, `400 INVALID_ARTIST_ID`).
- 페이지 응답 `PageResponse`(`event.presentation.dto`)를 다른 모듈도 쓴다(`AdminArtistController`). `MyEventController`는 `page`·`size`를 문자열로 받아 직접 검사한다(정수가 아니어도 `VALIDATION_ERROR`).
- 이 코드베이스에서 "Saved"는 "저장된 값"이라는 뜻으로도 쓰인다(`SavedArtistProfile`, `SavedArtistScheduleReader`). 이 기능의 타입은 `partner.savedartist` 패키지에 두어 그 타입과 구분한다.

## Rationale

### D1 저장하는 사람

화면, SSOT, 추천 흐름이 모두 EVENT_PARTNER를 가리킨다. 마이페이지 탭은 EVENT_PARTNER에게만 있고, 추천 결과(02)를 받는 쪽도 EVENT_PARTNER다. 목록에 출연료가 들어가는데 출연료는 EVENT_PARTNER에게만 공개한다(`ART-028`). 그래서 비교표 없이 정했다. ARTIST가 필요해지면 역할을 더하는 것은 깨지지 않는 변경이다.

### D2 식별자

00 §6과 02 §2.1이 정한다. 브라우저에 저장된 화면용 id는 서버 `artistId`가 아니고 계정에도 묶여 있지 않아 옮길 대상을 정할 수 없다.

### D3 엔드포인트 모양

| 관점 | (가) `PUT`·`DELETE /{artistId}` (채택) | (나) `POST` 본문 `{artistId}` + `DELETE /{artistId}` | (다) 토글 `POST /{artistId}/toggle` |
|---|---|---|---|
| 정확성 | HTTP 의미가 멱등이다. 다시 보내도 같은 상태다 | `POST`는 멱등이 아니라 "이미 있음"의 응답(`200`·`409`)을 따로 정해야 한다 | 다시 보내면 반대 상태가 된다. 재시도가 결과를 뒤집는다 |
| 보안 | 차이 없음 | 본문 검증 경로가 하나 더 생긴다 | 차이 없음 |
| 성능 | 차이 없음(본문 없음) | 본문을 읽는다 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 저장에 값(메모 등)을 더하면 `PUT` 본문으로 받는다 | 같다 | 값을 더할 자리가 없다 |
| 운영 부담 | 네트워크 재시도가 안전하다 | 중복 처리 규칙을 문서·테스트로 지킨다 | 재시도 사고를 추적하기 어렵다 |
| 사용자 경험 | 재시도해도 버튼 상태가 맞다 | 규칙을 지키면 같다 | 두 번 눌림·재시도로 상태가 어긋난다 |
| 구현량 | 적다 | 조금 많다 | 적다 |

권장안이 이기는 관점: 정확성, 사용자 경험. 같은 모양의 공개 API 선례로 GitHub의 저장소 별표(`PUT`·`DELETE /user/starred/{owner}/{repo}`, `204`)가 있다.

- 성공은 새로 저장했든 이미 있었든 `204`다. `201`과 `204`를 나누면 재시도한 화면이 다른 응답을 받는다. 화면이 그 차이로 할 일도 없다.
- 해제는 행이 없어도 `204`다. "없음"을 `404`로 알리면 재시도가 실패로 보이고, 대상 상태를 확인하는 조회가 필요해진다.

### D3-1 목록 페이지 방식

| 관점 | (가) offset(00 §5) (채택) | (나) cursor(00 §5.1) | (다) 페이지 없이 전부 |
|---|---|---|---|
| 정확성 | 넘기는 사이 저장·해제가 있으면 한 항목이 겹치거나 빠질 수 있다(00 §5) | 겹침·빠짐이 없다 | 한 번에 전부라 없다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 보이는 저장이 100명 안팎이라 건너뛰는 비용이 작다. 정렬과 같은 인덱스를 둔다 | 같다 | 정지가 풀려 100명을 넘으면 응답이 커진다 |
| 메모리 | 쪽 크기(최대 100)로 묶인다 | 같다 | 목록 크기만큼 |
| 확장성 | 00 규칙 그대로, `PageResponse`를 재사용한다 | 새 응답 모양이 필요하다 | 상한을 올리면 응답 크기가 같이 커진다 |
| 운영 부담 | 차이 없음 | 커서 형식을 관리한다 | 차이 없음 |
| 사용자 경험 | 마이페이지가 쪽을 넘긴다. 집합은 `size=100` 한 번이다 | 무한 스크롤에 맞는다(화면은 쓰지 않는다) | 한 번에 다 그린다 |
| 구현량 | 적다(재사용) | 많다 | 가장 적다 |

권장안이 이기는 관점: 확장성(00 규칙과 재사용), 메모리.

### D4 목록 항목의 내용

| 관점 | (가) 카드 요약 + `trustProfile` (채택) | (나) `artistId`·`savedAt`만 | (다) 09 전체(소개 포함) |
|---|---|---|---|
| 정확성 | 한 스냅숏의 값이다 | 화면이 아티스트마다 따로 불러 시점이 섞인다 | (가)와 같다 |
| 보안 | 출연료 공개 범위가 09 열람과 같다 | 같다 | 카드에 쓰지 않는 소개까지 내보낸다(`SEC-120`) |
| 성능 | 일괄 조회라 항목 수와 상관없이 SQL 문장 수가 같다 | 화면이 아티스트마다 09·01을 불러 100명이면 200번이 넘는다 | (가)와 같고 본문이 커진다 |
| 메모리 | 쪽 크기에 비례한다. 100명이면 추천 응답(02)과 비슷한 크기다 | 작다 | 소개(최대 700자)만큼 크다 |
| 확장성 | 카드에 필드가 늘면 더한다(깨지지 않음) | 차이 없음 | 차이 없음 |
| 운영 부담 | N+1 테스트로 막는다 | 요청 수와 로그가 는다 | (가)와 같다 |
| 사용자 경험 | 카드가 한 번에 그려진다 | 카드가 늦게 채워진다 | (가)와 같다 |
| 구현량 | 중간(일괄 조회 셋을 재사용) | 적다 | 중간 |

권장안이 이기는 관점: 성능, 사용자 경험.

- 스냅숏: 목록·개수를 읽은 뒤 프로필을 다른 문장으로 읽으면, 그 사이 탈퇴 트리거가 프로필을 지운 아티스트가 "프로필이 없는 `ACTIVE` 아티스트"로 보일 수 있다(09 §4.2가 다시 확인하는 경우). 한 `REPEATABLE READ` 읽기 트랜잭션이면 모든 문장이 같은 스냅숏을 본다. 선례는 `EventComments`, `EventSearchService`, `AdminArtistQueryService`다.
- 서명은 그 트랜잭션 밖이다(profile_image/00 D11). `ProfileImages.ofArtists`는 `ACTIVE` ARTIST의 이미지만 주므로, 읽은 뒤 정지된 아티스트는 이미지만 `null`이다.

### D5 정지된 아티스트

| 관점 | (가) 행을 남기고 숨김 (채택) | (나) 정지할 때 행을 지움 | (다) 숨기지 않고 "볼 수 없음" 자리 표시 |
|---|---|---|---|
| 정확성 | 정지가 풀리면 되돌아온다. `AUTH-162`(정지는 파기하지 않음)와 맞다 | 정지가 풀려도 사라진 채다. `AUTH-162`의 취지와 어긋난다 | 맞다 |
| 보안 | 정지 사실이 드러나지 않는다 | 드러나지 않는다 | 정지 사실이 드러난다(09 §4.2는 정지를 `404`로 감춘다) |
| 성능 | 목록·개수 쿼리가 `users`를 기본 키로 조인한다 | 정지 UPDATE마다 삭제가 돈다 | (가)와 같다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 정지 경로(운영자, 권리 신고 반복 침해)마다 삭제가 필요하다 | 차이 없음 |
| 운영 부담 | 상한·개수가 숨은 행을 세지 않게 맞춘다 | 계정 상태 트리거가 하나 더 생긴다 | 적다 |
| 사용자 경험 | 잠깐 사라졌다 돌아온다 | 영구히 사라진다 | 카드가 남아 누르면 `404`다 |
| 구현량 | 적다 | 많다 | 적다 |

권장안이 이기는 관점: 정확성, 보안.

### D6 저장 사실을 누가 아는가

인계 문서 6번은 "문서로 정해지지 않으면 '알 수 없다'를 기본으로 둔다"고 정했다. SSOT·ADR·Slack 결정 어디에도 아티스트에게 저장 사실을 알리는 요구사항이 없다. 관심 정보는 EVENT_PARTNER의 개인정보이고(`SEC-120` 최소화), 저장 수를 순위·Trust Profile에 쓰면 신뢰 정보의 의미가 바뀐다(`TRUST-152`는 인증과 신뢰성 점수를 나눈다). 그래서 조회 경로는 본인 `/me` 하나만 둔다.

### D7 개수 상한

| 관점 | (가) 보이는 저장 100명, 앱이 EVENT_PARTNER별 잠금 안에서 셈 (채택) | (나) 상한 없음 | (다) 모든 행 100개, DB 트리거로 셈 |
|---|---|---|---|
| 정확성 | 동시 저장에서도 100명을 넘지 않는다. 정지가 풀리면 넘을 수 있다(받아들임) | 상한이 없다 | DB가 강제한다 |
| 보안 | 정지 사실이 드러나지 않는다 | 차이 없음 | 숨은 행을 세면 화면은 99명인데 `409`라 정지 사실을 짐작할 수 있다 |
| 성능 | 저장마다 개수 세기(행 100개 안팎, 인덱스)와 잠금 하나 | 가장 가볍다 | 트리거 안에서 센다 |
| 메모리 | 화면의 집합이 100개로 묶인다 | 집합 크기에 끝이 없다 | (가)와 같다 |
| 확장성 | 상수 하나로 늘린다. 늘리는 것은 깨지지 않는 변경이다 | 집합을 여러 쪽으로 읽는다 | 바꾸려면 마이그레이션이 필요하다 |
| 운영 부담 | 운영자 SQL은 상한 밖이다 | 없다 | 운영자 작업도 막힌다 |
| 사용자 경험 | 한 요청(`size=100`)으로 집합을 만든다 | 여러 요청 | (가)와 같다 |
| 구현량 | 중간 | 적다 | 많다 |

권장안이 이기는 관점: 사용자 경험, 보안, 메모리.

- 100은 00 §5의 쪽 크기 최대값이다. 화면이 집합을 한 요청으로 만들 수 있는 가장 큰 수다. 섭외 전에 다시 비교하려는 목록에는 충분하다.
- 저장은 아티스트 수보다 많아질 수 없지만, 상한이 없으면 화면이 집합을 만들 때 여러 쪽을 읽어야 한다.

### D8 요청 한도

| 관점 | (가) 새 `SAVED_ARTIST`(20건, 10초마다 1, `MEMORY_FALLBACK`) (채택) | (나) `PROFILE` 재사용(10건, 2분마다 1) | (다) 한도 없음 |
|---|---|---|---|
| 정확성 | 추천을 보며 연달아 저장하는 흐름을 막지 않는다 | 11번째 저장부터 2분을 기다린다 | 차이 없음 |
| 보안 | 버스트 20건과 1시간 380건으로 묶는다 | 더 엄격하다 | 한 계정이 짧은 쓰기 트랜잭션을 끝없이 보낼 수 있다 |
| 성능 | 요청 하나가 짧은 트랜잭션(문장 6개)이다. 연달아 20건은 Hikari 풀 10보다 크지만 각 요청이 짧은 트랜잭션이라 연결을 오래 잡지 않는다. `ARTIST_SCHEDULE`(20건)과 같은 버스트다 | 같다 | 연결 풀 점유를 막는 장치가 없다 |
| 메모리 | 한도 항목 하나 | 없음 | 없음 |
| 확장성 | 숫자는 설정값이다 | 차이 없음 | 차이 없음 |
| 운영 부담 | ADR 표 한 행과 설정 한 줄 | 프로필 저장과 서로의 한도를 먹는다 | 남용에 대응할 수단이 없다 |
| 사용자 경험 | 연달아 20번 저장·해제할 수 있다 | 막힌다 | 가장 자유롭다 |
| 구현량 | 상수·설정·테스트 고정값 | 애너테이션만 | 없음 |

권장안이 이기는 관점: 사용자 경험, 보안.

- 추천 결과는 최대 100곡이다(02 §2.1). 한 번 훑으며 10~20명을 저장하는 흐름이 연달아 20건 안에 든다.
- 저장·해제는 하나의 "관심 아티스트 바꾸기"라 한 한도를 함께 쓴다. 목록(`GET`)은 쓰기가 아니고 커버리지 테스트도 요구하지 않는다.
- Redis 장애 때는 거절하지 않고 서버 메모리로 센다. 잘못 허용해도 피해가 관심 목록 한 행이라 작다(`PROFILE`·`COMMENT`와 같은 판단).

### D10 대상 확인과 잠금

| 관점 | (가) 이 모듈의 `FOR SHARE` 쿼리, 없으면 `404` (채택) | (나) `ArtistWriteAccess.require` 재사용 | (다) 잠그지 않고 확인, 나머지는 삽입 가드에 맡김 |
|---|---|---|---|
| 정확성 | 탈퇴·정지 UPDATE와 순서가 정해진다 | 같은 잠금이다 | 확인과 INSERT 사이에 정지되면 가드의 `23514`가 `500`이 된다 |
| 보안 | 정지·탈퇴·없음을 `404` 하나로 감춘다(09 §4.2) | `403 ACCESS_DENIED`가 나와 "대상이 있지만 정지됨"과 "호출자 권한 없음"이 섞인다 | (가)와 같다 |
| 성능 | 문장 하나 | 같다 | 같다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 그 메서드의 뜻(호출자 본인의 쓰기 권한)을 바꾸게 된다 | 차이 없음 |
| 운영 부담 | 차이 없음 | 차이 없음 | `500` 경보가 생긴다 |
| 사용자 경험 | 계약대로 `404` | 계약과 다른 `403` | 드물게 `500` |
| 구현량 | 쿼리 하나 | 없음 | 없음 |

권장안이 이기는 관점: 정확성, 보안.

- 잠금 세기는 `FOR SHARE`다. `FOR KEY SHARE`는 상태 UPDATE(`FOR NO KEY UPDATE`)와 충돌하지 않아, 확인 뒤 커밋 전에 탈퇴가 끝나고 행이 남는다.
- 잠금 순서는 호출자, 대상, EVENT_PARTNER별 잠금, INSERT다. 삽입 가드도 EVENT_PARTNER, 아티스트 순서로 다시 잠근다(이미 쥔 잠금이라 기다리지 않는다).
- EVENT_PARTNER별 잠금은 상한 세기와 INSERT를 한 사람 안에서 차례로 만든다. 열(행 잠금)로는 "아직 없는 행"을 잠글 수 없어서 advisory lock을 쓴다(artist_schedule/00과 같은 방식).
- 해제는 EVENT_PARTNER별 잠금을 잡지 않는다. 잡아도 화면이 순서를 지키지 않으면 겹침을 다 막지 못하고, 화면이 순서를 지키면 필요 없다. 겹침의 결과는 09 §5와 같게 계약에 적는다.

### D11 탈퇴 파기 장치 (2026-12-11 사용자 결정)

| 관점 | (가) 계정 상태 트리거 (채택) | (나) NSU-167 탈퇴 절차가 직접 `DELETE` |
|---|---|---|
| 정확성 | 상태 UPDATE와 같은 트랜잭션에서 반드시 지운다. 탈퇴 경로(API, 운영자 SQL, 시연 창구)를 가리지 않는다 | 절차가 표를 빠뜨리면 행이 남는다 |
| 보안 | 탈퇴한 사람의 관심 정보가 남지 않는다(`AUTH-162`) | 빠뜨리지 않으면 같다 |
| 성능 | 탈퇴 UPDATE에 인덱스를 타는 문장 두 개가 더해진다 | 같다 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 표가 늘면 트리거가 는다(V11·V25·V29·V31) | 절차 한 곳에 모인다 |
| 운영 부담 | D4 문서의 예외가 하나 는다. NSU-167이 할 일은 없다 | NSU-167이 표마다 코드와 테스트를 더한다 |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | 이 PR에 트리거와 테스트 | NSU-167에 |

- 결정: (가). V25(재생 주소 발급 기록)와 V29(프로필 이미지)가 같은 이유로 예외를 두었고, 2026-12-08 사용자가 NSU-130 H2에서 V29를 정했다. 2026-12-11 사용자가 이 D4 예외를 관심 아티스트(V31)에도 인정했다(공연 영상 링크와 같은 결정).
- 이 ADR은 [authentication/02](../authentication/02_account_withdrawal.md)를 고치지 않는다(강석윤 님 파일). D4 표에 "관심 아티스트: 계정 상태 트리거(saved_artists/00 D11)" 행을 더하도록 NSU-167에 요청한다(넘기는 것).
- 강석윤 님이 #370 리뷰에서 같은 방식의 트리거(recommendation_generation/03 D9)에 반대하면 이 결정을 다시 묻는다. 그때는 트리거를 지우고 탈퇴 절차가 부를 공개 메서드 하나를 더한다(profile_image/00과 같은 조건).
- 저장한 쪽과 저장된 쪽을 한 함수가 `event_partner_id = $1 OR artist_id = $1`로 지운다. 한 사용자는 한쪽에만 나온다(삽입 가드가 역할을 확인한다). 역할로 나누지 않아도 결과가 같고 함수가 짧다.

### D11-1 트리거 조건

| 관점 | (가) V29 조건 `NEW.status = 'WITHDRAWN' AND OLD.status IS DISTINCT FROM 'WITHDRAWN'` (채택) | (나) V25 조건 `NEW.status = 'WITHDRAWN'` |
|---|---|---|
| 정확성 | 상태가 바뀌는 순간에만 돈다. 이미 탈퇴한 사용자에게는 행이 없다(가드가 넣지 못하게 하고, 탈퇴 때 지웠다) | 다시 탈퇴로 쓰는 UPDATE에도 돈다. 지울 행은 없다 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | 상태가 같은 UPDATE는 함수를 부르지 않는다 | 매번 부른다 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | V31이 이미 탈퇴한 사용자를 고치는 UPDATE에 격리 수준 검사를 더하지 않는다. 다만 V11·V25 트리거는 이 조건이 없어 그 UPDATE를 `REPEATABLE READ`에서 여전히 거절한다(전체 롤백). 이 조건이 줄이는 것은 V31 함수 호출뿐이다 | V31도 같은 UPDATE에서 격리 수준을 검사한다(결과는 V11·V25와 같다) |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | 같다 | 같다 |

권장안이 이기는 관점: 성능(불필요한 함수 호출 없음). 결과(전체 UPDATE의 성공·실패)는 기존 V11·V25 때문에 두 안이 같다. 가장 최근 선례(V29)와 같아 이것을 고른다.

### D11-2 탈퇴 삭제의 잠금 순서

| 관점 | (가) 지울 행을 `(event_partner_id, artist_id)` 순서로 먼저 잠근 뒤 지움 (채택) | (나) `DELETE` 한 문장, 교착은 탈퇴 재시도에 맡김 |
|---|---|---|
| 정확성 | 모든 탈퇴가 같은 순서로 잠가 탈퇴끼리 교착하지 않는다 | 행이 엇갈린 탈퇴 넷이 겹치면 교착할 수 있다(아래 예). PostgreSQL이 하나를 `40P01`로 끊는다 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | 같은 인덱스로 문장 하나를 더 실행하고 정렬한다(EVENT_PARTNER 쪽 100개 안팎) | 교착이 나면 감지에 1초(`deadlock_timeout` 기본값)와 재시도가 든다 |
| 메모리 | 정렬할 행 수만큼(작다) | 없음 |
| 확장성 | 저장이 수천 건인 아티스트도 정렬 비용이 작다 | 동시 탈퇴가 늘수록 교착 확률이 오른다 |
| 운영 부담 | 없음 | 교착 로그와 재시도를 살핀다 |
| 사용자 경험 | 탈퇴가 실패하지 않는다 | 드물게 탈퇴가 한 번 실패한다 |
| 구현량 | 문장 하나와 순서 테스트 | 없음 |

권장안이 이기는 관점: 정확성, 사용자 경험.

- 교착 예: 행 (P1, A1), (P1, A2), (P2, A1), (P2, A2)가 있고 P1, P2, A1, A2가 동시에 탈퇴한다. 정렬 없이 지우면 P1은 (P1, A2)를 쥐고 (P1, A1)을, A1은 (P1, A1)을 쥐고 (P2, A1)을, P2는 (P2, A1)을 쥐고 (P2, A2)를, A2는 (P2, A2)를 쥐고 (P1, A2)를 기다릴 수 있다. 인덱스와 힙의 순서가 탈퇴마다 다르기 때문이다.
- 정렬 잠금: 모든 탈퇴가 같은 전체 순서로 행을 잠그면 대기 고리가 생기지 않는다(PostgreSQL 문서 13.3.4). 쌍 고정 트리거 때문에 정렬 열은 바뀌지 않으므로, `ORDER BY … FOR UPDATE`가 정렬한 순서 그대로 잠근다.
- 저장과 탈퇴: 저장은 `users`(EVENT_PARTNER) → `users`(아티스트) → EVENT_PARTNER별 잠금 → INSERT다. 탈퇴는 `users`(본인) → `saved_artists` 행이다. 탈퇴가 `users` 행을 쥐면 그 사용자가 들어가는 저장은 시작하지 못하고, 저장이 먼저 쥐면 탈퇴의 UPDATE가 기다린다. 탈퇴는 커밋되지 않은 INSERT 행을 보지 않으므로(`READ COMMITTED`) 저장을 기다리지 않는다. FK 검사의 `FOR KEY SHARE`는 상태 UPDATE와 충돌하지 않는다. 그래서 대기 고리가 없다.
- 운영자 SQL INSERT는 EVENT_PARTNER별 잠금을 건너뛰지만, 가드가 같은 순서로 `users`를 잠그므로 고리가 생기지 않는다.

## 설계 상세

### 요청 흐름

```text
PUT /api/v1/me/saved-artists/{artistId}
  SecurityConfig: SAVED_ARTIST_ENDPOINTS hasRole(EVENT_PARTNER)   ── 403
  DemoWriteFilter                                                   ── 403 DEMO_WRITE_NOT_ALLOWED
  @UserRequestLimit(SAVED_ARTIST)                                   ── 429
  SavedArtistController.save
    ArtistReadAccess.parseArtistId(artistId)                        ── 400 INVALID_ARTIST_ID
    SavedArtists.save(eventPartnerId, artistId)        @Transactional (READ COMMITTED)
      SET LOCAL lock_timeout = '3s'
      AccountWriteAccess.requireActive(eventPartnerId)               ── 403 (users FOR SHARE)
      table.lockActiveArtist(artistId)                               ── 404 (users FOR SHARE)
      table.lockEventPartner(eventPartnerId)                         (advisory lock)
      table.exists(eventPartnerId, artistId) → 끝
      table.countVisible(eventPartnerId) >= 100                      ── 409
      table.insert(eventPartnerId, artistId, clock.instant())        (ON CONFLICT DO NOTHING)
    55P03·40P01 → WARN(SQLSTATE만) → 503 SAVED_ARTIST_BUSY
  → 204

DELETE /api/v1/me/saved-artists/{artistId}
  (PUT과 같은 403·429·400)
  SavedArtists.remove(eventPartnerId, artistId)       @Transactional
      SET LOCAL lock_timeout = '3s'
      DELETE … WHERE event_partner_id = ? AND artist_id = ?
    55P03·40P01 → 503 SAVED_ARTIST_BUSY
  → 204

GET /api/v1/me/saved-artists?page&size
  SecurityConfig: hasRole(EVENT_PARTNER)                             ── 403
  SavedArtistController.list: page(0..), size(1..100)                ── 400 VALIDATION_ERROR
    SavedArtistList.list(eventPartnerId, page, size)   (트랜잭션 없음)
      SavedArtistSnapshotReader.read(...)  @Transactional(readOnly = true, isolation = REPEATABLE_READ)
        보이는 행 한 쪽(ORDER BY saved_at DESC, artist_id DESC LIMIT/OFFSET)
        보이는 행 개수
        ArtistProfiles.findByArtistIds(ids)
        TrustProfileQueryService.findByArtistIds(ids)
      ProfileImages.ofArtists(ids)                     (트랜잭션 밖, 실패한 항목은 null)
  → 200 PageResponse<SavedArtistResponse>
```

### 타입 스케치

이름은 구현 세션이 `api-and-interface-design`으로 다듬을 수 있다. 공개 메서드와 응답 모양은 계약 18을 따른다.

```java
package com.nsu.capstone.partner.savedartist.presentation;

@RestController
@RequestMapping("/api/v1/me/saved-artists")
@PreAuthorize("hasRole('EVENT_PARTNER')")
@Tag(name = "관심 아티스트")
@RequiredArgsConstructor
public class SavedArtistController {
    @GetMapping
    public PageResponse<SavedArtistResponse> list(@AuthenticationPrincipal Jwt jwt, String page, String size);

    @PutMapping("/{artistId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @UserRequestLimit(RequestBudget.SAVED_ARTIST)
    public void save(@AuthenticationPrincipal Jwt jwt, @PathVariable String artistId);

    @DeleteMapping("/{artistId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @UserRequestLimit(RequestBudget.SAVED_ARTIST)
    public void remove(@AuthenticationPrincipal Jwt jwt, @PathVariable String artistId);
}

public record SavedArtistResponse(UUID artistId, OffsetDateTime savedAt, SavedArtistCard artist, TrustProfile trustProfile) {}

// 09 §3의 빈 값 규칙: 프로필이 없으면 name·feeMin·feeMax는 null, 목록은 빈 목록
// 필드 타입(enum, 출연료 숫자 타입)은 09 열람 응답 DTO와 같게 둔다
public record SavedArtistCard(String name, String profileImageUrl, List<ArtistType> artistTypes,
        List<Genre> genres, List<String> regionCodes, Long feeMin, Long feeMax) {}

package com.nsu.capstone.partner.savedartist.application;

public class SavedArtists {                 // 쓰기
    public void save(UUID eventPartnerId, UUID artistId);
    public void remove(UUID eventPartnerId, UUID artistId);
}

public class SavedArtistList {              // 읽기. 트랜잭션을 열지 않는다(서명이 트랜잭션 밖이어야 한다)
    public Page<SavedArtistView> list(UUID eventPartnerId, int page, int size);
}

class SavedArtistSnapshotReader {           // @Transactional(readOnly = true, isolation = REPEATABLE_READ)
    SavedArtistSnapshot read(UUID eventPartnerId, int page, int size);
}

package com.nsu.capstone.partner.savedartist.repository;

class SavedArtistTable {                    // JdbcClient
    boolean lockActiveArtist(UUID artistId);
    void lockEventPartner(UUID eventPartnerId);
    boolean exists(UUID eventPartnerId, UUID artistId);
    long countVisible(UUID eventPartnerId);
    void insert(UUID eventPartnerId, UUID artistId, Instant savedAt);
    void delete(UUID eventPartnerId, UUID artistId);
    List<SavedArtistRow> findVisiblePage(UUID eventPartnerId, long offset, int limit);
}
```

- `offset`은 `long`으로 계산한다. `page` 상한이 `Integer.MAX_VALUE`라 `int` 곱은 넘친다.
- `artistTypes`·`genres`·`regionCodes`의 순서는 09 §3과 같다. 09 응답을 만드는 기존 변환을 공개 메서드로 쓸 수 있으면 쓰고, 없으면 같은 정렬을 이 모듈에서 한다. 아티스트 프로필 패키지는 design-nsu-234가 고칠 수 있어 이 PR에서 고치지 않는다.
- `savedAt`은 00 §4 형식(`+09:00`)이다. 기존 응답과 같은 변환을 쓴다.
- 쓰기 트랜잭션의 `55P03`·`40P01` 변환은 `ArtistSchedules`와 같은 방식이다.

### API 계약 검토 (2026-12-11, api-and-interface-design)

| 항목 | 결과 |
|---|---|
| 입력·출력 타입 | 세 operation의 입력(경로 `artistId`, `page`·`size`)과 출력(페이지, 항목 표)이 계약 18 §1·§2에 있다 |
| 오류 형식 | 모든 오류가 ADR-007 `{code, message}`다. 새 code 둘(409, 503) |
| 경계 검증 | `artistId` 형식과 `page`·`size`는 컨트롤러에서 검사하고, 안쪽은 `UUID`·`int`로 받는다 |
| 페이지 | 00 §5 offset. 정렬 고정과 같은 순서의 인덱스 |
| 멱등과 중복 | `PUT`·`DELETE`는 멱등이라 `Idempotency-Key`를 받지 않는다. 같은 쌍의 동시 저장은 기본 키와 `ON CONFLICT DO NOTHING`이 하나로 만든다(존재 확인 뒤 INSERT의 경합은 기본 키가 막는다). 겹친 저장은 둘 다 `204`(의도한 선택) |
| 관찰 가능한 동작(Hyrum) | 처음 저장과 다시 저장의 응답이 같고, 해제는 대상 상태와 상관없이 `204`라 응답으로 정지 여부를 알 수 없다. 숨은 저장은 개수·상한에도 드러나지 않는다 |
| 반영한 지적 | ① `artistId` 동순위 정렬은 PostgreSQL `uuid` 순서라 Java `UUID.compareTo`와 다를 수 있다 → 계약 §10 정렬·탈퇴끼리 테스트에 기대 순서를 만드는 법을 적었다. ② `trustProfile` 스키마가 추천 응답과 갈라지지 않게 같은 컴포넌트를 참조하는 OpenAPI 확인을 더했다. ③ 카드 필드 타입은 09 응답 DTO와 같게 둔다(타입 스케치 주석) |

### 모듈 지도

- 새 패키지 `com.nsu.capstone.partner.savedartist`(`presentation`·`application`·`repository`, 옆의 `partner.profile`과 같은 구조).
- 이 패키지가 쓰는 것: `identity.application`(`AccountWriteAccess`, `ArtistReadAccess.parseArtistId`), `artist.profile`(`ArtistProfiles`), `trust.profile.application`(`TrustProfileQueryService`), `profileimage`(`ProfileImages`), `event.presentation.dto`(`PageResponse`), `global`(`ErrorCode`, `BusinessException`, `UserRequestLimit`).
- 이 패키지를 쓰는 곳은 없다. 다른 모듈은 저장 사실을 읽지 않는다(D6).

### 바뀌는 파일

| 파일 | 내용 |
|---|---|
| `db/migration/V31__create_saved_artists.sql` | 새 표, 인덱스, 트리거 셋 |
| `partner/savedartist/**` | 컨트롤러, 응답, 쓰기·읽기 서비스, 표 접근 |
| `RequestBudget`, `config/user-request-limit.properties` | `SAVED_ARTIST(MEMORY_FALLBACK)`, 20건·`PT10S`. 예산을 나열하는 테스트 고정값(`UserRequestLimitPropertiesTest`, `RedisFixture`)도 같은 자리에 더한다 |
| `ErrorCode` | `SAVED_ARTIST_LIMIT_EXCEEDED`(409), `SAVED_ARTIST_BUSY`(503). 다른 사람 파일, PR 특이사항 |
| `SecurityConfig` | `SAVED_ARTIST_ENDPOINTS`와 `hasRole("EVENT_PARTNER")` 규칙. 다른 사람 파일, PR 특이사항 |
| `OpenApiDocsIntegrationTest` | operation 수 +3, `/api/v1/me/saved-artists` 태그, `page`·`size` 스키마 |
| `lombok-style-files.txt` | 새 `src/main` 파일 |
| `docs/api/00_conventions.md` §10.1 | 태그 이름(머지 직전) |
| [user_request_limit/00](../user_request_limit/00_per_account_request_limits.md) | 표 한 행, 5번 한 줄(이 커밋) |

### 마이그레이션 스케치 (V31)

```sql
-- 관심 아티스트 (API 18, ADR saved_artists/00).
-- FK를 만들고 users에 트리거를 걸 때 users 잠금이 필요하다. 3초 안에 얻지 못하면 마이그레이션을 실패시킨다.
SET LOCAL lock_timeout = '3s';

CREATE TABLE saved_artists (
    event_partner_id UUID        NOT NULL REFERENCES users (id),
    artist_id        UUID        NOT NULL REFERENCES users (id),
    saved_at         TIMESTAMPTZ NOT NULL,
    CONSTRAINT saved_artists_pkey PRIMARY KEY (event_partner_id, artist_id)
);

-- 목록: 정렬과 같은 순서(00 §5)
CREATE INDEX saved_artists_event_partner_saved_at_idx
    ON saved_artists (event_partner_id, saved_at DESC, artist_id DESC);
-- 아티스트 탈퇴 파기와 FK(artist_id)
CREATE INDEX saved_artists_artist_id_idx
    ON saved_artists (artist_id, event_partner_id);

-- 삽입 가드: ACTIVE EVENT_PARTNER → ACTIVE ARTIST 쌍만. 잠금 순서는 EVENT_PARTNER, 아티스트
CREATE FUNCTION saved_artists_require_active_pair() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
    partner_ok boolean;
    artist_ok  boolean;
BEGIN
    EXECUTE format('SELECT role = ''EVENT_PARTNER'' AND status = ''ACTIVE'' FROM %I.users WHERE id = $1 FOR SHARE', TG_TABLE_SCHEMA)
        INTO partner_ok USING NEW.event_partner_id;
    EXECUTE format('SELECT role = ''ARTIST'' AND status = ''ACTIVE'' FROM %I.users WHERE id = $1 FOR SHARE', TG_TABLE_SCHEMA)
        INTO artist_ok USING NEW.artist_id;
    IF partner_ok IS NOT TRUE OR artist_ok IS NOT TRUE THEN
        RAISE EXCEPTION '관심 아티스트는 ACTIVE EVENT_PARTNER가 ACTIVE ARTIST에게만 저장한다'
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_saved_artists_before_insert
    BEFORE INSERT ON saved_artists
    FOR EACH ROW
    EXECUTE FUNCTION saved_artists_require_active_pair();

-- 쌍 고정: users를 잠그지 않는다
CREATE FUNCTION saved_artists_keep_pair() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    RAISE EXCEPTION '관심 아티스트 행의 EVENT_PARTNER와 아티스트는 바꿀 수 없다'
        USING ERRCODE = 'check_violation';
END $$;

CREATE TRIGGER trg_saved_artists_fixed_pair
    BEFORE UPDATE OF event_partner_id, artist_id ON saved_artists
    FOR EACH ROW
    WHEN (OLD.event_partner_id IS DISTINCT FROM NEW.event_partner_id
          OR OLD.artist_id IS DISTINCT FROM NEW.artist_id)
    EXECUTE FUNCTION saved_artists_keep_pair();

-- 탈퇴 파기(authentication/02 D4의 예외, D11)
CREATE FUNCTION saved_artists_erase_on_withdrawal() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION '탈퇴는 READ COMMITTED에서만 처리한다(관심 아티스트 파기): %', current_setting('transaction_isolation');
    END IF;
    -- 탈퇴끼리 교착하지 않게 같은 순서로 먼저 잠근다(D11-2)
    EXECUTE format('SELECT 1 FROM %I.saved_artists WHERE event_partner_id = $1 OR artist_id = $1 ORDER BY event_partner_id, artist_id FOR UPDATE', TG_TABLE_SCHEMA)
        USING NEW.id;
    EXECUTE format('DELETE FROM %I.saved_artists WHERE event_partner_id = $1 OR artist_id = $1', TG_TABLE_SCHEMA)
        USING NEW.id;
    RETURN NULL;
END $$;

CREATE TRIGGER trg_users_erase_saved_artists_on_withdrawal
    AFTER UPDATE OF status ON users
    FOR EACH ROW
    WHEN (NEW.status = 'WITHDRAWN' AND OLD.status IS DISTINCT FROM 'WITHDRAWN')
    EXECUTE FUNCTION saved_artists_erase_on_withdrawal();
```

- 함수마다 `search_path`를 고정하고 표를 `TG_TABLE_SCHEMA`로 한정한다. 세션의 `search_path`나 같은 이름의 임시 표에 기대지 않기 위해서다(V29와 같다).
- 삽입 가드는 격리 수준을 검사하지 않는다. `REPEATABLE READ` 트랜잭션은 스냅숏 뒤에 바뀐 `users` 행을 `FOR SHARE`로 잠글 때 직렬화 오류(`40001`)로 끝나 행이 생기지 않는다.
- 동적 `EXECUTE`의 `SELECT` 결과는 `INTO`가 없으면 버린다. 이 문장은 잠금만을 위한 것이다. 구현 때 PL/pgSQL 문서(Context7)로 다시 확인한다.
- 트리거 이름은 같은 `users`의 다른 탈퇴 트리거(V11·V25·V29)와 겹치지 않는다. 표가 서로 달라 실행 순서는 결과에 영향이 없다.
- 롤백 계획(PR 설명, artist_schedule/00과 같은 방식):
  - 장애 때는 앱만 이전 버전으로 되돌린다. 표, 인덱스, 세 트리거는 그대로 둔다. 이전 앱은 이 표를 쓰지 않고, 탈퇴 파기 트리거는 계속 돌아 탈퇴한 사람의 행을 지운다. 고친 앱을 다시 배포하면 저장 목록이 그대로 이어진다.
  - `DROP TABLE`이나 표를 지우는 새 마이그레이션을 롤백 절차로 쓰지 않는다. 사용자의 저장 목록이 모두 사라지고, Flyway 이력에 V31이 남아 같은 버전을 다시 배포해도 표가 다시 생기지 않는다.
  - 표 삭제는 기능을 영구히 없앨 때의 별도 결정과 마이그레이션으로 한다.

### SQL 스케치

```sql
-- 대상 확인(D10)
SELECT 1 FROM users WHERE id = :artistId AND role = 'ARTIST' AND status = 'ACTIVE' FOR SHARE;
-- EVENT_PARTNER별 잠금
SELECT pg_advisory_xact_lock(hashtextextended('saved_artists:' || :eventPartnerId, 0));
-- 이미 있는지
SELECT EXISTS (SELECT 1 FROM saved_artists WHERE event_partner_id = :eventPartnerId AND artist_id = :artistId);
-- 보이는 수
SELECT count(*) FROM saved_artists s JOIN users u ON u.id = s.artist_id
 WHERE s.event_partner_id = :eventPartnerId AND u.role = 'ARTIST' AND u.status = 'ACTIVE';
-- 저장
INSERT INTO saved_artists (event_partner_id, artist_id, saved_at)
VALUES (:eventPartnerId, :artistId, :savedAt)
ON CONFLICT (event_partner_id, artist_id) DO NOTHING;
-- 목록 한 쪽
SELECT s.artist_id, s.saved_at FROM saved_artists s JOIN users u ON u.id = s.artist_id
 WHERE s.event_partner_id = :eventPartnerId AND u.role = 'ARTIST' AND u.status = 'ACTIVE'
 ORDER BY s.saved_at DESC, s.artist_id DESC
 LIMIT :size OFFSET :offset;
-- 해제
DELETE FROM saved_artists WHERE event_partner_id = :eventPartnerId AND artist_id = :artistId;
```

## 원칙을 지키는 테스트

테스트 이름은 계약 18 §10의 표 "대상" 칸이다.

| 원칙 | 장치 | 테스트 |
|---|---|---|
| 같은 쌍은 한 행 | 기본 키, `ON CONFLICT DO NOTHING` | 동시 저장(같은 쌍), 기본 키, 멱등 |
| 상한은 동시 저장에서도 100명 | EVENT_PARTNER별 잠금 안에서 센다 | 동시 저장(상한), 상한 |
| 행은 `ACTIVE` 쌍에만 생긴다 | 앱의 확인 + 삽입 가드 + 쌍 고정 | 삽입 가드, 쌍 고정, 운영자 SQL과 탈퇴 겹침 |
| 탈퇴하면 같은 트랜잭션에서 지운다 | 계정 상태 트리거, `READ COMMITTED` 검사 | 탈퇴 파기, 격리 수준, 저장과 탈퇴 겹침 |
| 탈퇴끼리 교착하지 않는다 | 정렬 잠금 | 탈퇴끼리 |
| 정지 사실을 드러내지 않는다 | 보이는 행만 보여 주고 세기, `404` 하나 | 정지, 상한, 대상 |
| 목록은 N+1 없이 한 스냅숏 | 일괄 조회 셋, `REPEATABLE READ` 읽기 트랜잭션 | 조회 횟수, 항목 |
| 서명은 트랜잭션 밖 | 읽기 빈을 나눔, `ProfileImages`의 실행 시 검사 | 이미지 |
| DB 함수는 세션의 search_path·임시 표에 기대지 않는다 | `SET search_path` 고정, `TG_TABLE_SCHEMA` 한정 | 삽입 가드·탈퇴 파기의 임시 표 경우 |
| 저장 사실은 본인만 안다 | 조회 경로는 `/me` 하나, 로그는 경로 패턴 | 본인만, 운영 관측 |
| 인덱스 없이 지우지 않는다 | 두 인덱스 | 인덱스(`enable_seqscan = off`의 `EXPLAIN`) |

## 외부 API 검토

public-api-scout를 생략했다. 관심 아티스트는 우리 DB의 회원 사이 관계라 외부 데이터나 서비스가 필요 없다.

## Consequences

- EVENT_PARTNER의 관심 아티스트가 기기와 브라우저를 바꿔도 남는다. 브라우저에 저장했던 값은 사라진다(옮기지 않음).
- `users`에 탈퇴 트리거가 하나 더 생긴다(V11·V25·V29·V31). 탈퇴 UPDATE가 문장 두 개를 더 실행한다.
- 받아들인 위험:
  - 같은 아티스트의 저장과 해제가 겹치면 해제가 `204`여도 저장이 남을 수 있다(09 §5와 같다). 화면이 순서를 지킨다.
  - 정지가 풀리면 보이는 저장이 100명을 넘을 수 있다. 목록은 모두 보여 주고 새 저장만 막는다.
  - 상한은 API만 지킨다. 운영자 SQL은 넘을 수 있다.
  - 정지된 EVENT_PARTNER도 만료 전 토큰(최대 30분)으로 자기 목록을 볼 수 있다(01·09와 같다).
  - 화면이 집합을 만들 때 항목 전체(최대 100개, Trust Profile 포함)를 받는다. 추천 응답과 비슷한 크기다. ID만 주는 경로는 두지 않았다(Excluded).
  - 목록을 넘기는 사이 저장·해제가 있으면 한 항목이 겹치거나 빠질 수 있다(00 §5의 offset 성질).
  - 숨은 저장은 다른 기기에서 API로 지울 수 없다(`artistId`를 모름). 처리방침 창구와 운영 절차로 지운다(넘기는 것). 정지 사실을 감추는 대가다.
  - 배포 nginx 접근 로그에 저장·해제 대상 UUID가 남는다(계정 식별자는 없음). logging/00 Decision 7 경계를 따라 받아들인다(2026-12-11 사용자 결정). 가림 여부와 보관 기간은 실사용자 공개 전에 NSU-244가 정한다.

## 넘기는 것

| 대상 | 넘기는 내용 |
|---|---|
| NSU-167(강석윤 님) | authentication/02 D4 표에 "관심 아티스트: 계정 상태 트리거(saved_artists/00 D11)" 행 추가. 탈퇴 절차가 할 일은 없다. 요청 문안은 지휘 세션이 올린다. 이 PR은 authentication/02를 고치지 않는다 |
| SSOT | `SEARCH-163` 관심 아티스트(v1.33 초안), `EVT-041`·`MVP-125` 항목. 문안은 지휘 세션이 올린다 |
| 용어집(CONTEXT) | "관심 아티스트(Saved Artist): EVENT_PARTNER가 나중에 다시 비교하려고 저장해 둔 Artist. 저장한 EVENT_PARTNER만 본다. Artist와 다른 회원은 알 수 없고 추천·Eligibility에 쓰지 않는다. _Avoid_: 즐겨찾기, 찜, 북마크(기능 이름으로), 관심 목록" |
| NSU-165·NSU-133(처리방침) | 처리 항목 표에 "관심 아티스트 목록(저장한 EVENT_PARTNER, 아티스트, 저장 시각) / 관심 아티스트 다시 보기 / 해제하거나 탈퇴하면 바로 지웁니다. 그 전에는 <초기화 날짜>까지" 행을 더하고, 브라우저 저장 항목에서 관심 아티스트를 뺀다 |
| 이성범 님(프론트) | 연결 요청(계약 18 §9): 엔드포인트, 응답 모양, 화면 id와 `artistId`의 차이, 집합 만들기, 오류, 처리방침 문구(`signup-terms.js` 300행과 처리 항목 표) |
| 운영 절차(강석윤 님 영역 `docs/runbook/`, 지휘 세션이 전함) | 숨은 저장 삭제 요구: EVENT_PARTNER가 처리방침 창구로 관심 아티스트 삭제를 요구하면 본인 확인 뒤 `WITH locked AS (SELECT event_partner_id, artist_id FROM saved_artists WHERE event_partner_id = :id ORDER BY event_partner_id, artist_id FOR UPDATE) DELETE FROM saved_artists s USING locked l WHERE s.event_partner_id = l.event_partner_id AND s.artist_id = l.artist_id` 한 문장으로 지운다. 대상 행을 탈퇴 트리거(D11-2)와 같은 순서로 잠그고, 잠근 키만 지운다. 잠근 뒤 커밋된 새 저장은 지우지 않으므로 다시 조회하며 다른 순서로 잠그지 않는다. 일부만 지울 때도 같은 모양으로 범위만 좁힌다(설계 리뷰 2·3회차). 응답에 정지 여부를 적지 않는다(계약 18 §4) |
| NSU-244(후속 이슈) | 배포 nginx 접근 로그(`nsu_access`의 `$uri`)에 저장·해제 대상 UUID가 남는 것을 이 PR에서는 그대로 둔다(2026-12-11 사용자 결정, logging/00 Decision 7 경계). 실사용자 공개 전에 NSU-244가 접근 로그의 ID 경로 전체 가림 여부와 보관 기간을 함께 정한다. 가리기로 하면 정상·오류 요청 모두 nginx 로그에 UUID가 없는 것을 배포 수용 기준으로 둔다 |
| 강석윤 님(시연 문서) | [demo_environment/00](../demo_environment/00_demo_signup_screen_and_notices.md)의 같은 처리방침 문구(212행, 409행). 지휘 세션이 전한다 |

## 머지 직전 할 일

| # | 할 일 | 상태 |
|---|---|---|
| 1 | 마이그레이션 번호는 V31이다. 2026-12-11 지휘 세션이 머지 순서를 바꿔 이 PR이 NSU-234(#420)보다 먼저 머지되고, NSU-234의 마이그레이션은 V34로 옮긴다. V30은 비워 둔다. Flyway는 번호 사이 빈칸을 허용하고, V34는 V31보다 커서 낮은 새 번호 문제도 없다 | 정함(2026-12-11) |
| 2 | 계약 번호는 18이다. 17은 NSU-234 몫이라 그 PR이 머지될 때까지 비어 있다 | 정함(2026-12-11) |
| 3 | `OpenApiDocsIntegrationTest`의 operation 수를 병합 기준 + 3으로 맞춘다 | 구현·머지 때 |
| 4 | 00 §10.1 태그 목록에 `관심 아티스트`를 더한다(공유 파일, 줄 추가만) | 머지 직전 |
| 5 | `RequestBudget`·설정·테스트 고정값을 다른 PR도 고치면 늦게 머지하는 쪽이 모든 상수를 남긴다 | 머지 때 확인 |
| 6 | PR 특이사항: 탈퇴 파기 트리거(D4 예외), `users` 표에 트리거 추가, `ErrorCode`·`SecurityConfig`(다른 사람 파일) | PR 때 |
| 7 | [user_request_limit/00](../user_request_limit/00_per_account_request_limits.md) 표와 5번에 `SAVED_ARTIST` | 함(설계 커밋) |

## Excluded

| 뺀 것 | 이유 |
|---|---|
| 메모, 태그, 폴더 | 화면과 요구사항에 없다. 필요하면 `PUT` 본문으로 더한다 |
| 정렬·필터 선택 | 100명 안의 목록이고 화면에 없다 |
| 아티스트에게 저장 사실·저장 수 알림, 순위 | D6 |
| 공유 | 요구사항이 없고 관심 정보를 남에게 보인다 |
| 여러 명 한 번에 저장·해제, 전체 해제 | 화면은 하나씩 바꾼다. 해제는 100번 안에 끝난다 |
| 순서 바꾸기 | 화면에 없다 |
| cursor 페이지 | D3-1 |
| 브라우저 값 옮기기 | D2 |
| 한 명만 묻는 조회, 추천 응답의 `isSaved` | 목록으로 집합을 만든다. 저장된 추천 응답(02)에 요청자마다 다른 값을 섞지 않는다 |
| ID만 주는 목록 | 집합은 항목 전체(최대 100개)로 만든다. 크기는 추천 응답 수준이다 |
| 대표 곡 | 서버에 "대표 곡" 개념이 없다 |
| 멱등 키(`Idempotency-Key`) | `PUT`·`DELETE`가 멱등이다 |
| 정지할 때 행 삭제 | D5 |
| DB 상한 트리거 | D7 |
| ARTIST의 관심 아티스트 | D1 |
| 해제의 EVENT_PARTNER별 잠금 | D10 |

## Reused

| 재사용 | 쓰는 곳 |
|---|---|
| `AccountWriteAccess.requireActive` | 저장의 호출자 계정 상태 확인(`FOR SHARE`) |
| `ArtistReadAccess.parseArtistId` | `400 INVALID_ARTIST_ID` |
| `ArtistProfiles.findByArtistIds` | 카드의 프로필 값 |
| `TrustProfileQueryService.findByArtistIds` | `trustProfile` |
| `ProfileImages.ofArtists` | 이미지 주소 |
| `PageResponse` | 목록 응답 |
| `MyEventController`의 `page`·`size` 검사 | 쿼리 검증(정수가 아니어도 `VALIDATION_ERROR`) |
| `UserRequestLimit`·`RequestBudget` | 요청 한도 |
| `DemoWriteFilter` | 시연 쓰기 차단(바꾸지 않음) |
| V29의 트리거 모양, V11·V13의 삽입 가드와 소유자 고정 | V31 |
| `StatementCountingConfiguration` | N+1 테스트 |

재사용하지 않은 것:

- `ArtistWriteAccess.require`: 호출자 본인의 쓰기 권한을 보는 메서드라 `403 ACCESS_DENIED`를 던진다. 저장 대상 확인은 `404`여야 한다(D10).
- `ArtistReadAccess.require`: 열람용이라 행을 잠그지 않는다. 저장은 탈퇴·정지와 순서를 정하려고 `FOR SHARE`가 필요하다.

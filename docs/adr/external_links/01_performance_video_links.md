# ADR: 공연 영상 링크 저장과 열람

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-10** (NSU-234 설계 세션 design-nsu-234, 김동엽). Linear priority가 Medium이라 설계 후보 경쟁(architect)은 생략했다. 3번(재생 방식)은 약관과 사용자 결정([external_links/00](./00_external_account_links.md) 1번)에 닿아 지휘 세션을 거쳐 사용자가 정했다(2026-12-10). 나머지는 근거 문서와 아래 비교표로 이 세션이 정했다(2026-11-16 사용자 기준 "사용자 경험 우선, 차이가 없으면 권장안")
- 관련: [17 공연 영상 링크 API](../../api/17_performance_video_links.md), [external_links/00](./00_external_account_links.md) 1·2·14번, [11 공연 가능 일정 API](../../api/11_artist_schedules.md), [09 아티스트 프로필 API](../../api/09_artist_profile.md) §4.2, [user_request_limit/00](../user_request_limit/00_per_account_request_limits.md), [profile_image/00](../profile_image/00_profile_image_api.md) D9, [authentication/02](../authentication/02_account_withdrawal.md) D4, [runbook external_account_takedown](../../runbook/external_account_takedown.md)
- 요구사항: SSOT v1.17.1(최종 승인) `ART-027`(Artist Profile의 "외부 Portfolio", 관리 주체 `ACTIVE` ARTIST. 공연 영상 링크를 이 항목의 하나로 본다. SSOT에 적는 요청은 "남은 일"), `EVT-041`(EVENT_PARTNER의 Artist Profile 열람), `SEC-120`(개인정보 최소화). SSOT v1.22 초안(팀 확인 전) ④(외부 플랫폼 정보는 화면 표시 전용, 분석·추천·AI 입력에 쓰지 않음)
- 이슈: NSU-234(GitHub #403). 뒤 이슈: NSU-167(탈퇴), NSU-165(처리방침), NSU-173(다른 ARTIST·비로그인 공개), NSU-239(재생기 후속, 3번)

---

## Decision

ARTIST가 YouTube·Vimeo에 올린 자기 공연 영상의 주소를 서버에 저장하고, 본인과 EVENT_PARTNER가 그 목록을 본다. 서버는 주소에서 플랫폼과 영상 ID를 뽑아 저장하고, 외부 서비스를 부르지 않는다. 화면은 원래 사이트로 가는 링크만 보여 준다.

| # | 정한 것 | 결정 | 정한 사람 |
|---|---|---|---|
| 1 | 이름과 자리 | 도메인 이름은 "공연 영상 링크"(performance video link)다. 경로는 `performance-video-links`, 표는 `performance_video_links`, 패키지는 `com.nsu.capstone.artist.performancevideo` 하나다. Scalar 태그는 `공연 영상 링크`다. ADR은 external_links/00 1번이 후속으로 남긴 일이라 이 폴더에 잇는다 | 설계 세션 |
| 2 | 보는 사람과 경로 | 본인 ARTIST와 EVENT_PARTNER가 본다. 조회는 `GET /api/v1/artists/{artistId}/performance-video-links` 하나이고 본인도 이 경로로 읽는다(09 §4.2의 `ArtistReadAccess`). 추가는 `POST /api/v1/me/performance-video-links`, 삭제는 `DELETE /api/v1/me/performance-video-links/{performanceVideoLinkId}`다. 수정·순서 바꾸기·페이지네이션은 없다 | 설계 세션 |
| 3 | 재생 방식 | 모든 화면에서 원래 사이트로 가는 링크만 둔다. 마이페이지 "공연 영상"의 재생기(iframe)도 걷어낸다. 재생기와 어린이용(Made for Kids) 조회는 후속 이슈 NSU-239다. 응답은 나중에 어린이용 여부 필드를 더해도 깨지지 않게 둔다 | 사용자(2026-12-10, 지휘 세션 경유) |
| 4 | 저장 모양 | 플랫폼(`YOUTUBE`·`VIMEO`), 영상 ID, Vimeo 해시(선택), 제목(1~60자), 추가 시각을 저장한다. 사용자가 보낸 원래 주소는 저장하지 않는다. 응답의 `url`은 서버가 저장 값으로 만든 정규 주소다 | 설계 세션 |
| 5 | 주소 해석 | 화면 `parseVideoUrl`과 같은 호스트·경로·ID 규칙으로 서버가 다시 해석한다. 서버는 RFC 3986(`java.net.URI`)으로 읽어 WHATWG가 고쳐 읽는 비정상 주소를 거절한다. 차이는 계약 17 §2.1에 적는다 | 설계 세션 |
| 6 | 개수 상한과 중복 | 아티스트당 10개다. 같은 영상(플랫폼과 영상 ID가 같음)은 하나다. 중복은 `409 PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS`, 상한 초과는 `409 PERFORMANCE_VIDEO_LINK_LIMIT_EXCEEDED`이고 중복을 먼저 본다. 상한은 아티스트별 advisory 잠금을 잡은 뒤 세는 `BEFORE INSERT` 트리거가 지키고(V13과 같은 방식), 중복은 유일 제약이 지킨다 | 설계 세션 |
| 7 | 탈퇴 파기 | `users.status`가 `WITHDRAWN`이 되는 UPDATE의 같은 트랜잭션에서 DB 트리거가 그 사용자의 행을 지운다. 새 행은 삽입 가드 트리거가 `ACTIVE` ARTIST에게만 받는다. authentication/02 D4의 예외이며 #370 D9·profile_image/00 D9와 같은 기준이다 | 2026-12-11 사용자 결정 |
| 8 | 요청 한도 | 새 묶음 `PERFORMANCE_VIDEO_LINK`(연달아 20건, 30초마다 1건, `MEMORY_FALLBACK`)을 추가·삭제가 함께 쓴다. 조회는 세지 않는다 | 설계 세션 |
| 9 | 외부 호출 | 서버는 YouTube·Vimeo를 부르지 않는다. 제목은 아티스트가 쓰고, 영상이 실제로 있는지 확인하지 않는다. 그래서 YouTube API Data가 생기지 않고 external_links/00 14번의 30일 보관 제한이 걸리지 않는다 | 설계 세션 |
| 10 | 표시 전용 | 공연 영상 링크는 화면에 보여 주기만 한다. 추천·Trust Profile·AI 입력에 쓰지 않는다. 모듈 밖 운영 코드가 이 패키지나 표를 쓰면 실패하는 소스 스캔 테스트로 강제한다 | 설계 세션(SSOT v1.22 ④를 이 기능에 적용) |
| 11 | 신고 처리 | 신고 API를 두지 않고 운영자가 runbook으로 행을 지운다(external_links/00 2번과 같다). 사유 코드와 감사 표는 두지 않고, 처리 기록은 runbook의 접수 기록에 남긴다. 지울 대상(플랫폼, 영상 ID, 사칭이면 대상 아티스트)만 표 복원에서 빼려고 DB에 35일 기록하고, 같은 트랜잭션에서 그 기록의 조건으로 지운다(15번). 사칭 대상을 24시간 안에 특정하지 못하면 그 영상의 줄을 모두 지운다 | 설계 세션. 사칭 대상 불명 처리는 2026-12-11 사용자 결정, 신고 처리 기록은 2026-12-12 사용자 결정. 기록과 삭제를 한 SQL로 묶은 것은 PR #420 재리뷰 지적(2026-12-12) |
| 12 | 쓰기 공통 | 추가는 `ACTIVE` ARTIST만, 삭제는 계정 상태와 관계없다. 다른 아티스트의 링크 ID 삭제는 `204`(아무것도 지우지 않음)다. 시연 서버 차단, 본문 64KiB 상한, `lock_timeout` 3초 → `503 PERFORMANCE_VIDEO_LINK_BUSY`는 09·11과 같다 | 설계 세션 |
| 13 | 로그와 개인정보 | 제목과 주소(영상 ID 포함)는 로그에 남기지 않는다. 처리방침(NSU-165) 수집 항목에 "공연 영상 링크(플랫폼, 영상 ID, 제목), 보관: 회원이 지우거나 탈퇴할 때까지"를 더해 달라고 요청한다 | 설계 세션 |
| 14 | API 문서 | 세 동작을 태그 `공연 영상 링크`로 묶고 `@ApiResponse`로 오류 응답을 문서화한다. `OpenApiDocsIntegrationTest`의 경로 수와 태그 대응에 더한다 | 설계 세션 |
| 15 | 지운 링크 기록 | 행이 지워질 때마다(본인 삭제, 신고 삭제, 탈퇴 트리거, 운영자 SQL) `AFTER DELETE` 트리거가 그 링크의 `id`, 소유 아티스트, 플랫폼·영상 ID, 지운 시각을 `performance_video_link_deletions`에 남긴다. 앱의 삭제가 0행이고 그 `id`의 행이 표에 없으면(사고로 행이 사라진 동안의 삭제) 앱이 같은 트랜잭션에서 그 `id`와 요청한 아티스트를 기록한다. runbook의 신고 처리는 지울 대상(플랫폼, 영상 ID, 사칭이면 대상 아티스트)을 `performance_video_link_takedowns`에 기록하고, 같은 트랜잭션에서 그 기록의 조건으로 지운다. 이 표만 백업에서 되돌릴 때 지운 링크 기록과 `id`·아티스트가 모두 같은 행, 같은 아티스트가 그 행을 추가한 뒤 같은 영상을 지운 기록이 있는 행, 신고 처리 기록에 맞고 그 기록 이전에 추가된 행은 옮기지 않는다. 그래서 백업 뒤에 지운 링크가 되살아나지 않고, 다른 아티스트의 삭제 요청은 복원 결과를 바꾸지 못한다(계약 17 §6 보관 기준). 지운 링크 기록은 제목을 담지 않는다. 두 기록 모두 35일이 지나면 지운다. 이 표만 되돌리는 복원은 34일 안의 백업으로만 하고(기록 시각과 커밋 사이의 여유 하루), 표 잠금 뒤 현재 시각으로 다시 확인한다 | 설계 세션(PR #420 리뷰 지적 3회). 신고 처리 기록은 2026-12-12 사용자 결정. 지운 링크 기록의 플랫폼·영상 ID는 2026-12-12 지휘 결정(PR #420 Codex 지적) |

### 범위 밖

재생기와 어린이용 조회(3번, NSU-239), 다른 ARTIST·비로그인 공개(NSU-173), 영상 파일 업로드, 썸네일·플랫폼 제목 가져오기(9번), 제목 수정과 순서 바꾸기(2번), 브라우저에 남은 옛 목록 옮기기(Excluded), 신고 API·관리자 화면(11번), 탈퇴 기능 자체(NSU-167), 처리방침 문구(NSU-165).

## Context

마이페이지 "작업물" 탭에는 "공연 영상" 기능이 이미 있다(`frontend/src/features/my-page/components/video-links.jsx`). 아티스트가 YouTube·Vimeo 주소와 제목을 넣으면 화면이 주소를 해석해(`video-link.js`의 `parseVideoUrl`) 브라우저 저장소(`profile.videos`)에만 둔다. 다른 기기와 EVENT_PARTNER는 볼 수 없다. 재생 버튼을 누르면 `youtube-nocookie.com`·`player.vimeo.com` 재생기(iframe)를 띄운다.

NSU-37(외부 계정 연결)은 이 기능을 서버로 옮기는 일을 범위 밖으로 두었다(external_links/00 Excluded). 같은 ADR 1번은 사용자 결정으로 "바깥 링크만. 우리 화면 안에 재생기(iframe)를 넣지 않는다. 기존 마이페이지 '공연 영상'은 바꾸지 않고 후속으로 둔다"고 정했다. NSU-234가 그 후속이다.

이 기능은 외부 계정 연결의 "작업물"(06, `external_account_works`)과 다르다.

| | 공연 영상 링크(이 ADR) | 외부 계정 작업물(06) |
|---|---|---|
| 들어오는 길 | 아티스트가 주소를 직접 넣는다 | 연결한 YouTube 채널의 공개 영상 목록에서 고른다 |
| 플랫폼 | YouTube, Vimeo | YouTube |
| 서버의 외부 호출 | 없음 | YouTube Data API(목록·표시 정보) |
| 제목 | 아티스트가 쓴다 | 표시할 때 YouTube에서 받는다(저장 안 함) |
| 채널 제어권 확인 | 없음(남의 영상도 넣을 수 있다) | OAuth로 확인 |

설계 전에 정해지지 않은 것은 다음과 같았다.

- 보는 사람과 재생 방식. SSOT `ART-027`은 "외부 Portfolio"를 Artist Profile 항목으로 두고, `EVT-041`은 EVENT_PARTNER가 Artist Profile을 본다고 한다. 재생 방식은 1번 결정과 YouTube 정책에 걸린다.
- 동시 추가에서도 10개를 지키는 장치, 탈퇴할 때 파기 방식, 요청 한도 묶음.
- 서버가 플랫폼을 불러 제목·존재를 확인할지.

## Rationale

비교표의 관점은 정확성, 보안, 성능, 메모리, 확장성, 운영 부담, 사용자 경험, 구현량이다. 약관이 걸리는 결정은 "법·약관" 행을 더한다. 차이가 없는 관점도 행을 남긴다.

### 1. 이름과 자리

- "작업물"은 외부 계정에서 고른 영상(06)의 이름이라 쓰지 않는다. 화면 제목이 "공연 영상"이고 저장하는 것이 영상 파일이 아니라 링크라서 "공연 영상 링크"로 정했다. 용어집에 이 항목이 있다.
- 폴더는 external_links를 잇는다. 1번(재생기 없음)과 2번(운영자 삭제)을 그대로 이어받는 후속 결정이기 때문이다.
- 패키지는 `artist.schedule`·`artist.profile`처럼 `artist` 아래 하나다. 다른 모듈에 여는 타입은 없다(10번).

### 2. 보는 사람과 경로

보는 사람은 SSOT `ART-027`·`EVT-041`이 정한다(본인 관리, EVENT_PARTNER 열람). 다른 ARTIST·비로그인 공개는 09와 같이 NSU-173으로 둔다. 남은 선택은 본인 조회 경로를 따로 둘지였다.

| 관점 | 가. 열람 경로 하나를 본인도 씀 (채택) | 나. `GET /me/performance-video-links`를 따로 둠 |
|---|---|---|
| 정확성 | 차이 없음 | 차이 없음 |
| 보안 | 접근 규칙이 `ArtistReadAccess` 하나다(09·06과 같은 검증된 규칙) | 경로가 둘이라 접근 테스트가 두 벌이다 |
| 성능 | 차이 없음(본인은 `users` 조회 없이 통과한다) | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 문서·Scalar 경로가 하나 적다 | 경로 하나 더 |
| 사용자 경험 | 차이 없음. 화면은 자기 `artistId`를 이미 안다(외부 계정 목록도 같은 방식) | 차이 없음 |
| 구현량 | 컨트롤러 메서드 3개 | 4개 |

수정(`PATCH`)과 순서 바꾸기는 화면에 없다. 제목을 고치려면 지우고 다시 넣는다. 많아야 10개라 페이지네이션은 두지 않는다(00 §5).

### 3. 재생 방식 (2026-12-10 사용자 결정)

모든 화면에서 원래 사이트로 가는 링크만 둔다. 마이페이지 "공연 영상"의 재생기도 걷어낸다. 사용자가 든 이유는 "새 탭으로 넘어가는 것은 MVP까지는 감수한다(큰 불편함이 아님)"이다. 재생기(어린이용 조회 포함)는 후속 이슈 NSU-239로 낸다.

근거 문서(2026-12-10 확인):

- YouTube API Services Developer Policies(https://developers.google.com/youtube/terms/developer-policies) III.E.4.j: "API Clients must look up the Made For Kids status of each YouTube video that it embeds on its site or app." "For each video that is designated Made For Kids, API Clients must turn off tracking". 조회 방법은 이 조항이 가리키는 안내서에 있다. 조항 자체는 API 이름을 적지 않는다.
- 안내서 "Made for Kids status"(https://developers.google.com/youtube/data/guides/made_for_kids_status): "Using the YouTube Data API Service, call the videos.list endpoint". `part`에 `status`를 넣고 `status.madeForKids`를 읽는다.
- YouTube 도움말 "Embed videos & playlists"(https://support.google.com/youtube/answer/171780): "The YouTube API Terms of Service and Developer Policies apply to all access and use of the YouTube embedded player." 키 없이 넣는 iframe을 빼는 문장은 없다. 정책 문서의 "API Client" 정의는 재생기를 이름으로 적지 않는다. 그래서 "단순 iframe도 III.E.4.j 대상"이라는 판단은 이 도움말 문장에 기댄다.
- 같은 도움말은 개인 정보 보호 강화 모드(`youtube-nocookie.com`)를 적지만, 그것이 III.E.4.j의 추적 끄기를 대신한다는 문장은 없다.
- external_links/00 1번(사용자 결정)과 SSOT v1.22 ⑤(초안, 외부 계정에서 고른 영상)도 재생기를 두지 않는다.
- Vimeo 임베드 규칙은 확인하지 않았다.

| 관점 | 가. 모든 화면 링크만 (채택) | 나. 마이페이지만 재생기 | 다. 재생기 + 어린이용 조회 | 라. 재생기, 조회 없음 |
|---|---|---|---|---|
| 정확성 | 지워진 영상은 원래 사이트에서 "없음"으로 보인다 | 가와 같다(본인 화면은 재생기 안 오류) | 조회 값이 최대 30일 늦을 수 있다 | 재생기 안 오류로 보인다 |
| 보안 | 외부 스크립트를 넣지 않는다 | 마이페이지에 iframe(CSP `frame-src` 관리) | 나 + 서버의 Google API 키 | 나와 같다, 모든 화면 |
| 법·약관 | III.E.4.j 대상이 아니다 | 마이페이지가 III.E.4.j를 지키지 않은 채 남는다 | 지킨다. API Data 30일 갱신·삭제 의무가 생긴다 | 모든 화면에서 III.E.4.j를 지키지 않는다 |
| 성능 | 더 불러오는 것이 없다 | 누를 때 재생기 1~2MB | 추가할 때 Google 호출 1번(수백 ms, 장애 처리 필요) + 재생기 | 재생기 1~2MB |
| 메모리 | 차이 없음 | 재생기를 연 탭이 수십 MB를 더 쓴다 | 나와 같다 | 나와 같다 |
| 확장성 | 차이 없음 | 차이 없음 | 하루 할당량 10,000 units를 외부 계정 기능과 나눠 쓴다 | 차이 없음 |
| 운영 부담 | 없음 | 공개 전 약관 점검에서 다시 걸린다 | 30일 재조회 작업, 키 교체, 할당량 감시 | 약관 위반 신고·차단 위험 |
| 사용자 경험 | 새 탭으로 넘어간다 | 본인은 바로 보고, EVENT_PARTNER는 새 탭 | 모든 화면에서 바로 본다 | 다와 같다 |
| 구현량 | 서버 변경 없음, 화면 iframe 제거 | 서버 변경 없음, 화면별 분기 | 서버 외부 연동·작업·테스트(이 PR 범위의 약 2배) | 서버 변경 없음 |

NSU-239가 3번의 "다" 방식을 고르면 응답에 어린이용 여부 필드를 더한다. 계약 17 §3은 응답에 필드가 더해질 수 있고 화면이 모르는 필드를 무시한다고 적는다. 기존 필드(`platform`, `videoId`, `vimeoHash`, `url`)는 그대로라 깨지지 않는다.

### 4. 저장 모양

| 관점 | 가. 플랫폼·ID·해시만 저장, 정규 주소는 서버가 만듦 (채택) | 나. 원래 주소도 저장해 그대로 돌려줌 |
|---|---|---|
| 정확성 | `youtu.be/ID`와 `watch?v=ID`를 같은 영상으로 본다(중복 판정이 ID로 정확하다) | 중복 판정에 ID를 따로 저장해야 한다. 응답 주소가 사용자마다 다른 모양이다 |
| 보안 | 응답 `url`의 호스트가 `www.youtube.com`·`vimeo.com` 둘로 고정된다. 사용자 문자열을 링크로 내보내지 않는다 | 사용자 문자열이 링크가 된다. 화면이 `javascript:`·다른 호스트를 한 번 더 막아야 한다 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 행이 수십 바이트다 | 행마다 주소 최대 2KB |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | runbook이 영상 ID로 바로 찾는다 | 주소 모양이 제각각이라 ID 칸이 없으면 찾기 어렵다 |
| 사용자 경험 | 공유 주소의 시작 시각(`t`)·추적 쿼리(`si`)가 빠진다. 지금 화면도 ID만 쓰므로 바뀌는 것은 없다 | 시작 시각이 남는다 |
| 개인정보 | 추적 쿼리(`si`: 공유한 사람 식별)를 저장하지 않는다 | 추적 쿼리를 저장하고 EVENT_PARTNER에게 보여 준다 |
| 구현량 | 정규 주소 함수 하나 | 저장 칸 하나 |

제목은 화면과 같이 60자다. 서버는 다른 사용자 입력 문자열(05 §2)처럼 코드포인트로 센다. 화면의 `maxLength`(UTF-16)가 더 엄격해서 화면에서 넣은 제목은 서버에서 거절되지 않는다.

### 5. 주소 해석

서버가 다시 해석하는 이유는 서버가 신뢰 경계이기 때문이다. 화면 검사만 믿으면 다른 클라이언트가 아무 문자열이나 저장할 수 있다.

| 관점 | 가. RFC 3986(`java.net.URI`) + 화면과 같은 호스트·ID 규칙 (채택) | 나. WHATWG URL 구현을 서버에 들여옴 |
|---|---|---|
| 정확성 | 공유 버튼·주소창에서 복사한 주소는 화면과 결과가 같다. 빗금 없는 `https:youtu.be/ID`, 역슬래시, 주소 안의 탭·줄바꿈, 전각 호스트는 화면은 받고 서버는 거절한다 | 화면과 결과가 모든 입력에서 같다 |
| 보안 | 표준 라이브러리다. 결과는 ID 정규식으로 다시 좁힌다 | 새 의존성(공급망)이 생긴다 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 차이를 계약에 적고 테스트로 묶는다 | 의존성 갱신 |
| 사용자 경험 | 차이 나는 주소는 `400 PERFORMANCE_VIDEO_LINK_URL_INVALID`이고 화면의 주소 오류 문구가 뜬다. 정상 경로로 만들어지지 않는 주소라 겪기 어렵다 | 차이 없음 |
| 구현량 | 해석 함수 하나와 단위 테스트 | 라이브러리 연동 |

세부 규칙:

- 경로 조각은 퍼센트 인코딩을 풀지 않는다(`URI.getRawPath()`). 화면의 `URL.pathname`도 풀지 않는다. 쿼리 `v`·`h`는 화면의 `searchParams.get`처럼 첫 값을 풀어서 본다.
- 경로에 점 조각(`.`, `..`과 그 퍼센트 인코딩, 대소문자 무시)이 있으면 거절한다. 화면은 이 조각을 정리해 다른 ID를 읽으므로, 서버가 그대로 나누면 화면과 다른 영상을 저장한다(PR #420 대체 리뷰 지적).
- ID 정규식은 전체 일치(`Matcher.matches()`)로 본다. Java의 `$`는 끝 줄바꿈 앞에서도 맞기 때문이다. DB `CHECK`가 한 번 더 막는다.
- 화면의 `\w`는 ASCII 영문자·숫자·`_`다. 서버와 DB는 `\w` 대신 이 집합을 `[A-Za-z0-9_]`로 적는다(YouTube ID는 여기에 `-`를 더한 `[A-Za-z0-9_-]`). 정규식 엔진마다 `\w`의 범위가 달라질 수 있기 때문이다.
- 주소는 앞뒤 공백을 지운 뒤 2,048자까지 해석한다. 화면에 길이 제한이 없어 서버가 정한다. 영상 주소에 필요한 길이보다 넉넉하고, 본문 64KiB 상한 안이다.

### 6. 개수 상한과 중복

상한 10개는 화면(`MAX_VIDEOS`)과 같다. 모든 작성 경로에 같은 상한이 걸려야 목록 응답 크기가 묶이고 페이지네이션 없이 갈 수 있다.

| 관점 | 가. 아티스트별 advisory 잠금 + `BEFORE INSERT` 트리거가 셈 (채택) | 나. 앱이 `users` 행을 `FOR UPDATE`로 잡고 셈 | 다. 잠금 없이 앱이 셈 |
|---|---|---|---|
| 정확성 | 동시 추가에도 10개를 넘지 않는다. 운영자 SQL도 막는다 | API는 지키지만 운영자 SQL은 막지 못한다 | 동시 추가 두 개가 9개에서 모두 통과해 11개가 된다 |
| 보안 | 차이 없음 | 차이 없음 | 상한을 넘는 행을 만들 수 있다 |
| 성능 | 같은 아티스트의 추가만 줄을 선다. 잠금 대기는 3초 상한 | 프로필 저장·계정 작업까지 같은 줄에 선다 | 대기 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 아티스트끼리는 서로 기다리지 않는다 | 가와 같다 | 가와 같다 |
| 운영 부담 | V13과 같은 장치라 읽는 법이 같다. `READ COMMITTED` 밖의 추가는 트리거가 거절한다 | 작성 경로마다 잠금을 기억해야 한다 | 상한이 깨진 행을 손으로 정리한다 |
| 사용자 경험 | 차이 없음(정상 사용에서는 대기가 없다) | 프로필 저장이 드물게 늦어진다 | 차이 없음 |
| 구현량 | 트리거 함수 하나(V13을 본뜬다) | 앱 코드 | 가장 적다 |

중복 처리:

| 관점 | 가. `409 PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS` (채택) | 나. 이미 있는 행을 `200`으로 돌려줌(멱등) |
|---|---|---|
| 정확성 | 보낸 제목이 저장되지 않았다는 것을 알 수 있다 | 다른 제목을 보내도 성공처럼 보인다 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 지금 화면처럼 "이미 등록한 영상이에요."를 보여 준다. 응답을 못 받고 다시 보낸 경우도 이 응답과 목록 다시 읽기로 결과를 안다 | 화면이 중복을 알리지 못한다 |
| 구현량 | 차이 없음 | 상태 코드 분기 |

- 중복을 상한보다 먼저 본다. 10번째 추가의 응답을 받지 못해 다시 보낸 요청이 "상한 초과"가 아니라 "이미 등록함"을 받아야 화면이 앞 요청의 성공을 알 수 있다.
- Vimeo 해시만 다른 주소는 같은 영상이다. 해시는 일부 공개 영상의 열람 키일 뿐 다른 영상을 가리키지 않는다.
- 다른 아티스트가 같은 영상을 넣는 것은 막지 않는다. 합동 공연처럼 여러 아티스트가 같은 영상에 나올 수 있다.
- 멱등 키는 두지 않는다. 다시 보낸 추가는 `409`로 끝나고 행이 늘지 않는다(11과 같은 방침).

### 7. 탈퇴 파기

SSOT `AUTH-162`(v1.25 초안) 5항은 탈퇴 처리 안에서 DB의 개인정보를 즉시 파기하게 한다. authentication/02 D4(강석윤 님, Proposed)는 "DB 트리거는 V11만, 나머지는 탈퇴 절차 코드가 지운다"이다. 그 뒤 #370 D9(재생 기록)와 profile_image/00 D9(H2, 2026-12-08 사용자 결정)가 "잠금 순서·보존 조건·삭제 순서가 없는 표"는 트리거로 지우는 예외를 두었다.

| 관점 | 가. 계정 상태 트리거 (채택) | 나. 탈퇴 절차 코드가 지움(D4 문구) |
|---|---|---|
| 정확성 | 어느 경로로 탈퇴해도(API, 운영자 SQL) 같은 트랜잭션에서 지운다 | 탈퇴 경로마다 삭제를 기억해야 한다 |
| 보안·개인정보 | 파기 누락 경로가 없다 | 운영자 SQL 탈퇴에서 빠질 수 있다 |
| 성능 | 탈퇴 UPDATE에 `DELETE` 한 문장(행 10개 이하, 유일 제약의 색인 사용) | 같다 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | D4의 "V11만 트리거"에 예외가 하나 더 생긴다(#370·#387과 같은 예외). D4 표에 행 추가를 요청한다 | NSU-167 담당이 호출 한 줄을 넣는다. 그 전까지 탈퇴해도 링크가 남는다 |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | 트리거 함수 하나와 테스트 | 공개 삭제 메서드와 NSU-167 쪽 호출 |

- 이 표에는 D4가 절차 코드를 고른 이유(잠금 순서·보존 조건·삭제 순서)가 없다. 보존할 기록이 없고, 다른 표가 이 표를 참조하지 않는다.
- 가를 2026-12-11 사용자 결정으로 확정했다(authentication/02 D4의 예외).
- 강석윤 님이 #370·#387 리뷰에서 트리거 방식에 반대하면 이 결정도 다시 정한다.
- 정지(`SUSPENDED`)는 지우지 않는다(`AUTH-162` 5항).
- 삽입 가드가 함께 있어야 "탈퇴한 사용자의 행이 남지 않는다"가 성립한다. 추가가 `users` 행을 `FOR SHARE`로 잡고, 탈퇴 UPDATE는 그 잠금을 기다린 뒤 트리거로 커밋된 행을 지운다. 계약 17 §5.3에 순서별 결과가 있다.

### 8. 요청 한도

| 관점 | 가. 새 묶음 `PERFORMANCE_VIDEO_LINK` 20건/30초 (채택) | 나. `PROFILE` 묶음을 함께 씀 | 다. `ARTIST_SCHEDULE` 묶음을 함께 씀 | 라. 한도 없음 |
|---|---|---|---|---|
| 정확성 | 기능마다 따로 센다 | 영상 10개를 넣으면 프로필 저장이 한동안 `429`다 | 일정 입력과 영상 입력이 서로 막는다 | 차이 없음 |
| 보안 | 추가·삭제 반복으로 DB 쓰기를 쏟는 것을 막는다 | 가와 같다 | 가와 같다 | 막지 못한다 |
| 성능 | 한 아티스트의 쓰기가 잠금 대기로 DB 연결을 쥐는 수를 묶는다 | 가와 같다 | 가와 같다 | 묶지 못한다 |
| 메모리 | Redis 키 하나(장애 때 메모리 버킷 하나) 더 | 차이 없음 | 차이 없음 | 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 설정 줄 2개와 ADR 표 행 | 없음 | 없음 | 없음 |
| 사용자 경험 | 10개를 한 번에 넣고 몇 개를 지워도 걸리지 않는다 | 프로필 저장이 막힌다 | 일정 입력이 막힌다 | 차이 없음 |
| 구현량 | enum 값 하나와 설정 | 가장 적다 | 가장 적다 | 없음 |

- 숫자는 `ARTIST_SCHEDULE`과 같다(연달아 20건, 30초마다 1건). 영상 10개를 한 번에 넣고 일부를 바꿔도 연달아 20건 안에 든다.
- 장애 동작은 `MEMORY_FALLBACK`이다. 외부 비용이 없는 DB 쓰기라 Redis가 멈췄다고 거절할 이유가 없다(user_request_limit/00의 기준).
- 조회는 세지 않는다. 09·06의 열람과 같다.

### 9. 외부 호출

공개 API 검토(`public-api-scout`, public-apis 목록 2026-12-10): YouTube(OAuth)·Vimeo(OAuth) 공식 API, unfurlr(apiKey, 개인 호스팅), Video to Markdown이 나왔다. 두 플랫폼의 oEmbed는 목록에 없다. 외부 서비스의 무료 한도는 확인하지 않았다(채택하지 않아 문서를 읽지 않았다).

| 관점 | 가. 외부 호출 없음 (채택) | 나. oEmbed로 제목·존재 확인 | 다. YouTube Data API로 확인 |
|---|---|---|---|
| 정확성 | 지워진 영상·비공개 영상도 저장된다. 원래 사이트에서 "없음"으로 보인다 | 저장할 때 있는지 안다(그 뒤 지워지는 것은 모른다) | 나와 같고 공개 상태까지 안다 |
| 보안 | 서버가 외부로 나가지 않는다 | 사용자 입력으로 외부 요청을 만든다(정규 주소로만 부르면 SSRF는 없다) | Google API 키를 보관한다 |
| 법·약관 | YouTube API Data가 생기지 않는다(아래) | YouTube oEmbed 응답이 API Data인지 확인하지 않았다 | 받은 값은 API Data라 30일 보관 제한(external_links/00 14번)이 걸린다 |
| 성능 | 추가가 DB 작업만이다 | 추가마다 외부 왕복 수백 ms, 장애 때 시간 초과까지 기다린다 | 나와 같다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 플랫폼의 요청 제한에 걸린다 | 하루 할당량 10,000 units를 외부 계정 기능과 나눠 쓴다 |
| 운영 부담 | 없음 | 외부 장애 감시와 대체 동작 | 키 교체, 할당량 감시, 30일 재조회 |
| 사용자 경험 | 제목을 직접 쓴다(지금 화면과 같다) | 제목을 자동으로 채울 수 있다 | 나와 같다 |
| 구현량 | 없음 | HTTP 클라이언트, 시간 초과·재시도, 가짜 응답 테스트 | 나 + 키 설정 |

- YouTube Developer Policies IV는 API Data를 "YouTube API 서비스를 통해 API Client에 제공된 데이터"로 정의한다. 사용자가 직접 넣은 주소·ID를 API Data로 보는 문장은 없다. 서버가 YouTube API를 부르지 않으면 30일 제한은 걸리지 않는다.
- "서버가 부르지 않는다"는 컴파일된 클래스 검사로 강제한다. 소스 문자열 검사는 `URI.toURL().openStream()`처럼 금지 이름을 남기지 않는 호출을 놓친다(설계 리뷰 지적).
  - 테스트가 공연 영상 링크 패키지의 컴파일된 클래스를 JDK ClassFile API(`java.lang.classfile`, Java 24부터 표준)로 읽어, 참조하는 모든 클래스와 메서드를 모은다.
  - 허용 목록 방식이다. `java.net`에서는 `URI`와 `URISyntaxException`만 쓸 수 있고, `URI.toURL()`은 금지다. `java.net.http`, `java.nio.channels`, `org.springframework.web.client`, `org.springframework.web.reactive`, `okhttp3`, `org.apache.hc` 아래 타입을 참조하면 실패한다.
  - 검사 자체도 검증한다. 테스트 전용 예시 클래스 두 개를 같은 검사에 넣어, `URI`로 주소만 해석하는 클래스는 통과하고 `URI.toURL().openStream()`을 부르는 클래스는 실패하는지 본다.
  - 경계: 리플렉션으로 이름을 문자열로 만들어 부르는 호출은 이 검사가 잡지 못한다. 이 패키지는 리플렉션을 쓰지 않으므로 `java.lang.reflect`와 `Class.forName` 참조도 금지 목록에 넣는다.
- NSU-239가 어린이용 조회(3번 다)를 넣을 때 이 결정을 다시 정한다.

### 10. 표시 전용

SSOT v1.22 ④(초안)는 외부 플랫폼 정보를 화면 표시 전용으로 두고 분석·추천·AI 입력에 쓰지 않게 한다. 공연 영상 링크도 아티스트가 넣은 외부 플랫폼 정보다. 같은 원칙을 적용하고, 문서만이 아니라 테스트로 강제한다(`ExternalAccountDisplayOnlyScanTest`와 같은 방식).

- 스캔 대상: 모듈 밖 `src/main`의 Java·SQL·설정 파일.
- 금지 문자열: 패키지 이름 `artist.performancevideo`, 표 이름 `performance_video_links`.
- 예외: 이 표를 만드는 `V34` 마이그레이션.
- 스캔이 모듈 안 파일에서는 문자열을 찾는지 확인하는 자기 검사 테스트를 둔다(스캔이 아무것도 못 읽어 통과하는 것을 막는다).

### 11. 신고 처리

external_links/00 2번(운영자 직접 삭제, 사용자 결정)을 따른다. 우리는 영상 파일을 갖지 않고 링크만 가진다. 영상 자체가 문제면 플랫폼에 신고하고, 우리 링크는 운영자가 24시간 안에 지운다.

- runbook `external_account_takedown.md`에 "공연 영상 링크" 절을 더한다(찾기, 신고 처리 SQL, 신고 처리 뒤 확인, 알림 문구). 지우기는 신고 처리 SQL 하나다. 신고 처리 기록을 남기고 같은 트랜잭션에서 그 기록의 조건으로 지운다(15번). 링크 ID별 삭제 SQL은 두지 않는다.
- 영상 신고는 찾기 결과가 0줄이어도 신고 처리 SQL을 실행한 뒤에 회신한다. 0줄로 끝내는 분기는 없다. 사고로 행이 사라진 동안의 0줄이 기록 없이 끝나면 표 복원이 그 링크를 되살리기 때문이다(PR #420 재리뷰 지적).
- 사유 코드와 감사 표는 두지 않는다. 외부 계정은 연결·해제 기록이 SSOT `AUDIT-099` 대상이라 감사 표가 있지만, 공연 영상 링크에는 그런 요구사항이 없다. 처리 기록은 runbook 처리 순서 1·7의 접수 기록에 남긴다. 다만 지울 대상(플랫폼, 영상 ID, 사칭이면 대상 아티스트)은 표 복원에서 빼려고 신고 처리 기록 표에 35일 남긴다. 사유, 신고자, 처리한 운영자는 담지 않는다(15번).
- 지운 링크를 다시 거는 것은 막지 않는다(2번과 같다).
- 사칭 신고는 접수할 때 사칭한 아티스트의 프로필 주소를 함께 받고, 그 아티스트의 줄만 지운다. 함께 공연한 아티스트들이 같은 영상을 정당하게 넣을 수 있기 때문이다.
- 사칭 신고인데 접수 뒤 24시간 안에 대상을 특정하지 못하면 그 영상 ID의 줄을 모두 지우고, 지운 줄의 아티스트마다 알린다. 사칭하지 않은 아티스트는 바로 다시 추가할 수 있다. 설계 리뷰 1회차는 "사칭하지 않은 아티스트의 링크까지 지운다"를 지적했지만, 2026-12-11 사용자 결정으로 24시간 원칙(external_links/00 2번)을 우선한다. 외부 계정 runbook의 Spotify 사칭 처리와 같은 기준이다.

### 12. 쓰기 공통

09·11의 규칙을 그대로 따른다. 검사 순서와 이유는 계약 17 §4에 있다.

- 추가만 `ACTIVE`를 본다. 삭제와 조회는 계정 상태를 보지 않는다. 정보주체가 자기 정보를 지우는 것을 막지 않기 위해서다(개인정보보호법 §36).
- 다른 아티스트의 링크 ID 삭제는 `204`다. `404`나 `403`을 주면 남의 링크 ID가 있는지 드러난다.
- 시연 서버 차단은 전역 필터가 한다. 허용 목록에 더할 것은 없다.
- 본문은 전역 64KiB 상한(00 §12)을 받는다.

### 13. 로그와 개인정보

- 제목은 아티스트가 쓴 자유 문자열이고 영상 ID는 개인을 찾는 단서가 될 수 있다. 로그에 남기지 않는다(09 §6과 같은 장치).
- 처리방침 수집 항목은 NSU-165가 쓴다. 이 PR은 문안을 요청만 한다.

### 14. API 문서

- 태그 `공연 영상 링크`를 00 §10.1 목록에 더한다.
- `OpenApiDocsIntegrationTest`: 인증이 필요한 동작 수(`otherApis`)에 3을 더한다(`GET`·`POST`·`DELETE`). `/api/v1/artists/` 아래 경로를 Trust Profile로 묶는 규칙보다 앞에 `performance-video-links` → `공연 영상 링크` 대응을 둔다.

### 15. 지운 링크 기록

계약 17 §6은 보관 기간을 "회원이 지우거나 탈퇴할 때까지"로 둔다. 이 표만 백업에서 되돌리는 절차(설계 상세)가 백업 뒤에 지운 링크를 다시 넣으면 그 기준을 어긴다. 앱의 삭제는 행을 바로 지우므로, 지웠다는 사실을 따로 남기지 않으면 복원할 때 가려낼 근거가 없다. 처음 설계는 신고 삭제만 접수 기록의 `id` 목록으로 뺐고, 본인 삭제는 빠져 있었다(PR #420 리뷰 지적).

| 관점 | 가. 지운 링크 기록 표 + 트리거 (채택) | 나. 신고 접수 기록의 `id`만 뺌(처음 설계) | 다. 지운 표시 칸(soft delete) | 라. 이 표는 백업에서 되돌리지 않음 |
|---|---|---|---|---|
| 정확성 | 모든 삭제 경로가 DB 안에서 기록된다 | 본인 삭제와 운영자 SQL 삭제가 되살아난다 | 지운 행이 표에 남아 목록·상한·유일 제약마다 조건이 붙는다 | 사고로 잃은 링크를 되돌릴 수 없다 |
| 보안·개인정보 | 기록은 링크 `id`, 소유 아티스트, 시각이다. 영상 ID와 제목은 지울 때 사라진다 | 가와 같다 | 지운 영상 ID와 제목이 남아 보관 기준을 어긴다 | 차이 없음 |
| 성능 | 삭제한 행마다 같은 트랜잭션에서 `INSERT` 한 줄(탈퇴는 10줄 이하) | 추가 비용 없음 | 조회마다 조건 하나 | 추가 비용 없음 |
| 메모리 | 최근 35일 동안 지운 링크마다 수십 바이트 | 없음 | 지운 행 전체가 남는다 | 없음 |
| 확장성 | 35일 안의 삭제 수에 비례한다. 10만 번이어도 수 MB다 | 차이 없음 | 표가 계속 커진다 | 차이 없음 |
| 운영 부담 | 복원에 제외 문장 하나. 신고 삭제를 멈추지 않는다 | 복원 동안 신고 삭제를 멈추고 접수 기록에서 `id`를 모은다 | 지운 행 정리 작업이 필요하다 | 사고 때 아티스트마다 다시 넣어 달라고 알린다 |
| 사용자 경험 | 지운 링크는 다시 나오지 않고, 사고로 잃은 링크는 돌아온다 | 본인이 지운 링크가 EVENT_PARTNER에게 다시 보인다 | 가와 같다 | 사고 뒤 링크를 다시 넣어야 한다 |
| 구현량 | 표 하나, 트리거 하나, 복원 테스트 수정 | 없음 | 모든 쿼리와 제약 수정 | 복원 절차와 테스트 삭제 |

- 가를 고른다. 삭제를 앱·runbook·탈퇴 경로마다 기억하지 않고 표의 트리거 하나가 지킨다(7번과 같은 이유).
- 기록은 `id`, 소유 아티스트(`artist_id`), 플랫폼·영상 ID, 지운 시각을 담는다. 시각은 운영자가 사고를 살필 때 본다. 제목은 담지 않는다.
- 아티스트를 함께 담는 이유: 사고로 행이 사라진 동안의 앱 삭제는 지울 행이 없어 소유자를 확인할 수 없다. 그래서 요청한 아티스트를 남기고, 복원은 `id`와 아티스트가 모두 맞을 때만 뺀다. 다른 아티스트가 사라진 링크의 `id`로 삭제를 보내도 그 기록은 백업의 행과 맞지 않아 복원 결과를 바꾸지 못한다(PR #420 재리뷰 지적). 처음에는 `id`만 담았다.
- `id`는 서버가 만드는 UUIDv7이라 다시 쓰이지 않고, 행의 아티스트는 바뀌지 않는다(소유자 고정 트리거). 그래서 복원은 `id`와 아티스트가 맞는 기록을 지운 시각과 관계없이 모두 뺀다.
- 플랫폼·영상 ID를 담는 이유: 사고로 행이 사라진 동안 아티스트가 같은 영상을 다시 넣었다가(새 `id`) 지우면, `id`로만 맞추는 기록은 백업의 옛 행을 빼지 못해 회원이 지운 영상이 복원 뒤 다시 보인다(PR #420 Codex 지적). 그래서 복원은 같은 아티스트가 백업 행을 추가한 뒤(`r.created_at < d.deleted_at`) 같은 플랫폼·영상 ID를 지운 기록이 있으면 그 행도 뺀다. 다시 넣고 지운 횟수와 상관없이 지운 영상은 되살아나지 않는다.
  - 백업 행을 추가하기 전에 지운 기록은 맞추지 않는다. 같은 영상을 지웠다가 백업 전에 다시 넣은 행은 회원이 남긴 링크라 옮긴다.
  - 앱의 0행 삭제는 지울 행이 없어 영상을 모른다. 이 기록은 플랫폼·영상 ID가 비어 있고(`NULL`, 둘 다 있거나 둘 다 없다) `id`로만 맞춘다. 사고로 사라진 행의 `id`로 지운 것이라 그것으로 충분하다.
  - 경계: 기록이 남지 않는 사라짐(`TRUNCATE`, 표 손상) 뒤에 같은 영상을 다시 넣고 지운 경우는 막지 않는다. 사고 자체의 기록이 없어 복원이 사고와 재등록을 구분할 근거가 없다. 그런 사고는 데이터베이스 전체 복구(ADR demo_environment/02)로 다룬다.
  - 보관 기간, 35일 정리, 탈퇴 때 파기는 같은 행이라 다른 칸과 똑같다. 새 칸만 따로 남지 않는다.
- 기본키는 `(id, artist_id)`다. 다른 아티스트가 같은 `id`로 남긴 기록이 소유자의 기록을 막거나 그 시각을 바꾸지 못한다.
- 기록은 35일 동안 둔다. 복원에 필요한 것은 복원할 백업보다 뒤에 커밋된 삭제의 기록뿐이다. 그래서 이 표만 되돌리는 복원은 34일 안에 뜬 백업으로만 한다(설계 상세의 백업 시각 검사).
- 보관(35일)과 복원 기간(34일) 사이의 하루는 기록 시각과 커밋 사이의 여유다. 기록 시각은 트랜잭션 시작 시각(`now()`)이라, 백업이 그 트랜잭션 도중에 시작되면 백업에는 행이 있고 기록 시각은 백업 시각보다 앞선다. 그 기록은 백업보다 먼저 35일에 닿는다. 하루 여유는 DB가 지킨다. 두 기록 표에 쓰는 모든 경로(행 트리거, 앱의 0행 기록, runbook 신고 처리 SQL)는 기록 표의 커밋 검사를 지난다. 커밋 검사는 지연 제약 트리거(`DEFERRABLE INITIALLY DEFERRED`)라 트랜잭션을 커밋할 때 돈다. 그때 트랜잭션이 시작된 지(`now()`부터 `clock_timestamp()`까지) 1시간이 지났으면 예외를 내고, 트랜잭션 전체가 롤백된다. 그래서 기록 시각과 커밋 사이는 1시간을 넘지 않는다. 링크 추가는 같은 검사가 1분이다(11번 "신고 처리 뒤 확인"의 근거). 이 장치는 `transaction_timeout`을 읽지도 바꾸지도 않는다. 1시간을 넘겨 열어 둔 운영자 트랜잭션의 링크 삭제와 탈퇴는 커밋 때 거절되어 롤백된다.
  - 처음에는 "이 표를 쓰는 트랜잭션은 짧다"는 전제였다. 운영자 SQL은 트랜잭션을 며칠 열어 둘 수 있고 DB 기본값은 수명 상한이 없다는 지적이 나왔다(PR #420 CodeRabbit). 그래서 함수가 `transaction_timeout`을 0으로 끈 뒤 남은 시간으로 다시 거는 장치를 두었다.
  - 그 장치에 지적이 네 번 이어졌다: 설정값만 보고 다시 걸기를 건너뜀(양수 타이머가 도는 중에 값만 바꾸면 타이머는 줄지 않는다), 행마다 부르는 트리거에서 경과를 거듭 뺌, `set_config` 검사의 호출 단위, 운영자가 첫 기록 뒤에 줄인 `transaction_timeout`을 다음 기록이 덮음(PR #420 CodeRabbit 3건, 강석윤 님 재확인 1건). 모두 타이머를 다시 거는 데서 나왔다. 지키려는 성질은 "커밋 시각 ≤ 트랜잭션 시작 + 한도"다. 같은 장치에 같은 종류의 지적이 이어져, 경우를 덧대지 않고 그 성질을 커밋 때 직접 검사하는 장치로 바꿨다(2026-12-12 지휘 결정).

    | 관점 | 가. 다시 걸기 + 직전 값 기억 | 나. 쓰기 시점 검사만 | 다. 커밋 때 검사 (채택) |
    |---|---|---|---|
    | 정확성 | 지적한 순서는 맞는다. 타이머·설정값·저장값 셋을 맞춰야 한다 | 커밋 시각을 묶지 못한다(59분에 쓰고 며칠 뒤 커밋) | 성질을 커밋 때 직접 검사한다. 기록과 커밋 사이 1시간(다시 걸기는 설정 시점에 따라 2시간) |
    | 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
    | 성능 | 행마다 `set_config` 여러 번 | 행마다 시각 비교 | 커밋 때 행마다 시각 비교. `set_config` 없음 |
    | 메모리 | 트랜잭션 설정 3개 | 없음 | 지연 이벤트가 커밋까지 남는다(행당 수십 바이트) |
    | 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
    | 운영 부담 | 운영자의 `transaction_timeout`이 함수 호출로 바뀐다 | 없음 | 운영자 설정을 건드리지 않는다 |
    | 사용자 경험 | 한도를 넘기면 연결이 끊긴다 | 한도를 넘긴 쓰기만 거절 | 한도를 넘기면 커밋이 거절되고 연결은 남는다. 앱 트랜잭션은 짧아 닿지 않는다 |
    | 구현량 | 함수 수정 | 함수 축소 | 함수·트리거 교체, 수명 테스트 다시 쓰기 |

  - 경계:
    - `SET CONSTRAINTS ... IMMEDIATE`(또는 `ALL IMMEDIATE`)를 실행하면 그때까지 밀린 검사가 그 자리에서 돌고, 그 뒤의 쓰기는 문장 끝마다 검사된다. 그 트랜잭션은 쓰기 시점 검사로 돌아가 커밋 시각을 묶지 못한다. 일부러 해야 하는 일이고 앱과 runbook에는 없다.
    - 2단계 커밋: `PREPARE TRANSACTION`은 지연 검사를 그때 돌리고, `COMMIT PREPARED`는 나중에 할 수 있다. `max_prepared_transactions` 기본값 0이면 꺼져 있다. 이 값을 켠 DB에서는 이 검사가 커밋 시각을 묶지 못한다.
    - 한도를 넘기면 커밋이 거절되고 트랜잭션 전체가 롤백된다. 연결은 끊기지 않는다.
    - 멈춘 트랜잭션을 정해진 시간에 끊어 잠금을 풀던 부수 효과는 없다. 이 장치의 목적이 아니다. 잠금 대기는 기존 상한(문장 상한, `lock_timeout`, runbook의 `lock_timeout`)이 맡는다.
    - 표 소유자가 `ALTER TABLE ... DISABLE TRIGGER`로 끄면 검사하지 않는다. 표만 되돌리는 복원(설계 상세)이 링크 표의 커밋 검사를 이렇게 끄고 다시 켠다.
    - 검사는 커밋 처리 직전에 돈다. 검사와 커밋 기록을 쓰는 사이의 짧은 간격은 묶지 않는다. 하루 여유에 비해 무시할 크기다.
  - `transaction_timeout`을 쓰지 않으므로 db_timeouts/00 테스트 기준 8-5의 V34 허용(`set_config('transaction_timeout', ...)`)을 없앤다. V34도 다른 마이그레이션처럼 이 `set_config`를 쓸 수 없다.
  - 35일은 RDS 자동 백업의 최대 보관 기간이다(시연 서버 설정은 1일, ADR demo_environment/02 "백업과 복구").
- 정리는 DB가 한다. 기록 트리거가 새 기록을 넣을 때 `deleted_at`이 35일보다 오래된 기록을 같은 트랜잭션에서 지운다. 운영자가 따로 지우지 않는다. 삭제가 35일 넘게 없으면 오래된 기록이 다음 삭제 때까지 남는다.
  - 정리는 `deleted_at` 색인으로 만료된 기록만 찾고, 한 번에 100개까지, 다른 트랜잭션이 잠근 기록은 건너뛰고(`FOR UPDATE SKIP LOCKED`) 지운다. 앱의 0행 삭제는 행이 없는 `id`마다 기록을 남기므로 기록 수는 링크 상한(10개)으로 묶이지 않는다. 색인이 없으면 삭제 행마다 기록 표 전체를 읽는다. 잠긴 기록을 기다리면, 두 삭제가 각자 만료된 기록의 시각을 바꾼 뒤(같은 `id` 재삭제) 서로의 기록을 지우려다 교착해 한쪽이 `503`이 된다(PR #420 Codex 지적). 건너뛴 기록과 100개를 넘는 기록은 다음 삭제가 지운다. 34일보다 오래된 백업으로는 이 표를 되돌리지 않으므로 늦게 지워져도 복원 판단은 같다.
  - 정리를 별도 배치로 옮기지 않는다. 표 복원은 링크 표를 잠가 정리를 멈추게 해서 백업 뒤 기록이 남아 있음을 보장한다(아래 "T2 뒤에는 정리가 돌지 않는다"). 링크 표 잠금을 기다리지 않는 배치는 이 보장을 깬다. 그 기록도 34일보다 오래된 백업과만 이어지고, 그런 백업으로는 이 표를 되돌리지 않는다.
- 34일보다 오래된 수동 스냅샷이 남아 있어도 이 표만 되돌리는 데는 쓰지 않는다. 데이터베이스 전체를 되돌리는 경우는 아래 항목대로 다른 표와 같은 기준이다.
- 기록은 "이 회원이 이 시각에 이 영상의 링크를 지웠다"를 회원 번호와 함께 남긴다. 제목은 없지만 백업 없이도 회원과 영상을 가리키므로, 처리방침(NSU-165)에 항목과 보유 기간(35일, 회원이 탈퇴하면 바로)을 더한다(남은 일). 탈퇴 트리거(7번)가 그 회원의 기록을 지운다. 탈퇴한 아티스트의 행은 복원하지 않으므로 기록이 필요 없다. 기능을 없앨 때(롤백 절) 링크 표와 함께 지운다.
- `TRUNCATE`는 행 트리거를 부르지 않아 기록이 남지 않는다. 앱과 runbook에는 `TRUNCATE`가 없다.
- 잘못된 `DELETE`(사고)도 기록된다. 그 사고를 되돌릴 때는 복원 트랜잭션이 사고 트랜잭션의 기록만 먼저 지운다. 한 트랜잭션의 기록은 지운 시각이 같아 다른 삭제와 섞이지 않는다(설계 상세).
- 사고로 행이 사라진 뒤 표 잠금 전까지는 행 트리거가 돌지 않는다. 지울 행이 없기 때문이다. 이때 아티스트가 그 링크를 앱으로 지우면 `204`를 받지만 기록이 없어 복원 뒤 다시 보인다(PR #420 재리뷰 지적). 그래서 앱의 삭제는 지운 행이 0개이고 그 `id`의 행이 표에 아예 없을 때 같은 트랜잭션에서 그 `id`와 요청한 아티스트를 직접 기록한다. 같은 `id`와 아티스트의 기록이 이미 있으면 지운 시각을 이번 시각으로 바꾼다. 다른 아티스트의 기록은 건드리지 않는다. 사고 `DELETE`가 남긴 기록(사고 시각)을 복원이 지울 때 이 삭제까지 지우지 않게 하기 위해서다. 정리 규칙(35일)도 트리거와 같다.
  - 행이 다른 아티스트의 것으로 남아 있으면 기록하지 않는다. 남의 링크를 복원에서 빼지 못하게 하기 위해서다.
  - 요청한 아티스트가 탈퇴했으면 기록하지 않는다. 기록 전에 `users` 행을 `FOR SHARE`로 읽는다. 탈퇴 트리거가 기록을 지운 뒤 남은 유효 토큰으로 지우면 탈퇴한 회원 번호가 다시 35일 남기 때문이다(PR #420 CodeRabbit). 탈퇴가 이 삭제를 기다리면 커밋 뒤 탈퇴 트리거가 기록을 지운다. 정지(`SUSPENDED`) 계정의 삭제는 기록한다. 응답은 모두 `204`다.
  - 없는 `id`(지어낸 값, 이미 지운 링크)도 기록된다. 기록은 `id`, 요청한 아티스트, 시각이고 35일 뒤 지워진다. 쌓이는 양은 요청 한도(30초마다 1건, 8번)가 묶는다.
  - 사고로 사라진 남의 링크 `id`를 다른 아티스트가 지우면, 그 기록의 아티스트가 백업 행의 소유자와 달라 복원은 그 링크를 되살린다. 사고 `DELETE`가 남긴 소유자의 기록도 시각이 바뀌지 않아, 복원이 사고 시각의 기록을 지울 때 함께 지워진다. 본인이 지운 링크는 기록의 아티스트가 소유자와 같아 빠진다.
- runbook이 링크를 찾은 뒤 `id`로 지우면, 사고로 행이 사라진 동안에는 0줄이라 지울 `id`도, 지운 링크 기록도 없다. 그래서 신고 처리는 지울 대상을 신고 처리 기록(`performance_video_link_takedowns`)에 남긴다(2026-12-12 사용자 결정). 같은 종류(복원 때 지운 링크가 되살아남)의 지적이 세 번째라(PR #420 리뷰 2회, CodeRabbit 1회), 사람이 기억하는 단계(복원 뒤 신고 재조회)를 DB 기록으로 바꿨다.
  - 담는 것: 플랫폼, 영상 ID, 대상 아티스트(사칭이면 그 아티스트, 권리 침해와 사칭 대상 불명이면 비움), 기록 시각. 신고자, 사유, 처리한 운영자는 담지 않는다. 감사 표가 아니다(11번).
  - 복원은 기록과 플랫폼·영상 ID가 같고, 기록의 아티스트가 비었거나 같고, 기록 시각 이전에 추가된(`created_at <= recorded_at`) 행을 옮기지 않는다. 신고 뒤 아티스트가 다시 넣은 링크는 막지 않으므로(11번) 되살린다.
  - 기록과 삭제는 runbook SQL 한 문장(한 트랜잭션)이다. 기록을 넣고, 같은 문장에서 그 기록의 조건(복원이 빼는 조건과 같다)으로 링크를 지운다. 확인과 다시 지우기도 기록 ID로만 건다. 결정(기록 표, 35일 보관, 탈퇴 때 삭제)은 그대로이고, 순서만 한 문장으로 묶었다(2026-12-12, PR #420 재리뷰 지적).
    - 처음에는 기록을 커밋한 뒤 찾기를 다시 돌려 줄마다 `id`로 지웠다. 그러면 기록 뒤에 다시 넣은 같은 영상도 지워지고, 찾기가 0줄이면 기록 없이 회신할 수 있었고, 기록과 삭제 사이에 뜬 백업에는 기록보다 늦게 만료될 행이 남았다.
    - 한 문장이면 기록이 커밋될 때 맞는 행이 이미 지워져 있다. 그 뒤에 뜬 백업에는 맞는 행이 없다.
    - `created_at`은 앱 서버 시계, `recorded_at`은 DB 시계다. 두 시계가 어긋나면 기록 직전에 추가된 링크가 기록 뒤로 판정돼 남을 수 있다. 두 서버는 NTP로 맞춰 차이가 1초 안이고, 그 사이에 같은 영상이 새로 들어오는 경우는 받아들인다(알려진 한계).
    - 문장이 시작될 때 아직 커밋되지 않은 앱의 추가(기록 시각 이전의 `created_at`)는 문장이 보지 못한다. 링크 표의 커밋 검사(15번)가 추가 트랜잭션을 묶는다: 시작된 지 1분이 지나 커밋하는 추가는 거절되고 롤백된다. 그래서 기록 시각 이전에 시작된 추가는 기록 시각 뒤 1분 안에 커밋되거나, 커밋되지 못한다. runbook은 신고 처리 SQL을 마치고 2분 뒤에 "신고 처리 뒤 확인"을 돌린다. 확인은 같은 기록 ID로 남은 줄을 지우고, 그 삭제는 지운 링크 기록에 남는다(PR #420 CodeRabbit). 신고 처리 SQL이 링크 표를 `SHARE ROW EXCLUSIVE`로 잠가 진행 중인 추가를 기다리는 방법은 고르지 않았다. 그 잠금이 대기열을 만들어 뒤의 추가와 탈퇴 트리거의 `DELETE`가 줄을 서고, 추가·탈퇴·신고 처리 사이에 교착이 생길 수 있다.
  - 신고 처리 SQL은 대상 아티스트의 `users` 행(대상이 있을 때) → 링크 표(`ROW EXCLUSIVE`) → 기록 표 순으로 잠근다. 복원도 `users` 행 → 링크 표 → 기록 표 순이라 같은 순서다. 거꾸로 잠그면 서로 기다리다 교착한다.
  - 대상 아티스트가 이미 탈퇴했으면 신고 처리 SQL은 기록하지 않고 결과가 0줄이다. 그 아티스트의 링크는 탈퇴 때 지워졌다. 잠근 `users` 행 덕에 탈퇴는 신고 처리가 커밋될 때까지 기다리고, 커밋 뒤 탈퇴 트리거가 기록을 지운다. 탈퇴한 회원 번호를 신고 처리 기록에 남기지 않기 위해서다(PR #420 CodeRabbit). 없는 아티스트 ID는 그대로 FK로 실패한다.
  - 복원은 링크 표를 잠근 바로 뒤 이 기록 표도 `SHARE` 모드로 잠근다. 복원 중의 신고 처리는 복원 커밋을 기다리다 5초 뒤 실패하고 아무것도 바뀌지 않는다. 다시 하면 복원된 행을 지운다. 그래서 복원 뒤 신고를 다시 조회하는 단계가 없다.
  - 35일 정리는 신고 처리 SQL이 같은 트랜잭션에서 한다(지운 링크 기록과 같은 규칙). 신고가 35일 넘게 없으면 오래된 기록이 다음 신고 처리 때까지 남는다. 그 기록도 34일보다 오래된 백업과만 이어진다. 대상 아티스트가 탈퇴하면 탈퇴 트리거(7번)가 그 아티스트의 기록을 지운다. 탈퇴한 아티스트의 행은 복원하지 않으므로 기록이 필요 없다.
  - 대상 아티스트 칸은 "이 회원의 링크를 사칭 신고로 지웠다"를 회원 번호와 함께 남긴다. 지운 링크 기록과 같이 백업 없이도 회원을 가리키므로, 처리방침(NSU-165)에 항목과 보유 기간(35일, 대상이 탈퇴하면 바로)을 더한다(남은 일).

| 관점 | A. 복원 뒤 신고 재조회(이전 설계) | B. 신고 처리 기록 (채택) | C. 표만 되돌리는 복원을 없앰 |
|---|---|---|---|
| 정확성 | 고를 신고를 운영자가 정한다. 기준을 놓친 지적이 나왔다 | DB가 뺀다. 사람이 기억할 단계가 없다 | 이 표의 문제는 사라지지만, DB 전체를 되돌리면 모든 표에서 백업 뒤의 삭제가 되살아난다 |
| 보안·개인정보 | 새 기록 없음 | 사칭 대상 회원 번호를 35일 둔다. 처리방침에 더한다 | 새 기록 없음 |
| 성능 | 차이 없음 | 신고 처리마다 `INSERT` 한 줄. 복원에 제외 문장 하나 | 차이 없음 |
| 메모리·확장성 | 차이 없음 | 35일치 신고 수만큼. 수 KB다 | 차이 없음 |
| 운영 부담 | 복원 뒤 신고 재조회 | 신고마다 신고 처리 SQL과 확인 한 번씩 | 사고 때 DB 전체 복원 판단 |
| 사용자 경험 | 재조회를 빠뜨리면 지운 링크가 다시 보인다 | 지운 링크는 다시 나오지 않는다 | 사고 때 다른 회원의 최근 쓰기를 잃는다 |
| 구현량 | 끝남 | 표 하나, 탈퇴 트리거 한 줄, 복원 문장, runbook SQL과 테스트 | 기록 표·트리거·앱 기록과 복원 절차 삭제 |

- 복원이 빼야 할 삭제가 모두 기록에 남는지 시점별로 확인했다. 백업 시각 T0, 사고 시각 T1, 표 잠금 T2, 복원 커밋 T3이다.

| 지운 때와 경로 | 어디에 남나 | 언제 사라지나 | 복원에서 |
|---|---|---|---|
| T0 전에 커밋 | 백업에 행이 없다 | 해당 없음 | 옮길 행이 없다 |
| T0 전에 시작해 T0 뒤에 커밋, 모든 경로 | 기록(시각이 T0보다 앞선다) | 다른 삭제·신고 처리의 35일 정리 | 뺀다. 기록 시각과 커밋 사이는 DB가 1시간 안으로 묶고(커밋 검사), 복원은 34일 안의 백업만 받으므로 그 기록은 아직 남아 있다 |
| T0~T1, 모든 경로 | 기록(행 트리거, 소유 아티스트 포함) | 다른 삭제의 35일 정리 | 뺀다. 표 잠금 뒤 `clock_timestamp()`로 백업이 34일 안인지 다시 보므로, 그때까지 커밋된 정리는 T0 뒤의 기록에 닿지 않는다 |
| T1~T2, 행이 남은 링크 | 기록(행 트리거) | 위와 같다 | 뺀다 |
| T1~T2, 사라진 링크를 소유자가 앱으로 지움 | 기록(앱, 요청한 아티스트) | 위와 같다 | 뺀다 |
| T1~T2, 사라진 남의 링크를 다른 아티스트가 앱으로 지움 | 기록(앱, 요청한 아티스트) | 위와 같다 | 아티스트가 맞지 않아 빼지 않는다 |
| T0~T2, runbook 신고 처리(지운 줄 0개 포함) | 신고 처리 기록(삭제와 같은 트랜잭션) | 신고 처리 SQL의 35일 정리, 대상 아티스트 탈퇴 | 기록 이전에 추가된 같은 영상의 행을 뺀다. 대상 아티스트가 탈퇴했으면 그 행은 옮기지 않는 행이다 |
| T0 전 신고 처리 | 신고 처리 기록. 맞는 행은 같은 트랜잭션에서 지워져 백업에 없다 | 위와 같다 | 옮길 행이 없다. 같은 순간에 커밋된 추가가 남았으면 "신고 처리 뒤 확인"의 삭제가 기록된다 |
| T1~T2, 탈퇴 | `users.status` | 해당 없음 | `ACTIVE`·`SUSPENDED` 아티스트의 행만 옮긴다 |
| T2~T3, 앱·runbook | 표 잠금(신고 처리는 기록 표 잠금도)을 기다리다 실패(`503`, 5초) | 해당 없음 | 다시 하면 복원된 행을 지우고 기록한다 |
| T1의 사고 `DELETE` | 기록(사고 시각) | 복원이 그 시각의 기록만 지운다 | 되살린다. T1 뒤 소유자가 같은 링크를 앱으로 다시 지웠으면 기록 시각이 바뀌어 남고, 빼진다 |

- 그래서 복원에 필요한 기록은 늘 남아 있다(PR #420 재리뷰 지적 "필요한 신고 기록의 보존"). 백업에 있는데 빼야 하는 행은 T0 뒤에 커밋된 삭제나 신고 처리의 대상이다. 그 기록의 시각은 T0보다 늦거나, 1시간 안쪽으로만 앞선다(기록 표의 커밋 검사). 복원은 T0가 34일 안일 때만 하므로 그 기록은 35일 정리에 닿지 않는다. 기록 없이 사라질 수 있는 경로(기록과 삭제 사이의 틈, 0줄 회신)는 신고 처리 SQL을 한 문장으로 묶어 없앴다.
- T2 뒤에는 정리가 돌지 않는다. 지운 링크 기록의 정리는 링크 표의 `DELETE`(트리거)나 앱의 삭제 트랜잭션 안에서만 돌고, 둘 다 표 잠금을 기다리기 때문이다. 신고 처리 기록의 정리는 신고 처리 SQL 안에서만 돌고, 그 SQL은 링크 표와 기록 표 잠금을 기다린다.
- 데이터베이스 전체를 스냅샷으로 되돌리면 이 기록도 함께 되돌아가 막지 못한다. 그 경우는 다른 표와 같이 ADR [demo_environment/02](../demo_environment/02_aws_demo_infrastructure.md) "백업과 복구"의 기준을 따른다.

## 설계 상세

### 모듈 지도

| 파일(`com.nsu.capstone.artist.performancevideo`) | 하는 일 |
|---|---|
| `PerformanceVideoLinkController` | 세 경로. `POST`·`DELETE`에 `@UserRequestLimit(PERFORMANCE_VIDEO_LINK)`, `@PreAuthorize`(ARTIST) |
| `PerformanceVideoLinkService` | 조회(`ArtistReadAccess`), 추가(계약 17 §5.1 순서), 삭제, SQLState 대응 |
| `PerformanceVideoLinkRepository` | `JdbcClient`. advisory 잠금, 중복 확인, 저장, 삭제, 목록 |
| `VideoUrlParser` | 주소 → `ParsedVideo`(플랫폼, 영상 ID, 해시). 상태가 없는 함수 |
| `VideoPlatform` | `YOUTUBE`·`VIMEO`와 정규 주소 만들기 |
| 요청·응답 record | `url`·`title`은 `JsonStringOnlyDeserializer`(11과 같다) |

- 새 `src/main/java` 파일은 Lombok 권장 규칙을 따르고 `lombok-style-files.txt`에 더한다.
- 바꾸는 공용 파일: `ErrorCode`(코드 5개), `RequestBudget`·`user-request-limit.properties`, `SecurityConfig`(`/api/v1/me/performance-video-links`·`/**` → ARTIST), `OpenApiDocsIntegrationTest`. `UserRequestLimitCoverageIntegrationTest`는 고치지 않아도 `@UserRequestLimit` 매핑을 모두 훑어 새 두 매핑을 덮는다. `ErrorCode`·`SecurityConfig`는 강석윤 님이 만든 파일이라 PR 특이사항에 적는다.

### 마이그레이션 스케치

```sql
-- V34__create_performance_video_links.sql (번호는 머지 직전 main 최대 + 1)
-- FK를 만들고 users에 트리거를 걸 때 users 잠금이 필요하다. 3초 안에 얻지 못하면 마이그레이션을 실패시킨다.
SET LOCAL lock_timeout = '3s';

CREATE TABLE performance_video_links (
    id         UUID        PRIMARY KEY,
    artist_id  UUID        NOT NULL REFERENCES users (id),
    platform   TEXT        NOT NULL,
    video_id   TEXT        NOT NULL,
    vimeo_hash TEXT,
    title      VARCHAR(60) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    -- 같은 아티스트의 같은 영상은 하나. 목록·개수·탈퇴 삭제·FK가 이 색인의 앞 칸(artist_id)을 쓴다.
    CONSTRAINT uq_performance_video_links_video UNIQUE (artist_id, platform, video_id),
    CONSTRAINT ck_performance_video_links_platform CHECK (platform IN ('YOUTUBE', 'VIMEO')),
    CONSTRAINT ck_performance_video_links_video_id CHECK (
        (platform = 'YOUTUBE' AND video_id ~ '^[A-Za-z0-9_-]{11}$')
        OR (platform = 'VIMEO' AND video_id ~ '^[0-9]{6,12}$')
    ),
    CONSTRAINT ck_performance_video_links_vimeo_hash CHECK (
        vimeo_hash IS NULL OR (platform = 'VIMEO' AND vimeo_hash ~ '^[0-9a-f]{6,20}$')
    ),
    -- 제목은 앱이 앞뒤에서 지우는 글자(UserText.spacing)가 아닌 글자를 하나 이상 담는다(V13과 같은 식).
    CONSTRAINT ck_performance_video_links_title CHECK (title ~ '[^\u0009-\u000D\u001C-\u0020\u00A0\u1680\u2000-\u200B\u2028\u2029\u202F\u205F\u2060\u3000\uFEFF]')
);
-- shortcut: (platform, video_id) 색인이 없어 runbook의 영상 ID 조회는 표 전체를 읽는다. 행이 10만 개를 넘으면 색인을 더한다.

-- 트리거 함수는 search_path를 고정하고 표를 트리거가 걸린 표의 스키마(TG_TABLE_SCHEMA)로 한정한다(V11·V29와 같은 장치).

-- 새 행: ACTIVE ARTIST만, 아티스트당 10개까지.
CREATE FUNCTION performance_video_links_insert_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
    owner_id UUID;
    link_count BIGINT;
BEGIN
    -- 세기는 잠금 뒤의 새 스냅숏에 기댄다. 높은 격리 수준은 앞 트랜잭션의 행을 놓치므로 거절한다(V13과 같다).
    IF current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION '공연 영상 링크 추가는 READ COMMITTED에서만 처리한다: %',
            current_setting('transaction_isolation')
            USING ERRCODE = 'invalid_transaction_state';
    END IF;
    -- 탈퇴 UPDATE와 순서를 정하려고 users를 FOR SHARE로 읽는다.
    EXECUTE format('SELECT id FROM %I.users WHERE id = $1 AND role = ''ARTIST'' AND status = ''ACTIVE'' FOR SHARE',
                   TG_TABLE_SCHEMA)
        INTO owner_id USING NEW.artist_id;
    IF owner_id IS NULL THEN
        RAISE EXCEPTION '활성 아티스트만 공연 영상 링크를 추가한다'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'ck_performance_video_links_active_artist';
    END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('performance_video_links:' || NEW.artist_id::text, 0));
    EXECUTE format('SELECT count(*) FROM %I.performance_video_links WHERE artist_id = $1', TG_TABLE_SCHEMA)
        INTO link_count USING NEW.artist_id;
    IF link_count >= 10 THEN
        RAISE EXCEPTION '공연 영상 링크는 아티스트당 10개까지다'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'ck_performance_video_links_limit';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_performance_video_links_insert_guard
    BEFORE INSERT ON performance_video_links
    FOR EACH ROW EXECUTE FUNCTION performance_video_links_insert_guard();

-- 가드는 INSERT에만 있으므로 주인을 바꾸는 UPDATE는 막는다.
CREATE FUNCTION performance_video_links_keep_owner() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF NEW.artist_id <> OLD.artist_id THEN
        RAISE EXCEPTION '공연 영상 링크의 주인은 바꿀 수 없다' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_performance_video_links_keep_owner
    BEFORE UPDATE OF artist_id ON performance_video_links
    FOR EACH ROW EXECUTE FUNCTION performance_video_links_keep_owner();

-- 탈퇴(7번): 같은 트랜잭션에서 그 사용자의 행을 지운다.
CREATE FUNCTION performance_video_links_erase_on_withdrawal() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    -- REPEATABLE READ에서는 탈퇴 스냅숏 뒤에 커밋된 행을 보지 못해 남길 수 있다.
    IF current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION '탈퇴는 READ COMMITTED에서만 처리한다(공연 영상 링크 파기): %',
            current_setting('transaction_isolation');
    END IF;
    EXECUTE format('DELETE FROM %I.performance_video_links WHERE artist_id = $1', TG_TABLE_SCHEMA)
        USING NEW.id;
    -- 탈퇴한 아티스트의 지운 링크 기록과, 그 아티스트를 대상으로 한 신고 처리 기록도 지운다(15번).
    -- 탈퇴한 아티스트의 행은 복원하지 않는다. 위 DELETE가 남긴 기록도 여기서 지워진다.
    EXECUTE format('DELETE FROM %I.performance_video_link_deletions WHERE artist_id = $1', TG_TABLE_SCHEMA)
        USING NEW.id;
    EXECUTE format('DELETE FROM %I.performance_video_link_takedowns WHERE artist_id = $1', TG_TABLE_SCHEMA)
        USING NEW.id;
    RETURN NULL;
END $$;

CREATE TRIGGER trg_users_erase_performance_video_links_on_withdrawal
    AFTER UPDATE OF status ON users
    FOR EACH ROW
    WHEN (NEW.status = 'WITHDRAWN' AND OLD.status IS DISTINCT FROM 'WITHDRAWN')
    EXECUTE FUNCTION performance_video_links_erase_on_withdrawal();

-- 지운 링크 기록(15번): 표만 백업에서 되돌릴 때 id와 아티스트가 모두 맞는 행, 같은 아티스트가 그 행 추가 뒤 같은 영상을 지운 행을 옮기지 않는다.
-- 제목은 담지 않는다. 앱의 0행 삭제는 요청한 아티스트를 남기고 영상을 모르므로 platform·video_id가 NULL이다.
CREATE TABLE performance_video_link_deletions (
    id         UUID        NOT NULL,
    artist_id  UUID        NOT NULL,
    platform   TEXT,
    video_id   TEXT,
    deleted_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (id, artist_id),
    CHECK ((platform IS NULL) = (video_id IS NULL))
);
CREATE INDEX idx_performance_video_link_deletions_deleted_at
    ON performance_video_link_deletions (deleted_at);

CREATE FUNCTION performance_video_links_record_deletion() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    EXECUTE format('INSERT INTO %I.performance_video_link_deletions (id, artist_id, platform, video_id, deleted_at)'
                   ' VALUES ($1, $2, $3, $4, now()) ON CONFLICT (id, artist_id) DO NOTHING', TG_TABLE_SCHEMA)
        USING OLD.id, OLD.artist_id, OLD.platform, OLD.video_id;
    -- 35일보다 오래된 기록은 복원에 쓰이지 않는다(15번). 운영자 작업 없이 여기서 정리한다.
    -- 색인으로 만료된 기록만 찾고, 100개까지, 다른 트랜잭션이 잠근 기록은 건너뛴다(기다리면 교착).
    EXECUTE format('DELETE FROM %1$I.performance_video_link_deletions WHERE (id, artist_id) IN ('
                   'SELECT id, artist_id FROM %1$I.performance_video_link_deletions'
                   ' WHERE deleted_at < now() - interval ''35 days'''
                   ' ORDER BY deleted_at LIMIT 100 FOR UPDATE SKIP LOCKED)', TG_TABLE_SCHEMA);
    RETURN NULL;
END $$;

-- 커밋 검사(15번): 기록 시각(트랜잭션 시작)과 커밋 사이를 묶는다. 커밋 때 시작 뒤 TG_ARGV[0]이 지났으면 커밋을 거절한다.
-- 지연 제약 트리거라 트랜잭션 끝에 돈다. transaction_timeout은 읽지도 바꾸지도 않는다.
CREATE FUNCTION performance_video_links_check_commit_age() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF clock_timestamp() - now() > TG_ARGV[0]::interval THEN
        RAISE EXCEPTION '트랜잭션이 시작된 지 %를 넘겨 공연 영상 링크 변경을 커밋할 수 없다', TG_ARGV[0]
            USING ERRCODE = 'invalid_transaction_state';
    END IF;
    RETURN NULL;
END $$;

-- 링크 추가는 1분(신고 처리 뒤 확인을 2분 뒤에 돌리는 근거).
CREATE CONSTRAINT TRIGGER trg_performance_video_links_commit_age
    AFTER INSERT ON performance_video_links
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION performance_video_links_check_commit_age('1 minute');

-- 두 기록 표의 모든 쓰기(행 트리거, 앱의 0행 기록, runbook 신고 처리 SQL)는 1시간. 신고 처리 기록 표에도 같은 트리거를 둔다.
CREATE CONSTRAINT TRIGGER trg_performance_video_link_deletions_commit_age
    AFTER INSERT OR UPDATE ON performance_video_link_deletions
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION performance_video_links_check_commit_age('1 hour');

-- 본인 삭제, runbook 삭제, 탈퇴 트리거의 DELETE, 운영자 SQL이 모두 이 트리거를 지난다.
CREATE TRIGGER trg_performance_video_links_record_deletion
    AFTER DELETE ON performance_video_links
    FOR EACH ROW EXECUTE FUNCTION performance_video_links_record_deletion();

-- 신고 처리 기록(15번): runbook 신고 처리 SQL이 남기고, 같은 문장에서 이 기록의 조건으로 지운다. 표만 백업에서 되돌릴 때 맞는 행을 옮기지 않는다.
-- 신고자, 사유, 운영자는 담지 않는다. artist_id가 비면 그 영상의 모든 아티스트다.
CREATE TABLE performance_video_link_takedowns (
    id          UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    platform    TEXT        NOT NULL CHECK (platform IN ('YOUTUBE', 'VIMEO')),
    video_id    TEXT        NOT NULL,
    artist_id   UUID        REFERENCES users (id),
    recorded_at TIMESTAMPTZ NOT NULL
);

CREATE CONSTRAINT TRIGGER trg_performance_video_link_takedowns_commit_age
    AFTER INSERT OR UPDATE ON performance_video_link_takedowns
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION performance_video_links_check_commit_age('1 hour');
```

검토(`supabase-postgres-best-practices`):

- 기본키: 앱이 만드는 UUIDv7이라 색인에 순서대로 쌓인다.
- 문자열 타입: 형식이 `CHECK`로 묶이는 칸은 `TEXT`, 길이가 규칙인 제목만 `VARCHAR(60)`이다(V13·V29와 같다). PostgreSQL의 `VARCHAR(n)`은 글자(코드포인트) 수로 세서 서버 규칙과 같다.
- FK 색인: `artist_id`가 유일 제약 색인의 첫 칸이라 따로 만들지 않는다.
- 신고 처리 기록: 기본키 색인 하나다. 복원이 플랫폼·영상 ID로 맞추지만 35일치 신고라 작아 색인을 두지 않는다. `artist_id` FK 색인도 같은 이유로 두지 않는다(`users` 행은 지워지지 않고, 탈퇴 트리거의 정리만 이 칸으로 찾는다). FK는 runbook이 잘못 붙인 아티스트 ID를 막는다.
- 지운 링크 기록: 기본키 `(id, artist_id)` 색인과 `deleted_at` 색인 두 개다. 복원의 제외 문장이 기본키로 맞추고, 35일 정리가 `deleted_at` 색인으로 만료된 기록만 찾는다(15번). 탈퇴 트리거의 정리는 `artist_id`로 찾지만 기본키 색인의 첫 칸이 `id`라 쓰지 못한다. 탈퇴는 드물어 색인을 더하지 않는다. FK는 두지 않는다. 쓰는 곳이 트리거와 앱뿐이고 탈퇴 때 지운다. 삭제마다 같은 트랜잭션에서 한 줄을 넣으므로 삭제의 잠금 순서는 그대로다(기록 표는 다른 경로가 잠그지 않는다).
- 색인: 목록(`WHERE artist_id = ? ORDER BY created_at DESC, id DESC`)은 유일 제약 색인으로 행을 찾고 10개 이하를 메모리에서 정렬한다. 정렬용 색인은 더하지 않는다.
- 잠금 순서: 추가는 `users` → advisory → 행, 탈퇴는 `users` → 행이다. 방향이 같아 교착이 없다. runbook 신고 처리는 링크 표 → 기록 표 순으로 잡아 복원과 같다(15번). 기록 `INSERT`의 FK가 `users` 행에 거는 `FOR KEY SHARE`는 탈퇴 `UPDATE`(키가 아닌 칸)와 충돌하지 않는다. 트랜잭션 안에서 외부 호출을 하지 않는다.
- 마이그레이션 잠금: `CREATE TABLE`의 FK와 `users` 트리거가 `users`에 `SHARE ROW EXCLUSIVE`를 잡는다. 빈 표 생성이라 잠금 시간은 짧고, 3초 안에 잡지 못하면 실패한다.
- 롤백: 앱만 이전 버전으로 되돌린다. 표, 삽입 가드, 소유자 고정, 탈퇴 트리거, 지운 링크 기록은 그대로 둔다. 그래서 롤백 동안 탈퇴한 회원의 링크도 탈퇴 트리거가 지우고, 이전 앱이 지운 링크도 기록된다(트리거는 앱 없이 `users` UPDATE만으로 돈다, 계약 17 §9 "탈퇴와 트리거").
  - 트리거만 끄는 마이그레이션은 쓰지 않는다. 끈 동안 끝난 탈퇴의 링크가 남고, 다시 켜도 이미 끝난 탈퇴에는 돌지 않는다(설계 리뷰 지적).
  - `DROP TABLE`도 롤백으로 쓰지 않는다. 입력된 링크가 사라지고, Flyway 이력이 남아 같은 버전을 다시 배포해도 표가 생기지 않는다.
  - 기능을 없애야 할 때만 새 forward 마이그레이션 하나로 트리거 → 함수 → 표(지운 링크 기록 표, 신고 처리 기록 표 포함)를 함께 지운다. 표가 없으면 남는 링크도 없다. 이 절차를 PR 설명에 적는다.
- 이 표만 백업에서 되돌리기: [artist_schedule/00](../artist_schedule/00_artist_schedule_api.md) 설계 상세의 "일정 표만 백업에서 되돌리기" 절차를 그대로 쓴다. 정지(`SUSPENDED`) 아티스트의 링크는 정상 백업에도 있고, 가드와 상한이 한 트리거라 `pg_restore --disable-triggers`를 쓰면 상한과 탈퇴 차단이 함께 꺼지기 때문이다(설계 리뷰 지적). 바꾸는 곳은 아래 항목들이다.
  - 표 이름은 `performance_video_links`, 끄는 트리거는 삽입 가드 `trg_performance_video_links_insert_guard`와 커밋 검사 `trg_performance_video_links_commit_age` 두 개다. 둘 다 5단계 `INSERT` 바로 앞에서 끄고 바로 뒤에서 켠다. 지운 링크 기록 트리거(`trg_performance_video_links_record_deletion`)는 켜 둔다.
    - 커밋 검사를 켜 둔 채 넣으면 행마다 지연 이벤트가 쌓여, 커밋 전의 `ENABLE TRIGGER`가 "pending trigger events"로 실패한다. 대량 적재는 1분 한도에도 걸린다.
    - 복원에는 1분 한도가 필요 없다. 그 한도는 신고 처리 SQL이 보지 못한 추가가 2분 뒤 확인 전에 끝나게 하려는 것이다(11번). 복원은 4단계에서 신고 처리 기록 표를 `SHARE`로 잠가, 복원이 커밋될 때까지 신고 처리가 기록을 남기지 못한다. 처음 설계에서도 1분 한도는 삽입 가드 안에 있어 복원에서 함께 꺼졌다.
  - 6단계 (b)는 "아티스트당 행이 10개를 넘는 곳이 없다"로 바꾼다. 같은 영상 중복은 유일 제약이 `INSERT`에서 검사한다.
  - 3단계와 6단계 (a)는 그대로다. 옮기는 행은 지금 `ACTIVE`·`SUSPENDED`인 ARTIST의 행뿐이다.
  - 1단계에서 백업 시각을 받는다(`\set backup_at '…'`). 2단계 전에 `now() - :'backup_at'::timestamptz`가 34일 이상이면 예외로 멈춘다. 기록은 35일치만 남고, 기록 시각과 커밋 사이의 여유로 하루를 둔다(15번). 이 검사는 임시 표를 채우기 전에 빨리 멈추기 위한 것이다.
  - 4단계에서 `performance_video_links`를 잠근 바로 뒤 `LOCK TABLE performance_video_link_takedowns IN SHARE MODE`로 신고 처리 기록 표도 잠근다. 복원이 커밋될 때까지 신고 처리 기록과 그 정리가 기다린다(15번).
  - 4단계(표 잠금) 바로 뒤, 기록을 읽기 전에 같은 검사를 `clock_timestamp()`로 다시 한다. `now()`는 트랜잭션 시작 시각에 고정되므로, 적재하는 동안 34일 경계를 넘으면 잠금 전에 다른 삭제의 정리가 백업 뒤의 기록을 지웠을 수 있다(PR #420 재리뷰 지적). 잠금을 잡은 뒤에는 정리가 돌지 않으므로(15번) 이 검사를 통과하면 백업 뒤의 기록이 모두 남아 있다. 통과하지 못하면 예외로 멈추고 전체가 롤백된다.
  - 제외 문장들 뒤, 5단계(옮기기) 전에 지금 표에 남아 있는 행과 겹치는 백업 행을 임시 표에서 뺀다: `DELETE FROM performance_video_links_restore r USING performance_video_links l WHERE r.id = l.id OR (r.artist_id = l.artist_id AND r.platform = l.platform AND r.video_id = l.video_id)`. 사고가 일부 행만 지웠으면 남은 행이, 사고 뒤 같은 영상을 새로 넣었으면 새 행이 그대로 남는다. 빼지 않으면 기본키나 유일 제약에 걸려 사고로 지운 행까지 모두 롤백된다(PR #420 CodeRabbit). 상한 검사(6단계 (b))는 그대로 마지막에 한다.
  - 4단계(표 잠금) 뒤, 5단계 전에 한 단계를 더한다. 백업 뒤에 지운 링크는 되살리지 않는다(15번). `DELETE FROM performance_video_links_restore r USING performance_video_link_deletions d WHERE r.id = d.id AND r.artist_id = d.artist_id`로 지운 링크 기록과 `id`·아티스트가 모두 맞는 행을 복원 임시 표에서 뺀다. 본인 삭제, 신고 삭제, 탈퇴 트리거의 삭제가 모두 이 기록에 있다. 이어서 같은 아티스트가 백업 행을 추가한 뒤 같은 영상을 지운 행을 뺀다: `DELETE FROM performance_video_links_restore r USING performance_video_link_deletions d WHERE r.artist_id = d.artist_id AND r.platform = d.platform AND r.video_id = d.video_id AND r.created_at < d.deleted_at`. 사고 동안 다시 넣고 지운 영상이 되살아나지 않는다(15번). 이어서 신고 처리 기록에 맞는 행을 뺀다: `DELETE FROM performance_video_links_restore r USING performance_video_link_takedowns t WHERE r.platform = t.platform AND r.video_id = t.video_id AND (t.artist_id IS NULL OR t.artist_id = r.artist_id) AND r.created_at <= t.recorded_at`. 이 단계는 건너뛰지 않는다.
  - 되돌릴 사고가 잘못된 `DELETE`였으면 그 사고의 기록도 남아 있다. 그 기록은 회원이 지운 것이 아니므로, 위 제외 문장 바로 앞에 같은 트랜잭션에서 지운다: `DELETE FROM performance_video_link_deletions WHERE deleted_at = :'accident_at'`. 한 트랜잭션의 기록은 `deleted_at`(`now()`)이 모두 같다. 운영자는 지울 기록 수를 먼저 센다. 사고로 사라진 행 수보다 많으면 멈춘다. 적은 것은 사고 뒤 아티스트가 앱으로 다시 지운 링크다(기록 시각이 그 삭제 시각으로 바뀌어 지워지지 않고 남는다, 15번). 사고가 `TRUNCATE`나 표 손상이면 기록이 없으므로 이 문장은 쓰지 않는다. 복원이 롤백되면 지운 기록도 돌아온다.
  - 표 잠금 뒤에 읽는 이유: `READ COMMITTED`의 새 문장은 잠금 전에 커밋된 삭제를 모두 보고, 잠금 뒤의 삭제(API, runbook)는 복원이 커밋될 때까지 기다린다. 그래서 복원 동안 신고 삭제를 멈추거나 접수 기록에서 `id`를 모으지 않는다. 처음 설계는 신고 삭제를 멈추고 접수 기록의 `id` 목록을 뺐는데(설계 리뷰 지적), 본인 삭제를 놓쳐 이 단계로 바꿨다(PR #420 리뷰 지적). 기다리던 삭제는 앱이면 3초 뒤 `503 PERFORMANCE_VIDEO_LINK_BUSY`, runbook이면 5초 뒤 실패하고 다시 실행하면 된다.
  - 사고로 행이 사라진 동안 앱으로 지운 링크는 앱이 기록했고, runbook으로 처리한 신고는 신고 처리 기록에 있다(15번). 그래서 복원을 커밋한 뒤 신고를 다시 조회하지 않는다. 처음에는 커밋 뒤 운영자가 신고를 다시 조회했는데, 고를 신고의 기준을 놓친 지적이 나와(PR #420 CodeRabbit) DB 기록으로 바꿨다(2026-12-12 사용자 결정).

### SQL 스케치

```sql
-- 추가 (한 트랜잭션, READ COMMITTED)
SET LOCAL lock_timeout = '3s';
-- ArtistWriteAccess.require(:me): SELECT … FROM users WHERE id = :me FOR SHARE
SELECT pg_advisory_xact_lock(hashtextextended('performance_video_links:' || :me, 0));
SELECT EXISTS (
    SELECT 1 FROM performance_video_links
    WHERE artist_id = :me AND platform = :platform AND video_id = :videoId
);
INSERT INTO performance_video_links (id, artist_id, platform, video_id, vimeo_hash, title, created_at)
VALUES (:id, :me, :platform, :videoId, :vimeoHash, :title, :createdAt);

-- 삭제
SET LOCAL lock_timeout = '3s';
DELETE FROM performance_video_links WHERE id = :linkId AND artist_id = :me;

-- 목록 (대상 확인은 ArtistReadAccess)
SELECT id, platform, video_id, vimeo_hash, title
FROM performance_video_links
WHERE artist_id = :artistId
ORDER BY created_at DESC, id DESC;
```

SQLState 대응: `23514` + `ck_performance_video_links_limit` → `409 PERFORMANCE_VIDEO_LINK_LIMIT_EXCEEDED`, `23505` + `uq_performance_video_links_video` → `409 PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS`, `55P03`·`40P01` → `503 PERFORMANCE_VIDEO_LINK_BUSY`. 그 밖의 DB 오류는 `500`이다.

## Consequences

- 화면(이성범 님): 계약 17 §8대로 바뀐다. 브라우저 저장을 서버 호출로 바꾸고, 응답 키(`platform` 대문자, `vimeoHash`, 서버 `id`)를 맞추고, 마이페이지의 재생기를 걷어내 새 탭 링크로 바꾼다(3번). 요청은 지휘 세션이 Slack `#dev`로 한다.
- EVENT_PARTNER 화면에 붙이는 일은 아티스트 프로필 화면이 이 API를 부르면 된다.
- 탈퇴(NSU-167): 7번 트리거가 지운다. D3(탈퇴한 계정의 요청은 `401`)을 넣으면 계약 17 §9 "계정 상태"의 `WITHDRAWN` 기대값을 바꾼다.
- 처리방침(NSU-165): 수집 항목을 더해야 실사용자에게 열 수 있다.
- 남의 영상: 채널 제어권을 확인하지 않으므로 아티스트가 남의 공연 영상을 넣을 수 있다. 신고가 오면 runbook으로 지운다(11번). 확인 배지·Trust Profile에 쓰지 않으므로(10번) 신뢰 정보를 부풀릴 수는 없다.
- 강석윤 님이 만든 `ErrorCode`·`SecurityConfig`를 고친다. PR 특이사항에 적는다.

## Excluded

| 뺀 것 | 이유 | 다시 볼 때 |
|---|---|---|
| 재생기(iframe)와 어린이용 조회 | 3번(2026-12-10 사용자 결정) | NSU-239(공연 영상을 화면 안에서 재생: YouTube 어린이용 여부 조회와 재생기) |
| 브라우저에 남은 옛 목록 옮기기 | 공개 전이라 실제 사용자의 데이터가 없다. 옮기는 화면·API가 따로 필요하다 | 없음 |
| 제목 수정(`PATCH`) | 화면에 없다. 지우고 다시 넣는다 | 화면이 수정을 넣을 때 |
| 순서 바꾸기 | 화면에 없다. 최근 추가가 앞이다 | 화면이 끌어 놓기를 넣을 때 |
| 플랫폼 제목·썸네일 가져오기 | 9번 | NSU-239 |
| 영상 존재 확인 | 9번 | 같다 |
| 영상 파일 업로드 | 저장·전송 비용과 저작권 책임이 생긴다. 공연 영상은 플랫폼 링크로 보여 준다 | 없음 |
| 신고 API·감사 표 | 11번 | 관리자 기능(NSU-104) |
| 응답의 `createdAt` | 화면이 쓰지 않는다. 순서는 응답 배열 순서로 준다 | 화면이 날짜를 보여 줄 때 |
| 멱등 키 | 다시 보낸 추가는 `409`로 끝난다(6번) | 없음 |
| 다른 ARTIST·비로그인 공개 | 09와 같이 NSU-173 | NSU-173 |

## Reused

| 재사용 | 출처 |
|---|---|
| `ArtistReadAccess`(열람 접근 규칙) | NSU-37(06), 09 §4.2 |
| `ArtistWriteAccess`(쓰기 계정 확인, `users` 행 `FOR SHARE`) | NSU-119 |
| `UserText`(제목 정리와 길이 규칙) | NSU-119, 05 §2 |
| `JsonStringOnlyDeserializer` | 11(일정 이름) |
| `UuidV7Generator` | 행사 등록 |
| 아티스트별 advisory 잠금 + 세는 트리거, 삽입 가드, 소유자 고정 | V13(`artist_schedules`) |
| 탈퇴 트리거 | V29(`profile_images`), #370 D9 |
| `lock_timeout` 3초 → `503`, SQLState 대응 | 06 §11.3, 09, 11 |
| `@UserRequestLimit`·`RequestBudget` | NSU-100(user_request_limit/00) |
| 표시 전용 소스 스캔 | `ExternalAccountDisplayOnlyScanTest` |
| 주소 해석 규칙 | 화면 `video-link.js` |
| 로그 차단 장치 | ADR logging/00 Decision 7·8 |

새 의존성은 없다. 주소 해석은 `java.net.URI`로 한다.

## Rejected Alternatives

| 대안 | 버린 이유 |
|---|---|
| 기존 `external_account_works`에 넣기 | 그 표는 연결된 YouTube 채널에서 고른 영상이고 연결이 지워지면 함께 지워진다. 직접 넣은 Vimeo 주소를 담을 수 없다 |
| 아티스트 프로필(`artist_profiles`)의 JSON 칸 | 프로필 `PUT` 전체 교체와 섞여 동시 수정이 서로 덮는다. 개수·중복을 DB가 지킬 수 없다 |
| 재생기 유지(3번 나·라) | III.E.4.j를 지키지 않은 채 남는다 |
| 원래 주소 저장(4번 나) | 추적 쿼리 노출, 사용자 문자열을 링크로 내보냄 |
| 상한을 앱만 검사(6번 나·다) | 운영자 SQL과 동시 추가가 상한을 넘긴다 |
| 중복을 `200`으로(6번 나) | 다른 제목을 보내도 성공처럼 보인다 |
| `PROFILE` 한도 묶음 공유(8번 나) | 영상을 넣으면 프로필 저장이 막힌다 |
| 탈퇴 절차 코드가 지움(7번 나) | 탈퇴 경로마다 기억해야 하고, NSU-167 전에는 남는다 |
| oEmbed·Data API 호출(9번 나·다) | 외부 장애가 추가를 막고, YouTube API Data 의무가 생긴다 |
| WHATWG URL 라이브러리(5번 나) | 새 의존성. 차이 나는 주소는 정상 경로로 만들어지지 않는다 |
| 복원에서 신고 접수 기록의 `id`만 뺌(15번 나) | 본인이 지운 링크가 되살아난다(PR #420 리뷰 지적) |
| 지운 표시 칸(15번 다) | 지운 영상 ID와 제목이 남아 보관 기준을 어긴다 |
| 이 표를 백업에서 되돌리지 않음(15번 라) | 사고로 잃은 링크를 아티스트가 모두 다시 넣어야 한다 |
| 사고 동안의 삭제를 nginx 접근 로그의 `DELETE` 경로로 대조 | 로그 보관·형식에 기대는 손작업이고, 놓치면 복원이 막지 못한다. 앱이 기록하면 복원 문장 하나가 그대로 뺀다 |
| 지운 링크 기록에 `id`·아티스트만 담기 | 사고 동안 같은 영상을 다시 넣고 지우면 백업의 옛 행이 되살아난다(PR #420 Codex 지적). 플랫폼·영상 ID를 더했다 |
| 0행 삭제를 모두 기록(남의 링크 포함) | 다른 아티스트의 링크 `id`로 그 링크를 복원에서 뺄 수 있다. 행이 표에 없을 때만 기록한다 |
| 복원을 커밋한 뒤 운영자가 신고를 다시 조회(15번 A) | 고를 신고를 사람이 정해야 하고, 그 기준을 놓친 지적이 나왔다(PR #420 CodeRabbit). 2026-12-12 사용자 결정으로 신고 처리 기록으로 바꿨다 |
| 표만 되돌리는 복원을 없애고 DB 전체 시점 복원만(15번 C) | 다른 회원의 최근 쓰기를 모두 잃고, 모든 표에서 백업 뒤의 삭제가 되살아난다 |
| 신고 처리 기록을 시각 조건 없이 맞춤 | 신고 뒤 아티스트가 다시 넣은 링크까지 빠진다. 다시 넣기는 막지 않는다(11번) |
| 표 잠금 전에만 백업 시각 검사 | 적재 중 경계를 넘으면 다른 삭제의 정리가 백업 뒤 기록을 지운다(PR #420 재리뷰 지적) |
| 신고 처리 기록을 커밋한 뒤 찾기를 다시 돌려 줄마다 `id`로 지움 | 기록 뒤에 다시 넣은 같은 영상도 지우고, 0줄이면 기록 없이 회신할 수 있고, 기록과 삭제 사이에 뜬 백업의 행이 기록보다 늦게 만료된다(PR #420 재리뷰 지적). 기록과 삭제를 한 문장으로 묶었다 |
| 지운 링크 기록에 `id`만 담음 | 사고로 행이 사라진 동안 다른 아티스트가 그 `id`로 삭제를 보내면 소유자를 확인하지 못하고 복원에서 뺀다(PR #420 재리뷰 지적) |
| 복원 기간을 기록 보관과 같은 35일로 | 백업이 기록 트랜잭션 도중에 시작되면 기록이 백업보다 먼저 만료된다. 하루 여유를 둔다 |
| 하루 여유를 "기록하는 트랜잭션은 짧다"는 전제로만 둠 | 운영자 SQL은 트랜잭션을 며칠 열어 둘 수 있고 DB 기본값은 수명 상한이 없다(PR #420 CodeRabbit). DB가 커밋 때 시작 뒤 시간을 검사한다 |
| 기록 시각을 `clock_timestamp()`로 | 쓴 뒤 커밋까지의 틈은 그대로이고, 한 사고 트랜잭션의 기록을 같은 시각으로 묶어 되돌리는 방법을 잃는다 |
| 신고 처리 SQL이 링크 표를 `SHARE ROW EXCLUSIVE`로 잠가 진행 중인 추가를 기다림 | 잠금 대기열 뒤에 추가와 탈퇴 트리거의 `DELETE`가 줄을 서 교착이 생길 수 있다(PR #420 CodeRabbit). 추가 트랜잭션을 1분으로 묶고 확인을 2분 뒤에 돌린다 |
| 함수가 `transaction_timeout`을 남은 시간으로 다시 걸어 수명을 묶음 | 같은 장치에 지적이 네 번 이어졌다(15번). 커밋 때 검사로 바꿨다 |
| 다시 걸 때 운영자가 바꾼 값을 기억해 반영 | 타이머·설정값·저장값 셋을 맞춰야 해 같은 종류의 어긋남이 남는다(15번 비교표 가) |
| 쓰기 시점 검사만 | 쓴 뒤 커밋까지를 묶지 못한다(15번 비교표 나) |
| 복원이 백업 행을 모두 `INSERT` | 사고가 일부 행만 지웠거나 같은 영상을 새로 넣었으면 기본키·유일 제약에 걸려 전체가 롤백된다(PR #420 CodeRabbit). 남은 행과 겹치는 백업 행을 뺀다 |

## 남은 일

| 할 일 | 맡는 곳 |
|---|---|
| authentication/02 D4 표에 공연 영상 링크 행 추가 | 강석윤 님(NSU-167). 요청 문안은 설계 세션이 지휘 세션에 넘긴다 |
| 처리방침 수집 항목(공연 영상 링크: 플랫폼, 영상 ID, 제목. 보관: 회원이 지우거나 탈퇴할 때까지) | NSU-165. 지휘 세션이 Linear에 올린다 |
| 처리방침에 신고 처리 기록(대상 아티스트의 회원 번호, 플랫폼, 영상 ID, 기록 시각)과 지운 링크 기록(회원 번호, 지운 링크의 ID, 플랫폼, 영상 ID, 지운 시각). 보유: 35일, 회원이 탈퇴하면 바로 | NSU-165. 초안은 ADR demo_environment/00 부록 B 2번, 화면은 `frontend/src/features/auth/signup-terms.js`(이성범 님). 지휘 세션이 요청한다 |
| SSOT `AUTH-162` 5항 파기 대상과 `ART-027` "외부 Portfolio"에 공연 영상 링크를 적는다 | 지휘 세션이 Linear에 요청한다 |
| 화면 연결(계약 17 §8) | 이성범 님. 지휘 세션이 Slack `#dev`로 요청한다 |

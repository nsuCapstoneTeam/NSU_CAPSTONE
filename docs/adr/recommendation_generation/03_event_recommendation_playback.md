# ADR: 행사 추천 곡 재생 주소 — music 서명 포트, 재생 스위치, 서명 뒤 기록 (NSU-87)

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-07** (김동엽, NSU-87 설계 세션 design-nsu-87). Linear priority가 Medium이라 설계 후보 경쟁(architect)은 생략했다. 열린 축은 "music 모듈이 재생 주소를 어떤 공개 포트로 내놓는가" 하나이고, 바뀌는 코드가 두 모듈의 몇 파일이라 되돌리기 쉽다. 결정마다 아래 비교표로 정했다. 범위(D1)와, 재생 스위치를 두고 2026-12-12 공개 배포에서 끄는 것(D2)은 2026-12-07 사용자 결정이다(지휘 세션 nsu-command가 전달, Linear NSU-87 댓글에 기록). 스위치가 꺼졌을 때의 응답 모양(D2)은 사용자 경험이 나은 안이 이기고 되돌리기 쉬운 계약 추가라 이 세션이 정했다(지휘 세션 확인)
- 요구사항: SSOT `STORAGE-103`(v1.12: 원본을 Signed URL 10분으로, 최신 추천 결과의 행사 등록자에게만, 재생할 때 발급하고 재생 기록), `SEC-118`(Rate Limiting·Audit Log), `AUTH-162`(v1.25 초안, 2026-11-27 Slack Human Confirm: 탈퇴 계정의 요청 거절, DB 개인정보 즉시 파기. 5항의 파기 대상 목록에 재생 기록은 없어 D9가 같은 이유로 더한다)
- 관련
  - 이슈: [NSU-87](https://linear.app/nsu-capstone/issue/NSU-87). 나눈 이슈: NSU-219(즉시 추천의 재생, 2026-12-07). 뒤에 붙는 이슈: NSU-86(다시 보기), NSU-90(추천 결과 화면, 이성범 님), NSU-104(중단한 곡의 발급된 주소 차단), NSU-167(회원 탈퇴, 강석윤 님)
  - 계약: [02 추천 응답](../../api/02_recommendation_trust_and_new_artist.md) §2.0·§2.5·§5.3·§7·§8.3. 이 ADR로 바뀌는 문장은 같은 브랜치에서 반영했다
  - 서버 협의(Linear P-NSU-3): 013(SSOT `STORAGE-103`이 인용한 원본 재생)
  - ADR: [00](./00_recommendation_generation.md)(NSU-87 행), [01](./01_instant_recommendation.md)(2절 5번), [02](./02_generation_lock.md), [user_request_limit/00](../user_request_limit/00_per_account_request_limits.md), [event_management/04](../event_management/04_event_content_invariants_and_access.md) 6번, [identity_verification/00](../identity_verification/00_mvp_sandbox_identity_verification.md)(공개 쓰기), [demo_environment/00](../demo_environment/00_demo_signup_screen_and_notices.md) 부록 B, [authentication/02](../authentication/02_account_withdrawal.md) D4, [music_upload/02](../music_upload/02_music_rights_documents.md) 6절, [music_upload/04](../music_upload/04_music_upload_write_path.md) §6
  - 배포: [runbook](../../runbook/demo_deployment.md) §2.4 D2·S15, §4, [초기화 runbook](../../runbook/demo_reset.md) 창구 탈퇴
- 확인한 버전: Spring Boot 4.1.1, AWS SDK for Java v2 BOM 2.59.15(`S3Presigner`는 이미 쓰는 `s3` artifact에 있다. Context7로 `presignGetObject`·`signatureDuration`·`isBrowserExecutable`과 사용자 지정 `S3Configuration`의 checksum 설정을 확인했다), PostgreSQL 18

---

## Decision

**행사 기준 추천 결과(02 §2.5)의 곡 재생 주소만 만든다. 재생 스위치(`music.playback.enabled`, 기본 꺼짐)가 켜져 있을 때만 발급하고, 2026-12-12 공개 배포에서는 끈다. 판정은 읽기 스냅숏 하나에서 하고, 서명은 트랜잭션 밖에서 music 모듈이 하며, 재생 기록은 호출자 계정을 잠근 짧은 트랜잭션에서 쓴다. 기록에는 주소를 남기지 않고, 기록을 남기지 못하면 주소를 주지 않는다.**

| # | 항목 | 결정 | 근거 |
|---|---|---|---|
| D1 | 범위 | 02 §2.5(행사 기준 추천의 재생)만 만든다. 즉시 추천(§8)의 재생은 NSU-219가, 다시 보기(`GET …/latest`)는 NSU-86이 이 이슈 뒤에 한다. 스위치, 서명 포트, 기록 표는 NSU-219가 그대로 쓸 수 있게 만든다 | 2026-12-07 사용자 결정 |
| D2 | 재생 스위치 | 서버 설정 `music.playback.enabled`(환경 변수 `MUSIC_PLAYBACK_ENABLED`, 기본 `false`) 하나로 행사 기준 추천과 NSU-219의 재생을 함께 켜고 끈다. 꺼져 있으면 §2.5는 인증과 계정별 한도 다음에 `503 PLAYBACK_UNAVAILABLE`(`Retry-After` 없음)이고, 추천 생성·다시 보기 응답의 `isPlaybackEnabled`가 `false`다. 켜려면 `music.storage.enabled=true`여야 서버가 시작한다. 2026-12-12 공개 배포에서는 끈다. 켜는 조건은 NSU-104와 `/privacy` 재생 문장이고, 켜는 것은 사람 승인이다(runbook §2.4 S15). 시연 서버에서는 시연 기간(2026-12-14 결정 뒤 첫 배포부터 스위치를 끄는 날까지. 끄는 날은 12-19 이후)에만 NSU-104 없이 켜는 예외가 있다(2026-12-13 사용자 결정, 기간은 같은 날 밤 결정, 끝과 켜는 때는 2026-12-14 사용자 결정. runbook §3.6) | 사용자 결정(스위치를 두고 끔). 꺼진 동안의 응답은 Rationale D2 |
| D3 | 서명 포트 | music 모듈이 공개 클래스 `AudioUrls`를 내놓는다. `sign(musicId, audioRevision)`은 `music_audio_revisions`에서 그 revision의 원본 키를 찾아 서명한다. 키 문자열을 받는 메서드는 없다. `S3Presigner`는 `AudioUrls`가 가지며 빈으로 내놓지 않는다 | Rationale D3 |
| D4 | 만료 시각 | 서명 기간은 `music.playback.url-ttl`(기본 10분, 1분~10분)이다. `expiresAt`은 발급 시각(초 아래를 버림) + 그 기간이다. 서버의 임시 자격 증명이 먼저 바뀌면 주소가 `expiresAt` 전에 끊길 수 있고, 화면은 그때 다시 받는다. 계약은 `expiresAt`을 "화면이 주소를 써도 되는 마지막 시각"으로 적는다. 서명은 발급 시각 뒤에 하므로 주소는 서명 지연만큼 더 살 수 있고, 서명 기간 자체는 10분을 넘지 않는다. 하한 1분은 서명 뒤 기록을 쓰는 동안 주소가 만료될 여지를 줄인다. 그래도 남은 시간이 30초 미만이면 tx2가 주소를 주지 않는다(D8) | SSOT `STORAGE-103`(10분), Rationale D4 |
| D5 | 요청 한도 | 공용 계정별 한도 `AUDIO_URL(MEMORY_FALLBACK)`이다. 30건 연달아, 그 뒤 2초마다 1건이다. Redis가 세는 동안에는 어떤 1시간에도 1,830건 이하다. Redis 장애 중 메모리 항목 상한이 차면 세지 않고 통과시키므로 그동안은 이 상한을 보장하지 않는다(user_request_limit/00 §6). 2026-10-14 결정의 "Redis 1분 고정 창 카운터, 분당 30회"를 대신한다. 평균(분당 30건)은 같다 | user_request_limit/00 510행(NSU-87에 맡김), Rationale D5 |
| D6 | 판정 | 읽기 전용 REPEATABLE READ 스냅숏 하나에서 행사 권한(`RECOMMENDATION_RESULT` 연산) → 그 행사의 결과인가 → 최신 결과인가 → 결과에 그 곡이 있는가 → 지금 보여도 되는 곡인가 순서로 본다. 마지막 판정은 다시 보기가 쓰는 `RecommendationView`의 같은 함수다. `MUSIC_REVISED`면 지금 ACTIVE revision을 서명한다 | 02 §2.5, event_management/04 6번, ADR 00(NSU-87 행), Rationale D6 |
| D7 | 재생 기록 표 | `audio_url_issuances`(Flyway V25). 칸은 기록 ID, 출처(`source`), 회원, 추천 결과, 곡, 발급한 revision, 발급 시각, 만료 시각이다. 행사는 결과에서 찾는다. 주소는 저장하지 않는다. NSU-219는 `source` 값을 더하고 결과 칸을 비워 쓴다 | Rationale D7 |
| D8 | 트랜잭션과 순서 | 판정(tx1) → 서명(트랜잭션 밖) → 기록(tx2: 잠금 대기 3초, 호출자 계정 `FOR SHARE`로 `ACTIVE` 확인, 곡 아티스트를 AI 추천 끄기와 같은 순서로 잠그고(동의 키는 공유 잠금) 최신 결과인지와 곡 판정을 다시 함, 지금 ACTIVE revision이 서명한 revision과 같은지 확인, 주소의 남은 시간이 30초 미만이면 `503`, INSERT). 서명이 실패하면 기록이 없고, 기록이 실패하면 주소를 주지 않는다. 호출자 탈퇴와 겹치면 `403 ACCESS_DENIED`, 그사이 같은 행사에 새 결과가 저장되면 `409 RECOMMENDATION_OUTDATED`, 그사이 곡을 보여 줄 수 없게 되면(AI 추천 끔, 아티스트 탈퇴·정지) `404 MUSIC_NOT_FOUND`, 잠금 대기를 넘기거나 교착이면 `503 PLAYBACK_UNAVAILABLE`이다. 서명하는 동안 음원이 바뀌었으면 tx2를 기록 없이 끝내고 새 ACTIVE revision을 트랜잭션 밖에서 다시 서명한 뒤 tx2를 한 번 더 한다. 또 바뀌었으면 `503 PLAYBACK_UNAVAILABLE`이다. 응답의 `availability`는 기록한 tx2의 판정이다(2026-12-08 PR #370 리뷰) | Rationale D8 |
| D9 | 탈퇴 | 회원이 탈퇴하면 그 회원의 재생 기록을 같은 트랜잭션에서 지운다. 장치는 V25의 DB 트리거다(`users.status`가 `WITHDRAWN`이 되면 지운다, V11 선례). 탈퇴 코드(NSU-167)는 따로 지우지 않는다. 시연 서버의 보관 기간은 초기화 날짜까지다. 탈퇴하지 않은 회원의 기록을 운영 서버에서 얼마나 둘지는 NSU-185가 정한다(SSOT `AUTH-162` 8항) | SSOT `AUTH-162`, authentication/02 D2·D4, Rationale D9 |
| D10 | 시연 공개 쓰기 필터 | 필터에 예외를 더하지 않는다. 재생 기록을 쓰는 사람은 행사 등록자뿐이고, 허용 목록 밖 계정은 행사를 만들 수 없다 | identity_verification/00 공개 쓰기, Rationale D10 |
| D11 | 로그와 캐시 | 주소를 로그·예외 메시지·`toString`에 남기지 않는다. 발급 성공마다 로그를 남기지 않는다(재생 기록이 그 역할이다). 잠금 대기 초과는 `WARN`, 서명 실패는 `ERROR`다. API 응답과 S3의 원본 응답 모두 `Cache-Control: no-store`다. 원본 응답은 원본 객체의 `Cache-Control: no-store` 메타데이터로 붙인다(새 원본은 서버가 올릴 때 넣고, 이미 올린 원본은 스위치를 켜기 전에 넣는다). 서명 주소의 응답 머리글 지정(`response-cache-control`)은 `200` 응답의 보조 장치다 | Rationale D11 |

### 2026-12-12 공개 배포

| 구분 | 항목 | 이유 |
|---|---|---|
| 배포에 들어간다(꺼진 채) | 재생 주소 API, 재생 기록 표, 응답의 `isPlaybackEnabled` | 이 PR이 머지되면 코드는 배포에 든다. 스위치 기본값이 꺼짐이다 |
| 켜지 않는다 | 재생 스위치 | 중단한 곡의 발급된 주소를 끊는 방법(NSU-104)과 `/privacy` 재생 문장이 없다(2026-12-07 사용자 결정) |
| 하지 않는다 | `/privacy` 재생 문장 | 스위치가 꺼진 배포는 재생이 없는 배포다(demo_environment/00 부록 B). 서버 자격 증명의 `s3:GetObject`는 음원 등록(PR #335) 때문에 이미 들어가지만(runbook D2), 스위치가 꺼져 있으면 서버가 재생 주소를 만들지 않는다 |

### 범위 밖

- 즉시 추천의 재생(NSU-219). 이 ADR의 스위치·`AudioUrls`·표를 쓰고, 결과 소유권·`audioRevision` 확인·공개 쓰기 필터는 그 이슈가 정한다(ADR 01 2절 5번). 2026-12-13 [ADR 04](./04_instant_recommendation_playback.md)로 정했다.
- 다시 보기(NSU-86). 그 응답에도 `isPlaybackEnabled`를 싣는다(§2.0 "같은 본문 형식").
- 중단한 곡의 발급된 주소를 바로 끊는 일(NSU-104).
- 재생 화면(NSU-90).
- 운영 서버의 재생 기록 보관 기간(NSU-185).

---

## Context

### 요구사항과 이미 정한 것

- SSOT `STORAGE-103`(v1.12)은 추천 목록에서 EVENT_PARTNER가 듣는 소리를 업로드한 원본으로 정했다. 원본은 Public CDN이 아니라 Signed URL(10분 만료)로 준다. 그 곡이 최신 추천 결과에 있는 행사를 등록한 EVENT_PARTNER에게만, 재생할 때 발급하고 재생 기록을 남긴다.
- 계약 02 §2.5는 경로, 응답, 확인 순서, 재생 기록, 요청 제한(2026-10-14 "Redis 1분 고정 창, 사용자당 분당 30회")을 정해 두었다. 이 ADR은 계약이 정하지 않은 모듈 경계, 표, 트랜잭션, 스위치, 만료 시각의 뜻을 정하고, 요청 제한을 공용 장치로 옮긴다.
- ADR 00은 진입점을 `Recommendations.audioUrl(...)`, 곡 조회를 `ResultTable.findItem(resultId, musicId)`로 예고했다(`UNIQUE (result_id, music_id)`).
- ADR user_request_limit/00 510행은 "자체 한도를 둘지 이 장치를 쓸지"를 NSU-87에 맡겼다.
- ADR event_management/04 6번은 재생 주소를 "등록자만, 404 → 403, 상태 검사 없음, 잠금 없음"으로 정하고, API를 만들 때 연산 하나(예: `RECOMMENDATION_RESULT`)를 더하라고 했다.
- 2026-12-07 사용자 결정: 이 이슈는 행사 기준 추천의 재생만 한다. 즉시 추천의 재생은 NSU-219로 나눈다. 재생 스위치를 두고 12-12 공개 배포에서는 끈다. 기록 표와 판정은 NSU-219가 붙일 수 있게 만든다.

### 지금 코드 (2026-12-07 `main` 317095aa)

- 서명 코드가 없다(`git grep -i presign backend/src/main` 0건). music 모듈은 `S3Client`(`musicS3Client`)로 쓰기·삭제와 AI 등록용 읽기만 한다. `ObjectKey`·`PrivateObjectStore`는 music 패키지 밖에 보이지 않는다.
- 원본의 키는 `music_audio_revisions(music_id, audio_revision)`의 `object_key`다(V19). 이 칸은 `CHECK (object_key LIKE 'private/ai-samples/%')`라 권리 서류 키가 들어갈 수 없다.
- 추천 결과 곡(`recommendation_result_items`)은 추천 당시 `audio_revision`을 저장하고, `UNIQUE (result_id, music_id)`가 있다(V20). 최신 결과는 `idx_recommendation_results_event_latest (event_id, created_at DESC, id DESC)`로 찾는다.
- 다시 보기에서 빠지는 곡의 판정은 `RecommendationView.isShowable`, 음원 변경 판정은 `RecommendationView.availability` 한 곳이다. 지금 사실은 `RecommendationViews.currentFacts`가 읽는다.
- `AccountWriteAccess.requireActive`는 호출자 계정 행을 `FOR SHARE`로 잠그고 `ACTIVE`가 아니면 거절한다(`Propagation.MANDATORY`).
- 시연 서버의 공개 쓰기 필터(identity_verification/00)는 메서드로 막는다. `GET`은 지나간다.

### 시연 배포

- runbook D2는 음원 등록(PR #335)이 배포에 들어가면 서버 자격 증명에 `private/ai-samples/`의 `s3:GetObject`를 더한다. 재생 주소도 같은 권한으로 받는다.
- 처리방침(demo_environment/00 부록 B)은 재생이 배포에 있을 때만 재생 문장을 싣는다.
- 권리 신고로 중단한 곡의 발급된 주소를 끊는 방법(NSU-104)이 없다. runbook §4는 그 방법이 있어야 재생을 외부에 연다.

---

## Rationale

비교표의 관점은 정확성, 보안, 성능, 메모리, 확장성, 운영 부담, 사용자 경험, 구현량이다. 차이가 없는 관점도 행을 남긴다.

### D2 스위치가 꺼졌을 때 화면이 아는 방법

스위치가 꺼진 서버에서 재생 버튼을 어떻게 처리할지 정한다. 12-12 배포에는 재생 화면(NSU-90)이 없어 어느 안이든 사용자가 보는 차이가 없다. 차이는 NSU-90이 나왔는데 스위치가 아직 꺼져 있을 때, 그리고 사고 때 스위치로 재생 전체를 끌 때 생긴다.

| 관점 | 가. 경로 없음 | 나. 전용 오류 코드 | 다. 전용 오류 코드 + 응답 표시 (채택) |
|---|---|---|---|
| 정확성 | 없는 경로 응답이 "곡 없음"(`404 MUSIC_NOT_FOUND`)과 구분되지 않는다. 지금은 로그인한 요청도 없는 경로면 `401`로 나가는 문제가 있어(NSU-217이 실제 상태 코드로 고치는 중) 화면이 로그아웃으로 오해할 수 있다 | 꺼짐이 `503 PLAYBACK_UNAVAILABLE`로 구분된다 | 나와 같다. 화면이 누르기 전에 안다. 응답을 받은 뒤 스위치가 바뀌는 틈(재배포)은 나의 `503`이 받는다 |
| 보안 | 차이 없음(셋 다 꺼지면 주소가 나가지 않는다) | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음(셋 다 DB·S3에 닿기 전에 끝난다) | 차이 없음 | 차이 없음(응답에 설정값 하나를 넣는다) |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음. NSU-219도 같은 칸을 즉시 추천 응답에 더하면 된다 |
| 운영 부담 | 꺼진 동안의 "없는 경로" 오류가 다른 원인과 섞여 원인을 찾기 어렵다 | 꺼짐이 응답 코드로 보인다 | 나와 같다 |
| 사용자 경험 | 버튼을 누르면 엉뚱한 오류(로그아웃 안내 등)가 나온다 | 버튼을 누른 뒤에야 "지금은 재생할 수 없습니다"가 나온다 | 처음부터 버튼이 없거나 비활성이라 헛클릭이 없다 |
| 구현량 | 가장 적다(설정으로 핸들러 등록을 끈다) | 검사 한 줄, 오류 코드 1개, 테스트 | 나 + 생성 응답에 칸 1개, 계약 §2.0 행 1개, 테스트 2개. 다시 보기(NSU-86)는 같은 응답 조립을 써서 따로 할 일이 없다 |

- 다를 고른 이유: 사용자 경험(스위치가 꺼진 동안 헛클릭이 없다)과 정확성(화면이 누르기 전에 알고, 재배포 틈은 `503`이 받는다)이 낫다. 나머지 관점은 같거나 차이가 작다. 응답 칸 하나를 더하는 일이라 기존 화면을 깨지 않고 되돌리기도 쉽다.
- 화면 설정 API(예: 스위치 값만 따로 주는 `GET` 엔드포인트)는 뺐다. 칸 하나 때문에 엔드포인트와 그 권한·캐시 규칙이 는다.
- 스위치를 `music.playback.*`에 둔 이유: 행사 기준 추천과 즉시 추천(NSU-219)의 재생을 한 스위치로 끄고, 서명하는 곳(`AudioUrls`)이 music에 있다. 설계 중 질문 파일의 이름(`recommendation.playback.enabled`)에서 바꿨다.
- 재시작 없이 바꾸는 스위치(관리자 API, DB 설정)는 뺐다. 관리자 화면이 없고, 스위치를 켜는 일은 NSU-104·`/privacy`와 묶인 배포 결정이라 배포 단위로 바꾸는 편이 맞다. 사고 때 끄려면 재배포 몇 분이 걸린다. 권리 신고에 바로 대응하는 장치는 NSU-104의 차단이다.

### D3 서명 포트

recommendation은 객체 키를 모르고, music은 재생 권한을 모른다. 둘 사이에 어떤 공개 포트를 둘지 정한다.

| 관점 | 가. `AudioUrls.sign(musicId, audioRevision)` (채택) | 나. recommendation이 키를 읽어 `sign(String key)`를 부름 |
|---|---|---|
| 정확성 | 키를 고르는 규칙이 music 한 곳에 있다. 그 revision 행이 없으면 `404 MUSIC_NOT_FOUND`다 | recommendation이 `music_audio_revisions`와 키 형식을 알아야 한다. 같은 규칙을 두 모듈이 지켜야 한다 |
| 보안 | 서명할 수 있는 키가 `music_audio_revisions`의 원본뿐이다(V19 CHECK). 권리 서류(`private/rights-evidence/`)를 서명할 길이 코드에 없다 | 어떤 키든 서명할 수 있다. 권리 서류 키를 넘기는 실수를 코드가 막지 못하고 IAM만 막는다 |
| 성능 | 차이 없음(기본키 조회 1번과 로컬 서명) | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | NSU-219가 같은 메서드를 쓴다 | NSU-219도 키 조회를 따로 만든다 |
| 운영 부담 | 서명 설정과 실패 로그가 music 한 곳에 있다 | 두 모듈에 나뉜다 |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | 공개 타입 2개(`AudioUrls`, `SignedAudioUrl`) | 공개 타입 1개와 recommendation 쪽 SQL |

- 가를 고른 이유: 보안(원본 음원만 서명할 수 있다)과 정확성(키 규칙이 한 곳)이 낫고, 구현량 차이는 공개 타입 하나다.
- `S3Presigner`를 빈으로 내놓지 않고 `AudioUrls`가 가진다. 빈이면 다른 모듈이 주입받아 아무 키나 서명할 수 있기 때문이다. 테스트가 컨텍스트에 `S3Presigner` 빈이 없음을 확인한다(S5).
- 서명은 로컬 계산이라 서버가 S3를 부르지 않는다. 브라우저가 주소로 원본을 받을 때 S3는 서명한 주체(서버 자격 증명)의 권한을 보므로, 서버 자격 증명에 `private/ai-samples/`의 `s3:GetObject`가 있어야 한다(runbook D2. 음원 등록이 배포에 들어갈 때 이미 더한다).
- `sign`은 상태 조건 없이 그 revision의 키를 찾는다. 재생 권한은 부르는 쪽(D6)이 먼저 판정한다. music이 판정을 다시 하면 "보여도 되는 곡"의 판정식이 둘이 된다.
- 판정(tx1)과 서명 사이에 생기는 일: 권리 신고로 곡이 중단되면 NSU-104가 발급된 주소를 끊는 범위에 든다. 새 revision이 ACTIVE가 되면 tx2가 알아채고 새 revision을 다시 서명한다(D8, 2026-12-08 PR #370 리뷰).

### D4 만료 시각

시연 서버는 AWS EC2이고(2026-12-07 사용자 결정), 서버는 IAM 역할(인스턴스 프로필)의 임시 자격 증명으로 서명한다(runbook D2). 임시 자격 증명으로 서명한 주소는 서명 기간이 남아도 그 자격 증명이 만료되면 함께 끊긴다. 그래서 "발급 후 10분"을 그대로 약속하지 않는다.

| 관점 | 가. 발급 시각 + 설정값을 마지막 시각으로 주고, 일찍 끊기면 다시 받음 (채택) | 나. 설정값과 자격 증명 만료 중 이른 쪽 | 다. 오래 사는 IAM 사용자 키로 서명 |
|---|---|---|---|
| 정확성 | 자격 증명이 먼저 바뀌면 `expiresAt` 전에 끊길 수 있다. 계약이 그렇다고 적고 화면이 다시 받는다 | 자격 증명 만료를 SDK의 자격 증명 공급자에서 읽어야 한다. 갱신 시점이 SDK 안쪽 정책이라 계산이 맞지 않을 수 있다 | 10분을 지킨다 |
| 보안 | 차이 없음(IAM 역할 그대로) | 가와 같다 | 오래 사는 접근 키를 서버 비밀 값으로 둬야 해 유출 피해가 크다 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 없다 | 자격 증명 공급자 종류마다 동작이 다르다 | 키 교체 절차가 생긴다 |
| 사용자 경험 | 드물게 재생 중 끊기면 화면이 다시 받아 이어서 재생한다(§2.5의 기존 문장) | 남은 시간이 짧은 주소를 받을 수 있다 | 끊김이 없다 |
| 구현량 | 가장 적다 | SDK 공급자에 기대는 코드 | IAM 사용자, 비밀 값, 교체 절차 |

- 가를 고른 이유: 보안(오래 사는 키를 두지 않는다)과 운영 부담이 낫다. 끊기는 경우는 드물고, 화면은 이미 끊기면 다시 받는다.- 발급 시각은 서버 `Clock`의 지금을 초 아래에서 버린 값이다. 응답 형식(00 §4)이 초까지이고, 재생 기록과 응답의 `expiresAt`을 같은 값으로 두기 위해서다. 실제 서명 시각은 그보다 늦거나 같으므로, 자격 증명이 바뀌지 않으면 주소는 `expiresAt`까지 쓸 수 있다.
- 설정값은 1분 이상 10분 이하다. 상한 10분은 SSOT `STORAGE-103`이다. 하한 1분은 tx2가 잠금을 기다리는 시간(잠금마다 3초, 잠금 3개)보다 충분히 길게 잡았다. 1초처럼 짧으면 응답한 주소가 이미 만료될 수 있다(2026-12-07 설계 리뷰). 범위 밖이면 서버가 시작하지 않는다. 하한은 서명부터 응답까지의 전체 시간을 묶지 못하므로, 만료가 가까운 주소는 tx2의 남은 시간 검사(D8)가 막는다.

### D5 요청 한도

| 관점 | 가. 공용 장치 `AUDIO_URL(MEMORY_FALLBACK)`, 30건 뒤 2초마다 1건 (채택) | 나. 계약 원안대로 Redis 1분 고정 창 카운터를 따로 만듦 | 다. 공용 장치, `REJECT` |
|---|---|---|---|
| 정확성 | GCRA라 창 경계에 요청이 몰려도 한도의 두 배가 되지 않는다 | 창 경계 앞뒤로 1분 안에 60건까지 받는다 | 가와 같다 |
| 보안 | Redis 장애 때도 서버 메모리로 센다(서버마다 `max(1, floor(30 ÷ 서버 수))`건, 간격은 서버 수배) | 같은 대체를 따로 만들어야 한다 | 장애 때 거절한다. 재생 기록은 PostgreSQL에만 써서 Redis로 지킬 외부 비용이 없다 |
| 성능 | Redis 왕복 1번(기존 장치) | Redis 왕복 1번 | 가와 같다 |
| 메모리 | 메모리 대체 항목 상한(`memory-max-entries`)을 함께 쓴다 | 별도 카운터 | 없다 |
| 확장성 | 서버 수 설정(`server-count`)으로 나눈다 | 따로 구현한다 | 가와 같다 |
| 운영 부담 | 설정 파일 한 곳, 기존 장애 경보 | 장치가 두 벌 | Redis 장애 동안 재생 전체가 멈춘다 |
| 사용자 경험 | 곡을 빠르게 넘겨 들어도 30건까지 바로 받고, 그 뒤 2초마다 1건이다 | 분당 30건을 넘으면 길게는 1분을 기다린다 | Redis 장애 동안 재생할 수 없다 |
| 구현량 | 상수 1개, 설정 2줄, 애너테이션 1개 | 카운터와 메모리 대체 구현 | 가와 같다 |

- 가를 고른 이유: 정확성·운영 부담·사용자 경험이 낫고 구현량이 가장 적다. 계정별 한도 장치는 "PostgreSQL에만 쓰는 요청"을 `MEMORY_FALLBACK`으로 정했다(user_request_limit/00). 장애 때 막지 않는 이유는 §2.5에 이미 있다(재생은 핵심 기능이고, 들을 수 있는 곡은 생성 횟수로 묶여 있으며, 발급마다 기록이 남는다).
- 숫자: 평균은 계약 원안과 같은 분당 30건이다. 추천 결과는 최대 100곡이고 화면은 10곡을 먼저 보여 준다. 30건이면 첫 화면을 세 번 넘겨 들을 수 있다. 측정한 값이 아니며, 시연 뒤 재생 기록으로 다시 본다.
- 한도는 응답과 관계없이 센다(user_request_limit/00, 00 §8). 스위치가 꺼진 서버의 `503`도 1건이다. 꺼진 서버에 반복 요청이 와도 DB에 닿지 않는다.
- 1,830건은 Redis가 셀 때의 상한이다. Redis 장애 중에는 서버마다 메모리로 세고, 메모리 항목 상한(`memory-max-entries`)이 차면 새 계정의 요청을 세지 않고 통과시킨다(user_request_limit/00 §6). 그동안은 상한을 보장하지 않는다(2026-12-07 설계 리뷰). 받아들이는 이유: 기록은 PostgreSQL에만 쓰여 외부 비용이 없고, 발급마다 재생 기록이 남아 나중에 확인할 수 있다.

### D6 판정

| 관점 | 가. 한 스냅숏에서 순서대로 보고, 곡 판정은 `RecommendationView`의 같은 함수 (채택) | 나. 다시 보기 응답을 통째로 조립한 뒤 그 안에서 곡을 찾음 |
|---|---|---|
| 정확성 | 다시 보기와 같은 함수라 "목록에 보이는 곡 = 재생할 수 있는 곡"이 코드로 묶인다 | 같다 |
| 보안 | 차이 없음(둘 다 등록자 확인 뒤에 본다) | 차이 없음 |
| 성능 | 곡 하나의 지금 사실(곡, 계정·저작권 조건, 아티스트 프로필, 신뢰 프로필)만 읽는다 | 결과의 모든 곡(최대 100곡)과 아티스트 정보를 읽는다 |
| 메모리 | 곡 하나 | 결과 전체 |
| 확장성 | 요청마다 고정 비용이다 | 결과 크기에 비례한다 |
| 운영 부담 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | 판정 함수를 곡 하나에 쓰는 메서드 하나 | 가장 적다(기존 조립을 쓴다) |

- 가를 고른 이유: 성능·메모리·확장성이 낫다. 재생은 다시 보기보다 자주 부른다(곡마다, 만료마다).
- 받아들이는 비용: 판정에 쓰지 않는 신뢰 프로필도 `currentFacts`가 함께 읽는다. 곡 하나라 조회 1번이다. 판정에 필요한 것만 읽는 조회를 따로 만들면 판정식이 둘로 갈라질 수 있어 택하지 않는다.
- 행사 권한은 event_management/04의 연산 표에 `RECOMMENDATION_RESULT`(잠금 없음, 등록자, 상태 규칙 없음)를 더해 본다. 취소하거나 시작한 행사의 등록자도 결과를 다시 보고 들을 수 있어야 한다(03 §8.4). 남의 PRIVATE 행사는 `404`, 남의 PUBLIC 행사는 `403`이다.
- 최신 결과는 `created_at DESC, id DESC`의 첫 행이다(V20 인덱스와 같은 순서). 같은 시각의 결과가 둘이면 ID가 큰 쪽이 최신이다.

### D7 재생 기록 표

| 관점 | 가. 새 표, `source` 구분, 결과·곡 복합 FK, 행사 칸 없음 (채택) | 나. 가 + 행사 칸(`event_id`) | 다. 구조화 로그로만 남김 |
|---|---|---|---|
| 정확성 | 결과·곡 복합 FK라 "그 결과에 있던 곡"만 기록된다. 행사는 결과에서 찾아 어긋날 수 없다 | 행사 칸과 결과의 행사가 어긋날 수 있고, CHECK로 막을 수 없다 | 로그는 잃을 수 있다 |
| 보안 | 주소를 저장하지 않아 DB가 새도 음원을 받을 수 없다 | 가와 같다 | 로그에 회원 ID가 남고, 탈퇴 때 지울 수 없다(SSOT `AUTH-162`와 어긋남) |
| 성능 | INSERT 1번, 인덱스 2개 | 칸 1개가 늘고 인덱스가 늘 수 있다 | 가장 가볍다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | NSU-219는 `source` 값과 CHECK만 더한다. 결과 칸을 비우면 복합 FK는 검사하지 않는다(MATCH SIMPLE) | 행사 없는 재생에는 행사 칸이 빈다 | 해당 없음 |
| 운영 부담 | 회원별 인덱스로 탈퇴 삭제, 곡별 인덱스로 권리 감사 조회 | 가와 같다 | 감사 조회가 로그 검색이다 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 마이그레이션 1개, INSERT 1개 | 가와 같다 | 로그 1줄 |

- 가를 고른 이유: 정확성(행사가 결과와 어긋나지 않는다)과 보안(탈퇴 때 지울 수 있다)이 낫다. 처리방침의 "주소를 받은 회원, 행사, 곡, 발급 시각"은 결과를 거쳐 모두 남는다.
- 발급한 revision에는 FK를 걸지 않는다. 옛 revision의 원본·행은 보관 정책으로 지워질 수 있고, `recommendation_result_items.audio_revision`도 FK가 없다(V20 선례).
- `music_id` FK는 남긴다. NSU-219의 행(결과 칸이 빔)도 곡을 가리켜야 하기 때문이다.
- 결과·곡 복합 FK의 검사 인덱스(결과 곡 행을 지울 때 쓰는 것)는 두지 않는다. 지금 결과 행을 지우는 코드가 없다. 지우는 작업이 생기면 그 이슈가 더한다(넘기는 것).
- 만료 시각은 발급 시각과 설정값으로 계산되지만 저장한다. 설정값이 나중에 바뀌어도 "그 주소를 언제까지 쓸 수 있었는가"에 답할 수 있다.

### D8 트랜잭션과 순서

| 관점 | 가. 판정(tx1) → 서명(밖) → 기록(tx2) (채택) | 나. 판정·서명·기록을 READ COMMITTED 트랜잭션 하나에서 | 다. 기록을 먼저 쓰고 서명 |
|---|---|---|---|
| 정확성 | 판정은 한 스냅숏이다. 서명이 성공한 뒤에만 기록을 쓰고, 기록이 실패하면 주소를 주지 않는다. tx1과 tx2 사이에 새 결과가 생기면 tx2가 다시 보고 `409`다. 행사가 삭제되거나 권한이 바뀌면 그 요청은 앞선 판정으로 발급된다(수 밀리초의 틈이라 받아들인다) | 판정 쿼리마다 보는 시점이 다르다(스냅숏이 아니다) | 서명이 실패하면 발급하지 않은 기록이 남는다 |
| 보안 | tx2에서 호출자 계정을 `FOR SHARE`로 잠가 탈퇴와 겹치면 기록이 남지 않는다 | 같은 장치가 필요하다 | 가와 같다 |
| 성능 | 서명하는 동안 DB 연결을 잡지 않는다. 트랜잭션이 2개다 | 트랜잭션 1개. 서명 중 자격 증명 갱신(IMDS·STS 호출)이 느리면 그동안 연결과 계정 잠금을 잡는다 | 가와 같다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 연결 점유가 짧다 | 자격 증명 갱신이 느릴 때 연결 풀이 찬다 | 가와 같다 |
| 운영 부담 | 차이 없음 | 차이 없음 | 기록과 실제 발급이 어긋나 감사가 어렵다 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 트랜잭션 2개 | 트랜잭션 1개 | 트랜잭션 2개 |

- 가를 고른 이유: 정확성(서명한 주소만 기록하고, 기록이 없으면 주소도 없다)과 성능·확장성(서명이 DB 연결을 잡지 않는다)이 낫다.
- tx1은 `RecommendationViews.readOnlySnapshot`(읽기 전용, REPEATABLE READ)이다. 원본 키 조회는 `AudioUrls.sign` 안의 자동 커밋 조회 1번이다. revision 행은 만든 뒤 키가 바뀌지 않는다.
- tx2는 READ COMMITTED다. `SET LOCAL lock_timeout = '3s'`(`ResultTable.limitLockWait`) → `AccountWriteAccess.requireActive(callerId)` → 곡 아티스트의 `users` 행 `FOR SHARE` → AI 분석 동의 키의 공유 잠금(`pg_advisory_xact_lock_shared`, `AiConsentTable`과 같은 키) → 최신 결과 다시 확인 → 곡 판정 다시 하기 → 서명한 revision 확인 → 남은 시간 검사 → INSERT 순서다. 공유 잠금이라 같은 아티스트의 재생끼리는 기다리지 않고, 끄기의 배타 잠금과만 서로 기다린다(2026-12-07 설계 리뷰 2회). 탈퇴 트랜잭션이 계정 행을 바꾸는 중이면 `FOR SHARE`가 기다리고, 탈퇴가 커밋되면 `ACTIVE`가 아니어서 `403`이다. 3초 안에 잠금을 못 얻거나(`55P03`) 교착이면(`40P01`) `WARN`과 `503 PLAYBACK_UNAVAILABLE`이다(`Recommendations.isLockTimeout` 선례). 그 밖의 DB 오류는 `500`이다.
- INSERT의 FK 검사는 `users`·`music`·`recommendation_result_items` 행에 `FOR KEY SHARE`를 잡는다. 키가 아닌 칸의 UPDATE와는 겹치지 않는다.
- tx2에서 곡 판정을 다시 하는 이유(2026-12-07 설계 리뷰): tx1과 tx2 사이에 아티스트가 AI 추천을 끄면(동의 철회) 철회 뒤에 새 주소가 나갈 수 있다. 끄기(`AiRecommendationSettings.turnOff`)는 아티스트 계정 행 `FOR SHARE` → 동의 잠금 순서로 잡는다. tx2도 같은 순서로 잡은 뒤 tx1과 같은 `RecommendationView` 판정 함수를 부른다. 철회가 먼저 커밋되면 다시 본 판정이 `404 MUSIC_NOT_FOUND`이고 기록도 주소도 없다. 철회가 늦으면 끄기가 tx2의 커밋을 기다리므로, 주소는 철회 전에 나간 것이다. 아티스트 탈퇴·정지도 계정 행 잠금 때문에 같은 순서가 된다.
- 최신 결과 판정은 tx1과 tx2에서 두 번 한다(2026-12-08 PR #370 리뷰). SSOT `STORAGE-103`은 최신 추천 결과에만 발급한다고 정했다. tx1의 판정만 두면 서명하는 동안(자격 증명 갱신이면 IMDS·STS 호출만큼) 커밋된 새 결과를 놓치고 옛 결과의 곡을 기록한다. tx1의 판정은 서명 비용을 쓰기 전에 거르려고 남긴다. tx2의 판정은 `ResultTable.latestId` 조회 1번이고, 새 결과가 있으면 `409 RECOMMENDATION_OUTDATED`이며 기록도 주소도 없다.
- 경계: 새 결과 저장은 잠그지 않는다. tx2의 다시 본 판정 뒤 커밋 전(수 밀리초)에 커밋된 새 결과에는 옛 결과의 기록이 한 번 더 생길 수 있다. 그 곡은 바로 앞까지 최신 결과에 있던 곡이고 곡 판정은 통과했으므로, 아래 곡 삭제 경계와 같은 종류로 받아들인다. 음원 교체도 잠그지 않는다. tx2의 revision 확인 뒤 커밋 전(수 밀리초)에 새 revision이 ACTIVE가 되면 바로 앞 음원의 주소가 나간다. 교체 직전에 발급한 주소와 같은 종류라 받아들인다.
- 행사 권한은 tx2에서 다시 보지 않는다. 이 API는 행사 등록자만 통과하고, 등록자는 바뀌지 않는다. 그사이 행사가 삭제되면 앞선 판정으로 발급된다(위 표의 정확성 행).
- 경계: 곡 삭제와 권리 신고 중단은 잠그지 않는다. 다시 본 판정 뒤 tx2 커밋 전(수 밀리초)에 커밋된 삭제·중단에는 주소가 한 번 더 나갈 수 있다. 권리 신고 중단은 NSU-104가 발급된 주소까지 끊는다. 아티스트 스스로의 삭제는 이미 발급한 주소를 만료까지 쓰는 것과 같은 위험이다(Consequences).
- 다시 본 판정의 ACTIVE revision이 서명한 revision과 다르면(서명하는 동안 음원이 바뀜) tx2를 기록 없이 끝낸다. 트랜잭션 밖에서 새 ACTIVE revision을 서명하고 tx2를 처음부터 한 번 더 한다. 두 번째 tx2에서도 다르면 `WARN`과 `503 PLAYBACK_UNAVAILABLE`이고 기록도 주소도 없다(2026-12-08 PR #370 리뷰). 응답의 `availability`는 기록한 tx2의 판정이라, 서명하는 동안 바뀐 곡은 `MUSIC_REVISED`다.
  - 바꾼 이유: 처음 설계는 서명한 revision을 그대로 기록하고 응답했다. 그러면 아티스트가 바꾼 뒤의 요청에 옛 소리의 주소와 `AVAILABLE`이 나가, 계약 §2.5의 "발급 시점의 ACTIVE 음원, `MUSIC_REVISED` 안내"와 어긋난다.
  - 클라이언트에 재시도 응답(새 `409` 코드)을 주는 안은 쓰지 않았다. 새 오류 코드와 화면 처리가 늘고, 서명은 로컬 계산이라 서버가 한 번 더 하는 비용이 작다. 다시 서명을 한 번으로 묶어, 음원을 계속 바꾸는 경우에도 요청 하나가 끝없이 돌지 않는다.
- 남은 시간 검사(2026-12-07 설계 리뷰 2회): 잠금 대기는 잠금마다 3초로 묶이지만, 연결 풀 대기와 조회 시간은 따로 쌓인다. 그래서 INSERT 직전에 `expiresAt - 지금`이 30초 미만이면 롤백하고 `WARN`과 `503 PLAYBACK_UNAVAILABLE`을 준다. 기록도 주소도 없다.
- 응답 직전 검사(2026-12-07 설계 리뷰 3회): 커밋 뒤 성공 응답을 만들기 직전에 `지금 ≥ expiresAt`이면 주소 없이 `WARN`과 `503 PLAYBACK_UNAVAILABLE`을 준다. 커밋한 기록 1건은 남는다(서명했지만 전하지 못한 발급의 기록이고, 감사에서는 많이 세는 쪽이라 받아들인다). "만료된 주소를 `200`으로 주지 않는다"를 지키는 장치는 이 검사 하나다. INSERT 직전 검사는 그런 기록이 생기는 일을 줄이는 보조 장치다.
- 지금 코드에는 동의 잠금을 잡은 뒤 `users` 행을 바꾸는 경로가 없다. 그런 경로가 생겨 교착(`40P01`)이 나면 잠금 대기 초과와 같이 `WARN`과 `503`이다.

### D9 탈퇴와 보관 기간

SSOT `AUTH-162`는 탈퇴하면 DB 개인정보를 바로 파기한다고 정했다. authentication/02는 즉시 파기 대상 DB 데이터를 탈퇴 트랜잭션 안에서 처리한다. 재생 기록은 회원 ID와 들은 곡을 묶은 개인정보라 그 대상이다.

| 관점 | 가. 탈퇴 트랜잭션에서 지움 (채택) | 나. 회원 칸을 비워(익명화) 남김 | 다. 초기화 날짜까지 남김 |
|---|---|---|---|
| 정확성 | SSOT `AUTH-162`와 같다 | 누가 받았는지 모르는 기록이라 재생 확인에 쓸 수 없다 | SSOT `AUTH-162`와 어긋난다 |
| 보안 | 탈퇴 뒤 남는 개인정보가 없다 | 곡·결과·시각 조합으로 다시 알아볼 수 있다 | 탈퇴한 회원의 기록이 남는다 |
| 성능 | 탈퇴할 때 DELETE 1번(회원별 인덱스) | UPDATE 1번 | 없다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 탈퇴 절차에 한 줄 | 가와 같다 | 없다 |
| 사용자 경험 | 처리방침에 "탈퇴하면 바로 지웁니다"라고 적을 수 있다 | 차이 없음 | 처리방침이 탈퇴 정책과 달라진다 |
| 구현량 | 트리거 1개와 테스트 | UPDATE 1줄, `user_id` NULL 허용 | 없다 |

- 가는 문서(SSOT)로 정해진다. 이 세션이 고른 것은 지우는 장치다. V25가 `users`에 `AFTER UPDATE OF status` 트리거를 걸어, 상태가 `WITHDRAWN`이 되면 같은 트랜잭션에서 그 회원의 재생 기록을 지운다(V11 `trg_users_withdrawal_delete_artist_profile` 선례). D8의 `FOR SHARE` 때문에 탈퇴가 커밋된 뒤에는 그 회원의 새 기록이 생기지 않으므로, 상태 UPDATE와 함께 지우면 남는 행이 없다.
- 앱 코드의 DELETE로 두지 않는 이유(2026-12-07 설계 리뷰): NSU-167 뒤 앱을 이전 버전으로 되돌리면 그 버전의 탈퇴는 이 표를 몰라 기록을 남긴다. 트리거는 앱 버전, 운영자 SQL, 시연 창구 탈퇴 모두에 걸린다.
- 트리거 함수는 V11처럼 `READ COMMITTED`가 아닌 탈퇴를 롤백한다. REPEATABLE READ의 탈퇴는 tx2가 방금 커밋한 행을 보지 못해 남길 수 있기 때문이다.
- authentication/02는 강석윤 님 문서이고 탈퇴 코드는 NSU-167이 만든다. D4 표의 행(트리거가 지운다)만 NSU-167에 요청한다. 탈퇴 코드는 고치지 않는다.
- 시연 서버의 보관 기간은 처리방침 부록 B대로 초기화 날짜까지다. 탈퇴하지 않은 회원의 기록을 운영 서버에서 얼마나 둘지는 SSOT `AUTH-162` 8항이 NSU-185에 맡긴 감사 기록 보관 기간과 같은 문제라 NSU-185가 정한다. 스위치가 꺼져 있어 지금 막지 않는다.

### D10 시연 공개 쓰기 필터

identity_verification/00은 `DEMO`에서 상태를 바꾸는 메서드(`POST`·`PUT`·`PATCH`·`DELETE`)를 허용 목록 밖 계정에 막는다. 재생 주소 발급은 `GET`인데 재생 기록을 쓴다.

| 관점 | 가. 예외를 더하지 않음 (채택) | 나. 필터가 이 `GET` 경로도 허용 목록으로 막음 |
|---|---|---|
| 정확성 | 기록을 쓰는 사람은 행사 등록자뿐이다. 허용 목록 밖 계정은 행사를 만들 수 없어(`POST /api/v1/events`가 막힌다) 기록에 닿기 전에 `404`·`403`이다 | 같은 결과를 필터가 한 번 더 막는다 |
| 보안 | 허용 목록에서 뺀 뒤에도 행사를 가진 계정은 자기 행사의 재생 기록을 쓸 수 있다. 목록에는 팀 계정만 있고 빼는 일이 드물어 받아들인다 | 그 계정도 막는다 |
| 성능 | 차이 없음 | 차이 없음(`GET`마다 경로를 한 번 비교한다) |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 필터가 메서드 기준 그대로다 | `GET` 예외 목록을 기능마다 관리한다(그 ADR이 기능 목록을 두지 않기로 한 이유와 어긋난다) |
| 운영 부담 | 없다 | 경로 목록 관리 |
| 사용자 경험 | 차이 없음 | 허용 목록에서 빠진 계정이 자기 행사의 추천 곡을 못 듣는다 |
| 구현량 | 없다 | 필터 수정과 테스트 |

- 가를 고른 이유: 정확성은 같고 확장성·운영 부담이 낫다. 즉시 추천은 허용 목록 밖 계정도 쓸 수 있으므로(identity_verification/00), 그 재생(NSU-219)은 그 이슈에서 이 필터와 함께 다시 본다([ADR 04](./04_instant_recommendation_playback.md) D10: 예외를 두지 않는다).

### D11 로그와 캐시

- 주소에는 서명과 임시 자격 증명의 세션 토큰이 들어 있다. 주소를 가진 사람은 만료까지 원본을 받을 수 있다. 그래서 주소를 로그, 예외 메시지, `toString`에 남기지 않는다. 주소를 담는 타입(`SignedAudioUrl`, `AudioUrlResponse`)은 `toString`에서 주소를 가린다. 로그 수준을 DEBUG로 올리면 프레임워크가 응답 객체를 `toString`으로 남길 수 있기 때문이다.
- 발급 성공마다 `INFO`를 남기지 않는다. 재생 기록이 그 역할을 하고, 로그에 남긴 회원 ID는 탈퇴 때 지울 수 없다(D9).
- 잠금 대기 초과는 `WARN`이다. 운영자가 할 일이 없는 일시 혼잡이기 때문이다(ADR 00의 저장 잠금 선례). 서명 실패는 `ERROR`다. 자격 증명이나 설정 문제라 운영자가 고쳐야 한다.
- 원본 응답 캐시(2026-12-07 설계 리뷰 2회): S3가 원본을 내줄 때의 머리글은 서버 응답과 별개다. 지금 원본은 `Cache-Control` 없이 올라간다(`S3PrivateObjectStore.put`).
  - 장치는 객체 메타데이터다. `S3PrivateObjectStore.put`이 `cacheControl("no-store")`를 넣는다. S3는 저장한 `Cache-Control`을 `200`과 `Range` 요청의 `206` 응답에 모두 싣는다.
  - 응답 머리글 지정(`GetObjectRequest.responseCacheControl("no-store")`, SDK 2.59.15에 있음)만으로는 부족하다. AWS 문서는 이 지정을 `200 OK`에서만 보장하고, 브라우저의 `<audio>`는 `Range` 요청을 보낸다. 그래서 이 지정은 메타데이터가 없는 원본의 `200`을 위한 보조 장치로만 둔다.
  - 이 PR 전에 올린 원본(PR #335 배포 뒤 올라간 것)에는 메타데이터가 없다. 스위치를 켜기 전에 `private/ai-samples/`의 객체에 메타데이터를 넣고(제자리 복사, `Content-Type` 유지), 배포에서 쓰는 저장소에서 `200`·`206` 응답을 확인한다(runbook §2.4 S15). LocalStack 테스트(S3)는 배포 저장소의 확인을 대신하지 않는다.
- 응답 캐시: 지금은 Spring Security 기본 보안 머리글이 응답의 `Cache-Control`에 `no-store`를 넣는다. 주소가 브라우저·중간 캐시에 남지 않게 하는 장치는 이것 하나다. 보안 설정을 바꿔 이 머리글이 빠지면 테스트(P9)가 실패한다.

---

## 설계 상세

### 요청 흐름

```text
GET /api/v1/events/{eventId}/recommendations/{recommendationId}/music/{musicId}/audio-url
1. 인증                                        401 AUTHENTICATION_REQUIRED (Spring Security)
2. 계정별 한도 AUDIO_URL                        429 TOO_MANY_REQUESTS + Retry-After (@UserRequestLimit, 본문보다 먼저)
3. 재생 스위치                                  503 PLAYBACK_UNAVAILABLE (핸들러 첫 줄 recommendations.requirePlayback())
4. 경로 형식(소문자 UUID)                       400 INVALID_EVENT_ID → INVALID_RECOMMENDATION_ID → INVALID_MUSIC_ID
5. tx1 읽기 스냅숏(읽기 전용, REPEATABLE READ)
   a. 행사 권한 RECOMMENDATION_RESULT          404 EVENT_NOT_FOUND / 403 ACCESS_DENIED
   b. 그 행사의 결과인가 (results.exists)       404 RECOMMENDATION_NOT_FOUND
   c. 최신 결과인가 (results.latestId)          409 RECOMMENDATION_OUTDATED
   d. 결과에 그 곡이 있는가 (results.findItem)  404 MUSIC_NOT_FOUND
   e. 지금 보여도 되는 곡인가 (views.playable)  404 MUSIC_NOT_FOUND. AVAILABLE / MUSIC_REVISED를 정한다
6. 서명(트랜잭션 밖) audioUrls.sign(musicId, 지금 ACTIVE revision)
                                               404 MUSIC_NOT_FOUND(그 revision 행이 없음) / 503 PLAYBACK_UNAVAILABLE(서명 실패)
7. tx2(READ COMMITTED) lock_timeout 3s → requireActive(호출자) → 아티스트 계정 FOR SHARE → 동의 공유 잠금 → 최신 결과 다시 → 곡 판정 다시 → 서명한 revision과 같은가 → 남은 시간 ≥ 30초 → INSERT
                                               403 ACCESS_DENIED(호출자가 ACTIVE 아님) / 409 RECOMMENDATION_OUTDATED(새 결과가 저장됨) / 404 MUSIC_NOT_FOUND(곡을 더 보여 줄 수 없음)
                                               revision이 다르면 기록 없이 롤백 → 새 revision으로 6·7을 한 번 더. 또 다르면 503 PLAYBACK_UNAVAILABLE
                                               / 503 PLAYBACK_UNAVAILABLE(55P03·40P01·남은 시간 부족) / 500(그 밖)
8. 응답 직전 지금 ≥ expiresAt이면                503 PLAYBACK_UNAVAILABLE(기록은 남음)
9. 200 {url, expiresAt, availability}
```

### 바뀌는 파일

| 파일 | 변경 | 비고 |
|---|---|---|
| `music/AudioUrls.java` | 새 파일. 공개 포트(D3) | lombok 목록에 더한다 |
| `music/SignedAudioUrl.java` | 새 파일. 공개 record, `toString`에서 주소를 가린다 | lombok 목록에 더한다 |
| `music/MusicProperties.java` | `Playback` 중첩 설정과 기동 검사(D2·D4) | |
| `music/MusicConfig.java` | `AudioUrls` 빈(`destroyMethod = "close"`). 재생 스위치가 켜져 있을 때만 그 안에서 `S3Presigner`를 만든다(꺼져 있으면 만들지 않고 `sign`은 `503 PLAYBACK_UNAVAILABLE`): `musicS3Client`와 같은 region, endpoint가 있으면 `endpointOverride`와 path-style. 사용자 지정 `S3Configuration`을 넘기므로 `checksumValidationEnabled(false)`를 함께 둔다(그래야 브라우저가 쓸 수 있는 주소다) | |
| `music/MusicTable.java` | `(musicId, audioRevision)`의 `object_key` 조회 | 자동 커밋 조회 |
| `resources/config/music.properties` | `music.playback.enabled`, `music.playback.url-ttl` | |
| `recommendation/result/Recommendations.java` | `requirePlayback()`, `isPlaybackEnabled()`, `audioUrl(...)`(D6·D8) | |
| `recommendation/result/RecommendationController.java` | `GET …/audio-url` 핸들러, `@UserRequestLimit(AUDIO_URL)`, 경로 형식 검사, `@ApiResponse`, 생성 응답에 `isPlaybackEnabled` | |
| `recommendation/result/RecommendationResponse.java` | `isPlaybackEnabled` 칸, `of(view, isPlaybackEnabled)` | |
| `recommendation/result/AudioUrlResponse.java` | 새 파일. 응답 record, `toString`에서 주소를 가린다 | lombok 목록에 더한다 |
| `recommendation/result/IssuedAudioUrl.java` | 새 파일. 서비스 결과(서명 주소, `availability`) | lombok 목록에 더한다 |
| `recommendation/result/PlayableAudio.java` | 새 파일. 지금 revision과 `availability` | lombok 목록에 더한다 |
| `recommendation/result/RecommendationView.java` | `static Optional<PlayableAudio> playable(MusicRevision stored, CurrentFacts now)`. `isShowable`·`availability`를 그대로 쓴다 | |
| `recommendation/result/RecommendationViews.java` | `playable(MusicRevision stored)`. tx1과 tx2 안에서 부르고 트랜잭션을 열지 않는다 | |
| `recommendation/result/ResultTable.java` | `exists`, `latestId`, `findItem` | |
| `recommendation/result/AudioUrlIssuanceTable.java` | 새 파일. INSERT(`Propagation.MANDATORY`, UUIDv7) | lombok 목록에 더한다 |
| `artist/airecommendation/AiConsentLocks.java` | 새 공개 클래스. `lockForRead(artistId)`: 계정 행 `FOR SHARE` → 동의 키의 공유 잠금(`pg_advisory_xact_lock_shared`, 키 식은 `AiConsentTable`과 같다) | lombok 목록에 더한다 |
| `music/S3PrivateObjectStore.java` | `put`이 `cacheControl("no-store")`를 넣는다(D11) | |
| `event/application/EventAccess.java` | `Operation.RECOMMENDATION_RESULT(Lock.NONE, Who.OWNER, State.ANY)` | |
| `event/recommendation/EventRecommendationInputService.java` | `requireRecommendationResultAccess(eventId, userId)` | |
| `global/requestlimit/RequestBudget.java` | `AUDIO_URL(OutagePolicy.MEMORY_FALLBACK)` | |
| `resources/config/user-request-limit.properties` | `audio-url.capacity=30`, `audio-url.refill-every=PT2S` | |
| `global/exception/ErrorCode.java` | 코드 4개(아래) | **다른 사람이 만든 파일(강석윤 님)**. PR 특이사항 |
| `resources/db/migration/V25__create_audio_url_issuances.sql` | 새 표와 탈퇴 트리거 | 설계 때 임시 V24였고 #367(V24 게시판) 머지 뒤 V25로 바꿨다 |
| 탈퇴 코드(NSU-167) | 고치지 않는다. 재생 기록은 V25 트리거가 지운다 | |
| `test/.../global/config/OpenApiDocsIntegrationTest.java` | 새 경로와 생성 응답 칸 | 공유 파일. 고치기 전에 지휘 세션에 알린다 |
| `test/.../global/requestlimit/UserRequestLimitPropertiesTest.java`·`RedisFixture.java` | `AUDIO_URL` | |
| `test/resources/lombok-style-files.txt` | 새 운영 파일 7개 | 공유 파일. 머지 직전 한 커밋 |
| `test/.../recommendation/result/AudioUrlApiIntegrationTest.java` | 새 파일. P1~P15 | |
| music 테스트(`AudioUrlsIntegrationTest` 등) | 새 파일. S1~S6. S3·S4는 LocalStack | `S3PrivateObjectStoreIntegrationTest`의 LocalStack 선례 |

### 타입 스케치

```java
// ── music (공개) ──
/** 원본 음원의 재생 주소(API 02 §2.5, ADR recommendation_generation/03 D3). 서명하는 것은 music_audio_revisions의 원본뿐이다. 재생 권한은 부르는 쪽이 먼저 판정한다. */
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class AudioUrls {
    private final MusicProperties.Playback playback;
    private final S3Presigner presigner; // 빈이 아니다. close()에서 닫는다
    private final String bucket;
    private final MusicTable table;
    private final Clock clock;

    public boolean isEnabled();

    /**
     * 꺼져 있으면 503 PLAYBACK_UNAVAILABLE. 그 revision 행이 없으면 404 MUSIC_NOT_FOUND.
     * 서명이 실패하면(SdkException) ERROR 로그와 503 PLAYBACK_UNAVAILABLE. 트랜잭션 밖에서 부른다.
     * issuedAt = clock.instant()를 초 아래에서 버린 값, expiresAt = issuedAt + urlTtl, signatureDuration = urlTtl.
     * GetObjectRequest에 responseCacheControl("no-store")를 넣는다(200 응답의 보조 장치. 206은 객체 메타데이터가 맡는다, D11).
     */
    public SignedAudioUrl sign(UUID musicId, long audioRevision);

    void close(); // @Bean(destroyMethod = "close")
}

/** 주소는 toString에 남기지 않는다(D11). */
public record SignedAudioUrl(String url, Instant issuedAt, Instant expiresAt) {
    @Override
    public String toString() {
        return "SignedAudioUrl[url=<masked>, issuedAt=" + issuedAt + ", expiresAt=" + expiresAt + "]";
    }
}

// MusicProperties
record Playback(boolean enabled, Duration urlTtl) {
    // 1분 ≤ urlTtl ≤ 10분(SSOT STORAGE-103, D4). 아니면 IllegalStateException("music.playback.url-ttl은 1분 이상 10분 이하여야 한다")
}
// MusicProperties 생성자: playback.enabled() && !storage.enabled()면
//   IllegalStateException("music.playback.enabled=true면 music.storage.enabled=true여야 한다")

// ── artist.airecommendation (공개) ──
/** AI 추천 끄기(turnOff)와 같은 순서로 아티스트를 잠근다. 다른 모듈이 동의 상태를 다시 읽기 전에 부른다(ADR recommendation_generation/03 D8). */
@RequiredArgsConstructor
public class AiConsentLocks {
    /** 계정 행 FOR SHARE → 동의 키의 공유 advisory lock(pg_advisory_xact_lock_shared). 키 식은 AiConsentTable.LOCK_SETTING_SQL과 같다.
     *  재생끼리는 서로 막지 않고, 끄기(배타 잠금)와만 서로 기다린다. Propagation.MANDATORY. */
    public void lockForRead(UUID artistId);
}

// ── recommendation.result ──
public class Recommendations {
    /** 재생 스위치가 꺼져 있으면 503 PLAYBACK_UNAVAILABLE. 핸들러의 첫 줄에서 부른다. */
    void requirePlayback();
    boolean isPlaybackEnabled();
    /** D6 판정(tx1) → 서명 → 기록(tx2: 호출자·아티스트 잠금 → 곡 판정 다시 → INSERT). */
    IssuedAudioUrl audioUrl(UUID eventId, UUID recommendationId, UUID musicId, UUID callerId);
}

record IssuedAudioUrl(SignedAudioUrl url, RecommendationView.Availability availability) {} // toString은 SignedAudioUrl이 가린다
record PlayableAudio(UUID artistId, MusicRevision current, RecommendationView.Availability availability) {} // artistId: tx2가 잠글 아티스트

// RecommendationView: 다시 보기와 같은 판정(isShowable)과 음원 변경 판정(availability)을 곡 하나에 쓴다
static Optional<PlayableAudio> playable(MusicRevision stored, CurrentFacts now);
// RecommendationViews: tx1과, 잠금을 잡은 tx2에서 부른다. 곡 하나의 currentFacts만 읽는다
Optional<PlayableAudio> playable(MusicRevision stored);

// ResultTable
boolean exists(UUID resultId, UUID eventId);
Optional<UUID> latestId(UUID eventId); // ORDER BY created_at DESC, id DESC LIMIT 1
Optional<MusicRevision> findItem(UUID resultId, UUID musicId); // 저장한 audio_revision

// AudioUrlIssuanceTable (package-private). source = EVENT_RECOMMENDATION, id = UUIDv7
@Transactional(propagation = Propagation.MANDATORY)
void insertEventRecommendation(UUID userId, UUID resultId, MusicRevision issued, SignedAudioUrl url);

// 응답
record AudioUrlResponse(String url, String expiresAt, RecommendationView.Availability availability) {
    static AudioUrlResponse of(IssuedAudioUrl issued); // expiresAt은 RecommendationResponse와 같은 +09:00 형식
    @Override
    public String toString(); // url을 가린다
}

// ── event ──
// EventAccess.Operation
RECOMMENDATION_RESULT(Lock.NONE, Who.OWNER, State.ANY),
// EventRecommendationInputService. tx1 안에서 부른다. 404 EVENT_NOT_FOUND → 403 ACCESS_DENIED
public void requireRecommendationResultAccess(UUID eventId, UUID userId);

// ── ErrorCode (강석윤 님 파일) ──
INVALID_RECOMMENDATION_ID("INVALID_RECOMMENDATION_ID", HttpStatus.BAD_REQUEST, "추천 결과 ID 형식이 올바르지 않습니다."),
RECOMMENDATION_NOT_FOUND("RECOMMENDATION_NOT_FOUND", HttpStatus.NOT_FOUND, "추천 결과를 찾을 수 없습니다."),
RECOMMENDATION_OUTDATED("RECOMMENDATION_OUTDATED", HttpStatus.CONFLICT, "더 최근 추천 결과가 있습니다. 목록을 새로 불러와 주세요."),
PLAYBACK_UNAVAILABLE("PLAYBACK_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "지금은 곡을 재생할 수 없습니다."),
```

- 핸들러는 `recommendations.requirePlayback()` 다음에 경로를 `eventId` → `recommendationId` → `musicId` 순서로 해석한다(기존 `eventId(String)` 방식). `RECOMMENDATION_NOT_FOUND`는 다시 보기(NSU-86)도 쓴다.

### 재생 기록 표 (V25)

```sql
-- 재생 기록 (API 02 §2.5, ADR recommendation_generation/03 D7, NSU-87)
-- 새 표와 users의 탈퇴 트리거를 만든다. FK와 트리거는 참조 표(users, music, recommendation_result_items)에 SHARE ROW EXCLUSIVE 잠금을 잠깐 잡는다.
-- 3초 안에 못 얻으면 마이그레이션을 실패시켜 뒤따르는 요청이 줄을 서지 않게 한다(V20 선례).
-- 앱을 되돌릴 때는 표와 트리거를 남긴다. 이전 버전은 이 표를 읽거나 쓰지 않고, 탈퇴 삭제는 트리거라 이전 버전에서도 걸린다.
SET LOCAL lock_timeout = '3s';

CREATE TABLE audio_url_issuances (
    id                       UUID                     PRIMARY KEY,
    source                   VARCHAR(32)              NOT NULL,
    user_id                  UUID                     NOT NULL REFERENCES users (id),
    recommendation_result_id UUID,
    music_id                 UUID                     NOT NULL REFERENCES music (id),
    audio_revision           BIGINT                   NOT NULL,
    issued_at                TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at               TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT fk_audio_url_issuances_result_item FOREIGN KEY (recommendation_result_id, music_id)
        REFERENCES recommendation_result_items (result_id, music_id),
    CONSTRAINT ck_audio_url_issuances_source CHECK (source IN ('EVENT_RECOMMENDATION')),
    CONSTRAINT ck_audio_url_issuances_event_result CHECK (
        source <> 'EVENT_RECOMMENDATION' OR recommendation_result_id IS NOT NULL
    ),
    CONSTRAINT ck_audio_url_issuances_audio_revision CHECK (audio_revision >= 1),
    CONSTRAINT ck_audio_url_issuances_expiry CHECK (expires_at > issued_at)
);

-- 탈퇴 삭제(D9)와 회원별 조회
CREATE INDEX idx_audio_url_issuances_user ON audio_url_issuances (user_id, issued_at);
-- 곡별 조회(권리 신고 대응 때 그 곡의 주소를 받은 회원 찾기). 곡은 소프트 삭제라 FK 검사에는 쓰이지 않는다
CREATE INDEX idx_audio_url_issuances_music ON audio_url_issuances (music_id, issued_at);

-- 탈퇴하면 그 회원의 재생 기록을 같은 트랜잭션에서 지운다(D9, V11 선례). 앱 버전과 탈퇴 경로에 관계없이 걸린다.
-- 표는 트리거가 걸린 users와 같은 스키마에서 찾고, 함수의 search_path를 고정한다(V11과 같은 이유).
CREATE FUNCTION delete_audio_url_issuances_on_withdrawal() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    -- REPEATABLE READ 이상이면 기록 쪽(tx2)이 방금 커밋한 행을 이 DELETE가 보지 못해 남길 수 있다. 그런 탈퇴는 롤백한다.
    IF current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION '탈퇴 처리는 READ COMMITTED 트랜잭션에서 해야 한다: %',
            current_setting('transaction_isolation');
    END IF;
    EXECUTE format('DELETE FROM %I.audio_url_issuances WHERE user_id = $1', TG_TABLE_SCHEMA)
        USING NEW.id;
    RETURN NULL;
END;
$$;

CREATE TRIGGER trg_users_withdrawal_delete_audio_url_issuances
    AFTER UPDATE OF status ON users
    FOR EACH ROW
    WHEN (NEW.status = 'WITHDRAWN')
    EXECUTE FUNCTION delete_audio_url_issuances_on_withdrawal();
```

- 롤백: 앱을 이전 버전으로 되돌려도 표와 트리거는 남긴다. 이전 버전은 이 표를 모르지만, 탈퇴 삭제는 트리거라 그대로 걸린다. 표를 지워야 하면 `DROP TRIGGER trg_users_withdrawal_delete_audio_url_issuances ON users` → `DROP FUNCTION delete_audio_url_issuances_on_withdrawal()` → `DROP TABLE audio_url_issuances` 순서이고, 다른 표가 이 표를 참조하지 않는다.

### 설정

```properties
# music.properties — 재생 주소(ADR recommendation_generation/03 D2·D4). 켜려면 music.storage.enabled=true여야 한다.
music.playback.enabled=${MUSIC_PLAYBACK_ENABLED:false}
# 주소의 서명 기간. 1분 이상 10분 이하(SSOT STORAGE-103, D4).
music.playback.url-ttl=PT10M

# user-request-limit.properties — 곡 재생 주소(02 §2.5, D5). 측정한 최적값이 아니다.
user-request-limit.budgets.audio-url.capacity=30
user-request-limit.budgets.audio-url.refill-every=PT2S
```

### 테스트 기준

API 통합 테스트(`AudioUrlApiIntegrationTest`, Testcontainers PostgreSQL·Redis, 고정 `Clock`, 시험용 자격 증명으로 서명):

| # | 동작 | 확인 |
|---|---|---|
| P1 | 스위치가 꺼진 서버에 등록자가 요청한다. 형식이 틀린 경로로도 요청한다 | 둘 다 `503 PLAYBACK_UNAVAILABLE`, `Retry-After` 없음, 재생 기록 0건 |
| P2 | 스위치가 꺼진 서버와 켜진 서버에서 추천을 생성한다 | 생성 응답의 `isPlaybackEnabled`가 각각 `false`·`true` |
| P3 | 같은 계정이 31번 요청한다(`404`로 끝나는 요청을 섞는다) | 31번째가 `429`와 2초 이하의 `Retry-After`다(Redis 정상). `404` 응답도 1건으로 센다 |
| P4 | 세 ID의 형식을 하나씩 틀리게, 그리고 모두 틀리게 보낸다 | 각각 `400 INVALID_EVENT_ID`·`INVALID_RECOMMENDATION_ID`·`INVALID_MUSIC_ID`. 모두 틀리면 `INVALID_EVENT_ID` |
| P5 | 없는 행사, 삭제한 행사, 남의 PRIVATE 행사 / 남의 PUBLIC 행사 / 취소하거나 시작한 자기 행사 | `404 EVENT_NOT_FOUND` / `403 ACCESS_DENIED` / `200` |
| P6 | 없는 `recommendationId`, 다른 행사의 결과 ID | `404 RECOMMENDATION_NOT_FOUND` |
| P7 | 같은 행사에 결과를 새로 저장한 뒤 옛 결과로 요청한다. `created_at`이 같은 두 결과로도 요청한다 | `409 RECOMMENDATION_OUTDATED`. 같은 시각이면 ID가 큰 쪽만 `200` |
| P8 | 결과에 없는 곡, 그리고 다시 보기에서 빠지는 곡(삭제, 권리 신고로 중단, ACTIVE revision 없음, 아티스트가 AI 추천을 끔, 계정·저작권 조건 실패, 아티스트 프로필 없음) | 모두 `404 MUSIC_NOT_FOUND`, 재생 기록 0건 |
| P9 | 성공 | `200`. `url`이 그 revision의 `object_key`를 가리키는 서명 주소다. `expiresAt` = 고정 `Clock` 시각(초) + 10분, `+09:00` 형식. `availability = AVAILABLE`. `Cache-Control`에 `no-store`. 재생 기록 1건(회원, 결과, 곡, revision, 발급·만료 시각이 응답과 같다) |
| P10 | 저장한 `audioRevision`과 지금 ACTIVE revision이 다르다 | `200`, `availability = MUSIC_REVISED`, 주소와 기록의 revision이 지금 ACTIVE revision이다 |
| P11 | tx1을 통과한 뒤 tx2 전에 호출자 계정의 `status`를 `WITHDRAWN`으로 바꾼다 | `403 ACCESS_DENIED`, 재생 기록 0건 |
| P12 | 다른 트랜잭션이 호출자의 `users` 행을 `FOR UPDATE`로 잡고 있다 | 약 3초 뒤 `503 PLAYBACK_UNAVAILABLE`, `WARN` 1줄, 재생 기록 0건 |
| P13 | 서명이 실패한다(자격 증명을 찾지 못하는 서명기) | `503 PLAYBACK_UNAVAILABLE`, `ERROR` 1줄, 재생 기록 0건 |
| P14 | tx2의 커밋이 실패한다(테스트 listener) | `500`, 응답에 주소가 없다 |
| P15 | P9·P12·P13의 로그 전체 | 주소 문자열(`X-Amz-Signature`)이 없다 |
| P16 | tx1을 통과한 뒤 tx2 전에 곡 아티스트가 AI 추천을 끄고 커밋한다. 같은 자리에서 곡 아티스트를 `WITHDRAWN`으로 바꾼다 | 둘 다 `404 MUSIC_NOT_FOUND`, 응답에 주소가 없고 재생 기록 0건 |
| P17 | 곡 아티스트의 끄기 트랜잭션이 동의 잠금을 잡은 채 커밋하지 않았다. tx2가 기다리는 동안 그 트랜잭션이 커밋한다 | tx2가 커밋을 기다린 뒤 `404 MUSIC_NOT_FOUND`, 재생 기록 0건 |
| P18 | (가) 서명한 뒤 tx2의 INSERT 전에 시험용 `Clock`을 `expiresAt` 30초 전 이후로 옮긴다. (나) tx2 커밋 뒤 응답을 만들기 전에 `Clock`을 `expiresAt`으로 옮긴다 | 둘 다 `503 PLAYBACK_UNAVAILABLE`, `WARN` 1줄, 응답에 주소가 없다. 재생 기록은 (가) 0건, (나) 1건 |
| P19 | 같은 아티스트의 두 곡에 대한 요청 두 건. 한 건이 tx2에서 동의 공유 잠금을 잡은 채 멈춰 있다 | 다른 한 건은 기다리지 않고 `200`이다. 그동안 끄기는 두 건이 끝날 때까지 기다린다 |
| P20 | 서명한 뒤 tx2 전에 같은 행사의 새 결과를 저장하고 커밋한다 | `409 RECOMMENDATION_OUTDATED`, 응답에 주소가 없고 재생 기록 0건 |
| P21 | 저장한 revision 1이 ACTIVE일 때 서명한 뒤 tx2 전에 revision 2를 ACTIVE로 바꾼다 | `200`, `availability = MUSIC_REVISED`, 주소와 기록의 revision이 2다. 서명은 2번(revision 1, 2), 재생 기록 1건 |
| P22 | P21에서 revision 2를 다시 서명한 뒤 두 번째 tx2 전에 revision 3을 ACTIVE로 바꾼다 | `503 PLAYBACK_UNAVAILABLE`, `WARN` 1줄, 응답에 주소가 없고 재생 기록 0건 |

그 밖의 테스트:

| # | 동작 | 확인 |
|---|---|---|
| S1 | `music.playback.enabled=true`, `music.storage.enabled=false` | 서버가 시작하지 않고, 오류에 두 속성 이름이 있다 |
| S2 | `url-ttl`이 0, 59초, 10분 1초 / 1분, 10분 | 앞의 셋은 시작하지 않고 뒤의 둘은 시작한다 |
| S3 | `AudioUrls.sign`(LocalStack) | path-style 주소이고 `isBrowserExecutable()`이 참이며 서명 기간이 설정값이다. 그 주소로 HTTP `GET`하면 `200`이고 본문이 올린 바이트와 같다. `PrivateObjectStore.put`으로 올린 원본은 `GET`(`200`)과 `Range: bytes=0-99` `GET`(`206`)의 `Cache-Control`이 모두 `no-store`다. 배포에서 쓰는 저장소는 runbook S15의 켜기 전 확인이 본다 |
| S4 | 없는 `(musicId, audioRevision)`로 서명한다 | `404 MUSIC_NOT_FOUND` |
| S5 | 애플리케이션 컨텍스트 | `S3Presigner` 타입 빈이 없다 |
| S6 | `SignedAudioUrl`·`AudioUrlResponse`의 `toString` | 주소가 없다 |
| M1 | 마이그레이션 | `source`가 다른 값, `EVENT_RECOMMENDATION`인데 결과 칸이 빔, revision 0, `expires_at` ≤ `issued_at`, 결과에 없는 곡은 거절된다. 주소 칸이 없다 |
| E1 | `Operation.admit`의 `RECOMMENDATION_RESULT` | 남의 PRIVATE `404`, 남의 PUBLIC `403`, 취소·시작한 자기 행사 통과 |
| R1 | 계정별 한도 설정 테스트 | 출시 기본값에 `AUDIO_URL` 30·`PT2S`가 있다 |
| O1 | OpenAPI 문서 테스트 | 새 경로의 `200`과 오류 코드(`400`·`403`·`404`·`409`·`429`·`503`), 생성 응답 스키마의 `isPlaybackEnabled` |
| W1 | 탈퇴 트리거(마이그레이션 테스트, 앱 코드 없이 SQL로) | 회원 A·B에 기록이 있을 때 A의 `status`를 `WITHDRAWN`으로 바꾸면 A의 기록은 0건이고 B의 기록은 남는다. REPEATABLE READ 트랜잭션의 같은 UPDATE는 오류로 롤백되고 A의 기록이 남는다 |

### API 계약 검토 (api-and-interface-design, 2026-12-07)

| # | 관점 | 확인한 것 | 반영 |
|---|---|---|---|
| 1 | Hyrum의 법칙(드러난 동작은 약속이 된다) | 설정 이름(`music.playback.enabled`)을 계약에 넣지 않고 "서버의 재생 스위치(배포 설정)"로 적었다. `isPlaybackEnabled`는 결과에 저장하는 값이 아니라 응답 시점의 서버 상태다. `url`은 형식이 정해지지 않은 문자열이다 | 계약 §2.0 행, §2.5 `url` 행 |
| 2 | 오류 일관성 | 오류 본문은 00 §8 그대로다. 새 코드 4개는 기존 이름 규칙(`INVALID_EVENT_ID`, `RECOMMENDATION_UNAVAILABLE`)을 따른다. `PLAYBACK_UNAVAILABLE` 하나에 원인이 셋(스위치, 서명, 잠금 대기)이다. 화면 처리가 같아 코드를 나누지 않고, 화면이 `message`로 원인을 가르지 않게 했다 | 계약 §2.5 "구분하지 않는다" 문장 |
| 3 | 상태를 바꾸는 `GET`과 재시도 | 재생 기록을 쓰는 `GET`이다. 캐시는 `no-store`로 막고, 멱등성 키는 받지 않으며, 다시 보내면 새 주소와 기록이 생겨 재시도가 안전하다고 적었다. `POST`로 바꾸는 안은 2026-10 계약 결정과 화면(NSU-90)을 바꾸면서 얻는 것이 없어 두지 않았다 | 계약 §2.5 재시도 문장 |
| 4 | 바꾸지 않고 더하기 | `isPlaybackEnabled`는 응답 칸 추가라 기존 화면을 깨지 않는다. 즉시 추천 응답(§8.3)의 스키마는 그대로다. 한도 방식과 `expiresAt`의 뜻을 바꿨지만 이 엔드포인트는 `main`에 없어 쓰는 쪽이 없다 | 없음 |
| 5 | 이름 | boolean은 `is` 접두, 코드는 UPPER_SNAKE, 형식 오류는 `INVALID_<대상>_ID`다 | 없음 |
| 6 | 경계에서 검증 | 경로 ID 셋은 핸들러가 소문자 UUID로 검사하고, 안쪽 코드는 `UUID` 타입을 믿는다 | 없음 |
| 7 | 모듈 사이 공개 포트 | `AudioUrls.sign(musicId, audioRevision)`은 키 문자열을 받지 않아 다른 객체를 서명하는 실수를 만들 수 없다. `S3Presigner`는 빈이 아니다 | 테스트 S5 |
| 8 | 페이지네이션 | 목록 엔드포인트가 아니다 | 해당 없음 |

### DB 검토 (supabase-postgres-best-practices, 2026-12-07)

| # | 규칙 | 확인한 것 | 반영 |
|---|---|---|---|
| 1 | FK 칸 인덱스 | `user_id`·`music_id`는 선두 칸 인덱스가 있다. 결과·곡 복합 FK에는 인덱스가 없다. 곡과 행사는 소프트 삭제이고(V5, V19, V20 주석) 결과를 지우는 코드가 없어, 참조되는 행을 지우는 일이 지금 없다 | 넘기는 것에 적음 |
| 2 | 자료형 | 시각은 `TIMESTAMP WITH TIME ZONE`, revision은 `BIGINT`, 기본키는 앱이 만드는 UUIDv7(시간순이라 인덱스가 흩어지지 않는다)이다. `source`는 규칙의 `text` 권장 대신 기존 표의 관례(`VARCHAR(32)` + CHECK, V20)를 따른다 | 없음 |
| 3 | 짧은 트랜잭션 | 서명은 트랜잭션 밖이고, tx2의 문장 수는 곡 수와 무관하게 정해져 있으며(2026-12-07 구현 기준 10개 안팎) 잠금마다 대기 3초 상한이다 | 없음 |
| 4 | 잠금 순서와 교착 | 발급: 호출자 `users` 행 `FOR SHARE` → 아티스트 `users` 행 `FOR SHARE` → 동의 키 공유 잠금 → INSERT(FK 검사로 `users`·`music`·결과 곡 행에 `FOR KEY SHARE`). AI 추천 끄기: 아티스트 `users` 행 `FOR SHARE` → 동의 키 배타 잠금(같은 순서). 공유 잠금끼리는 겹치지 않는다. 탈퇴: `users` 행 UPDATE → 트리거가 재생 기록 DELETE. 동의 잠금을 잡은 뒤 `users` 행을 바꾸는 경로가 지금 없어 순환이 없다. 생기면 교착(`40P01`)은 `503`이다 | D8 |
| 5 | 마이그레이션 잠금 | 새 표와 FK 3개는 참조 표에 SHARE ROW EXCLUSIVE를 잠깐 잡는다. 탈퇴 트리거를 걸 때 `users`에도 같은 잠금을 잡는다. `SET LOCAL lock_timeout = '3s'`로 오래 기다리지 않는다(V20 선례). 기존 데이터 이관이 없다 | 없음 |
| 6 | 큰 표 | Redis가 셀 때 계정당 1시간 1,830건이 상한이고 시연 서버는 초기화한다. 파티셔닝이 필요한 크기가 아니다 | 없음 |
| 7 | 제약 | CHECK마다 이름(`ck_`)이 있고, `source` 값, 출처별 결과 칸, revision 1 이상, 만료 > 발급을 DB가 막는다 | 테스트 M1 |

- Postgres MCP로 실제 스키마를 보는 확인은 로컬 DB가 꺼져 있어(연결 시간 초과) 하지 못했다. 마이그레이션은 구현 세션의 Testcontainers 테스트(M1)와 DB 마이그레이션 검사에서 본다.

---

## 원칙을 지키는 테스트

원칙마다 지키는 장치는 하나이고, 테스트는 그 장치를 확인한다.

| 원칙 | 장치 | 테스트 |
|---|---|---|
| 스위치가 꺼지면 주소도 기록도 없다 | 핸들러 첫 줄의 `requirePlayback()`. `AudioUrls.sign`도 같은 값을 본다 | P1 |
| 행사 등록자에게, 최신 결과의 보여도 되는 곡만 준다 | `Recommendations.audioUrl`의 tx1 판정 순서 한 곳과 tx2의 최신 결과·곡 판정 다시 하기. 곡 판정은 `RecommendationView`의 함수 하나 | P5~P8, P16, P20, E1 |
| 서명한 주소만 기록하고, 기록이 없으면 주소를 주지 않는다 | 서명 → tx2 순서. tx2의 실패는 예외로 응답 전에 끝난다 | P11~P14 |
| 탈퇴한 회원의 기록이 남지 않는다 | 계정 행 하나에서 순서가 정해지는 두 쪽: 기록은 tx2의 `requireActive`(`FOR SHARE`), 삭제는 V25 트리거(상태 UPDATE와 같은 트랜잭션) | P11, W1 |
| 곡을 보여 줄 수 없게 된 뒤(AI 추천 끔, 아티스트 탈퇴·정지)에는 새 주소가 나가지 않는다 | tx2가 끄기와 같은 순서로 잠근 뒤 tx1과 같은 곡 판정 함수를 다시 부른다 | P16, P17 |
| 주소가 DB·로그·캐시에 남지 않는다 | 표에 주소 칸이 없다. 주소를 담는 타입의 `toString`이 가린다. API 응답은 보안 머리글이, 원본 응답(`200`·`206`)은 객체의 `Cache-Control` 메타데이터가 `no-store`를 넣는다 | M1, S6, P15, P9, S3 |
| 응답한 주소가 이미 만료되어 있지 않다 | 커밋 뒤 응답 직전의 `지금 < expiresAt` 검사 하나(INSERT 직전 30초 검사는 기록을 줄이는 보조) | P18 |
| 원본 음원만 서명한다 | `AudioUrls.sign(musicId, audioRevision)`만 있고 `S3Presigner`는 빈이 아니다. 키는 V19 CHECK가 `private/ai-samples/`로 묶는다 | S3, S5 |
| 주소의 서명 기간은 1분 이상 10분 이하다 | `MusicProperties.Playback`의 기동 검사 하나 | S2 |

## 외부 API 검토

해당 없음. 새 외부 데이터·서비스를 쓰지 않는다(S3는 이미 쓰는 저장소다). 우리 저장소의 원본을 내주는 일이라 외부 공개 API로 대신할 대상이 아니어서 public-api-scout는 돌리지 않았다.

---

## Consequences

- 이 PR이 2026-12-12 배포에 들어가도 스위치가 꺼져 재생은 없다. 꺼진 서버의 재생 주소 요청은 `503`이고, 추천 응답의 `isPlaybackEnabled`는 `false`다.
- 요청 하나의 비용: Redis 1번(한도), tx1의 조회 몇 번(행사, 결과 2번, 결과 곡, 곡 하나의 지금 사실), 키 조회 1번, 로컬 서명, tx2의 문장 10개 안팎(`SET LOCAL`, 호출자·아티스트 `FOR SHARE`, 동의 잠금, 최신 결과 id 조회 1번, 곡 하나의 지금 사실을 읽는 조회 몇 번, INSERT. 곡 수와 무관하다). 서명하는 동안 음원이 바뀐 드문 요청은 서명과 tx2를 한 번 더 한다. 서명은 보통 로컬 계산이지만 자격 증명을 갱신하는 요청은 IMDS·STS 호출만큼 늦다.
- `expiresAt`은 화면이 주소를 써도 되는 마지막 시각이다. 서명 기간은 10분 이하이고, 주소는 서명 지연(보통 1초 미만)만큼 더 살 수 있다. 서버 자격 증명이 바뀌면 일찍 끊길 수 있고, 화면은 다시 받는다.
- 이미 발급한 주소는 동의 철회·AI 추천 끔·아티스트 탈퇴 뒤에도 만료(최대 10분)까지 쓸 수 있다(02 §2.5, authentication/02). 권리 신고로 중단한 곡만 예외이고, 그 차단은 NSU-104가 만든다.
- 재생 기록은 Redis가 세는 동안 계정마다 1시간에 최대 1,830건 쌓인다. Redis 장애 중 메모리 항목 상한이 차면 세지 않으므로 그동안은 이 상한이 없다. 시연 서버는 초기화 날짜에 지운다.
- 스위치를 켠 적 있는 배포를 NSU-104가 없는 버전으로 되돌릴 때는, 먼저 스위치를 끈 설정을 모든 인스턴스에 반영하고 그 시각부터 11분(서명 기간 상한 10분 + 진행 중이던 요청과 서명 지연의 여유 1분) 동안 NSU-104를 유지한 뒤 되돌린다(runbook §4). 재생 기록(`max(expires_at)`)으로 판단하지 않는다. 마지막으로 주소를 받은 회원이 탈퇴하면 기록이 지워져도 주소는 살아 있고, 기록의 `expires_at`은 실제 서명 만료보다 조금 이를 수 있기 때문이다(2026-12-07 설계 리뷰 3회).
- 스위치를 한 번 켠 배포는 다시 꺼도 재생 기록이 남는다. 처리방침의 재생 문장은 기록이 지워질 때(초기화)까지 빼지 않는다(demo_environment/00 부록 B, runbook §2.4 S15).
- 스위치가 꺼진 서버에서도 재생 주소 요청은 계정별 한도를 쓴다.

### 설계 리뷰에서 반복된 지적의 처리 (2026-12-07)

같은 종류의 지적이 두 번 나온 셋은 하나씩 고치지 않고, 그 종류 전체를 덮는 장치 하나로 바꿨다.

| 종류 | 1회차 | 2회차 | 일반화한 장치 |
|---|---|---|---|
| 원본 응답이 캐시에 남음 | 원본 응답에 `no-store`가 없음 | 응답 머리글 지정은 `206`을 보장하지 않음 | 객체 메타데이터 하나(모든 상태 코드에 실린다). 기존 원본은 켜기 전에 넣고 배포 저장소로 확인(D11, runbook S15) |
| 응답한 주소가 이미 만료됨 | 1초 TTL | 1분 하한도 전체 시간을 묶지 못함 | INSERT 직전 남은 시간 검사 하나(D8, P18). TTL 하한은 여지를 줄이는 보조 장치 |
| 재생 상태가 바뀐 뒤 처리방침·차단 조건이 어긋남 | 스위치를 다시 끔 | 재생이 없는 버전으로 되돌림 | 앱 버전·스위치 이력으로 판단하지 않는다. 처리방침은 지울 개인정보가 있는지(기록 유무)로, 차단(NSU-104) 유지는 살아 있을 수 있는 주소의 상한(스위치를 끈 시각 + 11분)으로 판단한다(DE 부록 B, runbook §4) |

### 넘기는 것

- 운영 서버의 재생 기록 보관 기간: NSU-185(탈퇴하지 않은 계정의 감사 기록 보관 기간, SSOT `AUTH-162` 8항)가 정한다.
- NSU-219(즉시 추천의 재생): 같은 스위치와 `AudioUrls`를 쓰고, 표의 `source`에 값을 더하고 결과 칸을 비워 쓴다. 즉시 추천 응답의 `isPlaybackEnabled`와 공개 쓰기 필터도 그 이슈가 정한다. 2026-12-13 [ADR 04](./04_instant_recommendation_playback.md)로 정했다.
- NSU-86(다시 보기): 응답에 `isPlaybackEnabled`를 싣고(`RecommendationResponse.of(view, isPlaybackEnabled)`), `RECOMMENDATION_NOT_FOUND`과 `RECOMMENDATION_RESULT` 연산을 다시 쓴다. 최신 결과 전체를 읽는 `ResultTable.findLatest`는 ADR 00의 NSU-86 행대로 그 이슈가 더한다(이 ADR의 `latestId`는 최신 결과의 id만 읽는다).
- NSU-104: 중단한 곡의 발급된 주소를 바로 끊는다. 스위치를 켜는 조건이다. 끊는 범위는 중단 시각 앞뒤를 가리지 않고 그 곡의 살아 있는 주소 전부다. 다시 본 판정 뒤 tx2 커밋 전에 중단되면 중단 뒤에 커밋된 기록과 주소가 생길 수 있기 때문이다(Rationale D8 경계, 2026-12-07 보안 리뷰 제안). 객체를 다른 경로로 옮기면 서명은 revision 행의 `object_key`를 따르므로, 그 이슈가 키와 V19의 경로 CHECK를 함께 맞춘다.
- NSU-167: authentication/02 D4 표에 재생 기록 행(V25 트리거가 상태 UPDATE와 같은 트랜잭션에서 지운다)을 더한다. 탈퇴 코드에 DELETE를 더하지 않고, 탈퇴 트랜잭션은 V11과 같이 `READ COMMITTED`여야 한다(요청 본문은 지휘 세션을 거쳐 보낸다). 시연 서버의 창구 탈퇴도 상태를 바꾸면 트리거가 지운다([초기화 runbook](../../runbook/demo_reset.md) 3단계).
- NSU-90: 화면의 스위치 꺼짐 처리와 일찍 끊긴 주소의 재요청(문장은 지휘 세션이 Linear에 더한다).
- 결과·곡 행을 실제로 지우는 작업이 생기면(지금은 곡·행사가 소프트 삭제이고 결과를 지우는 코드가 없다): 이 표의 행 처리와 결과·곡 FK 검사 인덱스를 그 이슈가 더한다. FK가 `NO ACTION`이라 이 표의 행을 먼저 처리하지 않으면 그 삭제가 실패한다.
- 측정: 시연 뒤 재생 기록으로 한도(30건, 2초)를 다시 본다.

### 머지 직전 할 일

- Flyway 번호: 임시 V24를 `main`의 가장 큰 번호 다음인 V25로 바꿨다(2026-12-08, #367 머지 뒤).
- `lombok-style-files.txt`: 새 운영 파일 7개를 한 커밋으로 더한다(공유 파일).
- `OpenApiDocsIntegrationTest`: 고치기 전에 지휘 세션에 알린다(공유 파일).
- NSU-52(게시판)와 겹치는 곳: Flyway 번호, `RequestBudget` 상수, user_request_limit/00 한도 표의 끝 행. #367이 먼저 머지돼(V24 게시판) 이 PR이 V25로 올리고 양쪽 행을 모두 남겼다(2026-12-08).
- `ErrorCode.java`: 강석윤 님 파일이다. PR 특이사항에 적는다.
- `docs/api/00_conventions.md`: 바꾸지 않는다. 새 오류 코드와 이 `GET`의 계정별 한도는 기능 계약(02 §2.5·§5.3)에 있다. 00 §8은 "한도와 API별 검사 순서는 각 계약 문서에 있다"고 정했다.

---

## Excluded

- 스위치가 꺼졌을 때 경로를 등록하지 않는 안, 오류 코드만 주는 안(D2 가·나), 화면 설정 API, 재시작 없이 바꾸는 스위치(D2).
- 키 문자열을 받는 서명 포트와, recommendation이 키를 직접 읽는 안(D3 나).
- 자격 증명 만료와 견준 만료 시각, 오래 사는 IAM 사용자 키(D4 나·다).
- Redis 1분 고정 창 카운터를 따로 두는 안, Redis 장애 때 거절(D5 나·다).
- 다시 보기 응답을 통째로 조립해 판정하는 안(D6 나).
- 행사 칸, 로그로만 남기는 안(D7 나·다).
- 트랜잭션 하나로 묶는 안, 기록을 먼저 쓰는 안(D8 나·다).
- 익명화, 초기화 날짜까지 보관(D9 나·다).
- 공개 쓰기 필터의 `GET` 예외(D10 나).
- 발급마다 `INFO` 로그(D11).
- 주소나 주소 해시 저장: 재생 기록은 누가 무엇을 받았는지에 답하면 된다. 주소를 저장하면 DB 유출이 음원 유출이 된다.
- 같은 곡의 주소 재사용(캐시): 주소를 저장해야 하고, 재생할 때마다 기록하라는 요구(SSOT `STORAGE-103`)와 맞지 않는다.
- 서버가 음원을 중계하는 스트리밍: 서버 대역폭과 연결을 쓴다. 서명 주소면 브라우저가 S3에서 바로 받는다.
- CloudFront 서명 주소: SSOT가 Public CDN으로 주지 않는다고 정했고, 시연 규모에 배포 자원이 는다.

## Reused

- `RecommendationViews.readOnlySnapshot`·`currentFacts`, `RecommendationView.isShowable`·`availability`.
- `AccountWriteAccess.requireActive`(`FOR SHARE`).
- `ResultTable.limitLockWait`, `Recommendations.isLockTimeout`의 `55P03` 판정.
- `@UserRequestLimit`과 `RequestBudget`(GCRA, 메모리 대체).
- `EventAccess` 연산 표(`Operation.admit`).
- `UuidV7Generator`.
- `MusicProperties`의 기동 검사 방식과 `musicS3Client`의 region·endpoint 설정.
- `RecommendationResponse`의 시각 형식(`yyyy-MM-dd'T'HH:mm:ssxxx`, Asia/Seoul).
- Spring Security 기본 보안 머리글(`Cache-Control`).
- LocalStack 시험 방식(`S3PrivateObjectStoreIntegrationTest`).
- 새로 만든 것: `AudioUrls`(백엔드에 서명 코드가 없다, `git grep -i presign backend/src/main` 0건), `audio_url_issuances`와 `AudioUrlIssuanceTable`(재생 기록 표가 없다).

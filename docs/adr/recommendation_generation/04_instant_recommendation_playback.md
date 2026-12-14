# ADR: 검색창 즉시 추천 곡 재생 주소 — 곡마다 서명한 재생 표, 같은 스위치·기록 표·한도 (NSU-219)

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-13** (김동엽, NSU-219 설계 세션 design-nsu-219). Linear priority가 Medium이라 설계 후보 경쟁(architect)은 생략했다. 열린 축은 "결과를 저장하지 않는 즉시 추천에서 회원이 그 곡을 받았음을 어떻게 증명하는가" 하나이고, 비교표(D2)로 정했다. 이 API를 12-16 재배포 전에 만드는 것은 2026-12-13 사용자 결정이다(지휘 세션 nsu-command가 전달). 나머지는 되돌리기 쉬운 기술 판단이라, 사용자 경험이 나은 안을 고르고 같으면 권장안을 골라 이 세션이 정했다
- 요구사항: SSOT `AI-MATCH-050`(v1.17: 검색창 즉시 추천. 곡 재생 방식은 설계가 정한다), `STORAGE-103`(v1.12: 원본은 Signed URL 10분, 재생할 때 발급하고 재생 기록을 남긴다), `SEC-119`(v1.12), `SEC-118`(Rate Limiting·Audit Log), `AUTH-162`(탈퇴 계정의 개인정보 즉시 파기)
- 관련
  - 이슈: [NSU-219](https://linear.app/nsu-capstone/issue/NSU-219). 앞 이슈: NSU-122(즉시 추천, PR #332), NSU-87(행사 추천 재생, PR #370). 뒤에 붙는 이슈: NSU-104(중단한 곡의 발급된 주소 차단), NSU-90(추천 결과 화면, 이성범 님)
  - 계약: [02 추천 응답](../../api/02_recommendation_trust_and_new_artist.md) §0·§2.0·§2.1·§5.3·§7·§8.1·§8.3·§8.6. 이 ADR로 바뀌는 문장은 같은 브랜치에서 반영했다
  - ADR: [01](./01_instant_recommendation.md)(2절 5번), [03](./03_event_recommendation_playback.md), [identity_verification/00](../identity_verification/00_mvp_sandbox_identity_verification.md) 공개 쓰기, [user_request_limit/00](../user_request_limit/00_per_account_request_limits.md), [demo_environment/00](../demo_environment/00_demo_signup_screen_and_notices.md) 부록 B, [logging/00](../logging/00_structured_logs_and_request_id.md)
  - 배포: [runbook](../../runbook/demo_deployment.md) §2.4 S15
- 확인한 버전: Spring Boot 4.1.1, Java 25(`javax.crypto.Mac`의 `HmacSHA256`, `java.security.MessageDigest.isEqual`, `java.util.Base64`. 모두 JDK 표준이고 `Mac`과 Base64 키는 `OtpDigestService`·`JwtConfig`가 이미 쓴다), PostgreSQL 18

---

## Decision

**즉시 추천 응답(02 §8.3)은 곡마다 서버가 서명한 재생 표(`playbackToken`)를 싣는다. 화면은 곡을 재생할 때 그 표를 `Playback-Token` 머리글에 넣어 `GET /api/v1/instant-recommendations/music/{musicId}/audio-url`을 부른다. 서버는 "이 회원이 24시간 안에 이 곡을 이 음원 버전으로 받았다"를 표로 확인한 뒤, 행사 추천의 재생 주소(ADR 03)와 같은 판정 → 서명 → 기록을 거쳐 10분짜리 Signed URL을 준다. 즉시 추천 결과는 여전히 저장하지 않는다. 재생 스위치, 서명 포트(`AudioUrls`), 재생 기록 표, 계정별 한도 `AUDIO_URL`은 행사 추천과 함께 쓴다.**

| # | 항목 | 결정 | 근거 |
|---|---|---|---|
| D1 | 범위 | 즉시 추천 결과(02 §8.3)의 곡 재생 주소만 만든다. 행사 추천 재생의 스위치(`music.playback.enabled`), `AudioUrls`, 판정(`RecommendationViews.playable`), 재생 기록 표(`audio_url_issuances`)를 그대로 쓴다. 스위치 기본값(꺼짐)과 켜는 조건·승인(ADR 03 D2, runbook S15)은 바꾸지 않는다. 켜는 서버에는 재생 표 서명 키(D3)와 동의 문구 v2(D12)가 더 필요하고, 켜기 전에 받는 사람 확대의 팀 결정(D12)이 있어야 한다. 시연 서버의 시연 기간(2026-12-14 결정 뒤 첫 배포부터 스위치를 끄는 날까지. 끄는 날은 12-19 이후)은 2026-12-13·12-14 사용자 결정으로 갈음한다. NSU-104는 만들지 않는다 | 2026-12-13 사용자 결정, ADR 01 2절 5번, ADR 03 D1 |
| D2 | 받은 것의 증명 | 재생 표. 즉시 추천 응답을 만들 때 곡마다 회원·곡·음원 버전·만료 시각을 HMAC-SHA256으로 서명한 표를 싣는다. 재생 주소 요청은 그 표를 다시 보낸다. 서버는 표를 저장하지 않는다 | Rationale D2 |
| D3 | 표 형식과 서명 키 | 표는 49바이트를 base64url(채움 없음)로 쓴 66자다: 형식 버전(1) ‖ 음원 버전(8) ‖ 만료 시각(초, 8) ‖ HMAC(32). 회원과 곡은 표에 넣지 않고 서명에만 넣는다(요청의 로그인 회원과 경로의 곡으로 맞춘다). 키는 새 비밀 값 `MUSIC_PLAYBACK_TOKEN_SECRET`(Base64, 디코드해 32바이트 이상)이다. 재생 스위치가 켜져 있는데 키가 없거나 맞지 않으면 서버가 시작하지 않는다. 꺼져 있으면 키가 없어도 된다 | Rationale D3 |
| D4 | 표의 유효 기간 | 발급 후 24시간(고정값). 계약은 "고정값이며 바뀔 수 있고, 화면은 계산하지 않는다"고 적는다 | Rationale D4 |
| D5 | API | `GET /api/v1/instant-recommendations/music/{musicId}/audio-url`. 표는 `Playback-Token` 머리글에 싣는다. 역할은 EVENT_PARTNER다. 응답은 02 §2.5와 같다(`url`, `expiresAt`, `availability`). `HEAD`는 두 재생 주소 경로(02 §2.5·§8.6) 모두 `405`이고 한도·서명·기록이 없다(Spring MVC가 `GET` 경로에 보내는 `HEAD`가 본문 없이 기록만 남기는 것을 막는다, 2026-12-13 PR #454 리뷰) | Rationale D5 |
| D6 | 검사 순서와 오류 | 인증 → 머리글의 거절 문자(서버가 인자를 읽을 때) → 역할 → 한도 → 스위치 → 경로 → 머리글 모양 → 표 → 판정·서명·기록(아래 요청 흐름). 머리글이 없거나 base64url 문자가 아니면 `400 VALIDATION_ERROR`, 표가 이 회원·이 곡·지금에 맞지 않으면 새 코드 `409 INSTANT_RECOMMENDATION_EXPIRED`다. 판정·서명·기록은 ADR 03 D6·D8에서 행사·결과 단계를 뺀 것이다 | Rationale D6 |
| D7 | 재생 기록 | `audio_url_issuances`에 `source = 'INSTANT_RECOMMENDATION'`, 결과 칸 NULL로 쓴다. V42가 출처 CHECK를 바꾸고 "즉시 추천 행은 결과 칸이 비어 있다" CHECK를 더한다. 탈퇴 삭제는 출처와 관계없이 이미 걸린다 | ADR 03 D7·D9, Rationale D7 |
| D8 | 요청 한도 | 행사 추천의 재생 주소와 같은 `AUDIO_URL`을 함께 쓴다(계정마다 한 통) | user_request_limit/00 95행, Rationale D8 |
| D9 | 즉시 추천 응답 | 최상위 `isPlaybackEnabled`(boolean)와 곡마다 `playbackToken`(문자열 또는 `null`)을 더한다. 스위치가 꺼져 있으면 `isPlaybackEnabled: false`이고 모든 `playbackToken`이 `null`이다. 필드 추가라 지금 화면을 깨지 않는다 | 00 §1·§3, ADR 03 D2, Rationale D9 |
| D10 | 시연 공개 쓰기 필터 | 예외를 더하지 않는다. 이 `GET`은 필터를 지나가고, 허용 목록 밖의 EVENT_PARTNER도 재생 주소를 받으며 자기 재생 기록을 남긴다 | identity_verification/00 40행, Rationale D10 |
| D11 | 로그와 캐시 | 앱 코드는 표와 주소를 로그·예외 메시지·`toString`에 넣지 않는다. 방화벽이 머리글을 거절하며 만든 예외(`RequestRejectedException`)는 머리글 원문을 메시지에 담지만, `GlobalExceptionHandler`가 로그 없이 `400 VALIDATION_ERROR`로 바꾼다(P6이 응답과 로그를 확인한다). 표 검사 실패는 형식·서명이 틀렸을 때만 `WARN`(회원, 곡, 이유)이고 만료는 남기지 않는다. 두 응답(`POST` 즉시 추천, 이 `GET`) 모두 `Cache-Control: no-store`다 | ADR 03 D11, logging/00, Rationale D11 |
| D12 | 처리방침과 SSOT | 처리방침(demo_environment/00 부록 B)의 재생 기록 항목과 "원본 재생 주소를 받는 사람" 문장을 즉시 추천에 맞게 고친다. SSOT `STORAGE-103`·`SEC-119`·`AI-031` 다음 리비전 초안은 지휘 세션에 파일로 보낸다(팀 확인 전). 받는 사람 확대는 시연 서버의 시연 기간(2026-12-14 결정 뒤 첫 배포부터 스위치를 끄는 날까지. 끄는 날은 12-19 이후)에 한해 확정했다. 아티스트의 AI 분석 동의 문구는 v2로 올리고 v1 동의도 유효로 두며, 외부 공개 전 조건을 둔다 | 인계 문서, SSOT 0.4절, 2026-12-13 사용자 결정 nsu-219-consent-scope·nsu-219-demo-listener-scope·nsu-219-rehearsal-in-demo-window, 2026-12-13 밤 사용자 결정(재생 기간), 2026-12-14 오후 사용자 결정(켜는 때) |

### 2026-12-16 재배포

| 구분 | 항목 | 이유 |
|---|---|---|
| 배포에 들어간다 | 즉시 추천 재생 주소 API, V42, 즉시 추천 응답의 `isPlaybackEnabled`·`playbackToken` | 이 PR이 12-15까지 머지되면 12-16 재배포에 든다. 스위치 기본값은 꺼짐이고, 시연 서버는 12-16 재배포를 기다리지 않고 2026-12-14 결정 뒤 첫 배포부터 켠다(2026-12-14 오후 사용자 결정, D12). 꺼진 서버에서는 응답이 `false`와 `null`이고 새 경로는 `503`이다 |
| 이 ADR이 정하지 않는다 | 재생 스위치를 켜는 일 | 켜는 조건(NSU-104, 처리방침 재생 문장, `s3:GetObject`, 원본의 `no-store` 메타데이터)과 사람 승인은 ADR 03 D2와 runbook S15 그대로이고, 이 ADR은 서명 키(D3), 동의 문구 v2와 받는 사람 확대의 팀 결정(D12, 시연 서버의 시연 기간은 사용자 결정으로 갈음)을 더한다 |
| 켜기 전에 더 할 일 | 비밀 값 `MUSIC_PLAYBACK_TOKEN_SECRET` | 스위치가 켜진 서버는 이 값이 없으면 시작하지 않는다(D3). runbook S15에 넣는 방법을 적었다 |

### 범위 밖

- 재생 스위치를 켜는 일과 그 조건(ADR 03 D2, runbook S15).
- 중단한 곡의 발급된 주소를 바로 끊는 일(NSU-104).
- 재생 화면(NSU-90, 이성범 님).
- 행사 추천 재생(02 §2.5)의 동작. 이 ADR은 tx2를 출처별로 나눠 함께 쓰는 내부 정리만 한다.
- 운영 서버의 재생 기록 보관 기간(NSU-185).

---

## Context

### 요구사항과 이미 정한 것

- SSOT `AI-MATCH-050`(v1.17)은 행사 없이 음악 조건만으로 받는 즉시 추천을 정하고, 곡 재생 방식은 설계에 맡겼다.
- SSOT `STORAGE-103`(v1.12)은 원본을 Signed URL(10분)로 주고, 재생할 때 발급하며 재생 기록을 남기게 했다. 받는 사람은 "그 곡이 최신 추천 결과에 있는 행사를 등록한 EVENT_PARTNER"다. 즉시 추천은 이 문장 뒤에 정해져 받는 사람에 없다. 이 ADR은 즉시 추천으로 그 곡을 받은 EVENT_PARTNER를 더하고, SSOT 다음 리비전 초안으로 팀 확인을 받는다(D12).
- ADR 01 2절 5번은 즉시 추천의 첫 판에 재생을 넣지 않고 NSU-219에 맡겼다. `musicId`만으로 주소를 주는 방식은 결과를 받았는지와 당시 음원 버전을 증명할 수 없어 제외됐다(2026-12-07 NSU-87 질문 파일).
- ADR 03은 스위치, `AudioUrls`, 재생 기록 표, 판정을 NSU-219가 그대로 쓰게 만들었다(D1·D7, 넘기는 것).
- 2026-12-13 사용자 결정: "2, 시연은 예외로 api먼저 구현해". 12-16 재배포를 목표로 이 API를 지금 만든다. 스위치 기본값은 꺼짐 그대로이고, 켜는 것은 사람 승인이다. "시연은 예외로"가 가리키는 NSU-104 없이 시연에서 재생을 켜는 예외는 같은 날 사용자가 승낙했다: 시연 서버에서 시연하는 동안에만 켜고 끝나면 끈다(runbook §3.6, ADR 03 D2). 받는 사람 확대(D12)는 시연 서버의 시연 시간에 한해 확정했다(2026-12-13 사용자 결정 nsu-219-demo-listener-scope). 시연 서버 밖이나 시연 시간 밖에서 켜려면 SSOT v1.38의 팀 Human Confirm이 있어야 한다.
- 2026-12-13 밤 사용자 결정(재생 기간): "재생함, 16일에 켜서 계속 켜 둠". 12-16 배포 때 스위치를 켜서 시연(12-18)이 끝날 때까지 켜 두고, 끄는 것은 12-19 이후다. 위 줄의 "시연하는 동안에만"과 "시연 시간"(켜기를 승인할 때 사람이 정한 시작·종료 시각)을 이 기간으로 바꾼다. 시작·종료 시각을 따로 승인받지 않는다. 범위는 시연 서버 한정 그대로다. 발급한 주소를 끊는 방법(NSU-104)이 없고 SSOT v1.38 초안의 팀 Human Confirm이 남아 있다는 사실, 처리방침 확인, 외부 공개 전 조건은 그대로이며 이 결정을 넓게 쓰지 않는다. 이 문서의 "시연 기간"은 12-16 배포부터 시연이 끝날 때까지다.
- 2026-12-14 사용자 결정(재생 기간의 끝): 받는 사람 확대의 예외 기간은 시연 서버에서 재생 스위치가 켜 있는 동안(12-16 배포부터 끄는 날까지, 끄는 날은 12-19 이후)이다. 12-18 시연이 끝난 뒤 끄는 날까지도 같은 예외에 든다. 바로 위 줄의 "시연 기간은 12-16 배포부터 시연이 끝날 때까지다"는 이 줄로 바꾼다. 시연 서버 한정, 켜는 것은 사람 승인, 켜기 전 확인, 외부 공개 전 조건(NSU-104, SSOT 팀 확인, v1 재동의 또는 재생 제한)은 그대로다. 끄는 날짜는 새로 정하지 않는다.
- 2026-12-14 오후 사용자 결정(재생을 켜는 때): "이 스위치를 지금부터 켜". 재생 스위치 `MUSIC_PLAYBACK_ENABLED`를 12-16 배포를 기다리지 않고 켠다. 실제로 켜지는 때는 이 결정 뒤 시연 서버의 첫 배포(스위치 값을 Parameter Store에 `true`로 둔 뒤 환경 파일과 backend 컨테이너를 다시 만들 때. 순서는 runbook S15)이고, 배포 날짜는 이 문서에 적지 않는다. 위 두 줄의 "12-16 배포"는 이 줄로 바꾸고, 이 문서의 "시연 기간"은 2026-12-14 결정 뒤 시연 서버의 첫 배포부터 스위치를 끄는 날까지다. 바뀌지 않는 것: 끄는 날은 12-19 이후이고 새로 정하지 않는다. 시작·종료 시각을 따로 승인받지 않는다. 시연 서버 한정이다. NSU-104 없이 켜는 예외는 runbook S15의 시연 서버 스위치 켜기에만 적용한다. 켜기 전 확인(처리방침 행 포함)과 외부 공개 전 조건은 그대로이고, SSOT v1.38 초안의 팀 Human Confirm과 NSU-104가 남아 있다는 사실도 그대로다. 이 결정을 넓게 쓰지 않는다.

### 지금 코드 (2026-12-13 `main` 6ff64874)

- `Recommendations.search`는 즉시 추천의 후보를 읽기 스냅숏에서 거르고, AI 순위를 받은 뒤 `views.showNow`로 지금 보여도 되는 곡만 남긴다. 남은 곡은 AI에 보낸 음원 버전이 지금 ACTIVE 버전과 같다(`Ranking.retainActive`). 결과를 저장하지 않는다.
- `Recommendations.audioUrl`(02 §2.5)은 tx1(판정) → 서명(트랜잭션 밖) → tx2(기록)이다. 행사에 묶인 곳은 tx1의 행사·결과 단계와, tx2의 최신 결과 다시 확인·INSERT 한 줄이다.
- `RecommendationViews.playable(MusicRevision stored)`는 곡 하나의 지금 사실로 두 가지를 정한다. 보여도 되는 곡인가(`isShowable`: 곡이 지워지지 않음, ACTIVE 음원이 있음, 아티스트가 AI 추천을 켬, 계정·저작권 확인 통과, 아티스트 프로필이 있음)와 음원이 바뀌었는가(`availability`: 받은 버전과 지금 ACTIVE 버전 비교)다. 행사를 보지 않는다.
- `audio_url_issuances`(V25)는 `ck_audio_url_issuances_source CHECK (source IN ('EVENT_RECOMMENDATION'))`와 "행사 추천 행은 결과 칸이 있어야 한다"(`ck_audio_url_issuances_event_result`)를 가진다. 결과·곡 FK는 결과 칸이 NULL이면 검사하지 않는다(`MATCH SIMPLE`). 탈퇴 삭제(V25 트리거, V41 `withdraw_account`)는 출처를 보지 않고 회원으로 지운다.
- 계정별 한도의 Redis 키는 `user-request-limit:<한도 이름>:<계정>`이다(`BudgetLedger.key`). 같은 한도를 붙인 API는 한 통을 함께 쓴다.
- HMAC과 키 선례: `OtpDigestService`는 호출마다 `Mac.getInstance("HmacSHA256")`를 얻는다. `JwtConfig`는 Base64 키를 디코드해 32바이트 미만이면 시작하지 않는다. 비밀 값은 용도마다 따로다(`JWT_ACCESS_TOKEN_SECRET`, `SIGNUP_VERIFICATION_HMAC_SECRET`, `IDENTITY_NAME_ENCRYPTION_KEY`).
- 머리글 선례: `Idempotency-Key`는 `@Parameter(required = true) @RequestHeader(value = "Idempotency-Key", required = false)`로 받고 핸들러에서 검사한다(`BoardPostController`, `EventController`).
- `playbackToken`·`PlaybackToken`은 `backend/src`에 없다(`git grep -i playbackToken backend/src` 0건).

### 시연 배포

- 시연 서버는 즉시 추천을 허용 목록 밖 계정에도 연다(02 §8.4, 공개 쓰기 필터의 허용 경로). 방문자가 가입한 행사 관계자 계정도 즉시 추천을 쓴다.
- 시연 서버의 곡은 모두 AI로 만든 시연 음원이다(identity_verification/00).
- 비밀 값은 `backend/deploy/aws/put-secret.sh <이름>`으로 Parameter Store `/nsu-demo/<이름>`에 넣는다. `write-env.sh`가 그 경로의 값을 모두 env 파일로 쓰고 compose가 `env_file`로 넘긴다. 새 비밀 값은 배포 스크립트를 바꾸지 않고 넣을 수 있다.

---

## Rationale

비교표의 관점은 정확성, 보안, 성능, 메모리, 확장성, 운영 부담, 사용자 경험, 구현량이다. 차이가 없는 관점도 행을 남긴다.

### D2 받은 것의 증명

즉시 추천은 결과를 저장하지 않는다(ADR 01). 그래서 재생 주소를 요청한 회원이 그 곡을 실제로 추천받았는지, 그때 어느 음원 버전이었는지를 서버가 따로 알아야 한다.

| 관점 | 가. 재생 표(HMAC, 서버에 저장 안 함) (채택) | 나. 검색 ID와 Redis 저장 | 다. 즉시 추천 결과를 DB에 저장 |
|---|---|---|---|
| 정확성 | 회원·곡·음원 버전·만료를 서명으로 묶어 받은 곡과 당시 버전을 증명한다 | 같다(Redis의 검색 기록으로 증명) | 같다(행사 추천처럼 저장한 결과로 증명) |
| 보안 | 표는 받은 회원만 쓸 수 있다(서명에 회원이 든다). 키가 새면 표를 위조할 수 있지만, 로그인·역할·곡 판정·한도·기록은 그대로 걸린다. 발급한 표를 하나씩 취소할 수 없다(키를 바꾸면 모두 무효) | 검색 ID를 지우면 바로 취소된다. 비밀 값이 없다 | 나와 같다. 결과를 지워 취소한다 |
| 성능 | 응답마다 HMAC 100번 이하(1ms 미만), 발급마다 1번. 저장소 왕복이 없다 | 검색마다 Redis 쓰기 1번(곡 100개), 발급마다 Redis 읽기 1번 | 검색마다 결과 1행과 곡 100행 INSERT. 즉시 추천 응답이 느려진다 |
| 메모리 | 서버 상태가 없다 | 검색마다 곡 100개의 기록을 유효 기간 동안 Redis에 둔다 | DB에 결과가 쌓이고 지우는 작업이 필요하다 |
| 확장성 | 서버를 늘려도 같은 키를 넣으면 된다 | 재생이 Redis에 묶인다. Redis 장애 때 재생이 멈춘다. 재생 한도를 Redis 장애에도 살리려고 `MEMORY_FALLBACK`으로 정한 것(ADR 03 D5)과 어긋난다 | DB 쓰기가 즉시 추천마다 는다 |
| 운영 부담 | 비밀 값 하나(스위치를 켤 때만 필요). 키를 바꾸면 기존 표가 모두 `409`다 | Redis 키 공간과 유효 기간을 관리한다 | 보관·파기 규칙과 처리방침 항목(검색 조건·결과)이 는다. ADR 01의 "결과를 저장하지 않는다"를 바꾼다 |
| 사용자 경험 | 표가 살아 있는 24시간 동안, Redis 장애 중에도 재생된다 | 유효 기간 동안 재생된다. Redis가 다시 시작되면 다시 검색해야 한다 | 결과가 남아 있는 동안 재생된다 |
| 구현량 | 표 클래스 1개, 설정 1개, 테스트 | Redis 저장·조회와 장애 처리 | 표 2개(마이그레이션), 저장·파기 코드, 처리방침, ADR 01 수정 |

- 가를 고른 이유: 확장성(Redis·DB 상태가 없고 Redis 장애에도 재생된다)과 사용자 경험(24시간 재생)이 낫고, 정확성은 같다. 보안의 차이는 발급한 표를 하나씩 취소할 수 없다는 점이다. 취소가 필요한 경우(곡 중단, AI 추천 끔, 아티스트·회원 탈퇴)는 표가 아니라 발급할 때마다 다시 하는 판정이 막는다(D6).
- 받아들인 한계: 키가 새면 24시간 안의 어느 곡이든 표를 위조할 수 있다. 위조한 표로 받을 수 있는 것도 "지금 보여도 되는 곡"의 원본뿐이고, 요청자는 로그인한 EVENT_PARTNER이며 한도와 기록이 걸린다. 키를 바꾸면 기존 표는 모두 무효다.

### D3 표 형식과 서명 키

| 관점 | 가. 새 비밀 값 (채택) | 나. JWT 키에서 용도별 파생(HKDF) | 다. 암호화한 표(AES-GCM) | 라. 서버가 시작할 때 만든 임의 키 |
|---|---|---|---|---|
| 정확성 | 차이 없음(넷 다 위조를 막는다) | 차이 없음 | 차이 없음 | 서버를 다시 시작하거나 둘 이상 띄우면 다른 서버가 만든 표가 `409`다 |
| 보안 | 키가 용도 하나에만 쓰인다. 새도 피해가 재생 표에 그친다 | JWT 키가 새면 재생 표도 위조된다 | 표 안의 음원 버전과 만료 시각을 가린다. 가릴 필요가 있는 값이 아니다 | 키가 서버 메모리에만 있다 |
| 성능 | 차이 없음(HMAC 1번) | 차이 없음(파생은 시작할 때 1번) | 차이 없음(암호화가 조금 무겁지만 1ms 미만) | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 서버가 늘어도 같은 값을 넣으면 된다 | 같다 | 같다 | 서버 하나에서만 맞다 |
| 운영 부담 | Parameter Store 값 하나를 더한다(스위치를 켤 때만) | 새 값이 없다. 대신 JWT 키 교체가 재생 표에 번진다 | 가와 같고, nonce 규칙이 는다 | 없다 |
| 사용자 경험 | 차이 없음 | JWT 키를 바꾸면 화면의 표가 모두 `409`다 | 차이 없음 | 재배포마다 화면의 표가 모두 `409`다 |
| 구현량 | 기동 검사 몇 줄(`JwtConfig` 선례) | HKDF 파생 코드 | nonce·암호화 코드 | 가장 적다 |

- 가를 고른 이유: 보안(용도별 키, 이 저장소의 선례)과 사용자 경험(다른 키의 교체가 번지지 않음)이 낫고, 운영 부담은 스위치를 켤 때 값 하나다.
- 형식 버전 바이트: 형식을 바꾸면(예: 키 ID를 더함) 버전을 올린다. 모르는 버전은 `409`라 화면이 다시 검색한다. 서명 입력 맨 앞의 용도 문자열(ASCII `nsu-instant-playback-v1`)은 같은 키로 다른 것을 서명할 일이 생겨도 섞이지 않게 한다.
- 서명 입력: 용도 문자열 ‖ 형식 버전(1) ‖ 회원 ID(16) ‖ 곡 ID(16) ‖ 음원 버전(8) ‖ 만료 시각(8). 칸 길이가 모두 고정이라 이어 붙여도 경계가 섞이지 않는다.
- 회원과 곡을 표에 넣지 않는 이유: 요청에 이미 있다(로그인 회원, 경로의 곡). 넣지 않으면 표가 짧고, 서명이 둘을 묶으므로 다른 회원이나 다른 곡으로는 서명이 맞지 않는다.
- 검사 순서: 문자 집합(`400`) → 길이 66자 → 디코드한 값을 다시 인코드해 받은 문자열과 같은지(같은 바이트를 다른 문자열로 쓴 표를 거절한다. JDK 디코더는 마지막 문자의 남는 비트를 보지 않는다) → 형식 버전 → 서명(`MessageDigest.isEqual`, 일정 시간 비교) → 만료. 서명을 확인하기 전의 값(음원 버전, 만료 시각)은 쓰지 않는다.
- 환경 변수 이름: 스위치(`MUSIC_PLAYBACK_ENABLED`)와 함께 켜는 값이라 `MUSIC_PLAYBACK_` 앞머리를 쓴다. 설정 키는 표를 만드는 recommendation 모듈의 `recommendation.instant.playback-token-secret`이다.
- 기동 검사: 스위치가 켜져 있으면 키가 없거나, Base64가 아니거나, 디코드해 32바이트 미만일 때 서버가 시작하지 않는다(`IllegalStateException`). 메시지에는 설정 이름과 환경 변수 이름만 넣고 값은 넣지 않는다. Base64 디코더의 예외는 원인으로 붙이지 않는다(그 메시지에 값의 문자가 들어갈 수 있다). 설정 record의 `toString`은 키를 "설정됨"·"없음"으로 가린다(`AiServerProperties` 선례).
- 키 교체: 새 값을 넣고 재배포한다. 기존 표는 모두 `409`가 되고 화면은 다시 검색한다(한도 1건). 두 키를 함께 받는 교체(키 ID)는 시연 규모에 필요하지 않아 뺐다. 형식 버전으로 나중에 더할 수 있다.

### D4 표의 유효 기간

| 관점 | 가. 10분 | 나. 1시간 | 다. 24시간 (채택) | 라. 무기한 |
|---|---|---|---|---|
| 정확성 | 차이 없음(발급마다 판정을 다시 한다) | 차이 없음 | 차이 없음 | 키를 바꾸기 전까지 쓸 수 있어 "결과를 저장하지 않는다"의 뜻이 흐려진다 |
| 보안 | 표가 새도 10분이다 | 1시간 | 24시간. 표는 받은 회원의 로그인으로만 쓸 수 있어 새도 남이 쓰지 못한다 | 한 번 받은 곡을 언제까지나 다시 받는다 |
| 성능 | 다시 검색이 잦아 AI 검색이 는다 | 가보다 적다 | 가장 적다 | 다와 같다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 다시 검색이 AI 서버 부하로 간다 | 차이 작음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 차이 없음 | 차이 없음 | 차이 없음 | 키를 바꿔야만 끊을 수 있다 |
| 사용자 경험 | 10분 뒤 재생이 `409`다. 다시 검색은 한도(연달아 10건, 그 뒤 30분마다 1건)를 쓴다 | 자리를 비웠다 오면 다시 검색해야 한다 | 하루 동안 목록을 두고 들을 수 있다 | 가장 편하다 |
| 구현량 | 같다 | 같다 | 같다 | 만료 검사가 없다 |

- 다를 고른 이유: 사용자 경험(즉시 추천은 다시 검색이 비싸다. 어떤 1시간에도 12건 이하)과 성능(AI 재검색이 준다)이 낫고, 보안 차이는 표가 회원에 묶여 작다.
- 만료 시각은 응답을 만든 시각(초 아래를 버림) + 24시간이고, 응답 하나의 곡은 모두 같은 값이다. 표의 만료는 표 검사에서 한 번만 본다. 검사를 지난 요청은 기록까지 이어 간다(표의 만료와 주소의 만료는 다른 시각이다).

### D5 API 모양

| 관점 | 가. `GET` + `Playback-Token` 머리글 (채택) | 나. `GET` + 쿼리 `?playbackToken=` | 다. `POST` + JSON 본문 | 라. 경로에 표 |
|---|---|---|---|---|
| 정확성 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 보안 | 머리글은 로그에 남지 않는다(nginx는 `$uri`만, 앱은 경로 패턴만 남긴다) | 쿼리는 요청 줄에 들어가 nginx 오류 로그와 Tomcat 로그에 남는다(logging/00). 브라우저 기록에도 남는다 | 본문은 로그에 남지 않는다 | 경로는 nginx 로그(`$uri`)에 남는다 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | nginx·CORS 설정을 바꾸지 않는다(같은 출처이고, 하이픈 이름 머리글은 nginx가 그대로 넘긴다) | 가와 같다 | 시연 서버의 공개 쓰기 필터가 `POST`를 막아 허용 경로를 더해야 한다(`SecurityConfig`, 강석윤 님 파일) | 가와 같다 |
| 사용자 경험 | §2.5와 같은 `GET`과 응답이라 화면의 재생기가 그대로 쓴다 | 가와 같다 | 화면이 두 재생 경로를 다르게 부른다 | 가와 같다 |
| 구현량 | 적다 | 적다 | 필터 예외와 그 테스트가 는다 | 적다 |

- 가를 고른 이유: 보안(표가 로그에 남지 않음)과 운영 부담(필터·nginx·CORS를 바꾸지 않음)이 낫다.
- 머리글 이름에 `X-`를 붙이지 않는다(RFC 6648).
- 경로의 끝(`…/music/{musicId}/audio-url`)을 §2.5와 맞춰 두 재생 주소를 같은 이름으로 찾게 한다.
- 머리글은 `@RequestHeader(required = false)`로 받고 핸들러에서 검사한다(`Idempotency-Key` 선례). 필수로 받으면 머리글이 없는 요청이 역할·한도·스위치보다 먼저 `400`이 되어 검사 순서가 §2.5와 달라진다. OpenAPI에는 `@Parameter(required = true)`로 필수로 보인다(O1).

### D6 검사 순서와 오류

순서는 §2.5를 따르되, 한도 앞에 00 §8의 머리글 거절 문자 검사(`400`)와 역할 검사(`403`)가 온다. 둘 다 한도에 세지 않는다. 인증·역할·한도는 모든 API의 규칙(00 §8)이고, 스위치는 경로 검사보다 먼저다(ADR 03 D2). 표 검사는 경로 검사 뒤, 판정 앞이다.

| 관점 | 가. 머리글 모양 `400` + 나머지 `409` 하나 (채택) | 나. 실패마다 다른 코드 | 다. 모두 `400 VALIDATION_ERROR` |
|---|---|---|---|
| 정확성 | 화면이 할 일(다시 검색)이 하나로 정해진다 | 화면이 할 일은 같은데 코드가 여럿이다 | 서버 키 교체나 만료가 화면 버그와 섞인다 |
| 보안 | 서명이 틀렸는지, 만료됐는지, 남의 표인지 알려 주지 않는다 | 위조 시도에 어느 검사에서 막혔는지 알려 준다 | 가와 같다 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 원인은 서버 `WARN`(이유: `FORMAT`·`SIGNATURE`)으로 본다 | 응답으로 원인이 보인다 | 가와 같다 |
| 사용자 경험 | "검색 결과가 만료되었습니다. 다시 검색해 주세요." 하나 | 같은 문구를 여러 코드에 붙인다 | 일반 입력 오류 문구가 나온다 |
| 구현량 | 코드 1개 | 코드 여럿 | 없음 |

- `409`인 이유: 요청 형식은 맞지만 서버 상태(표를 만든 때의 결과)와 맞지 않는다. 행사 추천의 `409 RECOMMENDATION_OUTDATED`(최신 결과가 아님)와 같은 뜻이다.
- 길이·버전이 틀린 표도 `409`인 이유: 형식을 바꾼 뒤 화면에 남은 옛 표가 다시 검색으로 이어지게 한다. `400`은 표가 없거나 base64url 문자가 아닌 경우, 곧 화면이 표를 잘못 보낸 경우뿐이다.
- 표가 맞으면 곡이 없거나 재생할 수 없을 때 `404 MUSIC_NOT_FOUND`다. 표가 없으면 곡이 있는지 알려 주지 않는다(`404`가 표 검사 뒤다).
- tx2는 ADR 03 D8의 것을 출처만 바꿔 쓴다. 최신 결과 다시 확인(`409 RECOMMENDATION_OUTDATED`)만 빠진다. 표의 만료는 tx2에서 다시 보지 않는다.

### D7 재생 기록

| 관점 | 가. 같은 표, 출처 값 추가 (채택) | 나. 즉시 추천 전용 새 표 | 다. 같은 표 + 표의 해시 칸 |
|---|---|---|---|
| 정확성 | 출처별 결과 칸 규칙을 CHECK 둘로 지킨다 | 같다 | 같다 |
| 보안 | 주소와 표를 저장하지 않는다 | 가와 같다 | 같은 표로 받은 발급을 묶을 수 있지만 쓸 곳이 없다 |
| 성능 | 차이 없음(INSERT 1번) | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 행마다 32바이트 |
| 확장성 | 권리 신고 대응 때 곡별 조회 한 번(`idx_audio_url_issuances_music`) | 두 표를 함께 조회한다 | 가와 같다 |
| 운영 부담 | 탈퇴 삭제(V25 트리거, V41 `withdraw_account`)가 이미 걸린다 | 탈퇴 트리거·`withdraw_account`·처리방침 항목을 하나씩 더한다 | 가와 같다 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | CHECK 교체 마이그레이션과 INSERT 메서드 하나 | 새 표·트리거·함수 수정 | 가 + 칸 |

- ADR 03 D7이 이 쓰임을 미리 정했다("NSU-219는 `source` 값을 더하고 결과 칸을 비워 쓴다").
- 기존 제약 `ck_audio_url_issuances_event_result`는 이름과 식을 그대로 둔다(`AudioUrlIssuancesSchemaIntegrationTest`가 이름으로 확인한다).

### D8 요청 한도

| 관점 | 가. `AUDIO_URL`을 함께 씀 (채택) | 나. 새 한도 `INSTANT_AUDIO_URL` |
|---|---|---|
| 정확성 | 계정의 재생 주소 요청 전체를 한 통으로 센다 | 두 경로를 따로 세어 계정 전체로는 두 배까지 받는다 |
| 보안 | 계정당 원본 주소 발급 속도의 상한이 하나다 | 상한이 두 배다 |
| 성능 | 차이 없음(Redis 명령 1번) | 차이 없음 |
| 메모리 | 차이 없음 | Redis 키가 계정당 하나 는다 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 설정이 그대로다 | 설정 2줄과 한도 표의 행이 는다 |
| 사용자 경험 | 차이 없음. 두 재생을 한 화면에서 섞어 쓰는 일이 드물고, 연달아 30건이면 결과 화면의 곡을 충분히 들을 수 있다 | 차이 없음 |
| 구현량 | 애너테이션 1줄 | 상수·설정·테스트 |

- user_request_limit/00 95행은 "새 한도는 속도나 장애 정책이 다를 때만 만든다"고 정했다. 재생 속도와 장애 정책(`MEMORY_FALLBACK`)이 같다.

### D9 즉시 추천 응답

| 관점 | 가. 곡마다 `playbackToken` + 최상위 `isPlaybackEnabled` (채택) | 나. 최상위 표 맵(`musicId` → 표) | 다. 결과 전체를 서명한 표 하나 |
|---|---|---|---|
| 정확성 | 곡과 표가 한 원소에 있어 짝이 어긋나지 않는다 | 화면이 `musicId`로 찾아야 한다 | 재생 요청마다 곡 목록 전체(최대 100곡)를 다시 보내야 한다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 응답이 곡당 66자 는다(100곡이면 약 7KB) | 가와 비슷하다 | 응답은 작지만 재생 요청마다 머리글이 커진다(곡당 24바이트, 100곡이면 2KB 넘음) |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 차이 없음 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 곡 카드가 자기 표를 가진다(NSU-90 카드 컴포넌트) | 카드에 표를 따로 넘긴다 | 차이 없음 |
| 구현량 | 원소 record 하나 | 맵 조립 | 목록 서명·검사 |

- 가를 고른 이유: 정확성(짝이 어긋나지 않음)과 사용자 경험(카드가 자기 표를 가짐)이 낫다.
- `isPlaybackEnabled`는 §2.0의 행사 추천 응답과 같은 이름·뜻이다(응답 시점의 서버 상태). 스위치가 꺼져 있으면 `isPlaybackEnabled`는 `false`, 각 `playbackToken`은 `null`이고, 두 칸 모두 빼지 않는다(00 §3: 필드를 생략하지 않는다).
- 원소는 §2.1의 칸에 `playbackToken`을 더한 것이다. 행사 추천 응답의 원소(§2.1)에는 이 칸이 없다.

### D10 시연 공개 쓰기 필터

| 관점 | 가. 예외 없음, `GET`은 지나감 (채택) | 나. 허용 목록 밖 계정은 `403 DEMO_WRITE_NOT_ALLOWED` |
|---|---|---|
| 정확성 | 즉시 추천을 쓸 수 있는 계정이 재생도 쓴다(§8.4와 같은 범위) | 즉시 추천은 되는데 재생은 막혀, 화면이 두 상태를 구분해야 한다 |
| 보안 | 방문자가 받는 원본은 AI로 만든 시연 음원이다. 발급은 판정·한도·기록을 거친다 | 방문자는 원본을 받지 못한다 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 방문자의 재생 기록이 쌓인다(탈퇴와 초기화 때 지운다) | `SecurityConfig`(강석윤 님 파일)를 고친다 |
| 사용자 경험 | 방문자가 시연에서 곡을 들을 수 있다(12-18 시연의 요청) | 방문자는 들을 수 없다 |
| 구현량 | 없다 | 필터 수정과 테스트 |

- 가를 고른 이유: 사용자 경험(시연에서 곡을 듣는 것이 이 작업의 목적)과 정확성(즉시 추천과 같은 범위)이 낫다. 보안 차이는 받는 것이 AI 시연 음원이라 작다.
- 공개 쓰기 필터는 메서드로 막고 `GET`은 지나간다(identity_verification/00 40행). 재생 기록은 방문자가 서버에 올리는 내용(곡, 글, 행사)이 아니라 서버가 남기는 감사 기록이다. §2.5와 같이 이 `GET`도 예외 목록에 적는다(그 ADR 40행·512행).

### D11 로그와 캐시

ADR 03 D11을 그대로 따른다. 다른 안은 따로 두지 않았다.

- 표와 주소는 로그·예외 메시지·`toString`에 남기지 않는다. 표를 담는 record(서비스 결과의 곡 원소, 응답 원소)는 `toString`에서 표를 가린다.
- 표 검사 실패 중 형식(`FORMAT`)과 서명(`SIGNATURE`)은 `WARN`으로 회원 ID, 곡 ID, 이유만 남긴다. 위조 시도와 키 교체를 알아보기 위해서다. 남의 표나 다른 곡의 표는 서명이 맞지 않아 `SIGNATURE`로 남는다(회원과 곡은 서명 입력이다). 만료는 정상 흐름이라 남기지 않는다.
- 발급 성공마다 로그를 남기지 않는다(재생 기록이 그 역할이다).
- 머리글의 거절 문자(U+0085 등)는 Spring Security 방화벽이 `Playback-Token`을 읽을 때 `RequestRejectedException`으로 거절하고, 그 메시지에는 머리글 원문(표)이 들어간다. 프레임워크가 만든 메시지라 앱이 고칠 수 없다. 장치는 `GlobalExceptionHandler`가 메시지와 원인을 로그에 남기지 않고 `400`으로 답하는 것이다(멱등 키와 같은 장치, 14 §7.1). 원문 없는 예외로 감싸지 않았다. 감싸려면 방화벽 검사 앞에 필터를 더 둬야 하는데, 이 예외가 로그에 닿는 길은 이 처리기 하나다. 한계: `org.springframework.web`을 `DEBUG`로 올리면 Spring MVC가 처리한 예외의 원문을 남기므로 운영에서는 올리지 않는다(지금 기본 `INFO`). P6이 실제 Tomcat으로 응답과 로그에 표가 없는지 확인한다(2026-12-13 PR #454 리뷰).
- 두 응답 모두 Spring Security 기본 보안 머리글의 `Cache-Control: no-store`다. 원본 응답의 `no-store`는 ADR 03 D11의 객체 메타데이터 그대로다.

### D12 처리방침과 SSOT

- 처리방침(demo_environment/00 부록 B)은 재생이 배포에 있을 때만 재생 문장을 싣는다. 그 문장 두 곳을 고친다. 재생 기록 항목은 "(주소를 받은 회원, 행사 추천에서 받았으면 그 행사, 곡, 발급 시각)"이 되고, 원본 재생 주소를 받는 사람에 "검색창 즉시 추천에서 그 곡을 받은 행사 관계자(받은 뒤 24시간 안)"를 더한다.
- 즉시 추천의 시연 설명(demo_environment/00 "열린 항목" 표의 "검색창 즉시 추천(NSU-122)이 새 처리 항목을 만들면" 행)은 NSU-122 당시 사실("첫 판에 재생이 없으며")을 그대로 두고, 재생은 NSU-219가 더했다는 문장과 받는 사람 확대는 시연 서버의 시연 기간에 한해 확정했고 그 밖은 팀 확인 전이라는 문장을 덧붙인다.
- 화면의 처리방침 사본(`signup-terms.js`)은 이성범 님이 고친다(요청 글 초안은 지휘 세션에 보낸다).
- SSOT `STORAGE-103`·`SEC-119`의 받는 사람 문장과 `AI-MATCH-050`의 재생 방식 링크, `AI-031`의 동의 범위 문장은 다음 리비전(v1.38) 초안 파일로 지휘 세션에 보낸다. 팀 확인 전 표기를 붙인다.
- 받는 사람 확대는 시연 서버의 시연 기간에 한해 확정했다(2026-12-13 사용자 결정 nsu-219-demo-listener-scope). 시연 서버에서 시연 기간 동안, 즉시 추천으로 그 곡을 받은 행사 관계자(받은 뒤 24시간 안)도 원본 재생 주소를 받는다. 시연 기간은 2026-12-14 결정 뒤 시연 서버의 첫 배포부터 스위치를 끄는 날까지다(2026-12-14 오후 사용자 결정 "이 스위치를 지금부터 켜"). 12-16 배포를 기다리지 않고 그 첫 배포에서 스위치를 켜서 시연(12-18)이 끝난 뒤에도 끄는 날까지 켜 두고, 끄는 날은 12-19 이후다(켜는 때를 뺀 기간은 2026-12-13 밤 사용자 결정 "재생함, 16일에 켜서 계속 켜 둠"대로다). 이 결정이 앞의 "켜기를 승인할 때 사람이 정한 시작·종료 시각"을 대체하므로 시작·종료 시각을 따로 승인받지 않는다(runbook S15). 서버는 주소를 발급할 때 스위치 값만 보고 시연 종료 시각은 보지 않는다. 그래서 새 발급이 멈추는 때는 끄는 설정이 모든 인스턴스에 반영된 때이고, 12-18 시연이 끝난 뒤 끄는 날까지도 자격을 갖춘 행사 관계자가 주소를 받는다. 이 구간도 같은 예외에 넣는다(2026-12-14 사용자 결정). 서버 동작과 문서의 범위가 같다. 시연 기간 사이의 리허설도 같은 기간에 든다(2026-12-13 사용자 결정 nsu-219-rehearsal-in-demo-window). 시연 예외에서도 처리방침의 받는 사람 문장이 이 범위와 같아야 켠다(S15, §4). 이 결정을 넓게 쓰지 않는다. SSOT v1.38은 초안으로 남고, 시연 서버 밖이나 시연 기간 밖에서 켜려면 그 팀 Human Confirm이 여전히 필요하다(runbook S15).
- 아티스트의 AI 분석 동의 문구 v1(ai_recommendation_optin/00 부록 A2의 이력)은 "원본은 그 곡이 최신 추천 결과에 들어간 행사를 등록한 행사 관계자만 들을 수 있다"고 쓴다. 즉시 추천 재생은 이보다 듣는 사람을 넓힌다. 그래서 문구를 v2로 올리고, v1 동의도 유효로 둔다(2026-12-13 사용자 결정 nsu-219-consent-scope).
  - 듣는 사람이 넓어지는 것이 그 ADR 결정 8의 "처리 목적·항목이 바뀌는 개정"에 드는지는 법 검토 전 판단이다. 처리 목적(추천 결과 재생)과 항목(올린 원본)은 같다고 보았다.
  - 근거: 승인된 SSOT `AI-031` v1.12의 동의 문장은 "추천 결과에서 EVENT_PARTNER가 … 원본을 들을 수 있다"로 행사 등록자로 좁히지 않았다. 지금 v1 동의 행은 시연 서버의 팀 계정 것뿐이다(허용 목록 밖 계정은 쓰기가 막혀 AI 추천을 켤 수 없다).
  - (2026-12-13 NSU-267에서 부록 A2를 부록 A로 옮기고 화면과 서버 설정을 v2로 바꿨다. v1은 부록 A2에 이력으로 남겼다. 아래는 그 전의 기록이다.) v2 문구는 ai_recommendation_optin/00 부록 A2에 초안으로 둔다. 부록 A는 지금 적용 중인 v1 그대로다. 화면 테스트(`ai-analysis-consent.test.js`)가 부록 A를 화면과 대조하기 때문이다. 화면 문구 v2(`ai-analysis-consent.js`), 서버 설정 `ai-recommendation.consent-term=ai-analysis:v2`, 부록 A2를 부록 A로 옮기는 수정은 재생 스위치를 켜기 전에 같은 배포로 올린다. 이 PR은 서버 설정을 바꾸지 않는다. 화면이 v1인 채 서버만 v2가 되면 AI 추천 켜기가 실패하기 때문이다(계약 13 §2).
  - 공개 전 조건: 외부에 공개하기 전(허용 목록 밖 계정도 AI 추천을 켤 수 있는 서버를 열기 전)에 v1 동의 행이 남아 있으면 재동의를 받거나, 즉시 추천 재생을 v2 동의자의 곡으로 제한하는 버전 조건을 넣는다.

  | 관점 | 가. v2 동의자의 곡만 재생 | 나. v2 문구 + v1도 유효 (채택) | 다. 판정 뷰에 "v2 이상" |
  |---|---|---|---|
  | 피해 방지(동의) | 동의 범위 밖 재생이 없다 | v1 동의자의 곡이 문구보다 넓게 재생된다. 지금 v1 동의자는 팀 계정뿐이고, 공개 전 조건이 막는다 | 가와 같다 |
  | 정확성 | 곡마다 표가 `null`일 수 있어 계약 불변식이 복잡해진다 | 차이 없음 | 차이 없음 |
  | 성능 | 응답·발급마다 동의 버전 조회 1번 더 | 차이 없음 | 차이 없음 |
  | 메모리·확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
  | 운영 부담 | 재생을 켜기 전에 시드 아티스트 전원 재동의 | 화면·서버 설정을 같은 배포로 | 가 + 행사 추천에서도 빠짐 |
  | 사용자 경험 | 재동의 전에는 즉시 추천 재생이 안 된다 | 시연 재생이 문구 배포에만 묶인다 | 재동의 전에는 행사 추천 목록도 빈다 |
  | 구현량 | 판정·tx2에 버전 조건과 테스트 | 문서와 설정 1줄 | 뷰 교체 마이그레이션과 재동의 화면 |

---

## 설계 상세

### 요청 흐름

```text
POST /api/v1/instant-recommendations (02 §8.1. 바뀌는 곳만)
1~9. 지금과 같다: 인증 → 본문 → 역할 → 한도 INSTANT_RECOMMENDATION → 음악 조건 → 진행 중 → 동시 처리 상한
     → 후보 → AI 검색 → views.showNow(지금 보여도 되는 곡만, 보낸 음원 버전 = 지금 ACTIVE 버전)
10. isPlaybackEnabled = audioUrls.isEnabled()
11. 켜져 있으면 곡마다 playbackToken = tokens.issue(호출자, 그 곡의 보낸 음원 버전, 만료 시각)
    만료 시각 = 지금(초 아래 버림) + 24시간. 응답 하나에 같은 값. 음원 버전은 Ranking.entries()에서 찾는다
    꺼져 있으면 모든 playbackToken = null
12. 200 {isPlaybackEnabled, recommendations: [... §2.1 원소 + playbackToken]}

GET /api/v1/instant-recommendations/music/{musicId}/audio-url (02 §8.6)
1. 인증                                        401 AUTHENTICATION_REQUIRED (Spring Security)
2. 인자 읽기: Playback-Token에 방화벽이 거절하는 문자   400 VALIDATION_ERROR (세지 않음, 00 §8)
3. 역할 EVENT_PARTNER (@PreAuthorize)            403 ACCESS_DENIED (세지 않음)
4. 계정별 한도 AUDIO_URL (§2.5와 같은 통)           429 TOO_MANY_REQUESTS + Retry-After
5. 재생 스위치 (recommendations.requirePlayback())  503 PLAYBACK_UNAVAILABLE (Retry-After 없음)
6. 경로 형식(소문자 UUID)                         400 INVALID_MUSIC_ID
7. 머리글 모양: 없음·빈 값·base64url 밖 문자          400 VALIDATION_ERROR
8. 표 검사: 길이 66자 → 다시 인코드해 같은가 → 형식 버전 → 서명(호출자, 경로의 곡) → 만료
                                                409 INSTANT_RECOMMENDATION_EXPIRED
9. tx1 읽기 스냅숏(읽기 전용, REPEATABLE READ): views.playable((musicId, 표의 음원 버전))
                                                404 MUSIC_NOT_FOUND. AVAILABLE / MUSIC_REVISED를 정한다
10. 서명(트랜잭션 밖) audioUrls.sign(musicId, 지금 ACTIVE 버전)
                                                404 MUSIC_NOT_FOUND(그 버전 행이 없음) / 503 PLAYBACK_UNAVAILABLE(서명 실패)
11. tx2(READ COMMITTED) lock_timeout 3s → requireActive(호출자) → 아티스트 계정 FOR SHARE → 동의 공유 잠금
    → 곡 판정 다시 → 서명한 버전과 같은가 → 남은 시간 ≥ 30초 → INSERT(source INSTANT_RECOMMENDATION, 결과 NULL)
                                                403 ACCESS_DENIED(호출자가 ACTIVE 아님) / 404 MUSIC_NOT_FOUND(곡을 더 보여 줄 수 없음)
                                                버전이 다르면 기록 없이 롤백 → 새 버전으로 10·11을 한 번 더. 또 다르면 503 PLAYBACK_UNAVAILABLE
                                                / 503 PLAYBACK_UNAVAILABLE(55P03·40P01·남은 시간 부족) / 500(그 밖)
12. 응답 직전 지금 ≥ expiresAt이면                  503 PLAYBACK_UNAVAILABLE(기록은 남음)
13. 200 {url, expiresAt, availability}
```

- 어느 단계든 DB 연결을 연결 대기 상한 안에 빌리지 못하면 `503 SERVER_BUSY`(`Retry-After: 1`, 00 §8)다.
- Tomcat이 앱에 넘기기 전에 거절하는 문자(예: U+0007)가 든 머리글은 Tomcat의 `400`이고 앱의 오류 본문을 보장하지 않는다(14 §7.1 선례).
- 9~12는 `Recommendations.audioUrl`의 서명 → tx2 → 다시 서명 → 만료 검사를 출처를 받는 private 메서드로 나눠 함께 쓴다. 출처에 따라 다른 것은 tx2의 최신 결과 다시 확인(행사 추천만)과 INSERT 한 줄이다.

### 바뀌는 파일

| 파일 | 변경 | 비고 |
|---|---|---|
| `recommendation/result/PlaybackTokens.java` | 새 파일. 표 발급·검사(D2~D4), 기동 검사(D3) | lombok 목록에 더한다 |
| `recommendation/result/InstantSearchProperties.java` | `playbackTokenSecret`(기본 빈 값). `toString`에서 가린다 | |
| `resources/config/recommendation-ai.properties` | `recommendation.instant.playback-token-secret` | |
| `recommendation/result/Recommendations.java` | `search`가 곡마다 표를 붙인 결과를 돌려준다. `instantAudioUrl(...)`. 서명 → tx2 → 다시 서명 → 만료 검사를 출처(행사 추천·즉시 추천)를 받는 private 메서드로 나눈다 | §2.5의 동작은 바꾸지 않는다(§2.5 테스트가 그대로 통과) |
| `recommendation/result/InstantRecommendationController.java` | `GET …/music/{musicId}/audio-url` 핸들러, `@PreAuthorize`, `@UserRequestLimit(AUDIO_URL)`, `@ApiResponse`, 머리글 파라미터 | 경로 형식 검사는 `RecommendationController`의 것을 패키지 안에서 함께 쓴다(복사하지 않는다) |
| `recommendation/result/RecommendationController.java` | `pathId`를 `private`에서 패키지 공개로 바꾼다. 동작은 바꾸지 않는다 | |
| `recommendation/result/InstantRecommendationResponse.java` | `isPlaybackEnabled`, 원소 record(§2.1 칸 + `playbackToken`) | |
| `recommendation/result/AudioUrlIssuanceTable.java` | `insertInstantRecommendation(userId, issued, url)` | |
| `global/exception/ErrorCode.java` | `INSTANT_RECOMMENDATION_EXPIRED`(409) | **다른 사람이 만든 파일(강석윤 님)**. PR 특이사항 |
| `resources/db/migration/V42__allow_instant_recommendation_audio_url_issuances.sql` | 출처 CHECK 교체와 즉시 추천 결과 칸 CHECK | 임시 번호. 머지 직전 `main`의 최댓값을 다시 본다 |
| `test/.../global/config/OpenApiDocsIntegrationTest.java` | 새 경로(operation 73 → 74)와 응답 칸 | 공유 파일. 이 세션만 고친다 |
| `test/resources/lombok-style-files.txt` | 새 운영 파일 | 공유 파일 |
| `test/.../recommendation/result/InstantAudioUrlApiIntegrationTest.java` | 새 파일. P1~P15 | |
| 그 밖의 테스트 | U·S·M·W·O 행 | |

### 타입 스케치

```java
// ── recommendation/result (패키지 안) ──
/** 즉시 추천의 재생 표(API 02 §8.3·§8.6, ADR recommendation_generation/04 D2~D4). 서버에 저장하지 않는다. */
@Slf4j
@Component
class PlaybackTokens {
    static final Duration VALIDITY = Duration.ofHours(24);
    private static final byte VERSION = 1;
    private static final byte[] PURPOSE = "nsu-instant-playback-v1".getBytes(StandardCharsets.US_ASCII);
    private static final int MINIMUM_KEY_BYTES = 32;
    private static final int TOKEN_BYTES = 49; // 버전 1 + 음원 버전 8 + 만료 8 + HMAC 32
    private static final int TOKEN_CHARS = 66; // base64url, 채움 없음
    private static final Pattern BASE64URL = Pattern.compile("[A-Za-z0-9_-]+");

    private final SecretKeySpec key; // 재생 스위치가 꺼져 있으면 null
    private final Clock clock;

    /** 스위치가 켜져 있으면 키를 읽고 검사한다. 없거나 Base64가 아니거나 32바이트 미만이면 시작하지 않는다. 메시지에 값을 넣지 않는다. */
    PlaybackTokens(InstantSearchProperties properties, AudioUrls audioUrls, Clock clock) { … }

    /** 응답 하나의 만료 시각: 지금(초 아래 버림) + 24시간. */
    Instant expiryFromNow() { … }

    /** 표 하나. Mac은 스레드에 안전하지 않아 필드로 두지 않는다(OtpDigestService 선례). 스위치가 꺼진 서버에서는 부르지 않는다. */
    String issue(UUID userId, MusicRevision shown, Instant expiresAt) { … }

    /** 머리글 모양만 본다. 없음·빈 값·base64url 밖 문자면 400 VALIDATION_ERROR. */
    static void requireWellFormed(@Nullable String header) { … }

    /** 이 회원·이 곡의 살아 있는 표면 표의 음원 버전을, 아니면 409 INSTANT_RECOMMENDATION_EXPIRED. 형식·서명 실패만 WARN. */
    MusicRevision verify(String token, UUID userId, UUID musicId) { … }
}

/** 즉시 추천 결과. 스위치가 꺼져 있으면 모든 표가 null이다. */
record InstantResult(boolean isPlaybackEnabled, List<InstantItem> items) {}

/** 곡 하나와 그 재생 표. toString에서 표를 가린다. */
record InstantItem(RecommendationView.Item item, @Nullable String playbackToken) { … }

// Recommendations
InstantResult search(MusicConditions conditions, UUID callerId);
/** 즉시 추천 곡의 재생 주소(02 §8.6). 표 검사 → 판정(tx1) → 서명 → 기록(tx2). */
IssuedAudioUrl instantAudioUrl(UUID musicId, String playbackToken, UUID callerId);
/** tx2의 출처별 차이. 행사 추천은 최신 결과를 다시 보고 결과 칸을 쓴다. 즉시 추천은 둘 다 없다. */
private sealed interface IssuanceSource {
    record EventRecommendation(UUID eventId, UUID recommendationId) implements IssuanceSource {}
    record InstantRecommendation() implements IssuanceSource {}
}

// AudioUrlIssuanceTable
@Transactional(propagation = Propagation.MANDATORY)
void insertInstantRecommendation(UUID userId, MusicRevision issued, SignedAudioUrl url);

// 컨트롤러
@GetMapping("/api/v1/instant-recommendations/music/{musicId}/audio-url") // 클래스에 @RequestMapping이 없다. 기존 POST처럼 전체 경로를 쓴다
@PreAuthorize("hasRole('EVENT_PARTNER')")
@UserRequestLimit(RequestBudget.AUDIO_URL)
AudioUrlResponse instantAudioUrl(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable String musicId,
        @Parameter(required = true) @RequestHeader(value = "Playback-Token", required = false) String playbackToken) {
    recommendations.requirePlayback();
    UUID id = pathId(musicId, ErrorCode.INVALID_MUSIC_ID);
    PlaybackTokens.requireWellFormed(playbackToken);
    return AudioUrlResponse.of(recommendations.instantAudioUrl(id, playbackToken, UUID.fromString(jwt.getSubject())));
}
```

### 재생 기록 표 변경 (V42)

```sql
-- 즉시 추천의 재생 기록 (API 02 §8.6, ADR recommendation_generation/04 D7, NSU-219)
-- 출처 값 INSTANT_RECOMMENDATION을 더하고, 그 출처의 행은 추천 결과 칸을 비워 쓰게 한다.
-- ALTER TABLE은 audio_url_issuances에 ACCESS EXCLUSIVE 잠금을 잡고, 새 CHECK를 확인하려고 표를 한 번 읽는다(재생 기록만 있어 작다).
-- 3초 안에 잠금을 못 얻으면 마이그레이션을 실패시켜 뒤따르는 요청이 줄을 서지 않게 한다(V25 선례).
-- 앱을 되돌릴 때는 V42를 남긴다. 이전 버전은 EVENT_RECOMMENDATION만 쓰고 그 행은 새 CHECK를 통과한다.
SET LOCAL lock_timeout = '3s';

ALTER TABLE audio_url_issuances
    DROP CONSTRAINT ck_audio_url_issuances_source,
    ADD CONSTRAINT ck_audio_url_issuances_source
        CHECK (source IN ('EVENT_RECOMMENDATION', 'INSTANT_RECOMMENDATION')),
    ADD CONSTRAINT ck_audio_url_issuances_instant_result
        CHECK (source <> 'INSTANT_RECOMMENDATION' OR recommendation_result_id IS NULL);
```

- 기존 `ck_audio_url_issuances_event_result`(행사 추천 행은 결과 칸이 있다)는 그대로 둔다. 두 CHECK가 출처별 결과 칸 규칙을 함께 지킨다.
- 결과·곡 FK(`fk_audio_url_issuances_result_item`)는 결과 칸이 NULL이면 검사하지 않는다(`MATCH SIMPLE`). 즉시 추천 행의 곡은 `music_id` FK가 지킨다.
- 탈퇴 삭제는 바꾸지 않는다. V25 트리거와 V41 `withdraw_account`가 출처와 관계없이 회원으로 지운다.
- 새 인덱스는 없다. 회원별·곡별 조회는 V25의 두 인덱스를 쓴다.
- 롤백: 앱만 이전 버전으로 되돌리고 V42는 남긴다. 이전 앱은 V42와 호환된다(행사 추천 행만 쓴다). 되돌린 뒤에도 즉시 추천 행은 남고 탈퇴 때 지워진다. 재생 기록은 권리 신고 때 누가 주소를 받았는지 확인하는 근거라 롤백으로 지우지 않는다. 두 CHECK를 손으로 V25의 식으로 되돌리지 않는다. Flyway 이력에 V42 성공이 남아 같은 앱을 다시 배포해도 V42가 돌지 않으므로, 스위치를 켠 뒤 첫 즉시 추천 재생 기록이 `ck_audio_url_issuances_source` 위반으로 실패한다. CHECK를 바꿔야 할 일이 생기면 새 번호의 마이그레이션으로 한다(2026-12-13 PR #454 리뷰).

### 설정

```properties
# recommendation-ai.properties — 즉시 추천 재생 표의 서명 키(ADR recommendation_generation/04 D3).
# 재생 스위치(music.playback.enabled)가 켜져 있으면 필수다. Base64, 디코드해 32바이트 이상. 값은 Parameter Store에만 둔다.
recommendation.instant.playback-token-secret=${MUSIC_PLAYBACK_TOKEN_SECRET:}
```

- 키 만들기: `openssl rand -base64 32`. 넣기: `backend/deploy/aws/put-secret.sh MUSIC_PLAYBACK_TOKEN_SECRET`(runbook S15). `write-env.sh`의 필수 목록(`DEFAULT_REQUIRED`)에는 넣지 않는다. 스위치가 꺼진 배포에는 필요 없기 때문이다. 스위치를 켠 서버는 키가 없으면 시작하지 않으므로 빠뜨려도 조용히 넘어가지 않는다.
- 시험(`src/test/resources`)에는 시험용 키를 둔다. 운영 값과 같은 값을 쓰지 않는다.

### 테스트 기준

API 통합 테스트(`InstantAudioUrlApiIntegrationTest`, Testcontainers PostgreSQL·Redis, 고정 `Clock`, 시험용 자격 증명으로 서명, 시험용 키, AI는 `AudioUrlApiIntegrationTest`·즉시 추천 테스트와 같은 가짜):

| # | 동작 | 확인 |
|---|---|---|
| P1 | 스위치 꺼짐 | 즉시 추천 응답의 `isPlaybackEnabled`가 `false`이고 모든 `playbackToken`이 `null`이다. `GET`은 `503 PLAYBACK_UNAVAILABLE`이고 `Retry-After`가 없다. 경로나 머리글이 틀려도 `503`이다(스위치가 먼저). 기록이 없고 한도 1건을 쓴다 |
| P2 | 스위치 켜짐, 검색 | `isPlaybackEnabled`가 `true`이고 모든 곡에 66자 base64url 표가 있다. 검색은 DB에 행을 쓰지 않는다(재생 기록·추천 결과 0행) |
| P2a | 후보 0곡, 스위치 켜짐과 꺼짐 각각 | 둘 다 `200`, `recommendations: []`. `isPlaybackEnabled`는 켜짐이면 `true`, 꺼짐이면 `false`(서버 상태 그대로) |
| P3 | 받은 표로 재생 주소 | `200`, `expiresAt` = 고정 시각 + 10분, `availability: AVAILABLE`, `Cache-Control: no-store`. 기록 1행(출처 `INSTANT_RECOMMENDATION`, 결과 NULL, 회원·곡·음원 버전·발급·만료가 응답과 맞음) |
| P4 | 맞지 않는 표 | 다른 회원의 표, 다른 곡의 표(경로만 바꿈), 한 바이트를 바꾼 표, 다른 키로 만든 표, 길이가 다른 표, 모르는 형식 버전, 마지막 문자의 남는 비트를 바꾼 표, 만료한 표(만료 시각과 그 1초 뒤)는 모두 `409 INSTANT_RECOMMENDATION_EXPIRED`이고 기록과 서명이 없다. `WARN`은 형식·서명 실패에만 있다 |
| P5 | 머리글 모양 | 머리글 없음, 빈 값, `=`·`+`·`/`가 든 값은 `400 VALIDATION_ERROR`이고 한도 1건을 쓴다 |
| P6 | 방화벽이 거절하는 머리글 | U+0085가 든 머리글은 `400 VALIDATION_ERROR`이고 한도를 쓰지 않으며, 역할이 다른 계정이어도 `403`보다 먼저다(실제 Tomcat으로 보낸다, 14 §10 멱등 키 행과 같은 방식). U+0007은 상태 `400`만 확인한다 |
| P7 | 인증과 역할 | 로그인하지 않으면 `401`. ARTIST는 `403 ACCESS_DENIED`이고 한도를 쓰지 않는다 |
| P8 | 경로 형식 | 대문자·형식이 틀린 `musicId`는 `400 INVALID_MUSIC_ID`다. 스위치가 꺼져 있으면 `503`이 먼저이고, 머리글이 없어도 `INVALID_MUSIC_ID`가 먼저다 |
| P9 | 음원이 바뀜 | 검색 뒤 새 음원이 ACTIVE가 되면 `200 MUSIC_REVISED`, 새 버전의 주소, 기록의 음원 버전은 새 버전이다 |
| P10 | 재생할 수 없게 된 곡 | 검색 뒤 곡 삭제, AI 추천 끔, 계정·저작권 확인 실패(아티스트 정지·권리 중단), 프로필 삭제는 각각 `404 MUSIC_NOT_FOUND`이고 기록이 없다 |
| P11 | tx2 경합(공유 코드가 즉시 추천에도 걸리는지) | 서명 뒤 호출자 탈퇴는 `403`이고 기록이 없다. 서명 뒤 AI 추천 끔은 `404`다(동의 잠금을 기다린 뒤 판정). 서명 뒤 음원이 바뀌면 다시 서명하고 기록은 새 버전 1행이다 |
| P12 | 커밋 뒤 만료 | tx2 커밋 뒤 주소가 만료되면 `503 PLAYBACK_UNAVAILABLE`이고 기록은 남는다 |
| P13 | 한도 | 행사 추천의 재생 주소(§2.5)와 섞어 31번째 요청은 `429`이고 `Retry-After`는 2 이하다 |
| P14 | 로그 | P1~P13의 로그 어디에도 표와 주소 문자열이 없다 |
| P15 | 시연 서버 | `DEMO`에서 허용 목록 밖 EVENT_PARTNER도 `200`이고 기록 1행이 남는다 |
| P16 | `HEAD` | 스위치를 켜고 맞는 표를 실어 보낸 `HEAD`는 즉시 추천(§8.6)과 행사 추천(§2.5) 두 경로 모두 `405`이고 `Allow`에 `GET`이 있다. 서명·기록·한도 차감이 0회다. ARTIST의 `HEAD`도 `405`다(역할보다 먼저) |

그 밖의 테스트:

| # | 동작 | 확인 |
|---|---|---|
| U1 | `PlaybackTokens` 왕복 | 발급한 표를 같은 회원·곡으로 검사하면 그 음원 버전이 돌아온다. 회원·곡·음원 버전·만료 중 하나라도 다르면 `409`다 |
| U2 | 표 모양 | 66자이고 base64url 문자만 쓴다. 같은 입력이면 같은 표다 |
| U3 | 가림 | `InstantItem`, 응답 원소, `InstantSearchProperties`의 `toString`에 표와 키가 없다 |
| S1 | 기동 검사 | 스위치를 켜고 키가 없음·빈 값·Base64 아님·31바이트이면 시작하지 않는다. 메시지에 설정 이름과 환경 변수 이름만 있고 값이 없으며 원인 예외가 없다 |
| S2 | 꺼진 스위치 | 스위치가 꺼져 있으면 키가 없어도 시작한다 |
| M1 | V42 | 즉시 추천 행에 결과 ID를 넣으면 `ck_audio_url_issuances_instant_result` 위반, 결과 NULL이면 들어간다. 행사 추천 행에 결과 NULL은 여전히 `ck_audio_url_issuances_event_result` 위반, 다른 출처 값은 `ck_audio_url_issuances_source` 위반이다. 기존 `AudioUrlIssuancesSchemaIntegrationTest`의 `source가_다른_값이면_거절한다`는 `INSTANT_RECOMMENDATION`을 넣으므로, 허용하지 않는 다른 값(예: `'OTHER'`)으로 바꾼다 |
| W1 | 탈퇴 | 즉시 추천 기록이 있는 회원이 탈퇴하면(트리거 경로, `withdraw_account` 경로) 그 회원의 기록이 모두 지워진다 |
| O1 | OpenAPI 경로 | 새 operation(전체 73 → 74), 응답 코드(`200`·`400`·`401`·`403`·`404`·`409`·`429`·`503`), 필수 `Playback-Token` 머리글 파라미터, 응답 스키마가 §2.5와 같다 |
| O2 | OpenAPI 즉시 추천 응답 | `isPlaybackEnabled`(boolean, 필수), 원소가 §2.1 원소의 칸을 모두 가지고 `playbackToken`(string 또는 null)을 더한다 |

### 원칙을 지키는 테스트

원칙마다 지키는 장치는 하나이고, 테스트는 그 장치를 확인한다.

| 원칙 | 장치 | 테스트 |
|---|---|---|
| 표와 주소를 로그에 남기지 않는다 | 로그 문장에 표·주소를 넣지 않고, 표를 담는 record의 `toString`이 가린다 | P14, U3 |
| 맞는 표 없이는 서명·기록하지 않는다 | `instantAudioUrl`은 `verify`가 돌려준 음원 버전으로만 판정한다 | P4·P5(서명 0번, 기록 0행) |
| 즉시 추천 결과를 저장하지 않는다 | 검색 경로에 INSERT가 없다 | P2 |
| 켜진 서버는 키 없이 시작하지 않는다 | `PlaybackTokens` 생성자의 기동 검사 | S1·S2 |
| 즉시 추천 기록은 결과 칸이 비어 있다 | V42 CHECK | M1 |
| 탈퇴하면 기록을 지운다 | V25 트리거·V41 `withdraw_account`(출처 무관) | W1 |
| 응답을 캐시하지 않는다 | Spring Security 기본 보안 머리글 | P3 |

### API 계약 검토 (`api-and-interface-design`)

| # | 관점 | 확인한 것 | 반영 |
|---|---|---|---|
| 1 | Hyrum의 법칙 | 표는 base64라 화면이 풀어 음원 버전·만료 시각을 읽을 수 있다. 24시간도 화면이 계산할 수 있다 | 계약에 "화면이 해석하지 않는 문자열, 형식·길이·유효 기간은 바뀔 수 있다"를 적었다. 형식 버전 바이트로 바꿀 길을 남겼다. 음원 버전은 계약 칸이 아니다(§2.1 문장 보강) |
| 2 | 오류 일관성 | 00 §8 형식(`code`, `message`)을 그대로 쓴다. 새 코드는 `409 INSTANT_RECOMMENDATION_EXPIRED` 하나다. `503`의 묶음과 `SERVER_BUSY`는 §2.5와 같다 | §8.6 오류 표를 검사 순서대로 적었다 |
| 3 | 상태를 바꾸는 `GET`과 재시도 | `GET`이 재생 기록을 쓴다(§2.5 선례). 다시 보내면 새 주소와 새 기록이 생길 뿐 돈이나 되돌릴 수 없는 효과가 없어 멱등 키가 필요 없다 | §8.6에 "다시 보내도 된다, 기록이 1행 더 생긴다"를 적었다 |
| 4 | 바꾸지 않고 더하기 | §8.3에 칸 둘을 더한다. 꺼진 서버도 칸을 빼지 않고 `false`·`null`로 둔다(00 §3). 지금 화면은 `recommendations`만 읽는다(`instant-recommendation-api.js`의 `toResults`) | §8.3·§7을 고쳤다. 화면 영향 없음을 §8.3에 적었다 |
| 5 | 조건에 따른 응답 모양 | 스위치 상태에 따라 칸이 생기거나 없어지지 않는다. `isPlaybackEnabled`는 서버 상태로만 정하고, 원소의 `playbackToken`은 그 값에 따라 정한다: `false`이면 모든 원소가 `null`, `true`이면 모든 원소가 문자열. 원소가 없으면(후보 0곡) 두 상태 모두 `[]`이고 플래그는 서버 상태 그대로다 | §8.3 문장, P2·P2a 테스트 |
| 6 | 이름 | `isPlaybackEnabled`는 §2.0과 같은 이름·뜻이다. `playbackToken`(camelCase), 머리글 `Playback-Token`(`X-` 없음), 경로 끝 `…/music/{musicId}/audio-url`(§2.5와 같음), 코드 `INSTANT_RECOMMENDATION_EXPIRED`(`RECOMMENDATION_OUTDATED`와 짝) | — |
| 7 | 경계에서 검증 | 머리글 모양(`400`)과 표(`409`)는 컨트롤러와 `PlaybackTokens`에서 한 번만 본다. 서명을 확인하기 전의 값은 쓰지 않는다. 비밀 값은 기동 때 검사한다 | D3 검사 순서 |
| 8 | 모듈 사이 공개 포트 | 새 공개 타입이 없다. `PlaybackTokens`는 패키지 안이고 music의 `AudioUrls`를 그대로 쓴다 | — |
| 9 | 페이지네이션 | 목록이 아니다. §8.3의 0~100개는 그대로다 | 해당 없음 |

### DB 검토 (`supabase-postgres-best-practices`)

| # | 규칙 | 확인한 것 | 반영 |
|---|---|---|---|
| 1 | FK 칸 인덱스 | 새 FK가 없다 | 해당 없음 |
| 2 | 자료형 | 칸을 바꾸지 않는다. 새 값 `INSTANT_RECOMMENDATION`(22자)은 `VARCHAR(32)` 안이다 | — |
| 3 | 짧은 트랜잭션 | tx2는 ADR 03 그대로다. 서명은 트랜잭션 밖이고 tx2 안에 외부 호출이 없다. 잠금 대기는 3초로 끊는다 | — |
| 4 | 잠금 순서와 교착 | tx2의 잠금 순서(호출자 계정 `FOR SHARE` → 아티스트 계정 `FOR SHARE` → 동의 공유 잠금 → INSERT)는 행사 추천과 같다. 빠지는 최신 결과 조회는 잠금이 없다 | — |
| 5 | 마이그레이션 잠금 | `ALTER TABLE`이 `ACCESS EXCLUSIVE`를 잡고 표를 한 번 읽는다. 표는 재생 기록뿐이라 작다. `lock_timeout 3s`로 줄 서기를 막는다 | V42 머리 주석 |
| 6 | 큰 표 | 운영에서 재생 기록이 커지면 같은 변경은 `NOT VALID`로 더하고 다음 마이그레이션에서 `VALIDATE CONSTRAINT`로 나눠야 한다(Flyway는 마이그레이션 하나를 트랜잭션 하나로 돌려 한 파일 안에서는 나눌 수 없다). 지금은 시연 규모다 | 다시 볼 시점: 운영 서버의 재생 기록 보관 기간(NSU-185)을 정할 때 |
| 7 | 제약 | 출처별 결과 칸 규칙을 CHECK 둘로 DB가 지킨다. 기존 제약 이름을 유지한다 | M1 |
| 8 | 멱등한 제약 추가 | Flyway가 버전마다 한 번만 실행하므로 `DO` 블록 검사는 필요 없다. 같은 이름을 `DROP` 뒤 `ADD`하는 것은 한 `ALTER TABLE` 안에서 순서대로 처리된다 | M1이 실제 PostgreSQL 18에서 확인한다 |

Postgres MCP(`postgres_readonly`)가 연결되지 않아(CONNECT_TIMEOUT) 로컬 DB의 행 수와 제약을 직접 보지 못했다. 마이그레이션은 Testcontainers(M1)로 검증한다.

### 외부 API 검토

해당 없음. 외부 데이터·서비스를 새로 쓰지 않는다(서명은 JDK 표준 HMAC, 원본은 이미 쓰는 S3). public-api-scout는 돌리지 않았다.

---

## Consequences

- 시연 서버는 2026-12-14 결정 뒤 첫 배포부터 스위치를 켠다(시연 기간 결정, D12). 스위치가 꺼진 서버는 재생이 없고, 즉시 추천 응답은 `isPlaybackEnabled: false`와 `playbackToken: null`이며 새 경로는 `503`이다.
- 원본을 받을 수 있는 사람이 넓어진다. 행사 추천은 "그 곡이 최신 결과에 있는 행사의 등록자"였다. 즉시 추천은 "검색으로 그 곡을 받은 EVENT_PARTNER(받은 뒤 24시간 안)"다. 즉시 추천은 행사 없이 쓸 수 있어서, 지금 보여도 되는 곡이면 EVENT_PARTNER 누구나 원본을 들을 수 있게 된다. 시연 서버에서는 방문자가 가입한 행사 관계자 계정도 들어가고, 곡은 모두 AI로 만든 시연 음원이다. 시연 서버의 시연 기간은 2026-12-13·12-14 사용자 결정으로 확정했다. 그 밖에서 켜려면 SSOT `STORAGE-103` 다음 리비전 초안(D12)으로 팀 확인을 받는다.
- 한 계정은 재생 주소를 연달아 30건, 그 뒤 2초마다 1건 받는다(Redis가 정상일 때 어떤 1시간에도 1,830건 이하, 행사 추천과 합쳐서). Redis에 접속할 수 없을 때는 서버 메모리로 세고, 메모리 항목 상한이 차면 추적하지 못한 계정의 요청을 세지 않고 통과시킨다(`MemoryBudgetCounter`의 `UNCOUNTED`, ADR 03 D5). 그때는 시간당 상한을 보장하지 않고 재생 기록만 남는다. 즉시 추천은 행사 없이 EVENT_PARTNER 누구나 쓰므로 이 경계가 행사 추천보다 넓게 열린다. 받는 사람 확대의 팀 확인(D12) 근거에 이 경계를 함께 적는다. 결과 100곡의 주소를 약 2.3분에 모두 받을 수 있다. 행사 추천도 같다. 막는 장치는 한도와 재생 기록이다.
- 요청 하나의 비용은 §2.5보다 조금 적다. tx1의 행사·결과 조회와 tx2의 최신 결과 조회 1번이 빠지고 HMAC 1번이 더해진다. 즉시 추천 응답은 HMAC 100번 이하(1ms 미만)와 곡당 66자(100곡이면 약 7KB)가 는다.
- 키를 바꾸면 그 전 표는 모두 `409`이고 화면은 다시 검색한다(즉시 추천 한도 1건).
- 발급한 표는 하나씩 취소할 수 없다. 곡 중단·AI 추천 끔·탈퇴는 발급할 때의 판정이 막는다. 이미 발급한 주소(최대 10분)는 ADR 03과 같다. 권리 신고로 중단한 곡의 주소는 NSU-104가 끊고, 즉시 추천의 주소도 같은 원본 객체를 서명하므로 함께 끊긴다.
- 시연 서버의 방문자도 재생 기록을 남긴다. 처리방침의 "추천 곡을 들은 행사 관계자 회원의 항목"으로 싣고(D12), 탈퇴와 초기화 때 지운다.
- 아티스트의 AI 분석 동의는 v1도 유효로 둔다(D12). 공개 전 조건: 외부에 공개하기 전(허용 목록 밖 계정도 AI 추천을 켤 수 있는 서버를 열기 전)에 v1 동의 행이 남아 있으면 재동의를 받거나, 즉시 추천 재생을 v2 동의자의 곡으로 제한하는 버전 조건을 넣는다. 듣는 사람이 넓어지는 것이 재동의가 필요한 개정인지는 법 검토 전 판단이다.

### 넘기는 것

- SSOT 다음 리비전(v1.38) 초안: `STORAGE-103`·`SEC-119`에 즉시 추천으로 받은 EVENT_PARTNER를 더하고, `AI-MATCH-050`에 이 ADR을 링크하고, `AI-031`에 동의 범위(D12)를 적는다. 지휘 세션에 파일로 보낸다(팀 확인 전).
- NSU-104: 중단한 곡의 발급된 주소를 끊는 방법(객체 이동)은 출처와 관계없이 그 곡의 모든 주소를 끊는다(ADR 03 넘기는 것). 그 이슈에서 두 출처를 함께 확인한다.
- NSU-90·화면(이성범 님): 표를 화면 상태에만 두고, 재생 버튼에서 `Playback-Token`으로 부르고, `409`면 다시 검색을 안내한다. 처리방침 사본(`signup-terms.js`의 `PLAYBACK_IN_DEPLOY` 문장)과 AI 분석 동의 문구 v2(`ai-analysis-consent.js`, 서버 설정과 같은 배포)도 고친다. 요청 글 초안은 지휘 세션에 보낸다.
- 용어집(Linear "용어집 (CONTEXT)"): "재생 표(`playbackToken`)" 항목 초안을 지휘 세션에 보낸다.
- 운영 서버의 재생 기록 보관 기간: NSU-185.
- 측정: 시연 뒤 재생 기록으로 24시간과 한도(30건, 2초)를 다시 본다. 24시간을 바꾸면 처리방침(demo_environment/00 부록 B 4번)의 "받은 뒤 24시간 안"도 함께 고친다.

### 머지 직전 할 일

- Flyway 번호: 임시 V42를 `main`의 가장 큰 번호 다음으로 맞춘다. NSU-245(`music_upload/10`, 브랜치 `feat/NSU-245-music-upload-idempotency-key`)도 새 마이그레이션(그 ADR의 임시 V35)을 만들고 `OpenApiDocsIntegrationTest`·`lombok-style-files.txt`를 고친다. 머지 순서는 지휘 세션이 정하고, 나중에 머지하는 쪽이 번호와 두 파일을 맞춘다.
- `lombok-style-files.txt`: 새 운영 파일을 더한다(공유 파일).
- `OpenApiDocsIntegrationTest`: operation 수 73 → 74(공유 파일. 이 세션만 고친다).
- `ErrorCode.java`: 강석윤 님 파일이다. PR 특이사항에 적는다.
- `docs/adr/demo_environment/00`, `docs/runbook/demo_deployment.md`: 강석윤 님 파일이다. 문장 몇 줄과 표의 행 하나를 고쳤고 PR 특이사항에 적는다.
- `docs/api/00_conventions.md`: 바꾸지 않는다. 새 오류 코드와 검사 순서는 02 §8.6에 있다(00 §8: "한도와 API별 검사 순서는 각 계약 문서에 있다").

---

## Excluded

- 검색 ID를 Redis에 두는 안, 즉시 추천 결과를 DB에 저장하는 안(D2 나·다).
- JWT 키에서 파생한 키, 암호화한 표, 서버마다 만든 임의 키(D3 나·다·라). 두 키를 함께 받는 키 교체(키 ID).
- 10분·1시간·무기한 유효 기간(D4 가·나·라).
- 쿼리·경로에 표를 싣는 안, `POST`(D5 나·다·라).
- 실패마다 다른 오류 코드, 모두 `400`(D6 나·다).
- 즉시 추천 전용 기록 표, 표 해시 칸(D7 나·다).
- 새 한도 `INSTANT_AUDIO_URL`(D8 나).
- 최상위 표 맵, 결과 전체를 서명한 표 하나(D9 나·다).
- 공개 쓰기 필터의 차단(D10 나).
- `musicId`만으로 주는 방식(ADR 01. 받았는지와 당시 음원 버전을 증명할 수 없다).

## Reused

- 재생 스위치 `music.playback.enabled`, `AudioUrls.sign`·`isEnabled`, `SignedAudioUrl`, `IssuedAudioUrl`, `AudioUrlResponse`(ADR 03).
- `RecommendationViews.readOnlySnapshot`·`playable`, `PlayableAudio`.
- `Recommendations`의 tx2(잠금 대기, `AccountWriteAccess.requireActive`, `AiConsentLocks.lockForRead`, 다시 판정, 다시 서명, 남은 시간 검사, 잠금 오류 → `503`).
- `audio_url_issuances`, `AudioUrlIssuanceTable`, V25 탈퇴 트리거, V41 `withdraw_account`.
- `@UserRequestLimit`과 `RequestBudget.AUDIO_URL`.
- `RecommendationController`의 경로 형식 검사.
- HMAC·키 검사 선례(`OtpDigestService`, `JwtConfig`), 설정 가림(`AiServerProperties`), 머리글 받는 방식(`Idempotency-Key`).
- Spring Security 기본 보안 머리글(`Cache-Control`), 보안 방화벽의 머리글 거절(00 §8, 14 §7.1).
- 새로 만든 것: `PlaybackTokens`(결과를 저장하지 않는 즉시 추천에서 받은 것을 증명할 장치가 없다. `git grep -i playbackToken backend/src` 0건).

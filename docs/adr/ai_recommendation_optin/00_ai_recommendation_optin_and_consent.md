# ADR: AI 추천 켜기와 AI 분석 동의 저장, AI_RECOMMENDATION_ENABLED 판정 한 곳

- 상태: **Proposed** (2026-12-03 NSU-201 설계 세션 초안, 사람 판단 4건 확정, 설계 리뷰 1차 지적 6건 반영)
- 요구사항: SSOT `AI-030`, `AI-031` v1.12·v1.14·v1.17, `AI-035`, `AI-038`
- 관련: [NSU-201](https://linear.app/nsu-capstone/issue/NSU-201)(GitHub #312), [NSU-206 끈 뒤 원본·임베딩 처리](https://linear.app/nsu-capstone/issue/NSU-206)(GitHub #325), [NSU-63 추천 생성](https://linear.app/nsu-capstone/issue/NSU-63), [NSU-89 곡 업로드](https://linear.app/nsu-capstone/issue/NSU-89), [NSU-122 즉시 추천](https://linear.app/nsu-capstone/issue/NSU-122), [NSU-167 회원 탈퇴](https://linear.app/nsu-capstone/issue/NSU-167), 서버 협의 [014](https://linear.app/nsu-capstone/document/014-추천-생성-잠금재생-동의-확인행사-snapshot-f9e2dfcf426f) 결정 3
- 계약: [13 AI 추천 설정 API](../../api/13_ai_recommendation_settings.md)
- 관련 ADR: [recommendation_generation/00](../recommendation_generation/00_recommendation_generation.md) §9.3·§11, [music_upload/04](../music_upload/04_music_upload_write_path.md), [authentication/02](../authentication/02_account_withdrawal.md) D4·D7, [artist_profile/00](../artist_profile/00_artist_profile_api.md) 결정 13

---

## Decision

### 1. 판정의 유일한 정의는 DB 뷰 하나다

`AI_RECOMMENDATION_ENABLED`는 DB 뷰 `ai_recommendation_enabled_artists`(칸 `artist_id` 하나)에만 정의한다. 조건은 "계정이 `ACTIVE`인 ARTIST AND 지금 유효한 AI 분석 동의 AND 추천에 쓸 수 있는 곡 ≥ 1"이다(`AI-031` v1.17). 추천에 쓸 수 있는 곡은 권리 근거가 `DECLARED`·`VERIFIED`이고 중단·삭제되지 않은 곡이다. ACTIVE revision은 조건이 아니다.

- 추천 쪽(`JdbcMusicCatalog`)의 fail-closed 조각은 `SELECT artist_id FROM ai_recommendation_enabled_artists`를 가리키는 상수 한 줄로 바뀐다. `MusicCatalog`·`MusicFacts`·다시 보기·재생 주소·즉시 추천 코드는 바뀌지 않는다.
- 이 모듈의 상태 조회도 같은 뷰로 판정을 읽는다. 이유 칸(`is_account_active` 등)은 모듈 안의 상태 뷰 `ai_recommendation_status`가 만든다.
- 뷰는 잠금을 걸지 않는다. 호출한 쪽 트랜잭션의 스냅숏으로 읽힌다.

### 2. 동의 한 건 = 켜 둔 기간 한 행

표 `ai_analysis_consents`의 한 행이 AI 분석 동의 한 건이자 켜 둔 기간 하나다. 열린 행(`ended_at IS NULL`)이 있으면 켜짐, 없으면 꺼짐이다.

- 켜기는 언제나 동의이고 끄기는 언제나 철회다. "켜졌는데 동의가 없는" 상태는 표현할 수 없다.
- 동의 버전(요청 값 그대로)과 동의 시각은 한 번 쓰면 바꿀 수 없다. 허용하는 UPDATE는 열린 기간을 한 번 닫는 것뿐이다(트리거).
- `seq`(identity)가 아티스트별 기간의 순서다. 끈 시각은 가장 큰 `seq` 행의 `ended_at`이다. 서버 시계가 어긋나도 "마지막 기간"이 바뀌지 않는다.
- 같은 버전으로 다시 켜면 아무것도 기록하지 않는다. 다른 버전이면 열린 행을 `SUPERSEDED`로 닫고 새 행을 쓴다.
- 닫는 시각은 잠금을 얻은 뒤 `GREATEST(consented_at, 지금)`으로 정한다. `WITHDRAWN`·`SUPERSEDED`와 운영자 철회(결정 11)가 모두 같다. 서버 시계가 동의를 연 서버보다 늦어도 `ended_at >= consented_at` 검사 때문에 철회가 거절되지 않는다(프로필 `updated_at`의 `GREATEST`와 같은 방식, 설계 리뷰 지적).
- 설정의 `revision`은 아티스트마다 한 행인 작은 표 `ai_recommendation_revisions(artist_id PK, revision)`에 둔다. **성공한 쓰기마다 1씩 오른다.** 상태를 바꾼 켜기, 끄기(이미 꺼져 있어도), 운영자 철회가 모두 같다. 상태를 바꾸지 않은 켜기(같은 버전으로 이미 켜짐)만 올리지 않는다. 행이 없으면 `0`이다. 줄지 않는다.
- 설계 리뷰에서 "낡은 켜기가 철회 뒤에 동의를 되살린다"가 두 번 연속 나왔다(1차: 응답 유실 뒤 재전송, 2차: 이미 꺼진 상태에서 성공한 철회). 두 번째 사례만 막지 않고 장치를 일반화했다. "성공한 철회는 그 전에 화면이 받은 모든 `revision`을 무효로 만든다"가 규칙이고, 위 표가 그 장치다. 1차의 "행 수 + 닫힌 행 수"는 이미 꺼진 상태의 철회를 세지 못해 버렸다.

### 3. 쓰기의 잠금 순서

| 경로 | 순서 |
|---|---|
| 켜기 | `ArtistWriteAccess.require`(`users` `FOR SHARE`) → advisory `ai_analysis_consent:<id>` → 행 |
| 끄기 | `users` `FOR SHARE`(계정 상태는 거절 조건이 아니다) → advisory → 열린 행 닫기·`revision` 올리기 |
| 탈퇴 | `users` UPDATE → advisory → 동의 행·`revision` 행 삭제 |
| 운영자 철회(결정 11) | `users` `FOR SHARE` → advisory → 열린 행 닫기·`revision` 올리기 |

모든 쓰기 경로가 "`users` → advisory → 이 모듈의 행" 한 순서를 따른다. 이 순서가 교착을 막는 단일 장치다. 2차 확인 리뷰에서 "끄기가 advisory를 잡은 뒤 FK 확인(`KEY SHARE`)으로 `users`를 기다리는데, 이메일까지 바꾸는 탈퇴 UPDATE(`FOR UPDATE`)가 그 advisory를 기다린다"는 교착이 나와, 끄기를 예외로 두던 규칙을 없앴다.

- 첫 문장은 `SET LOCAL lock_timeout = '3s'`이고, `55P03`이면 `503 AI_RECOMMENDATION_BUSY`다.
- 새 행은 삽입 가드 트리거가 `ACTIVE` ARTIST인지 확인한다(V11 패턴). 이 표의 INSERT는 켜기뿐이라 가드가 모든 켜기 경로를 덮는다.
- **철회 뒤에 도착한 예전 켜기 요청은 동의를 되살리지 못한다.** 켜기는 화면이 본 `revision`을 함께 보낸다. 잠금 안에서 (1) 같은 버전으로 이미 켜져 있으면 `revision`과 상관없이 `200`이다(응답을 잃은 재전송). (2) 그 밖에는 보낸 `revision`이 지금 값과 다르면 `409 AI_RECOMMENDATION_STATE_CHANGED`이고 아무것도 바꾸지 않는다. 그래서 "켜기 커밋 → 응답 유실 → 다른 탭에서 끄기 → 첫 켜기 재전송"과 "켜기 요청 지연 → 이미 꺼진 상태에서 끄기 `204` → 지연된 켜기 도착"은 모두 `409`로 끝나고 꺼진 상태가 남는다. 끄기에는 전제조건을 두지 않는다. 철회는 언제 도착해도 따르고, 언제나 `revision`을 올린다.
- `revision` 표 쓰기는 advisory 잠금 안에서 한다. 끄기는 먼저 잡은 `users` 행(`FOR SHARE`)이 `WITHDRAWN`이면 아무것도 쓰지 않고 `204`다. 탈퇴가 먼저 커밋되면 끄기는 `users`에서 기다린 뒤 바뀐 행을 보므로 `revision` 행을 만들지 않는다. 끄기가 먼저 `users`를 잡으면 탈퇴 UPDATE가 끄기의 커밋을 기다린 뒤 두 표를 지운다. `SUSPENDED`는 거절하지 않는다(정지 계정의 철회 허용).
- 끄기는 계정 상태를 보지 않는다. 정지 계정도 철회할 수 있다(개인정보 보호법 §37, 09 §4.1 삭제 선례).

### 4. API

`/api/v1/me/ai-recommendation` 한 자원의 `GET`·`PUT {consentVersion, revision}`·`DELETE`다. 응답은 저장된 스위치(`isTurnedOn`)와 계산된 판정(`isRecommendationEnabled`), 이유(`notRecommendableReasons`), 상태 변경 횟수(`revision`)를 나눠 준다. 세부는 계약 13이 정한다.

- 문구 버전은 설정 `ai-recommendation.consent-term=ai-analysis:v2`(2026-12-13 NSU-267에서 `v1`에서 올렸다, 결정 8)이고 `TermVersion`을 재사용한다. 지금 버전이 아니면 `400 REQUIRED_TERMS_NOT_AGREED`다(04 §2.1과 같은 코드). 그래서 `v1`로 켜기를 보내면 `400`이다.
- 요청 한도는 `PROFILE`을 함께 쓴다. 새 오류 코드는 `AI_RECOMMENDATION_BUSY`(503)와 `AI_RECOMMENDATION_STATE_CHANGED`(409) 둘이다.

### 5. 끄면 즉시 제외만 한다 (2026-12-03 사용자 결정 A)

끄면 새 추천 후보·다시 보기·새 재생 주소에서 바로 빠진다. 원본과 임베딩은 지우지 않는다. 데이터 모델은 끈 시각과 "끈 뒤 경과 시간"을 조회할 수 있게 둔다. 삭제 정책은 [NSU-206](https://linear.app/nsu-capstone/issue/NSU-206)이 정한다.

### 6. 머지 순서

- 판정 뷰가 `music`을 읽으므로 이 이슈의 마이그레이션은 #323(V19) 뒤에 머지한다. 번호는 머지 직전 main 최대 + 1이다.
- PR-B 전송 SQL도 같은 규칙이다(결정 12). 나중에 머지되는 쪽이 fail-closed 조각을 뷰로 바꾼다.
- #321이 먼저 머지되었다(2026-12-03). 그래서 이 이슈가 `JdbcMusicCatalog` 상수 한 줄과 통합 테스트를 더한다(recommendation_generation/00 §11 NSU-201 행).

### 7. 탈퇴하면 동의 기록을 파기한다 (2026-12-03 사용자 결정)

- 탈퇴 트랜잭션이 그 아티스트의 `ai_analysis_consents` 행을 모두 지운다. [authentication/02](../authentication/02_account_withdrawal.md) D7(가입 약관 동의 기록 파기)과 같은 근거다. 보존을 요구하는 법령을 찾지 못했다.
- SSOT `AI-038`의 "동의 Audit 별도 보존정책"은 이 결정을 그 정책으로 본다. 보존 의무 법령이 확인되면 그 항목만 분리 보관으로 바꾼다.
- 순서는 `users` 상태 UPDATE → advisory → `ai_analysis_consents`와 `ai_recommendation_revisions` `DELETE`다(결정 3의 잠금 순서와 같다).
- **나중에 머지되는 쪽이 연결한다.** 2026-12-03 main에는 탈퇴 절차가 없다. NSU-201이 나중이면 NSU-201 PR이 탈퇴 트랜잭션에 `DELETE`를 더한다. NSU-167이 나중이면 NSU-167 PR이 더한다. 어느 쪽이든 그 PR에 "열린 동의와 닫힌 이력, `revision` 행이 모두 있는 계정으로 실제 탈퇴 경로를 부르면 모두 지워진다" 통합 테스트를 둔다. authentication/02 D4 표 한 줄은 NSU-167이 더한다(다른 사람이 만든 파일이라 이 PR은 고치지 않는다). NSU-167 이슈에 이 결정을 알리는 댓글은 지휘 세션이 단다.
- 표에는 `DELETE`를 막는 트리거가 없다. 트리거 2는 UPDATE만 본다. `artist_id` FK에는 `ON DELETE` 동작을 두지 않는다. 탈퇴는 `users` 행을 지우지 않기 때문이다(authentication/02 D1).

### 8. 문구 버전이 올라도 이미 한 동의는 유효하다 (2026-12-03 사용자 결정)

- 판정 뷰는 `consent_version`을 보지 않는다. 열린 행이 있으면 버전과 상관없이 동의가 있다.
- 새 동의(켜기)는 지금 버전만 받는다(계약 13 §2). 예전 버전 동의는 닫히지 않고, 같은 아티스트가 지금 버전으로 다시 켜면 `SUPERSEDED`로 닫힌다.
- 문구의 체크박스나 본문 글자를 바꾸면 버전을 올린다([demo_environment/00](../demo_environment/00_demo_signup_screen_and_notices.md) 결정 3과 같은 규칙).
- 처리 목적이나 처리 항목이 바뀌는 개정은 그 개정을 하는 이슈가 재동의 방법을 정한다. 예를 들어 판정 뷰에 "지정한 버전 이상" 조건을 더하는 `CREATE OR REPLACE VIEW`와 화면의 재동의 안내를 함께 낸다.
- 2026-12-13 NSU-219(문구 v2는 부록 A. 처음에는 부록 A2 초안이었고, NSU-267에서 부록 A로 옮겼다. v1은 부록 A2에 이력으로 남김. 사용자 결정 nsu-219-consent-scope): 원본을 듣는 사람에 검색창 즉시 추천으로 곡을 받은 행사 관계자를 더했다. 처리 목적(추천 결과 재생)과 항목(올린 원본)은 같고 듣는 사람만 넓어진다고 보아 v1 동의도 유효로 둔다. 이것이 위 "처리 목적·항목이 바뀌는 개정"에 드는지는 법 검토 전 판단이다. 근거는 둘이다. 승인된 SSOT `AI-031` v1.12의 동의 문장은 "추천 결과에서 EVENT_PARTNER가 … 원본을 들을 수 있다"로 행사 등록자로 좁히지 않았다. 지금 v1 동의 행은 시연 서버의 팀 계정 것뿐이다(시연 서버는 허용 목록 밖 계정의 쓰기를 막아 AI 추천을 켤 수 없다, [identity_verification/00](../identity_verification/00_mvp_sandbox_identity_verification.md) 공개 쓰기). 공개 전 조건: 외부에 공개하기 전(허용 목록 밖 계정도 AI 추천을 켤 수 있는 서버를 열기 전)에 v1 동의 행이 남아 있으면 재동의를 받거나, 즉시 추천 재생을 v2 동의자의 곡으로 제한하는 버전 조건을 넣는다([recommendation_generation/04](../recommendation_generation/04_instant_recommendation_playback.md) D12).

### 9. 곡별 권리 확인·이용 동의(서식 01)와 AI 분석 동의는 역할을 나눈다 (2026-12-03 사용자 결정)

| | 서식 01 (곡 업로드 때, 곡마다) | AI 분석 동의 (마이페이지, 아티스트마다) |
|---|---|---|
| 뜻 | 그 곡의 권리를 가졌고, 서비스가 저장·분석·추천·재생해도 된다는 저작권 허락 | 본인이 AI 추천에 참여한다는 결정 |
| 철회 | 곡을 지운다 | 언제든 끈다 |
| 판정에서 | 동의 기록은 보지 않는다. 곡의 권리 근거(`rights_basis`)만 본다 | 본다 |

- 두 동의를 모두 둔다. 서식 01 문구는 바꾸지 않는다([04](../../api/04_music.md) §2.1, #323).
- 곡 업로드 화면에 "AI 추천은 마이페이지에서 켤 때만 쓰입니다" 한 줄 안내를 둔다. 프론트 요청은 #323 머지 뒤 지휘 세션이 Slack `#dev`로 보낸다.

### 10. 동의 문구는 부록 A이고, 법률 검토를 받지 않았다 (2026-12-03 사용자 결정)

- 문구 ID는 `ai-analysis`다. 처음 버전은 `v1`이었고 2026-12-13부터 지금 버전은 `v2`다(결정 8, 부록 A·A2). 본문에 "졸업 작품 시연용이며 법률 검토 전"을 적는다.
- **법률 검토를 받지 않았다.** 동의 문구와 처리방침 추가 문장 모두 그렇다. PR 특이사항에도 적는다.
- 가입 필수 약관 목록(`SIGNUP_REQUIRED_TERMS`)은 바뀌지 않는다. AI 분석 동의는 가입 조건이 아니라 켤 때 받는 동의다(`AI-030` 자동 참여 없음).
- 가입 `privacy` 약관의 표도 바꾸지 않는다. 그래서 그 약관의 버전이 오르지 않는다. AI 추천에 쓰는 항목의 수집·이용 고지는 AI 분석 동의 문구가 직접 한다(개인정보 보호법 §15 ②).
- 처리방침(`/privacy`, 개인정보 보호법 §30)에는 부록 B의 문장을 더한다. 처리방침 원문([demo_environment/00](../demo_environment/00_demo_signup_screen_and_notices.md) 부록 B)과 화면 상수 파일은 NSU-129가 고치는 중이다. 2026-12-03 지휘 결정으로 design-nsu-129가 처리방침 원문과 화면 상수 요청에 한 번에 싣는다. 이 PR은 그 파일을 고치지 않는다.

### 11. 로그인할 수 없는 정지 계정의 철회는 운영자가 처리한다

정지 계정은 로그인과 토큰 재발급이 막힌다. 그래서 가진 토큰이 만료되면 끄기 API를 부를 수 없다. 이 철회 요구는 처리방침의 개인정보 창구(처리방침 7번)로 받는다(09 §5 "로그인할 수 없는 정지 계정의 삭제 요구"와 같은 선례).

- 운영자는 요청자 본인을 확인한 뒤 runbook의 SQL을 실행한다. 한 트랜잭션에서 `lock_timeout 3s` → `users` 행 `FOR SHARE` → 앱과 같은 advisory 키 → 열린 행을 `ended_at = GREATEST(consented_at, clock_timestamp())`(잠금을 얻은 뒤의 시각, 계약 13 §5), `end_reason = 'WITHDRAWN'`으로 닫고 → **같은 트랜잭션에서 `revision`을 1 올린다**(앱의 끄기와 같은 upsert). 그래서 철회 전에 화면이 받은 `revision`으로 보낸 켜기는 정지가 풀린 뒤에도 `409`다. 트리거 2가 허용하는 유일한 UPDATE라 다른 칸은 바뀌지 않는다.
- 이 SQL은 앱의 끄기와 같은 문장을 쓴다. 구현 PR은 끄기의 SQL을 표 클래스의 상수로 두고, runbook은 그 상수를 그대로 옮긴다. 통합 테스트가 runbook 파일의 SQL 블록과 상수가 같은지 비교해, 한쪽만 바뀌면 실패한다.
- runbook `docs/runbook/ai_consent_withdrawal.md`는 이 이슈의 구현 PR이 더한다(설계 세션이 쓴다).
- 정지가 풀린 뒤에도 꺼져 있다. 다시 켜려면 본인이 다시 동의한다.
- 화면 안내: 동의 문구(부록 A)의 "끄기"와 처리방침 추가 문장(부록 B)에 창구를 적는다.

### 12. AI 서버로 원본을 보내기 전마다 동의를 확인한다 (NSU-63 PR-B와의 계약)

`AI-031`은 "동의 없이 AI로 보내지 않는다"를 요구한다. 업로드한 곡은 AI 처리 전(`PROCESSING`)으로 시작하므로, 한 번도 켜지 않은 아티스트의 곡도 보낼 대상 목록에 들어간다. 그래서 확인은 선택이 아니라 전송 경로의 조건이다.

- 원본을 AI 서버에 보내는 **모든 시도 직전**에 **SELECT 문 하나**로 대상 곡 행과 공개 뷰를 함께 읽는다(예: `FROM music m WHERE m.id = :id AND m.deleted_at IS NULL AND m.suspended_at IS NULL AND m.rights_basis IN (…) AND m.artist_id IN (SELECT artist_id FROM ai_recommendation_enabled_artists)`). 행이 없으면 보내지 않는다. 재시도마다 다시 본다. 한 문장은 한 스냅숏이라 두 조건이 같은 순간에 참이었던 곡만 나간다. 두 SELECT로 나누면 `READ COMMITTED`에서 서로 다른 시점을 읽을 수 있어 금지한다.
- 전송 구현은 NSU-63 PR-B가 한다. PR-B의 인수 기준:
  - AI 추천을 켜지 않은 아티스트가 올린 곡은 AI 호출이 0회다.
  - 끈 커밋 뒤에 시작한 전송 시도는 보내지 않는다.
  - 곡 A만 자격이 있는 상태에서 동의를 철회한 뒤 곡 B의 중단을 풀어도 B의 AI 호출은 0회다.
  - 꺼진 동안 올린 `PROCESSING` 곡은 켠 뒤의 다음 전송 시도에서 보내진다(동의 뒤 정상 전송).
- 공개 뷰는 `JdbcMusicCatalog`와 PR-B의 전송 게이트 `com.nsu.capstone.music.RegistrationSendGate`(design-nsu-63-prb architect 결과, 구현 때 바뀌면 지휘 세션이 알린다)가 읽는다. 계약 13 §10의 소스 스캔 허용 목록에 둘을 적는다.
- PR-B가 NSU-201보다 먼저 머지되면 `JdbcMusicCatalog`처럼 fail-closed 조각을 쓴다(아무것도 보내지 않는다). **두 PR 중 나중에 머지되는 쪽이** 그 조각을 공개 뷰로 바꾸고 위 네 인수 기준을 통합 테스트로 둔다. 그래서 "켠 뒤 정상 전송" 기준이 fail-closed 조각이 남은 채 머지되는 것을 막는다. 판정에 ACTIVE revision이 없어 전송과 판정 사이에 순환이 없다.
- 경계: 확인과 전송 사이(HTTP 호출 중)에 커밋된 끄기는 이미 나간 요청을 막지 못한다. 그 결과는 다시 보기·재생 주소가 끈 상태를 보며 막는다.
- 2026-12-03 지휘 세션을 거쳐 design-nsu-63에 알린다.

## 사람 판단 결과 (2026-12-03 사용자 "모두 권장안으로", 지휘 세션 전달)

| # | 정할 것 | 결정 | 기록 |
|---|---|---|---|
| 1 | 탈퇴 때 동의 기록 파기 또는 보존 | 파기. 법령이 확인되면 그 항목만 분리 보관 | 결정 7 |
| 2 | 동의 문구(이때는 v1, 2026-12-13부터 v2)와 처리방침 추가 항목 | 초안 그대로 시연에 쓴다. "졸업 작품 시연용, 법률 검토 전" 표시 | 결정 10, 부록 A·B |
| 3 | 서식 01과 AI 분석 동의의 겹침 | 둘 다 두고 역할을 나눈다. 판정은 AI 분석 동의만 본다 | 결정 9 |
| 4 | 문구 버전이 오를 때 옛 동의 | 유효. 처리 목적·항목이 바뀌는 개정만 그때 재동의를 정한다 | 결정 8 |

문서 근거로 정한 것:

- 정지 계정의 끄기 허용: 09 §4.1 삭제 선례(정보주체의 권리).
- `REQUIRED_TERMS_NOT_AGREED` 재사용: 04 §2.1 선례.
- 정지가 풀리면 다시 동의하지 않아도 판정이 참으로 돌아온다. 동의를 철회하지 않았기 때문이다. 정지 중에 철회하려면 결정 11을 쓴다.

## 알려진 한계

- **SSOT `AI-035`·`AI-038`의 OFF 삭제는 후속까지 지키지 못한다.** 끈 뒤에도 원본과 분석 결과는 곡을 지우거나 탈퇴할 때까지 남는다. [NSU-206](https://linear.app/nsu-capstone/issue/NSU-206)에서 닫는다.
- 끄기 직전에 시작한 추천 생성은 수집 스냅숏이 끄기 전이면 첫 AI 요청에 그 곡을 넣을 수 있다(recommendation_generation/00 §7.2 경계). 재확인·응답 조립·다시 보기·새 재생 주소는 끈 상태를 본다.
- 이미 발급한 재생 주소는 끈 뒤에도 만료(최대 10분)까지 유효하다(`AI-031` v1.14).
- 전송 전 확인과 AI 호출 사이에 커밋된 끄기는 그 호출을 막지 못한다(결정 12 경계).
- 동의 문구와 처리방침 추가 문장은 법률 검토를 받지 않았다(결정 10).
- "추천에 쓸 수 있는 곡" 조건이 뷰(SQL)와 `EligibilityFilter`(Java)에 두 번 적힌다. 대조 테스트가 둘이 어긋나면 빌드를 깬다.

## 다른 이슈가 정할 것

- **NSU-63 PR-B**: 결정 12의 전송 전 확인(SELECT 하나)과 네 인수 기준을 구현한다.
- **NSU-167 탈퇴**: authentication/02 D4 표에 `ai_analysis_consents`·`ai_recommendation_revisions` 한 줄. 탈퇴 트랜잭션의 `DELETE`는 나중에 머지되는 쪽이 더한다(결정 7).
- **SSOT `AI-031` v1.19(초안)**: 발매 음원 검사 중·보류 곡 제외는 그 상태를 만드는 이슈가 뷰를 `CREATE OR REPLACE`한다.

---

## Rationale

### 사용 예시

```java
// recommendation/result/JdbcMusicCatalog.java (#321) — 바뀌는 곳은 이 상수뿐이다
/** AI_RECOMMENDATION_ENABLED 아티스트. 정의는 ADR ai_recommendation_optin/00의 뷰 하나다. */
private static final String AI_RECOMMENDATION_ENABLED_ARTISTS =
        "SELECT artist_id FROM ai_recommendation_enabled_artists";   // 전: "SELECT NULL::uuid WHERE FALSE"

// activeCandidates(): ... AND m.artist_id IN (RECOMMENDATION_ENABLED_ARTISTS)
// facts(ids):        m.artist_id IN (RECOMMENDATION_ENABLED_ARTISTS) AS artist_recommendation_enabled
```

```http
PUT /api/v1/me/ai-recommendation   {"consentVersion": "v2", "revision": 0}   → 200 상태
PUT /api/v1/me/ai-recommendation   {"consentVersion": "v1", "revision": 0}   → 400 REQUIRED_TERMS_NOT_AGREED (v2 설정이 적용된 서버에서. v1로 한 동의는 유효)
DELETE /api/v1/me/ai-recommendation                           → 204
```

### DDL 스케치 (`V<next>__create_ai_analysis_consents.sql`)

```sql
SET LOCAL lock_timeout = '3s';

CREATE TABLE ai_analysis_consents (
    id              UUID                     PRIMARY KEY,
    seq             BIGINT                   GENERATED ALWAYS AS IDENTITY UNIQUE,
    artist_id       UUID                     NOT NULL REFERENCES users (id),
    consent_version VARCHAR(64)              NOT NULL,   -- 화면에 보여 준 문구 버전, 요청 값 그대로
    consented_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    ended_at        TIMESTAMP WITH TIME ZONE,
    end_reason      VARCHAR(16),                         -- WITHDRAWN | SUPERSEDED
    CONSTRAINT ck_ai_analysis_consents_version CHECK (char_length(btrim(consent_version)) >= 1),
    CONSTRAINT ck_ai_analysis_consents_end_pair CHECK ((ended_at IS NULL) = (end_reason IS NULL)),
    CONSTRAINT ck_ai_analysis_consents_end_reason CHECK (end_reason IN ('WITHDRAWN', 'SUPERSEDED')),
    CONSTRAINT ck_ai_analysis_consents_end_order CHECK (ended_at >= consented_at)
);
CREATE UNIQUE INDEX uk_ai_analysis_consents_open ON ai_analysis_consents (artist_id) WHERE ended_at IS NULL;
CREATE INDEX idx_ai_analysis_consents_artist_seq ON ai_analysis_consents (artist_id, seq DESC);

CREATE TABLE ai_recommendation_revisions (           -- 성공한 쓰기마다 +1 (결정 3)
    artist_id UUID   PRIMARY KEY REFERENCES users (id),
    revision  BIGINT NOT NULL CHECK (revision >= 1)
);

-- 트리거 1: BEFORE INSERT, users FOR SHARE로 ACTIVE ARTIST 확인(V11 require_active_artist_for_profile과 같은 모양, 23514)
-- 트리거 2: BEFORE UPDATE, 동의 칸 변경과 닫힌 행 다시 닫기 거절. users를 읽지 않는다(23514)

CREATE VIEW ai_recommendation_status AS          -- 모듈 안에서만 읽는다
SELECT u.id                AS artist_id,
       u.status = 'ACTIVE' AS is_account_active,
       c.id IS NOT NULL    AS is_turned_on,
       EXISTS (SELECT 1 FROM music m
               WHERE m.artist_id = u.id
                 AND m.deleted_at IS NULL
                 AND m.suspended_at IS NULL
                 AND m.rights_basis IN ('DECLARED', 'VERIFIED')) AS has_recommendable_music
FROM users u
LEFT JOIN ai_analysis_consents c ON c.artist_id = u.id AND c.ended_at IS NULL
WHERE u.role = 'ARTIST';

CREATE VIEW ai_recommendation_enabled_artists AS -- 공개. AI_RECOMMENDATION_ENABLED의 유일한 정의
SELECT artist_id FROM ai_recommendation_status
WHERE is_account_active AND is_turned_on AND has_recommendable_music;
```

### 모듈

- 새 패키지 `com.nsu.capstone.artist.airecommendation`: 컨트롤러, 서비스(`AiRecommendationSettings`), 표 클래스(`AiConsentTable`, 이 모듈의 유일한 SQL 파일), 문구 버전(`AiAnalysisConsentTerm`), 상태 record와 이유 enum, 요청·응답 DTO. 컨트롤러 말고는 package-private이다.
- 상태 record의 "판정 참 ⇔ 이유 없음" 검사는 정적 팩터리에서 한다(compact constructor에서 인스턴스 메서드를 부르지 않는다).
- 공유 파일 변경: `SecurityConfig` 규칙 1줄, `ErrorCode` 2줄(계약 13 §4의 `AI_RECOMMENDATION_STATE_CHANGED`·`AI_RECOMMENDATION_BUSY`), `OpenApiDocsIntegrationTest`, `lombok-style-files.txt`, 00 §10.1 태그 1줄.

### Synthesis decision

`/pstack:architect`(checkpoint 모드)로 구조가 다른 두 후보를 비교했다. 교차 심판은 **Codex**(gpt-6.2-astra high, 후보를 A·B로 가림)가 맡았다.

- 후보 1(공개 인터페이스 최소): 추가 전용 사건 표(ENABLE·DISABLE), 공개 뷰 `artist_id` 한 칸, `PROFILE` 한도 공유.
- 후보 2(데이터 모델 먼저): 켠 기간 행 표, 판정 뷰 하나, 새 요청 한도.
- 두 후보는 따로 설계했지만 "판정은 DB 뷰 하나, API는 한 자원의 GET·PUT·DELETE, advisory 잠금, 동의 수정 거절 트리거"에 모였다.
- 심판은 후보 2를 기본안으로 골랐다(22/30 대 21/30). 결정적 차이는 끄기의 잠금 순서다. 후보 1은 끄기도 INSERT라 가드가 `users`를 다시 잠가, 켜기·끄기·탈퇴가 겹치면 잠금 대기가 순환할 수 있다.
- 후보 1에서 두 가지를 가져왔다. 공개 뷰를 `artist_id` 한 칸으로 줄이고 이유 칸은 모듈 안 상태 뷰에 둔다. 요청 한도는 `PROFILE`을 함께 쓴다.
- 심판 지적을 반영했다. 끈 시각은 `max(ended_at)` 대신 `seq`로 정한 마지막 기간에서 읽는다. 응답 시각은 00 §4 형식(초, `+09:00`)이다. "철회 뒤 스냅숏" 테스트는 "끈 커밋 뒤에 시작한 읽기에서 빠진다"로 기대값을 고쳤다.

### 버린 후보와 이유

| 후보 | 버린 이유 |
|---|---|
| 추가 전용 사건 표(후보 1) | 끄기도 INSERT라 가드가 `users`를 다시 잠근다(잠금 순서 역전). 보존 만료로 마지막 DISABLE만 지우면 옛 ENABLE이 현재 동의로 되살아난다 |
| 현재 상태 표 + 이력 표 | 같은 사실을 두 벌 저장해 맞춰야 한다. upsert의 UPDATE 분기가 삽입 가드를 비켜 간다(V11의 틈) |
| V9 `user_terms_agreements`에 `ai-analysis`로 저장 | `UNIQUE(user_id, term_id)`라 철회·재동의 이력을 담지 못한다. 가입 필수 약관 집합·D7 파기와 묶인다 |
| 판정식을 `JdbcMusicCatalog`의 Java 상수로(#321 원안) | 이 모듈의 상태 조회도 같은 정의가 필요하다. 상수를 public으로 열거나 정의를 복제해야 한다 |
| Java 포트 `Set<UUID> enabledArtists(...)` | 후보 SQL 안의 조인이 별도 조회가 된다. NSU-122가 거절한 호출자용 판정 메서드가 생긴다. 곡 표 SQL이 이 모듈 Java에 생겨 #321 §9.3을 깬다 |
| 판정 결과를 칸에 저장하고 트리거로 갱신 | 계정·동의·곡 세 소유자의 쓰기마다 갱신 트리거가 필요하다. 트리거가 `users`를 잠그면 교착 위험이 생기고, 판정이 실제와 어긋날 수 있다 |
| 새 요청 한도 `AI_RECOMMENDATION` | 철회가 프로필 수정 한도에 막히지 않는 장점이 있다. 그러나 공유 파일과 설정 테스트 변경이 늘어 첫 PR에서는 `PROFILE`을 함께 쓴다. 막혀도 `Retry-After`(최대 2분) 뒤에 끌 수 있다 |

### NSU-122 요구와의 관계

NSU-122는 "판정을 `MusicCatalog` 뒤 한 곳에 두고, 호출자용 판정 메서드를 만들지 않는다"를 요구했다.

- 지킨 것: 추천 쪽 호출자는 `MusicCatalog` 두 메서드만 쓴다. 판정 메서드가 없다. NSU-122 코드는 바뀌지 않는다. 곡 표 SQL은 `recommendation.result`에서 `JdbcMusicCatalog` 한 파일에만 있다.
- 다른 것: 판정식은 `JdbcMusicCatalog`의 Java 상수가 아니라 이 ADR의 DB 뷰에 있다. 상수는 뷰 이름을 가리키는 한 줄이다.
- 2026-12-03 지휘 세션을 거쳐 design-nsu-122·design-nsu-63에 알렸다.

### 계약 검토 (api-and-interface-design)

- 응답에서 끈 시각(`turnedOffAt`)을 뺐다. 화면이 쓸 곳이 없고, 내보내면 화면이 그 값에 기대게 된다. 끈 시각은 표에 남아 NSU-206이 쓴다. 필요해지면 필드를 더한다(하위 호환 추가).
- 공개 뷰의 이름과 칸을 다른 모듈과의 계약으로 계약 13 §6에 적었다. 조건 변경은 같은 이름의 `CREATE OR REPLACE`, 칸 변경은 새 이름의 뷰다.
- 켜기는 같은 요청을 다시 보내도 결과가 같다. 끄기는 멱등이 아니다. 보낼 때마다 그 시점의 동의를 닫고 `revision`을 올리므로, 응답만 잃은 뒤 다른 탭에서 다시 켠 상태에 같은 `DELETE`를 다시 보내면 새 동의까지 닫는다. 그래서 화면은 `DELETE` 응답을 받지 못하면 자동으로 다시 보내지 않고 `GET`으로 상태를 확인한다(계약 13 §1·§9). 같은 요청의 겹침은 advisory 잠금이 한 줄로 세우고, 3초 안에 못 잡으면 `503`이다. 멱등 키 대신 켜기에 `revision` 전제조건을 둔다(결정 3). 키는 요청마다 저장해야 철회 뒤 재전송을 막을 수 있지만, `revision`은 아티스트마다 한 행이다. 끄기는 전제조건 없이 언제나 따르고 `revision`을 올린다.

### 외부 서비스

외부 데이터·서비스가 필요한 기능이 아니라 public-apis 목록 검토는 하지 않았다.

## Consequences

- 저장소의 첫 DB 뷰다. 조건을 바꾸려면 새 마이그레이션(`CREATE OR REPLACE VIEW`)이 필요하다. 칸 순서·타입을 바꾸는 변경은 새 이름의 뷰로 한다.
- `music`의 `rights_basis`·`suspended_at`·`deleted_at`을 지우는 마이그레이션은 뷰 의존성 때문에 실패한다. 판정을 조용히 깨는 변경이 막힌다. 칸 이름 변경은 성공하고 뷰 정의도 새 이름을 따라간다(PostgreSQL은 칸을 번호로 기억한다). `music_upload/04` §4 "칸의 소유자"에 "읽는 쪽: NSU-201 판정 뷰"를 더했다.
- 후보 조회는 켜진 아티스트마다 곡 `EXISTS`를 한 번 부른다. MVP 규모(아티스트 수백, 곡 3개 이하)에서는 작다. 첫 PR 통합 테스트에서 `EXPLAIN`을 남긴다. `shortcut: 아티스트 전체를 훑는 판정, 아티스트 1만 명 또는 재확인 한도에 근접하면 다시 본다`.
- 12-12 공개 조건이다(2026-12-03 사용자 결정: 즉시 추천 "배포됨" = 곡이 실제로 나옴). 선행 PR #323·#321은 2026-12-03에 머지되었다. 쓰기 API의 외부 공개는 NSU-158(시연 쓰기 차단) 뒤다(09 §4.1과 같다).

---

## 부록 A. AI 분석 동의 문구 (ID `ai-analysis`, v2, 법률 검토 전)

체크박스: **[필수] AI 음악 분석과 추천 결과 재생에 동의합니다.**

AI 추천을 켜면 다음에 동의하게 됩니다. 이 문구는 졸업 작품 시연용이며 법률 검토 전입니다.

| 항목 | 내용 |
|---|---|
| 하는 일 | 올린 곡을 AI가 분석해 행사와 어울리는 곡을 찾고, 행사 관계자에게 추천합니다 |
| 분석하는 것 | 올린 곡의 음원(처음 56초). 분석 결과(음악 특징 값)를 만들어 둡니다 |
| 추천 결과에서 듣기 | 내 곡이 최신 추천 결과에 들어간 행사를 등록한 행사 관계자와, 검색창 즉시 추천에서 내 곡을 받은 행사 관계자(받은 뒤 24시간 안)는 추천 목록에서 올린 원본을 들을 수 있습니다. 재생 주소는 들을 때마다 새로 만들고 10분 뒤 만료됩니다. 재생 주소를 받은 회원, 곡, 발급 시각과 행사 추천에서 받았으면 그 행사를 기록합니다 |
| 함께 보이는 정보 | 추천 목록에는 곡 제목, 활동명, 신뢰 정보가 함께 보입니다. 검색창 즉시 추천에서는 행사를 등록하지 않은 행사 관계자 회원도 이 정보를 볼 수 있습니다. 원본 듣기는 위 "추천 결과에서 듣기"의 행사 관계자만 할 수 있습니다 |
| 기록하는 것 | 동의한 문구의 버전과 동의 시각, 끈 시각. 탈퇴하면 바로 지웁니다 |
| 끄기 | 마이페이지에서 언제든 끌 수 있습니다. 계정이 정지되어 로그인할 수 없으면 처리방침의 개인정보 창구로 요청할 수 있습니다. 끄면 바로 새 추천에서 빠지고, 이미 만든 추천 목록에서도 빠지며, 새 재생 주소를 만들지 않습니다. 이미 만든 재생 주소는 만료(최대 10분)까지 쓸 수 있습니다 |
| 끈 뒤의 곡과 분석 결과 | 올린 곡과 분석 결과는 남지만 추천에는 쓰지 않습니다. 곡을 지우거나 탈퇴하면 삭제 절차가 시작되어 원본은 7일 안에, 분석 결과는 30일 안에 지우거나 개인을 알아볼 수 없는 통계로 바꿉니다. 다시 켜면 다시 동의를 받고 바로 추천됩니다 |
| 동의하지 않으면 | AI 추천에 참여하지 않습니다. 곡 업로드, 프로필, 행사 보기 같은 다른 기능은 그대로 쓸 수 있습니다 |

- 곡마다 따로 묻지 않습니다. 곡 업로드 때 받은 권리 확인·이용 동의(곡별)와 별개입니다.
- 추천에 쓰이려면 이 동의와 함께 추천에 쓸 수 있는 곡이 1개 이상 있어야 합니다.

근거: SSOT `AI-030`, `AI-031` v1.12·v1.14·v1.17, `STORAGE-103`·`SEC-119` v1.12(재생 대상, 10분 만료, 재생 기록), `AI-038`(결정 5: 끄면 즉시 제외만), 개인정보 보호법 §15 ②(목적·항목·보유 기간·거부권과 불이익). "끈 뒤의 곡과 분석 결과" 행은 NSU-206이 삭제 정책을 정하면 고치고 버전을 올린다.

## 부록 B. 처리방침에 더할 문장 (초안, 법률 검토 전)

[demo_environment/00](../demo_environment/00_demo_signup_screen_and_notices.md) 부록 B의 번호에 맞춘다. 가입 `privacy` 약관의 표는 바꾸지 않는다(결정 10).

- **1. 처리 목적**에 더한다: "AI 음악 분석과 추천(AI 추천을 켠 아티스트만)."
- **2. 처리 항목과 보유 기간** 아래에 표를 더한다. 재생 기록은 주소를 받은 회원(행사 관계자)의 정보라 아티스트 표와 나눈다(2026-12-07 NSU-87 설계 리뷰).

  | AI 추천을 켠 아티스트의 항목 | 목적 | 보유 기간 |
  |---|---|---|
  | AI 분석 동의 기록(동의한 문구 버전, 동의 시각, 끈 시각) | 동의 확인 | 탈퇴하면 바로 지웁니다. 그 전에는 <초기화 날짜>까지 |
  | 올린 곡의 AI 분석 결과(음악 특징 값) | AI 추천 | 곡을 지우거나 탈퇴하면 30일 안에 지우거나 개인을 알아볼 수 없는 통계로 바꿉니다(원본 음원은 7일 안). 늦어도 <초기화 날짜>까지. AI 추천을 끈 뒤에도 남지만 추천에는 쓰지 않습니다 |

  | 추천 곡을 들은 행사 관계자 회원의 항목 | 목적 | 보유 기간 |
  |---|---|---|
  | 재생 주소 발급 기록(주소를 받은 회원, 행사 추천에서 받았으면 그 행사, 곡, 발급 시각) | 재생 확인 | 주소를 받은 회원이 탈퇴하면 그 회원의 기록을 바로 지웁니다. 곡의 아티스트가 탈퇴해도 들은 회원의 기록은 남습니다. 그 전에는 <초기화 날짜>까지 |

- **4. 다른 회원에게 보이는 정보**에 더한다: "AI 추천을 켠 아티스트의 곡은 행사 관계자 회원에게 추천 목록으로 곡 제목, 활동명, 신뢰 정보와 함께 보입니다. 검색창 즉시 추천에서는 행사를 등록하지 않은 행사 관계자 회원도 볼 수 있습니다. 원본 재생 주소는 그 곡이 최신 추천 결과에 들어간 행사를 등록한 행사 관계자와, 검색창 즉시 추천에서 그 곡을 받은 행사 관계자(받은 뒤 24시간 안)만 받을 수 있습니다." (NSU-219, demo_environment/00 부록 B 4번과 같은 문장)
- **7. 정보주체의 권리**에 더한다: "AI 분석 동의는 마이페이지의 AI 추천 스위치를 끄면 언제든 철회됩니다. 계정이 정지되어 로그인할 수 없으면 위 창구로 요청하면 본인 확인 뒤 철회합니다."
- 열린 항목: AI 서버가 시연 서버와 다른 업체에서 돌면 **5. 처리 위탁**에 그 업체를 더한다(NSU-150에서 확인). 올린 곡의 음원 자체는 곡 업로드(NSU-89)의 처리 항목이다.

## 부록 A2. AI 분석 동의 문구 v1 (이력)

2026-12-13 NSU-267(김동엽 님 제안 (가): 화면·서버 설정·이 문서를 한 PR로)에서 화면(`ai-analysis-consent.js`)과 서버 설정(`ai-recommendation.consent-term`)을 v2로 바꾸며 부록 A를 v2로 올렸다. 재생 스위치를 켜는 시연 서버의 첫 배포(2026-12-14 결정 뒤)에 들어간다([recommendation_generation/04](../recommendation_generation/04_instant_recommendation_playback.md) D12). v1 동의는 결정 8의 2026-12-13 항목대로 유효하다.

v1이 v2와 다른 곳은 "추천 결과에서 듣기" 행 하나다. 나머지 행, 체크박스, 머리말, 아래 두 줄은 부록 A와 같다.

| 항목 | 내용 (v1) |
|---|---|
| 추천 결과에서 듣기 | 내 곡이 최신 추천 결과에 들어간 행사를 등록한 행사 관계자는 추천 목록에서 올린 원본을 들을 수 있습니다. 재생 주소는 들을 때마다 새로 만들고 10분 뒤 만료됩니다. 재생 주소를 받은 회원, 행사, 곡, 발급 시각을 기록합니다 |

v2의 근거: 부록 A의 근거에 더해 SSOT `STORAGE-103`·`SEC-119`·`AI-031` v1.38 초안(팀 확인 전), 결정 8의 2026-12-13 항목. 즉시 추천으로 곡을 받은 행사 관계자가 원본을 듣는 것은 시연 서버의 시연 기간(2026-12-14 결정 뒤 첫 배포부터 스위치를 끄는 날까지. 끄는 날은 12-19 이후)에만 허용한다(runbook S15, #455, 끝은 2026-12-14 사용자 결정).

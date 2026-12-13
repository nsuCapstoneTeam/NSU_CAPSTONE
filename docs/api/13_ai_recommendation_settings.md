# AI 추천 설정 API

ARTIST가 자기 AI 추천 참여를 켜고(AI 분석 동의) 끄고(동의 철회) 상태를 보는 API다. 추천 생성·다시 보기·재생 주소·즉시 추천은 이 API가 저장한 값으로 계산한 `AI_RECOMMENDATION_ENABLED` 판정을 쓴다.

- 구현 이슈: NSU-201(GitHub #312)
- 요구사항: SSOT `AI-030`(Artist가 마이페이지에서 직접 활성화, 자동 참여 없음), `AI-031` v1.12(재생 동의 포함, 켤 때 한 번, 동의 시각·약관 버전 기록)·v1.14(끄면 다시 보기·새 재생 주소 제외, 발급한 주소는 최대 10분 유효)·v1.17(판정 조건), `AI-035`·`AI-038`(끈 뒤 삭제. 이 이슈 범위 밖, §0)
- 결정 기록: [ai_recommendation_optin/00 AI 추천 켜기와 AI 분석 동의](../adr/ai_recommendation_optin/00_ai_recommendation_optin_and_consent.md)
- 관련 계약: [02 추천 응답](./02_recommendation_trust_and_new_artist.md) §1(후보 조건)·§2.5(재생 주소)·§4.2(다시 보기), [04 곡 API](./04_music.md) §1.1(추천에 쓰이는 조건)·§2.1(곡별 권리 확인·이용 동의), [09 아티스트 프로필 API](./09_artist_profile.md) §4.1(같은 모양의 본인 쓰기 API)
- 서버 협의: [014](https://linear.app/nsu-capstone/document/014-추천-생성-잠금재생-동의-확인행사-snapshot-f9e2dfcf426f) 결정 3(다시 볼 때와 재생 주소를 발급할 때 지금의 판정을 본다)
- 공통 규칙: [00_conventions.md](./00_conventions.md). 에러 형식은 [ADR-007](../adr/ADR-007-spring-backend-global-exception-handling.md)을 따른다. Scalar 태그 이름은 `AI 추천 설정`이다(00 §10.1 목록에 더한다)

> 상태: 2026-12-03 NSU-201 설계 세션 초안. 설계 리뷰 전이다.

---

## 0. 범위

| 이 문서가 정한다 | 이 문서가 정하지 않는다 |
|---|---|
| 켜기·끄기·상태 조회(§1~§4) | 끈 뒤 원본·임베딩 삭제(`AI-035`·`AI-038`, NSU-206) |
| 저장과 동시성(§5) | 탈퇴 때 동의 기록 파기의 구현(NSU-167, ADR 결정 7) |
| `AI_RECOMMENDATION_ENABLED` 판정의 정의와 읽는 곳(§6) | 추천 후보·다시 보기·재생 주소의 응답 모양(02) |
| 화면이 바꿀 것(§9), 테스트 기준(§10) | AI 서버에 원본을 보내기 전 확인(NSU-63 PR-B) |

- **알려진 한계**: 끄면 바로 새 추천·다시 보기·새 재생 주소에서 빠진다. 올린 원본과 분석 결과(임베딩)는 곡을 지우거나 탈퇴할 때까지 남는다. SSOT `AI-035`(켜져 있는 동안만 저장)와 `AI-038`(끄면 원본 7일·임베딩 30일 안에 삭제)의 OFF 부분은 [NSU-206](https://linear.app/nsu-capstone/issue/NSU-206)이 끝날 때까지 지키지 못한다(2026-12-03 사용자 결정 A).

## 1. 엔드포인트

| 동작 | 메서드·경로 | 호출 주체 | 성공 |
|---|---|---|---|
| 상태 조회 | `GET /api/v1/me/ai-recommendation` | ARTIST(계정 상태 무관) | `200` + §3 |
| 켜기(AI 분석 동의) | `PUT /api/v1/me/ai-recommendation` | `ACTIVE` ARTIST | `200` + §3 |
| 끄기(동의 철회) | `DELETE /api/v1/me/ai-recommendation` | ARTIST(계정 상태 무관) | `204` |

- 자원은 "내 AI 추천 설정" 하나다(00 §2 1:1 하위 자원, 단수형).
- 켜기는 언제나 동의다. 동의 없이 켜는 방법은 없다. 끄기는 언제나 철회다. 다시 켜면 다시 동의한다.
- 켜기는 같은 요청을 다시 보내도 결과가 같다(§2).
- 끄기는 보낼 때마다 그 시점의 동의를 닫는 무조건 철회다(ADR 결정 3). 응답만 잃은 뒤 다른 탭·기기에서 다시 켰다면, 같은 `DELETE`를 다시 보내면 그 새 동의까지 닫는다. 그래서 화면은 `DELETE` 응답을 받지 못했을 때 자동으로 다시 보내지 않고 `GET`으로 지금 상태를 확인해 보여 준다(§9).

## 2. 요청 본문 (켜기)

| 필드 | 타입 | 필수 | 규칙 |
|---|---|---|---|
| `consentVersion` | 문자열 | O | 화면에 보여 준 AI 분석 동의 문구의 버전(지금 `v2`. 2026-12-13 NSU-267에서 `v1`에서 올렸다). 빠짐·`null`·빈 문자열·공백뿐·64자 초과는 `400 VALIDATION_ERROR`. 지금 버전이 아니면 `400 REQUIRED_TERMS_NOT_AGREED` |
| `revision` | 정수 | O | 화면이 마지막으로 받은 상태의 `revision`(§3). 빠짐·`null`·음수는 `400 VALIDATION_ERROR` |

- 문구는 가입 약관·곡별 권리 확인 동의처럼 서버 설정의 `<문구 ID>:<버전>`(`ai-recommendation.consent-term=ai-analysis:v2`)으로 관리한다. 화면은 버전만 보낸다([04](./04_music.md) §2.1과 같은 규칙).
- 서버는 요청 값을 그대로 저장한다. 처리 시점의 버전으로 바꿔 쓰지 않는다. 옛 문구를 본 사람이 새 문구에 동의한 것으로 남지 않게 하기 위해서다.
- 요청 버전이 지금 버전이고 이미 그 버전으로 켜져 있으면 아무것도 새로 기록하지 않고 `200`이다. 동의 시각은 처음 동의한 시각 그대로다. 요청 버전이 지금 버전이 아니면 `v1`로 켜진 계정이 다시 `v1`을 보내도 `400 REQUIRED_TERMS_NOT_AGREED`이고, 그 계정의 `v1` 동의는 그대로 유효하다.
- 예전 버전으로 켜져 있는 상태에서 지금 버전으로 다시 켜면, 예전 동의를 닫고 새 동의를 기록한다.
- 같은 버전으로 이미 켜져 있지 않은데 `revision`이 지금 값과 다르면 `409 AI_RECOMMENDATION_STATE_CHANGED`이고 아무것도 바뀌지 않는다. 화면이 본 뒤에 다른 탭·기기에서 상태가 바뀌었다는 뜻이다. 끄기는 이미 꺼져 있어도 `revision`을 올리므로, 끄기가 성공한 뒤에 도착한 예전 켜기 요청(재전송·지연)은 동의를 되살리지 못한다(ADR 결정 3). 화면은 상태를 다시 읽고 사용자에게 다시 묻는다.
- 응답을 잃어 같은 요청을 다시 보내도 결과가 같다. 요청 버전이 지금 버전일 때 같은 버전으로 켜져 있으면 `revision`을 보지 않고 `200`이기 때문이다.
- 문구 버전이 올라도 이미 한 동의는 유효하다. 새 켜기만 지금 버전을 요구한다(ADR 결정 8). 그래서 `v1`로 켜기를 보내면 `400 REQUIRED_TERMS_NOT_AGREED`이고, 이미 `v1`로 한 동의는 그대로 유효하다(§3의 `consent.version`이 `v1`로 나온다). 문구 본문은 ADR 부록 A(`v2`)이고 `v1`은 부록 A2에 이력으로 남아 있다.

## 3. 응답 본문 (상태)

```json
{
  "isTurnedOn": true,
  "consent": { "version": "v2", "consentedAt": "2026-12-16T10:02:03+09:00" },
  "isRecommendationEnabled": false,
  "notRecommendableReasons": ["NO_RECOMMENDABLE_MUSIC"],
  "revision": 1
}
```

| 필드 | 타입 | 설명 |
|---|---|---|
| `isTurnedOn` | 불리언 | 저장된 스위치. 지금 유효한 AI 분석 동의가 있는가 |
| `consent` | 객체 또는 `null` | 지금의 동의. `version`(요청 값 그대로), `consentedAt`(서버 시각, 00 §4) |
| `isRecommendationEnabled` | 불리언 | 계산된 `AI_RECOMMENDATION_ENABLED`(§6). 추천 후보·다시 보기·재생 주소가 쓰는 판정과 같은 정의다 |
| `notRecommendableReasons` | enum 배열 | `isRecommendationEnabled = false`인 이유. 화면 안내 순서대로 둔다 |
| `revision` | 정수 | 이 아티스트 설정의 성공한 쓰기 횟수. 상태를 바꾼 켜기, 끄기(이미 꺼져 있어도), 운영자 철회마다 1씩 오르고 줄지 않는다. 상태를 바꾸지 않은 켜기는 올리지 않는다. 쓴 적이 없으면 `0`. 켜기 요청에 그대로 돌려보낸다(§2) |

불변식:

- `isTurnedOn = true ⇔ consent ≠ null`
- `isRecommendationEnabled = true ⇔ notRecommendableReasons = []`

`notRecommendableReasons` 값(00 §3: v1 안에서 값이 늘 수 있다):

| 값 | 뜻 |
|---|---|
| `NOT_TURNED_ON` | 켜지 않았거나 껐다 |
| `ACCOUNT_NOT_ACTIVE` | 계정이 `ACTIVE`가 아니다(정지 등) |
| `NO_RECOMMENDABLE_MUSIC` | 추천에 쓸 수 있는 곡이 없다(§6) |

- `isRecommendationEnabled = true`여도 곡의 음원이 아직 AI 처리 전(`audioStatus = PROCESSING`)이면 그 곡은 아직 후보가 아니다([04](./04_music.md) §1.1 조건 3). 이 응답은 곡 상태를 따로 알리지 않는다. 화면은 곡 목록(04 §1)의 `audioStatus`로 "처리 중"을 보여 준다. 판정 정의를 두 곳에 두지 않기 위해서다.
- 응답은 사용자 ID·이메일·휴대폰을 담지 않는다.
- 끈 시각과 지난 동의 이력은 응답에 넣지 않는다. 서버가 증빙과 후속 삭제 정책(NSU-206)에 쓰는 기록이다. 화면에 필요해지면 필드를 더한다(00 §1, 하위 호환 추가).

## 4. 응답 상태와 오류

오류 본문은 ADR-007의 `{code, message}`다. 새 `code`는 `AI_RECOMMENDATION_STATE_CHANGED`(409)와 `AI_RECOMMENDATION_BUSY`(503) 둘이다.

| 상황 | HTTP | `code` |
|---|---|---|
| 토큰 없음·만료·서명 오류 | 401 | `AUTHENTICATION_REQUIRED` |
| 시연 서버(`DEMO`)에서 허용 목록 밖 계정의 켜기·끄기 | 403 | `DEMO_WRITE_NOT_ALLOWED` |
| EVENT_PARTNER가 부름 | 403 | `ACCESS_DENIED` |
| 켜기에서 계정이 `ACTIVE`가 아님(`SUSPENDED`, 또는 인증을 통과한 뒤 탈퇴와 겹침). 탈퇴가 커밋된 뒤 시작한 요청은 인증 단계에서 `401` | 403 | `ACCESS_DENIED` |
| `consentVersion` 빠짐·`null`·빈 값·64자 초과, `revision` 빠짐·`null`·음수 | 400 | `VALIDATION_ERROR` |
| `consentVersion`이 지금 버전이 아님 | 400 | `REQUIRED_TERMS_NOT_AGREED` |
| JSON 문법 오류, 필드 타입으로 바꿀 수 없는 값 | 400 | 없음. Spring 표준 `ProblemDetail`(ADR-007 §4.4) |
| 켜기에서 화면이 본 뒤 상태가 바뀜(§2). 같은 버전으로 이미 켜져 있으면 해당하지 않는다 | 409 | `AI_RECOMMENDATION_STATE_CHANGED` |
| 켜기·끄기가 계정의 요청 한도를 넘음. `Retry-After`를 붙인다 | 429 | `TOO_MANY_REQUESTS` |
| 잠금 하나를 3초 안에 잡지 못함(같은 아티스트의 다른 켜기·끄기, 탈퇴·상태 변경이 끝나지 않음, DB가 느림). 아무것도 바뀌지 않는다. `Retry-After`는 붙이지 않는다 | 503 | `AI_RECOMMENDATION_BUSY` |
| 서버 오류 | 500 | `INTERNAL_SERVER_ERROR` |

검사 순서:

- 조회: `401` → `403`(역할) → `200`
- 켜기: `401` → `403 DEMO_WRITE_NOT_ALLOWED` → `403 ACCESS_DENIED`(역할) → `400`(JSON, `ProblemDetail`) → `429` → `403 ACCESS_DENIED`(계정 상태) → `400 VALIDATION_ERROR` → `400 REQUIRED_TERMS_NOT_AGREED` → (잠금 안) `409 AI_RECOMMENDATION_STATE_CHANGED` → `200`
- 끄기: `401` → `403 DEMO_WRITE_NOT_ALLOWED` → `403 ACCESS_DENIED`(역할) → `429` → `204`
- 켜기·끄기 어디서든 잠금을 3초 안에 잡지 못하면 `503 AI_RECOMMENDATION_BUSY`다.

순서와 규칙의 이유:

- 역할은 `SecurityConfig`의 URL 규칙이 본문을 읽기 전에 막는다(09 §4.1과 같다). 컨트롤러의 `@PreAuthorize`는 두 번째 방어선이다.
- 계정 상태는 본문 검증보다 먼저다(09 §4.1, 04 §2.2와 같다).
- `REQUIRED_TERMS_NOT_AGREED`는 가입 미동의와 같은 코드다(04 §2.1과 같다). 이 경로에서는 "화면이 보여 준 문구가 지금 문구가 아니다"라는 뜻이다. 화면은 최신 문구를 다시 보여 주고 다시 동의를 받는다.
- 끄기는 계정 상태를 보지 않는다. 정지된 아티스트도 동의를 철회할 수 있다. 정보주체의 처리 정지·동의 철회 요구(개인정보 보호법 §37)를 막지 않기 위해서다. 끄기는 처리를 줄이기만 하므로 정지 계정에 허용해도 위험이 없다(09 §4.1 삭제와 같은 이유).
- 본인 조회는 계정 상태를 보지 않는다(09 §4.1과 같다).
- 요청 한도는 프로필과 같은 "프로필"(`PROFILE`)을 쓴다([ADR user_request_limit/00](../adr/user_request_limit/00_per_account_request_limits.md)). 연달아 10건, 그 뒤 2분마다 1건이다. 프로필 수정으로 한도를 다 쓴 직후에는 끄기도 `429`일 수 있다. `Retry-After`가 지나면 끌 수 있다.
  - `429`보다 앞의 거절은 한도를 쓰지 않는다. 계정 상태 `403`, 본문 `400`, `409`, `503`은 1회를 쓴다(09 §4.1과 같다).
- 로그인할 수 없는 정지 계정의 철회 요구는 처리방침의 개인정보 창구로 받아 운영자가 처리한다(ADR 결정 11, 09 §5와 같다). 끄기 API는 가진 토큰이 유효한 동안만 쓸 수 있다.
- 시연 서버 검사(00 §8)는 전역 필터(NSU-158)가 한다. 이 필터가 없는 버전의 쓰기 API는 외부에서 접속할 수 있는 시연 서버에 배포하지 않는다(09 §4.1과 같다).

## 5. 저장과 동시성

- 저장은 `ai_analysis_consents` 표다. 한 행이 동의 한 건이자 켜 둔 기간 하나다. 끄지 않은 행(`ended_at IS NULL`)이 있으면 켜짐, 없으면 꺼짐이다. 행이 하나도 없으면 꺼짐이다(`AI-030` 자동 참여 없음).
- 동의 버전과 동의 시각은 한 번 쓰면 바꿀 수 없다. 허용하는 UPDATE는 열린 기간을 한 번 닫는 것뿐이다(DB 트리거로 강제). 켜고 끄고 다시 켠 이력이 모두 남는다.
- 끈 시각은 따로 저장하지 않고 가장 최근 기간(`seq`가 가장 큰 행)의 `ended_at`에서 구한다.
- 닫는 시각은 잠금을 얻은 뒤 `GREATEST(consented_at, 지금)`이다. 서버 시계가 어긋나도 철회가 `ended_at >= consented_at` 검사에 걸려 거절되지 않는다.
- `revision`은 표 `ai_recommendation_revisions`(아티스트마다 한 행)에 두고 advisory 잠금 안에서 올린다. 끄기는 먼저 잡은 `users` 행이 `WITHDRAWN`이면 아무것도 쓰지 않고 `204`다.
- 새 동의 행은 `ACTIVE` ARTIST에게만 생긴다. 삽입 가드 트리거(V11과 같은 모양)가 `users` 행을 `FOR SHARE`로 잠그고 확인한다. API 밖의 경로(운영자 SQL)도 막힌다(`23514`).
- 켜기·끄기 트랜잭션은 `READ COMMITTED`이고, 첫 문장에서 잠금 하나를 3초까지만 기다리게 한다(`SET LOCAL lock_timeout = '3s'`, 09 §5와 같다).
- 같은 아티스트의 켜기·끄기는 아티스트별 DB advisory 잠금으로 한 줄로 선다. 그래서 각 응답은 그 요청 직후의 상태이고, 나중에 처리된 요청의 상태가 남는다.

잠금 순서:

| 경로 | 순서 |
|---|---|
| 켜기 | `users`(`FOR SHARE`) → advisory `ai_analysis_consent:<artistId>` → 동의 행 |
| 끄기 | `users`(`FOR SHARE`, 상태는 거절 조건이 아님) → advisory `ai_analysis_consent:<artistId>` → 동의 행·`revision` 행 |
| 탈퇴(NSU-167) | `users`(UPDATE) → advisory → 동의 행·`revision` 행 삭제 |
| 운영자 철회(ADR 결정 11) | `users`(`FOR SHARE`) → advisory → 동의 행 닫기·`revision` +1 |

| 곡 업로드(04) | `users`(`FOR SHARE`) → advisory `music:<artistId>`. 키가 달라 서로 기다리지 않는다 |
| 추천 읽기(02) | 잠금 없음. 읽기 전용 `REPEATABLE READ` 스냅숏 |

모든 쓰기 경로가 `users` → advisory 순서를 따른다. 그래서 탈퇴 UPDATE(`FOR UPDATE`)와 첫 끄기가 겹쳐도 교착이 없다.

| 동시에 일어난 일 | 결과 |
|---|---|
| 같은 아티스트의 켜기 두 개 | 둘 다 `200`이고 동의 행은 하나다 |
| 켜기와 끄기 | 한 줄로 선다. 나중에 처리된 요청의 상태가 남고, 각 응답은 그 요청 직후의 상태다 |
| 켜기 커밋 → 응답 유실 → 다른 탭의 끄기 → 첫 켜기 재전송 | 재전송은 `409 AI_RECOMMENDATION_STATE_CHANGED`이고 꺼진 상태가 남는다. 새 행이 생기지 않는다 |
| 꺼진 상태에서 켜기 요청 지연 → 끄기 `204` → 지연된 켜기 도착 | 끄기가 `revision`을 올렸으므로 `409`이고 동의 행이 생기지 않는다 |
| 켜기와 탈퇴 | 탈퇴가 먼저 `users`를 잡으면 켜기는 기다린 뒤 `403`이고 행이 생기지 않는다. 켜기가 먼저면 탈퇴가 켜기의 커밋을 기다린다(그 뒤 처리는 NSU-167) |
| 켜기 직후 정지 | 동의는 남지만 판정은 바로 거짓이다(`ACCOUNT_NOT_ACTIVE`). 정지가 풀리면 다시 동의하지 않아도 참으로 돌아온다. 동의를 철회하지 않았기 때문이다. 정지 중에 운영자가 철회했으면(ADR 결정 11) 정지가 풀려도 꺼져 있다 |
| 끈 직후 진행 중인 추천 생성 | 후보를 읽은 스냅숏이 끄기 전이면 첫 AI 요청에 들어갈 수 있다(02 경계). 재전송 전 재확인, 응답 조립, 다시 보기, 새 재생 주소는 끈 상태를 본다 |
| 끈 직후 이미 발급한 재생 주소 | 만료(최대 10분)까지 유효하다(`AI-031` v1.14) |

## 6. `AI_RECOMMENDATION_ENABLED` 판정

정의(SSOT `AI-031` v1.17, 04 §1.1 조건 4):

- 계정이 `ACTIVE`인 ARTIST
- AND 지금 유효한 AI 분석 동의가 있다(§5의 열린 행)
- AND 추천에 쓸 수 있는 곡이 1개 이상이다. 추천에 쓸 수 있는 곡은 권리 근거가 `DECLARED` 또는 `VERIFIED`이고(시연 시드 `DEMO_SEED` 제외), 중단되지 않았고(`suspended_at IS NULL`), 삭제되지 않은 곡이다.
- **ACTIVE revision(AI 처리를 마친 음원)은 판정 조건이 아니다.** 그것은 후보를 읽을 때의 별도 조건이다(04 §1.1 조건 3, 02 §1).

한 곳에 둔다:

- 정의는 DB 뷰 `ai_recommendation_enabled_artists`(칸은 `artist_id` 하나) 한 곳에만 있다. 행이 있으면 참, 없으면 거짓이다.
- 추천 쪽은 이 뷰를 SQL 안에서 읽는다. 후보 조회는 `m.artist_id IN (SELECT artist_id FROM ai_recommendation_enabled_artists)`, 곡별 사실(`MusicFacts.artistRecommendationEnabled`)은 같은 식을 칸으로 읽는다. 추천 생성(NSU-63), 다시 보기(NSU-86), 재생 주소(NSU-87), 즉시 추천(NSU-122)이 모두 이 경로를 쓴다.
- AI 서버로 원본을 보내는 경로(NSU-63 PR-B, `RegistrationSendGate`)도 모든 전송 시도 직전에 SELECT 하나로 그 곡 행과 같은 뷰를 함께 읽는다. 행이 없으면 보내지 않는다(ADR 결정 12).
- 이 API의 `isRecommendationEnabled`도 같은 뷰로 읽는다. 이유 칸은 이 모듈 안의 상태 뷰가 만든다.
- 뷰는 잠금을 걸지 않는 보통 SELECT다. 호출한 쪽 트랜잭션의 스냅숏으로 읽힌다.
- 뷰 이름과 칸(`artist_id` 하나)은 다른 모듈과의 계약이다. 조건을 더할 때는 같은 이름으로 `CREATE OR REPLACE VIEW`하고, 칸을 바꿔야 하면 새 이름의 뷰를 만든다. 상태 뷰와 `ai_analysis_consents`는 이 모듈 밖에서 읽지 않는다.

## 7. 로그와 개인정보

- 로그 문장은 잠금 대기 초과 WARN(아티스트 ID만) 하나다. 동의 버전 외의 값을 남기지 않는다.
- 동의 기록(아티스트 ID, 문구 버전, 동의 시각, 끈 시각)과 `revision` 행은 탈퇴 트랜잭션에서 지운다(ADR 결정 7).

## 8. 예시

처음 켜기(곡이 아직 없음):

```http
PUT /api/v1/me/ai-recommendation
Authorization: Bearer <access token>
Content-Type: application/json

{"consentVersion": "v2", "revision": 0}
```

```json
{
  "isTurnedOn": true,
  "consent": { "version": "v2", "consentedAt": "2026-12-16T10:02:03+09:00" },
  "isRecommendationEnabled": false,
  "notRecommendableReasons": ["NO_RECOMMENDABLE_MUSIC"],
  "revision": 1
}
```

2026-12-13 전에 `v1`로 켠 계정의 조회(그 동의는 그대로 유효하다. 새로 켜기를 보낼 때만 `v2`를 요구한다. `v1`로 켜기를 보내면 `400 REQUIRED_TERMS_NOT_AGREED`다):

```json
{
  "isTurnedOn": true,
  "consent": { "version": "v1", "consentedAt": "2026-12-10T10:02:03+09:00" },
  "isRecommendationEnabled": true,
  "notRecommendableReasons": [],
  "revision": 1
}
```

끈 뒤 조회(처음 켜기 예시와 같이 추천에 쓸 수 있는 곡이 없는 아티스트다. `revision` 행이 아직 없는 아티스트(켜기·끄기가 한 번도 반영되지 않음)만 `revision`이 `0`이다):

```json
{
  "isTurnedOn": false,
  "consent": null,
  "isRecommendationEnabled": false,
  "notRecommendableReasons": ["NOT_TURNED_ON", "NO_RECOMMENDABLE_MUSIC"],
  "revision": 2
}
```


## 9. 화면이 바꿀 것

- `DELETE` 응답을 받지 못하면(시간 초과·연결 끊김) 자동으로 다시 보내지 않고 `GET`으로 상태를 다시 읽는다(§1).
- 켜기 요청에는 마지막으로 받은 상태의 `revision`을 함께 보낸다. `409 AI_RECOMMENDATION_STATE_CHANGED`면 상태를 다시 읽어 보여 주고, 켜려면 다시 누르게 한다.
- 마이페이지에 "AI 추천" 스위치를 둔다. 켤 때 AI 분석 동의 문구(ADR 부록 A)를 보여 주고, 체크박스에 동의해야 `PUT`을 보낸다. 보여 준 문구의 버전을 `consentVersion`으로 보낸다.
- `400 REQUIRED_TERMS_NOT_AGREED`면 최신 문구를 다시 받아 보여 준다.
- `isRecommendationEnabled = false`이면 `notRecommendableReasons`별 안내를 띄운다. 모르는 값은 일반 문구로 보인다.
- 곡 업로드 화면에 "AI 추천은 마이페이지에서 켤 때만 쓰입니다" 안내를 둔다(ADR 결정 9).
- 프론트 수정은 이성범 님에게 요청한다(설계 세션이 지휘 세션을 거쳐 Slack `#dev`로).

## 10. 테스트 기준

| 묶음 | 확인할 것 |
|---|---|
| 판정 진리표(통합) | 계정 `ACTIVE`·`SUSPENDED`·`WITHDRAWN` × 동의 없음·열림·닫힘 × 곡 `DECLARED`·`VERIFIED`·`DEMO_SEED`·중단·삭제. `PROCESSING` 음원만 있는 `DECLARED` 곡 1개면 참이다 |
| 판정 대조(통합) | 권리 근거 모든 값 × 중단 여부에서 뷰의 곡 조건과 `EligibilityFilter`의 저작권 조건이 같은 곡을 통과시킨다. 권리 근거 값이 늘면 실패한다 |
| 표 불변식(통합) | 동의 시각보다 이른 서버 시각으로 끄기·버전 교체를 처리해도 `204`·`200`이고 `ended_at = consented_at`으로 닫힘, 열린 행 둘은 거절, 정지·탈퇴·EVENT_PARTNER의 새 행은 `23514`, 동의 칸 UPDATE와 닫힌 행 다시 닫기는 `23514` |
| 멱등·순서(통합) | 같은 버전 켜기 두 번 → 행 하나(두 번째는 낡은 `revision`이어도 `200`), PUT 성공 → DELETE 성공 → 첫 PUT 재전송 → `409 AI_RECOMMENDATION_STATE_CHANGED`·꺼진 상태 유지·새 행 없음, 꺼진 상태에서 PUT 지연 → DELETE `204` → 지연된 PUT → `409`·행 없음, `revision`은 성공한 쓰기마다 1씩 오름, 다른 버전 켜기 → 예전 행 닫힘·새 행, 꺼진 상태의 끄기 → `204`·동의 행 변화 없음·`revision` +1, 같은 버전 켜기(변화 없음) → `revision` 그대로, 켜기·끄기·켜기 → 행 둘·이력 유지, 끈 시각 조회(NSU-206용 표 질의)는 가장 최근 기간의 `ended_at` |
| 동시성(통합, 경쟁 트랜잭션) | 켜기 둘 → 행 하나, 켜기·끄기 겹침 → 최종 상태와 각 응답이 맞음, 켜기가 `users` 대기 중 탈퇴 커밋 → `403`·행 없음, 다른 연결이 `users` 행을 잡고 있으면 약 3초 뒤 `503 AI_RECOMMENDATION_BUSY`·행 없음 |
| API(통합) | §4 검사 순서 전부, 정지 계정 끄기 `204`, 정지 계정 켜기 `403`, 한도 `429`와 `Retry-After` |
| 추천 연결(통합) | 끈 커밋 뒤에 시작한 후보 조회(`activeCandidates`)와 재전송 전 재확인·응답 조립(`facts`)에서 그 곡이 빠진다. 진행 중인 스냅숏은 처음 상태를 본다. 다시 보기(NSU-86)와 새 재생 주소 `404 MUSIC_NOT_FOUND`(NSU-87, 02 §2.5)는 그 엔드포인트가 main에 없어(2026-12-03) 그 이슈의 PR이 같은 판정으로 시험한다. 재생 주소는 [ADR recommendation_generation/03](../adr/recommendation_generation/03_event_recommendation_playback.md) 테스트 P8(아티스트가 AI 추천을 끔)이다 |
| 경계(소스 스캔) | `ai_analysis_consents`와 상태 뷰 이름은 이 모듈의 표 클래스와 마이그레이션(운영자 runbook 제외)에만, 공개 뷰 이름은 거기와 `JdbcMusicCatalog`, NSU-63 PR-B의 `com.nsu.capstone.music.RegistrationSendGate`(허용 목록에 이름으로 적는다)에만 나온다 |
| 운영자 철회(통합) | runbook SQL로 정지 계정의 열린 행을 닫으면 `WITHDRAWN`이고 `revision`이 1 오른다. 정지를 풀어도 판정은 거짓(`NOT_TURNED_ON`)이고, 철회 전 `revision`으로 보낸 버전 갱신 PUT은 `409`·행 없음. runbook의 SQL 블록이 표 클래스의 끄기 SQL 상수와 같다 |
| 탈퇴와 첫 끄기(통합, 경쟁 트랜잭션) | `revision` 행이 없는 계정에서 이메일까지 바꾸는 탈퇴 UPDATE와 첫 끄기가 겹쳐도 `40P01` 없이 끝난다. 탈퇴가 먼저면 끄기는 `204`이고 `revision` 행이 없다 |
| 탈퇴 파기(통합, 나중에 머지되는 PR) | 열린 동의와 닫힌 이력, `revision` 행이 모두 있는 계정으로 실제 탈퇴 경로를 부르면 모두 지워진다. 탈퇴 커밋 뒤에 끝난 끄기는 `revision` 행을 만들지 않는다(ADR 결정 7) |
| 전송 전 확인(NSU-63 PR-B 인수 기준, 나중에 머지되는 PR이 통합 테스트로) | 켜지 않은 아티스트가 올린 곡은 AI 호출 0회, 끈 커밋 뒤에 시작한 전송 시도는 보내지 않음, 곡 A만 자격이 있을 때 철회 뒤 곡 B 중단 해제 → B 호출 0회, 꺼진 동안 올린 `PROCESSING` 곡은 켠 뒤 다음 시도에서 보내짐(ADR 결정 12) |
| 시각 형식 | `consentedAt`은 초 단위 `+09:00`(00 §4). DB에는 마이크로초까지 저장한다 |

## 11. 함께 바뀌는 문서

- [00 §10.1](./00_conventions.md) 태그 목록에 `AI 추천 설정` 한 줄
- [02](./02_recommendation_trust_and_new_artist.md) §1·§2.5·§4.2: 판정 정의를 이 문서 §6으로 잇는 링크
- [04](./04_music.md) §1.1 조건 4와 ADR `music_upload/04` §4 "칸의 소유자": 판정 뷰가 `rights_basis`·`suspended_at`·`deleted_at`을 읽는다는 한 줄

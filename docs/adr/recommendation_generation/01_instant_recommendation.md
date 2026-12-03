# ADR: 검색창 즉시 추천 — 행사 없이 음악 조건으로 추천 곡 목록 받기 (NSU-122)

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-03** (김동엽, NSU-122 설계 세션 design-nsu-122)
- 요구사항: SSOT 최종 승인 v1.17.1(현재 리비전 v1.29 초안) `AI-MATCH-050`(v1.17 "검색창 즉시 추천", v1.20 "검증된 매핑으로만 호출")·`AI-MATCH-051`·`AI-031`·`MVP-125`·`MVP-126`
- 관련
  - 이슈: [NSU-122](https://linear.app/nsu-capstone/issue/NSU-122)(GitHub #178). 앞선 이슈: NSU-63(PR #321 추천 생성), NSU-89(PR #323 곡 업로드), NSU-201(AI 추천 켜기), NSU-159(검색 문구 매핑 AI 검증), NSU-158(시연 서버 공개 쓰기). 뒤 이슈: NSU-126(검색창 화면), NSU-90(추천 목록 화면), NSU-87(재생 주소), NSU-88(동시 생성 잠금), NSU-129(시연 준비)
  - 계약: [02 추천 응답](../../api/02_recommendation_trust_and_new_artist.md)(즉시 추천 절은 이 ADR의 부록 초안이고 #321 머지 뒤 02로 옮긴다), [00 공통 규칙](../../api/00_conventions.md) §8, [03 행사](../../api/03_events.md) §3.3
  - 서버 협의(Linear P-NSU-3): [010 AI 곡 검색 실패·시간 초과 시 추천 API 응답](https://linear.app/nsu-capstone/document/010-ai-곡-검색-실패시간-초과-시-추천-api-응답-46a63dece138), 016 Spring canonical 검색 입력(Accepted), [017 AI Recommend Server 요청·응답 계약](https://linear.app/nsu-capstone/document/017-spring-canonical-검색-입력-기반-ai-recommend-server-요청응답-계약-f96a57425124)
  - ADR: [recommendation_generation/00](./00_recommendation_generation.md)(#321, 머지 전, Proposed), [recommendation_eligibility/00](../recommendation_eligibility/00_eligibility_rules.md), [recommendation_search_input/00](../recommendation_search_input/00_canonical_keyphrase.md), [user_request_limit/00](../user_request_limit/00_per_account_request_limits.md), [identity_verification/00](../identity_verification/00_mvp_sandbox_identity_verification.md), [event_management/05](../event_management/05_event_music_conditions.md), [logging/00](../logging/00_structured_logs_and_request_id.md)
  - 운영: [runbook demo_deployment](../../runbook/demo_deployment.md) §4

---

## 1. 결정 요약

**EVENT_PARTNER가 `POST /api/v1/instant-recommendations`에 음악 조건을 보내면, 행사 기준 추천과 같은 카드 목록을 `200`으로 받는다. 결과는 저장하지 않는다.**

검색창 즉시 추천(이하 즉시 추천)은 행사를 등록하지 않고 음악 조건만 골라 추천 곡 목록을 받는 기능이다. 용어집의 추천 요청(등록된 행사 하나로 결과를 만드는 요청)이 아니다. 그래서 추천 요청에 딸린 결과 저장, 다시 보기, 생성 횟수(하루 5회), 생성 잠금을 쓰지 않는다.

1. **엔진은 행사 기준 추천과 같은 것을 쓴다.** #321의 `recommendation.result` 패키지 안에 `Recommendations.search(MusicConditions, UUID)`를 더하고, 행사 경로의 private `rank()`(매핑 관문 → AI 검색)를 그대로 부른다. `AiMusicSearch`는 패키지 밖에 열지 않는다(#321 ADR §11 NSU-122 행의 답). 새 public 타입은 없다.
2. **정할 것 7개**(SSOT `AI-MATCH-050`이 NSU-122에 맡긴 것)는 2절 표대로 정한다. EVENT_PARTNER만 쓰고, 계정·저작권 조건만 적용하고, 저장하지 않고, 재생은 NSU-87 때 정하고, 미검증 매핑은 `503`이다.
3. **요청 제한은 세 겹이다.** 새 계정별 한도 `INSTANT_RECOMMENDATION`(연달아 10건, 그 뒤 30분마다 1건, Redis 장애 때 막음), 같은 계정 동시 1건(넘으면 `429`), 서버 전체 동시 4건(설정값, 넘으면 `503`)이다. 하루 상한 장치와 공개 기간 서비스 전체 사용량 상한은 두지 않는다(2026-12-03 11:51 사용자 결정).
4. **응답 원소는 02 §2.1과 같다.** `eligibility.passedConditions`는 늘 `[ACCOUNT_ACTIVE, COPYRIGHT_SATISFIED]`이고, `ELIGIBILITY` 이유 문장은 "계정·저작권 조건을 통과했습니다. 행사 일정·지역·예산 조건은 확인하지 않았습니다."다.
5. **12-12 공개 조건은 실제 곡 카드가 나오는 것이다**(2026-12-03 11:35 사용자 결정). 추천 곡은 시연 서버에서 AI 생성 음원을 일반 업로드로 올려 채운다(같은 날 11:47 사용자 결정, 시연에만 허용). 필요한 선행 작업은 8절에 있다.
6. 마이그레이션, 새 `ErrorCode`, `SecurityConfig` 변경이 없다.

## 2. 정할 것 7개

SSOT `AI-MATCH-050` v1.17은 "두 경로는 같은 검색 문구 생성과 AI 호출을 쓴다"와 "허용 역할, 적용할 필수 조건, 결과 저장, 요청 제한, 곡 재생 방식은 NSU-122 설계에서 정한다"를 적었다. v1.20 초안은 "검증되지 않은 매핑이면 AI를 부르지 않으며, 그때의 응답은 … 검색창 즉시 추천은 NSU-122가 정한다"고 적었다. 필수 항목은 recommendation_search_input/00(25행·237행)이 NSU-122에 맡겼다.

| # | 결정 | 버린 안과 이유 | 근거 |
|---|---|---|---|
| 1 역할 | **EVENT_PARTNER만.** 핸들러의 `@PreAuthorize("hasRole('EVENT_PARTNER')")`로 검사해, 한도를 쓰기 전에 `403 ACCESS_DENIED`를 준다. 시연 서버의 외부 가입 EVENT_PARTNER도 쓴다. EVENT_PARTNER 프로필 저장은 요구하지 않는다(시연 서버의 외부 계정은 프로필 `PUT`이 막힌다) | ARTIST 포함: SSOT가 조건을 고르는 주체를 EVENT_PARTNER로 적었고, 뒤에 재생이 붙으면 다른 아티스트의 원본을 듣는 경로가 생긴다. URL 규칙(`SecurityConfig`): 공유 파일을 고치고, 얻는 것은 깨진 JSON을 보낸 ARTIST도 `403`을 받는 것뿐이다. 서비스 코드에서 역할 검사: 그 `403`도 한도를 쓴다(user_request_limit/00 3번) | SSOT `AI-MATCH-050` v1.17("EVENT_PARTNER는 음악 조건을 체크박스로 고른다"), identity_verification/00 37행(쓸 수 있는 계정이면 `DEMO`가 막지 않는다), `EventController:53` 선례 |
| 2 필수 조건 | **계정·저작권만.** 후보는 `MusicCatalog.activeCandidates()`(삭제되지 않음, ACTIVE revision, AI 추천 켜짐)에서 가져오고, 새 `EligibilityFilter.filterWithoutEvent(...)`가 계정·저작권을 판정한다(판정은 기존 `filterAccountAndCopyright`에 맡긴다). 아티스트 프로필이 없는 곡은 AI에 보내기 전에 뺀다(5.3). `passedConditions = [ACCOUNT_ACTIVE, COPYRIGHT_SATISFIED]`. 일정·지역·예산·공연 형태는 받지도 평가하지도 않는다 | 일정·지역·예산·공연 형태를 선택 입력으로 받기: `EligibilityInput`에 null 경로가 없고 검증 규칙이 4개 는다. 그 조건이 필요하면 행사를 등록해 행사 기준 추천을 쓴다. `ELIGIBILITY` 이유 빼기(후보 1 원안): 02 §2.4 "`MUSIC_SIMILARITY`와 `ELIGIBILITY`는 항상 있다"와 어긋나 NSU-90 카드가 같은 규칙을 쓸 수 없다(Rationale 5) | recommendation_eligibility/00 152행("평가하지 않은 조건을 `passedConditions`나 '필수 조건 통과' 문구로 통과처럼 표시하지 않는다"), 02 §2.3·§2.4 |
| 3 결과 저장 | **저장하지 않는다.** 다시 보기·이력·추천 ID가 없다. 응답에 `recommendationId`·`createdAt`·`isEventChanged`·`excludedCount`가 없다. 목록은 화면이 들고 있는다 | 새 표 2개(후보 2): 첫 PR에 마이그레이션·직렬화·영구 `recommendationId` 계약이 들어가 12-12 전달이 위험하고, 탈퇴 뒤 검색 기록을 남길 근거가 없다(authentication/02 D8은 행사 기록의 근거다). V20 표 공유: `event_id`·지문 NOT NULL과 장르 CHECK를 풀어야 하고, 하루 5회 카운트와 다시 보기 쿼리가 두 생명주기를 섞는다(Rationale 2) | SSOT `AI-MATCH-050`(저장은 NSU-122가 정함), 02 §0.1 "다시 보기 범위: 그 행사의 가장 최근 추천 결과" |
| 4 요청 제한 | **새 한도 `INSTANT_RECOMMENDATION`(`REJECT`): 연달아 10건, 그 뒤 30분마다 1건(어떤 1시간에도 12건, 어떤 24시간에도 58건 이하).** 그리고 같은 계정 동시 1건(`429`, `Retry-After: 1`), 서버 전체 동시 4건(설정값, `503 RECOMMENDATION_UNAVAILABLE`). 하루 상한 장치와 서비스 전체 사용량 상한은 두지 않는다(2026-12-03 11:51 사용자 결정, Rationale 3·4). 행사 기준 추천의 `RECOMMENDATION` 한도, NSU-88 잠금, 하루 5회와 공유하지 않는다 | `RECOMMENDATION` 공유: 검색이 행사 추천 기회를 먹는다. 하루 5회 합산: 셀 저장 행이 없다. NSU-88 잠금: 잠금의 이유(하루 횟수를 동시 요청에서 지키기, 02 §5.1)가 즉시 추천에는 없고 Redis 장치를 첫 PR에 끌어온다. 후보 1 원안(연달아 10건, 1분마다 1건): 계정당 하루 약 1,450건이다. Redis 달력 하루 N회·DB 사용 기록: Rationale 3 | user_request_limit/00 2번("새 한도는 속도나 장애 정책이 다를 때만 만든다")·26행(`REJECT`: 요청마다 외부 비용)·465행(NSU-122가 정함) |
| 5 곡 재생 | **첫 판에는 재생이 없다.** 재생 방식(결과 소유권, 당시 `audioRevision` 확인, 시연 서버 재생 기록)은 NSU-87 때 이 ADR의 후속으로 정한다. 첫 계약에 재생 약속을 넣지 않는다 | `musicId` 단독 발급을 먼저 약속(후보 1): 사용자가 그 결과를 받았는지, 화면의 유사도가 어느 revision 기준인지 증명할 수 없고, 나중에 소유권 확인을 더하기 어렵다. `recommendationId`로 묶기(후보 2): 저장이 필요하다 | 02 §2.5, NSU-87 Backlog(12-12에는 어느 경로도 재생이 없다), Codex 심판 |
| 6 필수 항목 | **`MusicConditions` 규칙 그대로.** 다섯 필드 모두 선택이고, 하나 이상 골라야 한다. `eventType`의 `OTHER`만 고르면 고르지 않은 것이다. 장르 0~3개, 중복 불가. 빈 문자열·목록 밖 코드·`null` 원소는 `400 VALIDATION_ERROR`이고 한도 1회를 쓴다. 요청 DTO는 문자열로 받고 `MusicChoice`로 바꾼다(`@Valid`·enum 필드 없음) | `eventType` 필수: 행사 없는 검색에서 행사 종류를 강요한다. 장르 1개 이상 필수: 분위기만으로 찾는 흐름을 막는다. 두 필수 규칙은 행사 내용 불변식(`EventContent`) 때문이고 검색에는 없다. enum 필드 DTO: 잘못된 코드가 세지 않는 `ProblemDetail` `400`이 된다(user_request_limit/00 3번) | recommendation_search_input/00 결정 2(25행)·237행, `MusicConditions.java:17-32`, `MusicChoice` |
| 7 미검증 매핑 | **`503 RECOMMENDATION_UNAVAILABLE`이고 AI를 부르지 않는다.** 행사 경로와 같은 `rank()`에서 판정하므로, 추천할 곡이 0이면 그보다 먼저 `200 []`이다. NSU-159가 판정에 검증 범위(축마다 AI가 검증한 선택지 코드 목록)를 더하면, 고른 코드 중 하나라도 범위 밖일 때도 같다(2026-12-03 사용자 결정, 8.2) | `200 []`: 검색 실패를 0건으로 감춘다(010, 02 §5 "빈 목록은 조건에 맞는 곡이 없을 때만 쓴다"). 새 code: 화면이 할 일이 `503`과 같고 `ErrorCode`(공유 파일)를 고친다 | SSOT `AI-MATCH-050` v1.20 초안, recommendation_generation/00 Rationale 1, 02 §5 |

## 3. 사용 예시 (호출자 시점)

### 3.1 화면(NSU-126)

검색 버튼 한 번이 요청 한 번이다. 고른 필드만 보낸다.

```http
POST /api/v1/instant-recommendations
Authorization: Bearer {EVENT_PARTNER 토큰}
Content-Type: application/json

{ "eventType": "UNIVERSITY_FESTIVAL", "genres": ["ELECTRONIC", "POP"], "mood": "ENERGETIC", "tempo": "FAST" }
```

```json
{
  "recommendations": [
    {
      "rank": 1,
      "musicId": "0192f3d1-2b3c-7d4e-9f50-6a7b8c9d0e1f",
      "music": { "title": "곡 제목" },
      "artistId": "0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e6f",
      "artist": { "name": "활동명", "profileImageUrl": null },
      "isNewArtist": true,
      "availability": "AVAILABLE",
      "matching": {
        "musicSimilarity": 86,
        "details": {},
        "reasons": [
          { "item": "MUSIC_SIMILARITY", "text": "요청한 음악 조건과의 음악 유사도를 기준으로 추천한 곡입니다." },
          { "item": "ELIGIBILITY", "text": "계정·저작권 조건을 통과했습니다. 행사 일정·지역·예산 조건은 확인하지 않았습니다." }
        ]
      },
      "eligibility": { "passedConditions": ["ACCOUNT_ACTIVE", "COPYRIGHT_SATISFIED"] },
      "trustProfile": {}
    }
  ]
}
```

위는 `200 OK`의 본문이다. `trustProfile`은 02 §2.1과 같은 객체이며 예시에서 줄였다. 추천할 수 있는 곡이 없으면 `200 {"recommendations": []}`다.

| 응답 | 화면이 할 일 |
|---|---|
| `200`, 목록 있음 | 02 §2.1 카드 목록(NSU-90 컴포넌트)을 그린다. 재생 버튼은 숨긴다 |
| `200`, `[]` | "지금 추천할 수 있는 곡이 없습니다". 음악 조건은 순위를 정하는 입력이고 탈락선이 아니다 |
| `400 VALIDATION_ERROR` | 조건을 다시 고르게 한다. 아무것도 고르지 않았으면 버튼을 꺼 둔다 |
| `401` | 토큰 재발급·로그인 |
| `403 ACCESS_DENIED` | EVENT_PARTNER 계정만 쓸 수 있다고 안내한다. ARTIST 화면에는 검색창을 두지 않는다 |
| `429 TOO_MANY_REQUESTS` | `Retry-After`로 다시 보낼 수 있는 시각을 안내한다. 크기로 한도 종류를 추측하지 않는다 |
| `503`(`RECOMMENDATION_UNAVAILABLE`·`RATE_LIMIT_UNAVAILABLE`) | "지금은 추천을 만들 수 없어요. 잠시 후 다시" |
| `504 RECOMMENDATION_TIMEOUT` | "추천이 오래 걸려요. 잠시 후 다시" |

- 응답이 올 때까지 버튼을 잠근다. AI 검색의 전체 시간 한도(25초, 설정값)는 AI에 처음 보낸 때부터 세고, 후보 조회와 응답 조립 시간은 따로 든다.
- 시연 서버의 외부 가입 EVENT_PARTNER도 쓸 수 있다. 즉시 추천 전에 EVENT_PARTNER 프로필 저장을 요구하지 않는다.

### 3.2 서버 안 호출 지점

```java
// (1) 컨트롤러(InstantRecommendationController): 본문을 도메인 타입으로 바꾸고 엔진을 한 번 부른다
@PostMapping("/api/v1/instant-recommendations")
@PreAuthorize("hasRole('EVENT_PARTNER')")
@UserRequestLimit(RequestBudget.INSTANT_RECOMMENDATION)
public InstantRecommendationResponse searchInstant(@AuthenticationPrincipal Jwt jwt,
                                                   @RequestBody InstantRecommendationRequest request) {
    MusicConditions conditions = request.toConditions();            // 400 VALIDATION_ERROR는 여기서만
    return InstantRecommendationResponse.of(recommendations.search(conditions, UUID.fromString(jwt.getSubject())));
}

// (2) 엔진: 행사 경로와 같은 rank()를 탄다. 다른 것은 입구(후보 판정)와 출구(저장 없는 조립)뿐이다
List<RecommendationView.Item> search(MusicConditions conditions, UUID callerId) {
    try (InstantSearchGuard.Pass pass = guard.enter(callerId)) {     // 429 같은 계정 진행 중 / 503 서버 전체 상한
        List<EligibleMusic> eligible = RecommendationViews.readOnlySnapshot(transactions)
                .execute(status -> eligibility.filterWithoutEvent(catalog.activeCandidates()));
        Ranking ranking = rank(Keyphrase.of(conditions), eligible);   // 빈 후보 → 빈 순위, 미검증 매핑 → 503
        return views.showNow(ranking);
    }
}

// (3) Eligibility: 평가한 조건만 passedConditions에 넣는다
List<EligibleMusic> filterWithoutEvent(List<MusicCandidate> candidates);  // passed = [ACCOUNT_ACTIVE, COPYRIGHT_SATISFIED]
```

호출자 ID는 #321 핸들러와 같이 JWT `sub`에서 읽는다. 새 핸들러는 #321 컨트롤러에 넣지 않고 같은 패키지의 새 컨트롤러에 둔다. #321 컨트롤러의 "역할은 행사 snapshot이 판정해 `@PreAuthorize`를 달지 않는다"는 설명이 그대로 참으로 남는다.

## 4. 열린 축 4개의 선택

1. **모듈 경계**: `recommendation.result` 안에 진입점을 하나 더한다. 공용 포트를 열지 않는다. 응답 조립(프로필, Trust Profile, 신규 아티스트, `availability`, 반올림)을 두 패키지가 따로 하면 02 §2.1 규칙이 두 곳에 산다. `SearchQuery`는 package-private record라 같은 패키지에서는 직접 만들 수 있고, #321 테스트도 그렇게 만든다. 운영 코드에서는 `MappingGate`만 만든다. 컴파일러가 막는 것은 패키지 밖에서 만드는 것뿐이고, 패키지 안의 규칙은 10절 33번 소스 검사 테스트가 지킨다.
2. **데이터 모델·소유권**: 새 상태가 없다. 즉시 추천은 DB에 쓰지 않는다. 읽기 스냅숏 두 번(후보 판정, 응답 조립. AI에 다시 보내기 전에는 한 번 더)과 프로세스 안 동시 장치만 있다.
3. **API 계약 모양**: `POST` + JSON 본문, 성공은 `200`. 02 §2.1 원소를 그대로 쓰고 최상위 필드는 `recommendations` 하나다(Rationale 1).
4. **동시성·요청 제한**: Redis 계정 버킷(`REJECT`) + 같은 계정 1건 + 서버 전체 N건(프로세스 안). NSU-88 잠금과 하루 5회는 쓰지 않는다(7절).

## 5. 모듈 지도와 타입

**새 파일 5개는 모두 #321의 `recommendation.result` 패키지에 두는 package-private 타입이다. #321 파일 8개와 main 파일 1개를 고치고, 공유 파일 6개에는 덧붙이기만 한다.**

경로는 `backend/src/main/java/com/nsu/capstone/` 아래다. 마이그레이션, `ErrorCode`, `SecurityConfig`, `GlobalExceptionHandler`, `ResultTable`은 바꾸지 않는다.

### 5.1 새 파일 (`recommendation/result/`)

| 파일 | 하는 일 |
|---|---|
| `InstantRecommendationController` | `POST /api/v1/instant-recommendations` 핸들러 하나. `@PreAuthorize("hasRole('EVENT_PARTNER')")`, `@UserRequestLimit(RequestBudget.INSTANT_RECOMMENDATION)`, `@Tag(name = "추천")`, `@ApiResponse` 200·400·403·429·503·504(401은 클래스에 둔다, #321 컨트롤러와 같다). 핸들러 메서드는 public이다. 한도 advice가 CGLIB 프록시로 가로채기 때문이다(#321 ADR §5) |
| `InstantRecommendationRequest` | 본문 record(문자열 다섯 필드). `toConditions()`가 `MusicChoice.parse`·`parseAll`과 `MusicConditions` 생성자로 바꾼다. 허용 값과 `null` 허용은 `@Schema`로 문서에 보정한다(`EventRequest`와 같은 방식). package-private 요청 record는 `ArtistProfileRequest` 선례가 있다 |
| `InstantRecommendationResponse` | `recommendations` 하나만 가진 응답 record. 원소는 #321의 `RecommendationResponse.Item`이다 |
| `InstantSearchGuard` | 같은 계정 동시 1건(`ConcurrentHashMap.newKeySet()`)과 서버 전체 동시 N건(`Semaphore.tryAcquire()`). `enter(callerId)`가 `Pass`(`AutoCloseable`)를 돌려주고, `close()`가 둘을 함께 푼다. `shortcut:` 주석으로 서버 1대 전제를 적는다 |
| `InstantSearchProperties` | `@ConfigurationProperties("recommendation.instant")` record. `maxConcurrent`가 1 미만이면 기동할 때 거절한다(`GenerationQuotaProperties`와 같은 방식) |

```java
// recommendation.result — 모두 package-private
record InstantRecommendationRequest(String eventType, List<String> genres, String mood, String tempo, String vocal) {
    MusicConditions toConditions();                    // VALIDATION_ERROR는 여기서만 난다
}

record InstantRecommendationResponse(List<RecommendationResponse.Item> recommendations) {
    static InstantRecommendationResponse of(List<RecommendationView.Item> items);
}

@ConfigurationProperties("recommendation.instant")
record InstantSearchProperties(int maxConcurrent) {}   // 1 미만이면 기동 실패

@Component
class InstantSearchGuard {
    Pass enter(UUID callerId);                         // 같은 계정 진행 중: 429(Retry-After 1), 상한: 503
    final class Pass implements AutoCloseable {        // close()가 계정 표시와 자리를 함께 푼다
        @Override public void close();
    }
}

// #321 파일에 더하는 메서드
List<RecommendationView.Item> Recommendations.search(MusicConditions conditions, UUID callerId);
List<RecommendationView.Item> RecommendationViews.showNow(Ranking ranking);        // 읽기 스냅숏 하나
static List<RecommendationView.Item> RecommendationView.shown(Ranking ranking, CurrentFacts now);

// main, public 클래스 EligibilityFilter에 더하는 public 메서드
public List<EligibleMusic> filterWithoutEvent(List<MusicCandidate> candidates);
```

### 5.2 고치는 #321 파일

| 파일 | 바꾸는 것 |
|---|---|
| `Recommendations` | `search(MusicConditions, UUID)`와 `InstantSearchGuard` 필드를 더한다. `rank()`는 바꾸지 않는다 |
| `RecommendationViews` | `showNow(Ranking)`를 더한다. 읽기 스냅숏 하나에서 `catalog.facts(ranking.musicIds())` → `ranking.retainActive(...)` → 현재 값 → `RecommendationView.shown` 순서다. 현재 값을 읽는 private 메서드는 곡 ID 목록을 받게 바꿔 `assemble`과 같이 쓴다. 행사 지문은 `assemble`이 따로 읽는다 |
| `RecommendationView` | `of(StoredResult, Optional<EventFingerprint>, CurrentFacts)`로 지문을 따로 받는다. `shown(Ranking, CurrentFacts)`를 더한다. 두 메서드가 private `item(int rank, MusicRevision, double similarity, List<EligibilityCondition>, CurrentFacts)`와 `isShowable`을 같이 쓴다 |
| `CurrentFacts` | `eventFingerprint`를 뺀다. 곡, 계정·저작권 통과 곡, 프로필, Trust Profile, 시각만 남는다. 테스트는 `RecommendationViewTest` 183행 한 곳이 바뀐다 |
| `RecommendationResponse` | `item(RecommendationView.Item)`을 private에서 package-private으로 바꾼다 |
| `ReasonTemplates` | 말할 조건(일정·지역·예산·공연 형태)이 하나도 없을 때의 `ELIGIBILITY` 문장 분기를 더한다 |
| `RecommendationAiConfig` | `@EnableConfigurationProperties`에 `InstantSearchProperties`를 더한다 |
| `resources/config/recommendation-ai.properties` | `recommendation.instant.max-concurrent=4`와 `# shortcut:` 주석(측정 전 값)을 더한다 |

- 동시 상한 값을 `AiSearchProperties`에 넣지 않는다. 넣으면 #321 테스트 15곳의 `new AiSearchProperties(...)` 호출이 모두 바뀐다. 같은 패키지의 `GenerationQuotaProperties`처럼 따로 둔다.

### 5.3 고치는 main 파일

| 파일 | 바꾸는 것 |
|---|---|
| `recommendation/eligibility/application/EligibilityFilter` | public `filterWithoutEvent(List<MusicCandidate>)`를 더한다. 판정은 `filterAccountAndCopyright`(114행)에 맡기고, 그 뒤 아티스트 프로필이 저장된 곡만 남긴다(행사 경로 `filter`와 같은 `profileReader.findByArtistIds`). 프로필 없는 곡은 응답 조립의 `isShowable`에서 빠지므로, AI에 보내면 순위 100자리를 차지해 표시할 수 있는 곡을 밀어낸다(설계 리뷰 1회차). 검색 중 삭제된 프로필은 `isShowable`이 다시 거른다. 남은 곡마다 `passedConditions = [ACCOUNT_ACTIVE, COPYRIGHT_SATISFIED]`로 `EligibleMusic`을 만든다. 조건별 탈락 지표(`eligibility.passed`·`rejected`)는 남기지 않는다. 행사 경로의 탈락 분포에 섞이지 않게 하기 위해서다. 후보 수와 통과 수 로그 한 줄은 남긴다 |

### 5.4 공유 파일 (덧붙이기만)

| 파일 | 더하는 것 | 만든 사람 |
|---|---|---|
| `global/requestlimit/RequestBudget` | `INSTANT_RECOMMENDATION(OutagePolicy.REJECT)` 한 줄 | 김동엽 |
| `resources/config/user-request-limit.properties` | `budgets.instant-recommendation.capacity=10`, `refill-every=PT30M` 두 줄 | 김동엽 |
| 테스트 `global/config/OpenApiDocsIntegrationTest` | 경로·응답 스키마·오류 표 행, `expectedTag`의 새 분기. 이 경로는 `/recommendations`로 끝나지 않아(273행) 지금 규칙으로는 태그가 "행사"가 된다 | 김동엽 |
| 테스트 `global/requestlimit/RedisFixture`, `UserRequestLimitPropertiesTest` | 새 상수의 설정 | 김동엽 |
| 테스트 자원 `lombok-style-files.txt` | 새 운영 파일 5개 | 김동엽 |

## 6. 검사 순서

**한도를 쓰기 전의 거절은 인증, 본문 읽기, 역할뿐이다. 역할 검사를 통과한 요청은 결과와 관계없이 계정별 한도 1건을 쓴다.**

| 순서 | 검사 | 응답 | 계정별 한도 | AI 호출 |
|---|---|---|---|---|
| 1 | 인증 | `401 AUTHENTICATION_REQUIRED` | 안 씀 | 없음 |
| 2 | 시연 서버 공개 쓰기 | 이 경로는 허용 경로라 막지 않는다(00 §8 140행, identity_verification/00 38행) | — | — |
| 3 | 본문을 요청 값으로 바꾸기(JSON 문법, 필드 타입) | Spring 표준 `400`(`ProblemDetail`), `Content-Type`이 JSON이 아니면 `415` | 안 씀(메서드에 닿지 않는다) | 없음 |
| 4 | 역할(`@PreAuthorize`) | `403 ACCESS_DENIED` | 안 씀 | 없음 |
| 5 | 계정별 한도 `INSTANT_RECOMMENDATION` | `429 TOO_MANY_REQUESTS` + `Retry-After`, Redis 접속 불가면 `503 RATE_LIMIT_UNAVAILABLE` | 이 거절은 안 씀. 단 Redis에 명령을 보낸 뒤 응답 기한을 넘긴 `503`은 Redis에서 1건이 빠졌을 수 있다(user_request_limit/00 "기한을 넘긴 호출은 뒤에서 끝날 수 있다") | 없음 |
| 6 | 음악 조건 검증 | `400 VALIDATION_ERROR` | 씀 | 없음 |
| 7 | 같은 계정의 즉시 추천이 진행 중 | `429 TOO_MANY_REQUESTS`, `Retry-After: 1` | 씀 | 없음 |
| 8 | 서버 전체 동시 상한 | `503 RECOMMENDATION_UNAVAILABLE` | 씀 | 없음 |
| 9 | 계정·저작권을 통과하고 아티스트 프로필이 있는 곡이 0곡 | `200 {"recommendations": []}` | 씀 | 없음 |
| 10 | 검색 문구의 매핑이 검증되지 않음(매핑 버전. NSU-159 뒤에는 고른 코드가 검증 범위 밖인 경우 포함) | `503 RECOMMENDATION_UNAVAILABLE` | 씀 | 없음 |
| 11 | AI 실패(재시도 1회 뒤), AI 응답의 계약 위반, 다시 보내기 전에 다시 읽은 곡이 바뀜(02 §5.4) | `503 RECOMMENDATION_UNAVAILABLE` | 씀 | 있음 |
| 12 | 응답 대기 시간 초과, 전체 시간 한도 초과 | `504 RECOMMENDATION_TIMEOUT` | 씀 | 있음 |
| 13 | 성공 | `200`. 응답을 조립할 때 Trust Profile이 없으면 `500` | 씀 | 있음 |

- 3번이 4번보다 먼저인 것은 지금 동작이다. 본문을 메서드 인자로 바꾸는 단계가 메서드 보안 프록시보다 앞서기 때문이다(03 §9, `EventController:170-173` 주석). 그래서 깨진 JSON을 보낸 ARTIST는 `403`이 아니라 `400`을 받는다.
- 9번과 10번의 순서는 행사 경로의 `rank()`와 같다(`Recommendations.java:81-87`). 추천할 곡이 없으면 매핑을 보지 않는다.
- `413`은 적지 않는다. 그 자리는 00 §12가 정한다(247행).
- 7·8번은 `InstantSearchGuard`가 정한다. 9번부터는 행사 경로와 같은 코드다.

## 7. 동시성과 요청 제한

**세 장치가 각각 다른 것을 막는다. 계정별 한도는 한 계정의 반복 호출을, 같은 계정 1건은 겹친 호출을, 서버 전체 N건은 AI 서버 과부하를 막는다.**

| 장치 | 막는 것 | 넘으면 | 상태 | 값 |
|---|---|---|---|---|
| 계정별 한도 `INSTANT_RECOMMENDATION` | 한 계정의 반복 호출 | `429` + `Retry-After`(최대 1800초) | Redis(공용 장치) | 연달아 10건, 그 뒤 30분마다 1건(설정값) |
| 같은 계정 동시 1건 | 두 번 누르기, 탭 두 개로 같은 계정이 AI를 겹쳐 부르는 것 | `429`, `Retry-After: 1` | 프로세스 메모리 | 1(고정) |
| 서버 전체 동시 N건 | 여러 계정이 동시에 AI 서버를 채우는 것 | `503 RECOMMENDATION_UNAVAILABLE` | 프로세스 메모리 | 4(설정값 `recommendation.instant.max-concurrent`) |

### 7.1 계정별 한도

- 연달아 10건, 그 뒤 30분마다 1건이다. 어떤 1시간에도 12건, 어떤 24시간에도 58건 이하다. AI 재시도(최대 1회)를 넣어도 계정당 하루 AI 전송은 116번 이하다.
- 하루 상한 장치(Redis 달력 하루 N회, DB 사용 기록)는 두지 않는다. 공개 기간의 서비스 전체 사용량 상한도 두지 않는다. 2026-12-03 11:51 사용자 결정이다(Rationale 3·4).
- 숫자는 설정값이다. `user-request-limit.properties` 두 줄을 바꾸고 서버를 다시 시작하면 바뀐다.
- Redis에 접속할 수 없으면 막는다(`REJECT`, `503 RATE_LIMIT_UNAVAILABLE`). 요청마다 AI 서버를 부르기 때문이다(user_request_limit/00 26행).
- 시연 서버의 Redis는 영속화하지 않는다(demo_environment/01). Redis가 다시 시작되면 버킷이 비어 계정마다 10건을 다시 연달아 보낼 수 있다. 받아들인다.
- 행사 기준 추천의 `RECOMMENDATION` 버킷과 따로 센다. 검색이 행사 추천 기회를 쓰지 않게 하기 위해서다.

### 7.2 같은 계정 동시 1건

- 같은 계정의 즉시 추천이 진행 중이면 `429 TOO_MANY_REQUESTS`에 `Retry-After: 1`이다. AI를 부르지 않는다.
- `Retry-After: 1`은 "곧 다시 보내도 된다"는 최솟값이다. 앞 요청이 언제 끝날지는 모른다(AI 전체 시간 한도 25초에 조회·조립 시간이 더해진다).
- 화면은 응답이 올 때까지 버튼을 잠근다. 정상 사용에서는 이 `429`가 생기지 않는다.
- 이 `429`도 한도 1건을 쓴다. 1초마다 다시 보내는 클라이언트는 계정별 한도에 막힌다.
- 새 `409` 코드를 만들지 않는 이유는 Rationale 6이다.

### 7.3 서버 전체 동시 N건

- AI 서버는 메모리를 약 1.6~1.7GiB 쓰고 1GiB에서는 OOM이 난다. AWS 무료 등급(1GiB)으로는 안 되고 유료 인스턴스가 필요하다(2026-12-03 11:36 진솔 님 답).
- 동시 요청 때의 최대 메모리는 진솔 님 답을 기다린다. 4는 측정 전 값이다. 설정 파일에 `shortcut:` 주석을 달고, 답이 오면 설정만 바꾼다.
- 행사 기준 추천은 이 상한 밖이다. 행사 경로에는 자기 장치(`RECOMMENDATION` 한도, 하루 5회, NSU-88 잠금)가 있다. 시연 서버에서 행사를 등록할 수 있는 계정은 허용 목록의 팀 계정뿐이다(identity_verification/00 38행). 그래서 AI 서버의 실제 동시 요청은 4건에 팀 계정의 행사 추천 수를 더한 값까지 갈 수 있다.
- `504`로 응답하면 자리가 풀린다. AI 서버는 그 요청을 아직 처리하고 있을 수 있다(02 §5.4). 시간 초과가 이어지는 동안 AI 서버의 실제 처리 수는 N보다 클 수 있다.

### 7.4 서버 여러 대

- 두 메모리 장치는 서버 1대를 전제로 한다. 시연 서버는 1대다(runbook demo_deployment).
- 서버를 늘리는 PR(PR-3)이 같은 계정 1건을 NSU-88 잠금 장치의 범위 키(예: `INSTANT_SEARCH`)로 옮긴다. NSU-88 설계 초안(ADR recommendation_generation/02)이 범위 키 요청을 받아들였다. 잠금 장치가 같은 패키지 안에 있어 새 public 타입이 필요 없다.
- 서버 전체 상한은 그때 서버마다 `N ÷ 서버 수`로 나누거나 Redis로 옮긴다.
- NSU-88 잠금과 하루 5회를 지금 쓰지 않는 이유: 그 장치는 저장되는 결과의 하루 횟수를 동시 요청에서 지키려고 있다(02 §5.1). 즉시 추천은 저장하지 않는다.

## 8. 12-12 공개 조건과 선행 작업

**12-12 공개 조건은 외부 EVENT_PARTNER 계정이 NSU-126 화면에서 실제 곡 카드를 1장 이상 받고, 요청 제한(`429`)이 동작하는 것이다.**

### 8.1 사용자 결정 (2026-12-03, 지휘 세션 nsu-command 경유)

- 11:12: 즉시 추천은 12-12 공개의 필수 기능이다. 공개 기간은 12-12~12-25다.
- 11:35: "배포됨"은 (다), 실제 곡이 나오는 것이다. API, 화면, 실제 추천 결과가 모두 공개 조건이다.
- 11:47(B): 원문은 "B. AI 생성 음원 예외를 추천 곡까지 넓힘 > 시연 시 에는 허용하도록 해"다.
  - 시연 서버의 추천 곡은 검증된 팀 ARTIST 계정이 AI 생성 음원을 일반 업로드로 올려 채운다.
  - 시연에만 허용한다. 실제 서비스의 업로드 규칙은 바꾸지 않는다.
  - 이유: `DEMO_SEED` 곡은 `hasAcceptedRightsBasis`에서 떨어져 후보가 되지 않는다(#321 ADR §9.3). 일반 업로드 곡은 권리 근거가 `DECLARED`라 `COPYRIGHT_SATISFIED`를 통과한다.
- 11:51: 하루 상한은 가(계정별 한도 하나, 연달아 10건·30분마다 1건), 서비스 전체 사용량 상한은 가(두지 않음)다.

### 8.2 실제 곡 카드가 나오기까지

| 순서 | 작업 | 이슈 | 없으면 |
|---|---|---|---|
| 1 | 곡 표 실제 SQL(`JdbcMusicCatalog`, 지금은 빈 목록과 `shortcut:`) | #323(NSU-89) → #321(NSU-63) | 후보 0곡, `200 []` |
| 2 | AI 추천 켜기·AI 분석 동의 저장(DB 뷰 `ai_recommendation_enabled_artists`) | NSU-201 | 후보 0곡, `200 []` |
| 3 | 검증된 매핑(매핑 버전 `VERIFIED_MAPPING_VERSION`은 지금 0이다. 여기에 검증 범위를 더한다) | NSU-159 | `503` |
| 4 | 곡 ACTIVE 활성화와 AI 임베딩 등록 | NSU-63 PR-B | 후보 0곡, 또는 AI가 곡을 모른다 |
| 5 | 유료 AI 인스턴스 | 사람 승인(유료 사용·배포) | `503` |
| 6 | 팀 ARTIST가 AI 생성 음원을 일반 업로드(아티스트 프로필 저장, AI 추천 켬) | NSU-129 | 후보 0곡 |
| 7 | 이 ADR의 구현 PR | NSU-122 | 경로 없음 |
| 8 | 검색창 화면 | NSU-126(이성범 님) | 화면 없음 |
| — | 허용 목록 밖 계정의 허용 경로 | NSU-158(강석윤 님) | 외부 계정이 `403 DEMO_WRITE_NOT_ALLOWED` |
| — | 행사 추천 생성 잠금. #321이 든 배포는 행사 추천 생성 API도 열고, #321 ADR §11·runbook S10이 그 공개를 NSU-88 머지 뒤로 정했다 | NSU-88 | 공개 배포를 할 수 없다 |
| — | 탈퇴 계정의 기존 토큰을 `401`로 막는 공통 인증 경계(authentication/02 D3) | NSU-167 | 탈퇴 처리가 공개 기간에 열리면, 탈퇴 계정이 토큰 만료 전까지 새 검색을 할 수 있다 |

- 1~4가 끝나기 전에는 즉시 추천도 행사 기준 추천도 `200 []` 또는 `503`뿐이다. NSU-126 화면은 가짜 응답으로 먼저 만든다.
- 검증 범위(NSU-159, 2026-12-03 사용자 결정, AI 담당 확인 전): 진솔 님이 매핑 버전을 Spring 쪽 비교만으로 올리기 어렵다고 답해, 매핑 검증을 "매핑 버전 + 검증 범위(축마다 AI가 검증한 선택지 코드 목록)"로 판정한다.
  - 고른 코드 중 하나라도 범위 밖이면 미검증과 같다. AI를 부르지 않고 `503 RECOMMENDATION_UNAVAILABLE`이며 `WARN` 로그를 남긴다.
  - 관문은 두 경로가 같이 쓴다. 경로별 스위치는 없다. 그래서 범위에 없는 템포를 저장한 행사의 추천도 `503`이다.
  - 바뀌는 곳은 `Keyphrase.mappingVerified()` 안쪽과 `KeyphraseVocabulary`의 범위 상수뿐이다. `MappingGate`, `SearchQuery`, AI 요청 본문(017)과 NSU-122 코드는 그대로다.
  - 범위 값은 AI 담당 답(12-08) 뒤 정해진다. 범위 밖 선택지는 화면에서 숨기지 않고 "준비 중"으로 비활성 표시한다(2026-12-03 사용자 결정 B3). 행사 등록·수정 화면은 선택을 허용하고 추천 버튼 옆에 안내를 둔다. 프론트 요청은 범위 확정 뒤 design-nsu-159가 한 번 보낸다.
- 공개 확인 기준: 외부 EVENT_PARTNER 계정으로 NSU-126 화면에서 실제 곡 카드 1장 이상, 11번째 요청의 `429`. 그리고 실제 배포 커밋에 NSU-88 생성 잠금이 들어 있다.
- 탈퇴(D3)는 계정마다가 아니라 공통 인증 경계 한 곳에서 막는다. 이 경로에 따로 상태 검사를 두지 않는다. NSU-167이 탈퇴 API와 D3 검사를 같은 배포에 넣으면 탈퇴 계정이 생기는 시점부터 막힌다. NSU-167이 D3 없이 탈퇴만 먼저 공개하면 이 경로뿐 아니라 인증이 필요한 모든 API가 열리므로, 그 배포를 막는 것은 NSU-167의 일이다(9절).

## 9. 선행 이슈에 요구할 것

| 선행 | 요구 | 2026-12-03 상태 |
|---|---|---|
| #323 → #321 | `JdbcMusicCatalog` 실제 SQL을 넣고 #321을 머지한다(#321 ADR §9.3 "6단계 없이 머지하지 않는다"). `rank(Keyphrase, List<EligibleMusic>)`에 행사 값을 넣지 않는다 | 진행 중. 구현은 #321 머지 뒤에 시작한다 |
| NSU-201 | AI 추천 켜짐 판정을 `MusicCatalog` 뒤 한 곳에 둔다. 호출자용 판정 메서드를 만들지 않는다 | 요구대로다. DB 뷰 `ai_recommendation_enabled_artists(artist_id)` 하나이고 `MusicCatalog` 메서드는 2개 그대로다. NSU-122 코드 변경 0줄 |
| NSU-159 | 판정을 매핑 관문 안쪽(`Keyphrase.mappingVerified()`) 한 곳에 둔다. 경로별 스위치를 만들지 않는다. 지금 `Keyphrase`는 문장과 버전만 가지므로, 범위 판정은 선택 코드를 가진 `Keyphrase.of(conditions)`에서 하고 결과를 `Keyphrase`에 담는다(문장에서 코드를 되살리지 않는다). 실제 `MappingGate`로 같은 버전의 범위 안 조합과, 범위 밖 코드가 하나 섞인 조합을 테스트한다(설계 리뷰 1회차) | 요구대로다. 매핑 버전에 검증 범위(축마다 검증된 코드 목록)를 더해 `KeyphraseVocabulary`에 둔다(2026-12-03 사용자 결정, AI 담당 확인 전). NSU-122 코드 변경 0줄. 범위 값은 12-08 AI 담당 답 뒤 |
| NSU-88 | 잠금, 하루 5회, `409 RECOMMENDATION_IN_PROGRESS`는 행사 생성에만 건다. 잠금 키에 범위(Scope)를 둔다. 공개 배포 전에 머지된다(8.2) | 받아들임. 설계 초안 ADR recommendation_generation/02의 키는 `recommendation-lock:EVENT_GENERATION:<userId>` |
| NSU-158 | 허용 목록 밖 계정의 허용 경로에 `POST /api/v1/instant-recommendations` | 요청함(Slack, Linear 댓글) |
| NSU-87 | 즉시 추천의 재생 방식을 이 ADR의 후속으로 정한다(결과 소유권, 당시 `audioRevision` 확인, 시연 서버 재생 기록) | Backlog |
| NSU-126 | 계약 초안대로 화면을 만든다. 확정본은 설계 리뷰 뒤 같은 스레드에 알린다 | #dev 스레드에 초안 공유함 |
| NSU-90 | 카드 컴포넌트가 `recommendationId`·`isEventChanged` 없이도 그려진다 | 알릴 예정 |

## 10. PR 나눔과 테스트할 동작

**첫 PR 하나가 12-12에 필요한 전부다. #321 머지 뒤 이 브랜치에서 구현한다(약 2~3일).**

| PR | 범위 | 시점 |
|---|---|---|
| PR-1(이 브랜치) | 5절 전부, 02 즉시 추천 절(부록), Consequences의 문서 | #321 머지 뒤, 12-12 전 |
| PR-2 재생 | 즉시 추천 결과의 재생 주소, identity_verification/00 허용 경로 | NSU-87과 함께 |
| PR-3 서버 여러 대 | 같은 계정 1건을 NSU-88 잠금의 범위 키로, 서버 전체 상한 나누기 | 서버를 늘릴 때 |

PR-1의 테스트할 동작이다. 동작 하나에 테스트 하나를 쓴다. 단위 테스트를 먼저 쓰고, DB·Redis·동시성은 Testcontainers 통합 테스트로 확인한다. AI 서버는 #321 테스트의 가짜 서버를 쓴다. 매핑 관문은 #321 테스트처럼 `@MockitoSpyBean MappingGate`로 열거나 닫는다(`Keyphrase`는 final이고 판정이 상수다).

단위:

1. 고른 필드만 담은 본문이 `MusicConditions`가 된다. `genres`를 빼면 빈 목록이다.
2. `{}`(모두 `null`)와 `"genres": []`만 보낸 본문은 `VALIDATION_ERROR`다.
3. `eventType`이 `OTHER`뿐이면 `VALIDATION_ERROR`다.
4. 빈 문자열, 소문자, 목록에 없는 코드는 `VALIDATION_ERROR`다.
5. 장르 4개, 중복, `null` 원소는 `VALIDATION_ERROR`다.
6. `filterWithoutEvent`는 일정·지역·예산이 맞지 않는 아티스트의 곡도 통과시키고 `passedConditions`를 `[ACCOUNT_ACTIVE, COPYRIGHT_SATISFIED]`로 둔다.
7. `filterWithoutEvent`는 활성 ARTIST가 아닌 계정의 곡과 권리 근거·저작권 조건을 통과하지 못한 곡(`DEMO_SEED` 포함)을 뺀다.
7-1. `filterWithoutEvent`는 아티스트 프로필이 없는 곡을 뺀다.
8. 말할 조건이 없으면 `ELIGIBILITY` 문장이 "계정·저작권 조건을 통과했습니다. 행사 일정·지역·예산 조건은 확인하지 않았습니다."다.
9. 행사 경로의 `ELIGIBILITY` 문장은 그대로다(회귀).
10. 같은 계정이 두 번째로 `enter`하면 `429`이고 `Retry-After`는 1이다.
11. 상한을 다 쓰면 다른 계정은 `503 RECOMMENDATION_UNAVAILABLE`이고, 그 계정의 진행 중 표시는 남지 않는다.
12. 검색이 예외로 끝나도 `close()` 뒤에는 같은 계정과 자리가 풀린다.
13. `recommendation.instant.max-concurrent`가 1 미만이면 기동이 실패한다.
14. `shown`은 조립할 때 계정·저작권이 바뀐 곡을 빼고 순위를 1부터 다시 매긴다. `availability`는 `AVAILABLE`이다.

통합(HTTP):

15. EVENT_PARTNER가 고른 필드만 보내면 `200`이다. 최상위 키는 `recommendations` 하나이고 원소 키는 02 §2.1과 같다.
16. ARTIST는 `403 ACCESS_DENIED`이고 한도를 쓰지 않는다.
17. JSON 문법 오류와 `"mood": ["CALM"]`은 Spring 표준 `400`이고 한도를 쓰지 않는다.
18. `{}`는 `400 VALIDATION_ERROR`이고 한도 1건을 쓴다.
19. 모르는 필드는 무시하고 `200`이다.
20. 계정·저작권을 통과한 곡이 0곡이면 AI를 부르지 않고 `200 []`이다.
21. 매핑 버전이 검증되지 않았으면 AI를 부르지 않고 `503 RECOMMENDATION_UNAVAILABLE`이다.
22. AI가 재시도 뒤에도 실패하면 `503 RECOMMENDATION_UNAVAILABLE`이다.
23. AI 응답 대기 시간을 넘으면 `504 RECOMMENDATION_TIMEOUT`이다.
24. AI를 기다리는 동안 음원 revision이 바뀐 곡은 응답에서 빠진다.
25. 11번째 요청은 `429`이고 `Retry-After`는 1800 이하다(실제 Redis).
26. Redis에 접속할 수 없으면 `503 RATE_LIMIT_UNAVAILABLE`이고 AI를 부르지 않는다.
27. 같은 계정의 동시 두 요청은 하나가 `200`, 하나가 `429`(`Retry-After: 1`)이고 AI 호출은 1번이다.
28. 즉시 추천 뒤 추천 결과 표에 행이 생기지 않는다. 그래서 하루 5회에 들지 않는다.
29. 즉시 추천은 `RECOMMENDATION` 버킷을 쓰지 않는다. 즉시 추천 10건 뒤에도 행사 기준 추천을 만들 수 있다.
30. AI를 기다리는 동안 DB 연결을 잡지 않는다.
31. OpenAPI 문서에 경로, 태그 "추천", 응답 스키마, 오류 표가 있다.
32. (NSU-158 머지 뒤) 시연 서버에서 허용 목록 밖 EVENT_PARTNER가 `403 DEMO_WRITE_NOT_ALLOWED`를 받지 않는다.

구조 검사:

33. 운영 코드(`src/main/java`)에서 `SearchQuery`를 만드는 곳(`new SearchQuery(`, `SearchQuery::new`)은 `MappingGate`뿐이다. 소스를 읽어 검사한다(`lombok-style-files.txt` 검사 테스트와 같은 방식). AI 검색은 `SearchQuery`만 받으므로, 매핑 관문을 거치지 않고 AI를 부르는 경로가 생기면 이 테스트가 실패한다.

설계 리뷰 1회차로 더한 통합 테스트:

34. 아티스트 프로필이 없는 곡은 AI 요청에 들어가지 않는다. 그런 곡만 있으면 AI를 부르지 않고 `200 []`이다.
35. 프로필 있는 곡 101곡과 프로필 없는 곡 1곡이 후보면, AI에 보낸 101곡이 모두 프로필 있는 곡이고 응답은 100곡이다.
36. (NSU-159 머지 뒤) 실제 `MappingGate`로, 범위 밖 코드가 하나 섞인 요청은 AI를 부르지 않고 `503 RECOMMENDATION_UNAVAILABLE`이다.
37. (NSU-167 머지 뒤) 탈퇴 전에 받은 토큰으로 탈퇴 뒤 보낸 요청은 `401`이고 한도를 쓰지 않으며 AI를 부르지 않는다.

## 11. 공유 파일과 다른 브랜치

**공유 파일은 모두 김동엽이 만들었다. 그래서 "다른 사람이 만든 파일 수정" 특이사항이 없다.**

- `OpenApiDocsIntegrationTest`와 identity_verification/00은 강석윤 님도 고쳤지만, 만든 사람은 김동엽이다.
- #321이 `RequestBudget`, `user-request-limit.properties`, `lombok-style-files.txt`, `OpenApiDocsIntegrationTest`, 02를 고친다. 구현은 #321 머지 뒤에 하므로 겹치지 않는다. #321에 쌓지 않는다.
- NSU-88(ADR recommendation_generation/02)은 `Recommendations.generate`에 잠금을 더한다. NSU-86·87은 `Recommendations`에 메서드를 하나씩 더한다(#321 ADR §11). 같은 파일이므로 나중에 머지하는 쪽이 main을 병합한다.
- NSU-86이 `RecommendationViews.assemble`을 쓰면 `RecommendationView.of`의 바뀐 인자(지문을 따로 받음)를 따른다.

## 12. 남는 위험

1. 하루 상한과 서비스 전체 사용량 상한이 없다. 여러 계정을 만들면 하루 총량은 열려 있다. 가입은 SMS 하루 300건, 이메일 하루 80건으로 느려질 뿐 막히지 않는다(identity_verification/00).
2. 한 사람이 여러 계정으로 서버 전체 상한을 채우면 팀 시연도 `503`을 받는다. 1·2번은 운영자가 지켜보다가 AI 지연·오류가 시연을 방해하면 nginx에서 이 경로를 막는다(Rationale 4, 사용자 결정).
3. Redis가 다시 시작되면 버킷이 비어 계정마다 10건을 다시 보낼 수 있다(영속화 없음).
4. `504` 뒤에도 AI 서버가 처리 중일 수 있어, AI 서버의 실제 동시 처리 수가 상한보다 클 수 있다.
5. 곡이 100곡 이하이면 모든 검색이 통과한 곡 전부(제목, 활동명, Trust Profile)를 순서만 바꿔 보여 준다. 행사 기준 추천과 같은 공개 범위이고, AI 추천을 켠 아티스트의 곡만 나온다.
6. 메모리 장치는 서버 1대를 전제로 한다(7.4).
7. 행사 기준 추천의 AI 호출은 서버 전체 상한 밖이다(7.3).
8. 고른 코드가 검증 범위 밖이면 두 경로 모두 `503`이다(8.2). 검색창 화면은 범위 밖 선택지를 "준비 중"으로 비활성 표시하므로(사용자 결정 B3) 정상 화면에서는 생기지 않는다. 화면 반영 전이나 다른 클라이언트에서는 `503`이다.
9. `ReasonTemplates` 분기가 행사 경로 문장을 바꾸면 행사 추천 카드가 바뀐다. 회귀 테스트(10절 9번)가 지킨다.
10. 서버 전체 상한 4는 측정 전 값이다(7.3).
11. 공개 조건이 선행 작업 8개와 배포 조건 3개(NSU-158, NSU-88, NSU-167)에 기댄다(8.2). 하나라도 늦으면 12-12에 `200 []` 또는 `503`뿐이다.

## 13. 확인한 사실

브랜치는 origin/main `1d97c63f`에서 만들었다. #321 head는 `3b663495f0cd`다. #321 파일의 행 번호는 그 head 기준이다.

| 사실 | 위치 |
|---|---|
| `rank()`: 빈 후보면 `Ranking.empty()`, 같은 곡 두 번이면 `IllegalStateException`, 매핑 관문, AI 검색 | #321 `Recommendations.java:80-89` |
| 다시 보내기 전에 보낸 곡을 새 스냅숏에서 다시 읽는다 | #321 `Recommendations.java:92-102` |
| 저장 직전에 `retainActive`로 바뀐 곡을 뺀다 | #321 `Recommendations.java:150-152` |
| 읽기 스냅숏은 읽기 전용, REPEATABLE READ | #321 `RecommendationViews.java:34-39` |
| 현재 값을 읽을 때 행사 지문을 함께 읽는다 | #321 `RecommendationViews.java:47-58` |
| `of`, `eventChanged`, `isShowable`, `item`, 이유 문장 | #321 `RecommendationView.java:44, 53, 58, 79, 94` |
| `ELIGIBILITY` 문장은 `passed + " 조건을 모두 통과했습니다."`다. 말할 조건이 없으면 문장이 깨진다 | #321 `ReasonTemplates.java:14-18, 27` |
| 컨트롤러 설명 "역할과 소유자는 행사 snapshot이 판정해서 `@PreAuthorize`를 달지 않는다" | #321 `RecommendationController.java:24` |
| `CurrentFacts`의 첫 값이 `eventFingerprint` | #321 `CurrentFacts.java:16-22` |
| `SearchQuery`는 package-private record | #321 `SearchQuery.java:4` |
| `activeCandidates()`, `facts(...)` | #321 `MusicCatalog.java:13, 16` |
| 설정 record 등록과 설정 파일 | #321 `RecommendationAiConfig.java:10-11`, `GenerationQuotaProperties.java:7-17` |
| AI 전체 시간 한도 25초(`shortcut:` 임시값) | #321 `config/recommendation-ai.properties` |
| `RECOMMENDATION(REJECT)`, 5건·3분 | #321 `RequestBudget.java:19`, `user-request-limit.properties` |
| OpenAPI 태그 규칙 `endsWith("/recommendations")` | #321 `OpenApiDocsIntegrationTest.java:273` |
| `filter`, `filterAccountAndCopyright` | main `EligibilityFilter.java:63, 114` |
| 음악 조건 규칙(`null` 장르, 3개, 중복, 아무것도 고르지 않음) | main `MusicConditions.java:17-32` |
| 코드 변환(`parse`, `parseAll`) | main `MusicChoice.java:14, 25` |
| `VERIFIED_MAPPING_VERSION = 0` | main `KeyphraseVocabulary.java:18` |
| `BusinessException(ErrorCode, Long retryAfterSeconds)` | main `BusinessException.java:14` |
| `@PreAuthorize("hasRole('EVENT_PARTNER')")` 선례, 본문 오류가 역할 검사보다 먼저라는 주석 | main `EventController.java:53, 170-173` |
| package-private 요청 record 선례 | main `ArtistProfileRequest.java:25` |
| 시연 서버 공개 쓰기 예외에 검색창 즉시 추천 | 00 §8(140행), identity_verification/00 38행 |
| `413`은 API 문서의 검사 순서에 적지 않는다 | 00 §12(247행) |
| 한도는 `@PreAuthorize` 바로 다음 advisor(순서 201)가 센다 | user_request_limit/00 18행, 95행 |
| `REJECT`는 요청마다 외부 비용이 드는 요청 | user_request_limit/00 26행 |
| "NSU-122가 `GET`이면 … NSU-122가 정한다" | user_request_limit/00 465행 |
| 평가하지 않은 조건을 통과처럼 표시하지 않는다 | recommendation_eligibility/00 152행 |
| 필수 항목은 NSU-122가 정한다 | recommendation_search_input/00 25행, 237행 |
| 즉시 추천의 요청 제한이 공개 조건 | runbook demo_deployment 14행, 203행 |
| JSON 문법·타입 오류는 `ProblemDetail` `400`이고 역할 검사보다 먼저, 한도를 쓰지 않는다 | 03 83행, 90행, 435행, 643행 |

## Context

- SSOT `AI-MATCH-050` v1.17이 검색창 즉시 추천을 더했다. EVENT_PARTNER가 음악 조건을 체크박스로 고르면, 행사를 등록하지 않아도 추천 곡 목록을 받는다. 두 경로는 같은 검색 문구 생성과 AI 호출을 쓴다. 허용 역할, 적용할 필수 조건, 결과 저장, 요청 제한, 곡 재생 방식은 NSU-122가 정한다.
- v1.20 초안은 "검증되지 않은 매핑이면 AI를 부르지 않는다"를 더하고, 그때 즉시 추천의 응답은 NSU-122에 맡겼다.
- #321(NSU-63)은 행사 기준 추천을 `recommendation.result` 한 패키지에 만들었다. public 타입이 없고, 진입점은 `Recommendations`다. §11 표의 NSU-122 행은 "같은 AI 경로를 쓸지, `AiMusicSearch`를 패키지 밖에 열지 그 이슈가 정한다"로 남겼다.
- 시연 서버(NSU-129)는 12-12부터 12-25까지 외부 사람에게 열린다. 외부 계정은 허용 경로 밖의 쓰기를 할 수 없고, 검색창 즉시 추천은 허용 경로다(identity_verification/00). 그래서 외부 사람이 직접 써 보는 추천 기능은 즉시 추천뿐이다.
- 공개 조건 표(runbook demo_deployment 203행)는 즉시 추천의 요청 제한을 NSU-122에 기다리고 있다.
- AI 서버는 호출마다 메모리와 시간을 쓴다. 대기 상태에서도 약 1.6~1.7GiB를 쓴다(진솔 님, 2026-12-03).
- 설계 후보는 `/pstack:architect`(checkpoint)로 두 개를 경쟁시켰다. 심판은 Codex였다(Synthesis decision).

## Rationale

### 1. `POST` + JSON 본문 (`GET` + 쿼리를 버림)

버튼 한 번이 비용 있는 호출 한 번이라는 것이 메서드로 드러나고, 요청 한도를 빠뜨리면 테스트가 잡는다. 결과를 만들지 않으므로 성공은 `201`이 아니라 `200`이다.

| 관점 | `POST` + JSON 본문 (채택) | `GET` + 쿼리 (후보 1 원안) |
|---|---|---|
| 정확성 | 버튼 한 번이 호출 한 번이다. 본문이 행사 등록의 음악 조건과 같은 JSON 모양이다 | 브라우저 프리페치, 프록시 재전송으로 의도하지 않은 AI 호출이 생길 수 있다 |
| 보안 | 조건이 접근 로그·Referer에 남지 않는다. 요청 한도 커버리지 테스트가 애너테이션을 요구한다(user_request_limit/00 465행) | 커버리지 테스트가 `GET`을 요구하지 않아, 한도를 빠뜨려도 테스트가 잡지 못한다 |
| 성능 | 차이 없음 | 차이 없음(응답이 시점마다 달라 캐시를 쓰지 않는다) |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 필드가 늘면 본문에 더한다 | 배열 표기(`genres=A&genres=B`)와 길이 규칙이 따로 필요하다 |
| 운영 부담 | NSU-158 허용 경로가 1개 필요하다 | 시연 서버 필터가 `GET`을 막지 않아 허용 경로가 필요 없다. 대신 한도를 사람이 챙겨야 한다 |
| 사용자 경험 | 차이 없음 | 주소로 검색을 다시 열 수 있다(요구 없음) |
| 구현량 | 차이 없음(DTO 하나) | 차이 없음 |

### 2. 결과를 저장하지 않는다 (새 표, V20 공유를 버림)

저장의 이득은 다시 보기뿐이고, 비용은 12-12 전에 마이그레이션과 영구 계약을 넣는 것이다. 검색 기록을 탈퇴 뒤에 남길 근거도 없다.

| 관점 | 저장하지 않음 (채택) | 새 표 2개 (후보 2) | V20 결과 표 공유 |
|---|---|---|---|
| 정확성 | 목록은 화면이 들고 있다. 다시 보기는 없다 | 다시 보기와 이력이 생긴다 | `event_id`·지문 NOT NULL과 장르 CHECK를 풀어야 한다. 하루 5회 카운트와 최신 결과 쿼리가 두 생명주기를 섞는다 |
| 보안 | 검색 기록이 없어 보관·탈퇴 처리 대상이 없다 | 탈퇴 뒤 남길 근거가 없어 삭제 규칙이 필요하다(authentication/02 D8은 행사 기록의 근거다) | 같은 문제에 행사 결과와 섞이는 문제가 더해진다 |
| 성능 | DB 쓰기가 없다 | 요청마다 머리 1행과 곡 최대 100행을 쓴다 | 같다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 상태가 없어 서버를 늘리기 쉽다 | 검색마다 표가 커져 보관 기간이 필요하다 | 같다 |
| 운영 부담 | 없음 | 마이그레이션, 보관 기간, 탈퇴 ADR D4 행 | 제약을 푸는 마이그레이션과 기존 데이터 영향 |
| 사용자 경험 | 새로고침하면 목록이 사라진다 | 다시 볼 수 있다 | 같다 |
| 구현량 | 가장 적다 | 약 1~1.5일 더 | 약 1일 더, 행사 경로 회귀 위험 |

### 3. 하루 상한: 계정별 한도 하나 (2026-12-03 11:51 사용자 결정, 가)

설계 세션은 가를 권장했다. 연달아 10건이면 한 번 방문해 조건을 바꿔 보기에 충분하고, 하루 총량이 58건으로 묶이며, 새 상태가 없다. 잃는 것은 "오늘 한도" 개념이다.

- 가: 계정별 한도 하나(연달아 10건, 그 뒤 30분마다 1건).
- 나: 계정별 한도(연달아 5건, 1분마다 1건) + Redis에 서울 기준 하루 20회를 AI 호출 전에 예약.
- 다: 나와 같은 하루 20회를 DB 사용 기록 표로 센다.

| 관점 | 가 (채택) | 나 | 다 |
|---|---|---|---|
| 정확성 | "어떤 24시간에도" 기준이다. 달력 하루가 아니다 | 달력 하루가 정확하다. Redis가 다시 시작되면 그날 횟수가 초기화된다 | 재시작에도 정확하다 |
| 보안 | 계정당 하루 58건 이하 | 20건 이하 | 20건 이하 |
| 성능 | Redis 1번 | Redis 2번 | Redis 1번 + DB 쓰기·잠금 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 서버를 늘려도 정확하다 | 같다 | 같다 |
| 운영 부담 | 새 상태 없음, 설정 2줄 | 새 Redis 키 1종 | 새 표, 마이그레이션, 보관·탈퇴 문서 |
| 사용자 경험 | 10건 뒤 30분마다 1건. "오늘 한도" 안내가 없다 | 5건 뒤 1분마다 1건. 20건 뒤 "내일 다시" | 나와 같다 |
| 구현량 | 설정과 테스트, 약 2시간 | 약 반나절 | 약 1~1.5일 |

### 4. 서비스 전체 사용량 상한: 두지 않음 (2026-12-03 11:51 사용자 결정, 가)

설계 세션은 가를 권장했다. 상한을 두면 남용자가 상한을 채웠을 때 팀 시연까지 그날 `503`이 된다. 남용은 서버 전체 동시 상한(7.3)이 속도를 묶고, 운영자가 경로를 막아 멈춘다.

- 가: 두지 않는다. AI 지연·오류가 시연을 방해하면 운영자가 nginx에서 이 경로를 막는다.
- 나: 서비스 전체 하루 N회를 Redis로 센다.

| 관점 | 가 (채택) | 나 |
|---|---|---|
| 정확성 | 차이 없음 | 차이 없음 |
| 보안 | 여러 계정을 만들면 하루 총량은 열려 있다(가입은 SMS 하루 300건, 이메일 80건으로 느려진다) | 총량을 막는다. 대신 남용자가 상한을 채우면 팀 시연도 `503`이다 |
| 성능 | 차이 없음 | Redis 1번 더 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 사람이 지켜보고 경로를 막아야 한다 | 자동으로 멈춘다 |
| 사용자 경험 | 차이 없음 | 상한을 채우면 모든 사람이 그날 못 쓴다 |
| 구현량 | 0 | 약 반나절 |

### 5. `ELIGIBILITY` 이유를 남기고 문장을 바꾼다 (빼기를 버림)

02 §2.4는 `MUSIC_SIMILARITY`와 `ELIGIBILITY`가 항상 있다고 정했다(252행). 이유를 빼면 NSU-90 카드가 경로마다 다른 규칙을 써야 한다. 문장은 평가한 조건만 말한다(recommendation_eligibility/00 152행).

| 관점 | 남기고 문장을 바꿈 (채택) | 빼기 (후보 1 원안) |
|---|---|---|
| 정확성 | 평가한 조건(계정·저작권)만 말하고, 확인하지 않은 조건을 밝힌다. 02 §2.4 "항상 있다"를 지킨다 | 02 §2.4의 예외가 생긴다 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 나중에 행사 조건을 선택 입력으로 받아도 같은 분기가 문장을 고른다 | 다시 넣으면 계약이 바뀐다 |
| 운영 부담 | `ReasonTemplates` 분기 1개와 회귀 테스트 | 없음 |
| 사용자 경험 | 카드가 같은 규칙으로 그려지고, 일정·지역·예산을 확인하지 않았다는 것을 사용자가 안다 | 카드가 경로마다 달라진다. 확인하지 않은 조건을 알리지 않는다 |
| 구현량 | 분기 1개 | 없음 |

### 6. 같은 계정 진행 중은 `429` (새 `409`를 버림)

화면이 할 일("곧 다시")이 `429`와 같고, 버튼을 잠그면 생기지 않는다. 새 코드는 공유 파일 `ErrorCode`와 00 §8, OpenAPI 오류 표를 고친다.

| 관점 | `429 TOO_MANY_REQUESTS` + `Retry-After: 1` (채택) | 새 `409 INSTANT_RECOMMENDATION_IN_PROGRESS` | `409 RECOMMENDATION_IN_PROGRESS` 재사용 |
|---|---|---|---|
| 정확성 | "지금은 보낼 수 없고 곧 다시"라는 뜻이 같다. 화면 처리가 하나다 | 이유가 분명하다 | 02 §5.1의 뜻(행사 생성 잠금)과 다르다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 서버를 늘려 NSU-88 잠금으로 옮겨도 응답이 같다 | 같다 | NSU-88이 코드를 만들기 전에는 쓸 수 없다 |
| 운영 부담 | `ErrorCode` 그대로 | `ErrorCode`, 00 §8, OpenAPI 오류 표 변경 | NSU-88 머지 순서에 묶인다 |
| 사용자 경험 | 화면은 `Retry-After`만 본다 | 다른 안내를 보여 줄 수 있다 | 같다 |
| 구현량 | 가장 적다 | 코드·문서 3곳 | NSU-88을 기다린다 |

### 7. 프로세스 안 동시 장치 (NSU-88 Redis 잠금, 장치 없음을 버림)

12-12 시연 서버는 1대다. 프로세스 안 장치는 Redis 장애와 무관하고 남는 잠금이 없다. 서버를 늘릴 때 NSU-88 장치의 범위 키로 옮긴다(7.4).

| 관점 | 프로세스 안 장치 (채택) | NSU-88 Redis 잠금(범위 키) | 장치 없음(계정별 한도만) |
|---|---|---|---|
| 정확성 | 서버 1대에서 정확하다. 서버가 죽으면 상태도 사라져 남는 잠금이 없다 | 서버 여러 대에서도 정확하다. TTL과 토큰 관리가 필요하다 | 같은 계정이 AI를 겹쳐 부른다 |
| 보안 | 차이 없음 | 차이 없음 | 한 계정이 10건을 동시에 보내 AI 서버를 채울 수 있다 |
| 성능 | 메모리 연산뿐이다 | 요청마다 Redis 왕복 2번 | 없음 |
| 메모리 | 진행 중인 계정 ID(최대 N개) | 차이 없음 | 없음 |
| 확장성 | 서버 1대 전제(`shortcut:`) | 서버 여러 대 | — |
| 운영 부담 | Redis 장애와 무관하다 | Redis 장애 때의 `503` 정책을 따로 정한다 | 없음 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 클래스 1개 | NSU-88 머지에 묶여 12-12 경로에 의존이 하나 는다 | 0 |

## Synthesis decision

**바탕은 후보 1(가장 작은 공개 인터페이스)이고, 후보 2에서 세 가지를 옮겨 심었다. 교차 심판은 Codex였다.**

- 후보는 `/pstack:architect`(checkpoint)로 두 개를 만들었다. 후보 1의 관점은 "공개 인터페이스를 가장 작게", 후보 2의 관점은 "데이터 모델과 소유권 경계 먼저"였다.
- 교차 심판은 **Codex**(gpt-6.2-astra high, `arena-judge.sh` 종료 코드 0)다. 후보는 A·B로 가렸다(A = 후보 2, B = 후보 1). 점수는 후보 1이 21점, 후보 2가 17점(30점 만점)이다.
- 바탕(후보 1): 저장하지 않음, #321 패키지 안의 진입점 하나, `rank()` 공유, 마이그레이션 없음.

옮겨 심은 것(후보 2에서):

1. `GET` 쿼리 대신 `POST` + JSON 본문(Rationale 1).
2. `ELIGIBILITY` 이유를 남기고 문장을 바꿈(Rationale 5).
3. 하루 상한을 명시적으로 다룸. 방식과 숫자는 사람 판단으로 넘겼고, 사용자가 가를 골랐다(Rationale 3).

심판이 바로잡은 사실(그대로 반영했다):

- `SearchQuery`는 package-private record라 같은 패키지에서는 직접 만들 수 있다. 컴파일러가 관문 우회를 막는다고 쓰지 않는다. 운영 코드에서는 `MappingGate`만 만들고, 10절 33번 소스 검사 테스트가 이를 지킨다(4절 1번).
- 25초는 AI에 처음 보낸 때부터의 마감이다. 후보 조회와 응답 조립 시간은 따로 든다(3.1).
- 화면은 `Retry-After` 크기로 한도 종류를 추측하지 않는다. 다시 보낼 수 있는 시각만 보여 준다(3.1).
- 0곡 안내는 "지금 추천할 수 있는 곡이 없습니다"다. 음악 조건은 순위를 정하는 입력이고 탈락선이 아니다(3.1).
- 새 public 메서드는 기존 `filterAccountAndCopyright`에 맡겨 판정을 한 곳에 둔다(5.3).

심판이 지적한 냄새와 처리:

| 냄새 | 처리 |
|---|---|
| 같은 판정을 두 방법으로 함 | `filterWithoutEvent`가 `filterAccountAndCopyright`에 맡긴다 |
| `Ranking → StoredItem → Item` 변환을 즉시 추천에도 거침 | `RecommendationView.shown`이 `Ranking`에서 바로 만들고, `of`와 private `item`을 같이 쓴다 |
| `SearchQuery` 관문 설명이 사실보다 강함 | 위 첫 번째 사실로 고쳤다 |

버린 것:

- 후보 2의 새 표 2개, 하루 20회 저장 카운트, `recommendationId`: 첫 PR에 마이그레이션·직렬화·영구 계약이 들어가 12-12 전달이 위험하다. 탈퇴 뒤 검색 기록을 남길 근거가 없다(Rationale 2).
- 후보 2의 `MusicRanker`·`ShownItems` 추출: 공개 표면과 개념만 늘린다. `rank()` 공유로 충분하다.
- 후보 1의 `GET`: Rationale 1.
- 후보 1의 재생 선약속(`musicId`만으로 재생 주소 발급): 사용자가 그 결과를 받았는지, 유사도가 어느 revision 기준인지 증명할 수 없다. 재생은 NSU-87 때 정한다(2절 5번).

grill에서 바꾼 것:

- 핸들러를 #321 컨트롤러가 아닌 새 컨트롤러에 둔다. #321 컨트롤러의 "`@PreAuthorize`를 달지 않는다" 설명이 참으로 남는다.
- 하루 상한은 가, 서비스 전체 상한은 가(11:51 사용자 결정). 후보 1 원안(연달아 10건, 1분마다 1건)은 계정당 하루 약 1,450건이라 30분마다 1건으로 바꿨다.
- 공개 조건은 실제 곡이 나오는 것이다(11:35, (다)). 추천 곡은 AI 생성 음원의 일반 업로드로 채운다(11:47, B).
- `ResultTable`은 바꾸지 않는다.
- 동시 상한 설정은 `AiSearchProperties`가 아니라 새 `InstantSearchProperties`에 둔다(5.2).

## Consequences

- 좋아지는 것
  - 12-12 공개 조건의 마지막 서버 기능이 생긴다.
  - 두 경로가 같은 매핑 관문, AI 재시도, 응답 조립 규칙을 쓴다. 한 곳을 고치면 둘 다 바뀐다.
  - DB와 공개 계약 모양(02 §2.1 원소)이 그대로다.
- 나빠지는 것
  - `recommendation.result` 패키지가 즉시 추천 파일 5개만큼 커진다.
  - 응답을 만드는 입구가 둘(`of`, `shown`)이 된다. 원소 규칙은 private `item` 한 곳에 있다.
  - 메모리 장치는 서버 1대를 전제로 한다.

구현 PR에서 함께 고칠 문서:

1. 02: 즉시 추천 절(부록을 옮긴다), §0 범위 표의 행, §2.0 최상위 필드(즉시 추천 응답은 `recommendations`만), §2.3·§2.4의 즉시 추천 값, §7 테스트 기준 행.
2. identity_verification/00 38행: 허용 경로 이름을 `POST /api/v1/instant-recommendations`로 적는다. "결과 저장·곡 재생 방식은 NSU-122가 정한다"를 "저장하지 않는다(recommendation_generation/01), 재생은 NSU-87 때 정한다"로 바꾼다.
3. user_request_limit/00: 한도 표에 `| INSTANT_RECOMMENDATION | POST /api/v1/instant-recommendations(검색창 즉시 추천, NSU-122) | 10 | 30분마다 1 | 12 | REJECT |` 행을 더한다. 465행 문장을 "NSU-122는 `POST`라 커버리지가 요구하고, 새 상수 `INSTANT_RECOMMENDATION`을 쓴다"로 바꾼다.
4. runbook demo_deployment: 203행 상태, 14행의 "NSU-122 Todo", 경로를 막는 절차 한 줄(Rationale 4).
5. recommendation_generation/00(#321 머지 뒤): §11 NSU-122 행에 답을 적는다("`AiMusicSearch`를 열지 않고 같은 패키지의 `search`가 `rank()`를 쓴다, ADR 01").

지휘 세션에 알릴 것:

- NSU-129: runbook 204행(3단계 AI 음원 예외의 재결정)은 11:47 결정 B로 정해졌다. 12-12가 외부 공개이므로 "외부 접속 없음" 문구도 맞춰야 한다. 추천 곡이 AI 생성 음원이라는 안내를 시연 화면에 둘지 정해야 한다.
- NSU-126 스레드: 설계 리뷰 뒤 확정본을 알린다. 범위 밖 선택지 표시(B3, "준비 중" 비활성)는 design-nsu-159가 범위 확정 뒤 요청한다.
- NSU-90: 카드가 `recommendationId`·`isEventChanged` 없이도 그려져야 한다.
- 용어집 (CONTEXT): "검색창 즉시 추천" 항목을 제안한다. 행사 없이 음악 조건만으로 추천 곡 목록을 받는 기능이고, 추천 요청(등록된 행사 하나로 결과를 만드는 요청)과 다르다.

## Excluded

| 뺀 것 | 이유 |
|---|---|
| 결과 저장, 다시 보기, 이력, `recommendationId` | Rationale 2 |
| 재생 주소 | NSU-87 때 이 ADR의 후속으로 정한다 |
| 일정·지역·예산·공연 형태 선택 입력 | 그 조건이 필요하면 행사를 등록해 행사 기준 추천을 쓴다 |
| 하루 상한 장치, 서비스 전체 사용량 상한 | 사용자 결정(Rationale 3·4) |
| 서버 여러 대용 잠금 | 시연 서버는 1대다. PR-3 |
| 새 `ErrorCode` | Rationale 6. 기존 코드로 화면이 할 일이 모두 갈린다 |
| `excludedCount` | 저장한 결과가 없어 "빠진 곡"의 기준이 없다 |
| 페이지네이션 | 최대 100곡이다(02 §1) |
| 멱등 키 | 저장하지 않아 다시 보내도 새 검색일 뿐이다 |

## Reused

| 재사용 | 위치 | 쓰는 곳 |
|---|---|---|
| `rank()`(매핑 관문, AI 검색, 재시도, 다시 읽기) | #321 `Recommendations` | 검색 |
| 응답 원소 조립(`item`, `isShowable`, 신규 아티스트, Trust Profile) | #321 `RecommendationView` | 응답 |
| `RecommendationResponse.Item` | #321 | 응답 DTO |
| `readOnlySnapshot` | #321 `RecommendationViews` | 후보 판정, 응답 조립 |
| `MusicCatalog.activeCandidates()`·`facts()` | #321 | 후보, 현재 값 |
| `MusicConditions`, `MusicChoice.parse`·`parseAll`, `Keyphrase.of` | main `event.domain` | 요청 검증, 검색 문구 |
| `filterAccountAndCopyright` | main `EligibilityFilter` | 후보 판정 |
| `@UserRequestLimit`, `RequestBudget` | main `global.requestlimit` | 계정별 한도 |
| `BusinessException(ErrorCode, Long)`과 `Retry-After` 처리 | main `global.exception` | 같은 계정 `429` |
| `ConcurrentHashMap.newKeySet()`, `Semaphore` | JDK | 동시 장치 |

- 새로 만든 것: `InstantSearchGuard`. 레포에는 프로세스 안 동시 상한이 없다. NSU-88의 잠금 장치는 Redis를 쓰고, 머지 전이며, 범위가 행사 생성이다. JDK 타입 두 개로 만든다.
- `InstantSearchProperties`는 같은 패키지의 설정 record 패턴(`GenerationQuotaProperties`)을 따른다.

## Rejected Alternatives

| 안 | 버린 이유 |
|---|---|
| `GET` + 쿼리(후보 1) | 한도 누락을 테스트가 잡지 못하고, 의도하지 않은 호출이 생긴다(Rationale 1) |
| 새 표 2개, 하루 20회 저장 카운트, `recommendationId`(후보 2) | Rationale 2·3 |
| V20 결과 표 공유 | 제약 완화와 생명주기 혼합(Rationale 2) |
| `MusicRanker`·`ShownItems` 추출(후보 2) | 공개 표면만 는다 |
| `AiMusicSearch`를 패키지 밖에 열기 | 02 §2.1 조립 규칙이 두 패키지에 산다 |
| `musicId`만으로 재생 주소 발급(후보 1) | 소유권과 revision 근거가 없다 |
| ARTIST 허용 | SSOT가 조건을 고르는 주체를 EVENT_PARTNER로 적었다 |
| `SecurityConfig` URL 규칙으로 역할 검사 | 공유 파일을 고치고, 얻는 것은 깨진 JSON을 보낸 ARTIST의 `403`뿐이다 |
| 서비스 코드에서 역할 검사 | 그 `403`도 한도를 쓴다 |
| `RECOMMENDATION` 한도 공유 | 검색이 행사 추천 기회를 쓴다 |
| 연달아 10건, 1분마다 1건(후보 1 원안) | 계정당 하루 약 1,450건 |
| Redis 달력 하루 20회, DB 사용 기록 | Rationale 3, 사용자 결정 |
| 서비스 전체 하루 N회 | Rationale 4, 사용자 결정 |
| 같은 계정 진행 중에 새 `409` | Rationale 6 |
| NSU-88 Redis 잠금 공유 | Rationale 7 |
| `AiSearchProperties`에 상한 필드 추가 | #321 테스트 15곳이 바뀐다(5.2) |
| `ELIGIBILITY` 이유 빼기 | Rationale 5 |
| 미검증 매핑에 `200 []` | 검색 실패를 0건으로 감춘다(010, 02 §5) |
| enum 필드 DTO와 `@Valid` | 잘못된 코드가 한도를 쓰지 않는 Spring 표준 `400`이 된다 |

## 외부 공개 API 검토

해당 없음. 이 기능은 외부 데이터·서비스를 쓰지 않는다. AI 곡 검색은 팀의 AI 서버(내부 서버, 서버 협의 017)다. 그래서 `public-api-scout`를 실행하지 않았다.

---

## 부록: 02 계약 "8. 검색창 즉시 추천" 초안

> #321 머지 뒤 구현 PR에서 `docs/api/02_recommendation_trust_and_new_artist.md`의 새 §8로 옮긴다. 그때 §0 범위 표와 §7 테스트 기준에 행을 더한다(Consequences 1번). 아래 "§"는 02의 절 번호이고, "00 §"·"03 §"는 그 계약 문서의 절 번호다.
> 계약 검토: `api-and-interface-design`(2026-12-03). 반영 6건: `"genres": []`의 뜻, 철자가 틀린 키, `ProblemDetail` `400`·`415` 행, 스키마에 없는 필드와 `null`의 구분, 자동 재전송 금지, 화면의 요청 시간 한도.

### 8. 검색창 즉시 추천

행사를 등록하지 않고 음악 조건만으로 추천 곡 목록을 받는다(SSOT `AI-MATCH-050`). 행사 기준 추천과 같은 검색 문구(§1.0), AI 검색(§1.1~§1.2), 응답 원소(§2.1)를 쓴다. 결과는 저장하지 않는다.

#### 8.1 API

| 메서드 | 경로 | 호출자 | 성공 |
|---|---|---|---|
| `POST` | `/api/v1/instant-recommendations` | EVENT_PARTNER | `200 OK` |

- 요청마다 새로 검색한다. 결과를 저장하지 않아 다시 보기와 추천 ID가 없다.
- EVENT_PARTNER 프로필을 저장하지 않은 계정도 쓸 수 있다.
- 멱등 키를 받지 않는다. 다시 보내면 새 검색이고 계정별 한도 1건을 더 쓴다.

#### 8.2 요청 본문

```json
{ "eventType": "UNIVERSITY_FESTIVAL", "genres": ["ELECTRONIC", "POP"], "mood": "ENERGETIC" }
```

| 필드 | 타입 | 필수 | 값 |
|---|---|---|---|
| `eventType` | string | 아니요 | 행사 종류 코드(03 §3.3) |
| `genres` | string[] | 아니요 | 장르 코드 0~3개, 중복 불가 |
| `mood` | string | 아니요 | 분위기 코드 |
| `tempo` | string | 아니요 | 템포 코드 |
| `vocal` | string | 아니요 | 보컬 코드 |

- 고른 필드만 보낸다. 빼거나 `null`로 보낸 필드와 `"genres": []`는 고르지 않은 것이다.
- 하나 이상 골라야 한다. `eventType`의 `OTHER`(기타)는 검색 문구에서 빠지므로 고르지 않은 것으로 센다. 그래서 `OTHER`만 고른 본문과 `{}`는 `400 VALIDATION_ERROR`다.
- 코드는 03 §3.3과 대소문자까지 같아야 한다. 빈 문자열 `""`, 소문자, 앞뒤 공백이 있는 값, 목록에 없는 값, `genres`의 `null` 원소·4개 이상·중복은 `400 VALIDATION_ERROR`다.
- 모르는 필드는 무시한다(행사 등록과 같다). 철자가 틀린 키(예: `genre`)도 무시되어 그 조건 없이 검색한다. 그래서 남은 필드로 고른 것이 없으면 `400 VALIDATION_ERROR`다.
- JSON 문법이 깨졌거나 값을 필드 타입으로 바꿀 수 없으면(예: `"mood": ["CALM"]`) Spring 표준 `400`(`ProblemDetail`)이다. 03 §3.1의 역직렬화 규칙과 같다. 본문이 `application/json`이 아니면 Spring 표준 `415`다. 두 응답 모두 계정별 한도를 쓰지 않는다.

#### 8.3 응답

```json
{ "recommendations": [ { "rank": 1, "musicId": "…", "music": { … }, "artistId": "…", "artist": { … }, "isNewArtist": true, "availability": "AVAILABLE", "matching": { … }, "eligibility": { … }, "trustProfile": { … } } ] }
```

| 필드 | 설명 |
|---|---|
| `recommendations` | §2.1 원소의 배열. 0~100개, `rank` 오름차순 |

- 행사 기준 응답의 `recommendationId`·`createdAt`·`isEventChanged`·`excludedCount`는 없다. 값이 `null`인 것이 아니라 이 응답의 스키마에 없는 필드다(00 §3). 원소 안의 필드와 `null` 규칙은 §2.1 그대로다.
- 후보는 §1의 후보(삭제되지 않은 곡의 ACTIVE revision, AI 추천을 켠 아티스트의 곡) 가운데 계정·저작권 조건(§2.3)을 통과하고 아티스트 프로필이 있는 곡이다. 일정·지역·예산·공연 형태는 평가하지 않는다.
- 후보가 0곡이면 AI를 부르지 않고 `200 {"recommendations": []}`다. 음악 조건은 순위를 정하는 입력이고 탈락선이 아니므로, 조건을 바꿔도 같은 결과일 수 있다. 화면 안내는 "지금 추천할 수 있는 곡이 없습니다"다.
- `eligibility.passedConditions`는 늘 `["ACCOUNT_ACTIVE", "COPYRIGHT_SATISFIED"]`다.
- `matching.reasons`의 `MUSIC_SIMILARITY` 문장은 §2.4와 같다. `ELIGIBILITY` 문장은 "계정·저작권 조건을 통과했습니다. 행사 일정·지역·예산 조건은 확인하지 않았습니다."다.
- `matching.details`는 §2.2와 같다.
- `availability`는 늘 `AVAILABLE`이다. AI를 기다리는 동안 음원이 바뀌었거나 추천할 수 없게 된 곡은 응답을 만드는 같은 스냅숏에서 빼고 순위를 1부터 다시 매긴다. 클라이언트는 원소를 §2.1과 같이 읽고 `availability`의 다른 값도 처리한다(00 §3 "문서에 적힌 타입이 계약이다").
- 곡 재생 주소(§2.5)는 이 응답의 곡에 쓸 수 없다. 즉시 추천의 재생은 NSU-87 때 정한다.

#### 8.4 오류

| 상황 | 응답 |
|---|---|
| 로그인하지 않음 | `401`, `code: AUTHENTICATION_REQUIRED` |
| EVENT_PARTNER가 아님 | `403`, `code: ACCESS_DENIED` |
| 음악 조건이 §8.2 규칙에 맞지 않음 | `400`, `code: VALIDATION_ERROR` |
| JSON 문법 오류, 필드 타입으로 바꿀 수 없는 값(§8.2) | `400`. Spring 표준 `ProblemDetail`이라 `code`가 없다. 한도를 쓰지 않는다 |
| 본문이 `application/json`이 아님 | `415`. Spring 표준 `ProblemDetail`이다. 한도를 쓰지 않는다 |
| 계정별 요청 한도를 넘음(§8.5) | `429`, `code: TOO_MANY_REQUESTS`, `Retry-After` 헤더 |
| 계정별 요청 한도를 확인할 수 없음(Redis 접속 불가) | `503`, `code: RATE_LIMIT_UNAVAILABLE`. AI를 호출하지 않는다 |
| 같은 계정의 즉시 추천이 진행 중 | `429`, `code: TOO_MANY_REQUESTS`, `Retry-After: 1`. AI를 호출하지 않는다 |
| 서버 전체의 즉시 추천 동시 처리 수가 상한(설정값)에 닿음 | `503`, `code: RECOMMENDATION_UNAVAILABLE`. AI를 호출하지 않는다 |
| 검색 문구의 매핑이 검증되지 않음(§1.0의 기준) | `503`, `code: RECOMMENDATION_UNAVAILABLE`. AI를 호출하지 않는다 |
| AI 곡 검색이 재시도 뒤에도 실패, AI 응답이 계약을 어김, 다시 보내기 전에 보낸 곡이 바뀜(§5, §5.4) | `503`, `code: RECOMMENDATION_UNAVAILABLE` |
| AI 응답 대기 시간 초과, 전체 시간 한도 초과(§5.4) | `504`, `code: RECOMMENDATION_TIMEOUT` |
| Trust Profile 조합 실패 | `500 INTERNAL_SERVER_ERROR`. 저장하지 않으므로 다시 보내면 새 검색이다 |

- 검사 순서: 인증(`401`) → 본문 읽기(Spring 표준 `400`·`415`) → 역할(`403`) → 계정별 한도(`429`, `503 RATE_LIMIT_UNAVAILABLE`) → 음악 조건(`400 VALIDATION_ERROR`) → 같은 계정 진행 중(`429`) → 서버 전체 상한(`503`) → 후보 0곡(`200 []`) → 매핑 버전(`503`) → AI 검색(`503`, `504`).
- 시연 서버(`DEMO`)의 쓰기 차단(`403 DEMO_WRITE_NOT_ALLOWED`)은 이 경로를 막지 않는다(00 §8).
- `413`의 자리는 00 §12가 정한다.
- `503`·`504`의 `message`는 §5와 같이 `ErrorCode`의 고정 문구다. AI 서버의 오류 원문을 넣지 않는다.
- `503`·`504`에는 `Retry-After`가 없다. 화면은 `429`·`503`·`504`를 자동으로 다시 보내지 않는다. 사용자가 다시 누를 때만 보내고, 그 요청도 한도 1건을 쓴다.

#### 8.5 계정별 요청 한도

| 한도 | 연달아 | 그 뒤 | 어떤 1시간에도 | Redis에 접속할 수 없을 때 |
|---|---|---|---|---|
| `INSTANT_RECOMMENDATION` | 10건 | 30분마다 1건 | 12건 이하 | 막는다(`503 RATE_LIMIT_UNAVAILABLE`) |

- 행사 기준 추천의 `RECOMMENDATION`(§5.3)과 따로 센다. 생성 잠금(§5.1)과 생성 횟수 제한(§5.2)은 즉시 추천에 걸지 않는다.
- 세는 시점은 모든 API와 같다(00 §8). 역할 검사를 통과한 요청은 응답과 관계없이 1건을 쓴다. 이 한도의 `429`·`503`, 본문을 읽지 못한 `400`·`415`, `401`·`403`은 세지 않는다. 예외: Redis에 한도 명령을 보낸 뒤 응답 기한을 넘겨 받은 `503 RATE_LIMIT_UNAVAILABLE`은 Redis에서 1건이 빠졌을 수 있다. AI는 부르지 않는다.
- 같은 계정의 즉시 추천은 동시에 1건만 처리한다. 화면은 응답이 올 때까지 검색 버튼을 잠근다.
- 화면은 `Retry-After`로 다시 보낼 수 있는 시각만 안내한다. 값의 크기로 한도 종류를 추측하지 않는다.
- 응답까지 30초 넘게 걸릴 수 있다. AI 전체 시간 한도(§5.4)는 AI에 처음 보낸 때부터 세고, 후보 조회와 응답 조립 시간은 따로 든다. 화면의 요청 시간 한도는 이보다 넉넉히(예: 60초) 둔다.
- 화면이 먼저 끊어도 서버는 그 검색을 끝까지 처리하고, 한도 1건도 이미 썼다. 그 검색이 끝나기 전에 다시 보내면 같은 계정 진행 중이라 `429`(`Retry-After: 1`)다.

#### 8.6 테스트 기준 (§7에 더할 행)

| 검증 | 기대 결과 |
|---|---|
| 고른 필드만 보냄 | `200`. 최상위 키는 `recommendations` 하나이고 원소 키는 §2.1과 같다 |
| `{}`, `OTHER`만, `"genres": []`만 | `400 VALIDATION_ERROR`, 한도 1건을 쓴다 |
| 빈 문자열, 소문자, 목록에 없는 코드, 장르 4개·중복·`null` 원소 | `400 VALIDATION_ERROR` |
| JSON 문법 오류, `"mood": ["CALM"]` | Spring 표준 `400`, 한도를 쓰지 않는다 |
| ARTIST | `403 ACCESS_DENIED`, 한도를 쓰지 않는다 |
| 후보 0곡 | AI 호출 없이 `200 []` |
| 매핑 미검증 | AI 호출 없이 `503 RECOMMENDATION_UNAVAILABLE` |
| `passedConditions`와 `ELIGIBILITY` 문장 | `[ACCOUNT_ACTIVE, COPYRIGHT_SATISFIED]`와 §8.3의 문장 |
| 11번째 요청 | `429`, `Retry-After` 1800 이하 |
| Redis 접속 불가 | `503 RATE_LIMIT_UNAVAILABLE`, AI 호출 없음 |
| 같은 계정의 동시 두 요청 | 하나는 `200`, 하나는 `429`(`Retry-After: 1`), AI 호출 1번 |
| 서버 전체 상한 | `503 RECOMMENDATION_UNAVAILABLE`, AI 호출 없음 |
| 저장 | 추천 결과 표에 행이 생기지 않는다. 행사 기준 추천의 하루 5회에 들지 않는다 |

# ADR: 추천 생성 — AI 곡 검색 연동, 결과 저장, 응답 조립 (NSU-63 PR-A)

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-02** (김동엽, NSU-63 설계 세션 design-nsu-63)
- 요구사항: SSOT 최종 승인 v1.17.1(현재 리비전 v1.28 초안) `AI-MATCH-050`·`AI-MATCH-051`·`AI-MATCH-053`·`AI-MATCH-054`, `AI-031`, `SEC-118`. 탈퇴와의 관계는 `AUTH-162`(v1.25 초안, 정책은 2026-11-27 Slack Human Confirm)
- 관련
  - 이슈: [NSU-63](https://linear.app/nsu-capstone/issue/NSU-63)(GitHub #68). 뒤에 붙는 이슈: NSU-86(다시 보기), NSU-87(재생 주소), NSU-88(동시 생성 잠금), NSU-89(곡 업로드), NSU-97(삭제한 행사 보관), NSU-103(AI Sample 교체·삭제), NSU-122(검색창 즉시 추천), NSU-129(시연 준비), NSU-155(DB 문장 시간 상한), NSU-159(검색 문구 매핑 AI 검증), NSU-167(회원 탈퇴)
  - 계약: [02 추천 응답](../../api/02_recommendation_trust_and_new_artist.md), [00 공통 규칙](../../api/00_conventions.md) §8, [03 행사](../../api/03_events.md) §5.7·§8
  - 서버 협의(Linear P-NSU-3): [010 AI 곡 검색 실패·시간 초과 시 추천 API 응답](https://linear.app/nsu-capstone/document/010-ai-곡-검색-실패시간-초과-시-추천-api-응답-46a63dece138), [015 audioRevision 타입·이름·증가 규칙과 musicId 타입](https://linear.app/nsu-capstone/document/015-audiorevision-%ED%83%80%EC%9E%85%EC%9D%B4%EB%A6%84%EC%A6%9D%EA%B0%80-%EA%B7%9C%EC%B9%99%EA%B3%BC-musicid-%ED%83%80%EC%9E%85-75e01dadc3f4), [017 AI Recommend Server 요청·응답 계약](https://linear.app/nsu-capstone/document/017-spring-canonical-검색-입력-기반-ai-recommend-server-요청응답-계약-f96a57425124)(Accepted 2026-11-10, 2026-12-01 확정 추가)
  - ADR: [recommendation_eligibility/00](../recommendation_eligibility/00_eligibility_rules.md), [recommendation_search_input/00](../recommendation_search_input/00_canonical_keyphrase.md), [logging/00](../logging/00_structured_logs_and_request_id.md)·[01](../logging/01_server_error_exception_log.md), [music_upload/04](../music_upload/04_music_upload_write_path.md)(NSU-89 브랜치, 머지 전, Proposed), [user_request_limit/00](../user_request_limit/00_per_account_request_limits.md), [authentication/02](../authentication/02_account_withdrawal.md), [event_management/05](../event_management/05_event_music_conditions.md)

---

## 1. 결정 요약

**추천 생성은 `recommendation.result` 패키지 하나가 HTTP 뒤에서 끝낸다. 트랜잭션 없이 행사 snapshot → 후보 수집 → Eligibility → 매핑 관문 → AI 곡 검색(최대 2번 전송)을 거치고, 짧은 저장 트랜잭션 하나로 결과를 남긴 뒤, 커밋한 결과에 현재 값을 더해 응답한다.**

| # | 항목 | 결정 | 근거 |
|---|---|---|---|
| 1 | 범위 | PR-A는 `POST /api/v1/events/{eventId}/recommendations`(201) 하나를 만든다. 후보 수집, AI 곡 검색, 응답 검사, 저장, 응답 조립이다. Audio 등록(PR-B)과 NSU-86·87·88은 붙는 자리만 둔다(§11) | 접수 Q1 = A(지휘 세션, 2026-12-02), 02 §0.1 |
| 2 | 모듈 경계 | `com.nsu.capstone.recommendation.result` 한 패키지, public 타입 0개. 진입점은 `Recommendations.generate(eventId, callerId)` 하나다. NSU-86·87은 같은 클래스에 메서드를 하나씩 더한다 | architect 합성(교차 심판 Codex), §3 |
| 3 | 경로와 검사 순서 | `@PreAuthorize`를 달지 않는다. `404`·`403`·`409`는 행사 snapshot이 판정한다. `eventId`는 문자열로 받아 소문자 UUID만 받는다(`400 INVALID_EVENT_ID`) | 02 §5(ARTIST도 PUBLIC `403`·PRIVATE `404`), 00 §8, `EventController`의 PUT·DELETE 선례 |
| 4 | 계정별 요청 한도 | 새 한도 `RECOMMENDATION`: 연달아 5건, 3분마다 1건, 어떤 1시간에도 25건. Redis를 쓸 수 없으면 `REJECT`(`503 RATE_LIMIT_UNAVAILABLE`). 생성 횟수(02 §5.2, 이 PR)보다 먼저 본다 | user_request_limit/00 Decision("`REJECT`: 요청마다 외부 비용이 들거나 어차피 Redis가 필요한 요청"), 같은 ADR "구현 범위와 순서"의 추천 생성 줄, §5 |
| 5 | 흐름과 트랜잭션 | 바깥 트랜잭션이 없다. AI는 트랜잭션 밖에서 요청 스레드로 부른다. 저장만 `TransactionTemplate` 하나(첫 문장 `SET LOCAL lock_timeout = '3s'`)이고, 응답 조립은 커밋 뒤다 | `EligibilityFilter` Javadoc, `EventRowLockIntegrationTest`, `EventRegistrationService` 선례, §4 |
| 6 | 매핑 미검증 | Eligibility를 통과한 곡이 있을 때만 관문을 본다. 미검증이면 AI를 부르지 않고 `503 RECOMMENDATION_UNAVAILABLE`이다. 저장하지 않고 횟수에 넣지 않으며 `WARN` 한 줄을 남긴다. 통과 0곡이면 매핑과 관계없이 `201 []`을 저장한다 | recommendation_search_input/00 결정 6, 02 §1.0·§5, 010, §6 |
| 7 | AI client | `RestClient.builder()`를 직접 쓰고 `JdkClientHttpRequestFactory`와 `RequestIdInterceptor`만 붙인다. 주소는 환경변수 `RECOMMENDATION_AI_BASE_URL`(기본값 없음)이고, timeout은 임시 설정값(`shortcut:`)이다 | logging/00 Decision 10, NSU-161 선례, 010 Contract, §7 |
| 8 | 재시도 | 최대 1회다. 오류 본문의 `retryable`이 1차 기준이다. 첫 전송부터 재는 전체 마감 하나 안에서만 다시 보낸다. 읽기 timeout은 다시 보내지 않고 `504`다 | 010(최대 1회, `retryable` 1차 기준, 전체 마감), §7.2(읽기 timeout·연결 실패·본문 없는 `502`·`504`는 010에 없어 Spring이 정했다) |
| 9 | AI 응답 검사 | `Ranking.fromAi`가 8단계로 검사한다. 하나라도 어기면 `503`이다 | 02 §1.2, 017 2026-12-01 확정 2·3·4, §8 |
| 10 | 저장 | 머리 표 `recommendation_results`와 곡 행 표 `recommendation_result_items`. `created_at`은 저장 트랜잭션 안의 `Clock` 값이다. 템포 비교 칸과 `details` 칸은 만들지 않는다 | 02 §4.1, §9 |
| 11 | 실패·저장·횟수 | snapshot 거절, 매핑 미검증, AI `503`·`504`, 저장 잠금 대기 초과는 저장하지 않는다. 생성 중 행사 삭제는 저장 뒤 `404`, Trust Profile 조합 실패는 저장 뒤 `500`이다. 같은 행사 1분·하루 5회(02 §5.2)는 이 PR이 DB로 검사한다(AI 전 검사 + 저장 트랜잭션 재확인). NSU-88은 Redis 생성 잠금만 더한다 | 02 §5·§5.2, 03 §8.4, §10, 설계 리뷰 1회차 |
| 12 | 응답 조립 | 생성과 다시 보기가 같은 조립(`RecommendationViews.assemble`)을 쓴다. 현재 ACTIVE revision이 없는 곡은 뺀다. `matching.details`는 PR-A에서 늘 `{}`다 | 02 §2.2·§4.1·§4.2, §10.2 |
| 13 | 곡 표 읽기 | 곡 표 SQL은 `JdbcMusicCatalog` 한 파일에만 둔다. `AI_RECOMMENDATION_ENABLED` 조건은 그 값을 저장하는 NSU-201(Q2 = A, 2026-12-02 사용자 결정)가 머지될 때까지 fail-closed다. 그동안 모든 생성은 `201 []`이다 | music_upload/04 §1·§12, SSOT `AI-031`, §9.3 |
| 14 | 보관과 탈퇴 | 결과를 지우지 않는다. FK에 `ON DELETE`를 두지 않는다. 행사를 완전히 지우는 이슈는 그 행사의 결과 행을 먼저 지우고, 곡 하나를 완전히 지우는 이슈는 그 곡의 결과 곡 행만 다룬다(§11). 결과 표에는 자유 입력 칸을 두지 않는다 | authentication/02 D2·D3·D8, SSOT `AUTH-162` 6, 02 §4.2, §12 |
| 15 | 마이그레이션 | 새 파일 하나(`V<next>`). 번호는 쓰기 전에 지휘 세션에 알린다. 파일 첫 문장은 `SET LOCAL lock_timeout = '3s'`다 | NSU-155 마이그레이션 규칙(2026-12-02 공지), §9 |
| 16 | 공유 파일 | `ErrorCode`, `backend/.env.example`, 테스트 공통 설정 `TestcontainersConfiguration`(모두 강석윤 작성)을 고친다. PR 특이사항이다 | §14 |

## 2. 사용 예시 (호출자 시점)

### 2.1 이 모듈의 README

> **추천 결과 모듈 `com.nsu.capstone.recommendation.result`**
>
> 이 패키지에는 public 타입이 없다. 바깥에 여는 것은 HTTP 경로뿐이다.
>
> | 경로 | 이슈 |
> |---|---|
> | `POST /api/v1/events/{eventId}/recommendations` → `201` | NSU-63 PR-A |
> | `GET /api/v1/events/{eventId}/recommendations/latest` → `200` | NSU-86 (같은 패키지에 메서드 하나 추가) |
> | `GET .../recommendations/{recommendationId}/music/{musicId}/audio-url` → `200` | NSU-87 (같은 패키지에 메서드 하나 추가) |
>
> 추천을 만들고, 저장하고, 보여 주는 일은 모두 이 패키지 안에서 끝난다. AI 서버의 경로·필드 이름, 곡 표 컬럼, 결과 표 컬럼은 이 패키지 밖에서 보이지 않는다.
>
> 이 패키지가 쓰는 바깥 창구는 `EventRecommendationInputService`(행사), `EligibilityFilter`(Eligibility), `TrustProfileQueryService`(Trust Profile), `ArtistProfiles`(활동명, 프로필 존재)다. 곡 표는 SQL로 직접 읽으며, 그 SQL은 `JdbcMusicCatalog` 한 파일에만 있다(music_upload/04 §12).

### 2.2 호출 지점 1: 컨트롤러 (PR-A)

```java
// package-private 클래스다. 핸들러 메서드는 public이다. 요청 한도 advice(MethodInterceptor)가 CGLIB 프록시로 가로챈다.
@RestController
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class RecommendationController {

    // EventController와 같은 규칙이다. 그 상수는 private이라 여기 따로 둔다.
    private static final Pattern LOWERCASE_UUID =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private final Recommendations recommendations;

    @PostMapping("/api/v1/events/{eventId}/recommendations")
    @UserRequestLimit(RequestBudget.RECOMMENDATION)   // @PreAuthorize 없음: 역할·소유자는 snapshot이 판정한다
    @ResponseStatus(HttpStatus.CREATED)
    public RecommendationResponse generate(@AuthenticationPrincipal Jwt jwt, @PathVariable String eventId) {
        return RecommendationResponse.of(recommendations.generate(eventId(eventId), userId(jwt)));
    }
}
```

컨트롤러가 아는 것은 `Recommendations.generate(eventId, callerId)` 하나와 응답 변환 하나다. 재시도, 응답 검사, 저장 순서, 매핑 검증, 곡 재확인은 모른다. 실패는 모두 `BusinessException`으로 올라오고 `GlobalExceptionHandler`가 `{code, message}`로 바꾼다. OpenAPI에는 `400`·`403`·`404`·`409`·`503`·`504`를 `@ApiResponse`로 적는다. `429`와 `503 RATE_LIMIT_UNAVAILABLE`은 요청 한도 customizer가 붙인다(00 §8).

### 2.3 호출 지점 2: NSU-86이 붙이는 다시 보기

```java
// Recommendations에 메서드 하나를 더한다. 조립은 generate와 같은 views.assemble이다.
RecommendationView latest(UUID eventId, UUID callerId) {
    eventInputs.checkViewRecommendation(eventId, callerId);          // NSU-86: 취소·시작한 행사도 허용하는 접근 검사
    StoredResult saved = results.findLatest(eventId)                 // (event_id, created_at DESC, id DESC) 인덱스 1행
            .orElseThrow(() -> new BusinessException(ErrorCode.RECOMMENDATION_NOT_FOUND));
    return views.assemble(saved, callerId);
}
```

### 2.4 호출 지점 3: 생성 횟수(이 PR)와 NSU-88이 붙이는 잠금

```java
RecommendationView generate(UUID eventId, UUID callerId) {
    EventSnapshot snapshot = eventInputs.snapshotForRecommendation(eventId, callerId);   // 404·403·409
    // NSU-88 자리 1: try (GenerationLock lock = locks.acquire(callerId)) {   // 409 IN_PROGRESS, Redis 장애 503
    quota.check(callerId, eventId);   // 이 PR: 같은 행사 1분·하루 5회, 429, AI를 부르기 전
    ...
    StoredResult saved = save(draft);
    // NSU-88: }  ← 저장 커밋 뒤에 잠금을 푼다(02 §5.1)
    return views.assemble(saved, callerId);
}

// save()의 저장 트랜잭션 첫머리
quota.recheckInTransaction(callerId, eventId);   // 이 PR: advisory xact lock + 1분·5회 재확인, 넘으면 429(저장 안 함)
```

### 2.5 테스트에서의 사용

```java
// 통합 테스트: 실제 HTTP 경로, AI는 127.0.0.1의 JDK HttpServer 가짜(FakePortOneServer 방식)
when(mappingGate.admit(any())).thenAnswer(...);                     // @MockitoSpyBean: 테스트에서만 SearchQuery를 연다
fakeAi.respond(200, rankingOf(song1, 91.2, song2, 80.0));
mockMvc.perform(post("/api/v1/events/{id}/recommendations", eventId).with(partner(ownerId)))
       .andExpect(status().isCreated())
       .andExpect(jsonPath("$.recommendations[0].rank").value(1))
       .andExpect(jsonPath("$.recommendations[0].matching.musicSimilarity").value(91));
assertThat(fakeAi.requestCount()).isEqualTo(1);
```

## 3. 모듈 지도와 타입

### 3.1 모듈 지도

`com.nsu.capstone.recommendation.result` 한 패키지다. public 타입은 0개다. 주요 파일은 아래와 같다(테스트 제외).

| 파일 | 하는 일 | 숨기는 것 |
|---|---|---|
| `RecommendationController` | 경로, `eventId` 형식 검사, 요청 한도 표시, DTO 변환 | — |
| `RecommendationResponse` | 응답 JSON 모양(02 §2). 유사도 반올림, `+09:00` 시각, `matching.details` | 도메인 → wire 변환 |
| `Recommendations` | **유일한 진입점.** `generate`(PR-A), `latest`(NSU-86), `audioUrl`(NSU-87). 트랜잭션 경계가 이 파일에 보인다 | 단계 순서, 매핑 관문 위치, 저장 순서 |
| `MappingGate` | `Keyphrase` → `Optional<SearchQuery>`. 미검증이면 `WARN` | 매핑 검증 규칙 |
| `AiMusicSearch` | AI `POST /internal/v1/recommendations/search`(017). 마감, 전송 1+1, `503`·`504` 분류, 로그, wire record | 017 wire 타입, 010 재시도 표, timeout 분류 |
| `AiSearchProperties` | `@ConfigurationProperties("recommendation.ai")` record, compact constructor 검증 | 설정값 |
| `RecommendationAiConfig` | `@PropertySource` + `@EnableConfigurationProperties`(`IdentityVerificationConfig`와 같은 방식) | 설정 파일 위치 |
| `Ranking`(+`RankedMusic`, `MusicRevision`) | 02 §1.2 검사, 호출 중 바뀐 곡 빼기 | 검사 표 |
| `MusicCatalog` / `JdbcMusicCatalog` | 곡 표 읽기 메서드 2개. **곡 표 컬럼은 이 파일에만** 있다 | NSU-89 컬럼, ACTIVE·삭제·AI 추천 켜짐 조건 |
| `ResultTable` | 결과 표 쓰기·읽기(`JdbcClient`) | 결과 표 컬럼, 배열 |
| `RecommendationView`(+`ReasonTemplates`) | 순수 함수: 저장 결과 + 현재 값 → 응답 도메인. 빼기, `availability`, `excludedCount`, `isEventChanged`, 추천 이유 | 02 §2.4·§4 규칙 |
| `RecommendationViews` | 응답에 필요한 현재 값을 읽어(5번) `RecommendationView.of`에 넘긴다 | 현재 값 출처 |

호출 사슬은 `RecommendationController` → `Recommendations` → (`AiMusicSearch` | `JdbcMusicCatalog` | `ResultTable` | `RecommendationViews`)다. 흐름을 따라가는 데 파일 3개면 된다.

### 3.2 타입 스케치

모두 package-private이고 불변이다. 아래 Java는 스케치이며 컴파일하지 않았다.

```java
/** 서버 사이의 곡 식별 쌍(서버 협의 015, 017 2026-12-01 확정 1). */
record MusicRevision(UUID musicId, long audioRevision) {
    MusicRevision {
        Objects.requireNonNull(musicId, "musicId");
        if (audioRevision < 1) throw new IllegalArgumentException("audioRevision은 1 이상이어야 한다: " + audioRevision);
    }
}

/**
 * AI에 보내도 되는 검색 문구. 생성자는 MappingGate만 부른다(같은 패키지 안의 약속을 소스 스캔 테스트로 강제한다, G9).
 * 이 타입이 AiMusicSearch.search의 인자라서, 관문을 거치지 않고 AI를 부르는 코드는 SearchQuery를 얻을 수 없다.
 */
record SearchQuery(String text, int mappingVersion) { }

/** AI가 준 한 곡. EligibleMusic을 그대로 들어 artistId·passedConditions를 함께 둔다. */
record RankedMusic(EligibleMusic music, double similarity) {
    MusicRevision revision() { return new MusicRevision(music.musicId(), music.audioRevision()); }
}

/** 02 §1.2 검사를 통과한 AI 순위. 리스트 순서가 rank다(rank = index + 1). */
final class Ranking {
    static Ranking empty() { ... }                                    // AI를 부르지 않은 결과: resultVersion null, 곡 0
    static Ranking fromAi(List<EligibleMusic> sent, AiMusicSearch.WireResponse wire, int resultLimit) { ... }   // §8, 위반이면 예외(→ 503)
    Ranking retainActive(Map<UUID, MusicFacts> current) { ... }       // 순서를 지킨 채 뺀다(G6)
    String resultVersion() { ... }
    List<RankedMusic> entries() { ... }
    Set<UUID> musicIds() { ... }
}

/** 저장할 값 전부(02 §4.1). 모두 같은 snapshot에서 나왔다. created_at은 저장 트랜잭션이 정한다(G1). */
record ResultDraft(UUID id, UUID eventId, UUID requestedBy, MusicConditions conditions,
                   String keyphrase, int mappingVersion, EventFingerprint fingerprint, Ranking ranking) {
    ResultDraft withRanking(Ranking kept) { ... }
}

/** 커밋된 결과. NSU-86·87도 이 타입으로 읽는다. */
record StoredResult(UUID id, UUID eventId, Instant createdAt, MusicConditions conditions,
                    EventFingerprint fingerprint, int fingerprintVersion, List<StoredItem> items) { }
record StoredItem(int rank, MusicRevision revision, double similarity, List<EligibilityCondition> passedConditions) { }

/** 응답 도메인. 반올림 전 double, Instant, enum을 든다. JSON 모양은 RecommendationResponse가 만든다. */
record RecommendationView(UUID recommendationId, Instant createdAt, boolean eventChanged,
                          int excludedCount, List<Item> items) {
    record Item(int rank, UUID musicId, String title, UUID artistId, String artistName,
                boolean newArtist, Availability availability, double similarity,
                List<Reason> reasons, List<EligibilityCondition> passedConditions, TrustProfile trustProfile) { }
    enum Availability { AVAILABLE, MUSIC_REVISED }

    /** 순수 함수(§10.2). 남은 곡의 TrustProfile이 없으면 IllegalStateException(→ 500). */
    static RecommendationView of(StoredResult saved, CurrentFacts now) { ... }
}

/** 응답 시점의 현재 값. RecommendationViews가 5번 읽어 채운다. */
record CurrentFacts(EventFingerprint eventFingerprint, Map<UUID, MusicFacts> music,
                    Set<UUID> accountAndCopyrightPassed, Map<UUID, SavedArtistProfile> profiles,
                    Map<UUID, TrustProfile> trust, Instant now) { }

/** 곡 표를 읽는 유일한 창구. 구현은 JdbcMusicCatalog 하나다. */
interface MusicCatalog {
    /** 삭제하지 않은 곡의 ACTIVE revision 하나씩, AI 추천 켜짐 아티스트의 곡만. 자르지 않는다(02 §1). */
    List<MusicCandidate> activeCandidates();
    /** 주어진 곡의 지금 상태. 행이 없는 곡은 키가 없다. 빈 입력이면 SQL 없이 빈 Map. */
    Map<UUID, MusicFacts> facts(Collection<UUID> musicIds);
}

record MusicFacts(UUID musicId, UUID artistId, String title, boolean deleted, OptionalLong activeRevision,
                  RightsBasis rightsBasis, boolean suspended, boolean artistRecommendationEnabled,
                  Instant artistActivatedAt /* users.created_at, 02 §3 활성화일 */) { }
```

### 3.3 접근 패턴

| 접근 | 경로 | 구조가 버티나 |
|---|---|---|
| 생성: 후보 → 필터 → AI → 검사 | `List<MusicCandidate>` → `List<EligibleMusic>` → `Ranking.fromAi(sent, wire)` | 보낸 쌍 검사는 `musicId` 키 Map 하나로 끝난다. 보내기 전에 `musicId` 중복을 막아(G2) 키가 유일하다 |
| 생성: 저장 직전 재확인 | `catalog.facts(ranking.musicIds())` → `ranking.retainActive(facts)` | SQL 1번, 리스트 한 번 훑기 |
| 응답(생성·다시 보기 공통) | `StoredResult` + 현재 값 읽기 5번 → 순수 함수 | 읽기 횟수가 곡 수·아티스트 수와 무관하다 |
| NSU-86 최신 결과 | `(event_id, created_at DESC, id DESC)` 인덱스 1행 → 곡 행 | 같은 시각 두 결과도 같은 최신을 고른다(G1) |
| NSU-87 `(resultId, musicId)` | `UNIQUE (result_id, music_id)` | 인덱스로 바로 |
| 하루 횟수·1분 간격(이 PR) | `(requested_by, created_at)`, `(event_id, created_at DESC, id DESC)` | 인덱스로 바로. Redis 카운터 없음(02 §5.2) |

## 4. 흐름과 트랜잭션

**바깥 트랜잭션은 없다. DB 연결은 단계마다 짧게 빌려 쓰고, AI를 기다리는 동안에는 하나도 잡지 않는다. 결과는 저장 트랜잭션 하나로 한꺼번에 커밋한다.**

### 4.1 단계

`02 §1` 열은 이 ADR과 함께 고친 계약 02 §1의 단계 번호다.

| 순서 | 02 §1 | 하는 일 | 트랜잭션·DB 연결 | 실패하면 |
|---|---|---|---|---|
| 1 | 0 | `eventInputs.snapshotForRecommendation(eventId, callerId)`: 등록자 확인, 행사 상태, Eligibility 입력, 음악 조건, 지문을 한 번에 읽는다 | 읽기 전용 트랜잭션 하나(기존 코드). 행 잠금을 걸지도 기다리지도 않는다 | `404`·`403`·`409` |
| — | — | NSU-88 자리 1: 사용자 잠금 | Redis | `409 RECOMMENDATION_IN_PROGRESS`, `503 RECOMMENDATION_UNAVAILABLE` |
| — | — | `quota.check`: 같은 행사 1분·하루 5회(02 §5.2) | autocommit 읽기 한 번(인덱스) | `429` + `Retry-After` |
| 2 | 1 | `catalog.activeCandidates()` | 2·3번을 읽기 전용 `REPEATABLE READ` 트랜잭션 하나로 읽는다(수집 스냅숏). 4번 전에 닫는다 | — |
| 3 | 1 | `eligibility.filter(snapshot.eligibility(), candidates)` | 기존 코드. 창구마다 조회 한 번. 2번과 같은 스냅숏이다 | — |
| 4 | 1 | 통과 0곡이면 5~7을 건너뛰고 `Ranking.empty()`를 저장한다(AI를 부르지 않는다) | — | — |
| 5 | 2 | 통과한 곡의 `musicId` 중복 검사(G2) | — | `500`(곡 읽기 결함) |
| 6 | 2 | `mappingGate.admit(Keyphrase.of(snapshot.conditions()))` | — | `503`(매핑 미검증, §6) |
| 7 | 2·3 | `aiSearch.search(query, eligible)` → `Ranking.fromAi` | **트랜잭션·DB 연결 없음** | `503`·`504`(§7·§8) |
| 8 | 4 | 저장 트랜잭션(§4.2). 호출 중 바뀐 곡 빼기(02 §1.2)도 여기서 한다 | `TransactionTemplate` 하나 | `503`(잠금 대기 3초 초과), `429`(횟수 재확인), 저장 뒤 `404`(저장 시점에 행사가 삭제됨) |
| — | — | NSU-88: 커밋 뒤 사용자 잠금 해제 | — | — |
| 9 | 5 | `views.assemble(saved, callerId)`: 현재 값을 읽어 응답을 만든다(§10.2) | 읽기 전용 `REPEATABLE READ` 트랜잭션 하나에서 읽기 5번 | `500`(Trust Profile) |

- 1번은 잠금(NSU-88 자리 1)보다 먼저다. 02 §5는 "권한과 행사 상태는 AI 호출과 잠금보다 먼저 검사한다"고 정했다(03 §8.1).
- 3번은 `EligibilityFilter` Javadoc의 "AI 호출과 같은 DB 트랜잭션 안에서 부르지 않는다"를 지킨다. 수집 스냅숏 트랜잭션은 AI 호출 전에 닫으므로 이 규칙과 맞는다.

### 4.2 저장 트랜잭션

1. `SET LOCAL lock_timeout = '3s'`: 이 트랜잭션 안에서만 걸린다. NSU-155 규칙(`SET LOCAL`만, 5초 이하)을 따른다. `set_config('lock_timeout', …)`은 쓰지 않는다. #316(NSU-155)의 `DatabaseTimeoutRules`가 그 호출을 정해진 파일에만 허용하기 때문이다(impl-nsu-63, 2026-12-03).
2. 횟수 재확인(이 PR): 같은 사용자의 advisory xact lock을 잡고 1분·5회를 다시 센다. 넘으면 `429`이고 저장하지 않는다(03 §8.4: 행사가 취소·삭제됐어도 이 응답이 먼저다). 이 잠금 대기에도 3초가 걸린다.
3. 재확인(G6): `catalog.facts(ranking.musicIds())`를 한 번 읽고 `ranking.retainActive(facts)`로 삭제됐거나 현재 ACTIVE revision이 보낸 것과 다른 곡을 뺀다. 순서를 지킨 채 rank를 다시 매긴다(02 §1.2). 02 §1.2의 "호출 중 바뀐 곡"은 이 읽기 기준이다.
4. `created_at = clock.instant()`(G1). AI 대기 시간이 1분 간격 계산에 섞이지 않는다.
5. 머리 1행과 곡 행을 INSERT한다.
6. 같은 트랜잭션에서 `currentFingerprint(eventId, callerId)`로 행사의 삭제 여부를 한 번 읽는다(`EventAccess.load(…, VIEW)`, 잠금 없음). 삭제됐으면 커밋한 뒤 `404 EVENT_NOT_FOUND`다. 02 §1과 03 §8.4의 "저장 시점의 행사 상태"는 이 읽기다. 커밋 뒤에 행사가 삭제되면 생성 응답은 `201`이다.
7. 커밋한다. `55P03`(잠금 대기 초과)이면 `503 RECOMMENDATION_UNAVAILABLE`이고 저장하지 않는다.

- 격리 수준: 저장 트랜잭션은 `READ COMMITTED`를 명시한다(`TransactionTemplate.setIsolationLevel`). DB나 연결의 기본 격리 수준이 `REPEATABLE READ`면, 2번의 advisory lock을 기다리는 문장이 대기 전에 스냅숏을 잡는다. 그러면 잠금을 얻은 뒤에도 앞 요청이 커밋한 결과를 세지 못해, 오늘 4건에서 동시에 들어온 두 요청이 모두 저장된다(6건). 테스트는 기본 격리 수준을 `REPEATABLE READ`로 바꾼 DB에서 결과가 5건에서 멈추고 뒤 요청이 `429`인지 본다(강석윤 님 PR 리뷰, 2026-12-03).
- 행사 상태는 다시 검사하지 않는다. 03 §8.4는 "결과는 저장하고, 응답만 저장 시점의 행사 상태에 맞춘다"고 정했다. 결과를 버리면 생성 중 삭제를 되풀이해 하루 5회를 피할 수 있기 때문이다.
- 3번의 읽기 뒤 커밋 전에 바뀐 곡은 저장 행에 옛 revision으로 남는다. 잠금 없는 `READ COMMITTED`에서 완전한 원자성은 없고, 곡 쪽 잠금에 참여하면 업로드와 추천이 서로 기다린다. 이 경우는 응답 조립의 제외·`MUSIC_REVISED` 규칙(02 §4.2)이 처리한다(교차 심판 지적, G6).
- 생성 중 아티스트가 정지되거나 AI 추천을 끈 곡은 저장에서 빼지 않는다. 응답 조립에서 빠지고 `excludedCount`에 든다(02 §7).

### 4.3 잠금

저장 INSERT의 FK 검사는 참조 행(`events`, `users`, 곡 표)에 `FOR KEY SHARE`를 건다.

| 상대 | 상대가 거는 잠금 | 저장 INSERT와 |
|---|---|---|
| 행사 수정·취소 | `PESSIMISTIC_WRITE`. Hibernate 7.4.5에서 PostgreSQL `FOR NO KEY UPDATE`다 | 충돌하지 않는다 |
| 행사 소프트 삭제 | 키 칸을 바꾸지 않는 UPDATE(`FOR NO KEY UPDATE`) | 충돌하지 않는다 |
| 곡 업로드(NSU-89) | `users ... FOR SHARE` | 충돌하지 않는다 |
| 횟수 재확인 | advisory xact lock | 같은 사용자끼리만 줄을 선다. 3초 상한 |
| 참조 행 DELETE, 유일 제약이 걸린 칸을 바꾸는 UPDATE(예: 탈퇴 때 이메일 바꾸기), `FOR UPDATE` | `FOR UPDATE` | 충돌한다. 상대가 3초 안에 끝나면 기다렸다가 저장한다. 못 끝나면 `55P03` → `503`이고 저장하지 않는다 |

- NSU-155의 문장 시간 상한(10초)이 모든 문장에 걸린다.
- `FOR NO KEY UPDATE` 판단은 통합 테스트로 고정한다(다른 트랜잭션이 행사 행에 `PESSIMISTIC_WRITE`를 잡은 동안 저장이 끝난다).

### 4.4 DB 연결

- `spring.jpa.open-in-view=false`다. 요청이 연결을 붙잡지 않는다.
- AI를 기다리는 동안(최대 전체 timeout) 이 요청이 잡은 DB 연결은 0개다. 통합 테스트가 가짜 AI의 응답을 붙잡은 동안 Hikari 활성 연결 수를 확인한다.

## 5. 계정별 요청 한도

**새 한도 `RECOMMENDATION`을 만든다. 연달아 5건, 그 뒤 3분마다 1건(어떤 1시간에도 25건 이하)이고, Redis 장애 정책은 `REJECT`다.**

| 한도 | 요청 | 연달아 | 그 뒤 | 어떤 1시간에도 | 장애 정책 |
|---|---|---|---|---|---|
| `RECOMMENDATION` | `POST /api/v1/events/{eventId}/recommendations` | 5건 | 3분마다 1건 | 25건 | `REJECT` |

- 설정: `user-request-limit.budgets.recommendation.capacity=5`, `user-request-limit.budgets.recommendation.refill-every=PT3M`.
- 새 상수를 만드는 이유: user_request_limit/00은 "새 한도는 속도나 장애 정책이 다를 때만 만든다"고 정했고, 추천 생성이 "기존 한도를 쓸지 새 상수를 만들지는 그 이슈가 정한다"고 남겼다. 이 PR이 생성 핸들러를 먼저 만들어 커버리지 테스트가 애너테이션을 요구하므로 이 PR이 정하고, NSU-88에 알린다(지휘 세션 경유). 같은 속도(5건, 3분)인 `EVENT_REGISTRATION`은 `MEMORY_FALLBACK`이다. `REJECT`인 `EXTERNAL_ACCOUNT`(30건, 20초)는 속도가 다르다.
- 숫자의 이유:
  - 5건: 하루 5회(02 §5.2)를 연달아 쓸 수 있다. 행사 등록 한도와 같은 속도다.
  - 3분마다 1건: 실패한 생성(`409`·`503`·`504`)은 하루 횟수에 들지 않는다(02 §5.2). 실패를 되풀이해 AI를 부르는 양은 이 한도가 묶는다. 생성 한 번은 AI에 최대 2번 보내므로, 사용자 한 명이 1시간에 AI로 보내는 요청은 50번 이하다.
- `REJECT`의 이유: user_request_limit/00의 기준은 "`REJECT`: 요청마다 외부 비용이 들거나 어차피 Redis가 필요한 요청이다"다. 추천 생성은 요청마다 AI 호출이 들고, NSU-88의 생성 잠금도 Redis가 필요해 Redis 장애 때 어차피 실패한다. 합성안의 `MEMORY_FALLBACK`을 grill에서 바꿨다(Rationale 2).
- 세는 것(00 §8, user_request_limit/00): 인증(`401`)과 시연 서버 검사(`403 DEMO_WRITE_NOT_ALLOWED`)를 통과한 요청은 업무 판정 전에 1건을 쓴다. `400 INVALID_EVENT_ID`, `404`, `403 ACCESS_DENIED`(ARTIST 포함), `409`, NSU-88의 `409 RECOMMENDATION_IN_PROGRESS`, 하루 횟수의 `429`, `503`, `504`, `500`, `201`이 모두 1건이다. 이 한도의 `429`는 세지 않는다.
  - 행사 등록(03 §5.7)은 ARTIST의 `403`을 세지 않는다. 역할 검사(`@PreAuthorize`)가 한도보다 먼저이기 때문이다. 추천 생성은 `@PreAuthorize`가 없어(§1 3번) ARTIST의 `403`·`404`도 1건이다.
- 생성 횟수와의 순서: user_request_limit/00의 rebase 표는 "추천 생성은 공용 한도를 먼저 쓰고, 그 뒤 자체 한도(같은 행사 1분, 하루 5회)를 본다. 자체 한도에 걸린 요청도 공용 한도 1회를 쓴다"고 정했다.
- 그래서 이 한도를 다 쓴 사용자는 행사의 `404`·`403`·`409`보다 `429`를 먼저 받는다(교차 심판 지적). 02 §5에 적는다.
- Redis 장애: `503 RATE_LIMIT_UNAVAILABLE`이고 AI를 부르지 않는다. NSU-88의 생성 잠금이 내는 `503 RECOMMENDATION_UNAVAILABLE`보다 먼저 난다. 서버가 뜬 직후 첫 탐침이 끝날 때까지도 `503`이다(user_request_limit/00 "기동 직후 첫 탐침이 끝날 때까지 … `REJECT` 한도는 그동안 `503`이다").
- 핸들러 메서드는 public이다. 한도 advice(`UserRequestLimitAdvice`, `MethodInterceptor`)는 CGLIB 프록시로 가로채고, package-private 메서드는 가로채기가 보장되지 않는다. 커버리지 테스트는 애너테이션이 있는지만 보므로, 6번째 요청이 `429`인 통합 테스트를 더한다.
- user_request_limit/00의 한도 표에 이 줄을 더하는 일은 같은 파일을 고치는 다른 브랜치가 머지된 뒤 이 브랜치를 rebase하며 한다. 그 전까지 기준은 이 ADR과 02 §5.3이다.

## 6. 매핑 관문

**Eligibility를 통과한 곡이 있을 때만 매핑 검증을 본다. 검증되지 않은 매핑이면 AI를 부르지 않고 `503 RECOMMENDATION_UNAVAILABLE`로 응답한다. 저장하지 않고, 하루 횟수에 넣지 않고, `WARN` 한 줄을 남긴다.**

- recommendation_search_input/00 결정 6: "NSU-63은 검증되지 않은 매핑으로 AI를 부르지 않는다. 이를 테스트로 강제하고, 그때의 응답은 NSU-63이 정한다." 017도 "Spring은 AI 담당이 검증한 매핑 버전으로만 AI를 부른다"고 적었다.
- 판정은 기존 `Keyphrase.mappingVerified()`다. 검증된 버전은 `KeyphraseVocabulary.VERIFIED_MAPPING_VERSION`이고 지금은 `0`(검증된 매핑 없음, NSU-159)이다. `MappingGate`는 이 판정을 부르고 `SearchQuery`를 만드는 일만 한다.
- 응답을 `503`으로 정한 근거: 02 §5 "빈 목록은 조건에 맞는 곡이 없을 때만 쓴다", 010 "검색 실패를 "추천 결과 0건"으로 돌려주지 않는다". 비교는 Rationale 1이다.
- 통과 0곡이면 매핑과 관계없이 `201 []`을 저장한다. 조건에 맞는 곡이 없다는 사실은 매핑과 무관하다. 이 결과의 `result_version`은 NULL이다.
- `WARN` 문구: `검증되지 않은 검색 문구 매핑이라 AI를 부르지 않았다: mappingVersion {}`.
- 강제(G9): `SearchQuery` 생성자는 `MappingGate`만 부른다. 같은 패키지 안이라 컴파일러가 막지 못하므로, `new SearchQuery(`가 `MappingGate.java`와 테스트에만 있는지 소스 스캔 테스트로 확인한다.
- 테스트는 `@MockitoSpyBean MappingGate`로 관문을 연다. 검증된 버전이 상수라 테스트에서 바꿀 수 없기 때문이다.

## 7. AI client (`AiMusicSearch`)

### 7.1 구성

| 항목 | 결정 | 근거 |
|---|---|---|
| 경로 | `POST {baseUrl}/internal/v1/recommendations/search` | 017 |
| 요청 본문 | `{"canonicalText": "<keyphrase>", "candidates": [{"musicId": "<소문자 UUIDv7>", "audioRevision": <1 이상 정수>}]}`. `mappingVersion`은 넣지 않는다 | 017 요청 DTO, 2026-11-10 확정 3, 2026-12-01 확정 1 |
| 헤더 | `X-Request-Id`(`RequestIdInterceptor`), `Authorization: Bearer`(서비스 토큰, [ai_server_auth/00](../ai_server_auth/00_spring_ai_service_token.md)) | logging/00. 017의 요청 ID 항목은 미합의다. 서비스 토큰은 서버 협의 023(머리글은 Accepted, 일부 Proposed) |
| client 생성 | 모듈 설정에서 `RestClient.builder()`로 만든다. `RestClient.Builder` 빈을 등록하지도 주입받지도 않는다 | `IdentityVerificationConfig` 선례. 빌더 빈이 기본 후보가 되면 Boot의 기본 빌더가 빠진다(NSU-161, `ExternalAccountConfig` 주석) |
| 요청 팩토리 | `JdkClientHttpRequestFactory`. 연결 timeout은 `HttpClient`에, 읽기 timeout은 팩토리에 둔다 | Spring Framework 7(Context7 확인) |
| HTTP 버전 | `HttpClient`를 `HTTP_1_1`로 고정한다 | JDK 기본값(`HTTP_2`)은 `http` 주소에 `Upgrade: h2c`를 붙인다. AI 서버(uvicorn)는 HTTP/2를 받지 않고, 업그레이드 요청을 실서버로 확인하지 않았다. 가짜 서버 테스트로는 드러나지 않는다. 호출량이 적어 `https`의 HTTP/2 다중화를 잃어도 영향이 작다(backend-verify, 2026-12-03) |
| 응답 본문 상한 | 1 MiB(코드 상수, `shortcut:`). 상한 + 1바이트까지만 읽는다. 넘으면 성공 응답은 §8 위반(`503` + `ERROR`), 오류 응답은 `code = UNKNOWN`·`retryable` 없음으로 분류한다(§7.2 표의 그 줄을 따른다) | 100곡 응답은 수십 KB이고 `details`는 `null`만 받는다(§8 8번). 상한 없는 `readAllBytes()`는 힙을 고갈시킬 수 있다(backend-verify, 보안 리뷰 L1). `details`에 값이 생기면 다시 본다 |
| 스레드 | 요청 스레드에서 동기로 부른다. 별도 실행기를 두지 않는다 | 010 "Spring은 AI를 동기로 호출하고 timeout을 두며" |
| 설정 | `AiSearchProperties`(`@ConfigurationProperties("recommendation.ai")`). `config/recommendation-ai.properties`를 모듈 설정의 `@PropertySource`로 읽는다 | `IdentityVerificationConfig` 선례 |
| 주소 | `recommendation.ai.base-url=${RECOMMENDATION_AI_BASE_URL}`, 기본값 없음. 절대 `http`·`https` URI이고 경로·쿼리가 없어야 서버가 뜬다. 서비스 토큰이 설정돼 있으면 `https`(또는 이 컴퓨터의 `http`)만 받는다([ai_server_auth/00](../ai_server_auth/00_spring_ai_service_token.md) §6) | `identity-verification.properties`의 기본값 없는 환경변수 선례, 017 C12 |
| timeout | 연결 2초, 읽기 10초, 전체 25초. 모두 임시값이고 `shortcut:` 주석을 단다 | 010 "timeout 값과 전체 시간 한도는 측정 뒤 정한다", "코드 상수가 아니라 설정값으로 둔다" |
| 결과 상한 | `recommendation.ai.result-limit=100`. 017 정책값이며 AI와 함께만 바꾼다고 설정 주석에 적는다. DDL CHECK에 넣지 않는다 | 017 "결과 상한은 100곡 정책이며 요청자가 임의 변경하는 필드로 두지 않는다", G7 |
| 기동 검사 | `connect > 0`, `read > 0`, `recheck > 0`, `total ≥ connect + read`, `result-limit ≥ 1`, 주소에 userinfo·경로·쿼리·fragment가 없음, 주소에 포트가 있으면 1~65535. 어기면 서버가 뜨지 않는다. 오류 메시지에는 속성 이름만 담고 주소 값은 담지 않는다 | 설정 실수를 기동 때 잡는다 |
| wire 타입 | `AiMusicSearch` 안의 record(요청, 후보, 응답, 결과, 오류 본문). 패키지 밖에 보이지 않는다 | 후보 1 |
| NSU-88 잠금 TTL | 전체 timeout + 저장 + 응답 조립보다 길어야 한다. NSU-88이 이 설정을 기준으로 정한다 | 02 §5.1 |

### 7.2 재시도

**최대 1회 다시 보낸다. 오류 본문의 `retryable`이 1차 기준이다. 전체 마감은 첫 전송부터 재는 경과 시간 하나이고, `Retry-After` 대기와 본문 수신·파싱까지 포함한다.**

| 결과 | 다시 보내나(최대 1회) | 최종 |
|---|---|---|
| 2xx, 파싱과 §8 검사 통과 | — | 성공 |
| 2xx, 파싱 실패 또는 §8 위반 | 안 함 | `503` + `ERROR` |
| `400`·`401`·`403`·`413`·`415`·`422` | 안 함 | `503`. `413`·`422`는 후보 상한·입력 거절 경보 |
| 오류 본문 `retryable = false`(상태와 무관) | 안 함 | `503` |
| 오류 본문의 한 객체에 같은 키가 두 번 있음(키 이름·값과 무관) | 안 함 | `503`. `code`는 `UNKNOWN`이다. 뒤 값이 앞 값을 덮으면 `retryable = false`가 사라질 수 있어 다시 보낼지 정할 수 없다(강석윤 님 PR 리뷰, 2026-12-03) |
| `429` | 함. `Retry-After`를 따르되 다음 시도가 마감 안에 끝날 수 있을 때만 | `503` |
| `503`(`retryable`이 true이거나 없음) | 함 | `503` |
| `500`과 그 밖의 상태 | `retryable == true`일 때만 | `503` |
| 연결 실패, 연결 timeout | 함(요청이 처리되지 않았다) | `503` |
| 읽기 timeout | 안 함(AI가 추론 중일 수 있어 중복 추론을 막는다) | `504` |
| 다시 보낼 오류지만 다음 시도가 마감 안에 끝날 수 없음 | 안 함 | `503`(AI 오류이며 마감을 넘긴 것이 아니다) |
| 다시 보낼 오류지만 보낸 곡의 자격이 바뀜(아래 "다시 보내기 전 확인") | 안 함 | `503` |
| 다시 보내기 전 확인이 한도 안에 끝나지 않았거나, 끝난 뒤 남은 시간이 한 시도에 모자람 | 안 함 | `503`(마감 전에 끝낸다) |
| 경과 시간이 전체 마감을 넘음 | — | `504` |

- 마감 예산(3회차에서 일반화): 첫 전송 뒤의 대기 단계는 `Retry-After` 대기, 다시 보내기 전 확인, 재시도의 연결·읽기다. 단계마다 상한이 있고, 단계에 들어가기 전에 그 단계와 남은 단계의 상한 합이 마감 안에 드는지 본다. 안 들면 들어가지 않고 `503`이다.
  - 대기 전 판정: `지금 + Retry-After(없으면 0) + 재확인 상한 + 연결 timeout + 읽기 timeout ≤ 마감`. `Retry-After`는 이 판정에만 들어간다. 재확인 상한은 설정값(기본 2초)이다. `Retry-After`가 초 수가 아니면(HTTP 날짜 형식 포함) 기다릴 시간을 알 수 없으므로 다시 보내지 않고 `503`이다(구현에서 정함, 2026-12-03).
  - 대기 뒤 재확인: 한도는 `min(재확인 상한, 마감 − 지금 − 연결 timeout − 읽기 timeout)`이다. 0 이하면 재확인 없이 `503`이다. 단 대기가 늦게 끝나 경과 시간이 이미 전체 마감을 넘었으면 표의 마지막 줄대로 `504`다(CodeRabbit, 2026-12-03).
  - 재확인 뒤 판정: `지금 + 연결 timeout + 읽기 timeout ≤ 마감`이면 다시 보낸다. 아니면 `503`이다.
  - 예: 마감 25초, 연결+읽기 12초. 1초째 `429`(`Retry-After: 8`) → 대기 전 판정 1+8+2+12 = 23 ≤ 25 → 9초째 재확인 → 11초째 끝 → 11+12 = 23 ≤ 25라 다시 보낸다.
- 한 결과에 여러 줄이 맞으면 "안 함"이 먼저다. 예: `retryable = false`인 `429`, 다음 시도가 마감 안에 끝날 수 없는 `503`.
- 근거: 010 오류 표(`429` "`Retry-After`를 따르되 전체 시간 한도 안에서", `503` "제한적으로", `500` "오류 응답의 `retryable`에 따름", `400`·`401`·`403`·`413`·`415`·`422` "안 함"), "Spring은 `retryable`을 재시도 판단의 1차 기준으로 쓴다. 재시도는 최대 1회다", "재시도를 포함한 전체 대기 시간에 한도를 둔다. 한도를 넘으면 `504`로 응답한다". 017 2026-11-10 확정 1(`422`는 재시도하지 않고 `503`). 본문 없는 `502`·`504`를 다시 보낼 근거는 010에 없다(G5). 연결 실패는 010 표에 없다. 요청이 AI에 닿지 않았으므로 다시 보내도 같은 요청을 두 번 처리하지 않는다. 읽기 timeout도 010 표에 없다. 다시 보내지 않는 쪽은 Spring 결정이다(표의 괄호).
- 분류는 순수 함수(시도 결과 → 다시 보냄·`503`·`504`)로 두고 표의 모든 줄을 단위 테스트한다.
- 원인 사슬: Spring 7은 I/O 오류를 `ResourceAccessException`으로 감싼다. 원인 사슬에서 `HttpConnectTimeoutException`을 `HttpTimeoutException`보다 먼저 본다. 앞의 것이 뒤의 것의 하위 타입이기 때문이다. `PortOneIdentityVerificationProvider.causeOf`의 원인 사슬 분류와 같은 방식이고, 이 순서를 더한다. 연결 거부(`ConnectException`)도 연결 실패다.
- 읽기 timeout은 원인 사슬만으로 가르지 않는다. spring-web 7.0.9의 `JdkClientHttpRequest`는 응답 헤더를 받은 뒤 timeout이 나면 `TimeoutHandler`가 본문 스트림을 닫는다(소스 확인). 그래서 본문 읽기는 `HttpTimeoutException`이 아니라 `IOException`이나 파싱 실패로 끝날 수 있다. 시도마다 읽기 기한(시도 시작 + 읽기 timeout)을 재고, 본문 수신·파싱 중 실패가 그 기한이 지난 뒤에 났으면 읽기 timeout(`504`, 다시 보내지 않음)으로 분류한다. 기한 전의 파싱 실패만 §8 위반(`503`)이다. 다만 원인 사슬에 연결 실패(`ConnectException`, `HttpConnectTimeoutException`)가 있으면 기한과 상관없이 연결 실패다. 경과 시간 규칙은 원인으로 가를 수 없는 본문 수신·파싱 실패에만 쓴다(PR #321 Codex).
- 상태 코드 오류는 Spring의 기본 오류 처리기를 거치지 않고 `exchange`에서 직접 분류한다. 기본 처리기는 응답 본문 일부를 예외 메시지에 넣는다.
- 재시도는 같은 요청을 다시 보내는 것이다. 후보를 다시 모으지 않는다(02 §5). 재시도와 재수집의 구분(017 C1)과 남은 시간 기반 timeout(017 C2)은 미합의라 따르지 않는다.
- 보내는 곡의 자격(2회차에서 일반화): AI에 보내는 곡 집합은 시도마다 하나의 DB 스냅숏에서 판정된 것이고, 그 판정과 전송 사이에는 DB·네트워크 대기가 없다.
  - 첫 시도: 수집 스냅숏(§4.1 2·3번, 읽기 전용 `REPEATABLE READ` 트랜잭션 하나)이 판정이다. 후보·계정·프로필·일정·권리를 같은 시점에서 읽으므로, 동시에 참이었던 적이 없는 조건의 조합으로 곡이 통과하지 않는다. 그 뒤로는 메모리 계산(중복 검사, 매핑 관문)만 있다.
  - 다시 보낼 때: `Retry-After` 대기가 있으므로 보낸 곡의 현재 상태(`catalog.facts`)와 계정·권리(`EligibilityFilter.filterAccountAndCopyright`)를 새 읽기 전용 `REPEATABLE READ` 트랜잭션 하나에서 다시 읽는다. 보낸 곡 가운데 하나라도 삭제됐거나, 현재 ACTIVE revision이 보낸 것과 다르거나, AI 추천이 꺼졌거나(NSU-201 뒤 동의 철회 포함), 계정·권리 조건에서 떨어졌으면 다시 보내지 않고 `503`이다. 후보를 바꿔 보내지 않는다(02 §5).
  - 강제 수단: `AiMusicSearch.search`는 재확인 함수(`SendRecheck`)를 인자로 받고 다시 보내기 직전에 반드시 부른다. 재확인 없이 다시 보내는 경로가 없다.
  - 경계: 판정 스냅숏과 전송 사이(수 ms의 메모리 계산)에 커밋된 철회는 막지 못한다. 네트워크 I/O를 DB 잠금 안에서 하지 않는 한(Rationale 3) 닫을 수 없다. 그런 곡은 저장 재확인(§4.2)과 응답 조립(§10.2)이 뺀다.
  - 재확인의 시간: 재확인은 가상 스레드(`ExternalAccountConfig`의 `RequestIdExecutors.wrap(Executors.newVirtualThreadPerTaskExecutor())` 방식)에서 돌리고, 호출하는 쪽은 `Future.get(재확인 한도)`로만 기다린다. 연결 풀 대기(Hikari `connectionTimeout`은 설정하지 않아 기본 30초)와 조회가 얼마나 걸리든 호출하는 쪽의 대기는 이 한도를 넘지 않는다. 한도를 넘으면 `Future`를 취소하고 결과를 버린 뒤 `503`이다(다시 보내지 않는다). 버린 스레드는 트랜잭션 timeout(재확인 한도, 초 단위 올림)이나 연결 대기 timeout에 끝나고 연결을 돌려준다. 이 스레드는 읽기만 하므로 버려도 남는 쓰기가 없다.
  - 근거: SSOT `AI-031` v1.14(끄거나 철회하면 결과에서 뺀다), `AI-038`(곡은 즉시 후보에서 빠진다).

### 7.3 로그

- 실패한 시도마다 `WARN` 한 줄: 시도 번호, HTTP 상태(없으면 연결 실패·timeout 구분), AI `code`. `code`는 `[A-Z0-9_]{1,64}`에 맞을 때만 남기고, 아니면 `UNKNOWN`이다.
- 최종 실패에 `ERROR` 한 줄을 남기고 예외는 마지막 인자로 넘긴다(logging/01).
- AI 응답 본문, 예외의 `getMessage()`, 후보 목록은 남기지 않는다. `LogSafetyChecker`로 확인한다.
- 사용자 응답의 `message`는 `ErrorCode`의 고정 문구다(02 §5).

## 8. AI 응답 검사 (`Ranking.fromAi`)

**2xx 응답은 아래 순서로 검사한다. 하나라도 어기면 다시 보내지 않고 `503 RECOMMENDATION_UNAVAILABLE`이다(`ERROR` 한 줄).**

| 순서 | 검사 | 근거 |
|---|---|---|
| 1 | `resultVersion`이 1~64자이고 `[A-Za-z0-9._-]`만 쓴다 | 017 2026-12-01 확정 4 |
| 2 | `results`의 모든 `(musicId, audioRevision)` 쌍이 보낸 쌍 안에 정확히 있다. `musicId`는 보낸 값과 같은 소문자 하이픈 표기여야 한다. 대문자 등 다른 표기는 같은 UUID로 읽혀도 위반이다 | 017 2026-12-01 확정 2, 02 §1.2 |
| 3 | `musicId`가 중복되지 않는다. 같은 `musicId`에 다른 revision이 있어도 중복이다 | 017 2026-12-01 확정 2 |
| 4 | 개수가 `min(보낸 쌍 수, result-limit)`과 같다 | 02 §1.1·§1.2, 012 결정 2.2, 017(최대 100곡). 최소 개수는 017 C8이 미합의라 02 §1.2를 따른다 |
| 5 | `rank`가 1부터 빈틈없고 배열 순서와 같다 | 02 §1.2 |
| 6 | `musicSimilarity`가 유한한 수이고 0~100이다 | 02 §1.2 |
| 7 | `musicSimilarity`가 내림차순이다. 같은 값끼리의 순서는 검사하지 않는다 | 02 §1.2 |
| 8 | 결과마다 `details` 키가 있고 값이 `null`이다 | 017 2026-12-01 확정 3, G8 |

- 리스트 순서가 rank다. Spring은 다시 정렬하지 않는다(02 §1.1).
- 필수 키가 없거나 타입이 맞지 않는 파싱 실패도 `503`이다. 한 객체에 같은 키가 두 번 있는 응답도 파싱 실패다. 어느 값으로 판정했는지 모호해지기 때문이다(PR #321 Codex). 오류 응답의 중복 키는 §7.2 표대로 다시 보내지 않는 `503`이다.
- 8번: 상세 분석을 제공하기 전의 `details`는 `null`이다(017). 기능이 생기면 017이 객체 schema를 정하고(017 미결정 10), 그 기능을 붙이는 이슈가 이 검사와 저장 칸을 함께 바꾼다.

## 9. 저장

### 9.1 표

**머리 표 `recommendation_results`(결과 하나에 1행)와 곡 행 표 `recommendation_result_items`(곡마다 1행)를 만든다.**

```sql
SET LOCAL lock_timeout = '3s';

CREATE TABLE recommendation_results (
    id                  UUID          PRIMARY KEY,                  -- UUIDv7(UuidV7Generator)
    event_id            UUID          NOT NULL REFERENCES events (id),
    requested_by        UUID          NOT NULL REFERENCES users (id),
    created_at          TIMESTAMPTZ   NOT NULL,                     -- 저장 트랜잭션 안의 Clock 값(G1)
    event_type          VARCHAR(32)   NOT NULL,                     -- events와 같은 CHECK(V5)
    genres              VARCHAR(32)[] NOT NULL,                     -- 1~3개, V5 목록 안, 중복 없음, 1차원(V5·V14와 같은 CHECK)
    mood                VARCHAR(32),                                -- V14와 같은 CHECK
    tempo               VARCHAR(32),                                -- V14와 같은 CHECK
    vocal               VARCHAR(32),                                -- V14와 같은 CHECK
    keyphrase           VARCHAR(1000) NOT NULL,
    mapping_version     INTEGER       NOT NULL CHECK (mapping_version >= 1),
    result_version      VARCHAR(64)   CHECK (result_version ~ '^[A-Za-z0-9._-]{1,64}$'),  -- AI를 부르지 않은 결과는 NULL
    event_fingerprint   CHAR(64)      NOT NULL CHECK (event_fingerprint ~ '^[0-9a-f]{64}$'),
    fingerprint_version SMALLINT      NOT NULL CHECK (fingerprint_version >= 1)
);
CREATE INDEX idx_recommendation_results_event_latest ON recommendation_results (event_id, created_at DESC, id DESC);
CREATE INDEX idx_recommendation_results_requester ON recommendation_results (requested_by, created_at);

CREATE TABLE recommendation_result_items (
    result_id         UUID             NOT NULL REFERENCES recommendation_results (id),
    rank              INTEGER          NOT NULL CHECK (rank >= 1),
    music_id          UUID             NOT NULL REFERENCES music (id),  -- NSU-89 머지 뒤
    audio_revision    BIGINT           NOT NULL CHECK (audio_revision >= 1),
    music_similarity  DOUBLE PRECISION NOT NULL CHECK (music_similarity BETWEEN 0 AND 100),  -- 반올림 전. NaN·Infinity도 거절
    passed_conditions VARCHAR(32)[]    NOT NULL,                     -- EligibilityCondition 값만(CHECK)
    PRIMARY KEY (result_id, rank),
    UNIQUE (result_id, music_id)
);
```

| 칸 | 이유 |
|---|---|
| 음악 조건 5칸 | 02 §4.1이 저장하라고 정한 생성 기준이다. 타입과 CHECK를 `events`와 같게 둔다(G3) |
| `keyphrase` `VARCHAR(1000)` | 017 2026-11-10 확정 1의 상한은 글자가 아니라 GPT-2 토큰 77개다(매핑 v1 최대 32토큰). 확정 2의 문자는 ASCII 영문·공백·`&`·`-`·`,`뿐이다. 1000자는 넉넉한 상한이고, 가장 긴 문구가 1000자 이하인지 단위 테스트로 확인한다 |
| `result_version` NULL 허용 | AI를 부르지 않은 결과(통과 0곡)다 |
| `fingerprint_version` | 지금 값은 1이다(`ResultTable.FINGERPRINT_VERSION = 1`). event_management/05가 "지문 버전(R4가 필요해질 때): NSU-63 설계"로 남겼다. 지문 형식을 바꾸는 이슈(R4)가 버전별 비교 규칙을 정한다 |
| `event_fingerprint` | 생성 snapshot의 지문(SHA-256 소문자 hex 64자, `CanonicalDigest`)이다. `isEventChanged`를 계산한다(02 §4.3) |
| `music_similarity` | 반올림 전 값이다(02 §2.4 "Spring은 소수를 그대로 저장하고 응답에서만 정수로 반올림한다") |
| `passed_conditions` | 생성 때의 Eligibility 판정이다(02 §4.1) |
| 두 인덱스 | §3.3의 접근 패턴(최신 결과, 하루 횟수·1분 간격) |

- 두지 않는 칸: `details`(G8), 템포 비교 결과(Excluded), `artist_id`(`music.artist_id`에서 읽는다. 출처를 하나로 둔다), 행사의 자유 입력 값(§12).
- FK에 `ON DELETE`를 두지 않는다(레포 관례, §12).
- 곡 행의 `music_id` 단독 인덱스는 두지 않는다. 곡을 완전히 지우는 이슈가 생기면 그 이슈가 더한다(§11).
- CHECK 값이 enum과 같은지, 두 표의 칸이 허용 목록과 같은지 스키마 테스트로 확인한다(§13.1).

### 9.2 마이그레이션

- 새 파일 하나 `V<next>__create_recommendation_result_tables.sql`이다. **번호는 파일을 쓰기 전에 지휘 세션에 알린다**(2026-12-02 기준 main V15, 다른 PR의 임시 번호 V16 #301, V17 NSU-166, V18 NSU-80, V19 NSU-89). rebase로 번호가 바뀌면 다시 알린다.
- 첫 문장은 `SET LOCAL lock_timeout = '3s'`다(NSU-155: `SET LOCAL`만, 5초 이하). 새 표만 만들어 데이터 이동이 없으므로 `statement_timeout`(10초)을 올리지 않는다.
- FK를 만들 때 참조 표(`events`, `users`, 곡 표)에 `SHARE ROW EXCLUSIVE`를 잠깐 건다. 3초 안에 못 얻으면 마이그레이션이 실패하고 배포를 다시 시도한다.
- 롤백 계획: 앱을 이전 버전으로 되돌리고 두 표는 남긴다. 이전 버전은 두 표를 읽거나 쓰지 않는다. 표를 `DROP`하면 최신 추천과 생성 횟수의 원본이 사라지고, Flyway 이력에 성공으로 남은 버전은 같은 앱을 다시 배포해도 표를 다시 만들지 않는다. 표를 없애야 하면 보존할 데이터와 복구 방법을 확인한 뒤 새 Flyway 마이그레이션으로 한다.
- `music_id` FK는 NSU-89가 머지된 뒤 rebase해서 같은 파일에 넣는다(§15). 머지 전 브랜치 안에서만 고친다.

### 9.3 곡 표 읽기 (`JdbcMusicCatalog`)

**곡 표 SQL은 `JdbcMusicCatalog` 한 파일에만 있다. NSU-89의 곡 타입을 import하지 않는다.**

- 근거: music_upload/04 §4 "칸의 소유자" 표가 NSU-63을 읽는 쪽으로 적었다(`music` 행 → "NSU-63 후보", `suspended_at` → "NSU-63"). §12의 NSU-63 행도 "인계 포트가 없다"고 정하고 DB에서 찾게 했다. 그래서 곡 쪽에 public 읽기 창구를 만들지 않는다.
- `activeCandidates()`: 삭제하지 않은 곡의 ACTIVE revision 하나씩, `AI_RECOMMENDATION_ENABLED` 아티스트의 곡만 읽는다. 자르지 않는다(02 §1).
- `AI_RECOMMENDATION_ENABLED` 조건은 SQL 조각 상수 하나다. 그 값을 저장하는 NSU-201(Q2 = A)이 머지될 때까지 fail-closed 조각(`SELECT NULL::uuid WHERE FALSE`)이다. SSOT `AI-031`(동의 없이 AI로 보내지 않는다)을 지키기 위해서다. 그래서 NSU-201이 머지되기 전에는 모든 생성이 `201 []`이다. 이 빈 결과는 검색 실패가 아니다. 동의를 기록할 곳이 없어 `AI_RECOMMENDATION_ENABLED`인 아티스트가 실제로 없으므로, 02 §5의 "조건에 맞는 곡이 없을 때"다. 조건에 맞는 곡이 있는데 검색하지 못하는 매핑 미검증(§6, `503`)과 다르다.
- 조각이 fail-closed인 동안에도 `activeCandidates()`·`facts()`의 나머지 조건(ACTIVE revision, 삭제 제외, 정지 표시, 켜짐 판정)은 실제 곡 표로 시험한다. `JdbcMusicCatalog`는 운영 생성자(상수 조각)와 조각 문자열을 받는 package-private 시험 생성자를 둔다. 운영 빈으로는 조건에 맞는 곡이 있어도 `activeCandidates()`가 빈 목록인지 따로 시험한다(impl-nsu-63 질문, 2026-12-03). NSU-201은 상수 한 줄을 바꾸고 이 운영 빈 시험의 기대를 고친다.
- `DEMO_SEED` 곡은 `EligibilityFilter`의 권리 근거 판정(`hasAcceptedRightsBasis`)에서 떨어져 추천 후보가 되지 않는다(design-nsu-89 공지, music_upload/04 §9). `RightsBasis.DEMO_SEED`는 NSU-89가 더하므로 PR-A는 NSU-89 머지 뒤에 머지한다.
- `facts(musicIds)`: 곡의 현재 상태와 아티스트 활성화일을 읽는다. 활성화일은 `users.created_at`을 조인해 읽는다. `UserAccountRow(id, role, status)`에 생성 시각이 없기 때문이다. 02 §3이 활성화일을 `role = ARTIST` 사용자의 `users.created_at`으로 정했다.
- 이 PR이 새로 쓰는 ID 목록 조회는 `ArtistProfileTable`처럼 `= ANY(CAST(:ids AS uuid[]))`로 바인딩한다. 후보 수에 따라 SQL 문자열과 바인드 값 수가 바뀌지 않는다. Eligibility 창구 조회의 `IN (:ids)`는 다른 파일이고 후보 상한이 아직 없어(02 §1) 이 PR에서 바꾸지 않는다(§11, NSU-63 "Eligibility 연결 전제").
- NSU-89가 머지되기 전에는 임시 `JdbcMusicCatalog`(빈 `activeCandidates()`, 빈 `facts()`, `shortcut:` 주석)를 빈으로 두고, 생성 흐름은 `@MockitoBean MusicCatalog`로 구현·테스트한다. 빈이 없으면 `@MockitoBean`이 없는 모든 `@SpringBootTest`와 `ForkedJvm` 앱 기동 테스트가 실패하기 때문이다. 임시 구현은 fail-closed(모든 생성이 `201 []`)이고, NSU-201 전에는 실제 구현도 같은 결과다(위 `AI_RECOMMENDATION_ENABLED` 조각). 머지 뒤 §15 6단계에서 본문을 SQL로 바꾸고 통합 테스트를 붙인다(2026-12-03 완료, NSU-89 #323 머지 뒤). 6단계 없이 머지하지 않는다(§15, PR "머지 전 필수"). `TestcontainersConfiguration`의 `@Fallback` 가짜 빈은 공유 테스트 설정을 고치고 `ForkedJvm` 테스트를 6단계까지 깨므로, `ObjectProvider<MusicCatalog>`는 운영 코드에 임시 분기를 남기므로 쓰지 않는다(impl-nsu-63 질문, 2026-12-03).

## 10. 실패와 응답 조립

### 10.1 결과별 저장과 횟수

**저장하기 전에 끝난 실패는 아무것도 남기지 않는다. 저장한 뒤의 실패는 결과를 남기고 하루 횟수에 든다. 02 §5.2대로 기준은 HTTP 응답 코드가 아니라 결과를 저장했는지다.**

| 상황 | 응답 | 결과 저장 | 하루 5회(02 §5.2) | 계정별 한도(§5) |
|---|---|---|---|---|
| 인증 실패, 시연 서버 허용 목록 밖 | `401`, `403 DEMO_WRITE_NOT_ALLOWED` | 안 함 | 세지 않음 | 세지 않음 |
| 계정별 한도 초과 | `429 TOO_MANY_REQUESTS` + `Retry-After` | 안 함 | 세지 않음 | 세지 않음 |
| 계정별 한도를 셀 Redis가 없음 | `503 RATE_LIMIT_UNAVAILABLE` | 안 함 | 세지 않음 | 셀 수 없음 |
| `eventId` 형식 오류 | `400 INVALID_EVENT_ID` | 안 함 | 세지 않음 | 1건 |
| 행사 없음·등록자가 아닌 사용자의 PRIVATE 행사, 등록자가 아닌 사용자의 PUBLIC 행사(02 §5) | `404 EVENT_NOT_FOUND`, `403 ACCESS_DENIED` | 안 함 | 세지 않음 | 1건 |
| 취소·시작된 행사 | `409 EVENT_CANCELLED`, `409 EVENT_ALREADY_STARTED` | 안 함 | 세지 않음 | 1건 |
| NSU-88 잠금 거절 | `409 RECOMMENDATION_IN_PROGRESS`, `503 RECOMMENDATION_UNAVAILABLE` | 안 함 | 세지 않음 | 1건 |
| 같은 행사 1분·하루 5회 초과(AI 전 검사, 저장 직전 재확인) | `429 TOO_MANY_REQUESTS` + `Retry-After` | 안 함 | 세지 않음 | 1건 |
| 통과 곡의 `musicId` 중복(곡 읽기 결함, G2) | `500 INTERNAL_SERVER_ERROR` | 안 함 | 세지 않음 | 1건 |
| 매핑 미검증 | `503 RECOMMENDATION_UNAVAILABLE` | 안 함 | 세지 않음 | 1건 |
| AI 실패 | `503 RECOMMENDATION_UNAVAILABLE`, `504 RECOMMENDATION_TIMEOUT` | 안 함 | 세지 않음 | 1건 |
| 저장 잠금 대기 3초 초과 | `503 RECOMMENDATION_UNAVAILABLE` | 안 함 | 세지 않음 | 1건 |
| 통과 0곡 | `201`, `recommendations: []` | 함(곡 행 0개, `result_version` NULL) | 셈 | 1건 |
| 성공 | `201` | 함 | 셈 | 1건 |
| AI를 기다리는 동안 행사 취소·시작 | `201` | 함 | 셈 | 1건 |
| AI를 기다리는 동안 행사 삭제 | `404 EVENT_NOT_FOUND` | 함 | 셈 | 1건 |
| 저장 뒤 Trust Profile 조합 실패 | `500 INTERNAL_SERVER_ERROR` | 함 | 셈 | 1건 |

- 생성 중 행사 변경은 03 §8.4를 따른다. 결과를 버리면 "등록 → 추천 요청 → 생성 중 삭제"를 되풀이해 하루 5회를 피할 수 있기 때문이다.
- 저장 뒤 `500`이 난 결과는 다시 보기(NSU-86)로 볼 수 있다. 삭제된 행사의 결과는 다시 볼 수 없다(03 §8.4).
- 02 §1의 단계 순서를 이 표에 맞게 고쳤다(§16). Trust Profile과 추천 이유는 저장 뒤 응답 조립에서 만든다. 02 §4.1이 Trust Profile을 "다시 볼 때 계산한다", 추천 이유를 "다시 볼 때 저장 값으로 만든다"로 정했으므로, 생성도 같은 조립을 쓴다.

### 10.2 응답 조립 (`RecommendationViews.assemble`)

**생성과 다시 보기(NSU-86)는 같은 조립을 쓴다. 현재 값을 다섯 번 읽고 순수 함수 `RecommendationView.of`가 응답 도메인을 만든다. 읽기 횟수는 곡 수·아티스트 수와 관계없다.**

- 다섯 읽기는 읽기 전용 `REPEATABLE READ` 트랜잭션 하나(`TransactionTemplate`)로 묶는다. 따로 읽으면 곡 읽기와 프로필 읽기 사이에 권리 중단과 프로필 재등록이 차례로 커밋될 때, 어느 시점에도 보여 줄 수 없던 곡이 응답에 남는다. 이 트랜잭션에는 네트워크 I/O가 없다(`TrustProfileQueryService`도 DB만 읽는다). 기존 서비스의 `@Transactional`은 이 트랜잭션에 참여한다.

| 읽기 | 메서드 | 쓰는 곳 |
|---|---|---|
| 1 | `EventRecommendationInputService.currentFingerprint(eventId, callerId)`(새 메서드) | `isEventChanged`. 행사를 `EventAccess.load(eventId, callerId, VIEW)`로 읽는다(event_management/04 "id로 행사를 읽는 길은 하나"). `VIEW`는 잠그지 않고 상태를 보지 않으며 등록자는 늘 볼 수 있으므로, 생기는 예외는 `404`뿐이고 이것만 빈 값으로 바꾼다. 행사 상태로 예외를 던지지 않는다. 삭제된 행사면 빈 값이고 `isEventChanged = true`로 본다. 생성의 `404`는 이 읽기가 아니라 저장 트랜잭션의 판정(§4.2 6번)으로 정한다 |
| 2 | `MusicCatalog.facts(musicIds)` | 제목, 삭제 여부, 현재 ACTIVE revision, AI 추천 켜짐, 아티스트 ID, 활성화일 |
| 3 | `EligibilityFilter.filterAccountAndCopyright(...)`(기존) | 계정(`ARTIST`이고 `ACTIVE`), 권리 근거, 저작권 신고 정지. 이 메서드는 AI 추천 켜짐과 곡 삭제를 보지 않으므로 2번이 본다 |
| 4 | `ArtistProfiles.findByArtistIds(...)`(기존) | 활동명. 프로필이 없는 아티스트의 곡은 뺀다 |
| 5 | `TrustProfileQueryService.findByArtistIds(...)`(기존) | `trustProfile` |

| 규칙 | 결정 | 근거 |
|---|---|---|
| 빼는 곡 | 삭제된 곡, 현재 ACTIVE revision이 없는 곡, 계정·저작권 조건을 통과하지 못한 곡, AI 추천을 끈 아티스트의 곡, 프로필이 없는 아티스트의 곡 | 02 §4.2 "들을 수 없게 된 곡은 목록에서 뺀다" |
| 뺀 뒤 | 저장된 순서를 지킨 채 `rank`를 1부터 다시 매기고, 뺀 수를 `excludedCount`에 넣는다 | 02 §2.0·§4.2 |
| 현재 ACTIVE revision이 저장한 revision과 다른 곡 | 남기고 `availability = MUSIC_REVISED` | 02 §4.2 |
| 현재 ACTIVE revision이 없는 곡 | 뺀다. 새 revision이 ACTIVE가 되면 다시 볼 때 `MUSIC_REVISED`로 돌아온다 | 02 §4.2, Rationale 4 |
| `isEventChanged` | 현재 지문 ≠ 저장한 지문 | 02 §4.3 |
| `isNewArtist` | 매칭 성사 0건(Offer 도메인이 없는 MVP는 모두 0건)이고 지금 < 활성화일 + 90일(정책값) | 02 §3 |
| 추천 이유 | `MUSIC_SIMILARITY`와 `ELIGIBILITY`만 만든다. `TEMPO`·`RHYTHM`은 재료(`details`, 템포 비교 결과)가 없어 만들지 않는다 | 02 §2.2·§2.4 |
| `matching.details` | `{}` | 02 §2.4가 `null` 조건 없는 객체로 정했다(예시 `{ }`). 00 §3은 필드를 생략하지 않고, `null`이 되는 조건을 계약에 불변식으로 적게 한다 |
| `artist.profileImageUrl` | 응답을 만든 뒤 트랜잭션 밖에서 `ProfileImages.ofArtists`로 한 번에 읽는다. 이미지가 없거나, 곡 아티스트가 `ACTIVE`가 아니거나, 주소를 만들지 못하면 `null`이다([ADR profile_image/00](../profile_image/00_profile_image_api.md) D11, [16](../../api/16_profile_image.md) §5) | 02 §2.1 "이미지가 없으면 `null`" |
| `trustProfile` | 남은 곡의 아티스트마다 하나다. 없으면 `IllegalStateException` → `500` | 02 §5 "부분 응답을 만들지 않는다" |
| 표시 | 유사도 반올림(정수)과 `+09:00` 시각은 `RecommendationResponse`가 만든다 | 02 §2.4, 00 §3 |

- 로그: `generate`는 시작할 때 MDC에 `eventId`를 넣고 끝에서 뺀다. Eligibility 필터의 INFO 로그가 개수만 남겨 요청을 구분할 수 없기 때문이다(NSU-63 "Eligibility 연결 전제").

## 11. 범위 밖 이슈가 붙는 자리

**이 PR은 붙는 자리만 둔다. 그 자리를 채우는 일은 각 이슈가 한다.**

- NSU-88은 Redis 생성 잠금(02 §5.1)만 더한다. 같은 행사 1분·하루 5회(02 §5.2)는 이 PR이 한다. 계정별 한도는 처음 5건을 연달아 허용하므로, 횟수가 NSU-88에 있으면 PR-A만 배포된 동안 같은 행사에 결과가 연달아 저장된다(설계 리뷰 1회차).
- NSU-88 전에 배포하면 같은 사용자의 동시 요청이 둘 다 AI를 부를 수 있다(`409 RECOMMENDATION_IN_PROGRESS`가 없다). 저장과 횟수는 재확인이 지킨다. 그래서 추천 생성을 시연 서버에 공개하는 배포는 NSU-88 머지 뒤에 한다.

| 이슈 | 붙는 자리 | 그 이슈가 할 일 | 이 PR이 미리 둔 것 |
|---|---|---|---|
| NSU-88 생성 잠금 | `Recommendations.generate`: snapshot 다음, `quota.check` 전 | 사용자 잠금(잡지 못하면 `409 RECOMMENDATION_IN_PROGRESS`, Redis 불가 `503 RECOMMENDATION_UNAVAILABLE`), 커밋 뒤 잠금 해제, `ErrorCode.RECOMMENDATION_IN_PROGRESS`. 잠금 TTL은 AI 전체 timeout + 저장 + 응답 조립보다 길게 둔다(02 §5.1) | `quota`(횟수 검사·재확인), 두 인덱스(§9.1), 커밋 뒤 조립 순서 |
| NSU-86 다시 보기 | `Recommendations.latest(eventId, callerId)` | `ResultTable.findLatest`, 취소·시작된 행사도 볼 수 있는 접근 검사, `404 RECOMMENDATION_NOT_FOUND`. 응답은 같은 `views.assemble`이다. `GET`이라 계정별 한도는 커버리지가 요구하지 않는다. 단다면 `MEMORY_FALLBACK`이어야 02 §7 "다시 보기는 정상 응답한다"가 Redis 장애에도 맞는다 | 최신 결과 인덱스, `StoredResult`, `RecommendationViews` |
| NSU-87 재생 주소 | `Recommendations.audioUrl(...)` | `404 RECOMMENDATION_NOT_FOUND` → `409 RECOMMENDATION_OUTDATED` → `404 MUSIC_NOT_FOUND` 순서(02 §2.5). `ResultTable.findItem(resultId, musicId)`. 서명 포트와 `private/ai-samples/`의 `GetObject` 권한(runbook D2). 2026-12-07 [ADR 03](./03_event_recommendation_playback.md)으로 정했다(서명은 music의 `AudioUrls`, 재생 스위치, 재생 기록 표) | `UNIQUE (result_id, music_id)` |
| PR-B Audio 등록 | 곡 표의 `processing_status` | `PROCESSING` revision을 찾아 AI에 보내고 `ACTIVE`·`FAILED`로 바꾼다(music_upload/04 §4·§12). AI에 원본을 보내려면 S3 `GetObject` 권한이 필요하다(NSU-87과 같은 권한, 배포 전 사람 승인) | 없음. PR-A와 맞닿는 곳은 `JdbcMusicCatalog`의 ACTIVE 조건뿐이다. AI 입력 거절 처리(FAILED·곡 삭제·알림)는 music_upload/05(NSU-205)를 따른다 |
| NSU-201 AI 추천 켜기·AI 분석 동의 저장(Q2 = A) | `JdbcMusicCatalog`의 SQL 조각 상수 | 켜기·끄기 API와 동의 기록(시각·약관 버전)을 만든다. PR-A가 먼저 머지되면 fail-closed 조각을 실제 조건으로 바꾸고 통합 테스트를 더한다. 그 이슈가 먼저 머지되면 PR-A가 실제 조건을 쓴다 | 조각 상수 하나 |
| NSU-159 매핑 검증 | `KeyphraseVocabulary.VERIFIED_MAPPING_VERSION` | 검증된 버전을 넣는다. `MappingGate`는 바꾸지 않는다 | 관문 |
| NSU-97 삭제한 행사 보관 | 행사 완전 삭제 순서 | 행사를 완전히 지우기 전에 그 행사의 결과 곡 행 → 머리 행 순서로 지운다. 보관 기간이 하루보다 길어 하루 5회 계산에는 영향이 없다 | `ON DELETE` 없는 FK |
| NSU-103 곡 교체·삭제 | 곡 완전 삭제 | 곡 하나를 완전히 지울 때는 그 곡의 결과 곡 행만 다룬다. 머리 행과 다른 곡 행은 남긴다(최신 결과, 요청자, 생성 시각, 횟수 보존). 지운 곡이 `excludedCount`에 들어가게 하는 방법(곡 행을 남기고 `music_id`를 비우기, 머리 행에 저장 곡 수 두기 등)과 곡 행의 `music_id` 인덱스는 그 이슈가 정한다 | `ON DELETE` 없는 FK |
| NSU-167 탈퇴 | 탈퇴 ADR D4 표 | 두 표를 "남긴다"로 적는다(§12) | 자유 입력 칸 없는 결과 표 |
| NSU-122 검색창 즉시 추천 | `AiMusicSearch` | 정했다: `AiMusicSearch`를 패키지 밖에 열지 않고, 같은 패키지의 `Recommendations.search`가 `rank()`(매핑 관문 → AI 검색)를 쓴다([01](./01_instant_recommendation.md)) | `rank()` |
| NSU-158 시연 서버 쓰기 차단 | 공통 필터 | `403 DEMO_WRITE_NOT_ALLOWED`는 공통 필터가 한다. PR-A는 따로 검사하지 않는다 | — |
| 프론트 추천 결과 화면(이성범) | `frontend/src/features/matching/song-results.js`의 `CONDITION_LABELS` | 응답을 연결하기 전에 02 §2.3 값으로 맞춘다(NSU-63 "Eligibility 연결 전제") | 없음. PR-A는 프론트를 고치지 않는다 |
| 후보 상한(AI 측정, 02 §1) | Eligibility 창구 조회의 `IN (:ids)` | 후보 규모가 정해지면 `= ANY(CAST(:ids AS uuid[]))` 바인딩과 그 규모의 통합 테스트를 정한다(NSU-63 "Eligibility 연결 전제") | 이 PR의 새 조회는 `= ANY`다(§9.3) |

## 12. 보관과 탈퇴

**이 PR과 탈퇴는 결과 행을 지우지 않는다. 탈퇴와 행사 소프트 삭제가 와도 결과 행은 남고, 보여 줄 때만 거른다. 결과 표에는 탈퇴가 비울 칸이 없다. 보관 기간과 완전 삭제는 NSU-97(행사)·NSU-103(곡)이 정한다.**

탈퇴 때 남기는 것은 문서가 정했고, 보관 기간과 완전 삭제는 문서가 각 이슈에 맡겼다. 그래서 사람 판단 항목(J1)으로 묻지 않았다.

- 탈퇴 ADR(authentication/02) D8: "추천 생성 횟수는 추천 결과의 요청자와 생성 시각으로 세므로 그대로 유지된다." "그 표가 행사 값을 복제하면 같은 칸을 비우는 처리를 그 표를 만드는 이슈에서 더한다."
- SSOT `AUTH-162` 6: "추천 생성 횟수 집계에 필요한 값은 남긴다."
- 02 §4.2: "저장된 데이터는 지우지 않는다. 보여 줄 때만 거른다."
- 탈퇴 ADR D2: "이후 추천 다시 보기와 새로운 재생 주소 발급에서도 탈퇴한 아티스트의 곡을 제외한다." 탈퇴 뒤에도 결과가 남는다는 전제다.
- 탈퇴 ADR D8: "삭제한 행사의 일반 보관 기간과 완전 삭제는 NSU-97이 정한다." 곡 원본·권리 서류의 정리는 NSU-103과 연계한다(D2).
- 곡 행의 `music_similarity`는 행사 검색 문구와 곡을 비교한 추천 결과 값이다. SSOT `AI-038`이 30일 안에 지우게 한 곡의 임베딩·파생 오디오 특성(곡 자체의 특성)과 다르다. 곡을 완전히 지울 때 결과 곡 행을 어떻게 할지는 NSU-103이 정한다.

| 상황 | 결과 표 | 근거 |
|---|---|---|
| EVENT_PARTNER 탈퇴 | 사용자 행은 `WITHDRAWN`으로 남고 UUID를 유지한다. `requested_by` FK와 하루 횟수 계산이 그대로 맞는다 | D1, D8 |
| 행사 소프트 삭제(탈퇴로 인한 삭제 포함) | 행사 행은 남고 자유 입력 칸을 비운다. 결과 표는 행사의 코드 값, 검색 문구, 지문, ID만 복사했으므로 비울 칸이 없다. 칸 허용 목록 테스트가 이를 지킨다(§13.1) | D8 |
| ARTIST 탈퇴 | 결과의 곡 행은 남는다. 다시 볼 때 응답 조립이 계정 조건으로 뺀다(`excludedCount`) | D2, 02 §4.2 |
| 탈퇴와 겹친 생성 | 저장 트랜잭션은 계정 상태를 다시 보지 않는다. D3의 재확인·직렬화는 탈퇴가 파기하는 데이터의 규칙이다("쓰기가 먼저 커밋되면 탈퇴가 그 결과를 파기하고, 탈퇴가 먼저 커밋되면 쓰기가 데이터를 되살릴 수 없어야 한다"). 결과 표는 탈퇴가 남기는 데이터(D8)라 늦게 저장돼도 되살리는 데이터가 없다. NSU-167에 D4 표의 "남긴다" 행을 요청했다(2026-12-02). 탈퇴가 `users`의 유일 제약 칸을 바꾸면 FK 잠금 대기(§4.3)가 둘을 줄 세운다 | D3, D8 |
| 행사·곡 완전 삭제 | 지금은 없다. 행사는 NSU-97이 그 행사의 결과 행을 먼저 지우고, 곡은 NSU-103이 그 곡의 결과 곡 행만 다룬다(머리 행은 남긴다) | D8(보관 기간은 NSU-97), §11 |

- NSU-167에 요청한다(지휘 세션 경유): 탈퇴 ADR D4 표에 `recommendation_results`·`recommendation_result_items`를 "남긴다"로 적는다.

## 13. 테스트

### 13.1 원칙을 강제하는 테스트

| 원칙 | 테스트 |
|---|---|
| 검증되지 않은 매핑으로 AI를 부르지 않는다 | 통합: 관문을 열지 않으면 가짜 AI 요청 0건, `503`, 결과 행 0개 |
| `SearchQuery`는 관문만 만든다(G9) | 소스 스캔: `new SearchQuery(`가 `MappingGate.java`와 테스트에만 있다 |
| 곡 표 SQL은 `JdbcMusicCatalog`에만 있다 | 소스 스캔: `recommendation.result` 패키지에서 곡 표 이름이 `JdbcMusicCatalog.java`에만 있다 |
| AI를 기다리는 동안 DB 연결을 잡지 않는다 | 통합: 가짜 AI가 응답을 붙잡은 동안 Hikari 활성 연결 수가 요청 전과 같다 |
| CHECK 값이 enum과 같다 | 통합: `pg_get_constraintdef`로 읽은 허용 값이 Java enum과 같다(`EventGenresConstraintIntegrationTest` 방식) |
| 결과 표에 자유 입력 칸이 없다 | 통합: `information_schema.columns`의 두 표 칸 목록이 허용 목록과 같다 |
| 검색 문구는 1000자를 넘지 않는다 | 단위: 칸마다 가장 긴 선택지를 고른 `Keyphrase.of`가 1000자 이하다 |
| 로그에 AI 원문이 없다 | `LogSafetyChecker`(기존) + 단위: 실패 로그에 응답 본문·예외 메시지가 없다 |
| 계정별 한도가 실제로 걸린다 | 통합: 6번째 요청이 `429`이고 `Retry-After`가 180 이하다 |
| 저장 INSERT가 행사 행 잠금을 기다리지 않는다 | 통합: 다른 트랜잭션이 행사 행에 `PESSIMISTIC_WRITE`를 잡은 동안 저장이 끝난다 |
| 응답 조립의 읽기 횟수가 일정하다 | 통합: 아티스트 1명과 20명의 SQL 문장 수가 같다(`StatementCountingConfiguration`) |
| 같은 행사 1분·하루 5회가 PR-A만으로 지켜진다 | 통합: 같은 행사 연속 2회는 두 번째가 `429`이고 저장 행이 늘지 않는다(빈 결과 포함). 저장 단계 경쟁: 당일 결과 4행을 미리 넣고 계정별 한도에 2건 이상 여유를 둔 뒤, 서로 다른 행사의 두 요청이 모두 `quota.check`를 통과한 다음 동시에 저장하게 한다(테스트 대역으로 두 요청을 저장 직전에 맞춘다). 한 건만 `429`이고 최종 결과는 5행이다 |
| 추천에서 빠져야 할 곡을 AI에 다시 보내지 않는다 | 통합: AI 첫 응답 `429`의 `Retry-After` 대기 중 보낸 곡을 삭제하거나 권리 근거를 중단하는 커밋 → AI 요청 1건, `503`, 저장 0 |
| AI에 보내는 곡은 한 스냅숏의 판정이다 | 통합: 후보 읽기와 일정 읽기 사이에 다른 연결로 동의 철회(NSU-201 전에는 권리 근거 중단)와 일정 추가를 커밋해도 그 곡이 첫 AI 요청에 들어가지 않는다 |
| 재확인도 마감을 지킨다 | 통합: 재확인 직전에 연결 풀을 모두 빌려 고갈시키면 응답이 마감 전에 `503`이고 AI 요청 1건이다. 재확인을 늦추는 테스트 대역으로 한도를 넘겨도 같다 |
| 기다린 `Retry-After`를 다시 세지 않는다 | 단위(가짜 시계): 마감 25초, 연결+읽기 12초, 1초째 `429`(`Retry-After: 8`), 재확인 2초 → 두 번째 AI 요청을 보낸다 |
| 응답 조립은 한 스냅숏을 읽는다 | 통합: 곡 읽기와 프로필 읽기 사이에 다른 연결로 권리 중단과 프로필 재등록을 커밋해도 그 곡이 빠진다(읽기 사이에 커밋을 끼우는 테스트 대역) |

### 13.2 층별 테스트

- 순수 단위: `Ranking.fromAi` 8단계(단계마다 위반 1건), `retainActive`, 재시도 분류 표의 모든 줄과 마감 경계(같음, 1ms 넘음), `RecommendationView.of`(ACTIVE 없는 곡 제외, `MUSIC_REVISED`, 90일 경계, 추천 이유, `details` `{}`, `excludedCount`), `AiSearchProperties` 기동 검사.
- HTTP: JDK `HttpServer`로 만든 가짜 AI(`FakePortOneServer` 방식). 상태 코드, `Retry-After`, 읽기 timeout, 연결 거부, 본문 파싱 실패.
- Testcontainers 통합:

| 시나리오 | 기대 |
|---|---|
| 정상 | `201`, 머리 1행과 곡 행 저장, 응답 rank 1..n |
| 통과 0곡 | `201 []`, 저장(`result_version` NULL), AI 요청 0건 |
| 매핑 미검증 | `503 RECOMMENDATION_UNAVAILABLE`, AI 요청 0건, 저장 0 |
| AI `503` 두 번 | AI 요청 2건, `503`, 저장 0 |
| 읽기 timeout | AI 요청 1건, `504`, 저장 0 |
| 200 헤더와 본문 일부를 보낸 뒤 멈춤 | `504`, AI 요청 1건, 저장 0 |
| ARTIST의 PUBLIC 행사 `403`, PRIVATE 행사 `404` | 둘 다 계정별 한도 1건을 쓴다 |
| 취소·시작된 행사 | `409` |
| 잘못된 `eventId` | `400 INVALID_EVENT_ID` |
| 6번째 요청 | `429`, `Retry-After` 180 이하 |
| 계정별 한도의 Redis 장애 | `503 RATE_LIMIT_UNAVAILABLE`, AI 요청 0건 |
| AI 대기 중 행사 삭제(저장 전에 커밋) | 저장 1행, `404` |
| 저장 커밋 직후 행사 삭제(조립 전에 커밋) | 저장 1행, `201`, `isEventChanged = true` |
| AI 대기 중 행사 취소 | `201` |
| AI 대기 중 Eligibility 입력 변경 | `isEventChanged = true` |
| AI 대기 중 곡 삭제·revision 교체 | 저장에서 빠지고 rank를 다시 매긴다 |
| 재확인 뒤 INSERT 전 곡 변경(교차 심판 지적) | 옛 revision으로 저장되고, 응답은 `MUSIC_REVISED`이거나 제외 |
| AI 대기 중 아티스트 정지 | 저장에 남고 응답에서 빠진다. `excludedCount = 1` |
| Trust Profile 조합 실패 | 저장 1행, `500` |
| 저장 잠금 대기 3초 초과 | `503`, 저장 0 |
| 통과 곡의 `musicId` 중복 | `500`, AI 요청 0건 |

### 13.3 계약 02 §7

02 §7에 이 ADR의 결정을 테스트 기준으로 더했다(§16).

## 14. 공유 파일

| 파일 | 바꾸는 것 | 작성자 | PR 특이사항 |
|---|---|---|---|
| `global/exception/ErrorCode.java` | `RECOMMENDATION_UNAVAILABLE`(503), `RECOMMENDATION_TIMEOUT`(504, `HttpStatus.GATEWAY_TIMEOUT` 첫 사용) | 강석윤 | 다른 사람이 만든 파일 |
| `backend/.env.example` | `RECOMMENDATION_AI_BASE_URL=` 한 줄 | 강석윤 | 다른 사람이 만든 파일. 설정·배포 영향: 배포 환경에 이 값이 없으면 서버가 뜨지 않는다 |
| 전체 앱을 별도 JVM으로 띄우는 테스트(`LogStartupPrivacyTest` 등, `ForkedJvm`) | 자식 JVM 환경에 `RECOMMENDATION_AI_BASE_URL=http://127.0.0.1:1`(테스트용 루프백). `ForkedJvm`은 부모 환경을 비우므로 직접 넣는다. 대상은 `PORTONE_API_SECRET`을 넣는 테스트와 같다(`grep -rl PORTONE_API_SECRET src/test`) | 김동엽 | 운영의 필수값 검증은 유지한다 |
| `src/test/java/com/nsu/capstone/TestcontainersConfiguration.java` | `registry.add("recommendation.ai.base-url", () -> "http://127.0.0.1:1")` 한 줄. 이 설정을 쓰는 모든 `@SpringBootTest`가 기동한다. `identity-verification.*` 값을 넣는 선례와 같다 | 강석윤 | 다른 사람이 만든 파일 |
| `global/requestlimit/RequestBudget.java`, `config/user-request-limit.properties` | `RECOMMENDATION(OutagePolicy.REJECT)`과 설정 두 줄 | 김동엽 | NSU-89(`MUSIC`)도 같은 열거형·설정 끝에 더한다. rebase 때 둘 다 남긴다 |
| `event/recommendation/EventRecommendationInputService.java` | `currentFingerprint(eventId, callerId)` 추가(`EventAccess.load(…, VIEW)` 사용) | 김동엽 | — |
| `OpenApiDocsIntegrationTest`, `EventIntegrationTestBase` | 새 경로 문서 검사, `setUp`에서 곡 행 → 머리 행을 먼저 지운다 | 김동엽 | 덧붙이기만 한다(user_request_limit/00 공유 파일 규칙) |
| `backend/src/test/resources/lombok-style-files.txt` | 새 운영 파일 | 김동엽 | 다른 브랜치도 덧붙인다 |
| `docs/api/02_recommendation_trust_and_new_artist.md` | §16 | 김동엽 | 다른 브랜치도 고친다(§16) |

- `EligibilityFilter`는 고치지 않는다. 다른 브랜치가 이 파일을 고치므로, 쓰는 메서드(`filter`, `filterAccountAndCopyright`)의 모양이 바뀌면 rebase 때 맞춘다.
- `build.gradle`은 고치지 않는다. `RestClient`(`spring-web`)와 JDK `HttpClient`는 이미 쓰고 있다.
- 03 §8.1과 §9의 검사 순서 표에 추천 생성의 계정별 요청 한도 줄을 더했다(NSU-127 머지 뒤 main 병합, 2026-12-03). 기준은 02 §5다.

## 15. 구현 순서

1. 순수 함수: `MusicRevision`, `Ranking`(`fromAi` 8단계, `retainActive`), 재시도 분류, `RecommendationView.of`, `AiSearchProperties`.
2. `AiMusicSearch`와 가짜 AI 서버(HTTP 테스트).
3. `MappingGate`와 G9 소스 스캔 테스트.
4. 마이그레이션(번호를 지휘 세션에 알린 뒤, `music_id` FK 없이), `ResultTable`, 스키마 테스트.
5. `Recommendations`, `RecommendationViews`, 컨트롤러, 계정별 한도, OpenAPI, 통합 테스트(`@MockitoBean MusicCatalog`).
6. NSU-89 머지 뒤 rebase: `JdbcMusicCatalog`, `music_id` FK, 곡 표 통합 테스트.

- PR-A는 NSU-89가 머지된 뒤에 머지한다. `music_id` FK와 `JdbcMusicCatalog`가 곡 표를 쓰기 때문이다(접수 Q1 일정). 1~5는 기다리지 않는다.

## 16. 계약 변경

**02에 기능 변화 없는 명확화와 NSU-63이 정하기로 한 빈칸만 더했다. Breaking change는 없다. 같은 내용을 signup-terms-and-send-limits §1.6 표에도 한 줄 더했다.**

| 절 | 바꾼 것 |
|---|---|
| 머리 | 이 ADR 링크 |
| §0.1 | 계정별 요청 한도 줄 |
| §1 | 단계 순서(Trust Profile과 추천 이유는 저장 뒤 응답 조립이고, 조립에서 실패해도 저장·횟수에 든다), 0단계는 잠금보다 먼저, 통과 0곡이면 저장하고 횟수에 든다 |
| §1.0 | 매핑 미검증 응답(`503`, 저장·횟수 없음) |
| §1.1 | 결과 상한 100곡은 017 정책값이고 AI와 함께만 바꾼다 |
| §1.2 | `resultVersion` 형식과 `details` 검사 행, "호출 중 바뀐 곡"의 읽기 시점 |
| §4.1 | 상세 정보와 템포 비교 결과는 형식이 정해진 뒤 저장한다. 다시 볼 때 확인하는 조건에 현재 ACTIVE revision을 더했다 |
| §4.2 | 현재 ACTIVE revision이 없는 곡은 뺀다 |
| §5 | 새 행(매핑 미검증, 저장 잠금 대기, 계정별 한도, 한도 Redis 장애, `eventId` 형식), Trust Profile 행의 저장·횟수, 계정별 한도의 검사 순서, §5.4 안내, 멱등 키를 받지 않는다는 줄과 재요청 결과 |
| §5.3(새 절) | 계정별 요청 한도 |
| §5.4(새 절) | AI 재시도와 전체 시간 한도(§7.2 요약), 줄이 겹치면 "안 보냄"이 먼저, 보낸 곡의 자격이 바뀌면 다시 보내지 않음 |
| §7 | 위 결정의 테스트 기준 |
| signup-terms-and-send-limits §1.6 | Redis를 쓸 수 없을 때 표에 추천 생성 줄(막는다, `503 RATE_LIMIT_UNAVAILABLE`). 00 §8의 `RATE_LIMIT_UNAVAILABLE` 행이 이 표를 가리킨다 |

- 새로 적은 응답 코드는 모두 계약에 이미 있는 코드다. `RECOMMENDATION_UNAVAILABLE`·`RECOMMENDATION_TIMEOUT`은 02 §5에 있고 이 PR이 `ErrorCode`에 더한다(§14). `TOO_MANY_REQUESTS`·`RATE_LIMIT_UNAVAILABLE`·`INVALID_EVENT_ID`는 `ErrorCode`에 이미 있다.
- 다른 브랜치(NSU-127 행사 열람, NSU-89 곡 업로드)도 02를 고친다. 이 patch는 그 브랜치가 고친 줄을 건드리지 않는다. 먼저 머지된 쪽에 맞춰 rebase한다.

## 17. 확인한 사실

| # | 사실 | 확인한 곳 |
|---|---|---|
| 1 | 활성화일은 `users.created_at`을 조인해 읽는다. 활동명은 `SavedArtistProfile.name`이다. 프로필 이미지 칸은 없다 | `UserAccountRow(id, role, status)`, `ArtistProfiles.findByArtistIds`, 02 §3 |
| 2 | Hibernate 7.4.5의 `PESSIMISTIC_WRITE`는 PostgreSQL에서 `FOR NO KEY UPDATE`다 | Hibernate `PostgreSQLDialect`. 통합 테스트로 고정한다(§13.1) |
| 3 | `EventRecommendationInputService`와 02의 작성자는 김동엽이다 | `git log` |
| 4 | Spring Framework 7의 `JdkClientHttpRequestFactory`는 연결 timeout을 `HttpClient`에, 읽기 timeout을 팩토리에 둔다. I/O 오류는 `ResourceAccessException`으로 감싼다 | Context7 |
| 5 | `spring.jpa.open-in-view=false`다 | `application.properties` |
| 6 | `Keyphrase.mappingVerified()`가 있고 `VERIFIED_MAPPING_VERSION = 0`이다 | `event/domain/Keyphrase.java`, `KeyphraseVocabulary.java` |
| 7 | `EligibilityFilter.filterAccountAndCopyright`는 AI 추천 켜짐과 곡 삭제를 보지 않는다 | 그 메서드의 Javadoc |

## Context

NSU-63은 Spring과 AI 서버의 추천 연동이다. 접수에서 지휘 세션이 Q1 = A로 PR을 둘로 나눴다. PR-A는 추천 생성(이 ADR), PR-B는 Audio 등록이다.

이미 정해진 것은 다음과 같다.

- 응답 모양, 오류, 저장할 값, 다시 보기 규칙: 계약 02(SSOT `AI-MATCH-050`·`AI-MATCH-051`·`AI-MATCH-053`·`AI-MATCH-054`).
- 서버 사이 규칙: 서버 협의 010(실패·시간 초과), 015(곡 식별 쌍), 017(AI 곡 검색 API, 2026-11-10·2026-12-01 확정).
- 이 PR이 쓰는 부품: Eligibility(recommendation_eligibility/00), 검색 문구와 매핑 버전(recommendation_search_input/00), 행사 snapshot과 지문(event_management/05), 계정별 요청 한도(user_request_limit/00), 곡 표(music_upload/04, Proposed, NSU-89).

정해지지 않은 구조 축은 모듈 경계와 공개 진입점, 결과 저장 모델, 트랜잭션·실패 경계, 매핑 미검증 응답이었다. Linear priority가 High라 architect(checkpoint)로 구조가 다른 두 후보를 경쟁시켰다(engineering-router 2.2). 위험도는 HIGH다(Spring↔AI 연동, Flyway 마이그레이션, 동시성).

## Rationale

### 1. 매핑 미검증 응답

| 관점 | A. `503 RECOMMENDATION_UNAVAILABLE` (채택) | B. `201 []` | C. 새 오류 코드 |
|---|---|---|---|
| 정확성 | 검색하지 못한 것을 실패로 알린다. 02 §5·010과 맞다 | "조건에 맞는 곡이 없다"로 읽힌다. 02 §5 "빈 목록은 조건에 맞는 곡이 없을 때만 쓴다"와 어긋난다 | 정확하다 |
| 보안·개인정보 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | AI를 부르지 않아 바로 응답한다 | 같다 | 같다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | NSU-159가 검증된 버전을 넣으면 그대로 풀린다 | 같다 | 같다 |
| 운영 부담 | `WARN` 한 줄로 원인을 안다 | 0건이 정상처럼 보여 원인을 찾기 어렵다 | `WARN`과 새 코드를 관리한다 |
| 사용자 경험 | 기존 `503` 화면("잠시 후 다시")이다. 저장·횟수가 없어 하루 5회를 잃지 않는다 | "맞는 곡 없음"으로 잘못 안내하고 하루 5회 중 1회를 쓴다 | 화면에 새 분기가 생기지만 사용자가 할 일은 A와 같다 |
| 구현량 | 기존 코드 | 가장 적다 | 계약·`ErrorCode`·프론트 일이 는다 |

- A의 장점: 계약과 맞고, 사용자가 기회를 잃지 않는다. B의 장점: 구현이 가장 적고 화면이 늘 목록을 그린다. C의 장점: 원인이 응답 코드에 드러난다.
- A를 고른 이유: 정확성과 사용자 경험이 낫다. C는 화면이 할 일이 A와 같아 새 코드의 이득이 없다.

### 2. 계정별 한도의 Redis 장애 정책

| 관점 | A. `REJECT` (채택) | B. `MEMORY_FALLBACK` |
|---|---|---|
| 정확성 | Redis 장애 중 한도를 넘는 AI 호출이 생기지 않는다 | 서버 메모리로 센다. `capacity`가 서버 수보다 작으면 서버를 합친 수가 한도를 넘을 수 있고, 메모리 항목 상한이 차면 그 요청은 세지 않고 통과시킨다(user_request_limit/00 Rationale 6) |
| 보안·개인정보 | 장애 중에도 AI 남용을 막는다 | 장애 중 한도가 느슨해진다 |
| 성능 | 장애 중 바로 `503`이다 | 장애 중 메모리로 세고 다음 단계로 간다. NSU-88 뒤에는 잠금이 Redis라 거기서 `503`이다 |
| 메모리 | 메모리 카운터를 쓰지 않는다 | 계정별 메모리 카운터(상한 10,000개) |
| 확장성 | 서버 수와 관계없다 | 서버 수 설정(`server-count`)을 맞춰야 한다 |
| 운영 부담 | 장애 때 동작이 하나다(생성 불가) | NSU-88 전에는 장애 중에도 AI를 부르고, 뒤에는 잠금에서 막힌다. 두 단계를 알아야 한다 |
| 사용자 경험 | `503 RATE_LIMIT_UNAVAILABLE` | NSU-88 전에는 장애 중에도 생성된다. NSU-88 뒤에는 `503 RECOMMENDATION_UNAVAILABLE`로 A와 같다 |
| 구현량 | 차이 없음(상수의 정책 값만 다르다) | 차이 없음 |

- A의 장점: 장애 중에도 AI 호출 상한이 지켜지고 동작이 하나다. B의 장점: NSU-88 전에는 Redis 장애 중에도 생성된다.
- A를 고른 이유: user_request_limit/00의 기준("`REJECT`: 요청마다 외부 비용이 들거나 어차피 Redis가 필요한 요청이다")에 두 조건 모두 맞는다. B의 사용자 경험 이점은 NSU-88이 붙으면 사라진다.

### 3. 트랜잭션 경계

| 관점 | A. 바깥 트랜잭션 없음, 저장만 짧게 (채택) | B. `@Transactional` 하나 | C. 비동기 `202` |
|---|---|---|---|
| 정확성 | 저장 직전 재확인(G6)으로 호출 중 바뀐 곡을 뺀다 | 한 트랜잭션이어도 `READ COMMITTED`라 호출 중 변경을 막지 못한다 | 계약(02 §0.1 동기 `201`)과 어긋난다 |
| 보안·개인정보 | 차이 없음 | 차이 없음 | 결과를 묻는 경로가 하나 더 생긴다 |
| 성능 | AI 대기 중 DB 연결 0개 | AI 대기(최대 25초) 동안 연결 하나를 잡는다. 동시 생성이 풀 크기를 넘으면 다른 API도 연결을 기다린다 | 요청 스레드를 바로 돌려준다 |
| 메모리 | 차이 없음 | 차이 없음 | 작업 큐가 생긴다 |
| 확장성 | 동시 생성 수가 DB 풀에 묶이지 않는다 | 동시 생성 수가 풀 크기에 묶인다 | 가장 좋다 |
| 운영 부담 | 단계마다 실패 경계가 분명하다 | 긴 트랜잭션이 잠금과 vacuum에 부담을 준다 | 작업 상태·재시도·정리를 운영해야 한다 |
| 사용자 경험 | 한 번 기다리면 결과가 온다 | 같다 | 화면이 결과를 다시 물어야 한다 |
| 구현량 | 중간 | 가장 적다 | 가장 많다 |

- A의 장점: 연결을 잡지 않고 실패 경계가 분명하다. B의 장점: 코드가 가장 짧다. C의 장점: 요청 스레드와 연결을 모두 오래 잡지 않는다.
- A를 고른 이유: 성능과 확장성이 낫고 계약을 지킨다. B는 `EligibilityFilter` Javadoc("AI 호출과 같은 DB 트랜잭션 안에서 부르지 않는다")을 어긴다.

### 4. 현재 ACTIVE revision이 없는 곡

| 관점 | A. 뺀다 (채택) | B. 남기고 `MUSIC_REVISED` |
|---|---|---|
| 정확성 | 02 §4.2 "들을 수 없게 된 곡은 목록에서 뺀다"와 맞다 | `MUSIC_REVISED`는 들을 수 있는 새 revision을 뜻하는데 그런 revision이 없다 |
| 보안·개인정보 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 새 revision이 ACTIVE가 되면 다시 볼 때 `MUSIC_REVISED`로 돌아온다 | 같다 |
| 운영 부담 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 재생할 수 없는 카드를 보이지 않는다. 뺀 수는 `excludedCount`로 안다 | 재생 버튼이 실패하는 카드가 보인다 |
| 구현량 | 제외 규칙 한 줄 | NSU-87이 이 경우만의 오류를 더해야 한다 |

- A의 장점: 계약과 맞고 화면이 단순하다. B의 장점: 곡이 잠시 사라지지 않는다.
- A를 고른 이유: 정확성과 사용자 경험이 낫고, 뒤 이슈(NSU-87)에 일을 넘기지 않는다.

### 5. 통과 0곡 결과를 저장하고 하루 횟수에 넣는다

**저장한다. 저장한 결과는 하루 횟수에 든다.**

- 저장하는 이유: 다시 보기는 "그 행사의 가장 최근 추천 결과만" 보여 준다(02 §0.1). 저장하지 않으면 방금 빈 결과를 받은 사용자가 다시 보기에서 그 전 결과를 본다. 재생 주소의 최신 결과 판정(02 §2.5 `409 RECOMMENDATION_OUTDATED`)도 화면에 보인 결과와 달라진다.
- 횟수에 드는 이유: 02 §5.2 "결과를 저장한 생성만 센다. 기준은 HTTP 응답 코드가 아니라 결과를 저장했는지다", SSOT `AI-MATCH-050` v1.14 "저장된 추천 결과로 센다". 빈 결과만 빼려면 이 기준을 바꿔야 한다.

| 관점 | A. 저장하고 센다(채택) | B. 저장하고 세지 않는다 | C. 저장하지 않는다 |
|---|---|---|---|
| 정확성 | 다시 보기가 방금 받은 결과다 | 같다 | 다시 보기가 그 전 결과를 보인다 |
| 문서 | 02 §5.2·`AI-MATCH-050` 그대로 | 횟수 기준을 바꾼다(SSOT 변경) | 02 §0.1 "가장 최근 결과"와 어긋난다 |
| 보안·비용 | AI를 부르지 않는다 | 같다. 반복 요청은 계정별 한도(§5)가 묶는다 | 같다 |
| 성능 | 머리 행 1개 INSERT | 같고, 횟수 쿼리에 조건이 하나 는다 | 쓰기 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음(계정별 한도로 1시간 25행 이하) | 차이 없음 | 차이 없음 |
| 운영 부담 | 차이 없음 | 횟수 기준이 둘이 된다 | 차이 없음 |
| 사용자 경험 | 조건에 맞는 곡이 없는 행사에서 다시 누르면 하루 5회를 쓴다. 같은 행사는 1분 간격이다 | 횟수를 쓰지 않는다 | 빈 결과 뒤 다시 보기에서 옛 목록이 보인다 |
| 구현량 | 가장 적다 | 횟수 쿼리와 인덱스 조건이 는다 | 적다 |

- A를 고른 이유: 정확성과 문서 일치에서 앞서고, B의 사용자 경험 이점은 SSOT 변경(Human Confirm)이 있어야 얻는다. 사용자 경험 비용은 Consequences에 남긴다.

## Synthesis decision

- 교차 심판: **Codex**(gpt-6.2-sol, high). `arena-judge.sh`로 실행했고 후보는 A·B로만 보였다. Opus 대체가 아니다.
- 기반: **후보 1**(공개 인터페이스를 가장 작게). 심판 점수와 합성자 채점이 같은 결론이다.
- 두 후보는 큰 모양에서 같았다. 머리와 곡 행 표, 트랜잭션 없는 흐름, 트랜잭션 밖 AI 호출, 커밋 뒤 "저장 결과 + 현재 값" 조립, 곡 표 SQL 한 파일, 동의 fail-closed, 매핑 미검증 `503`이다.
- 갈린 곳은 표면 크기(후보 1: public 0개 한 패키지, 후보 2: 하위 패키지 5개와 public 타입 여럿), NSU-88 이음새(후보 1: `generate` 안의 두 자리, 후보 2: `GenerationGuard`), 곡 표가 없을 때의 전략이다.

| 기준 | A(후보 1) | B(후보 2) |
|---|---|---|
| 계약 충실도 | 3 | 3 |
| 트랜잭션·실패 경계 | 3 | 2 |
| 모듈 경계와 소유권 | 3 | 4 |
| 인터페이스 깊이 | 4 | 2 |
| 영속성 모델과 확장 | 3 | 3 |
| 단순성·테스트 가능성 | 4 | 3 |
| **합계** | **20** | **17** |

### 옮겨 심은 것(graft)

| # | 출처 | 내용 |
|---|---|---|
| G1 | 후보 2 | `created_at`은 저장 트랜잭션 안에서 `Clock`으로 정한다. 최신 조회 인덱스는 `(event_id, created_at DESC, id DESC)`다 |
| G2 | 후보 2 | AI 호출 직전 `musicId` 중복 검사(어기면 `500`) |
| G3 | 후보 2·심판 | 결과 표의 음악 조건 칸은 `events`와 같은 타입과 CHECK, `passed_conditions`는 허용 값 CHECK |
| G4 | 심판 | 컨트롤러에 `@PreAuthorize`를 달지 않는다. 역할·소유자 판정은 snapshot이 한다 |
| G5 | 심판 | 재시도 규칙을 010에 맞춘다(최대 1회, `retryable` 1차 기준이라 명시적 `retryable = false`는 상태와 관계없이 다시 보내지 않는다, 전체 마감). 010에 없는 본문 없는 `502`·`504`는 다시 보내지 않는 쪽으로 Spring이 정한다 |
| G6 | 심판 | 재확인의 읽기 시점: 저장 트랜잭션 안, INSERT 직전 `catalog.facts` 한 번 |
| G7 | 심판 | 결과 상한 100은 017 정책값이다. 설정으로 두되 AI와 함께만 바꾼다. DDL CHECK에 넣지 않는다 |
| G8 | 합성 | `details` 칸을 PR-A에서 만들지 않는다. 파서는 키가 있고 값이 `null`인지만 본다 |
| G9 | 심판 | `SearchQuery`를 `MappingGate`만 만든다는 규칙을 소스 스캔 테스트로 강제한다 |

### 심판이 두 후보 모두 놓쳤다고 본 것

| 지적 | 반영한 곳 |
|---|---|
| 권한 순서: `@PreAuthorize`가 먼저면 PRIVATE에도 `403`이 나간다. 한도를 다 쓴 계정은 `404`·`403`·`409`보다 `429`를 먼저 받는다 | G4, §5, 02 §5 |
| 재시도와 마감의 우선순위 | G5, §7.2, 02 §5.4 |
| 재확인 읽기와 커밋 사이의 변경 | G6, §4.2, §13.2 |
| 저장 전후 실패의 의미(02 §1과 §4.1의 순서, 조립 실패 `500`의 횟수, 조립 실패와 겹친 삭제) | §10.1, 02 §1·§5 |
| 결과 상한과 `details`. 템포 비교가 생기면 생성 당시 값을 저장해야 한다 | G7, G8, §8, Consequences |

### 버린 것

- 후보 2의 `GenerationGuard`·`PassThroughGenerationGuard`: 쓰임이 하나뿐인 미래용 추상화다. NSU-88은 `generate`의 두 자리에 직접 붙인다.
- 후보 2의 빈 구현(`NoMusicTableYet`)과 교체를 강제하는 구조 테스트: PR-A는 NSU-89 머지 뒤에 머지한다. 그 구조 테스트는 NSU-89 PR의 CI를 깨뜨려 다른 세션에 일을 넘긴다.
- 후보 2의 `music_id` FK 없음과 `artist_id` 저장: 레포 관례(FK, `ON DELETE` 없음)와 단일 출처를 따른다.
- 후보 2의 커밋 뒤 결과 재조회: `ResultTable.insert`가 돌려주는 `StoredResult`로 같은 조립을 부른다. 원본이 같은 타입이라 어긋날 길이 없다.
- 후보 2의 하위 패키지 여러 개: public 표면만 늘린다.

### grill에서 바꾼 것

| 항목 | 합성안 | 이 ADR | 이유 |
|---|---|---|---|
| 한도 장애 정책 | `MEMORY_FALLBACK` | `REJECT` | Rationale 2 |
| ACTIVE revision 없는 곡 | 정하지 않음 | 뺀다 | Rationale 4 |
| 보관·파기(J1) | 사람 판단 항목 | 문서가 정했다 | §12 |
| 핸들러 메서드 | package-private | public + 6번째 요청 `429` 테스트 | 한도 advice가 CGLIB 프록시로 가로챈다(§5) |
| `keyphrase` 칸 | 정하지 않음 | `VARCHAR(1000)` + 길이 테스트 | 레포 표에 `TEXT` 칸이 없다(§9.1) |
| CHECK | 허용 값 CHECK | V5·V14와 같은 CHECK | G3을 구체화했다 |
| UUID 형식 검사 | 기존 상수 재사용 | 컨트롤러 안 상수 | `EventController`의 상수가 private이다 |
| 활성화일 | 정하지 않음 | `users.created_at` 조인 | `UserAccountRow`에 생성 시각이 없다 |
| `matching.details` | 정하지 않음 | `{}` | 02 §2.4, 00 §3 |
| `fingerprint_version` | SMALLINT | SMALLINT, CHECK ≥ 1, 지금 값은 1 | 지문 형식이 바뀔 때(event_management/05 R4) 옛 결과와 비교 규칙을 나눌 자리 |
| NSU-89 ADR 요청 | "칸의 소유자" 표에 읽는 쪽을 적어 달라고 요청 | 요청하지 않음 | 그 표에 이미 "NSU-63 후보"·"NSU-63"이 있다(§9.3) |

### 설계 리뷰 1회차에서 바꾼 것 (cycle 20261202T115749Z-67e4c52d)

| 지적 | 바꾼 것 | 자리 |
|---|---|---|
| NSU-88 전에 공개한 생성이 같은 행사에 결과를 연달아 저장한다 | 같은 행사 1분·하루 5회(02 §5.2)를 이 PR이 DB로 한다(AI 전 검사 + 저장 트랜잭션 재확인). NSU-88은 Redis 생성 잠금만 더한다. 시연 서버 공개 배포는 NSU-88 뒤 | §1 11번, §2.4, §4, §10, §11, §13.1 |
| 재시도 대기 중 추천에서 빠진 곡을 AI에 다시 보낸다 | 다시 보내기 직전에 보낸 곡의 상태와 계정·권리를 읽고, 바뀌었으면 다시 보내지 않고 `503` | §7.2, 02 §5.4 |
| 응답 조립이 서로 다른 시점의 값을 섞는다(구조 지적) | 다섯 읽기를 읽기 전용 `REPEATABLE READ` 트랜잭션 하나로 묶는다 | §4.1 9번, §10.2 |
| 롤백 계획이 결과와 횟수 원본을 지운다 | 앱만 되돌리고 표는 남긴다. 표 제거는 새 마이그레이션으로 | §9.2 |
| 곡 하나의 완전 삭제가 다른 곡의 결과까지 지운다 | 행사 삭제와 곡 삭제의 지침을 나눴다. 곡 삭제는 그 곡의 결과 곡 행만 다루고 머리 행을 남긴다 | §1 14번, §11, §12 |
| 헤더 수신 뒤 읽기 timeout이 `503`으로 분류된다 | 시도별 읽기 기한으로 분류한다(spring-web 7.0.9 `TimeoutHandler` 확인) | §7.2, §13.2 |
| 필수 AI 주소가 앱 기동 테스트에 없다 | 공통 테스트 설정과 별도 JVM 환경에 루프백 주소를 넣는다 | §14 |

### 설계 리뷰 2회차에서 바꾼 것 (full 재리뷰, 같은 cycle)

| 지적 | 바꾼 것 | 자리 |
|---|---|---|
| 첫 AI 전송 전 철회가 반영되지 않는다(후보·계정·일정 읽기가 서로 다른 시점) | 1회차 "재시도 전 확인"과 같은 종류라 그 경우만 고치지 않고 일반화했다. AI에 보내는 곡 집합은 시도마다 한 DB 스냅숏의 판정이어야 하고, 판정과 전송 사이에 DB·네트워크 대기가 없다. 첫 시도는 수집 스냅숏(2·3번을 `REPEATABLE READ` 하나로), 재시도는 새 스냅숏 재확인. 판정과 전송 사이 수 ms의 메모리 계산 중 커밋된 철회는 경계로 남기고 저장 재확인·응답 조립이 뺀다 | §4.1, §7.2, §13.1 |
| 재시도 자격 조회가 마감을 넘길 수 있다 | 재확인도 같은 마감 안에서 하고, 끝난 뒤 남은 시간을 다시 잰다(지났으면 `504`, 한 시도에 모자라면 `503`) | §7.2, 02 §5.4 |
| 저장 커밋 뒤 행사 삭제가 `404`로 바뀐다(계약은 저장 시점) | 행사 삭제 여부를 저장 트랜잭션에서 읽어 생성 상태 코드를 정한다. 조립의 지문 읽기는 `isEventChanged`에만 쓴다 | §4.1, §4.2, §10.2 |
| 하루 5회 동시성 테스트를 계정별 한도가 가린다 | 당일 4행을 미리 넣고 계정별 한도에 여유를 둔 뒤, 두 요청이 모두 `quota.check`를 통과하고 저장에서 경쟁하게 한다 | §13.1 |

### 설계 리뷰 3회차(확인 1회차)에서 바꾼 것

마감 지적이 2회차(재확인 시간)와 3회차(연결 풀 대기)에 연달아 나왔다. 같은 종류라 연결 풀 대기만 고치지 않고 규칙을 일반화했다. 첫 전송 뒤의 모든 대기 단계는 상한이 정해져 있고, 그 단계에 들어가기 전에 남은 단계의 상한 합이 마감 안에 드는지 확인한다(§7.2 "마감 예산"). 각 단계가 자기 설정(Hikari `connectionTimeout` 등)으로 끝나기를 믿지 않고, 호출하는 쪽이 기다리는 시간을 직접 자른다.

| 지적 | 바꾼 것 | 자리 |
|---|---|---|
| 재확인의 DB 연결 대기가 Hikari `connectionTimeout`(기본 30초)이라 마감을 넘길 수 있다 | 재확인을 가상 스레드에서 돌리고 호출하는 쪽은 `Future.get(재확인 한도)`로만 기다린다. 넘기면 결과를 버리고 `503`이다 | §7.2, §13.1 |
| 재확인 뒤 식에 이미 기다린 `Retry-After`를 다시 더한다 | `Retry-After`는 대기 전 판정에만 넣는다. 재확인 뒤에는 `지금 + 연결 timeout + 읽기 timeout ≤ 마감`만 본다 | §7.2, 02 §5.4, §13.1 |

## Consequences

- 시연 서버에 추천 생성을 공개하는 배포는 NSU-88(생성 잠금) 머지 뒤에 한다. 그 전에는 같은 사용자의 동시 요청이 둘 다 AI를 부를 수 있다. 저장과 횟수는 재확인이 지킨다(§11).
- 다시 보내기 전 확인 때문에 재시도 한 번에 DB 읽기 2번이 는다.

- AI 추천 켜기 저장 이슈(Q2 = A)가 머지되기 전에는 모든 생성이 `201 []`이다. 그 뒤 NSU-159 전에는 통과 곡이 있으면 `503`이다. 시연에서 추천 목록을 보이려면 두 이슈가 모두 필요하다. 12-12 시연에 추천 장면을 넣을지는 12-05에 정한다(Q3).
- 배포 환경에 `RECOMMENDATION_AI_BASE_URL`이 없으면 서버가 뜨지 않는다(PR 특이사항).
- `https` 강제와 timeout 값은 `shortcut:`이다. 017 C12가 합의되고 AI 처리 시간을 측정하면 다시 본다.
- Redis 장애 중에는 추천 생성이 `503 RATE_LIMIT_UNAVAILABLE`이다. 서버가 뜬 직후 첫 탐침 전에도 그렇다.
- 재확인 뒤 커밋 전에 바뀐 곡은 옛 revision으로 저장된다. 응답 조립이 `MUSIC_REVISED` 또는 제외로 처리한다.
- 결과 표는 NSU-97이 보관 기간을 정할 때까지 자란다. 사용자당 하루 머리 행 5개와 곡 행 최대 500개다.
- 저장 뒤 Trust Profile 조합 실패는 `500`이고 하루 횟수 1회를 쓴다.
- 조건에 맞는 곡이 없는 행사에서 다시 생성하면 빈 결과도 하루 5회를 쓴다(Rationale 5). NSU-201이 머지되기 전에는 모든 생성이 빈 결과다.
- Eligibility 창구 조회의 `IN (:ids)`는 후보 규모가 정해질 때 다시 본다(§11).
- 템포 비교와 상세 정보가 생기면 생성 당시 값을 저장하는 칸을 더하고, 다시 볼 때 다시 계산하지 않는다(02 §2.2). NSU-63 범위에 남는다(서버 협의 018 결정 2.4). PR-A는 형식이 정해지지 않아 미루고, 017 상세 schema(미결정 10)가 정해진 뒤 NSU-63의 다음 PR에서 AI 담당과 정한다. 그래서 PR-A 커밋 꼬리말은 `Refs: NSU-63`이다.
- 지문 형식을 바꾸는 이슈(R4)는 `fingerprint_version`별 비교 규칙을 함께 정해야 한다. 정하지 않으면 옛 결과가 모두 `isEventChanged = true`가 된다.
- 한 경로에 한도가 둘이라 `429`가 연달아 날 수 있다. 화면 동작은 같다(user_request_limit/00 Rationale 7).
- `artist.profileImageUrl`은 NSU-130이 채운다(ADR profile_image/00 D11). 이미지 조회나 서명이 실패해도 추천 응답은 그대로이고 그 칸만 `null`이다.
- PR-A는 NSU-89 머지 뒤에 머지한다.
- DB 문장 timeout이 없고(#316에서 다룬다), 연결 획득 대기가 Hikari 기본 30초라(NSU-175) 수집 스냅숏과 저장 트랜잭션은 AI 전체 마감보다 오래 걸릴 수 있다. 마감 예산은 첫 전송 뒤의 대기만 자르고, 재확인만 `Future.get`으로 자른다(§7.2). 기존 DB 설정이라 이 PR에서 바꾸지 않는다.
- AI 호출에 서버 전체의 재시도 예산과 동시 호출 상한이 없다. AI가 느려지면 요청 스레드가 읽기 timeout만큼 묶인다. 호출 수는 사용자별 한도(공용 한도, 같은 행사 1분, 하루 5회)와 NSU-88 잠금만 줄인다. 호출량을 측정하면 다시 본다.
- 연결이 거부되면 JDK `HttpClient`가 한 시도 안에서 연결을 한 번 더 시도할 수 있다. 요청이 AI에 닿지 않은 실패라 같은 요청을 두 번 처리하지 않는다.

## Excluded

| 뺀 것 | 이유 |
|---|---|
| 템포 비교 결과 칸과 `TEMPO` 추천 이유 | 02 §2.2: 검증된 템포 기준이 없으면 비교 결과와 일치 문장을 만들지 않는다. AI 응답의 `details`는 기능 제공 전까지 `null`이고(017 "2026-12-01 확정 내용" 3), BPM·Rhythm은 017의 제외 범위다. 기준과 결과 형식은 017 상세 schema(미결정 10)가 정해진 뒤 AI 담당과 정한다 |
| `details` 칸 | G8. 늘 NULL인 칸과 레포 첫 JSONB 선례를 지금 만들지 않는다. schema가 정해지면 NULL 칸을 무중단으로 더한다 |
| `GenerationGuard` | Synthesis decision "버린 것" |
| 결과 표의 `artist_id` | `music.artist_id`에서 읽는다 |
| 생성 이력 API, 결과 캐시 | 계약에 없다 |
| 비동기 생성 | 02 §0.1(동기 `201`) |
| 남은 시간 기반 timeout | 017 C2 미합의 |
| 공유 `RestClient.Builder` 빈 | NSU-161 |
| Redis 하루 횟수 카운터 | 02 §5.2: 저장한 결과로 센다 |
| `Retry-After` 없는 `503` 재전송의 jitter | 재전송은 최대 1회이고, 사용자별 한도와 NSU-88 잠금이 동시 재전송을 줄인다. 넣으면 02 §5.4의 대기 식과 마감 판정 테스트가 무작위 값에 묶인다. 호출량을 측정한 뒤 다시 본다(backend-verify 질문, 2026-12-03) |

## Reused

경로는 `backend/src/main/java/com/nsu/capstone/` 아래다.

| 재사용 | 쓰는 곳 |
|---|---|
| `event/recommendation/EventRecommendationInputService` | 행사 snapshot(권한, 상태, Eligibility 입력, 음악 조건, 지문). `currentFingerprint`만 더한다 |
| `recommendation/eligibility/application/EligibilityFilter` | 생성의 `filter`, 응답 조립의 `filterAccountAndCopyright` |
| `trust/profile/application/TrustProfileQueryService` | `findByArtistIds` |
| `artist/profile/ArtistProfiles` | `findByArtistIds`(활동명) |
| `event/domain/Keyphrase`, `MusicConditions`, `CanonicalDigest` | 검색 문구, 매핑 판정(`mappingVerified`), 지문 |
| `global/logging/RequestIdInterceptor` | AI 요청의 `X-Request-Id` |
| `identity/support/UuidV7Generator` | 결과 ID |
| `event/application/EventRegistrationService` | `TransactionTemplate`로 트랜잭션을 나누는 방식 |
| `verification/identity/PortOneIdentityVerificationProvider` | 원인 사슬 분류(`causeOf`) |
| `verification/identity/IdentityVerificationConfig` | `RestClient.builder()`와 `@PropertySource` 설정 방식 |
| `global/requestlimit/` | `@UserRequestLimit`, `RequestBudget`, `OutagePolicy.REJECT` |
| 테스트: `FakePortOneServer`, `StatementCountingConfiguration`, `EventGenresConstraintIntegrationTest`, `LogSafetyChecker`, `UserRequestLimitCoverageIntegrationTest`, `EventRowLockIntegrationTest` | 가짜 AI 서버, SQL 문장 수, CHECK 대조, 로그 검사, 한도 커버리지, 행 잠금 |

- 새로 만드는 것: `AiMusicSearch`(AI 곡 검색 client가 레포에 없다. PortOne client는 재시도·마감 규칙이 달라 방식만 가져온다), `ResultTable`(새 표), `MusicCatalog`(곡 쪽 읽기 포트가 없다, §9.3).

## Rejected Alternatives

| 버린 안 | 이유 |
|---|---|
| 단계마다 public 서비스와 하위 패키지(후보 2) | 호출자가 알아야 할 개념과 public 표면이 늘어난다(심판: 인터페이스 깊이 2점) |
| `@Transactional` 하나로 묶기 | Rationale 3 |
| 비동기 `202` | 02 §0.1 동기 `201` |
| 곡 쪽 public 읽기 포트 | music_upload/04가 포트를 두지 않았다(§9.3) |
| 매핑 미검증에 `201 []` 또는 새 코드 | Rationale 1 |
| `MEMORY_FALLBACK` | Rationale 2 |
| ACTIVE revision 없는 곡을 `MUSIC_REVISED`로 남기기 | Rationale 4 |
| 공유 `RestClient.Builder` 빈 | NSU-161 |
| `GenerationGuard`, 빈 곡 표 구현 | Synthesis decision "버린 것" |

## 외부 공개 API 검토

해당 없음. 연동 대상이 팀 AI 서버(`NSU_CAPSTONE_AI`)다.

package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON;
import static org.springframework.http.MediaType.TEXT_PLAIN;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.aiserver.AiServerAuth;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.music.domain.RightsBasis;
import com.nsu.capstone.recommendation.eligibility.domain.MusicCandidate;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;

/** 검색창 즉시 추천 `POST /api/v1/instant-recommendations`(02 §8). 곡 표는 NSU-89 전이라 대역을 둔다. */
@TestPropertySource(properties = "recommendation.instant.max-concurrent=1")
class InstantRecommendationApiIntegrationTest extends EventIntegrationTestBase {

    private static final FakeAiServer AI = startAi();

    private static final String CHOSEN = """
            {"genres":["POP"],"mood":"ENERGETIC"}""";

    /** 서버 협의 017의 AI 오류 본문 모양이다. */
    private static final String RETRYABLE_ERROR = """
            {"code":"MODEL_UNAVAILABLE","message":"Model is loading.","retryable":true,"requestId":"req-example"}""";

    @MockitoBean
    private MusicCatalog catalog;

    /** 매핑 버전이 검증되기 전이라 AI까지 가는 시험만 관문을 연다. */
    @MockitoSpyBean
    private MappingGate mappingGate;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private DataSource dataSource;

    private final Map<UUID, MusicCandidate> candidates = new LinkedHashMap<>();
    private final Map<UUID, MusicFacts> facts = new LinkedHashMap<>();

    @TestBean
    private AiMusicSearch aiSearch;

    static AiMusicSearch aiSearch() {
        return AiMusicSearch.create(
                new AiSearchProperties(
                        AI.baseUrl(),
                        Duration.ofSeconds(10),
                        Duration.ofSeconds(10),
                        Duration.ofSeconds(180),
                        Duration.ofSeconds(5),
                        100),
                AiServerAuth.withoutToken());
    }

    @BeforeEach
    void prepareSongs() {
        AI.reset();
        when(catalog.activeCandidates()).thenAnswer(invocation -> List.copyOf(candidates.values()));
        when(catalog.facts(anyCollection())).thenAnswer(invocation -> {
            Collection<UUID> asked = invocation.getArgument(0);
            return facts.entrySet().stream()
                    .filter(entry -> asked.contains(entry.getKey()))
                    .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        });
    }

    /** 일정을 등록하지 않은 아티스트다. 행사 조건을 평가하지 않아 곡이 통과한다. */
    @Test
    void answersAnEventPartnerWithOnlyTheRankedSongsAndTheirCurrentValues() throws Exception {
        User artist = artistWithProfile("노을밴드");
        UUID first = song(artist, "첫 곡");
        UUID second = song(artist, "둘째 곡");
        openTheMappingGate();
        AI.respond(200, ranking(Map.entry(second, 91.5), Map.entry(first, 80.0)));

        search(CHOSEN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").value(aMapWithSize(2)))
                .andExpect(jsonPath("$.isPlaybackEnabled").value(false))
                .andExpect(jsonPath("$.recommendations.length()").value(2))
                .andExpect(jsonPath("$.recommendations[0]").value(aMapWithSize(11)))
                .andExpect(jsonPath("$.recommendations[0]").value(hasKey("playbackToken")))
                .andExpect(jsonPath("$.recommendations[0].playbackToken").value(nullValue()))
                .andExpect(jsonPath("$.recommendations[1].playbackToken").value(nullValue()))
                .andExpect(jsonPath("$.recommendations[0]").value(hasKey("isNewArtist")))
                .andExpect(jsonPath("$.recommendations[0]").value(hasKey("trustProfile")))
                .andExpect(jsonPath("$.recommendations[0].rank").value(1))
                .andExpect(jsonPath("$.recommendations[0].musicId").value(second.toString()))
                .andExpect(jsonPath("$.recommendations[0].music.title").value("둘째 곡"))
                .andExpect(jsonPath("$.recommendations[0].artist.name").value("노을밴드"))
                .andExpect(jsonPath("$.recommendations[0].availability").value("AVAILABLE"))
                .andExpect(jsonPath("$.recommendations[0].matching.musicSimilarity")
                        .value(92))
                .andExpect(jsonPath("$.recommendations[0].matching.reasons[1].text")
                        .value("계정·저작권 조건을 통과했습니다. 행사 일정·지역·예산 조건은 확인하지 않았습니다."))
                .andExpect(jsonPath("$.recommendations[0].eligibility.passedConditions")
                        .value(contains("ACCOUNT_ACTIVE", "COPYRIGHT_SATISFIED")))
                .andExpect(jsonPath("$.recommendations[1].musicId").value(first.toString()));

        assertThat(AI.requests()).hasSize(1);
    }

    @Test
    void refusesAnArtistWithoutSpendingTheRequestLimit() throws Exception {
        User artist = artistWithProfile("노을밴드");

        searchAs(artist, CHOSEN)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        assertThat(redis.hasKey(limitKey(artist))).isFalse();
    }

    @Test
    void refusesTheEleventhSearchInARowWithTheAccountLimit() throws Exception {
        for (int spent = 0; spent < 10; spent++) {
            search(CHOSEN).andExpect(status().isOk());
        }

        String retryAfter = search(CHOSEN)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"))
                .andReturn()
                .getResponse()
                .getHeader("Retry-After");
        assertThat(Long.parseLong(retryAfter)).isBetween(1L, 1800L);
    }

    @Test
    void refusesASecondSearchOfTheSameAccountWhileTheFirstIsWaitingForTheAi() throws Throwable {
        whileAFirstSearchWaitsForTheAi(() -> search(CHOSEN)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"))
                .andExpect(header().string("Retry-After", "1")));
    }

    @Test
    void leavesOutASongWhoseAudioChangedWhileTheAiWasRankingAndRanksTheRestFromOne() throws Exception {
        User artist = artistWithProfile("노을밴드");
        UUID revised = song(artist, "음원을 바꾼 곡");
        UUID kept = song(artist, "남는 곡");
        openTheMappingGate();
        String body = ranking(Map.entry(revised, 91.0), Map.entry(kept, 80.0));
        AI.reply(exchange -> {
            MusicFacts before = facts.get(revised);
            facts.put(
                    revised,
                    new MusicFacts(
                            revised,
                            before.artistId(),
                            before.title(),
                            false,
                            OptionalLong.of(2),
                            before.rightsBasis(),
                            false,
                            true,
                            before.artistActivatedAt()));
            FakeAiServer.write(exchange, 200, body);
        });

        search(CHOSEN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recommendations.length()").value(1))
                .andExpect(jsonPath("$.recommendations[0].rank").value(1))
                .andExpect(jsonPath("$.recommendations[0].musicId").value(kept.toString()))
                .andExpect(jsonPath("$.recommendations[0].availability").value("AVAILABLE"));
    }

    @Test
    void answersAnUnreadableBodyWithTheSpringErrorWithoutSpendingTheRequestLimit() throws Exception {
        search("{\"mood\":")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").doesNotExist());
        search("""
                {"mood":["CALM"]}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").doesNotExist());
        mockMvc.perform(post("/api/v1/instant-recommendations")
                        .header("Authorization", bearer(partner))
                        .contentType(TEXT_PLAIN)
                        .content(CHOSEN))
                .andExpect(status().isUnsupportedMediaType());

        assertThat(redis.hasKey(limitKey(partner))).isFalse();
    }

    @Test
    void refusesAJsonSuffixMediaTypeWithoutSpendingTheRequestLimit() throws Exception {
        mockMvc.perform(post("/api/v1/instant-recommendations")
                        .header("Authorization", bearer(partner))
                        .contentType("application/vnd.example+json")
                        .content(CHOSEN))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(content().contentType(APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").doesNotExist());

        assertThat(redis.hasKey(limitKey(partner))).isFalse();
    }

    @Test
    void acceptsAJsonBodyThatNamesItsCharset() throws Exception {
        mockMvc.perform(post("/api/v1/instant-recommendations")
                        .header("Authorization", bearer(partner))
                        .contentType("application/json;charset=UTF-8")
                        .content(CHOSEN))
                .andExpect(status().isOk());
    }

    @Test
    void refusesABodyThatChoosesNothingAfterSpendingTheRequestLimit() throws Exception {
        search("{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        for (int spent = 1; spent < 10; spent++) {
            search(CHOSEN).andExpect(status().isOk());
        }
        search(CHOSEN).andExpect(status().isTooManyRequests());
    }

    @Test
    void ignoresAnUnknownField() throws Exception {
        search("""
                {"mood":"CALM","genre":["POP"]}""").andExpect(status().isOk());
    }

    @Test
    void answersAnEmptyListWithoutCallingTheAiWhenThereIsNoCandidate() throws Exception {
        search(CHOSEN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recommendations").isEmpty());

        assertThat(AI.requests()).isEmpty();
    }

    @Test
    void answersAnEmptyListWithoutCallingTheAiWhenNoCandidateArtistHasAProfile() throws Exception {
        song(newUser(UserRole.ARTIST, "no-profile@example.com"), "프로필 없는 곡");
        openTheMappingGate();

        search(CHOSEN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recommendations").isEmpty());

        assertThat(AI.requests()).isEmpty();
    }

    @Test
    void sendsOnlySongsOfArtistsWithAProfileSoTheResultIsNotShortened() throws Exception {
        UUID withoutProfile = song(newUser(UserRole.ARTIST, "no-profile@example.com"), "프로필 없는 곡");
        User artist = artistWithProfile("노을밴드");
        List<UUID> withProfile = IntStream.range(0, 101)
                .mapToObj(number -> song(artist, "곡 " + number))
                .toList();
        openTheMappingGate();
        AI.respond(
                200,
                ranking(withProfile.stream()
                        .limit(100)
                        .map(musicId -> Map.entry(musicId, 90.0))
                        .toList()));

        search(CHOSEN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recommendations.length()").value(100));

        assertThat(AI.requests()).singleElement().satisfies(request -> {
            assertThat(request.body())
                    .contains(withProfile.stream().map(UUID::toString).toList());
            assertThat(request.body()).doesNotContain(withoutProfile.toString());
        });
    }

    @Test
    void refusesWithoutCallingTheAiWhileTheKeyphraseMappingIsUnverified() throws Exception {
        song(artistWithProfile("노을밴드"), "첫 곡");
        closeTheMappingGate();

        search(CHOSEN)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("RECOMMENDATION_UNAVAILABLE"));

        assertThat(AI.requests()).isEmpty();
    }

    @Test
    void answersUnavailableWhenTheAiFailsAfterARetry() throws Exception {
        song(artistWithProfile("노을밴드"), "첫 곡");
        openTheMappingGate();
        AI.respond(503, RETRYABLE_ERROR);

        search(CHOSEN)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("RECOMMENDATION_UNAVAILABLE"));

        assertThat(AI.requests()).hasSize(2);
    }

    /** 응답에 담을 수 없게 된 곡을 다시 보내면 순위 자리만 차지한다(02 §5.4·§8.3). */
    @Test
    void doesNotResendWhenTheArtistProfileIsDeletedBeforeTheRetry() throws Exception {
        User artist = artistWithProfile("노을밴드");
        UUID musicId = song(artist, "첫 곡");
        openTheMappingGate();
        String body = ranking(Map.entry(musicId, 90.0));
        AtomicInteger calls = new AtomicInteger();
        AI.reply(exchange -> {
            if (calls.getAndIncrement() > 0) {
                FakeAiServer.write(exchange, 200, body);
                return;
            }
            jdbcTemplate.update("DELETE FROM artist_profiles WHERE user_id = ?", artist.getId());
            FakeAiServer.write(exchange, 503, RETRYABLE_ERROR);
        });

        search(CHOSEN)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("RECOMMENDATION_UNAVAILABLE"));

        assertThat(AI.requests()).hasSize(1);
    }

    @Test
    void answersTimeoutWhenTheAiDoesNotAnswer() throws Exception {
        song(artistWithProfile("노을밴드"), "첫 곡");
        openTheMappingGate();
        AI.reply(exchange -> FakeAiServer.stall());

        search(CHOSEN)
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.code").value("RECOMMENDATION_TIMEOUT"));
    }

    /** 한도 키의 자료형을 바꿔 Redis가 한도 확인에 오류로 답하게 한다. */
    @Test
    void refusesWithoutCallingTheAiWhenTheAccountLimitCannotBeChecked() throws Exception {
        song(artistWithProfile("노을밴드"), "첫 곡");
        openTheMappingGate();
        redis.opsForList().leftPush(limitKey(partner), "broken");
        try {
            search(CHOSEN)
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("RATE_LIMIT_UNAVAILABLE"));
        } finally {
            redis.delete(limitKey(partner));
            // 원장은 시계가 다음 확인 시각을 지나야 Redis를 다시 부른다. 뒤의 테스트를 위해 여기서 되돌린다.
            clock.set(NOW.plus(Duration.ofHours(1)));
            search("{}").andExpect(status().isBadRequest());
        }

        assertThat(AI.requests()).isEmpty();
    }

    @Test
    void savesNoRecommendationResult() throws Exception {
        UUID musicId = song(artistWithProfile("노을밴드"), "첫 곡");
        openTheMappingGate();
        AI.respond(200, ranking(Map.entry(musicId, 90.0)));

        search(CHOSEN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recommendations.length()").value(1));

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM recommendation_results", Integer.class))
                .isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM recommendation_result_items", Integer.class))
                .isZero();
    }

    @Test
    void leavesTheEventRecommendationLimitUntouched() throws Exception {
        String eventId = registeredId(validBody());
        for (int spent = 0; spent < 10; spent++) {
            search(CHOSEN).andExpect(status().isOk());
        }

        mockMvc.perform(post("/api/v1/events/{eventId}/recommendations", eventId)
                        .header("Authorization", bearer(partner)))
                .andExpect(status().isCreated());
        assertThat(redis.hasKey("user-request-limit:RECOMMENDATION:" + partner.getId()))
                .isTrue();
    }

    /** AI 응답은 수십 초가 걸릴 수 있다. 그동안 연결을 잡으면 몇 건의 검색만으로 풀이 바닥난다. */
    @Test
    void holdsNoDbConnectionWhileWaitingForTheAi() throws Exception {
        UUID musicId = song(artistWithProfile("노을밴드"), "첫 곡");
        openTheMappingGate();
        HikariPoolMXBean pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
        int before = pool.getActiveConnections();
        AtomicInteger whileWaiting = new AtomicInteger(-1);
        String body = ranking(Map.entry(musicId, 90.0));
        AI.reply(exchange -> {
            whileWaiting.set(pool.getActiveConnections());
            FakeAiServer.write(exchange, 200, body);
        });

        search(CHOSEN).andExpect(status().isOk());

        assertThat(whileWaiting.get()).isEqualTo(before);
    }

    @Test
    void refusesAnotherAccountWithoutCallingTheAiWhenTheServerIsSearchingAtItsLimit() throws Throwable {
        User otherPartner = newUser(UserRole.EVENT_PARTNER, "other-partner@example.com");

        whileAFirstSearchWaitsForTheAi(() -> searchAs(otherPartner, CHOSEN)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("RECOMMENDATION_UNAVAILABLE")));
    }

    /** 첫 검색을 AI 응답 대기에 붙잡아 둔 채 다른 요청을 보낸다. 풀어 주면 첫 검색은 성공하고 AI 호출은 그 한 번뿐이어야 한다. */
    private void whileAFirstSearchWaitsForTheAi(Executable otherRequest) throws Throwable {
        UUID musicId = song(artistWithProfile("노을밴드"), "첫 곡");
        openTheMappingGate();
        CountDownLatch aiAsked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        String body = ranking(Map.entry(musicId, 90.0));
        AI.reply(exchange -> {
            aiAsked.countDown();
            release.await(5, TimeUnit.SECONDS);
            FakeAiServer.write(exchange, 200, body);
        });

        try (ExecutorService requests = Executors.newSingleThreadExecutor()) {
            Future<Integer> first = requests.submit(
                    () -> search(CHOSEN).andReturn().getResponse().getStatus());
            assertThat(aiAsked.await(10, TimeUnit.SECONDS)).isTrue();
            try {
                otherRequest.execute();
            } finally {
                release.countDown();
            }
            assertThat(first.get(30, TimeUnit.SECONDS)).isEqualTo(200);
        }
        assertThat(AI.requests()).hasSize(1);
    }

    private static String limitKey(User user) {
        return "user-request-limit:INSTANT_RECOMMENDATION:" + user.getId();
    }

    private ResultActions search(String body) throws Exception {
        return searchAs(partner, body);
    }

    private ResultActions searchAs(User caller, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/instant-recommendations")
                .header("Authorization", bearer(caller))
                .contentType(APPLICATION_JSON)
                .content(body));
    }

    private User artistWithProfile(String name) {
        User artist = newUser(UserRole.ARTIST, UUID.randomUUID() + "@example.com");
        jdbcTemplate.update("""
                INSERT INTO artist_profiles
                    (user_id, name, bio, artist_types, genres, region_codes, fee_min, fee_max, updated_at)
                VALUES (?, ?, NULL, ARRAY['BAND'], ARRAY[]::varchar[], ARRAY['11680'], 300000, 500000, now())
                """, artist.getId(), name);
        return artist;
    }

    /** 곡 표 대역에 revision 1이 ACTIVE인 곡 하나를 둔다. */
    private UUID song(User artist, String title) {
        UUID musicId = new SongRows(jdbcTemplate, uuidV7Generator).song(artist.getId(), title);
        candidates.put(musicId, new MusicCandidate(musicId, 1, artist.getId(), RightsBasis.DECLARED, false));
        facts.put(
                musicId,
                new MusicFacts(
                        musicId,
                        artist.getId(),
                        title,
                        false,
                        OptionalLong.of(1),
                        RightsBasis.DECLARED,
                        false,
                        true,
                        Instant.parse("2026-09-01T00:00:00Z")));
        return musicId;
    }

    /** 검증 범위가 줄었거나 매핑 버전이 달라져 관문이 닫힌 상태. 모든 선택이 범위 안이어도 닫을 수 있어야 한다. */
    private void closeTheMappingGate() {
        doReturn(Optional.empty()).when(mappingGate).admit(any());
    }

    private void openTheMappingGate() {
        doReturn(Optional.of(new SearchQuery("an energetic pop song", 1)))
                .when(mappingGate)
                .admit(any());
    }

    @SafeVarargs
    private static String ranking(Map.Entry<UUID, Double>... ranked) {
        return ranking(List.of(ranked));
    }

    /** 넣은 순서가 rank다. */
    private static String ranking(List<Map.Entry<UUID, Double>> ranked) {
        String results = IntStream.range(0, ranked.size())
                .mapToObj(index -> """
                        {"musicId":"%s","audioRevision":1,"rank":%d,"musicSimilarity":%s,"details":null}""".formatted(
                        ranked.get(index).getKey(), index + 1, ranked.get(index).getValue()))
                .collect(Collectors.joining(","));
        return "{\"resultVersion\":\"v1\",\"results\":[" + results + "]}";
    }

    private static FakeAiServer startAi() {
        try {
            return new FakeAiServer();
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }
}

package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.event.domain.EventType;
import com.nsu.capstone.event.domain.Genre;
import com.nsu.capstone.event.domain.Keyphrase;
import com.nsu.capstone.event.domain.Mood;
import com.nsu.capstone.event.domain.MusicConditions;
import com.nsu.capstone.event.domain.Tempo;
import com.nsu.capstone.event.domain.Vocal;
import com.nsu.capstone.global.aiserver.AiServerAuth;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.music.domain.RightsBasis;
import com.nsu.capstone.recommendation.eligibility.domain.MusicCandidate;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;

/**
 * 검증 범위가 두 추천 경로에서 실제로 AI 호출을 가르는지 본다(ADR recommendation_search_input/01). 관문(MappingGate)은
 * 대역을 쓰지 않는다.
 */
class VerifiedMappingScopeApiIntegrationTest extends EventIntegrationTestBase {

    private static final FakeAiServer AI = startAi();

    /** 근거 J01-0의 선택이다. */
    private static final String IN_SCOPE = """
            {"eventType":"WEDDING","genres":["JAZZ"],"mood":"CALM","vocal":"INSTRUMENTAL"}""";

    @MockitoBean
    private MusicCatalog catalog;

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

    private static void assumeVerifiedState() {
        MusicConditions inScope =
                new MusicConditions(EventType.WEDDING, List.of(Genre.JAZZ), Mood.CALM, null, Vocal.INSTRUMENTAL);
        assumeTrue(Keyphrase.of(inScope).mappingVerified(), "검증 대기 상태라 범위 안 AI 호출을 확인하지 않는다");
    }

    @Test
    void asksTheAiForAnInstantSearchInsideTheVerifiedScope() throws Exception {
        assumeVerifiedState();
        UUID musicId = song(artistWithProfile(), "첫 곡");
        AI.respond(200, ranking(musicId));

        instantSearch(IN_SCOPE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recommendations[0].musicId").value(musicId.toString()));

        assertThat(AI.requests())
                .singleElement()
                .satisfies(
                        request -> assertThat(request.body()).contains("calm instrumental jazz music for a wedding"));
    }

    @Test
    void asksTheAiForAnEventRecommendationInsideTheVerifiedScope() throws Exception {
        assumeVerifiedState();
        String eventId = registeredId(inScopeEvent());
        UUID musicId = song(eligibleArtist(), "첫 곡");
        AI.respond(200, ranking(musicId));

        generate(eventId)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.recommendations[0].musicId").value(musicId.toString()));

        assertThat(AI.requests())
                .singleElement()
                .satisfies(
                        request -> assertThat(request.body()).contains("calm instrumental jazz music for a wedding"));
    }

    /** J01-0 선택에 템포 SLOW를 더한 선택. 서버 협의 022의 시연 범위에서는 범위 밖이었다. */
    private static final String WITH_SLOW_TEMPO = """
            {"eventType":"WEDDING","genres":["JAZZ"],"mood":"CALM","tempo":"SLOW","vocal":"INSTRUMENTAL"}""";

    private static final String WITH_SLOW_TEMPO_SENTENCE = "calm slow-tempo instrumental jazz music for a wedding";

    /**
     * 템포 SLOW를 고른 선택이 검증 범위 안인지. 아래 시험은 쌍으로 있고 이 값에 따라 한쪽만 돈다. 그래서 SLOW 하나를
     * 되돌려도(ADR recommendation_search_input/02 결정 6) 이 클래스는 실패하지 않는다. 판정이 근거 표와 같다는 것은
     * VerifiedMappingScopeTest가 지킨다.
     */
    private static boolean slowTempoSelectionIsVerified() {
        return Keyphrase.of(new MusicConditions(
                        EventType.WEDDING, List.of(Genre.JAZZ), Mood.CALM, Tempo.SLOW, Vocal.INSTRUMENTAL))
                .mappingVerified();
    }

    @Test
    void asksTheAiForAnInstantSearchWithATempoChoiceWhileItIsInTheScope() throws Exception {
        assumeTrue(slowTempoSelectionIsVerified(), "템포 SLOW가 범위 밖이라 AI 호출을 확인하지 않는다");
        UUID musicId = song(artistWithProfile(), "첫 곡");
        AI.respond(200, ranking(musicId));

        instantSearch(WITH_SLOW_TEMPO)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recommendations[0].musicId").value(musicId.toString()));

        assertThat(AI.requests())
                .singleElement()
                .satisfies(request -> assertThat(request.body()).contains(WITH_SLOW_TEMPO_SENTENCE));
    }

    @Test
    void asksTheAiForAnEventRecommendationWithATempoChoiceWhileItIsInTheScope() throws Exception {
        assumeTrue(slowTempoSelectionIsVerified(), "템포 SLOW가 범위 밖이라 AI 호출을 확인하지 않는다");
        Map<String, Object> body = inScopeEvent();
        body.put("tempo", "SLOW");
        String eventId = registeredId(body);
        UUID musicId = song(eligibleArtist(), "첫 곡");
        AI.respond(200, ranking(musicId));

        generate(eventId)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.recommendations[0].musicId").value(musicId.toString()));

        assertThat(AI.requests())
                .singleElement()
                .satisfies(request -> assertThat(request.body()).contains(WITH_SLOW_TEMPO_SENTENCE));
    }

    @Test
    void refusesAnInstantSearchWithATempoChoiceWhileItIsOutOfTheScope() throws Exception {
        assumeFalse(slowTempoSelectionIsVerified(), "템포 SLOW가 범위 안이라 거절을 확인하지 않는다");
        UUID musicId = song(artistWithProfile(), "첫 곡");
        AI.respond(200, ranking(musicId));

        instantSearch(WITH_SLOW_TEMPO)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("RECOMMENDATION_UNAVAILABLE"));

        assertThat(AI.requests()).isEmpty();
    }

    @Test
    void refusesAnEventRecommendationWithATempoChoiceWhileItIsOutOfTheScope() throws Exception {
        assumeFalse(slowTempoSelectionIsVerified(), "템포 SLOW가 범위 안이라 거절을 확인하지 않는다");
        Map<String, Object> body = inScopeEvent();
        body.put("tempo", "SLOW");
        String eventId = registeredId(body);
        UUID musicId = song(eligibleArtist(), "첫 곡");
        AI.respond(200, ranking(musicId));

        generate(eventId)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("RECOMMENDATION_UNAVAILABLE"));

        assertThat(AI.requests()).isEmpty();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM recommendation_results", Integer.class))
                .isZero();
    }

    private Map<String, Object> inScopeEvent() {
        Map<String, Object> body = validBody();
        body.put("eventType", "WEDDING");
        body.put("genres", List.of("JAZZ"));
        body.put("mood", "CALM");
        body.put("tempo", null);
        body.put("vocal", "INSTRUMENTAL");
        return body;
    }

    private ResultActions generate(String eventId) throws Exception {
        return mockMvc.perform(
                post("/api/v1/events/{eventId}/recommendations", eventId).header("Authorization", bearer(partner)));
    }

    /** 행사(11-06 18:00~19:00, 강남구, 30만~50만 원, 밴드)의 필수 조건을 모두 채운 아티스트. */
    private User eligibleArtist() {
        User artist = artistWithProfile();
        jdbcTemplate.update("""
                INSERT INTO artist_schedules (id, user_id, start_at, end_at, status)
                VALUES (gen_random_uuid(), ?, '2026-11-06 17:00:00+09', '2026-11-06 20:00:00+09', 'AVAILABLE')
                """, artist.getId());
        return artist;
    }

    private ResultActions instantSearch(String body) throws Exception {
        return mockMvc.perform(post("/api/v1/instant-recommendations")
                .header("Authorization", bearer(partner))
                .contentType(APPLICATION_JSON)
                .content(body));
    }

    private User artistWithProfile() {
        User artist = newUser(UserRole.ARTIST, UUID.randomUUID() + "@example.com");
        jdbcTemplate.update("""
                INSERT INTO artist_profiles
                    (user_id, name, bio, artist_types, genres, region_codes, fee_min, fee_max, updated_at)
                VALUES (?, '노을밴드', NULL, ARRAY['BAND'], ARRAY[]::varchar[], ARRAY['11680'], 300000, 500000, now())
                """, artist.getId());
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

    private static String ranking(UUID musicId) {
        return """
                {"resultVersion":"v1","results":[\
                {"musicId":"%s","audioRevision":1,"rank":1,"musicSimilarity":90.0,"details":null}]}""".formatted(musicId);
    }

    private static FakeAiServer startAi() {
        try {
            return new FakeAiServer();
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }
}

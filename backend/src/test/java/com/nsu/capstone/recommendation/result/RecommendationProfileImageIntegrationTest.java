package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.StatementCountingConfiguration;
import com.nsu.capstone.StatementLog;
import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.aiserver.AiServerAuth;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.music.domain.RightsBasis;
import com.nsu.capstone.profileimage.ProfileImageStorageIntegrationTestBase;
import com.nsu.capstone.recommendation.eligibility.domain.MusicCandidate;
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
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;

/** 추천 응답의 artist.profileImageUrl(02 §2.1, ADR profile_image/00 D11). 이미지 저장소를 켠 설정이다. */
@Import(StatementCountingConfiguration.class)
class RecommendationProfileImageIntegrationTest extends EventIntegrationTestBase {

    private static final FakeAiServer AI = startAi();

    @Autowired
    private StatementLog statements;

    @MockitoBean
    private MusicCatalog catalog;

    @MockitoSpyBean
    private MappingGate mappingGate;

    @TestBean
    private AiMusicSearch aiSearch;

    private final Map<UUID, MusicCandidate> candidates = new LinkedHashMap<>();
    private final Map<UUID, MusicFacts> facts = new LinkedHashMap<>();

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

    @DynamicPropertySource
    static void imageStorage(DynamicPropertyRegistry registry) {
        ProfileImageStorageIntegrationTestBase.storage(registry);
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
        doReturn(Optional.of(new SearchQuery("an energetic rock song", 1)))
                .when(mappingGate)
                .admit(any());
    }

    @AfterEach
    void deleteProfileImages() {
        jdbcTemplate.update("DELETE FROM profile_images");
        jdbcTemplate.update("DELETE FROM profile_image_deletions");
    }

    @Test
    void 행사_추천은_이미지가_있는_아티스트에게만_주소를_준다() throws Exception {
        String eventId = registeredId(validBody());
        User pictured = eligibleArtist("노을밴드");
        User plain = eligibleArtist("새벽밴드");
        String key = insertImage(pictured);
        AI.respond(200, ranking(song(pictured, "첫 곡"), song(plain, "둘째 곡")));

        generate(eventId)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.recommendations[0].artist.profileImageUrl")
                        .value(containsString(key)))
                .andExpect(
                        jsonPath("$.recommendations[1].artist.profileImageUrl").value(nullValue()));
    }

    @Test
    void 즉시_추천도_이미지_주소를_준다() throws Exception {
        User pictured = eligibleArtist("노을밴드");
        String key = insertImage(pictured);
        AI.respond(200, ranking(song(pictured, "첫 곡")));

        searchInstantly()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recommendations[0].artist.profileImageUrl")
                        .value(containsString(key)));
    }

    @Test
    void 아티스트가_여럿이어도_이미지_조회는_한_번이다() throws Exception {
        String eventId = registeredId(validBody());
        User first = eligibleArtist("노을밴드");
        User second = eligibleArtist("새벽밴드");
        insertImage(first);
        insertImage(second);
        AI.respond(200, ranking(song(first, "첫 곡"), song(second, "둘째 곡")));
        statements.clear();

        generate(eventId).andExpect(status().isCreated());

        assertThat(statements.countContaining("profile_images")).isEqualTo(1);
    }

    /** 표 이름을 바꿔 이미지 조회만 실패시킨다. 추천 저장은 이미 커밋된 뒤라 응답은 그대로여야 한다(ADR D11). */
    @Test
    void 이미지_조회가_실패해도_추천은_성공하고_주소만_null이다() throws Exception {
        String eventId = registeredId(validBody());
        User pictured = eligibleArtist("노을밴드");
        insertImage(pictured);
        AI.respond(200, ranking(song(pictured, "첫 곡")));

        jdbcTemplate.execute("ALTER TABLE profile_images RENAME TO profile_images_gone");
        try {
            generate(eventId)
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.recommendations[0].artist.name").value("노을밴드"))
                    .andExpect(jsonPath("$.recommendations[0].artist.profileImageUrl")
                            .value(nullValue()));
            searchInstantly()
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.recommendations[0].artist.profileImageUrl")
                            .value(nullValue()));
        } finally {
            jdbcTemplate.execute("ALTER TABLE profile_images_gone RENAME TO profile_images");
        }
    }

    private ResultActions searchInstantly() throws Exception {
        return mockMvc.perform(post("/api/v1/instant-recommendations")
                .header("Authorization", bearer(partner))
                .contentType(APPLICATION_JSON)
                .content("""
                        {"genres":["POP"],"mood":"ENERGETIC"}"""));
    }

    private ResultActions generate(String eventId) throws Exception {
        return mockMvc.perform(
                post("/api/v1/events/{eventId}/recommendations", eventId).header("Authorization", bearer(partner)));
    }

    /** 행사(11-06 18:00~19:00, 강남구, 30만~50만 원, 밴드)의 필수 조건을 모두 채운 아티스트. */
    private User eligibleArtist(String name) {
        User artist = newUser(UserRole.ARTIST, UUID.randomUUID() + "@example.com");
        jdbcTemplate.update("""
                INSERT INTO artist_profiles
                    (user_id, name, bio, artist_types, genres, region_codes, fee_min, fee_max, updated_at)
                VALUES (?, ?, NULL, ARRAY['BAND'], ARRAY[]::varchar[], ARRAY['11680'], 300000, 500000, now())
                """, artist.getId(), name);
        jdbcTemplate.update("""
                INSERT INTO artist_schedules (id, user_id, start_at, end_at, status)
                VALUES (gen_random_uuid(), ?, '2026-11-06 17:00:00+09', '2026-11-06 20:00:00+09', 'AVAILABLE')
                """, artist.getId());
        return artist;
    }

    private String insertImage(User owner) {
        String key = "private/profile-images/" + UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO profile_images (user_id, object_key, width, height, byte_size, updated_at)"
                        + " VALUES (?, ?, 1, 1, 1, now())",
                owner.getId(),
                key);
        return key;
    }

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

    /** 넣은 순서가 rank다. */
    private static String ranking(UUID... musicIds) {
        String results = IntStream.range(0, musicIds.length)
                .mapToObj(index -> """
                        {"musicId":"%s","audioRevision":1,"rank":%d,"musicSimilarity":%d,"details":null}""".formatted(musicIds[index], index + 1, 90 - index))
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

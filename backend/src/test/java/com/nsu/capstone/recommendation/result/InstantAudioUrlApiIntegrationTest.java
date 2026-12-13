package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;

/**
 * 즉시 추천 곡의 재생 주소(02 §8.6, ADR recommendation_generation/04). 서명은 로컬 계산이라 S3 없이 시험용 자격 증명으로 서명한다.
 * 곡 표와 동의는 실제 표를 쓰고, AI만 대역이다.
 */
@TestPropertySource(
        properties = {
            "music.storage.enabled=true",
            "music.storage.bucket=audio-url-test",
            "music.storage.endpoint=http://localhost:9000",
            "music.playback.enabled=true",
            "recommendation.instant.max-concurrent=1"
        })
class InstantAudioUrlApiIntegrationTest extends EventIntegrationTestBase {

    private static final FakeAiServer AI = startAi();

    private static final String CHOSEN = """
            {"genres":["POP"],"mood":"ENERGETIC"}""";

    /** 이 시험에는 저장소가 없다. 기동할 때의 영구 삭제 확인만 대역으로 바꾼다. */
    @MockitoBean(name = "musicStorageDeletesPermanently")
    private SmartInitializingSingleton storageStartupCheck;

    /** 매핑 버전이 검증되기 전이라 AI까지 가는 시험만 관문을 연다. */
    @MockitoSpyBean
    private MappingGate mappingGate;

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
                com.nsu.capstone.global.aiserver.AiServerAuth.withoutToken());
    }

    private SongRows songs;
    private User artist;

    @BeforeAll
    static void useTestCredentials() {
        System.setProperty("aws.accessKeyId", "test");
        System.setProperty("aws.secretAccessKey", "test");
    }

    @AfterAll
    static void forgetTestCredentials() {
        System.clearProperty("aws.accessKeyId");
        System.clearProperty("aws.secretAccessKey");
    }

    @BeforeEach
    void prepareArtist() {
        AI.reset();
        songs = new SongRows(jdbcTemplate, uuidV7Generator);
        artist = newUser(UserRole.ARTIST, "artist@example.com");
        jdbcTemplate.update("""
                INSERT INTO artist_profiles
                    (user_id, name, bio, artist_types, genres, region_codes, fee_min, fee_max, updated_at)
                VALUES (?, '노을밴드', NULL, ARRAY['BAND'], ARRAY[]::varchar[], ARRAY['11680'], 300000, 500000, now())
                """, artist.getId());
        doReturn(Optional.of(new SearchQuery("an energetic pop song", 1)))
                .when(mappingGate)
                .admit(any());
    }

    /** 동의와 revision이 users를 참조하므로 부모 클래스의 사용자 정리보다 먼저 지운다. */
    @AfterEach
    void deleteAiRecommendationRows() {
        jdbcTemplate.update("DELETE FROM ai_analysis_consents");
        jdbcTemplate.update("DELETE FROM ai_recommendation_revisions");
    }

    @Test
    void givesTheMemberWhoReceivedTheSongASignedUrlOfTheOriginalAndRecordsTheIssuance() throws Exception {
        UUID musicId = playableSong();
        turnOnRecommendation(artist);
        String token = searchAndTakeTokenOf(musicId);

        String body = audioUrl(partner, musicId, token)
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$.expiresAt").value("2026-10-18T10:10:00+09:00"))
                .andExpect(jsonPath("$.availability").value("AVAILABLE"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        URI url = URI.create(objectMapper.readTree(body).get("url").asString());
        assertThat(url.getPath()).isEqualTo("/audio-url-test/" + objectKey(musicId, 1));
        assertThat(url.getQuery()).contains("X-Amz-Signature=", "X-Amz-Expires=600");
        assertThat(issuances())
                .singleElement()
                .satisfies(row -> assertThat(row)
                        .containsEntry("source", "INSTANT_RECOMMENDATION")
                        .containsEntry("user_id", partner.getId())
                        .containsEntry("recommendation_result_id", null)
                        .containsEntry("music_id", musicId)
                        .containsEntry("audio_revision", 1L)
                        .containsEntry("is_issued_now", true)
                        .containsEntry("lives_ten_minutes", true));
    }

    private ResultActions audioUrl(User caller, Object musicId, String token) throws Exception {
        return mockMvc.perform(get("/api/v1/instant-recommendations/music/{musicId}/audio-url", musicId)
                .header("Authorization", bearer(caller))
                .header("Playback-Token", token));
    }

    /** 검색해 그 곡이 든 응답을 받고, 곡의 재생 표를 돌려준다. AI는 모든 후보를 같은 순서로 순위 매긴다. */
    private String searchAndTakeTokenOf(UUID... musicIds) throws Exception {
        AI.respond(200, ranking(List.of(musicIds)));
        String body = mockMvc.perform(post("/api/v1/instant-recommendations")
                        .header("Authorization", bearer(partner))
                        .contentType(APPLICATION_JSON)
                        .content(CHOSEN))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(body).get("recommendations").get(0).get("playbackToken").asString();
    }

    /** revision 1이 ACTIVE인 이 아티스트의 곡. */
    private UUID playableSong() {
        UUID musicId = songs.song(artist.getId(), "곡");
        songs.revision(musicId, 1, "ACTIVE");
        return musicId;
    }

    private void turnOnRecommendation(User user) throws Exception {
        mockMvc.perform(put("/api/v1/me/ai-recommendation")
                        .header("Authorization", bearer(user))
                        .contentType(APPLICATION_JSON)
                        .content("{\"consentVersion\": \"v1\", \"revision\": 0}"))
                .andExpect(status().isOk());
    }

    private String objectKey(UUID musicId, long audioRevision) {
        return jdbcTemplate.queryForObject(
                "SELECT object_key FROM music_audio_revisions WHERE music_id = ? AND audio_revision = ?",
                String.class,
                musicId,
                audioRevision);
    }

    /** 시각은 테스트의 '지금'(NOW)과 견준 결과로 읽는다. */
    private List<Map<String, Object>> issuances() {
        OffsetDateTime now = OffsetDateTime.ofInstant(NOW, java.time.ZoneOffset.UTC);
        return jdbcTemplate.queryForList("""
                SELECT source, user_id, recommendation_result_id, music_id, audio_revision,
                       issued_at = ? AS is_issued_now,
                       expires_at = issued_at + INTERVAL '10 minutes' AS lives_ten_minutes
                FROM audio_url_issuances
                """, now);
    }

    /** 넣은 순서가 rank다. */
    private static String ranking(List<UUID> ranked) {
        String results = IntStream.range(0, ranked.size())
                .mapToObj(index -> """
                        {"musicId":"%s","audioRevision":1,"rank":%d,"musicSimilarity":%s,"details":null}""".formatted(
                        ranked.get(index), index + 1, 90.0 - index))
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

package com.nsu.capstone.recommendation.result;

import static com.nsu.capstone.global.config.DatabaseConnectionWaitBudgetTest.ACCOUNT_CHECK;
import static com.nsu.capstone.global.config.DatabaseConnectionWaitBudgetTest.EVENT_RECOMMENDATION_BORROWS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.ConnectionBorrowCountingConfiguration;
import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.aiserver.AiServerAuth;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** 행사 추천 요청 하나가 DB 연결을 빌리는 횟수(ADR db_timeouts/01 테스트 기준 4). 곡 읽기는 실제 표를 쓴다. */
@Import(ConnectionBorrowCountingConfiguration.class)
@TestPropertySource(properties = "app.scheduling.enabled=false")
class RecommendationConnectionBorrowIntegrationTest extends EventIntegrationTestBase {

    private static final FakeAiServer AI = startAi();

    @Autowired
    private ConnectionBorrowCountingConfiguration.BorrowCounter borrows;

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
                AiServerAuth.withoutToken());
    }

    /** 동의와 revision이 users를 참조하므로 부모 클래스의 사용자 정리보다 먼저 지운다. */
    @AfterEach
    void deleteAiRecommendationRows() {
        jdbcTemplate.update("DELETE FROM ai_analysis_consents");
        jdbcTemplate.update("DELETE FROM ai_recommendation_revisions");
    }

    /** AI에 한 번 다시 보내는 요청은 재확인까지 거쳐 가장 많이 빌린다. */
    @Test
    void borrowsNoMoreThanTheBudgetWhenTheAiIsAskedTwice() throws Exception {
        String eventId = registeredId(validBody());
        UUID musicId = recommendableSong();
        doReturn(Optional.of(new SearchQuery("an energetic rock song", 1)))
                .when(mappingGate)
                .admit(any());
        AI.respond(503, """
                {"code":"MODEL_UNAVAILABLE","message":"Model is loading.","retryable":true,"requestId":"req-example"}""");
        AI.respond(200, """
                {"resultVersion":"v1","results":[\
                {"musicId":"%s","audioRevision":1,"rank":1,"musicSimilarity":90.0,"details":null}]}""".formatted(musicId));
        int before = borrows.count();

        mockMvc.perform(post("/api/v1/events/{eventId}/recommendations", eventId)
                        .header("Authorization", bearer(partner)))
                .andExpect(status().isCreated());

        assertThat(borrows.count() - before)
                .isPositive()
                .isLessThanOrEqualTo(EVENT_RECOMMENDATION_BORROWS + ACCOUNT_CHECK);
        assertThat(AI.requests()).hasSize(2);
    }

    /** 행사의 필수 조건을 채우고 AI 추천을 켠 아티스트의 ACTIVE 곡 */
    private UUID recommendableSong() throws Exception {
        User artist = newUser(UserRole.ARTIST, "borrow-artist@example.com");
        jdbcTemplate.update("""
                INSERT INTO artist_profiles
                    (user_id, name, bio, artist_types, genres, region_codes, fee_min, fee_max, updated_at)
                VALUES (?, '노을밴드', NULL, ARRAY['BAND'], ARRAY[]::varchar[], ARRAY['11680'], 300000, 500000, now())
                """, artist.getId());
        jdbcTemplate.update("""
                INSERT INTO artist_schedules (id, user_id, start_at, end_at, status)
                VALUES (gen_random_uuid(), ?, '2026-11-06 17:00:00+09', '2026-11-06 20:00:00+09', 'AVAILABLE')
                """, artist.getId());
        SongRows songs = new SongRows(jdbcTemplate, uuidV7Generator);
        UUID musicId = songs.song(artist.getId(), "첫 곡");
        songs.revision(musicId, 1, "ACTIVE");
        mockMvc.perform(put("/api/v1/me/ai-recommendation")
                        .header("Authorization", bearer(artist))
                        .contentType(APPLICATION_JSON)
                        .content("{\"consentVersion\": \"v1\", \"revision\": 0}"))
                .andExpect(status().isOk());
        return musicId;
    }

    private static FakeAiServer startAi() {
        try {
            return new FakeAiServer();
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }
}

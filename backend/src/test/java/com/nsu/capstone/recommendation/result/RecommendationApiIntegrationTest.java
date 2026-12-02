package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.EventIntegrationTestBase;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;

/** 추천 생성 `POST /api/v1/events/{eventId}/recommendations`(02 §1~§5). 곡 표는 NSU-89 전이라 대역을 둔다. */
class RecommendationApiIntegrationTest extends EventIntegrationTestBase {

    @MockitoBean
    private MusicCatalog catalog;

    @Test
    void savesAndReturnsAnEmptyRecommendationWhenThereIsNoCandidate() throws Exception {
        String eventId = registeredId(validBody());
        when(catalog.activeCandidates()).thenReturn(List.of());

        generate(eventId)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.recommendationId").isString())
                .andExpect(jsonPath("$.createdAt").value("2026-10-18T10:00:00+09:00"))
                .andExpect(jsonPath("$.isEventChanged").value(false))
                .andExpect(jsonPath("$.excludedCount").value(0))
                .andExpect(jsonPath("$.recommendations").isEmpty());

        assertThat(savedResults()).isEqualTo(1);
    }

    @Test
    void rejectsAnEventIdThatIsNotALowercaseUuid() throws Exception {
        String eventId = registeredId(validBody());

        generate(eventId.toUpperCase(Locale.ROOT))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EVENT_ID"));
    }

    private ResultActions generate(String eventId) throws Exception {
        return mockMvc.perform(
                post("/api/v1/events/{eventId}/recommendations", eventId).header("Authorization", bearer(partner)));
    }

    private int savedResults() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM recommendation_results", Integer.class);
    }
}

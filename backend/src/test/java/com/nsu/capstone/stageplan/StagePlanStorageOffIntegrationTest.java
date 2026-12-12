package com.nsu.capstone.stageplan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

/** 저장소를 끈 서버(기본 설정)에서 올리기와 지우기(계약 20 §2·§4, ADR event_stage_plan/00 G2). */
class StagePlanStorageOffIntegrationTest extends StagePlanIntegrationTestBase {

    @Test
    void 올리기는_행사_판정을_먼저_하고_통과하면_503_STAGE_PLAN_UNAVAILABLE이다() throws Exception {
        UUID eventId = newEvent();
        User stranger = newUser(UserRole.EVENT_PARTNER, "stranger@example.com");

        upload(stranger, eventId.toString()).andExpect(status().isForbidden());
        upload(partner, UUID.randomUUID().toString()).andExpect(status().isNotFound());
        upload(partner, eventId.toString())
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STAGE_PLAN_UNAVAILABLE"));

        assertThat(planKeys(eventId)).isEmpty();
        assertThat(queuedKeys()).isEmpty();
    }

    @Test
    void 지우기는_204이고_도면은_바로_사라지며_키는_대기열에_남는다() throws Exception {
        UUID eventId = newEvent();
        String key = insertPlan(eventId);

        mockMvc.perform(delete("/api/v1/events/" + eventId + "/stage-plan").header("Authorization", bearer(partner)))
                .andExpect(status().isNoContent());

        assertThat(planKeys(eventId)).isEmpty();
        assertThat(jdbcTemplate.queryForList(
                        "SELECT object_key FROM event_stage_plan_deletions WHERE deleted_at IS NULL", String.class))
                .containsExactly(key);
    }

    private ResultActions upload(User caller, String eventId) throws Exception {
        return mockMvc.perform(multipart(HttpMethod.PUT, "/api/v1/events/" + eventId + "/stage-plan")
                .file(new MockMultipartFile("file", "stage.png", "image/png", new byte[] {1}))
                .header("Authorization", bearer(caller)));
    }
}

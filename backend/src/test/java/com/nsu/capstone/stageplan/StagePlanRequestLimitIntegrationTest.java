package com.nsu.capstone.stageplan;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

/** 올리기와 지우기가 행사 변경 한도를 함께 쓰고 받기는 쓰지 않는다(계약 20 §2.2·§4, 테스트 기준 12). 이 클래스만 한도를 세 번으로 줄인다. */
@TestPropertySource(
        properties = {
            "user-request-limit.budgets.event-change.capacity=3",
            "user-request-limit.budgets.event-change.refill-every=PT2M"
        })
class StagePlanRequestLimitIntegrationTest extends StagePlanIntegrationTestBase {

    @Test
    void 한도를_넘은_올리기와_지우기는_429와_Retry_After고_받기는_계속_200이다() throws Exception {
        UUID eventId = newEvent();
        String path = "/api/v1/events/" + eventId + "/stage-plan";

        for (int i = 0; i < 10; i++) {
            mockMvc.perform(get(path).header("Authorization", bearer(partner))).andExpect(status().isOk());
        }
        // 저장소를 꺼 둔 서버라 올리기는 503이지만 한도는 센다
        upload(eventId.toString()).andExpect(status().isServiceUnavailable());
        mockMvc.perform(delete(path).header("Authorization", bearer(partner))).andExpect(status().isNoContent());
        mockMvc.perform(delete(path).header("Authorization", bearer(partner))).andExpect(status().isNoContent());

        mockMvc.perform(delete(path).header("Authorization", bearer(partner)))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"))
                .andExpect(header().exists("Retry-After"));
        // 한도는 행사 판정보다 앞이다
        upload(UUID.randomUUID().toString()).andExpect(status().isTooManyRequests());
        mockMvc.perform(get(path).header("Authorization", bearer(partner))).andExpect(status().isOk());
    }

    private ResultActions upload(String eventId) throws Exception {
        return mockMvc.perform(multipart(HttpMethod.PUT, "/api/v1/events/" + eventId + "/stage-plan")
                .file(new MockMultipartFile("file", "stage.png", "image/png", new byte[] {1}))
                .header("Authorization", bearer(partner)));
    }
}

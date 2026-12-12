package com.nsu.capstone.stageplan;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

/** 요청 검사 순서와 요청 한도(계약 20 §2.2, 테스트 기준 3·7·8·12). 저장소는 꺼 둔 기본 설정이다. */
class StagePlanRequestRulesIntegrationTest extends StagePlanIntegrationTestBase {

    @Test
    void 토큰이_없으면_401이고_JSON_본문은_인증된_뒤에도_415다() throws Exception {
        UUID eventId = newEvent();
        String path = "/api/v1/events/" + eventId + "/stage-plan";

        mockMvc.perform(multipart(HttpMethod.PUT, path)
                        .file(new MockMultipartFile("file", "a.png", "image/png", new byte[] {1})))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete(path)).andExpect(status().isUnauthorized());
        mockMvc.perform(put(path)
                        .header("Authorization", bearer(partner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    void multipart_본문을_실은_지우기는_토큰이_없어도_415다() throws Exception {
        UUID eventId = newEvent();

        mockMvc.perform(multipart(HttpMethod.DELETE, "/api/v1/events/" + eventId + "/stage-plan"))
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    void 볼_수_없는_PRIVATE_행사는_등록자가_아니면_올리기도_지우기도_404다() throws Exception {
        Map<String, Object> body = validBody();
        body.put("visibility", "PRIVATE");
        String eventId = registeredId(body);
        User stranger = newUser(UserRole.ARTIST, "stranger@example.com");

        upload(stranger, eventId).andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/v1/events/" + eventId + "/stage-plan").header("Authorization", bearer(stranger)))
                .andExpect(status().isNotFound());
    }

    private ResultActions upload(User caller, String eventId) throws Exception {
        return mockMvc.perform(multipart(HttpMethod.PUT, "/api/v1/events/" + eventId + "/stage-plan")
                .file(new MockMultipartFile("file", "stage.png", "image/png", new byte[] {1}))
                .header("Authorization", bearer(caller)));
    }
}

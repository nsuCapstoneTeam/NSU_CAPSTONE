package com.nsu.capstone.profileimage;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;

/** 계정별 요청 한도는 글 프로필과 함께 쓴다(ADR profile_image/00 P1·P4). 저장소는 꺼 둔다. */
@TestPropertySource(
        properties = {
            "user-request-limit.budgets.profile.capacity=10",
            "user-request-limit.budgets.profile.refill-every=PT1H"
        })
class ProfileImageRequestLimitIntegrationTest extends ProfileImageIntegrationTestBase {

    private static final String PATH = "/api/v1/me/profile-image";

    @Test
    void 토큰이_없으면_401이다() throws Exception {
        mockMvc.perform(multipart(HttpMethod.PUT, PATH).file(new MockMultipartFile("image", new byte[] {1})))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 이미지와_글_프로필을_섞은_11번째_쓰기는_429다() throws Exception {
        // 본문 형식이 틀린 요청은 매핑 단계에서 끝나 한도를 쓰지 않는다
        mockMvc.perform(put(PATH)
                        .header("Authorization", bearer(artist))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnsupportedMediaType());
        for (int i = 0; i < 4; i++) {
            mockMvc.perform(delete(PATH).header("Authorization", bearer(artist)))
                    .andExpect(status().isNoContent());
            mockMvc.perform(delete("/api/v1/me/artist-profile").header("Authorization", bearer(artist)))
                    .andExpect(status().isNoContent());
        }
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(multipart(HttpMethod.PUT, PATH)
                            .file(new MockMultipartFile("image", new byte[] {1}))
                            .header("Authorization", bearer(artist)))
                    .andExpect(status().isServiceUnavailable());
        }

        mockMvc.perform(delete(PATH).header("Authorization", bearer(artist)))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
    }
}

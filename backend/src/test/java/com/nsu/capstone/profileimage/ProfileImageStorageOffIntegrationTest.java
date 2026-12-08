package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;

/** 저장소를 켜지 않은 기본 설정(ADR profile_image/00 P6). */
class ProfileImageStorageOffIntegrationTest extends ProfileImageIntegrationTestBase {

    @Test
    void 저장소가_꺼져_있으면_올리기는_503이고_의도_행도_남기지_않는다() throws Exception {
        mockMvc.perform(multipart(HttpMethod.PUT, "/api/v1/me/profile-image")
                        .file(new MockMultipartFile("image", new byte[] {1}))
                        .header("Authorization", bearer(artist)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PROFILE_IMAGE_UNAVAILABLE"));

        assertThat(queuedKeys()).isEmpty();
    }
}

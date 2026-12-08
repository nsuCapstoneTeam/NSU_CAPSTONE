package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;

/** 저장소를 켜지 않은 기본 설정(ADR profile_image/00 P6). */
class ProfileImageStorageOffIntegrationTest extends ProfileImageIntegrationTestBase {

    @Autowired
    private ProfileImageSweeper sweeper;

    @Test
    void 저장소가_꺼져_있으면_정리_작업은_대기열을_건드리지_않는다() {
        jdbcTemplate.update(
                "INSERT INTO profile_image_deletions (object_key, due_at) VALUES (?, now() - INTERVAL '1 second')",
                newKey());

        sweeper.sweep();

        assertThat(jdbcTemplate.queryForObject("SELECT attempts FROM profile_image_deletions", Integer.class))
                .isZero();
    }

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

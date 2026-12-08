package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.StatementCountingConfiguration;
import com.nsu.capstone.StatementLog;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.oauth2.jwt.Jwt;

/** 저장소를 켜지 않은 기본 설정(ADR profile_image/00 P6). */
@Import(StatementCountingConfiguration.class)
class ProfileImageStorageOffIntegrationTest extends ProfileImageIntegrationTestBase {

    @Autowired
    private ProfileImageSweeper sweeper;

    @Autowired
    private ProfileImages profileImages;

    @Autowired
    private StatementLog statements;

    @Test
    void 저장소가_꺼져_있으면_주소_조회는_DB를_읽지_않는다() {
        insertImage(artist);
        statements.clear();

        assertThat(profileImages.mine(Jwt.withTokenValue("token")
                        .header("alg", "none")
                        .subject(artist.getId().toString())
                        .build()))
                .isEmpty();
        assertThat(profileImages.ofArtists(List.of(artist.getId()))).isEmpty();
        assertThat(statements.count()).isZero();
    }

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

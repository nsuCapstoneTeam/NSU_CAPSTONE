package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** 저장소를 켜지 않은 기본 설정에서의 지우기(계약 15, ADR profile_image/00 E). */
class ProfileImageDeleteIntegrationTest extends ProfileImageIntegrationTestBase {

    @Test
    void 저장소가_꺼져_있어도_행을_지우고_키를_삭제_대기열에_남긴다() throws Exception {
        String key = insertImage(artist);

        remove(artist).andExpect(status().isNoContent());

        assertThat(imageKeys(artist)).isEmpty();
        assertThat(queuedKeys()).containsExactly(key);
    }

    private ResultActions remove(User caller) throws Exception {
        return mockMvc.perform(delete("/api/v1/me/profile-image").header("Authorization", bearer(caller)));
    }
}

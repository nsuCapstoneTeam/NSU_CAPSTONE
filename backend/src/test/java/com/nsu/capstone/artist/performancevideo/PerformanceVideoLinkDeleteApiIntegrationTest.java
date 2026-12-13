package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 17 §4.3과 §9 "삭제". */
class PerformanceVideoLinkDeleteApiIntegrationTest extends PerformanceVideoLinkIntegrationTestBase {

    @Test
    void 자기_링크를_지우면_204이고_행이_없어진다() throws Exception {
        String id = addedId(artist, "https://youtu.be/dQw4w9WgXcQ", "축제");

        deleteLink(artist, id).andExpect(status().isNoContent());

        assertThat(linkRows(artist)).isZero();
    }

    @Test
    void 다른_아티스트의_링크와_없는_ID는_204이고_아무것도_지우지_않는다() throws Exception {
        User other = newUser(UserRole.ARTIST, "other-artist@example.com");
        UUID othersLink = insertRow(other, "YOUTUBE", YOUTUBE_ID, null, "남의 영상");

        deleteLink(artist, othersLink.toString()).andExpect(status().isNoContent());
        deleteLink(artist, UUID.randomUUID().toString()).andExpect(status().isNoContent());

        assertThat(linkRows(other)).isOne();
    }

    @Test
    void 정규형_UUID가_아닌_ID는_400_INVALID_PERFORMANCE_VIDEO_LINK_ID다() throws Exception {
        for (String raw : new String[] {"not-a-uuid", "1-1-1-1-1", "0f8fad5bd9cb469fa16570867728950e"}) {
            deleteLink(artist, raw)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_PERFORMANCE_VIDEO_LINK_ID"));
        }
    }

    @Test
    void 대문자_UUID도_정규형이다() throws Exception {
        String id = addedId(artist, "https://youtu.be/dQw4w9WgXcQ", "축제");

        deleteLink(artist, id.toUpperCase()).andExpect(status().isNoContent());

        assertThat(linkRows(artist)).isZero();
    }
}

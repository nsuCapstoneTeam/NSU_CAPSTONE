package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

/** 17 §4.4와 §9 "요청 한도". 출시 설정값(연달아 20건, 30초마다 1건)을 그대로 쓴다. */
class PerformanceVideoLinkRequestLimitIntegrationTest extends PerformanceVideoLinkIntegrationTestBase {

    @Test
    void 추가와_삭제는_한도_하나를_나눠_쓰고_21번째는_429와_Retry_After_30이며_조회는_세지_않는다() throws Exception {
        String id = addedId(artist, "https://youtu.be/dQw4w9WgXcQ", "축제");
        // 본문 400, 주소 400, 경로 값 400, 삭제 204도 1회로 센다
        for (int i = 0; i < 5; i++) {
            postLink(artist, body("https://youtu.be/dQw4w9WgXcQ", " ")).andExpect(status().isBadRequest());
        }
        for (int i = 0; i < 5; i++) {
            postLink(artist, body("https://example.com", "제목")).andExpect(status().isBadRequest());
        }
        for (int i = 0; i < 5; i++) {
            deleteLink(artist, "not-a-uuid").andExpect(status().isBadRequest());
        }
        for (int i = 0; i < 3; i++) {
            getLinks(artist, artist.getId().toString()).andExpect(status().isOk());
        }
        deleteLink(artist, id).andExpect(status().isNoContent());
        for (int i = 0; i < 3; i++) {
            postLink(artist, body("https://vimeo.com/12345678" + i, "영상")).andExpect(status().isCreated());
        }

        postLink(artist, body("https://vimeo.com/987654321", "21번째"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "30"))
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"));
        deleteLink(artist, id).andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "30"));
        getLinks(artist, artist.getId().toString()).andExpect(status().isOk());
        assertThat(linkRows(artist)).isEqualTo(3);
    }
}

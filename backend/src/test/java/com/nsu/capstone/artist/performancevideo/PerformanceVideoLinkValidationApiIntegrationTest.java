package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 17 §2와 §9 "제목"·"형식 오류"·"주소 해석"의 API 쪽. */
class PerformanceVideoLinkValidationApiIntegrationTest extends PerformanceVideoLinkIntegrationTestBase {

    private static final String URL = "https://youtu.be/dQw4w9WgXcQ";

    @Test
    void 제목은_60자까지이고_이모지_60개도_통과한다() throws Exception {
        postLink(artist, body(URL, "가".repeat(60))).andExpect(status().isCreated());
        postLink(artist, body("https://vimeo.com/123456789", "🎤".repeat(60))).andExpect(status().isCreated());

        postLink(artist, body("https://vimeo.com/987654321", "가".repeat(61)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(linkRows(artist)).isEqualTo(2);
    }

    @Test
    void 제목이_비거나_빠지거나_NUL이_있으면_VALIDATION_ERROR이고_행이_없다() throws Exception {
        Map<String, Object> missingTitle = Map.of("url", URL);
        Map<String, Object> missingUrl = Map.of("title", "제목");
        for (Object body : List.of(
                body(URL, "   "),
                body(URL, "\u200B\u200B"),
                body(URL, null),
                missingTitle,
                body(null, "제목"),
                missingUrl,
                body(URL, "제목\u0000"))) {
            postLink(artist, body)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        assertThat(linkRows(artist)).isZero();
    }

    @Test
    void 제목_규칙_위반은_주소_오류보다_먼저다() throws Exception {
        postLink(artist, body("https://example.com/video", " "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void 받는_영상_주소가_아니면_PERFORMANCE_VIDEO_LINK_URL_INVALID이고_행이_없다() throws Exception {
        for (String url : List.of(
                "https://music.youtube.com/watch?v=dQw4w9WgXcQ",
                "javascript:alert(1)",
                "https://youtu.be/dQw4w9WgXc",
                "https:youtu.be/dQw4w9WgXcQ",
                "https://youtu.be/" + "a".repeat(2049))) {
            postLink(artist, body(url, "제목"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("PERFORMANCE_VIDEO_LINK_URL_INVALID"));
        }
        assertThat(linkRows(artist)).isZero();
    }

    @Test
    void 깨진_JSON과_문자열이_아닌_값은_code_없는_표준_400이고_행이_없다() throws Exception {
        for (String json : List.of(
                "{\"url\": ",
                "{\"url\": 123, \"title\": \"제목\"}",
                "{\"url\": \"" + URL + "\", \"title\": true}",
                "{\"url\": \"" + URL + "\", \"title\": 123}",
                "{\"url\": {\"a\": 1}, \"title\": \"제목\"}",
                "{\"url\": \"" + URL + "\", \"title\": [\"제목\"]}")) {
            postRaw(artist, json)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").doesNotExist());
        }
        assertThat(linkRows(artist)).isZero();
    }
}

package com.nsu.capstone.artist.performancevideo;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;

/** 17 §9 "추가와 조회"와 "정규 주소". */
class PerformanceVideoLinkAddApiIntegrationTest extends PerformanceVideoLinkIntegrationTestBase {

    @Test
    void 추가하면_201과_정리한_값을_돌려주고_이어서_한_조회의_값이_같다() throws Exception {
        String id = postLink(artist, body("  https://youtu.be/dQw4w9WgXcQ?si=Xy12  ", "  2026 대학 축제 라이브 "))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isString())
                .andExpect(jsonPath("$.platform").value("YOUTUBE"))
                .andExpect(jsonPath("$.videoId").value(YOUTUBE_ID))
                .andExpect(jsonPath("$.vimeoHash").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.vimeoHash").hasJsonPath())
                .andExpect(jsonPath("$.title").value("2026 대학 축제 라이브"))
                .andExpect(jsonPath("$.url").value("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
                .andReturn()
                .getResponse()
                .getContentAsString()
                .replaceAll("(?s).*\"id\":\"([^\"]+)\".*", "$1");

        getLinks(artist, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].platform").value("YOUTUBE"))
                .andExpect(jsonPath("$.items[0].videoId").value(YOUTUBE_ID))
                .andExpect(jsonPath("$.items[0].vimeoHash").hasJsonPath())
                .andExpect(jsonPath("$.items[0].title").value("2026 대학 축제 라이브"))
                .andExpect(jsonPath("$.items[0].url").value("https://www.youtube.com/watch?v=dQw4w9WgXcQ"));
    }

    @Test
    void 목록은_최근에_추가한_것이_앞이고_Vimeo_해시는_정규_주소에_들어간다() throws Exception {
        String youtube = addedId(artist, "https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=30s", "축제");
        String vimeo = addedId(artist, "https://vimeo.com/123456789/abcdef1234", "단독 공연");

        getLinks(artist, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(vimeo))
                .andExpect(jsonPath("$.items[0].platform").value("VIMEO"))
                .andExpect(jsonPath("$.items[0].vimeoHash").value("abcdef1234"))
                .andExpect(jsonPath("$.items[0].url").value("https://vimeo.com/123456789/abcdef1234"))
                .andExpect(jsonPath("$.items[1].id").value(youtube))
                .andExpect(jsonPath("$.items[1].url").value("https://www.youtube.com/watch?v=dQw4w9WgXcQ"));
    }

    @Test
    void 링크가_없으면_빈_목록이다() throws Exception {
        getLinks(artist, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.items").isEmpty());
    }
}

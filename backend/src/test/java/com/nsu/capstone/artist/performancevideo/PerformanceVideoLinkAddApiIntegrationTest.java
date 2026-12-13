package com.nsu.capstone.artist.performancevideo;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.UUID;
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
        // 등록 시각은 DB 시각이라 따로 보낸 두 요청의 등록 시각이 다르다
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
    void 추가_시각과_UUID_순서가_저장_순서와_반대여도_나중에_저장된_링크가_앞이다() throws Exception {
        // 목록 순서는 등록 번호(seq)다. 추가 시각(created_at)은 트랜잭션 시작 시각이라 순서에 쓰지 않는다(17 §3).
        // 요청 한도가 시계를 쓰므로 시계를 되돌리는 API 요청은 429가 된다. 운영자 SQL처럼 시각과 id를 정해 넣는다
        UUID firstSavedId = UUID.fromString("00000000-0000-7000-8000-000000000002");
        UUID lastSavedId = UUID.fromString("00000000-0000-7000-8000-000000000001");
        insertRowAt(firstSavedId, "AAAAAAAAA01", "먼저 저장, 늦은 시각", Duration.ofHours(1));
        insertRowAt(lastSavedId, YOUTUBE_ID, "나중에 저장, 이른 시각", Duration.ZERO);

        getLinks(artist, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(lastSavedId.toString()))
                .andExpect(jsonPath("$.items[1].id").value(firstSavedId.toString()));
    }

    private void insertRowAt(UUID id, String videoId, String title, Duration afterNow) {
        jdbcTemplate.update("""
                INSERT INTO performance_video_links (id, artist_id, platform, video_id, title, created_at)
                VALUES (?, ?, 'YOUTUBE', ?, ?, now() + CAST(? AS interval))""", id, artist.getId(), videoId, title, afterNow.toSeconds() + " seconds");
    }

    @Test
    void 링크가_없으면_빈_목록이다() throws Exception {
        getLinks(artist, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.items").isEmpty());
    }
}

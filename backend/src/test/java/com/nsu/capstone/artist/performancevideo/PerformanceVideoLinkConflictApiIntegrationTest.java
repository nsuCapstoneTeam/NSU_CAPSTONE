package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import org.junit.jupiter.api.Test;

/** 17 §9 "중복과 상한". */
class PerformanceVideoLinkConflictApiIntegrationTest extends PerformanceVideoLinkIntegrationTestBase {

    @Test
    void 주소_모양이_달라도_같은_YouTube_영상이면_409_ALREADY_EXISTS다() throws Exception {
        addedId(artist, "https://youtu.be/dQw4w9WgXcQ", "축제");

        postLink(artist, body("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=10s", "다시"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS"));
        assertThat(linkRows(artist)).isOne();
    }

    @Test
    void 해시만_다른_Vimeo_영상은_같은_영상이라_409_ALREADY_EXISTS다() throws Exception {
        addedId(artist, "https://vimeo.com/123456789", "단독 공연");

        postLink(artist, body("https://vimeo.com/123456789/abcdef1234", "다시"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS"));
    }

    @Test
    void 열_개_다음_추가는_409_LIMIT_EXCEEDED이고_행이_늘지_않는다() throws Exception {
        insertYoutubeRows(artist, 10);

        postLink(artist, body("https://youtu.be/dQw4w9WgXcQ", "11번째"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PERFORMANCE_VIDEO_LINK_LIMIT_EXCEEDED"));
        assertThat(linkRows(artist)).isEqualTo(10);
    }

    /** 10번째 추가의 응답을 받지 못해 다시 보낸 요청이 "이미 등록함"을 받아야 한다(17 §4.4). */
    @Test
    void 열_개일_때_이미_있는_영상을_보내면_중복이_먼저다() throws Exception {
        insertYoutubeRows(artist, 10);

        postLink(artist, body("https://youtu.be/AAAAAAAAA09", "다시"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS"));
    }

    @Test
    void 다른_아티스트가_등록한_같은_영상은_201이다() throws Exception {
        User other = newUser(UserRole.ARTIST, "other-artist@example.com");
        insertRow(other, "YOUTUBE", YOUTUBE_ID, null, "남의 영상");

        postLink(artist, body("https://youtu.be/dQw4w9WgXcQ", "내 영상")).andExpect(status().isCreated());
    }
}

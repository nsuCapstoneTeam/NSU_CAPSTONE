package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 17 §9 "접근"과 "계정 상태". */
class PerformanceVideoLinkAccessApiIntegrationTest extends PerformanceVideoLinkIntegrationTestBase {

    @Test
    void 토큰이_없으면_세_동작_모두_401이다() throws Exception {
        mockMvc.perform(post(MY_PATH).contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
        mockMvc.perform(delete(MY_PATH + "/" + UUID.randomUUID()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
        mockMvc.perform(get("/api/v1/artists/" + artist.getId() + "/performance-video-links"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    @Test
    void EVENT_PARTNER의_추가와_삭제는_본문이_깨져도_403이다() throws Exception {
        postLink(partner, body("https://youtu.be/dQw4w9WgXcQ", "제목"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        postRaw(partner, "{broken")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        deleteLink(partner, "not-a-uuid")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        assertThat(linkRows(partner)).isZero();
    }

    @Test
    void EVENT_PARTNER는_ACTIVE_아티스트의_목록을_본다() throws Exception {
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "축제");

        getLinks(partner, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].videoId").value(YOUTUBE_ID));
    }

    @Test
    void EVENT_PARTNER가_보는_대상이_ACTIVE_아티스트가_아니면_404다() throws Exception {
        User suspended = newUser(UserRole.ARTIST, "suspended@example.com");
        User withdrawn = newUser(UserRole.ARTIST, "withdrawn@example.com");
        User otherPartner = newUser(UserRole.EVENT_PARTNER, "other-partner@example.com");
        changeStatus(suspended, "SUSPENDED");
        changeStatus(withdrawn, "WITHDRAWN");

        for (UUID target : new UUID[] {suspended.getId(), withdrawn.getId(), otherPartner.getId(), UUID.randomUUID()}) {
            getLinks(partner, target.toString())
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("ARTIST_NOT_FOUND"));
        }
    }

    @Test
    void ARTIST가_남의_목록을_부르면_대상이_없어도_403이다() throws Exception {
        User other = newUser(UserRole.ARTIST, "other-artist@example.com");

        for (UUID target : new UUID[] {other.getId(), UUID.randomUUID()}) {
            getLinks(artist, target.toString())
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
    }

    @Test
    void 축약형_artistId는_400_INVALID_ARTIST_ID다() throws Exception {
        getLinks(partner, "1-1-1-1-1")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ARTIST_ID"));
    }

    @Test
    void 정지된_아티스트는_본문이_틀려도_추가가_403이고_삭제와_자기_목록_조회는_된다() throws Exception {
        UUID id = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "축제");
        changeStatus(artist, "SUSPENDED");

        postLink(artist, body("https://vimeo.com/123456789", "새 영상"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        postLink(artist, body("https://example.com", " "))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        getLinks(artist, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id.toString()));
        deleteLink(artist, id.toString()).andExpect(status().isNoContent());

        assertThat(linkRows(artist)).isZero();
    }

    /** NSU-167 D3이 들어가 탈퇴한 계정의 토큰은 세 요청 모두 인증 단계에서 401이다(17 §4.4). */
    @Test
    void 탈퇴한_계정의_유효한_토큰은_추가_삭제_자기_조회_모두_401이다() throws Exception {
        changeStatus(artist, "WITHDRAWN");

        postLink(artist, body("https://youtu.be/dQw4w9WgXcQ", "제목"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
        deleteLink(artist, UUID.randomUUID().toString())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
        getLinks(artist, artist.getId().toString())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }
}

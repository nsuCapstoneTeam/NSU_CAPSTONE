package com.nsu.capstone.music;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.json.JsonCompareMode;

/** 기본 설정은 저장소가 꺼져 있다(ADR music_upload/04 Consequences). */
class MusicUnavailableIntegrationTest extends EventIntegrationTestBase {

    @AfterEach
    void deleteIdentityRows() {
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
    }

    @Test
    void 저장소가_꺼져_있어도_내_곡_목록은_200이다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "disabled-list@example.com");

        mockMvc.perform(get("/api/v1/me/music").header(HttpHeaders.AUTHORIZATION, bearer(artist)))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"items\":[],\"deletedItems\":[]}", JsonCompareMode.STRICT));
    }

    @Test
    void 저장소가_꺼져_있으면_본문을_해석하기_전에_503이다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "disabled-upload@example.com");
        MusicFixtures.recordSandboxVerification(jdbcTemplate, uuidV7Generator, artist.getId());

        mockMvc.perform(multipart("/api/v1/me/music").header(HttpHeaders.AUTHORIZATION, bearer(artist)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("MUSIC_UPLOAD_UNAVAILABLE"));
    }
}

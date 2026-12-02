package com.nsu.capstone.admin;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.ResultActions;

/** 관리자 아티스트 조회 API(계약 12). */
class AdminArtistApiIntegrationTest extends AdminIntegrationTestBase {

    private static final String SUMMARY = "/api/admin/v1/artists/{artistId}";

    private AdminTestKey key;
    private User artist;

    @BeforeEach
    void keyAndArtist() throws Exception {
        key = issueKeyTo("octocat");
        artist = newUser(UserRole.ARTIST, "artist@example.com");
    }

    @Test
    void 확인_기록과_연결이_없는_아티스트의_요약은_빈_목록이고_ID는_소문자다() throws Exception {
        UUID id = artist.getId();

        adminGet(SUMMARY, id.toString().toUpperCase(Locale.ROOT))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                                {"artistId":"%s","accountStatus":"ACTIVE","evidence":[],"externalAccounts":[]}""".formatted(id), JsonCompareMode.STRICT));
    }

    @Test
    void 없는_ID와_EVENT_PARTNER의_ID는_ARTIST_NOT_FOUND다() throws Exception {
        for (UUID id : List.of(uuidV7Generator.generate(), partner.getId())) {
            adminGet(SUMMARY, id)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("ARTIST_NOT_FOUND"));
        }
    }

    private ResultActions adminGet(String path, Object... variables) throws Exception {
        return mockMvc.perform(get(path, variables).with(adminPort()).header(HttpHeaders.AUTHORIZATION, key.bearer()));
    }
}

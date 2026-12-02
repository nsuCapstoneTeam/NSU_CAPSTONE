package com.nsu.capstone.music;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.verification.identity.IdentityVerifications;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** 검사 2를 지난 뒤 본인확인을 읽기 전에 계정 상태가 바뀌는 경합(ADR music_upload/04 §8 2-1, §13 "계정 상태 경합") */
class MusicAccountRaceIntegrationTest extends EventIntegrationTestBase {

    @MockitoSpyBean
    private IdentityVerifications identities;

    @Test
    void 검사_뒤에_정지된_아티스트의_업로드는_본인확인이_아니라_ACCESS_DENIED다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "race-suspended@example.com");
        doAnswer(call -> {
                    jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", artist.getId());
                    return call.callRealMethod();
                })
                .when(identities)
                .isVerifiedArtist(any());

        mockMvc.perform(multipart("/api/v1/me/music").header(HttpHeaders.AUTHORIZATION, bearer(artist)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }
}

package com.nsu.capstone.partner.savedartist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** 시연 서버(계약 18 §10 저장 API "시연 서버", 00 §8). 허용 목록 밖 계정의 저장·해제는 막고 목록은 연다. */
@TestPropertySource(properties = {"nsu.test.demo-write.real-decision=true", "app.demo-write.allowed-emails="})
class SavedArtistDemoWriteIntegrationTest extends SavedArtistIntegrationTestBase {

    @Test
    void 시연_서버_허용_목록_밖_EVENT_PARTNER의_저장과_해제는_403_DEMO_WRITE_NOT_ALLOWED이고_행이_바뀌지_않으며_목록은_200() throws Exception {
        insertRow(partner, artist);
        User other = newUser(UserRole.ARTIST, "other@example.com");

        save(partner, other)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DEMO_WRITE_NOT_ALLOWED"));
        remove(partner, artist)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DEMO_WRITE_NOT_ALLOWED"));

        assertThat(rows(partner)).isEqualTo(1);
        list(partner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
    }
}

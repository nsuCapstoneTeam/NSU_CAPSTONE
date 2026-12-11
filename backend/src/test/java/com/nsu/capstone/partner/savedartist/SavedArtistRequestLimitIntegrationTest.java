package com.nsu.capstone.partner.savedartist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** 요청 한도(계약 18 §5 "관심 아티스트" 한도, §10 저장 API "요청 한도"). 출시 값(연달아 20건, 10초마다 1건)을 다시 적는다. */
@TestPropertySource(
        properties = {
            "user-request-limit.budgets.saved-artist.capacity=20",
            "user-request-limit.budgets.saved-artist.refill-every=PT10S"
        })
class SavedArtistRequestLimitIntegrationTest extends SavedArtistIntegrationTestBase {

    @Test
    void 요청_한도_저장과_해제를_섞은_21번째는_429이고_Retry_After는_10초_이하다() throws Exception {
        for (int i = 0; i < 3; i++) {
            // 한도보다 앞의 거절과 목록은 한도를 쓰지 않는다
            save(artist, artist).andExpect(status().isForbidden());
            list(partner).andExpect(status().isOk());
        }
        for (int i = 0; i < 100; i++) {
            insertRow(partner, newUser(UserRole.ARTIST, "limit-" + i + "@example.com"));
        }
        User newcomer = newUser(UserRole.ARTIST, "newcomer@example.com");

        save(partner, "1-2-3-4-5").andExpect(jsonPath("$.code").value("INVALID_ARTIST_ID"));
        save(partner, UUID.randomUUID().toString()).andExpect(jsonPath("$.code").value("ARTIST_NOT_FOUND"));
        save(partner, newcomer).andExpect(jsonPath("$.code").value("SAVED_ARTIST_LIMIT_EXCEEDED"));
        for (int i = 0; i < 17; i++) {
            remove(partner, UUID.randomUUID().toString()).andExpect(status().isNoContent());
        }

        String retryAfter = save(partner, newcomer)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"))
                .andReturn()
                .getResponse()
                .getHeader("Retry-After");
        assertThat(Integer.parseInt(retryAfter)).isBetween(1, 10);
        remove(partner, newcomer).andExpect(status().isTooManyRequests());
    }
}

package com.nsu.capstone.artist.airecommendation;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** 켜기·끄기는 프로필 한도를 함께 쓴다(API 13 §4). 이 클래스만 한도를 두 번으로 줄인다. */
@TestPropertySource(
        properties = {
            "user-request-limit.budgets.profile.capacity=2",
            "user-request-limit.budgets.profile.refill-every=PT2M"
        })
class AiRecommendationRequestLimitIntegrationTest extends AiRecommendationIntegrationTestBase {

    @Test
    void refusesWritesOverTheAccountLimitWithRetryAfter() throws Exception {
        turnOn(artist, "v1", 0).andExpect(status().isOk());
        turnOff(artist).andExpect(status().isNoContent());

        turnOff(artist)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"))
                .andExpect(header().exists("Retry-After"));
        // 429는 계정 상태·본문 검사보다 앞이다
        changeStatus(artist, "SUSPENDED");
        putRaw(artist, "{}").andExpect(status().isTooManyRequests());

        getSetting(artist).andExpect(status().isOk());
    }
}

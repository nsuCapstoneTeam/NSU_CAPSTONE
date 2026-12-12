package com.nsu.capstone.offer;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

/**
 * 쓰기 넷(지원·섭외 요청·취소·거절)이 계정별 요청 한도 OFFER 하나를 나눠 쓰고 목록은 쓰지 않는다(ADR offers/00 D14, 계약 22
 * §5). 통합 테스트의 기본 한도는 넉넉하므로 이 클래스만 출시 값을 다시 적는다. 시계는 고정되어 있다.
 */
@TestPropertySource(
        properties = {
            "user-request-limit.budgets.offer.capacity=20",
            "user-request-limit.budgets.offer.refill-every=PT1M"
        })
class OfferRequestLimitIntegrationTest extends OfferIntegrationTestBase {

    private static final String FEE = "{\"fee\": 1000}";

    private static void expectTooManyRequests(ResultActions result) throws Exception {
        result.andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"));
    }

    @Test
    void 아티스트의_지원과_취소는_한도_하나를_나눠_쓰고_21번째는_429와_Retry_After_60이다() throws Exception {
        for (int i = 0; i < 10; i++) {
            apply(artist, UUID.randomUUID(), FEE).andExpect(status().isNotFound());
            cancel(artist, UUID.randomUUID()).andExpect(status().isNotFound());
        }

        expectTooManyRequests(apply(artist, UUID.randomUUID(), FEE));
        expectTooManyRequests(cancel(artist, UUID.randomUUID()));
        myOffers(artist).andExpect(status().isOk());
        sendOffer(partner, UUID.randomUUID(), offerBody(artist, FEE.substring(1, FEE.length() - 1)))
                .andExpect(status().isNotFound());
    }

    @Test
    void 등록자의_섭외_요청과_거절도_한도_하나를_나눠_쓰고_목록은_한도를_쓰지_않는다() throws Exception {
        UUID eventId = newEvent();
        String body = offerBody(artist, "\"fee\": 1000");
        for (int i = 0; i < 10; i++) {
            sendOffer(partner, UUID.randomUUID(), body).andExpect(status().isNotFound());
            reject(partner, UUID.randomUUID()).andExpect(status().isNotFound());
        }

        expectTooManyRequests(sendOffer(partner, eventId, body));
        expectTooManyRequests(reject(partner, UUID.randomUUID()));
        for (int i = 0; i < 25; i++) {
            eventOffers(partner, eventId).andExpect(status().isOk());
        }
    }
}

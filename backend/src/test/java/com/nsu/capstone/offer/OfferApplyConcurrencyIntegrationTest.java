package com.nsu.capstone.offer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/** 지원과 다른 쓰기가 겹칠 때(ADR offers/00 D7, D8). 잠금 대기는 pg_stat_activity로 확인한다. */
class OfferApplyConcurrencyIntegrationTest extends OfferIntegrationTestBase {

    private static final String FEE_ONLY = "{\"fee\": 500000}";

    private CompletableFuture<MvcResult> applyAsync(UUID eventId) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return apply(artist, eventId, FEE_ONLY).andReturn();
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        });
    }

    @Test
    void 등록자_수정이_커밋되기_전에_온_지원은_수정이_끝난_뒤_503이고_다시_보내면_201이다() throws Exception {
        UUID eventId = newEvent();
        MvcResult result;
        try (HeldLock editing = new HeldLock("UPDATE events SET name = '바뀐 이름' WHERE id = '" + eventId + "'")) {
            CompletableFuture<MvcResult> applying = applyAsync(eventId);
            awaitLockWait("INSERT INTO offers");
            editing.commit();
            result = applying.get(WAIT_SECONDS, java.util.concurrent.TimeUnit.SECONDS);
        }

        assertThat(result.getResponse().getStatus()).isEqualTo(503);
        assertThat(result.getResponse().getContentAsString()).contains("OFFER_BUSY");
        assertThat(offerRows()).isZero();

        apply(artist, eventId, FEE_ONLY).andReturn();
        assertThat(offerRows()).isEqualTo(1);
    }
}

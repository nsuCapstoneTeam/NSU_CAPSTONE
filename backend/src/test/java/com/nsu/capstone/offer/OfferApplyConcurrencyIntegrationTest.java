package com.nsu.capstone.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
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
            result = applying.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }

        assertThat(result.getResponse().getStatus()).isEqualTo(503);
        assertThat(result.getResponse().getContentAsString()).contains("OFFER_BUSY");
        assertThat(offerRows()).isZero();

        apply(artist, eventId, FEE_ONLY).andReturn();
        assertThat(offerRows()).isEqualTo(1);
    }

    @Test
    void 같은_쌍의_지원이_동시에_오면_하나만_201이고_나머지는_409다() throws Exception {
        UUID eventId = newEvent();
        MvcResult result;
        try (HeldLock first = new HeldLock(sentApplicationInsert(eventId))) {
            CompletableFuture<MvcResult> second = applyAsync(eventId);
            awaitLockWait("INSERT INTO offers");
            first.commit();
            result = second.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }

        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        assertThat(result.getResponse().getContentAsString()).contains("OFFER_ALREADY_EXISTS");
        assertThat(offerRows()).isEqualTo(1);
    }

    @Test
    void 같은_쌍의_섭외_요청이_커밋_전이면_지원은_기다린_뒤_409다() throws Exception {
        UUID eventId = newEvent();
        MvcResult result;
        try (HeldLock first =
                new HeldLock(sentApplicationInsert(eventId).replace("'ARTIST', 'SENT'", "'EVENT_PARTNER', 'SENT'"))) {
            CompletableFuture<MvcResult> second = applyAsync(eventId);
            awaitLockWait("INSERT INTO offers");
            first.commit();
            result = second.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }

        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        assertThat(result.getResponse().getContentAsString()).contains("OFFER_ALREADY_EXISTS");
        assertThat(offerRows()).isEqualTo(1);
    }

    @Test
    void 앞의_지원이_롤백되면_기다리던_지원이_201이다() throws Exception {
        UUID eventId = newEvent();
        MvcResult result;
        try (HeldLock first = new HeldLock(sentApplicationInsert(eventId))) {
            CompletableFuture<MvcResult> second = applyAsync(eventId);
            awaitLockWait("INSERT INTO offers");
            first.close();
            result = second.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }

        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        assertThat(offerRows()).isEqualTo(1);
    }

    @Test
    void 잠금을_3초_안에_못_잡으면_거절이_503이고_상태가_그대로다() throws Exception {
        UUID offerId = UUID.randomUUID();
        insertOffer(offerId, newEvent(), partner, artist, "ARTIST", "SENT");
        try (HeldLock holding = new HeldLock("SELECT 1 FROM offers WHERE id = '" + offerId + "' FOR UPDATE")) {
            reject(partner, offerId)
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("OFFER_BUSY"));
        }

        assertThat(offerStatus(offerId)).isEqualTo("SENT");
    }

    private String sentApplicationInsert(UUID eventId) {
        return "INSERT INTO offers (id, event_id, event_partner_id, artist_id, initiator, status, fee, message,"
                + " event_revision, created_at) VALUES ('" + UUID.randomUUID() + "', '" + eventId + "', '"
                + partner.getId() + "', '" + artist.getId() + "', 'ARTIST', 'SENT', 1, NULL, 0, now())";
    }
}

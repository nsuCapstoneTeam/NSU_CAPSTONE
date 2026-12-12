package com.nsu.capstone.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.support.UuidV7Generator;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * 읽은 뒤 쓰기 전에 다른 쓰기가 커밋될 때(ADR offers/00 D7, D8, D10, "원칙을 지키는 테스트" 3·5·7행). 지원은 REPEATABLE READ라
 * 확인을 마친 뒤 새 id를 만드는 순간(INSERT 직전)에 다른 요청을 끼워 넣어 본다. 거절이 어느 단계에서 기다리게 할지는 그
 * 단계가 잠그려는 행을 다른 연결이 쥐게 해서 정한다.
 */
class OfferStaleSnapshotIntegrationTest extends OfferIntegrationTestBase {

    private static final String FEE_ONLY = "{\"fee\": 500000}";

    @MockitoSpyBean
    UuidV7Generator generator;

    private final AtomicBoolean armed = new AtomicBoolean();

    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    /** 다음에 새 id를 만들 때 한 번만 {@code other}를 다른 스레드에서 실행하고 끝날 때까지 기다린다. */
    private void beforeInsert(ThrowingRunnable other) {
        doAnswer(invocation -> {
                    if (armed.compareAndSet(true, false)) {
                        CompletableFuture.runAsync(() -> {
                                    try {
                                        other.run();
                                    } catch (Exception exception) {
                                        throw new IllegalStateException(exception);
                                    }
                                })
                                .get(WAIT_SECONDS, TimeUnit.SECONDS);
                    }
                    return invocation.callRealMethod();
                })
                .when(generator)
                .generate();
        armed.set(true);
    }

    private CompletableFuture<Integer> rejectAsync(UUID offerId) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return reject(partner, offerId).andReturn().getResponse().getStatus();
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        });
    }

    @Test
    void 스냅숏_뒤에_행사가_취소되면_지원은_503이고_다시_보내면_409다() throws Exception {
        UUID eventId = newEvent();
        beforeInsert(() -> mockMvc.perform(
                        put("/api/v1/events/" + eventId + "/cancellation").header("Authorization", bearer(partner)))
                .andExpect(status().isOk()));

        apply(artist, eventId, FEE_ONLY)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("OFFER_BUSY"));

        assertThat(offerRows()).isZero();
        apply(artist, eventId, FEE_ONLY)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_CANCELLED"));
    }

    @Test
    void 스냅숏_뒤에_행사가_삭제되면_지원은_503이고_다시_보내면_404다() throws Exception {
        UUID eventId = newEvent();
        beforeInsert(() -> mockMvc.perform(delete("/api/v1/events/" + eventId).header("Authorization", bearer(partner)))
                .andExpect(status().isNoContent()));

        apply(artist, eventId, FEE_ONLY)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("OFFER_BUSY"));

        assertThat(offerRows()).isZero();
        apply(artist, eventId, FEE_ONLY)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));
    }

    @Test
    void 스냅숏_뒤에_같은_쌍의_지원이_커밋되고_거절되면_먼저_온_지원은_409_OFFER_REJECTED다() throws Exception {
        UUID eventId = newEvent();
        beforeInsert(() -> insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "REJECTED"));

        apply(artist, eventId, FEE_ONLY)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OFFER_REJECTED"));

        assertThat(offerRows()).isEqualTo(1);
    }

    @Test
    void 거절이_섭외_건을_잠근_채_커밋_전이면_같은_방향의_섭외_요청은_거절_뒤_409_OFFER_REJECTED다() throws Exception {
        UUID eventId = newEvent();
        UUID offerId = UUID.randomUUID();
        insertOffer(offerId, eventId, partner, artist, "EVENT_PARTNER", "SENT");

        try (HeldLock rejecting =
                new HeldLock("UPDATE offers SET status = 'REJECTED', closed_at = now() WHERE id = '" + offerId + "'")) {
            CompletableFuture<Integer> sending = CompletableFuture.supplyAsync(() -> {
                try {
                    return sendOffer(partner, eventId, offerBody(artist, "\"fee\": 500000"))
                            .andReturn()
                            .getResponse()
                            .getStatus();
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            });
            awaitLockWait("FOR SHARE");
            assertThat(sending).isNotDone();
            rejecting.commit();

            assertThat(sending.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(409);
        }
        assertThat(offerRows()).isEqualTo(1);
    }

    @Test
    void 아티스트_정지가_커밋_전이면_거절은_기다린_뒤_404이고_섭외_건은_그대로다() throws Exception {
        UUID eventId = newEvent();
        UUID offerId = UUID.randomUUID();
        insertOffer(offerId, eventId, partner, artist, "ARTIST", "SENT");

        try (HeldLock suspension =
                new HeldLock("UPDATE users SET status = 'SUSPENDED' WHERE id = '" + artist.getId() + "'")) {
            CompletableFuture<Integer> rejecting = rejectAsync(offerId);
            awaitLockWait("FOR SHARE");
            assertThat(rejecting).isNotDone();
            suspension.commit();

            assertThat(rejecting.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(404);
        }
        assertThat(offerStatus(offerId)).isEqualTo("SENT");
    }

    @Test
    void 거절이_상대_계정_행을_잠근_동안_정지는_거절이_커밋될_때까지_기다린다() throws Exception {
        UUID eventId = newEvent();
        UUID offerId = UUID.randomUUID();
        insertOffer(offerId, eventId, partner, artist, "ARTIST", "SENT");

        CompletableFuture<Integer> rejecting;
        CompletableFuture<Integer> suspending;
        try (HeldLock holdingOffer = new HeldLock("SELECT 1 FROM offers WHERE id = '" + offerId + "' FOR UPDATE")) {
            rejecting = rejectAsync(offerId);
            awaitLockWait("FOR UPDATE OF o");
            suspending = CompletableFuture.supplyAsync(
                    () -> jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", artist.getId()));
            awaitLockWait("UPDATE users");
            assertThat(suspending).isNotDone();
        }

        assertThat(rejecting.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(204);
        assertThat(suspending.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
        assertThat(offerStatus(offerId)).isEqualTo("REJECTED");
    }

    @Test
    void 거절이_상대_확인에서_기다리는_동안_행사_삭제와_정지_해제가_커밋되면_404이고_행은_SENT_그대로다() throws Exception {
        UUID eventId = newEvent();
        UUID offerId = UUID.randomUUID();
        insertOffer(offerId, eventId, partner, artist, "ARTIST", "SENT");

        try (HeldLock changing = new HeldLock(
                "UPDATE users SET status = 'SUSPENDED' WHERE id = '" + artist.getId() + "'",
                "UPDATE events SET deleted_at = now() WHERE id = '" + eventId + "'",
                "UPDATE users SET status = 'ACTIVE' WHERE id = '" + artist.getId() + "'")) {
            CompletableFuture<Integer> rejecting = rejectAsync(offerId);
            awaitLockWait("FOR SHARE");
            assertThat(rejecting).isNotDone();
            changing.commit();

            assertThat(rejecting.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(404);
        }
        assertThat(offerStatus(offerId)).isEqualTo("SENT");
    }
}

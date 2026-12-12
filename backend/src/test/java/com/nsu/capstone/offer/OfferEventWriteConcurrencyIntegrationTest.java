package com.nsu.capstone.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;

import com.nsu.capstone.event.application.HasOffers;
import com.nsu.capstone.identity.domain.User;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** 행사 삭제와 섭외 건·계정 상태가 겹칠 때(ADR offers/00 D17, "원칙을 지키는 테스트" 6행). */
class OfferEventWriteConcurrencyIntegrationTest extends OfferIntegrationTestBase {

    @MockitoSpyBean
    HasOffers hasOffers;

    private CompletableFuture<Integer> deleteAsync(UUID eventId) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return mockMvc.perform(delete("/api/v1/events/" + eventId).header("Authorization", bearer(partner)))
                        .andReturn()
                        .getResponse()
                        .getStatus();
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        });
    }

    @Test
    void 정지된_아티스트만_있는_행사의_삭제가_계정_행을_잡은_동안_정지_해제는_삭제가_끝나길_기다린다() throws Exception {
        UUID eventId = newEvent();
        User suspended = newArtist("suspended@example.com");
        insertOffer(UUID.randomUUID(), eventId, partner, suspended, "ARTIST", "SENT");
        changeStatus(suspended, "SUSPENDED");
        CountDownLatch portDone = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
                    Object result = invocation.callRealMethod();
                    portDone.countDown();
                    release.await(WAIT_SECONDS, TimeUnit.SECONDS);
                    return result;
                })
                .when(hasOffers)
                .exists(eventId);

        CompletableFuture<Integer> deleting = deleteAsync(eventId);
        assertThat(portDone.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<Integer> unsuspending = CompletableFuture.supplyAsync(
                () -> jdbcTemplate.update("UPDATE users SET status = 'ACTIVE' WHERE id = ?", suspended.getId()));
        awaitLockWait("UPDATE users");
        assertThat(unsuspending).isNotDone();

        release.countDown();

        assertThat(deleting.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(204);
        assertThat(unsuspending.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
    }

    @Test
    void ACTIVE_아티스트의_섭외_건이_있으면_정지된_다른_아티스트의_계정_잠금을_기다리지_않고_409다() throws Exception {
        UUID eventId = newEvent();
        User suspended = newArtist("suspended@example.com");
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "SENT");
        insertOffer(UUID.randomUUID(), eventId, partner, suspended, "ARTIST", "SENT");
        changeStatus(suspended, "SUSPENDED");

        try (HeldLock holding = new HeldLock("SELECT 1 FROM users WHERE id = '" + suspended.getId() + "' FOR UPDATE")) {
            assertThat(deleteAsync(eventId).get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(409);
        }
    }
}

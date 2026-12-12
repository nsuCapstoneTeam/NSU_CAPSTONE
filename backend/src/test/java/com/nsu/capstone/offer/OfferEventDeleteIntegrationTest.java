package com.nsu.capstone.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** 섭외 건이 있는 행사의 삭제(계약 03 §5.6, ADR offers/00 결정 8). */
class OfferEventDeleteIntegrationTest extends OfferIntegrationTestBase {

    @Test
    void ACTIVE_아티스트의_섭외_건이_있는_행사는_삭제할_수_없다() throws Exception {
        UUID eventId = newEvent();
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "SENT");

        deleteEvent(eventId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_HAS_OFFERS"));

        assertNotDeleted(eventId);
    }

    @Test
    void 섭외_건이_있어_409면_무대_도면_행도_삭제_대기열도_그대로다() throws Exception {
        UUID eventId = newEvent();
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "SENT");
        String planKey = "private/event-stage-plans/" + UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO event_stage_plans (event_id, object_key, byte_size, updated_at) VALUES (?, ?, 1, now())",
                eventId,
                planKey);

        deleteEvent(eventId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_HAS_OFFERS"));

        assertNotDeleted(eventId);
        assertThat(jdbcTemplate.queryForList(
                        "SELECT object_key FROM event_stage_plans WHERE event_id = ?", String.class, eventId))
                .containsExactly(planKey);
        assertThat(jdbcTemplate.queryForList("SELECT object_key FROM event_stage_plan_deletions", String.class))
                .isEmpty();
    }

    @Test
    void 끝난_섭외_건도_행사_삭제를_막는다() throws Exception {
        UUID cancelled = newEvent();
        UUID rejected = newEvent();
        insertOffer(UUID.randomUUID(), cancelled, partner, artist, "ARTIST", "CANCELLED");
        insertOffer(UUID.randomUUID(), rejected, partner, artist, "EVENT_PARTNER", "REJECTED");

        deleteEvent(cancelled)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_HAS_OFFERS"));
        deleteEvent(rejected)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_HAS_OFFERS"));
    }

    @Test
    void 섭외_건이_없는_행사와_다른_행사의_섭외_건만_있는_행사는_삭제된다() throws Exception {
        UUID withoutOffers = newEvent();
        UUID other = newEvent();
        UUID target = newEvent();
        insertOffer(UUID.randomUUID(), other, partner, artist, "ARTIST", "SENT");

        deleteEvent(withoutOffers).andExpect(status().isNoContent());
        deleteEvent(target).andExpect(status().isNoContent());
    }

    @Test
    void 정지된_아티스트의_섭외_건은_세지_않아_삭제되고_정지가_풀린_뒤에는_삭제할_수_없다() throws Exception {
        UUID deleted = newEvent();
        UUID kept = newEvent();
        insertOffer(UUID.randomUUID(), deleted, partner, artist, "ARTIST", "SENT");
        insertOffer(UUID.randomUUID(), kept, partner, artist, "ARTIST", "SENT");
        changeStatus(artist, "SUSPENDED");

        deleteEvent(deleted).andExpect(status().isNoContent());

        changeStatus(artist, "ACTIVE");
        deleteEvent(kept)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_HAS_OFFERS"));
    }

    @Test
    void 정지가_커밋되기_전이면_아티스트가_아직_ACTIVE라_기다리지_않고_409이고_행사는_남는다() throws Exception {
        UUID eventId = newEvent();
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "SENT");

        try (HeldLock suspension =
                new HeldLock("UPDATE users SET status = 'SUSPENDED' WHERE id = '" + artist.getId() + "'")) {
            var deletion = CompletableFuture.supplyAsync(() -> {
                try {
                    return deleteEvent(eventId).andReturn().getResponse().getStatus();
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            });

            assertThat(deletion.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(409);
        }
        assertNotDeleted(eventId);
    }

    @Test
    void 정지된_아티스트의_계정_행이_잠겨_있으면_삭제는_잠금_대기_한도_뒤_503이고_행사는_남는다() throws Exception {
        UUID eventId = newEvent();
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "SENT");
        changeStatus(artist, "SUSPENDED");

        try (HeldLock accountChange =
                new HeldLock("UPDATE users SET status = 'SUSPENDED' WHERE id = '" + artist.getId() + "'")) {
            var deletion = CompletableFuture.supplyAsync(() -> {
                try {
                    var response = deleteEvent(eventId).andReturn().getResponse();
                    return response.getStatus() + " " + response.getContentAsString();
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            });
            awaitLockWait("users");

            assertThat(deletion.get(WAIT_SECONDS, TimeUnit.SECONDS))
                    .startsWith("503")
                    .contains("OFFER_BUSY");
        }
        assertNotDeleted(eventId);
    }

    /** 도면 표와 삭제 대기열은 이 테스트가 만든 행만 비운다(다른 클래스의 정리가 막히지 않게). */
    @AfterEach
    void deleteStagePlans() {
        jdbcTemplate.update("DELETE FROM event_stage_plans");
        jdbcTemplate.update("DELETE FROM event_stage_plan_deletions");
    }

    private ResultActions deleteEvent(UUID eventId) throws Exception {
        return mockMvc.perform(delete("/api/v1/events/" + eventId).header("Authorization", bearer(partner)));
    }

    private void assertNotDeleted(UUID eventId) {
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT deleted_at IS NULL FROM events WHERE id = ?", Boolean.class, eventId))
                .isTrue();
    }
}

package com.nsu.capstone.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.Timestamp;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 섭외 건의 시각은 DB 트리거가 잠금을 모두 얻은 뒤의 clock_timestamp()로 정한다(ADR offers/00 결정 22). 잠금을 기다린 쓰기의
 * 시각이 기다리기 전 시각이면 그사이 커밋된 건보다 이른 시각을 가져 목록 순서가 뒤집힌다.
 */
class OfferTimestampIntegrationTest extends OfferIntegrationTestBase {

    private static final String FEE_ONLY = "{\"fee\": 500000}";

    @Test
    void 지원이_INSERT_전의_잠금을_기다리면_보낸_시각은_잠금을_얻은_뒤이고_그사이_커밋된_지원보다_앞선다() throws Exception {
        UUID waitingEvent = newEvent();
        assertApplyStampedAfterWait(
                waitingEvent, "SELECT 1 FROM users WHERE id = '" + partner.getId() + "' FOR UPDATE", "FOR SHARE");
    }

    @Test
    void 지원이_INSERT_문_안의_삽입_가드_잠금을_기다려도_보낸_시각은_잠금을_얻은_뒤다() throws Exception {
        UUID waitingEvent = newEvent();
        assertApplyStampedAfterWait(
                waitingEvent,
                "SELECT 1 FROM events WHERE id = '" + waitingEvent + "' FOR UPDATE",
                "INSERT INTO offers");
    }

    @Test
    void 취소가_상대_계정_잠금을_기다리면_닫은_시각은_잠금을_얻은_뒤다() throws Exception {
        assertClosedAfterWait(partner, "cancellation", "EVENT_PARTNER", artist);
    }

    @Test
    void 거절이_상대_계정_잠금을_기다리면_닫은_시각은_잠금을_얻은_뒤다() throws Exception {
        assertClosedAfterWait(artist, "rejection", "EVENT_PARTNER", partner);
    }

    @Test
    void SQL로_보낸_시각과_닫은_시각을_넣어도_트리거_값이_남는다() throws Exception {
        UUID eventId = newEvent();
        UUID offerId = UUID.randomUUID();
        Timestamp beforeInsert = databaseClock();
        jdbcTemplate.update(
                "INSERT INTO offers (id, event_id, event_partner_id, artist_id, initiator, status, fee, message,"
                        + " event_revision, created_at, closed_at)"
                        + " VALUES (?, ?, ?, ?, 'ARTIST', 'SENT', 1, NULL, 0, '2000-01-01 00:00:00+00', NULL)",
                offerId,
                eventId,
                partner.getId(),
                artist.getId());

        assertThat(timestampOf("created_at", offerId).toInstant()).isAfter(beforeInsert.toInstant());

        Timestamp beforeClose = databaseClock();
        jdbcTemplate.update(
                "UPDATE offers SET status = 'REJECTED', closed_at = '2000-01-01 00:00:00+00' WHERE id = ?", offerId);

        assertThat(timestampOf("closed_at", offerId).toInstant()).isAfter(beforeClose.toInstant());
    }

    /**
     * 같은 아티스트의 지원 A가 잠금을 기다리는 동안 다른 등록자의 행사에 한 지원 B가 커밋된다. 시계를 읽은 뒤 잠금을 풀면 A가
     * 끝난다. A의 보낸 시각은 읽은 시계보다 늦고 아티스트 목록은 A, B 순서다.
     */
    private void assertApplyStampedAfterWait(UUID waitingEvent, String lockSql, String waitFragment) throws Exception {
        User otherPartner = newUser(UserRole.EVENT_PARTNER, "other-partner@example.com");
        UUID otherEvent = newEvent(otherPartner);
        Timestamp clock;
        MvcResult waited;
        UUID otherOffer;
        try (HeldLock holding = new HeldLock(lockSql)) {
            CompletableFuture<MvcResult> waiting =
                    async(() -> apply(artist, waitingEvent, FEE_ONLY).andReturn());
            awaitLockWait(waitFragment);
            MvcResult committed = apply(artist, otherEvent, FEE_ONLY)
                    .andExpect(status().isCreated())
                    .andReturn();
            otherOffer = idOf(committed);
            clock = databaseClock();
            holding.close();
            waited = waiting.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }

        assertThat(waited.getResponse().getStatus()).isEqualTo(201);
        UUID waitedOffer = idOf(waited);
        assertThat(timestampOf("created_at", waitedOffer).toInstant()).isAfter(clock.toInstant());
        myOffers(artist)
                .andExpect(jsonPath("$.items[0].id").value(waitedOffer.toString()))
                .andExpect(jsonPath("$.items[1].id").value(otherOffer.toString()));
    }

    /** 호출자가 상대 users 행의 잠금을 기다리는 동안 시계를 읽는다. 잠금을 풀어 끝난 취소·거절의 닫은 시각은 그 시계보다 늦다. */
    private void assertClosedAfterWait(User caller, String action, String initiator, User counterpart)
            throws Exception {
        UUID offerId = UUID.randomUUID();
        insertOffer(offerId, newEvent(), partner, artist, initiator, "SENT");
        Timestamp clock;
        MvcResult closed;
        UUID other = caller.getId().equals(partner.getId()) ? artist.getId() : partner.getId();
        try (HeldLock holding = new HeldLock("SELECT 1 FROM users WHERE id = '" + other + "' FOR UPDATE")) {
            CompletableFuture<MvcResult> waiting =
                    async(() -> putOffer(caller, offerId, action).andReturn());
            awaitLockWait("FOR SHARE");
            clock = databaseClock();
            holding.close();
            closed = waiting.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }

        assertThat(closed.getResponse().getStatus()).isEqualTo(204);
        assertThat(timestampOf("closed_at", offerId).toInstant()).isAfter(clock.toInstant());
    }

    private interface Call {
        MvcResult run() throws Exception;
    }

    private static CompletableFuture<MvcResult> async(Call call) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return call.run();
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        });
    }

    private UUID idOf(MvcResult result) throws Exception {
        return UUID.fromString(objectMapper
                .readTree(result.getResponse().getContentAsString())
                .get("id")
                .asString());
    }

    private Timestamp databaseClock() {
        return jdbcTemplate.queryForObject("SELECT clock_timestamp()", Timestamp.class);
    }

    private Timestamp timestampOf(String column, UUID offerId) {
        return jdbcTemplate.queryForObject("SELECT " + column + " FROM offers WHERE id = ?", Timestamp.class, offerId);
    }
}

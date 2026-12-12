package com.nsu.capstone.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 취소·거절(계약 22 §4, §5). */
class OfferCancelRejectApiIntegrationTest extends OfferIntegrationTestBase {

    @Test
    void 등록자가_지원을_거절하면_204이고_거절됨으로_바뀐다() throws Exception {
        UUID offerId = sentApplication();

        reject(partner, offerId).andExpect(status().isNoContent());

        assertThat(offerStatus(offerId)).isEqualTo("REJECTED");
        assertThat(offerClosed(offerId)).isTrue();
    }

    @Test
    void 아티스트가_자기_지원을_취소하면_204이고_취소됨으로_바뀐다() throws Exception {
        UUID offerId = sentApplication();

        cancel(artist, offerId).andExpect(status().isNoContent());

        assertThat(offerStatus(offerId)).isEqualTo("CANCELLED");
        assertThat(offerClosed(offerId)).isTrue();
    }

    @Test
    void 섭외_요청은_등록자가_취소하고_아티스트가_거절한다() throws Exception {
        UUID cancelled = sentOffer();
        UUID rejected = sentOffer();

        cancel(partner, cancelled).andExpect(status().isNoContent());
        reject(artist, rejected).andExpect(status().isNoContent());

        assertThat(offerStatus(cancelled)).isEqualTo("CANCELLED");
        assertThat(offerStatus(rejected)).isEqualTo("REJECTED");
    }

    @Test
    void 이미_같은_상태면_204이고_끝난_시각이_바뀌지_않는다() throws Exception {
        UUID offerId = sentApplication();
        reject(partner, offerId).andExpect(status().isNoContent());
        String closedAt = closedAtText(offerId);

        reject(partner, offerId).andExpect(status().isNoContent());

        assertThat(closedAtText(offerId)).isEqualTo(closedAt);
    }

    @Test
    void 다른_끝_상태면_409이고_상태가_그대로다() throws Exception {
        UUID offerId = sentApplication();
        reject(partner, offerId).andExpect(status().isNoContent());

        cancel(artist, offerId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OFFER_ALREADY_CLOSED"));

        assertThat(offerStatus(offerId)).isEqualTo("REJECTED");
    }

    @Test
    void 당사자의_반대쪽_연산은_403이다() throws Exception {
        UUID application = sentApplication();
        UUID offer = sentOffer();

        reject(artist, application)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        cancel(partner, application)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        reject(partner, offer)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        cancel(artist, offer)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        assertThat(offerStatus(application)).isEqualTo("SENT");
        assertThat(offerStatus(offer)).isEqualTo("SENT");
    }

    @Test
    void 당사자가_아니거나_없는_섭외_건은_404다() throws Exception {
        UUID offerId = sentApplication();
        User otherArtist = newUser(UserRole.ARTIST, "other-artist@example.com");
        User otherPartner = newUser(UserRole.EVENT_PARTNER, "other-partner@example.com");

        cancel(otherArtist, offerId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("OFFER_NOT_FOUND"));
        reject(otherPartner, offerId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("OFFER_NOT_FOUND"));
        reject(partner, UUID.randomUUID())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("OFFER_NOT_FOUND"));

        assertThat(offerStatus(offerId)).isEqualTo("SENT");
    }

    @Test
    void 상대_계정이_정지되면_섭외_건이_숨어_404이고_정지가_풀리면_다시_바뀐다() throws Exception {
        UUID offerId = sentApplication();
        changeStatus(artist, "SUSPENDED");

        reject(partner, offerId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("OFFER_NOT_FOUND"));
        assertThat(offerStatus(offerId)).isEqualTo("SENT");

        changeStatus(artist, "ACTIVE");
        reject(partner, offerId).andExpect(status().isNoContent());
    }

    @Test
    void 행사가_삭제됐으면_404다() throws Exception {
        UUID eventId = newEvent();
        UUID offerId = UUID.randomUUID();
        insertOffer(offerId, eventId, partner, artist, "ARTIST", "SENT");
        jdbcTemplate.update("UPDATE events SET deleted_at = now() WHERE id = ?", eventId);

        reject(partner, offerId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("OFFER_NOT_FOUND"));

        assertThat(offerStatus(offerId)).isEqualTo("SENT");
    }

    @Test
    void 취소하거나_시작한_행사의_섭외_건도_정리할_수_있다() throws Exception {
        UUID cancelledEvent = newEvent();
        UUID startedEvent = newEvent();
        UUID inCancelled = UUID.randomUUID();
        UUID inStarted = UUID.randomUUID();
        insertOffer(inCancelled, cancelledEvent, partner, artist, "ARTIST", "SENT");
        insertOffer(inStarted, startedEvent, partner, artist, "ARTIST", "SENT");
        jdbcTemplate.update("UPDATE events SET status = 'CANCELLED' WHERE id = ?", cancelledEvent);
        // 행사 시작(2026-11-06 18:00 KST) 뒤로 시계를 옮긴다
        clock.set(Instant.parse("2026-11-07T00:00:00Z"));

        reject(partner, inCancelled).andExpect(status().isNoContent());
        reject(partner, inStarted).andExpect(status().isNoContent());
    }

    @Test
    void 호출자_계정이_ACTIVE가_아니면_403이다() throws Exception {
        UUID offerId = sentApplication();
        changeStatus(partner, "SUSPENDED");

        reject(partner, offerId)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        assertThat(offerStatus(offerId)).isEqualTo("SENT");
    }

    @Test
    void 경로의_offerId가_UUID가_아니면_400이고_계정_검사보다_먼저다() throws Exception {
        changeStatus(partner, "SUSPENDED");

        mockMvc.perform(put("/api/v1/offers/not-a-uuid/rejection").header("Authorization", bearer(partner)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_OFFER_ID"));
        mockMvc.perform(put("/api/v1/offers/" + UUID.randomUUID().toString().toUpperCase() + "/cancellation")
                        .header("Authorization", bearer(artist)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_OFFER_ID"));
    }

    @Test
    void 토큰이_없으면_401이다() throws Exception {
        mockMvc.perform(put("/api/v1/offers/" + UUID.randomUUID() + "/rejection"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    private UUID sentOffer() throws Exception {
        UUID offerId = UUID.randomUUID();
        insertOffer(offerId, newEvent(), partner, artist, "EVENT_PARTNER", "SENT");
        return offerId;
    }

    private String closedAtText(UUID offerId) {
        return jdbcTemplate.queryForObject("SELECT closed_at::text FROM offers WHERE id = ?", String.class, offerId);
    }

    private UUID sentApplication() throws Exception {
        UUID offerId = UUID.randomUUID();
        insertOffer(offerId, newEvent(), partner, artist, "ARTIST", "SENT");
        return offerId;
    }
}

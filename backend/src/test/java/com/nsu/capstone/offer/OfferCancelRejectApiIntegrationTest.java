package com.nsu.capstone.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

    private UUID sentApplication() throws Exception {
        UUID offerId = UUID.randomUUID();
        insertOffer(offerId, newEvent(), partner, artist, "ARTIST", "SENT");
        return offerId;
    }
}

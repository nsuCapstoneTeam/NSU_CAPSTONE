package com.nsu.capstone.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.UserRole;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 섭외 요청 보내기(계약 22 §2.2, §2.4). */
class OfferSendApiIntegrationTest extends OfferIntegrationTestBase {

    private static final String FEE = "\"fee\": 500000";

    @Test
    void 등록자가_아티스트에게_섭외_요청을_보내면_201이고_보냄_상태의_섭외_건이_생긴다() throws Exception {
        UUID eventId = newEvent();

        sendOffer(partner, eventId, offerBody(artist, FEE + ", \"message\": \"함께 무대에 서 주세요.\""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isString())
                .andExpect(jsonPath("$.eventId").value(eventId.toString()))
                .andExpect(jsonPath("$.artistId").value(artist.getId().toString()))
                .andExpect(jsonPath("$.initiator").value("EVENT_PARTNER"))
                .andExpect(jsonPath("$.status").value("SENT"))
                .andExpect(jsonPath("$.fee").value(500000))
                .andExpect(jsonPath("$.message").value("함께 무대에 서 주세요."))
                .andExpect(jsonPath("$.closedAt").doesNotExist())
                .andExpect(jsonPath("$.isEventUpdated").value(false));

        assertThat(offerRows()).isEqualTo(1);
    }

    @Test
    void 계정이_ACTIVE가_아니면_403이다() throws Exception {
        UUID eventId = newEvent();
        changeStatus(partner, "SUSPENDED");

        sendOffer(partner, eventId, offerBody(artist, FEE))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        assertThat(offerRows()).isZero();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"fee\": 1}",
                "{\"artistId\": null, \"fee\": 1}",
                "{\"artistId\": \"not-a-uuid\", \"fee\": 1}",
                "{\"artistId\": \"0193A1B2-C3D4-7E5F-8A6B-7C8D9E0F1A2B\", \"fee\": 1}",
                "{\"artistId\": \"ARTIST\"}",
                "{\"artistId\": \"ARTIST\", \"fee\": 1000000001}",
                "{\"artistId\": \"ARTIST\", \"fee\": 40.9}"
            })
    void 본문이_규칙을_어기면_400이다(String template) throws Exception {
        UUID eventId = newEvent();

        sendOffer(partner, eventId, template.replace("ARTIST", artist.getId().toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertThat(offerRows()).isZero();
    }

    @Test
    void 본문_검증이_행사_확인보다_먼저다() throws Exception {
        sendOffer(partner, UUID.randomUUID(), "{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void 없는_행사는_404이다() throws Exception {
        sendOffer(partner, UUID.randomUUID(), offerBody(artist, FEE))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));
    }

    @Test
    void 다른_등록자의_PUBLIC_행사는_403이고_PRIVATE_행사는_404이다() throws Exception {
        var other = newUser(UserRole.EVENT_PARTNER, "other-partner@example.com");
        UUID publicEvent = newEvent();
        Map<String, Object> body = validBody();
        body.put("visibility", "PRIVATE");
        UUID privateEvent = UUID.fromString(registeredId(body));

        sendOffer(other, publicEvent, offerBody(artist, FEE))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        sendOffer(other, privateEvent, offerBody(artist, FEE))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));

        assertThat(offerRows()).isZero();
    }

    @Test
    void 취소됐거나_시작한_행사는_409이다() throws Exception {
        UUID cancelled = newEvent();
        jdbcTemplate.update("UPDATE events SET status = 'CANCELLED' WHERE id = ?", cancelled);
        UUID started = newEvent();

        sendOffer(partner, cancelled, offerBody(artist, FEE))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_CANCELLED"));
        clock.set(Instant.parse("2026-11-07T00:00:00Z"));
        sendOffer(partner, started, offerBody(artist, FEE))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_ALREADY_STARTED"));
    }

    @Test
    void 대상이_ACTIVE_아티스트가_아니면_404이다() throws Exception {
        UUID eventId = newEvent();
        var suspended = newUser(UserRole.ARTIST, "suspended@example.com");
        changeStatus(suspended, "SUSPENDED");
        var anotherPartner = newUser(UserRole.EVENT_PARTNER, "another@example.com");

        for (String body : new String[] {
            offerBody(suspended, FEE),
            offerBody(anotherPartner, FEE),
            "{\"artistId\": \"" + UUID.randomUUID() + "\", " + FEE + "}"
        }) {
            sendOffer(partner, eventId, body)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("ARTIST_NOT_FOUND"));
        }

        assertThat(offerRows()).isZero();
    }

    @Test
    void 같은_쌍의_진행_중_섭외_건이_있으면_409이다() throws Exception {
        UUID sentOffer = newEvent();
        UUID sentApplication = newEvent();
        insertOffer(UUID.randomUUID(), sentOffer, partner, artist, "EVENT_PARTNER", "SENT");
        insertOffer(UUID.randomUUID(), sentApplication, partner, artist, "ARTIST", "SENT");

        sendOffer(partner, sentOffer, offerBody(artist, FEE))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OFFER_ALREADY_EXISTS"));
        sendOffer(partner, sentApplication, offerBody(artist, FEE))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OFFER_ALREADY_EXISTS"));
    }

    @Test
    void 거절당한_섭외_요청은_다시_보낼_수_없지만_거절한_지원이_있어도_보낼_수_있다() throws Exception {
        UUID rejectedOffer = newEvent();
        UUID rejectedApplication = newEvent();
        UUID cancelledOffer = newEvent();
        insertOffer(UUID.randomUUID(), rejectedOffer, partner, artist, "EVENT_PARTNER", "REJECTED");
        insertOffer(UUID.randomUUID(), rejectedApplication, partner, artist, "ARTIST", "REJECTED");
        insertOffer(UUID.randomUUID(), cancelledOffer, partner, artist, "EVENT_PARTNER", "CANCELLED");

        sendOffer(partner, rejectedOffer, offerBody(artist, FEE))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OFFER_REJECTED"));
        sendOffer(partner, rejectedApplication, offerBody(artist, FEE)).andExpect(status().isCreated());
        sendOffer(partner, cancelledOffer, offerBody(artist, FEE)).andExpect(status().isCreated());
    }

    @Test
    void 메시지는_정리해_저장하고_비면_null이다() throws Exception {
        UUID eventId = newEvent();

        sendOffer(partner, eventId, offerBody(artist, FEE + ", \"message\": \"  \\n  \""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.message").doesNotExist());
    }
}

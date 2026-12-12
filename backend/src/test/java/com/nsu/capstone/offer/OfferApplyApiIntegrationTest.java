package com.nsu.capstone.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.UserRole;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 지원(계약 22 §2.1, §2.4). */
class OfferApplyApiIntegrationTest extends OfferIntegrationTestBase {

    private static final String FEE_ONLY = "{\"fee\": 500000}";

    @Test
    void 아티스트가_공개_행사에_지원하면_201이고_보냄_상태의_섭외_건이_생긴다() throws Exception {
        UUID eventId = newEvent();

        apply(artist, eventId, "{\"fee\": 500000, \"message\": \"토요일 저녁 공연 가능합니다.\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isString())
                .andExpect(jsonPath("$.eventId").value(eventId.toString()))
                .andExpect(jsonPath("$.artistId").value(artist.getId().toString()))
                .andExpect(jsonPath("$.initiator").value("ARTIST"))
                .andExpect(jsonPath("$.status").value("SENT"))
                .andExpect(jsonPath("$.fee").value(500000))
                .andExpect(jsonPath("$.message").value("토요일 저녁 공연 가능합니다."))
                .andExpect(jsonPath("$.createdAt").isString())
                .andExpect(jsonPath("$.closedAt").doesNotExist())
                .andExpect(jsonPath("$.isEventUpdated").value(false));

        assertThat(offerRows()).isEqualTo(1);
    }

    @Test
    void 계정이_ACTIVE가_아니면_403이고_섭외_건이_생기지_않는다() throws Exception {
        UUID eventId = newEvent();
        changeStatus(artist, "SUSPENDED");

        apply(artist, eventId, FEE_ONLY)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        assertThat(offerRows()).isZero();
    }

    @Test
    void 실명_본인확인이_없으면_403이다() throws Exception {
        UUID eventId = newEvent();
        var unverified = newUser(UserRole.ARTIST, "unverified@example.com");
        giveArtistProfile(unverified, "무명밴드");

        apply(unverified, eventId, FEE_ONLY)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("IDENTITY_VERIFICATION_REQUIRED"));
    }

    @Test
    void 프로필이_없으면_403이다() throws Exception {
        UUID eventId = newEvent();
        var noProfile = newUser(UserRole.ARTIST, "no-profile@example.com");
        verifyIdentity(noProfile);

        apply(noProfile, eventId, FEE_ONLY)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PROFILE_REQUIRED"));
    }

    @Test
    void 본인확인과_프로필_검사가_본문_검증보다_먼저다() throws Exception {
        UUID eventId = newEvent();
        var unverified = newUser(UserRole.ARTIST, "unverified@example.com");

        apply(unverified, eventId, "{}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("IDENTITY_VERIFICATION_REQUIRED"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"fee\": null}",
                "{\"fee\": -1}",
                "{\"fee\": 1000000001}",
                "{\"fee\": 40.9}",
                "{\"fee\": 100, \"message\": \"가\\u0000나\"}",
                "{\"fee\": 100, \"message\": \"가\\u0007나\"}"
            })
    void 출연료나_메시지가_규칙을_어기면_400이고_섭외_건이_생기지_않는다(String body) throws Exception {
        UUID eventId = newEvent();

        apply(artist, eventId, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertThat(offerRows()).isZero();
    }

    @Test
    void 정수로_바꿀_수_없는_출연료_문자열은_Spring_표준_400이다() throws Exception {
        UUID eventId = newEvent();

        apply(artist, eventId, "{\"fee\": \"abc\"}").andExpect(status().isBadRequest());

        assertThat(offerRows()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "\"40\"", "1000000000"})
    void 범위_안의_정수_출연료는_받는다(String fee) throws Exception {
        UUID eventId = newEvent();

        apply(artist, eventId, "{\"fee\": " + fee + "}").andExpect(status().isCreated());
    }

    @Test
    void 메시지는_정리해_저장하고_비면_null이다() throws Exception {
        UUID cleaned = newEvent();
        UUID blank = newEvent();
        UUID absent = newEvent();

        apply(artist, cleaned, "{\"fee\": 1, \"message\": \"  첫 줄\\u000d\\u000a둘째 줄  \"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.message").value("첫 줄\n둘째 줄"));
        apply(artist, blank, "{\"fee\": 1, \"message\": \" \\u000a \"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.message").doesNotExist());
        apply(artist, absent, FEE_ONLY)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.message").doesNotExist());
    }

    @Test
    void 메시지는_1000자까지다() throws Exception {
        UUID ok = newEvent();
        UUID tooLong = newEvent();

        apply(artist, ok, "{\"fee\": 1, \"message\": \"" + "가".repeat(1000) + "\"}")
                .andExpect(status().isCreated());
        apply(artist, tooLong, "{\"fee\": 1, \"message\": \"" + "가".repeat(1001) + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void 없는_행사는_404이다() throws Exception {
        apply(artist, UUID.randomUUID(), FEE_ONLY)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));
    }

    @Test
    void 볼_수_없는_PRIVATE_행사는_404이다() throws Exception {
        Map<String, Object> body = validBody();
        body.put("visibility", "PRIVATE");
        UUID privateEvent = UUID.fromString(registeredId(body));

        apply(artist, privateEvent, FEE_ONLY)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));

        assertThat(offerRows()).isZero();
    }

    @Test
    void 취소된_행사는_409이다() throws Exception {
        UUID eventId = newEvent();
        jdbcTemplate.update("UPDATE events SET status = 'CANCELLED' WHERE id = ?", eventId);

        apply(artist, eventId, FEE_ONLY)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_CANCELLED"));
    }

    @Test
    void 시작한_행사는_409이다() throws Exception {
        UUID eventId = newEvent();
        clock.set(Instant.parse("2026-11-07T00:00:00Z"));

        apply(artist, eventId, FEE_ONLY)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_ALREADY_STARTED"));
    }

    @Test
    void 등록자_계정이_ACTIVE가_아니면_행사가_없는_것과_같아_404이다() throws Exception {
        UUID eventId = newEvent();
        changeStatus(partner, "SUSPENDED");

        apply(artist, eventId, FEE_ONLY)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));
    }

    @Test
    void 경로의_eventId가_정규형_UUID가_아니면_400이고_계정_검사보다_먼저다() throws Exception {
        changeStatus(artist, "SUSPENDED");

        mockMvc.perform(post("/api/v1/events/not-a-uuid/applications")
                        .header("Authorization", bearer(artist))
                        .contentType(APPLICATION_JSON)
                        .content(FEE_ONLY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EVENT_ID"));
    }

    @Test
    void 보낼_때의_행사_revision이_저장된다() throws Exception {
        UUID eventId = newEvent();
        jdbcTemplate.update("UPDATE events SET revision = revision + 3 WHERE id = ?", eventId);
        long revision = jdbcTemplate.queryForObject("SELECT revision FROM events WHERE id = ?", Long.class, eventId);

        apply(artist, eventId, FEE_ONLY)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.isEventUpdated").value(false));

        assertThat(jdbcTemplate.queryForObject("SELECT event_revision FROM offers", Long.class))
                .isEqualTo(revision);
    }

    @Test
    void 같은_행사에_진행_중인_지원이_있으면_409이다() throws Exception {
        UUID eventId = newEvent();
        apply(artist, eventId, FEE_ONLY).andExpect(status().isCreated());

        apply(artist, eventId, FEE_ONLY)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OFFER_ALREADY_EXISTS"));

        assertThat(offerRows()).isEqualTo(1);
    }

    @Test
    void 받은_섭외_요청이_진행_중이면_지원은_409이다() throws Exception {
        UUID eventId = newEvent();
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "EVENT_PARTNER", "SENT");

        apply(artist, eventId, FEE_ONLY)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OFFER_ALREADY_EXISTS"));
    }

    @Test
    void 거절당한_지원이_있으면_다시_지원할_수_없다() throws Exception {
        UUID eventId = newEvent();
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "REJECTED");

        apply(artist, eventId, FEE_ONLY)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OFFER_REJECTED"));
    }

    @Test
    void 취소한_지원이나_거절한_섭외_요청_뒤에는_지원할_수_있다() throws Exception {
        UUID cancelledApplication = newEvent();
        UUID rejectedOffer = newEvent();
        insertOffer(UUID.randomUUID(), cancelledApplication, partner, artist, "ARTIST", "CANCELLED");
        insertOffer(UUID.randomUUID(), rejectedOffer, partner, artist, "EVENT_PARTNER", "REJECTED");

        apply(artist, cancelledApplication, FEE_ONLY).andExpect(status().isCreated());
        apply(artist, rejectedOffer, FEE_ONLY).andExpect(status().isCreated());
    }
}

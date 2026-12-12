package com.nsu.capstone.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.UserRole;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 두 목록(계약 22 §3). */
class OfferListApiIntegrationTest extends OfferIntegrationTestBase {

    @Test
    void 등록자는_행사의_섭외_건을_아티스트_카드와_Trust_Profile과_함께_본다() throws Exception {
        UUID eventId = newEvent();
        UUID offerId = UUID.randomUUID();
        insertOffer(offerId, eventId, partner, artist, "ARTIST", "SENT");

        eventOffers(partner, eventId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(offerId.toString()))
                .andExpect(jsonPath("$.items[0].eventId").value(eventId.toString()))
                .andExpect(jsonPath("$.items[0].artistId").value(artist.getId().toString()))
                .andExpect(jsonPath("$.items[0].initiator").value("ARTIST"))
                .andExpect(jsonPath("$.items[0].status").value("SENT"))
                .andExpect(jsonPath("$.items[0].fee").value(500000))
                .andExpect(jsonPath("$.items[0].message").value("안녕하세요"))
                .andExpect(jsonPath("$.items[0].isEventUpdated").value(false))
                .andExpect(jsonPath("$.items[0].artist.name").value("노을밴드"))
                .andExpect(jsonPath("$.items[0].trustProfile").isMap());
    }

    @Test
    void 항목은_계약의_필드만_담고_연락처와_등록자_정보가_없다() throws Exception {
        UUID eventId = newEvent();
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "SENT");

        String body = eventOffers(partner, eventId).andReturn().getResponse().getContentAsString();

        var item = objectMapper.readTree(body).get("items").get(0);
        var fields = new java.util.TreeSet<String>();
        item.propertyNames().forEach(fields::add);
        assertThat(fields)
                .containsExactlyInAnyOrder(
                        "id",
                        "eventId",
                        "artistId",
                        "initiator",
                        "status",
                        "fee",
                        "message",
                        "createdAt",
                        "closedAt",
                        "isEventUpdated",
                        "artist",
                        "trustProfile");
        assertThat(body).doesNotContain("artist@example.com").doesNotContain("01011112222");
    }

    @Test
    void 정렬은_보낸_시각_내림차순이고_같으면_id_내림차순이다() throws Exception {
        UUID eventId = newEvent();
        UUID older = UUID.fromString("00000000-0000-7000-8000-000000000001");
        UUID newerLow = UUID.fromString("00000000-0000-7000-8000-000000000002");
        UUID newerHigh = UUID.fromString("00000000-0000-7000-8000-000000000003");
        var secondArtist = newArtist("second@example.com");
        var thirdArtist = newArtist("third@example.com");
        insertOfferAt(older, eventId, partner, artist, "ARTIST", "SENT", "'2026-10-18 10:00:00+09'");
        insertOfferAt(newerLow, eventId, partner, secondArtist, "ARTIST", "SENT", "'2026-10-18 11:00:00+09'");
        insertOfferAt(newerHigh, eventId, partner, thirdArtist, "ARTIST", "SENT", "'2026-10-18 11:00:00+09'");

        eventOffers(partner, eventId)
                .andExpect(jsonPath("$.items[0].id").value(newerHigh.toString()))
                .andExpect(jsonPath("$.items[1].id").value(newerLow.toString()))
                .andExpect(jsonPath("$.items[2].id").value(older.toString()));
    }

    @Test
    void 페이지와_크기를_따르고_마지막_페이지_뒤는_빈_목록이다() throws Exception {
        UUID eventId = newEvent();
        for (int i = 0; i < 3; i++) {
            insertOffer(UUID.randomUUID(), eventId, partner, newArtist("a" + i + "@example.com"), "ARTIST", "SENT");
        }

        eventOffers(partner, eventId, "page", "1", "size", "2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2));
        eventOffers(partner, eventId, "page", "5", "size", "2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.totalElements").value(3));
    }

    @Test
    void initiator로_지원이나_섭외_요청만_거른다() throws Exception {
        UUID eventId = newEvent();
        var other = newArtist("other@example.com");
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "SENT");
        insertOffer(UUID.randomUUID(), eventId, partner, other, "EVENT_PARTNER", "SENT");

        eventOffers(partner, eventId, "initiator", "ARTIST")
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].initiator").value("ARTIST"));
        eventOffers(partner, eventId, "initiator", "EVENT_PARTNER")
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].initiator").value("EVENT_PARTNER"));
        eventOffers(partner, eventId).andExpect(jsonPath("$.totalElements").value(2));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    initiator | artist
                    initiator |
                    initiator | OTHER
                    page      | -1
                    page      | abc
                    page      |
                    size      | 0
                    size      | 101
                    size      | 1.5
                    """)
    void 목록_파라미터가_틀리면_400이다(String name, String value) throws Exception {
        UUID eventId = newEvent();

        eventOffers(partner, eventId, name, value == null ? "" : value)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void 경로의_eventId가_정규형_UUID가_아니면_400이고_파라미터_검사보다_먼저다() throws Exception {
        mockMvc.perform(get("/api/v1/events/not-a-uuid/offers")
                        .queryParam("size", "0")
                        .header("Authorization", bearer(partner)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EVENT_ID"));
    }

    @Test
    void 등록자가_아니면_PUBLIC_행사는_403이고_PRIVATE_행사와_없는_행사는_404이다() throws Exception {
        var other = newUser(UserRole.EVENT_PARTNER, "other-partner@example.com");
        UUID publicEvent = newEvent();
        Map<String, Object> body = validBody();
        body.put("visibility", "PRIVATE");
        UUID privateEvent = UUID.fromString(registeredId(body));

        eventOffers(other, publicEvent)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        eventOffers(other, privateEvent)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));
        eventOffers(partner, UUID.randomUUID())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));
    }

    @Test
    void 취소됐거나_시작한_행사의_섭외_건도_읽는다() throws Exception {
        UUID cancelled = newEvent();
        UUID started = newEvent();
        insertOffer(UUID.randomUUID(), cancelled, partner, artist, "ARTIST", "SENT");
        insertOffer(UUID.randomUUID(), started, partner, artist, "ARTIST", "SENT");
        jdbcTemplate.update("UPDATE events SET status = 'CANCELLED' WHERE id = ?", cancelled);
        clock.set(Instant.parse("2026-11-07T00:00:00Z"));

        eventOffers(partner, cancelled).andExpect(jsonPath("$.totalElements").value(1));
        eventOffers(partner, started).andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void 정지된_아티스트의_섭외_건은_항목과_개수에서_빠지고_정지가_풀리면_돌아온다() throws Exception {
        UUID eventId = newEvent();
        var other = newArtist("other@example.com");
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "SENT");
        insertOffer(UUID.randomUUID(), eventId, partner, other, "ARTIST", "SENT");
        changeStatus(other, "SUSPENDED");

        eventOffers(partner, eventId)
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].artistId").value(artist.getId().toString()));

        changeStatus(other, "ACTIVE");
        eventOffers(partner, eventId).andExpect(jsonPath("$.totalElements").value(2));
    }

    @Test
    void 프로필이_없는_아티스트의_카드는_빈_값이다() throws Exception {
        UUID eventId = newEvent();
        var noProfile = newUser(UserRole.ARTIST, "no-profile@example.com");
        insertOffer(UUID.randomUUID(), eventId, partner, noProfile, "EVENT_PARTNER", "SENT");

        eventOffers(partner, eventId)
                .andExpect(jsonPath("$.items[0].artist.name").doesNotExist())
                .andExpect(jsonPath("$.items[0].artist.genres.length()").value(0));
    }

    @Test
    void 행사가_수정되면_isEventUpdated가_true다() throws Exception {
        UUID eventId = newEvent();
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "SENT");
        jdbcTemplate.update("UPDATE events SET revision = revision + 1 WHERE id = ?", eventId);

        eventOffers(partner, eventId)
                .andExpect(jsonPath("$.items[0].isEventUpdated").value(true));
    }
}

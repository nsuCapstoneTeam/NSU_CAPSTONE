package com.nsu.capstone.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.application.PrivateEventVisibility;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.Collection;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** 아티스트의 내 섭외 건 목록(계약 22 §3.2). */
class OfferMineApiIntegrationTest extends OfferIntegrationTestBase {

    @MockitoSpyBean
    PrivateEventVisibility privateEventVisibility;

    @Test
    void 아티스트는_내_섭외_건을_행사_요약과_함께_본다() throws Exception {
        UUID eventId = newEvent();
        UUID offerId = UUID.randomUUID();
        insertOffer(offerId, eventId, partner, artist, "ARTIST", "SENT");

        myOffers(artist)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].id").value(offerId.toString()))
                .andExpect(jsonPath("$.items[0].status").value("SENT"))
                .andExpect(jsonPath("$.items[0].isEventUpdated").value(false))
                .andExpect(jsonPath("$.items[0].event.id").value(eventId.toString()))
                .andExpect(jsonPath("$.items[0].event.name").value("2026 가을 축제 1일차 밴드 공연"))
                .andExpect(jsonPath("$.items[0].event.status").value("OPEN"))
                .andExpect(jsonPath("$.items[0].event.visibility").value("PUBLIC"))
                .andExpect(jsonPath("$.items[0].event.startDate").value("2026-11-06"))
                .andExpect(jsonPath("$.items[0].event.startTime").value("18:00"))
                .andExpect(jsonPath("$.items[0].event.endDate").value("2026-11-06"))
                .andExpect(jsonPath("$.items[0].event.endTime").value("19:00"))
                .andExpect(jsonPath("$.items[0].event.performanceMinutes").value(40))
                .andExpect(jsonPath("$.items[0].event.regionCode").value("11680"))
                .andExpect(jsonPath("$.items[0].event.venue").value("대운동장 특설 무대"))
                .andExpect(jsonPath("$.items[0].event.details.rehearsal").value("공연 2시간 전 30분"))
                .andExpect(jsonPath("$.items[0].event.details.isPaProvided").value(true));
    }

    @Test
    void 끝난_섭외_건의_PRIVATE_행사는_열람_판정을_못_넘으면_장소와_선택정보가_null이다() throws Exception {
        UUID eventId = newPrivateEvent();
        UUID cancelled = UUID.randomUUID();
        insertOffer(cancelled, eventId, partner, artist, "ARTIST", "CANCELLED");

        myOffers(artist)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].event.name").value("2026 가을 축제 1일차 밴드 공연"))
                .andExpect(jsonPath("$.items[0].event.visibility").value("PRIVATE"))
                .andExpect(jsonPath("$.items[0].event.regionCode").value("11680"))
                .andExpect(jsonPath("$.items[0].event.venue").value(nullValue()))
                .andExpect(jsonPath("$.items[0].event.details").value(nullValue()))
                .andExpect(jsonPath("$.items[0].event", hasKey("venue")))
                .andExpect(jsonPath("$.items[0].event", hasKey("details")));
    }

    @Test
    void 판정을_넘는_아티스트는_끝난_섭외_건에서도_모든_필드를_받는다() throws Exception {
        UUID eventId = newPrivateEvent();
        matchPrivateEvents(artist);
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "EVENT_PARTNER", "REJECTED");

        myOffers(artist)
                .andExpect(jsonPath("$.items[0].event.venue").value("대운동장 특설 무대"))
                .andExpect(jsonPath("$.items[0].event.details.rehearsal").value("공연 2시간 전 30분"));
    }

    @Test
    void SENT인_섭외_건과_PUBLIC_행사는_판정_없이_모든_필드를_준다() throws Exception {
        UUID privateEvent = newPrivateEvent();
        UUID publicEvent = newEvent();
        insertOffer(UUID.randomUUID(), privateEvent, partner, artist, "ARTIST", "SENT");
        insertOffer(UUID.randomUUID(), publicEvent, partner, artist, "ARTIST", "CANCELLED");

        myOffers(artist)
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.items[0].event.venue").value("대운동장 특설 무대"))
                .andExpect(jsonPath("$.items[1].event.venue").value("대운동장 특설 무대"));
    }

    @Test
    void 호출자가_ACTIVE가_아니면_PRIVATE_행사는_상태와_관계없이_줄이고_항목과_개수는_그대로다() throws Exception {
        UUID privateEvent = newPrivateEvent();
        UUID publicEvent = newEvent();
        matchPrivateEvents(artist);
        insertOffer(UUID.randomUUID(), privateEvent, partner, artist, "ARTIST", "SENT");
        insertOffer(UUID.randomUUID(), publicEvent, partner, artist, "ARTIST", "SENT");
        String token = bearer(artist);
        changeStatus(artist, "SUSPENDED");

        mockMvc.perform(get("/api/v1/me/offers").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.items[?(@.event.visibility == 'PRIVATE')].event.venue", contains(nullValue())))
                .andExpect(jsonPath("$.items[?(@.event.visibility == 'PUBLIC')].event.venue")
                        .value("대운동장 특설 무대"));
    }

    @Test
    void 등록자가_ACTIVE가_아니거나_행사가_삭제되면_빠지고_돌아오면_다시_보인다() throws Exception {
        UUID suspendedOwnerEvent = newEvent();
        UUID deletedEvent = newEvent();
        UUID plainEvent = newEvent();
        insertOffer(UUID.randomUUID(), suspendedOwnerEvent, partner, artist, "ARTIST", "SENT");
        insertOffer(UUID.randomUUID(), deletedEvent, partner, artist, "ARTIST", "SENT");
        insertOffer(UUID.randomUUID(), plainEvent, partner, artist, "ARTIST", "SENT");
        jdbcTemplate.update("UPDATE events SET deleted_at = now() WHERE id = ?", deletedEvent);
        var otherPartner = newUser(UserRole.EVENT_PARTNER, "other-partner@example.com");
        UUID otherEvent = newEvent(otherPartner);
        insertOffer(UUID.randomUUID(), otherEvent, otherPartner, artist, "ARTIST", "SENT");
        changeStatus(otherPartner, "SUSPENDED");

        myOffers(artist)
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.items.length()").value(2));

        changeStatus(otherPartner, "ACTIVE");
        myOffers(artist).andExpect(jsonPath("$.totalElements").value(3));
    }

    @Test
    void eventId로_그_행사의_두_방향_섭외_건만_거르고_없으면_빈_목록이다() throws Exception {
        UUID first = newEvent();
        UUID second = newEvent();
        insertOffer(UUID.randomUUID(), first, partner, artist, "ARTIST", "CANCELLED");
        insertOffer(UUID.randomUUID(), first, partner, artist, "EVENT_PARTNER", "SENT");
        insertOffer(UUID.randomUUID(), second, partner, artist, "ARTIST", "SENT");

        myOffers(artist, "eventId", first.toString())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.items[0].eventId").value(first.toString()))
                .andExpect(jsonPath("$.items[1].eventId").value(first.toString()));
        myOffers(artist, "eventId", UUID.randomUUID().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void initiator로_거르고_다른_아티스트의_섭외_건은_보이지_않는다() throws Exception {
        UUID eventId = newEvent();
        var other = newArtist("other@example.com");
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "SENT");
        insertOffer(UUID.randomUUID(), newEvent(), partner, artist, "EVENT_PARTNER", "SENT");
        insertOffer(UUID.randomUUID(), eventId, partner, other, "ARTIST", "SENT");

        myOffers(artist).andExpect(jsonPath("$.totalElements").value(2));
        myOffers(artist, "initiator", "EVENT_PARTNER")
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].initiator").value("EVENT_PARTNER"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    eventId   | not-a-uuid
                    eventId   | 0193F0AA-1B2C-7D3E-9F40-5A6B7C8D9E0F
                    eventId   |
                    initiator | artist
                    page      | -1
                    size      | 101
                    """)
    void 파라미터가_틀리면_400이다(String name, String value) throws Exception {
        myOffers(artist, name, value == null ? "" : value)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void 정렬은_보낸_시각_내림차순이고_페이지를_따른다() throws Exception {
        UUID first = newEvent();
        UUID second = newEvent();
        UUID third = newEvent();
        UUID olderOffer = UUID.randomUUID();
        UUID newerOffer = UUID.randomUUID();
        UUID newestOffer = UUID.randomUUID();
        insertOfferAt(olderOffer, first, partner, artist, "ARTIST", "SENT", "'2026-10-18 10:00:00+09'");
        insertOfferAt(newestOffer, third, partner, artist, "ARTIST", "SENT", "'2026-10-18 12:00:00+09'");
        insertOfferAt(newerOffer, second, partner, artist, "ARTIST", "SENT", "'2026-10-18 11:00:00+09'");

        myOffers(artist, "size", "2")
                .andExpect(jsonPath("$.items[0].id").value(newestOffer.toString()))
                .andExpect(jsonPath("$.items[1].id").value(newerOffer.toString()))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2));
        myOffers(artist, "size", "2", "page", "1")
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(olderOffer.toString()));
    }

    @Test
    void 행사가_수정되면_isEventUpdated가_true이고_요약은_지금_값이다() throws Exception {
        UUID eventId = newEvent();
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "SENT");
        jdbcTemplate.update("UPDATE events SET revision = revision + 1, name = '바뀐 이름' WHERE id = ?", eventId);

        myOffers(artist)
                .andExpect(jsonPath("$.items[0].isEventUpdated").value(true))
                .andExpect(jsonPath("$.items[0].event.name").value("바뀐 이름"));
    }

    @Test
    void 항목은_계약의_필드만_담고_예산_설명_등록자_정보가_없다() throws Exception {
        UUID eventId = newEvent();
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "SENT");

        String body = myOffers(artist).andReturn().getResponse().getContentAsString();

        var item = objectMapper.readTree(body).get("items").get(0);
        assertThat(names(item))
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
                        "event");
        assertThat(names(item.get("event")))
                .containsExactlyInAnyOrder(
                        "id",
                        "name",
                        "status",
                        "visibility",
                        "startDate",
                        "startTime",
                        "endDate",
                        "endTime",
                        "performanceMinutes",
                        "regionCode",
                        "venue",
                        "details");
        assertThat(body)
                .doesNotContain("budgetMin")
                .doesNotContain("description")
                .doesNotContain("eventPartnerId");
    }

    @Test
    void 판정은_한_페이지에서_끝난_PRIVATE_섭외_건을_모아_한_번만_부른다() throws Exception {
        matchPrivateEvents(artist);
        UUID first = newPrivateEvent();
        UUID second = newPrivateEvent();
        insertOffer(UUID.randomUUID(), first, partner, artist, "ARTIST", "CANCELLED");
        insertOffer(UUID.randomUUID(), second, partner, artist, "EVENT_PARTNER", "REJECTED");
        insertOffer(UUID.randomUUID(), newPrivateEvent(), partner, artist, "ARTIST", "SENT");
        insertOffer(UUID.randomUUID(), newEvent(), partner, artist, "ARTIST", "CANCELLED");
        clearInvocations(privateEventVisibility);

        myOffers(artist)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(4));

        ArgumentCaptor<Collection<UUID>> candidates = ArgumentCaptor.captor();
        verify(privateEventVisibility, times(1)).visibleAmong(eq(artist.getId()), candidates.capture());
        assertThat(candidates.getValue()).containsExactlyInAnyOrder(first, second);
    }

    @Test
    void 줄일_후보가_없거나_호출자가_ACTIVE가_아니면_판정을_부르지_않는다() throws Exception {
        UUID privateEvent = newPrivateEvent();
        insertOffer(UUID.randomUUID(), privateEvent, partner, artist, "ARTIST", "SENT");
        insertOffer(UUID.randomUUID(), newEvent(), partner, artist, "ARTIST", "CANCELLED");
        UUID ended = newPrivateEvent();
        insertOffer(UUID.randomUUID(), ended, partner, artist, "ARTIST", "CANCELLED");
        clearInvocations(privateEventVisibility);
        String token = bearer(artist);
        myOffers(artist, "eventId", privateEvent.toString()).andExpect(status().isOk());
        changeStatus(artist, "SUSPENDED");
        mockMvc.perform(get("/api/v1/me/offers").header("Authorization", token)).andExpect(status().isOk());

        verify(privateEventVisibility, never()).visibleAmong(any(), any());
    }

    @Test
    void 역할이_맞지_않으면_403이다() throws Exception {
        myOffers(partner)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        eventOffers(artist, UUID.randomUUID())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    private static java.util.Set<String> names(tools.jackson.databind.JsonNode node) {
        var names = new java.util.TreeSet<String>();
        node.propertyNames().forEach(names::add);
        return names;
    }
}

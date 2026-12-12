package com.nsu.capstone.offer;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.web.servlet.ResultActions;

/** 섭외 건 통합 테스트의 공통 준비(ADR offers/00, 계약 22). */
abstract class OfferIntegrationTestBase extends EventIntegrationTestBase {

    protected User artist;

    @BeforeEach
    void createArtist() {
        artist = newUser(UserRole.ARTIST, "artist@example.com");
    }

    /** 섭외 건 행이 events·users를 참조하므로 다른 테스트 클래스의 정리가 막히지 않게 지운다. */
    @AfterEach
    void deleteOffers() {
        jdbcTemplate.update("DELETE FROM offers");
    }

    /** 등록자 `partner`의 PUBLIC 행사를 API로 등록하고 id를 돌려준다. */
    UUID newEvent() throws Exception {
        return UUID.fromString(registeredId(validBody()));
    }

    /**
     * 앱을 거치지 않고 섭외 건 한 행을 넣는다(운영자 SQL처럼). 새 행은 SENT여야 하므로(삽입 가드) 끝난 상태는 SENT로 넣은
     * 뒤 바꾼다(변경 가드가 허용하는 유일한 전이).
     */
    void insertOffer(UUID offerId, UUID eventId, User eventPartner, User offerArtist, String initiator, String status) {
        jdbcTemplate.update(
                "INSERT INTO offers (id, event_id, event_partner_id, artist_id, initiator, status, fee, message,"
                        + " event_revision, created_at, closed_at)"
                        + " VALUES (?, ?, ?, ?, ?, 'SENT', 500000, '안녕하세요', 0, now(), NULL)",
                offerId,
                eventId,
                eventPartner.getId(),
                offerArtist.getId(),
                initiator);
        if (!"SENT".equals(status)) {
            jdbcTemplate.update("UPDATE offers SET status = ?, closed_at = now() WHERE id = ?", status, offerId);
        }
    }

    /** 등록자 `owner`의 PUBLIC 행사를 API로 등록하고 id를 돌려준다. */
    UUID newEvent(User owner) throws Exception {
        String json = register(owner, validBody()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(objectMapper.readTree(json).get("id").asString());
    }

    void changeStatus(User user, String status) {
        jdbcTemplate.update("UPDATE users SET status = ? WHERE id = ?", status, user.getId());
    }

    ResultActions putOffer(User caller, UUID offerId, String action) throws Exception {
        return mockMvc.perform(put("/api/v1/offers/" + offerId + "/" + action).header("Authorization", bearer(caller)));
    }

    ResultActions reject(User caller, UUID offerId) throws Exception {
        return putOffer(caller, offerId, "rejection");
    }

    ResultActions cancel(User caller, UUID offerId) throws Exception {
        return putOffer(caller, offerId, "cancellation");
    }

    String offerStatus(UUID offerId) {
        return jdbcTemplate.queryForObject("SELECT status FROM offers WHERE id = ?", String.class, offerId);
    }

    boolean offerClosed(UUID offerId) {
        return jdbcTemplate.queryForObject(
                "SELECT closed_at IS NOT NULL FROM offers WHERE id = ?", Boolean.class, offerId);
    }

    long offerRows() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM offers", Long.class);
    }
}

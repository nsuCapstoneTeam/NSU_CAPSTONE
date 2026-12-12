package com.nsu.capstone.offer;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

/** 섭외 건 통합 테스트의 공통 준비(ADR offers/00, 계약 22). 쓰기 한도(OFFER)는 넉넉히 열고 한도 테스트만 출시 값을 다시 적는다. */
@TestPropertySource(
        properties = {
            "user-request-limit.budgets.offer.capacity=1000",
            "user-request-limit.budgets.offer.refill-every=PT1S"
        })
abstract class OfferIntegrationTestBase extends EventIntegrationTestBase {

    protected User artist;

    /** 지원할 수 있는 아티스트(실명 본인확인과 프로필이 있다). */
    @BeforeEach
    void createArtist() {
        artist = newUser(UserRole.ARTIST, "artist@example.com");
        verifyIdentity(artist);
        giveArtistProfile(artist, "노을밴드");
    }

    /** 이 아티스트에게 SANDBOX 실명 본인확인 기록을 직접 만든다. */
    void verifyIdentity(User user) {
        UUID attemptId = uuidV7Generator.generate();
        jdbcTemplate.update(
                "INSERT INTO identity_verification_attempts (id, user_id, status, created_at, expires_at, closed_at)"
                        + " VALUES (?, ?, 'VERIFIED', now(), now() + interval '15 minutes', now())",
                attemptId,
                user.getId());
        jdbcTemplate.update(
                "INSERT INTO identity_verifications (id, user_id, attempt_id, source, verified_at)"
                        + " VALUES (?, ?, ?, 'SANDBOX', now())",
                uuidV7Generator.generate(),
                user.getId(),
                attemptId);
    }

    /** 활동명만 채운 아티스트 프로필을 저장한다. */
    void giveArtistProfile(User user, String name) {
        jdbcTemplate.update(
                "INSERT INTO artist_profiles (user_id, name, artist_types, genres, region_codes, updated_at)"
                        + " VALUES (?, ?, '{}', '{}', '{}', now())"
                        + " ON CONFLICT (user_id) DO UPDATE SET name = EXCLUDED.name",
                user.getId(),
                name);
    }

    /** 섭외 건 행이 events·users를 참조하므로 다른 테스트 클래스의 정리가 막히지 않게 지운다. */
    @AfterEach
    void deleteOffers() {
        jdbcTemplate.update("DELETE FROM offers");
        jdbcTemplate.update("DELETE FROM artist_profiles");
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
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

    ResultActions apply(User caller, UUID eventId, String json) throws Exception {
        return mockMvc.perform(post("/api/v1/events/" + eventId + "/applications")
                .header("Authorization", bearer(caller))
                .contentType(APPLICATION_JSON)
                .content(json));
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

package com.nsu.capstone.offer;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

/** 섭외 건 통합 테스트의 공통 준비(ADR offers/00, 계약 22). 쓰기 한도(OFFER)는 넉넉히 열고 한도 테스트만 출시 값을 다시 적는다. */
@TestPropertySource(
        properties = {
            "user-request-limit.budgets.offer.capacity=1000",
            "user-request-limit.budgets.offer.refill-every=PT1S"
        })
abstract class OfferIntegrationTestBase extends EventIntegrationTestBase {

    /** 다른 스레드나 연결을 기다리는 테스트의 상한(초) */
    static final long WAIT_SECONDS = 10;

    @Autowired
    DataSource dataSource;

    protected User artist;

    /** 지원할 수 있는 아티스트(실명 본인확인과 프로필이 있다). */
    @BeforeEach
    void createArtist() {
        artist = newUser(UserRole.ARTIST, "artist@example.com");
        verifyIdentity(artist);
        giveArtistProfile(artist, "노을밴드");
    }

    /** 지원할 수 있는 아티스트를 하나 더 만든다. */
    User newArtist(String email) {
        User created = newUser(UserRole.ARTIST, email);
        verifyIdentity(created);
        giveArtistProfile(created, "활동명 " + email);
        return created;
    }

    /**
     * 이 아티스트를 {@link #validBody()}의 PRIVATE 행사의 열람 조건에 맞게 만든다(BAND, ROCK, 서울, 출연료 범위, 행사 시간대
     * 일정). 본인확인은 {@link #createArtist()}가 이미 했다.
     */
    void matchPrivateEvents(User user) {
        jdbcTemplate.update(
                "UPDATE artist_profiles SET artist_types = '{BAND}', genres = '{ROCK}', region_codes = '{11}',"
                        + " fee_min = 300000, fee_max = 800000 WHERE user_id = ?",
                user.getId());
        jdbcTemplate.update(
                "INSERT INTO artist_schedules (id, user_id, start_at, end_at, status, title) "
                        + "VALUES (?, ?, CAST(? AS timestamptz), CAST(? AS timestamptz), 'AVAILABLE', NULL)",
                uuidV7Generator.generate(),
                user.getId(),
                "2026-11-06 17:00:00+09",
                "2026-11-06 20:00:00+09");
    }

    /** 등록자 `partner`의 PRIVATE 행사를 API로 등록하고 id를 돌려준다. */
    UUID newPrivateEvent() throws Exception {
        var body = validBody();
        body.put("visibility", "PRIVATE");
        return UUID.fromString(registeredId(body));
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
        jdbcTemplate.update("DELETE FROM artist_schedules");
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
     * 뒤 바꾼다(변경 가드가 허용하는 유일한 전이). 보낸 시각과 닫은 시각은 트리거가 정한다(ADR offers/00 결정 22).
     */
    void insertOffer(UUID offerId, UUID eventId, User eventPartner, User offerArtist, String initiator, String status) {
        insertOfferAt(offerId, eventId, eventPartner, offerArtist, initiator, status, "now()");
    }

    /**
     * {@link #insertOffer}와 같고 보낸 시각을 SQL 식(예: {@code '2026-10-18 10:00:00+09'})으로 정한다. 정렬 테스트가 같은 시각이나
     * 정해 둔 순서를 만들려고 쓰므로, 트리거가 정한 시각을 사용자 트리거를 잠시 끄고 바꾼다.
     */
    void insertOfferAt(
            UUID offerId,
            UUID eventId,
            User eventPartner,
            User offerArtist,
            String initiator,
            String status,
            String createdAtSql) {
        jdbcTemplate.update(
                "INSERT INTO offers (id, event_id, event_partner_id, artist_id, initiator, status, fee, message,"
                        + " event_revision, created_at, closed_at)"
                        + " VALUES (?, ?, ?, ?, ?, 'SENT', 500000, '안녕하세요', 0, now(), NULL)",
                offerId,
                eventId,
                eventPartner.getId(),
                offerArtist.getId(),
                initiator);
        if (!"now()".equals(createdAtSql)) {
            jdbcTemplate.execute("ALTER TABLE offers DISABLE TRIGGER USER");
            try {
                jdbcTemplate.update("UPDATE offers SET created_at = " + createdAtSql + " WHERE id = ?", offerId);
            } finally {
                jdbcTemplate.execute("ALTER TABLE offers ENABLE TRIGGER USER");
            }
        }
        if (!"SENT".equals(status)) {
            jdbcTemplate.update("UPDATE offers SET status = ? WHERE id = ?", status, offerId);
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

    ResultActions sendOffer(User caller, UUID eventId, String json) throws Exception {
        return mockMvc.perform(post("/api/v1/events/" + eventId + "/offers")
                .header("Authorization", bearer(caller))
                .contentType(APPLICATION_JSON)
                .content(json));
    }

    ResultActions eventOffers(User caller, UUID eventId, String... params) throws Exception {
        return list("/api/v1/events/" + eventId + "/offers", caller, params);
    }

    ResultActions myOffers(User caller, String... params) throws Exception {
        return list("/api/v1/me/offers", caller, params);
    }

    /** 쿼리 파라미터는 이름, 값 순서로 준다. */
    private ResultActions list(String path, User caller, String... params) throws Exception {
        var request = get(path).header("Authorization", bearer(caller));
        for (int i = 0; i < params.length; i += 2) {
            request.queryParam(params[i], params[i + 1]);
        }
        return mockMvc.perform(request);
    }

    String offerBody(User target, String feeAndMessage) {
        return "{\"artistId\": \"" + target.getId() + "\", " + feeAndMessage + "}";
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

    /** 이 문장 조각을 가진 연결이 잠금을 기다리는 상태가 될 때까지 기다린다. 잠깐 자는 것으로 순서를 가정하지 않는다. */
    void awaitLockWait(String queryFragment) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            Long waiting = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query LIKE ?",
                    Long.class,
                    "%" + queryFragment + "%");
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("잠금을 기다리는 문장이 없다: " + queryFragment);
    }

    /** 다른 연결이 문장을 실행한 채 커밋하지 않는다. {@link #commit()}은 커밋, {@link #close()}는 롤백해서 잠금을 푼다. */
    final class HeldLock implements AutoCloseable {

        private final Connection connection;

        HeldLock(String... statements) throws SQLException {
            connection = dataSource.getConnection();
            try {
                connection.setAutoCommit(false);
                for (String sql : statements) {
                    execute(sql);
                }
            } catch (SQLException | RuntimeException exception) {
                connection.rollback();
                connection.close();
                throw exception;
            }
        }

        void execute(String sql) throws SQLException {
            try (Statement statement = connection.createStatement()) {
                statement.execute(sql);
            }
        }

        void commit() throws SQLException {
            connection.commit();
        }

        /** 두 번 불러도 된다. */
        @Override
        public void close() throws SQLException {
            if (connection.isClosed()) {
                return;
            }
            try {
                connection.rollback();
            } finally {
                connection.close();
            }
        }
    }

    long offerRows() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM offers", Long.class);
    }
}

package com.nsu.capstone.verification.evidence.wish;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.nsu.capstone.identity.domain.UserRole;
import java.sql.Timestamp;
import java.time.Instant;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

abstract class EvidenceVerificationWishIntegrationTestBase extends EventIntegrationTestBase {

    static final String PATH = "/api/v1/me/evidence-verification-wishes";

    @Autowired
    DataSource dataSource;

    protected User artist;

    @BeforeEach
    void createArtist() {
        artist = newUser(UserRole.ARTIST, "artist@example.com");
    }

    /** 희망 항목 행이 users를 참조하므로 다른 테스트 클래스의 사용자 정리가 막히지 않게 지운다. */
    @AfterEach
    void deleteWishes() {
        jdbcTemplate.update("DELETE FROM evidence_verification_wishes");
    }

    /** 운영자 SQL처럼 앱을 거치지 않고 한 행을 넣는다. */
    void insertRow(User user, String verificationType) {
        jdbcTemplate.update(
                "INSERT INTO evidence_verification_wishes (artist_id, verification_type, wished_at)"
                        + " VALUES (?, ?, now())",
                user.getId(),
                verificationType);
    }

    ResultActions save(User caller, String verificationType) throws Exception {
        return mockMvc.perform(put(PATH + "/" + verificationType).header("Authorization", bearer(caller)));
    }

    ResultActions remove(User caller, String verificationType) throws Exception {
        return mockMvc.perform(delete(PATH + "/" + verificationType).header("Authorization", bearer(caller)));
    }

    ResultActions list(User caller) throws Exception {
        return mockMvc.perform(get(PATH).header("Authorization", bearer(caller)));
    }

    void insertRow(User user, String verificationType, Instant wishedAt) {
        jdbcTemplate.update(
                "INSERT INTO evidence_verification_wishes (artist_id, verification_type, wished_at)"
                        + " VALUES (?, ?, ?)",
                user.getId(),
                verificationType,
                Timestamp.from(wishedAt));
    }

    void changeStatus(User user, String status) {
        jdbcTemplate.update("UPDATE users SET status = ? WHERE id = ?", status, user.getId());
    }

    long rows(User user) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM evidence_verification_wishes WHERE artist_id = ?", Long.class, user.getId());
    }
}

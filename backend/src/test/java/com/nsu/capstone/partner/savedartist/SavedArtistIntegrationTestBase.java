package com.nsu.capstone.partner.savedartist;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

abstract class SavedArtistIntegrationTestBase extends EventIntegrationTestBase {

    protected User artist;

    @BeforeEach
    void createArtist() {
        artist = newUser(UserRole.ARTIST, "artist@example.com");
    }

    /** 저장 행이 users를 참조하므로 다른 테스트 클래스의 사용자 정리가 막히지 않게 지운다. */
    @AfterEach
    void deleteSavedArtists() {
        jdbcTemplate.update("DELETE FROM saved_artists");
    }

    /** 운영자 SQL처럼 앱을 거치지 않고 한 행을 넣는다. */
    void insertRow(User eventPartner, User savedArtist) {
        jdbcTemplate.update(
                "INSERT INTO saved_artists (event_partner_id, artist_id, saved_at) VALUES (?, ?, now())",
                eventPartner.getId(),
                savedArtist.getId());
    }

    long rows(User user) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM saved_artists WHERE event_partner_id = ? OR artist_id = ?",
                Long.class,
                user.getId(),
                user.getId());
    }

    void changeStatus(User user, String status) {
        jdbcTemplate.update("UPDATE users SET status = ? WHERE id = ?", status, user.getId());
    }

    /** PostgreSQL uuid 순서를 정하려고 id를 직접 고른 사용자 */
    User newUserWithId(UserRole role, String id, String email) {
        UUID uuid = UUID.fromString(id);
        return userRepository.saveAndFlush(
                role == UserRole.ARTIST
                        ? User.createArtist(uuid, email, "hash", "01011112222")
                        : User.createEventPartner(uuid, email, "hash", "01011112222"));
    }
}

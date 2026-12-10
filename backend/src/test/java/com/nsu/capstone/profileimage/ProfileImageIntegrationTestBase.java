package com.nsu.capstone.profileimage;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

abstract class ProfileImageIntegrationTestBase extends EventIntegrationTestBase {

    protected User artist;

    @BeforeEach
    void createArtist() {
        artist = newUser(UserRole.ARTIST, "artist@example.com");
    }

    /** 이미지 행이 users를 참조하므로 다른 테스트 클래스의 사용자 정리가 막히지 않게 지운다. */
    @AfterEach
    void deleteProfileImages() {
        jdbcTemplate.update("DELETE FROM profile_images");
        jdbcTemplate.update("DELETE FROM profile_image_deletions");
    }

    static String newKey() {
        return "private/profile-images/" + UUID.randomUUID();
    }

    String insertImage(User owner) {
        String key = newKey();
        jdbcTemplate.update(
                "INSERT INTO profile_images (user_id, object_key, width, height, byte_size, updated_at)"
                        + " VALUES (?, ?, 1, 1, 1, now())",
                owner.getId(),
                key);
        return key;
    }

    void changeStatus(User user, String status) {
        jdbcTemplate.update("UPDATE users SET status = ? WHERE id = ?", status, user.getId());
    }

    List<String> imageKeys(User owner) {
        return jdbcTemplate.queryForList(
                "SELECT object_key FROM profile_images WHERE user_id = ?", String.class, owner.getId());
    }

    List<String> queuedKeys() {
        return jdbcTemplate.queryForList("SELECT object_key FROM profile_image_deletions", String.class);
    }
}

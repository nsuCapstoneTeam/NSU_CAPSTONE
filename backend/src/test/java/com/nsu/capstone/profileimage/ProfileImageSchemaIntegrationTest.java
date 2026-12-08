package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 프로필 이미지 표의 모양(ADR profile_image/00 "표", 테스트 기준 M). */
class ProfileImageSchemaIntegrationTest extends ProfileImageIntegrationTestBase {

    private static final String KEY = "private/profile-images/0b0f3c1e-7d0a-4c55-9a53-2f6f0e0c9a11";

    @Test
    void 이미지_표와_삭제_대기열_표가_있다() {
        assertThat(jdbcTemplate.queryForList(
                        "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'"
                                + " AND table_name LIKE 'profile\\_image%'",
                        String.class))
                .containsExactlyInAnyOrderElementsOf(List.of("profile_images", "profile_image_deletions"));
    }

    @ParameterizedTest(name = "{0} {1}x{2} {3}바이트")
    @CsvSource({
        "private/music/0b0f3c1e-7d0a-4c55-9a53-2f6f0e0c9a11, 1, 1, 1",
        "private/profile-images/not-a-uuid, 1, 1, 1",
        KEY + ", 0, 1, 1",
        KEY + ", 513, 1, 1",
        KEY + ", 1, 0, 1",
        KEY + ", 1, 513, 1",
        KEY + ", 1, 1, 0",
        KEY + ", 1, 1, 1048577",
    })
    void 키_형식과_크기를_벗어난_이미지_행은_DB가_거절한다(String key, int width, int height, int byteSize) {
        assertCheckViolation(() -> jdbcTemplate.update(
                "INSERT INTO profile_images (user_id, object_key, width, height, byte_size, updated_at)"
                        + " VALUES (?, ?, ?, ?, ?, now())",
                artist.getId(),
                key,
                width,
                height,
                byteSize));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "INSERT INTO profile_image_deletions (object_key, due_at) VALUES ('private/music/x', now())",
                "INSERT INTO profile_image_deletions (object_key, due_at, attempts) VALUES ('" + KEY + "', now(), -1)"
            })
    void 키_형식과_시도_횟수를_벗어난_대기열_행은_DB가_거절한다(String sql) {
        assertCheckViolation(() -> jdbcTemplate.update(sql));
    }

    private static void assertCheckViolation(org.assertj.core.api.ThrowableAssert.ThrowingCallable insert) {
        assertThatThrownBy(insert)
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
    }
}

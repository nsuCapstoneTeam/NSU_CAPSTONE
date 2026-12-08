package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 삭제 대기열과 정리 작업(ADR profile_image/00 Q). */
class ProfileImageSweeperIntegrationTest extends ProfileImageStorageIntegrationTestBase {

    @Autowired
    private ProfileImageSweeper sweeper;

    @Test
    void 객체를_두_번_확인해_지운_뒤_대기열에서_뺀다() {
        String key = newKey();
        store(key);
        enqueueDue(key);

        sweeper.sweep();

        assertThat(storedKeys()).isEmpty();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT deleted_at IS NOT NULL AND due_at - deleted_at = INTERVAL '15 minutes'"
                                + " FROM profile_image_deletions WHERE object_key = ?",
                        Boolean.class,
                        key))
                .isTrue();

        // 첫 삭제 뒤에 늦게 도착한 업로드가 객체를 되살려도 두 번째 삭제가 지운다
        store(key);
        makeDue();
        sweeper.sweep();

        assertThat(storedKeys()).isEmpty();
        assertThat(queuedKeys()).isEmpty();
    }

    void enqueueDue(String key) {
        jdbcTemplate.update(
                "INSERT INTO profile_image_deletions (object_key, due_at) VALUES (?, now() - INTERVAL '1 second')", key);
    }

    private void makeDue() {
        jdbcTemplate.update("UPDATE profile_image_deletions SET due_at = now() - INTERVAL '1 second'");
    }
}

package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 17 §5.1 "지운 링크 기록"과 §9 "지운 링크 기록". 링크가 어떤 경로로 지워져도 그 {@code id}와 지운 시각이 남는다(ADR external_links/01 15번). */
class PerformanceVideoLinkDeletionRecordIntegrationTest extends PerformanceVideoLinkIntegrationTestBase {

    @Test
    void API로_지운_링크는_id와_지운_시각이_기록된다() throws Exception {
        String id = addedId(artist, "https://youtu.be/dQw4w9WgXcQ", "축제");

        deleteLink(artist, id).andExpect(status().isNoContent());

        assertThat(recordedDeletions(UUID.fromString(id))).isOne();
    }

    private long recordedDeletions(UUID id) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM performance_video_link_deletions WHERE id = ? AND deleted_at IS NOT NULL",
                Long.class,
                id);
    }
}

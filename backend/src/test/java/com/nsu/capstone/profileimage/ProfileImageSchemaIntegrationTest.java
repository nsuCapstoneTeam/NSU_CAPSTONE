package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 프로필 이미지 표의 모양(ADR profile_image/00 "표", 테스트 기준 M). */
class ProfileImageSchemaIntegrationTest extends EventIntegrationTestBase {

    @Test
    void 이미지_표와_삭제_대기열_표가_있다() {
        assertThat(jdbcTemplate.queryForList(
                        "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'"
                                + " AND table_name LIKE 'profile\\_image%'",
                        String.class))
                .containsExactlyInAnyOrderElementsOf(List.of("profile_images", "profile_image_deletions"));
    }
}

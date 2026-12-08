package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 탈퇴 파기와 행 가드 트리거(ADR profile_image/00 D9, 테스트 기준 W). */
class ProfileImageTriggerIntegrationTest extends ProfileImageIntegrationTestBase {

    @Test
    void 탈퇴하면_이미지_행이_지워지고_키가_삭제_대기열에_들어간다() {
        String key = insertImage(artist);

        changeStatus(artist, "WITHDRAWN");

        assertThat(imageKeys(artist)).isEmpty();
        assertThat(queuedKeys()).containsExactly(key);
    }
}

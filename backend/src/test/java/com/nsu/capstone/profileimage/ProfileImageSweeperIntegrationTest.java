package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import software.amazon.awssdk.core.exception.SdkClientException;

/** 삭제 대기열과 정리 작업(ADR profile_image/00 Q). */
@ExtendWith(OutputCaptureExtension.class)
class ProfileImageSweeperIntegrationTest extends ProfileImageStorageIntegrationTestBase {

    @Autowired
    private ProfileImageSweeper sweeper;

    @MockitoSpyBean
    private ProfileImageStore objectStore;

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

    @Test
    void 지우지_못하면_간격을_두_배씩_늘리고_여섯_번째부터_키를_WARN에_남긴다(CapturedOutput output) {
        String key = newKey();
        enqueueDue(key);
        doThrow(SdkClientException.create("저장소에 닿지 않는다")).when(objectStore).deleteAll(any());
        List<Long> minutes = new ArrayList<>();
        List<Boolean> warned = new ArrayList<>();

        for (int attempt = 0; attempt < 8; attempt++) {
            makeDue();
            sweeper.sweep();
            minutes.add(jdbcTemplate.queryForObject(
                    "SELECT round(extract(epoch FROM due_at - now()) / 60) FROM profile_image_deletions", Long.class));
            warned.add(output.getAll().contains("여러 번 지우지 못했다: " + key));
        }

        assertThat(minutes).containsExactly(1L, 2L, 4L, 8L, 16L, 32L, 60L, 60L);
        assertThat(warned).containsExactly(false, false, false, false, false, true, true, true);
        assertThat(queuedKeys()).containsExactly(key);
    }

    void enqueueDue(String key) {
        jdbcTemplate.update(
                "INSERT INTO profile_image_deletions (object_key, due_at) VALUES (?, now() - INTERVAL '1 second')", key);
    }

    private void makeDue() {
        jdbcTemplate.update("UPDATE profile_image_deletions SET due_at = now() - INTERVAL '1 second'");
    }
}

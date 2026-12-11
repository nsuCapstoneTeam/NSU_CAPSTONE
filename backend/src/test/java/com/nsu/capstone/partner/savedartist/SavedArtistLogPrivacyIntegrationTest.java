package com.nsu.capstone.partner.savedartist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.global.logging.LogCapture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;

/** 운영 관측(계약 18 §7, §10 "운영 관측"). 배포 설정 인코더의 출력 바이트에 저장 대상 artistId가 남지 않는다. */
class SavedArtistLogPrivacyIntegrationTest extends SavedArtistIntegrationTestBase {

    @Autowired
    Environment environment;

    @Test
    void 운영_관측_저장_목록_해제와_잠금_대기_초과의_출력_바이트에_artistId가_없고_WARN은_남는다() throws Exception {
        String artistId = artist.getId().toString();
        try (LogCapture capture = LogCapture.start(environment)) {
            save(partner, artist).andExpect(status().isNoContent());
            list(partner).andExpect(status().isOk());
            remove(partner, artist).andExpect(status().isNoContent());
            try (HeldLock holder =
                    new HeldLock("SELECT 1 FROM users WHERE id = '" + partner.getId() + "' FOR NO KEY UPDATE")) {
                save(partner, artist).andExpect(status().isServiceUnavailable());
            }

            assertThat(capture.lines()).as("출력 바이트").noneMatch(line -> line.contains(artistId));
            assertThat(capture.lines())
                    .as("잠금 대기 초과 WARN(양성 대조)")
                    .anyMatch(line -> line.contains("관심 아티스트 잠금을 잡지 못했다") && line.contains("\"level\":\"WARN\""));
        }
    }
}

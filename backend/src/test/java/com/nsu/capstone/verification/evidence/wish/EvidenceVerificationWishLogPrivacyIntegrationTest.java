package com.nsu.capstone.verification.evidence.wish;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.global.logging.LogCapture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;

/** 운영 관측(계약 21 §7, §10 "운영 관측"). 배포 설정 인코더의 출력 바이트에 아티스트 ID와 항목 값이 남지 않는다. */
class EvidenceVerificationWishLogPrivacyIntegrationTest extends EvidenceVerificationWishIntegrationTestBase {

    private static final String UNKNOWN_VALUE = "SECRET_UNKNOWN_VALUE";

    @Autowired
    Environment environment;

    @Test
    void 운영_관측_저장_조회_삭제_받지_않는_값_잠금_대기_초과의_출력_바이트에_ID와_항목_값이_없고_WARN은_남는다() throws Exception {
        String artistId = artist.getId().toString();
        try (LogCapture capture = LogCapture.start(environment)) {
            save(artist, "BUSINESS_REGISTRATION").andExpect(status().isNoContent());
            list(artist).andExpect(status().isOk());
            remove(artist, "BUSINESS_REGISTRATION").andExpect(status().isNoContent());
            save(artist, UNKNOWN_VALUE).andExpect(status().isBadRequest());
            try (HeldLock holder =
                    new HeldLock("SELECT 1 FROM users WHERE id = '" + artist.getId() + "' FOR NO KEY UPDATE")) {
                save(artist, "OFFICIAL_ACTIVITY").andExpect(status().isServiceUnavailable());
            }

            assertThat(capture.lines())
                    .as("출력 바이트")
                    .noneMatch(line -> line.contains(artistId)
                            || line.contains(UNKNOWN_VALUE)
                            || line.contains("BUSINESS_REGISTRATION")
                            || line.contains("OFFICIAL_ACTIVITY"));
            assertThat(capture.lines())
                    .as("잠금 대기 초과 WARN(양성 대조)")
                    .anyMatch(line -> line.contains("증빙 확인 희망 항목 잠금을 잡지 못했다") && line.contains("\"level\":\"WARN\""));
        }
    }
}

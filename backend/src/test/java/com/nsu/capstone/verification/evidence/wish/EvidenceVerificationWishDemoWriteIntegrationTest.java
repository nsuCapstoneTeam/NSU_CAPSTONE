package com.nsu.capstone.verification.evidence.wish;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** 시연 서버(계약 21 §10 "시연 서버", 00 §8). 허용 목록 밖 ARTIST의 저장·삭제는 막고 조회는 연다. */
@TestPropertySource(properties = {"nsu.test.demo-write.real-decision=true", "app.demo-write.allowed-emails="})
class EvidenceVerificationWishDemoWriteIntegrationTest extends EvidenceVerificationWishIntegrationTestBase {

    @Test
    void 시연_서버_허용_목록_밖_ARTIST의_저장과_삭제는_403_DEMO_WRITE_NOT_ALLOWED이고_행이_바뀌지_않으며_조회는_200() throws Exception {
        insertRow(artist, "OFFICIAL_ACTIVITY");

        save(artist, "BUSINESS_REGISTRATION")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DEMO_WRITE_NOT_ALLOWED"));
        remove(artist, "OFFICIAL_ACTIVITY")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DEMO_WRITE_NOT_ALLOWED"));

        assertThat(rows(artist)).isEqualTo(1);
        list(artist)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1));
    }
}

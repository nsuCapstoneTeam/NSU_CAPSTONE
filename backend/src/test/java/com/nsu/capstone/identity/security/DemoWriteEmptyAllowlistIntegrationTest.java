package com.nsu.capstone.identity.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.EventIntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** 허용 목록이 빈 서버(환경 변수를 빠뜨린 배포 포함)는 검사를 끄지 않고 막는다. 실제 계정 판정을 쓴다. */
@TestPropertySource(properties = {"nsu.test.demo-write.real-decision=true", "app.demo-write.allowed-emails="})
class DemoWriteEmptyAllowlistIntegrationTest extends EventIntegrationTestBase {

    @Test
    void 허용_목록이_비면_이메일로_가입한_계정의_쓰기도_403이다() throws Exception {
        register(partner, validBody())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DEMO_WRITE_NOT_ALLOWED"));

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM events", Integer.class))
                .isZero();
    }
}

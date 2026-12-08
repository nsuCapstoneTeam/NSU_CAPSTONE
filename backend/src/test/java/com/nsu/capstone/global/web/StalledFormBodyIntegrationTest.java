package com.nsu.capstone.global.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;

/**
 * 본문을 받는 API에 폼 헤더만 보내고 본문을 한 바이트도 보내지 않은 채 송신을 열어 두면, 서버가 읽기 시간 제한으로 요청을 끝내고 처리하지 않는다(ADR
 * request_body_limit/01 테스트 기준 13의 (f)). 시간 제한을 짧게 둔 구성이 따로 필요해 다른 깨진 전송 테스트와 클래스를 나눈다. 이 요청은 시간 제한만큼 기다린다.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.tomcat.connection-timeout=2s")
class StalledFormBodyIntegrationTest extends EventIntegrationTestBase {

    private static final String PARTNER_PROFILE = "/api/v1/me/event-partner-profile";

    @LocalServerPort
    int port;

    @Autowired
    Environment environment;

    @Test
    void 본문을_받는_API에_헤더만_보내고_송신을_열어_두면_시간_제한_뒤_처리하지_않는다() throws Exception {
        byte[] head = BrokenFormTransport.head("PUT", PARTNER_PROFILE, bearer(partner), "Content-Length: 100");

        ObservedExchange observed = ObservedExchange.observe(
                environment, () -> BrokenFormTransport.sendThenWaitForClose(port, head, new byte[0]));

        // 응답이 오면 상태 코드는 정하지 않는다. 응답 없이 연결을 닫아도 서버가 요청을 끝냈다는 뜻이다
        observed.assertNoError("(f)");
        assertThat(partnerProfileRows()).as("(f) 뒤 프로필").isZero();
    }

    private long partnerProfileRows() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM event_partner_profiles", Long.class);
    }
}

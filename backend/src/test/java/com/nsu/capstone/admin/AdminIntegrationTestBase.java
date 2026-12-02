package com.nsu.capstone.admin;

import com.nsu.capstone.event.EventIntegrationTestBase;
import org.junit.jupiter.api.AfterEach;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** 관리자 API 통합 테스트의 공통 설정. MockMvc는 커넥터를 열지 않으므로 요청의 `localPort`를 관리자 포트로 바꿔 보낸다. */
@TestPropertySource(properties = "admin.server.port=" + AdminIntegrationTestBase.ADMIN_PORT)
public abstract class AdminIntegrationTestBase extends EventIntegrationTestBase {

    static final int ADMIN_PORT = 18081;

    /** 관리자 표는 서로를 참조한다. 참조하는 쪽부터 지운다. */
    @AfterEach
    void deleteAdminRows() {
        jdbcTemplate.update("DELETE FROM admin_access_records");
        jdbcTemplate.update("DELETE FROM admin_api_keys");
        jdbcTemplate.update("DELETE FROM admin_operators");
    }

    static RequestPostProcessor adminPort() {
        return request -> {
            request.setLocalPort(ADMIN_PORT);
            return request;
        };
    }
}

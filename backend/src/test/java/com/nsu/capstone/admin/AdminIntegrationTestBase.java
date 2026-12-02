package com.nsu.capstone.admin;

import com.nsu.capstone.event.EventIntegrationTestBase;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** 관리자 API 통합 테스트의 공통 설정. MockMvc는 커넥터를 열지 않으므로 요청의 `localPort`를 관리자 포트로 바꿔 보낸다. */
@TestPropertySource(properties = "admin.server.port=" + AdminIntegrationTestBase.ADMIN_PORT)
public abstract class AdminIntegrationTestBase extends EventIntegrationTestBase {

    static final int ADMIN_PORT = 18081;

    static RequestPostProcessor adminPort() {
        return request -> {
            request.setLocalPort(ADMIN_PORT);
            return request;
        };
    }
}

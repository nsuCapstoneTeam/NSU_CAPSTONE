package com.nsu.capstone.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** 관리자 API 통합 테스트의 공통 설정. MockMvc는 커넥터를 열지 않으므로 요청의 `localPort`를 관리자 포트로 바꿔 보낸다. */
@TestPropertySource(properties = "admin.server.port=" + AdminIntegrationTestBase.ADMIN_PORT)
public abstract class AdminIntegrationTestBase extends EventIntegrationTestBase {

    static final int ADMIN_PORT = 18081;

    @Autowired
    private PostgreSQLContainer postgres;

    /** runbook의 등록·발급 SQL로 운영자와 키를 만든다. 발급 시각은 DB의 현재 시각이다. */
    AdminTestKey issueKeyTo(String login) {
        AdminTestKey key = AdminTestKey.generate();
        AdminRunbook runbook = new AdminRunbook(postgres);
        runbook.run("운영자 등록 SQL", Map.of("login", AdminRunbook.quoted(login)));
        AdminRunbook.Output issued = runbook.run(
                "키 발급 SQL",
                Map.of(
                        "login", AdminRunbook.quoted(login),
                        "digest", AdminRunbook.quoted(key.digestHex()),
                        "days", "30"));
        assertThat(issued.stdout()).as(issued.stderr()).contains("INSERT 0 1");
        return key;
    }

    /** 관리자 표는 서로를 참조한다. 참조하는 쪽부터 지운다. */
    @AfterEach
    void deleteAdminRows() {
        jdbcTemplate.update("DELETE FROM admin_access_records");
        jdbcTemplate.update("DELETE FROM admin_api_keys");
        jdbcTemplate.update("DELETE FROM admin_operators");
    }

    /** 증빙과 외부 계정 행은 users를 참조한다. 다음 테스트의 users 삭제를 막지 않게 지운다. */
    @AfterEach
    void deleteLedgerRows() {
        jdbcTemplate.update("DELETE FROM evidence_verification_audit_events");
        jdbcTemplate.update("DELETE FROM evidence_verifications");
        jdbcTemplate.update("DELETE FROM external_account_audit_events");
        jdbcTemplate.update("DELETE FROM external_accounts");
    }

    static RequestPostProcessor adminPort() {
        return request -> {
            request.setLocalPort(ADMIN_PORT);
            return request;
        };
    }
}

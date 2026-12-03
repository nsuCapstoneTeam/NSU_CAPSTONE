package com.nsu.capstone.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.nsu.capstone.event.EventIntegrationTestBase;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** 관리자 API 통합 테스트의 공통 설정. MockMvc는 커넥터를 열지 않으므로 요청의 `localPort`를 관리자 포트로 바꿔 보낸다. */
@TestPropertySource(properties = "admin.server.port=" + AdminIntegrationTestBase.ADMIN_PORT)
public abstract class AdminIntegrationTestBase extends EventIntegrationTestBase {

    static final int ADMIN_PORT = 18081;

    @Autowired
    private PostgreSQLContainer postgres;

    AdminRunbook runbook() {
        return new AdminRunbook(postgres);
    }

    /** runbook의 등록·발급 SQL로 운영자와 키를 만든다. 발급 시각은 DB의 현재 시각이다. */
    AdminTestKey issueKeyTo(String login) {
        AdminTestKey key = AdminTestKey.generate();
        AdminRunbook runbook = runbook();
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

    /** 관리자 포트에 운영자 키로 GET을 보낸다. */
    ResultActions adminGet(AdminTestKey key, String path, Object... variables) throws Exception {
        return mockMvc.perform(get(path, variables).with(adminPort()).header(HttpHeaders.AUTHORIZATION, key.bearer()));
    }

    /** 접속기록 INSERT가 실패하는 상태에서 `body`를 실행한다. 컨테이너를 다음 테스트가 같이 써서 제약은 항상 되돌린다. */
    void withAccessRecordWritesBlocked(Executable body) throws Throwable {
        jdbcTemplate.execute("ALTER TABLE admin_access_records ADD CONSTRAINT ck_test_block CHECK (false) NOT VALID");
        try {
            body.execute();
        } finally {
            jdbcTemplate.execute("ALTER TABLE admin_access_records DROP CONSTRAINT ck_test_block");
        }
    }
}

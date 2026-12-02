package com.nsu.capstone.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.nsu.capstone.global.logging.LogCapture;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.ResultActions;

/** 로그에 키 값과 운영자 아이디를 남기지 않는다(ADR admin_system/00 13번, logging/00 7번). */
class AdminLogPrivacyIntegrationTest extends AdminIntegrationTestBase {

    private static final String LOGIN = "zz-operator-sample";
    private static final String SUMMARY = "/api/admin/v1/artists/{artistId}";

    @Autowired
    private Environment environment;

    private AdminTestKey key;
    private User artist;

    @BeforeEach
    void keyAndArtist() throws Exception {
        key = issueKeyTo(LOGIN);
        artist = newUser(UserRole.ARTIST, "artist@example.com");
    }

    @Test
    void 성공과_거절과_접속기록_저장_실패의_로그에_키와_운영자_아이디가_없다() throws Exception {
        try (LogCapture logs = LogCapture.start(environment)) {
            call(SUMMARY).andExpect(status().isOk());
            call("/api/v1/users/me").andExpect(status().isForbidden());
            jdbcTemplate.execute(
                    "ALTER TABLE admin_access_records ADD CONSTRAINT ck_test_block CHECK (false) NOT VALID");
            try {
                call(SUMMARY).andExpect(status().isInternalServerError());
            } finally {
                jdbcTemplate.execute("ALTER TABLE admin_access_records DROP CONSTRAINT ck_test_block");
            }

            // 500의 오류 로그까지 잡힌 상태에서 검사한다. 예외 메시지는 출력기가 뺀다(logging/00)
            assertThat(logs.lines()).anyMatch(line -> line.contains("\"level\":\"ERROR\""));
            assertThat(logs.lines()).noneMatch(line -> line.contains(LOGIN) || line.contains(key.value()));
        }
    }

    /** 보안 로그를 켜서 원인을 볼 때에도 인증 객체를 통해 아이디가 나가지 않는다. */
    @Test
    void 보안_DEBUG_로그에도_키와_운영자_아이디가_없다() throws Exception {
        Logger security = (Logger) LoggerFactory.getLogger("org.springframework.security");
        Level before = security.getLevel();
        security.setLevel(Level.TRACE);
        try (LogCapture logs = LogCapture.start(environment)) {
            call(SUMMARY).andExpect(status().isOk());
            call("/api/v1/users/me").andExpect(status().isForbidden());

            assertThat(logs.lines()).anyMatch(line -> line.contains("org.springframework.security"));
            assertThat(logs.lines())
                    .filteredOn(line -> line.contains(LOGIN) || line.contains(key.value()))
                    .isEmpty();
        } finally {
            security.setLevel(before);
        }
    }

    private ResultActions call(String path) throws Exception {
        return mockMvc.perform(
                get(path, artist.getId()).with(adminPort()).header(HttpHeaders.AUTHORIZATION, key.bearer()));
    }
}

package com.nsu.capstone.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.global.logging.LogCapture;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** 관리자 포트의 운영자 키 인증(계약 12 §1.2·§1.3, ADR admin_system/00 5·6번). */
class AdminAuthenticationIntegrationTest extends AdminIntegrationTestBase {

    private static final String OUTSIDE_ADMIN = "/api/v1/users/me";

    @Autowired
    private PostgreSQLContainer postgres;

    @Autowired
    private Environment environment;

    /** 인증되면 관리자 경로 밖이라 403이고, 인증되지 않으면 401이다. */
    private ResultActions callWith(AdminTestKey key) throws Exception {
        return mockMvc.perform(get(OUTSIDE_ADMIN).with(adminPort()).header(HttpHeaders.AUTHORIZATION, key.bearer()));
    }

    private UUID keyId() {
        return jdbcTemplate.queryForObject("SELECT id FROM admin_api_keys", UUID.class);
    }

    @Test
    void 폐기한_키는_바로_다음_요청부터_401이다() throws Exception {
        AdminTestKey key = issueKeyTo("octocat");
        callWith(key).andExpect(status().isForbidden());

        new AdminRunbook(postgres).run("키 폐기 SQL", Map.of("key_id", AdminRunbook.quoted(keyId())));

        callWith(key)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    @Test
    void 키는_만료_시각부터_401이다() throws Exception {
        AdminTestKey key = issueKeyTo("octocat");
        Instant expiresAt = jdbcTemplate
                .queryForObject("SELECT expires_at FROM admin_api_keys", OffsetDateTime.class)
                .toInstant();

        clock.set(expiresAt.minusSeconds(1));
        callWith(key).andExpect(status().isForbidden());
        clock.set(expiresAt);
        callWith(key).andExpect(status().isUnauthorized());
    }

    /** runbook의 비활성화는 키도 폐기한다. 운영자 상태만으로도 거절되는지 보려고 운영자 행만 바꾼다. */
    @Test
    void 비활성_운영자의_폐기되지_않은_키는_401이다() throws Exception {
        AdminTestKey key = issueKeyTo("octocat");
        callWith(key).andExpect(status().isForbidden());

        jdbcTemplate.update("UPDATE admin_operators SET disabled_at = now()");

        callWith(key).andExpect(status().isUnauthorized());
    }

    @Test
    void 인증_실패는_요청_ID가_있고_키_값이_없는_WARN_한_줄을_남긴다() throws Exception {
        AdminTestKey unknown = AdminTestKey.generate();

        try (LogCapture logs = LogCapture.start(environment)) {
            callWith(unknown).andExpect(status().isUnauthorized());

            assertThat(logs.lines())
                    .filteredOn(line -> line.contains("관리자 API 인증에 실패했다"))
                    .singleElement()
                    .asString()
                    .contains("\"level\":\"WARN\"", "requestId");
            assertThat(logs.lines()).noneMatch(line -> line.contains(unknown.value()));
        }
    }

    /** 헤더가 없는 401은 Bearer 필터가 아니라 권한 검사 쪽에서 나온다. */
    @Test
    void 키_없는_인증_실패도_WARN_한_줄을_남긴다() throws Exception {
        try (LogCapture logs = LogCapture.start(environment)) {
            mockMvc.perform(get(OUTSIDE_ADMIN).with(adminPort())).andExpect(status().isUnauthorized());

            assertThat(logs.lines())
                    .filteredOn(line -> line.contains("관리자 API 인증에 실패했다"))
                    .hasSize(1);
        }
    }

    @Test
    void 유효한_키로_관리자_경로_밖을_부르면_403_ACCESS_DENIED다() throws Exception {
        AdminTestKey key = issueKeyTo("octocat");

        mockMvc.perform(get(OUTSIDE_ADMIN).with(adminPort()).header(HttpHeaders.AUTHORIZATION, key.bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }
}

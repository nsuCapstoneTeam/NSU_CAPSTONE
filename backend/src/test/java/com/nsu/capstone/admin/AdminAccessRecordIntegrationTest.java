package com.nsu.capstone.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.admin.artist.application.AdminArtistQueryService;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.SQLTransientConnectionException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 관리자 API 접속기록(계약 12 §1.5, ADR admin_system/00 8번). */
class AdminAccessRecordIntegrationTest extends AdminIntegrationTestBase {

    private static final String SUMMARY = "/api/admin/v1/artists/{artistId}";

    @MockitoSpyBean
    private PlatformTransactionManager transactionManager;

    @MockitoSpyBean
    private AdminArtistQueryService queryService;

    private AdminTestKey key;
    private User artist;

    @BeforeEach
    void keyAndArtist() throws Exception {
        key = issueKeyTo("octocat");
        artist = newUser(UserRole.ARTIST, "artist@example.com");
    }

    @Test
    void 조회_한_번에_접속기록_한_행이_남는다() throws Exception {
        MvcResult result = mockMvc.perform(
                        get(SUMMARY, artist.getId()).with(adminPort()).header(HttpHeaders.AUTHORIZATION, key.bearer()))
                .andExpect(status().isOk())
                .andReturn();

        UUID keyId = jdbcTemplate.queryForObject("SELECT id FROM admin_api_keys", UUID.class);
        assertThat(records())
                .singleElement()
                .satisfies(row -> assertThat(row)
                        .containsEntry("operator_login", "octocat")
                        .containsEntry("api_key_id", keyId)
                        .containsEntry(
                                "request_id",
                                UUID.fromString(result.getResponse().getHeader("X-Request-Id")))
                        .containsEntry("route", "GET /api/admin/v1/artists/{artistId}")
                        .containsEntry("subject_user_id", artist.getId()));
        assertThat(jdbcTemplate
                        .queryForObject("SELECT occurred_at FROM admin_access_records", OffsetDateTime.class)
                        .toInstant())
                .isEqualTo(clock.instant());
    }

    @Test
    void 정규형이_아닌_아티스트_ID는_400이고_대상_없는_행이_남는다() throws Exception {
        adminGet("1-2-3-4-5")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ARTIST_ID"));

        assertThat(records()).singleElement().satisfies(row -> assertThat(row).containsEntry("subject_user_id", null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/evidence-events", "/external-account-events"})
    void 없는_아티스트의_404는_대상과_경로_패턴이_있는_행을_남긴다(String suffix) throws Exception {
        UUID unknown = uuidV7Generator.generate();

        mockMvc.perform(get(SUMMARY + suffix, unknown)
                        .with(adminPort())
                        .header(HttpHeaders.AUTHORIZATION, key.bearer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ARTIST_NOT_FOUND"));

        assertThat(records())
                .singleElement()
                .satisfies(row -> assertThat(row)
                        .containsEntry("route", "GET " + SUMMARY + suffix)
                        .containsEntry("subject_user_id", unknown));
    }

    @Test
    void 바깥_트랜잭션이_롤백돼도_접속기록은_남는다() {
        new TransactionTemplate(transactionManager).executeWithoutResult(outer -> {
            try {
                adminGet(artist.getId().toString()).andExpect(status().isOk());
            } catch (Exception e) {
                throw new AssertionError(e);
            }
            outer.setRollbackOnly();
        });

        assertThat(records()).hasSize(1);
    }

    @Test
    void 접속기록을_저장하지_못하면_500이고_조회하지_않는다() throws Throwable {
        withAccessRecordWritesBlocked(() -> adminGet(artist.getId().toString())
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_SERVER_ERROR")));

        verify(queryService, never()).view(any());
    }

    @Test
    void 접속기록을_저장할_연결을_기다리다_실패하면_503_SERVER_BUSY이고_조회하지_않는다() throws Exception {
        doThrow(new CannotCreateTransactionException("연결을 열지 못했다", new SQLTransientConnectionException("대기 상한 초과")))
                .when(transactionManager)
                .getTransaction(any());

        adminGet(artist.getId().toString())
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "1"))
                .andExpect(jsonPath("$.code").value("SERVER_BUSY"));

        verify(queryService, never()).view(any());
    }

    @Test
    void 인증_실패와_공개_포트와_없는_경로는_행을_만들지_않는다() throws Exception {
        mockMvc.perform(get(SUMMARY, artist.getId()).with(adminPort())).andExpect(status().isUnauthorized());
        mockMvc.perform(get(SUMMARY, artist.getId()).header(HttpHeaders.AUTHORIZATION, key.bearer()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/admin/v1/unknown").with(adminPort()).header(HttpHeaders.AUTHORIZATION, key.bearer()))
                .andExpect(status().isNotFound());

        assertThat(records()).isEmpty();
    }

    /** 핸들러에 닿는 메서드는 행을 남기고, 닿지 않는 메서드는 남기지 않는다. 어느 것도 500이 아니다(계약 12 §6). */
    @ParameterizedTest
    @CsvSource({
        "GET, 200, GET /api/admin/v1/artists/{artistId}",
        "HEAD, 200, HEAD /api/admin/v1/artists/{artistId}",
        "POST, 405,",
        "PUT, 405,",
        "PATCH, 405,",
        "DELETE, 405,",
        "OPTIONS, 200,"
    })
    void 요청_메서드별_상태와_접속기록(String method, int expectedStatus, String expectedRoute) throws Exception {
        mockMvc.perform(request(HttpMethod.valueOf(method), SUMMARY, artist.getId())
                        .with(adminPort())
                        .header(HttpHeaders.AUTHORIZATION, key.bearer()))
                .andExpect(status().is(expectedStatus));

        assertThat(records())
                .extracting(row -> row.get("route"))
                .containsExactlyElementsOf(expectedRoute == null ? List.of() : List.of(expectedRoute));
    }

    private ResultActions adminGet(String artistId) throws Exception {
        return adminGet(key, SUMMARY, artistId);
    }

    private List<Map<String, Object>> records() {
        return jdbcTemplate.queryForList(
                "SELECT operator_login, api_key_id, request_id, route, subject_user_id FROM admin_access_records");
    }
}

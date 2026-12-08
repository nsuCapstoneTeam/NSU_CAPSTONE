package com.nsu.capstone.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.application.EventService;
import com.nsu.capstone.event.domain.EventContent;
import com.nsu.capstone.event.presentation.dto.EventRequest;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.zaxxer.hikari.HikariDataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** 행사의 버전 revision(ADR event_management/07 결정 10, 03 행사 API §3.5·§5.4·§11). */
@DisplayName("행사 버전 API")
class EventRevisionApiIntegrationTest extends EventIntegrationTestBase {

    @Autowired
    EventService eventService;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    DataSource dataSource;

    ResultActions update(String id, Map<String, Object> body) throws Exception {
        return mockMvc.perform(put("/api/v1/events/" + id)
                .header("Authorization", bearer(partner))
                .contentType(APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    ResultActions cancel(String id) throws Exception {
        return mockMvc.perform(put("/api/v1/events/" + id + "/cancellation").header("Authorization", bearer(partner)));
    }

    ResultActions view(String id) throws Exception {
        return mockMvc.perform(get("/api/v1/events/" + id).header("Authorization", bearer(partner)));
    }

    Map<String, Object> renamed(String name) {
        Map<String, Object> body = validBody();
        body.put("name", name);
        return body;
    }

    @Test
    @DisplayName("새 행사는 0이고, 내용을 바꾼 수정과 취소 뒤에 커지며, 다시 취소하면 그대로다")
    void revisionGrowsWithEveryChangeOfTheEvent() throws Exception {
        String id = registeredId(validBody());
        view(id).andExpect(jsonPath("$.revision").value(0));

        update(id, renamed("바꾼 이름"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(1));
        view(id).andExpect(jsonPath("$.revision").value(1));
        cancel(id).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(2));
        cancel(id).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(2));
        mockMvc.perform(get("/api/v1/me/events").header("Authorization", bearer(partner)))
                .andExpect(jsonPath("$.items[0].revision").value(2));
    }

    Map<String, Object> renamed(String name, Object revision) {
        Map<String, Object> body = renamed(name);
        body.put("revision", revision);
        return body;
    }

    @Test
    @DisplayName("수정 본문의 revision이 저장된 값과 다르면 409 EVENT_CHANGED이고 행사는 바뀌지 않는다")
    void staleRevisionDoesNotOverwriteTheEvent() throws Exception {
        String id = registeredId(validBody());
        update(id, renamed("먼저 저장", 0))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(1));

        update(id, renamed("오래된 화면", 0))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_CHANGED"));
        view(id).andExpect(jsonPath("$.name").value("먼저 저장"))
                .andExpect(jsonPath("$.revision").value(1));

        update(id, renamed("받은 값으로 다시", 1)).andExpect(status().isOk());
        update(id, renamed("null은 비교하지 않는다", null)).andExpect(status().isOk());
        update(id, renamed("없어도 비교하지 않는다"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("없어도 비교하지 않는다"));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"-1", "1.5"})
    @DisplayName("음수와 소수는 등록과 수정 모두 400 VALIDATION_ERROR다")
    void rejectsNegativeAndFractionalRevisions(String revision) throws Exception {
        String id = registeredId(validBody());

        update(id, renamed("바꾸지 않는다", new BigDecimal(revision)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        register(partner, renamed("새 행사", new BigDecimal(revision)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        view(id).andExpect(jsonPath("$.revision").value(0));
    }

    @ParameterizedTest(name = "\"{0}\"")
    @ValueSource(strings = {"", "3"})
    @DisplayName("문자열은 비교를 건너뛰지 않고 code 없는 400이며 저장된 행사를 바꾸지 않는다")
    void rejectsStringRevisionsInsteadOfSkippingTheComparison(String revision) throws Exception {
        String id = registeredId(validBody());

        update(id, renamed("바꾸지 않는다", revision))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").doesNotExist());
        register(partner, renamed("새 행사", revision))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").doesNotExist());
        view(id).andExpect(jsonPath("$.name").value(validBody().get("name")))
                .andExpect(jsonPath("$.revision").value(0));
    }

    @Test
    @DisplayName("등록 본문의 revision은 쓰지 않는다")
    void registrationIgnoresTheRevisionValue() throws Exception {
        register(partner, renamed("새 행사", 3))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.revision").value(0));
    }

    @Test
    @DisplayName("취소·시작 409가 EVENT_CHANGED보다 먼저고, EVENT_CHANGED가 EVENT_START_IN_PAST보다 먼저다")
    void checksStateBeforeRevisionAndRevisionBeforeTheNewStartTime() throws Exception {
        String id = registeredId(validBody());
        Map<String, Object> past = renamed("지난 시작", 9);
        past.put("startDate", "2026-10-01");
        past.put("endDate", "2026-10-01");

        update(id, past)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_CHANGED"));
        past.put("revision", 0);
        update(id, past)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EVENT_START_IN_PAST"));

        String cancelled = registeredId(validBody());
        cancel(cancelled).andExpect(status().isOk());
        update(cancelled, renamed("취소한 행사", 9)).andExpect(jsonPath("$.code").value("EVENT_CANCELLED"));

        // 시계를 되돌리면 요청 한도가 429가 되므로 시작한 행사는 마지막에 본다
        clock.set(Instant.parse("2026-11-06T09:00:00Z"));
        update(id, renamed("시작한 행사", 9)).andExpect(jsonPath("$.code").value("EVENT_ALREADY_STARTED"));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"PUBLIC, 403", "PRIVATE, 404"})
    @DisplayName("등록자가 아닌 사람은 revision이 맞든 틀리든 403·404를 받는다")
    void nonOwnerLearnsNothingAboutTheRevision(String visibility, int expected) throws Exception {
        Map<String, Object> body = validBody();
        body.put("visibility", visibility);
        String id = registeredId(body);
        User stranger = newUser(UserRole.EVENT_PARTNER, "stranger@example.com");

        for (int revision : new int[] {0, 9}) {
            mockMvc.perform(put("/api/v1/events/" + id)
                            .header("Authorization", bearer(stranger))
                            .contentType(APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(renamed("남의 수정", revision))))
                    .andExpect(status().is(expected));
        }
    }

    /** 수정의 행 잠금 조회가 DB에서 잠금 대기에 들어간 것을 확인할 때까지 5초 안에서 기다린다. */
    void awaitUpdateWaitingOnRowLock() throws Exception {
        HikariDataSource hikari = dataSource.unwrap(HikariDataSource.class);
        try (Connection connection =
                DriverManager.getConnection(hikari.getJdbcUrl(), hikari.getUsername(), hikari.getPassword())) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < deadline) {
                try (Statement statement = connection.createStatement();
                        ResultSet result = statement.executeQuery("SELECT count(*) FROM pg_stat_activity "
                                + "WHERE wait_event_type = 'Lock' "
                                + "AND query ILIKE 'select % from events % for no key update%'")) {
                    result.next();
                    if (result.getInt(1) > 0) {
                        return;
                    }
                }
                Thread.sleep(20);
            }
        }
        throw new IllegalStateException("수정이 events 행 잠금 대기에 들어가지 않았다");
    }

    @Test
    @DisplayName("같은 revision의 수정이 겹치면 뒤의 것은 앞의 커밋을 기다린 뒤 409 EVENT_CHANGED다")
    void onlyOneOfTwoUpdatesWithTheSameRevisionWins() throws Exception {
        String id = registeredId(validBody());
        EventContent first = objectMapper
                .readValue(objectMapper.writeValueAsString(renamed("먼저 잠근 수정")), EventRequest.class)
                .toContent();
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> holder =
                    pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
                        eventService.update(UUID.fromString(id), partner.getId(), first, 0L);
                        locked.countDown();
                        try {
                            release.await(30, TimeUnit.SECONDS);
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                        }
                    }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

            Future<MockHttpServletResponse> second = pool.submit(
                    () -> update(id, renamed("뒤에 온 수정", 0)).andReturn().getResponse());
            awaitUpdateWaitingOnRowLock();
            assertThat(second.isDone()).as("행 잠금이 풀리기 전에는 끝나지 않는다").isFalse();

            release.countDown();
            holder.get(10, TimeUnit.SECONDS);

            assertThat(second.get(10, TimeUnit.SECONDS).getStatus()).isEqualTo(409);
            assertThat(second.get().getContentAsString()).contains("EVENT_CHANGED");
            view(id).andExpect(jsonPath("$.name").value("먼저 잠근 수정"));
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("revision만 다른 등록 본문은 같은 키의 같은 본문이다")
    void revisionIsNotPartOfTheIdempotencyComparison() throws Exception {
        String key = UUID.randomUUID().toString();
        String first = register(partner, validBody(), key)
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getHeader("Location");

        register(partner, renamed((String) validBody().get("name"), 7), key)
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", first));
    }

    @Test
    @DisplayName("행사 찾기의 revision도 상세와 같다")
    void searchShowsTheSameRevision() throws Exception {
        String id = registeredId(validBody());
        update(id, renamed("바꾼 이름", 0)).andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/events").header("Authorization", bearer(partner)))
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].revision").value(1));
    }

    @Test
    @DisplayName("API 문서의 요청 revision은 정수 또는 null이고 응답 revision은 정수다")
    void documentsTheRevisionTypes() throws Exception {
        JsonNode schemas = objectMapper
                .readTree(mockMvc.perform(get("/v3/api-docs"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .path("components")
                .path("schemas");

        assertThat(schemas.path("EventRequest")
                        .path("properties")
                        .path("revision")
                        .path("type")
                        .toString())
                .contains("integer", "null");
        assertThat(schemas.path("EventResponse")
                        .path("properties")
                        .path("revision")
                        .path("type")
                        .asString(""))
                .isEqualTo("integer");
    }

    @Test
    @DisplayName("Long 캐시 범위를 넘는 버전도 값으로 비교한다")
    void comparesLargeRevisionsByValue() throws Exception {
        String id = registeredId(validBody());
        jdbcTemplate.update("UPDATE events SET revision = 128");

        update(id, renamed("옛 값", 127)).andExpect(status().isConflict());
        update(id, renamed("같은 값", 128)).andExpect(status().isOk());
    }
}

package com.nsu.capstone.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.application.EventAccess;
import com.nsu.capstone.event.application.HasOffers;
import com.nsu.capstone.identity.domain.User;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** 행사 삭제와 섭외 건·계정 상태가 겹칠 때(ADR offers/00 D17, "원칙을 지키는 테스트" 6행). */
class OfferEventWriteConcurrencyIntegrationTest extends OfferIntegrationTestBase {

    private static final String FEE_ONLY = "{\"fee\": 500000}";

    @MockitoSpyBean
    HasOffers hasOffers;

    @MockitoSpyBean
    EventAccess eventAccess;

    @Autowired
    PostgreSQLContainer postgres;

    private CompletableFuture<Integer> deleteAsync(UUID eventId) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return mockMvc.perform(delete("/api/v1/events/" + eventId).header("Authorization", bearer(partner)))
                        .andReturn()
                        .getResponse()
                        .getStatus();
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        });
    }

    @Test
    void 정지된_아티스트만_있는_행사의_삭제가_계정_행을_잡은_동안_정지_해제는_삭제가_끝나길_기다린다() throws Exception {
        UUID eventId = newEvent();
        User suspended = newArtist("suspended@example.com");
        insertOffer(UUID.randomUUID(), eventId, partner, suspended, "ARTIST", "SENT");
        changeStatus(suspended, "SUSPENDED");
        CountDownLatch portDone = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
                    Object result = invocation.callRealMethod();
                    portDone.countDown();
                    release.await(WAIT_SECONDS, TimeUnit.SECONDS);
                    return result;
                })
                .when(hasOffers)
                .exists(eventId);

        CompletableFuture<Integer> deleting = deleteAsync(eventId);
        assertThat(portDone.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<Integer> unsuspending = CompletableFuture.supplyAsync(
                () -> jdbcTemplate.update("UPDATE users SET status = 'ACTIVE' WHERE id = ?", suspended.getId()));
        awaitLockWait("UPDATE users");
        assertThat(unsuspending).isNotDone();

        release.countDown();

        assertThat(deleting.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(204);
        assertThat(unsuspending.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
    }

    @Test
    void ACTIVE_아티스트의_섭외_건이_있으면_정지된_다른_아티스트의_계정_잠금을_기다리지_않고_409다() throws Exception {
        UUID eventId = newEvent();
        User suspended = newArtist("suspended@example.com");
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "SENT");
        insertOffer(UUID.randomUUID(), eventId, partner, suspended, "ARTIST", "SENT");
        changeStatus(suspended, "SUSPENDED");

        try (HeldLock holding = new HeldLock("SELECT 1 FROM users WHERE id = '" + suspended.getId() + "' FOR UPDATE")) {
            assertThat(deleteAsync(eventId).get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(409);
        }
    }

    private CompletableFuture<Integer> applyAsync(UUID eventId) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return apply(artist, eventId, FEE_ONLY)
                        .andReturn()
                        .getResponse()
                        .getStatus();
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        });
    }

    private CompletableFuture<Integer> sendOfferAsync(UUID eventId) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return sendOffer(partner, eventId, offerBody(artist, "\"fee\": 500000"))
                        .andReturn()
                        .getResponse()
                        .getStatus();
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        });
    }

    private int edit(UUID eventId) throws Exception {
        Map<String, Object> body = validBody();
        body.put("name", "수정된 행사 이름");
        return mockMvc.perform(put("/api/v1/events/" + eventId)
                        .header("Authorization", bearer(partner))
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    private String insertSent(UUID eventId, String initiator) {
        User sender = "ARTIST".equals(initiator) ? artist : partner;
        return "INSERT INTO offers (id, event_id, event_partner_id, artist_id, initiator, status, fee, message,"
                + " event_revision, created_at) VALUES ('" + UUID.randomUUID() + "', '" + eventId + "', '"
                + partner.getId() + "', '" + artist.getId() + "', '" + initiator + "', 'SENT', 1, NULL, 0, now())";
    }

    /** 삭제가 행사 행을 잠그고 섭외 건 확인까지 마친 채 커밋하지 않고 멈춘다. {@code release}를 세면 이어서 커밋한다. */
    private CountDownLatch pauseDeleteAfterPort(UUID eventId, CountDownLatch release) {
        CountDownLatch portDone = new CountDownLatch(1);
        doAnswer(invocation -> {
                    Object result = invocation.callRealMethod();
                    portDone.countDown();
                    release.await(WAIT_SECONDS, TimeUnit.SECONDS);
                    return result;
                })
                .when(hasOffers)
                .exists(eventId);
        return portDone;
    }

    @Test
    void 지원이_INSERT_뒤_커밋_전이면_삭제는_기다린_뒤_409이고_행사가_남는다() throws Exception {
        UUID eventId = newEvent();

        try (HeldLock applying = new HeldLock(insertSent(eventId, "ARTIST"))) {
            CompletableFuture<Integer> deleting = deleteAsync(eventId);
            awaitLockWait("events");
            assertThat(deleting).isNotDone();
            applying.commit();

            assertThat(deleting.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(409);
        }
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT deleted_at IS NULL FROM events WHERE id = ?", Boolean.class, eventId))
                .isTrue();
    }

    @Test
    void 섭외_요청이_INSERT_뒤_커밋_전이면_삭제는_기다린_뒤_409다() throws Exception {
        UUID eventId = newEvent();

        try (HeldLock offering = new HeldLock(
                "SELECT 1 FROM events WHERE id = '" + eventId + "' FOR NO KEY UPDATE",
                insertSent(eventId, "EVENT_PARTNER"))) {
            CompletableFuture<Integer> deleting = deleteAsync(eventId);
            awaitLockWait("events");
            assertThat(deleting).isNotDone();
            offering.commit();

            assertThat(deleting.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(409);
        }
    }

    @Test
    void 삭제가_먼저_커밋되면_섭외_요청은_404이고_섭외_건이_생기지_않는다() throws Exception {
        UUID eventId = newEvent();
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch portDone = pauseDeleteAfterPort(eventId, release);

        CompletableFuture<Integer> deleting = deleteAsync(eventId);
        assertThat(portDone.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<Integer> offering = sendOfferAsync(eventId);
        awaitLockWait("events");
        assertThat(offering).isNotDone();
        release.countDown();

        assertThat(deleting.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(204);
        assertThat(offering.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(404);
        assertThat(offerRows()).isZero();
    }

    @Test
    void 삭제가_먼저_커밋되면_지원은_503이고_다시_보내면_404다() throws Exception {
        UUID eventId = newEvent();
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch portDone = pauseDeleteAfterPort(eventId, release);

        CompletableFuture<Integer> deleting = deleteAsync(eventId);
        assertThat(portDone.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<Integer> applying = applyAsync(eventId);
        awaitLockWait("INSERT INTO offers");
        assertThat(applying).isNotDone();
        release.countDown();

        assertThat(deleting.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(204);
        assertThat(applying.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(503);
        assertThat(offerRows()).isZero();
        apply(artist, eventId, FEE_ONLY).andExpect(status().isNotFound());
    }

    @Test
    void 지원이_INSERT_뒤_커밋_전이면_등록자_수정은_기다린_뒤_200이다() throws Exception {
        UUID eventId = newEvent();

        try (HeldLock applying = new HeldLock(insertSent(eventId, "ARTIST"))) {
            CompletableFuture<Integer> editing = CompletableFuture.supplyAsync(() -> {
                try {
                    return edit(eventId);
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            });
            awaitLockWait("events");
            assertThat(editing).isNotDone();
            applying.commit();

            assertThat(editing.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(200);
        }
        assertThat(offerRows()).isEqualTo(1);
    }

    @Test
    void 등록자의_수정_취소_삭제_트랜잭션은_READ_COMMITTED다() throws Exception {
        List<String> levels = new CopyOnWriteArrayList<>();
        doAnswer(invocation -> {
                    levels.add(jdbcTemplate.queryForObject("SHOW transaction_isolation", String.class));
                    return invocation.callRealMethod();
                })
                .when(eventAccess)
                .load(any(), any(), any());
        UUID edited = newEvent();
        UUID cancelled = newEvent();
        UUID deleted = newEvent();
        levels.clear();

        assertThat(edit(edited)).isEqualTo(200);
        mockMvc.perform(put("/api/v1/events/" + cancelled + "/cancellation").header("Authorization", bearer(partner)))
                .andExpect(status().isOk());
        deleteAsync(deleted).get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(levels).containsExactly("read committed", "read committed", "read committed");
    }

    @Test
    void 지원_요청이_보낸_SQL에는_행사_행의_쓰기_잠금과_UPDATE가_없다() throws Exception {
        UUID eventId = newEvent();
        String start = "offer-log-start-" + UUID.randomUUID();
        String end = "offer-log-end-" + UUID.randomUUID();
        jdbcTemplate.execute("ALTER SYSTEM SET log_statement = 'all'");
        jdbcTemplate.execute("SELECT pg_reload_conf()");
        String logged;
        try {
            awaitStatementLogging();
            jdbcTemplate.queryForObject("SELECT '" + start + "'", String.class);
            apply(artist, eventId, FEE_ONLY).andExpect(status().isCreated());
            jdbcTemplate.queryForObject("SELECT '" + end + "'", String.class);
            logged = awaitLogContaining(end);
        } finally {
            jdbcTemplate.execute("ALTER SYSTEM RESET log_statement");
            jdbcTemplate.execute("SELECT pg_reload_conf()");
        }

        String between = logged.substring(logged.indexOf(start), logged.lastIndexOf(end));
        List<String> statements = List.of(between.split("(?m)^(?=\\d{4}-\\d{2}-\\d{2} )"));
        assertThat(statements).anyMatch(statement -> statement.contains("INSERT INTO offers"));
        assertThat(statements)
                .noneMatch(statement -> statement.matches(
                        "(?is).*(\\bupdate\\s+events\\b|\\bfrom\\s+events\\b.*\\bfor\\s+(no\\s+key\\s+)?update\\b).*"));
    }

    /** 설정 다시 읽기는 비동기라, 문장이 로그에 남기 시작할 때까지 표지 문장을 보낸다. */
    private void awaitStatementLogging() throws InterruptedException {
        String probe = "offer-log-probe-" + UUID.randomUUID();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            jdbcTemplate.queryForObject("SELECT '" + probe + "'", String.class);
            Thread.sleep(100);
            if (postgres.getLogs().contains("SELECT '" + probe + "'")) {
                return;
            }
        }
        throw new AssertionError("문장 로그가 켜지지 않았다");
    }

    private String awaitLogContaining(String marker) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            String logs = postgres.getLogs();
            if (logs.contains("SELECT '" + marker + "'")) {
                return logs;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("PostgreSQL 로그에 표지가 없다: " + marker);
    }
}

package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 17 §9 "동시성"과 "탈퇴와 트리거"의 겹침. 두 연결이 실제로 같은 잠금을 다툰다. */
class PerformanceVideoLinkConcurrencyIntegrationTest extends PerformanceVideoLinkIntegrationTestBase {

    /** 다른 스레드나 연결을 기다리는 테스트의 상한(초) */
    private static final long WAIT_SECONDS = 10;

    private final ExecutorService executor = Executors.newCachedThreadPool();

    @Autowired
    DataSource dataSource;

    @Autowired
    PerformanceVideoLinkService service;

    @Autowired
    PlatformTransactionManager transactionManager;

    /** 스레드가 끝난 뒤에 부모 클래스의 정리가 돌게 한다. 안 기다리면 정리 뒤에 커밋된 행이 남을 수 있다. */
    @AfterEach
    void stopThreads() throws InterruptedException {
        executor.shutdownNow();
        executor.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    @Test
    void 아홉_개에서_동시에_추가한_두_요청은_201_하나와_LIMIT_EXCEEDED_하나이고_열_개다() throws Exception {
        insertYoutubeRows(artist, 9);

        HeldAdd first = holdAdd("https://vimeo.com/123456789");
        Future<ResultActions> second =
                executor.submit(() -> postLink(artist, body("https://vimeo.com/987654321", "둘")));
        awaitLockWait("pg_advisory_xact_lock");
        first.finish();

        second.get(WAIT_SECONDS, TimeUnit.SECONDS)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PERFORMANCE_VIDEO_LINK_LIMIT_EXCEEDED"));
        assertThat(linkRows(artist)).isEqualTo(10);
    }

    @Test
    void 같은_영상을_동시에_추가하면_201_하나와_ALREADY_EXISTS_하나다() throws Exception {
        HeldAdd first = holdAdd("https://youtu.be/dQw4w9WgXcQ");
        Future<ResultActions> second =
                executor.submit(() -> postLink(artist, body("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "둘")));
        awaitLockWait("pg_advisory_xact_lock");
        first.finish();

        second.get(WAIT_SECONDS, TimeUnit.SECONDS)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS"));
        assertThat(linkRows(artist)).isOne();
    }

    @Test
    void 먼저_시작한_트랜잭션이_나중에_저장해도_목록은_나중에_저장된_링크가_앞이다() throws Exception {
        // 연결 A가 먼저 트랜잭션을 연다(now()가 이르다). 연결 B가 추가를 커밋한 뒤 A가 같은 삽입 가드로 저장한다.
        // 등록 번호는 잠금 뒤에 매겨져 A가 더 크지만 A의 추가 시각(created_at)은 B보다 이르다.
        String earlierStartedId = UUID.randomUUID().toString();
        try (HeldLock started = new HeldLock("SELECT now()")) {
            postLink(artist, body("https://youtu.be/dQw4w9WgXcQ", "B가 먼저 저장")).andExpect(status().isCreated());

            started.execute("INSERT INTO performance_video_links (id, artist_id, platform, video_id, title, created_at)"
                    + " VALUES ('" + earlierStartedId + "', '" + artist.getId()
                    + "', 'YOUTUBE', 'AAAAAAAAA01', 'A가 나중에 저장', now())");
            started.commit();
        }

        getLinks(artist, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].id").value(earlierStartedId))
                .andExpect(jsonPath("$.items[1].title").value("B가 먼저 저장"));
    }

    @Test
    void 다른_연결이_아티스트별_잠금을_3초_넘게_쥐면_추가는_503_BUSY이고_행이_없다() throws Exception {
        try (HeldLock lock = new HeldLock(artistLock())) {
            Future<ResultActions> post =
                    executor.submit(() -> postLink(artist, body("https://youtu.be/dQw4w9WgXcQ", "축제")));
            awaitLockWait("pg_advisory_xact_lock");

            assertThat(post).as("잠금 대기 상한 안에 응답한다").succeedsWithin(Duration.ofSeconds(WAIT_SECONDS));
            assertBusy(post.get());
        }

        assertThat(linkRows(artist)).isZero();
    }

    @Test
    void 다른_연결이_users_행을_UPDATE한_채면_추가는_3초만_기다리고_503이다() throws Exception {
        try (HeldLock lock = new HeldLock("UPDATE users SET status = 'ACTIVE' WHERE id = '" + artist.getId() + "'")) {
            Future<ResultActions> post =
                    executor.submit(() -> postLink(artist, body("https://youtu.be/dQw4w9WgXcQ", "축제")));
            awaitLockWait("FOR SHARE");

            assertThat(post).as("잠금 대기 상한 안에 응답한다").succeedsWithin(Duration.ofSeconds(WAIT_SECONDS));
            assertBusy(post.get());
        }

        assertThat(linkRows(artist)).isZero();
    }

    @Test
    void 다른_연결이_지울_행을_잠근_채면_삭제는_3초만_기다리고_503이며_행이_그대로다() throws Exception {
        UUID id = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "축제");

        try (HeldLock lock = new HeldLock("SELECT 1 FROM performance_video_links WHERE id = '" + id + "' FOR UPDATE")) {
            Future<ResultActions> delete = executor.submit(() -> deleteLink(artist, id.toString()));
            awaitLockWait("DELETE FROM performance_video_links");

            assertThat(delete).as("잠금 대기 상한 안에 응답한다").succeedsWithin(Duration.ofSeconds(WAIT_SECONDS));
            assertBusy(delete.get());
        }

        assertThat(linkRows(artist)).isOne();
    }

    @Test
    void 다른_연결이_요청자의_users_행을_FOR_UPDATE로_잡으면_없는_ID_삭제도_3초만_기다리고_503이다() throws Exception {
        try (HeldLock lock = new HeldLock("SELECT 1 FROM users WHERE id = '" + artist.getId() + "' FOR UPDATE")) {
            Future<ResultActions> delete =
                    executor.submit(() -> deleteLink(artist, UUID.randomUUID().toString()));
            awaitLockWait("FOR SHARE");

            assertThat(delete).as("잠금 대기 상한 안에 응답한다").succeedsWithin(Duration.ofSeconds(WAIT_SECONDS));
            assertBusy(delete.get());
        }
    }

    @Test
    void 추가가_users를_잡은_동안_탈퇴는_기다리고_추가가_커밋된_뒤_트리거가_새_행을_지운다() throws Exception {
        HeldAdd add = holdAdd("https://youtu.be/dQw4w9WgXcQ");
        Future<Integer> withdrawal = executor.submit(
                () -> jdbcTemplate.update("UPDATE users SET status = 'WITHDRAWN' WHERE id = ?", artist.getId()));
        awaitLockWait("UPDATE users SET status");

        add.finish();
        assertThat(withdrawal.get(WAIT_SECONDS, TimeUnit.SECONDS)).isOne();

        assertThat(linkRows(artist)).isZero();
    }

    @Test
    void 탈퇴가_users를_잡은_채_먼저_커밋되면_기다리던_추가는_403이고_행이_없다() throws Exception {
        try (HeldLock withdrawal =
                new HeldLock("UPDATE users SET status = 'WITHDRAWN' WHERE id = '" + artist.getId() + "'")) {
            Future<ResultActions> post =
                    executor.submit(() -> postLink(artist, body("https://youtu.be/dQw4w9WgXcQ", "축제")));
            awaitLockWait("FOR SHARE");
            withdrawal.commit();

            post.get(WAIT_SECONDS, TimeUnit.SECONDS)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }

        assertThat(linkRows(artist)).isZero();
    }

    @Test
    void 아티스트별_잠금을_기다린_운영자_INSERT는_그_사이_잠금을_먼저_쥔_추가보다_큰_등록_번호를_받는다() throws Exception {
        try (HeldLock holder = new HeldLock(artistLock())) {
            Future<UUID> operatorInsert =
                    executor.submit(() -> insertRow(artist, "YOUTUBE", "BBBBBBBBB01", null, "기다린 운영자 INSERT"));
            awaitLockWait("INSERT INTO performance_video_links");

            UUID holderLink = UUID.randomUUID();
            holder.execute("INSERT INTO performance_video_links (id, artist_id, platform, video_id, title, created_at)"
                    + " VALUES ('" + holderLink + "', '" + artist.getId()
                    + "', 'YOUTUBE', 'AAAAAAAAA01', '먼저 쥔 추가', now())");
            holder.commit();

            UUID waited = operatorInsert.get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertThat(registrationNumber(waited))
                    .as("잠금 뒤에 매긴 번호는 먼저 커밋한 추가보다 크다")
                    .isGreaterThan(registrationNumber(holderLink));
        }
    }

    /**
     * DB 기본 격리 수준이 REPEATABLE READ여도 추가는 READ COMMITTED로 돈다(계약 17 §5.1, 18 §6.2와 같다). 삽입 가드 트리거가
     * READ COMMITTED가 아닌 트랜잭션의 추가를 거절하기 때문이다.
     */
    @Test
    void DB_기본_격리_수준이_REPEATABLE_READ여도_추가는_201이다() throws Exception {
        useDefaultIsolation(dataSource, "= 'repeatable read'");
        try {
            assertThat(jdbcTemplate.queryForObject("SHOW default_transaction_isolation", String.class))
                    .isEqualTo("repeatable read");

            postLink(artist, body("https://youtu.be/dQw4w9WgXcQ", "축제")).andExpect(status().isCreated());
        } finally {
            useDefaultIsolation(dataSource, "TO DEFAULT");
        }
        assertThat(jdbcTemplate.queryForObject("SHOW default_transaction_isolation", String.class))
                .isEqualTo("read committed");

        assertThat(linkRows(artist)).isOne();
    }

    /**
     * DB 기본 격리 수준이 REPEATABLE READ여도 삭제는 READ COMMITTED로 돈다(계약 17 §5.1). 다른 연결이 같은 링크를 지우고 커밋하기 전에
     * 삭제가 그 행을 기다리게 한다.
     */
    @Test
    void 겹친_삭제_DB_기본_격리_수준이_REPEATABLE_READ여도_다른_연결이_먼저_지우고_커밋하면_204이고_행이_없다() throws Exception {
        UUID id = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "축제");

        int status;
        useDefaultIsolation(dataSource, "= 'repeatable read'");
        try {
            assertThat(jdbcTemplate.queryForObject("SHOW default_transaction_isolation", String.class))
                    .isEqualTo("repeatable read");
            Future<Integer> removal;
            try (HeldLock holder = new HeldLock("DELETE FROM performance_video_links WHERE id = '" + id + "'")) {
                removal = executor.submit(() -> deleteLink(artist, id.toString())
                        .andReturn()
                        .getResponse()
                        .getStatus());
                awaitLockWait("DELETE FROM performance_video_links");
                holder.commit();
            }
            status = removal.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } finally {
            useDefaultIsolation(dataSource, "TO DEFAULT");
        }
        assertThat(jdbcTemplate.queryForObject("SHOW default_transaction_isolation", String.class))
                .isEqualTo("read committed");

        assertThat(status).isEqualTo(204);
        assertThat(linkRows(artist)).isZero();
    }

    private long registrationNumber(UUID link) {
        return jdbcTemplate.queryForObject("SELECT seq FROM performance_video_links WHERE id = ?", Long.class, link);
    }

    private static void assertBusy(ResultActions result) throws Exception {
        result.andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PERFORMANCE_VIDEO_LINK_BUSY"))
                .andExpect(header().doesNotExist("Retry-After"));
    }

    /** 이 아티스트의 아티스트별 잠금을 잡는 문장. 앱과 삽입 가드 트리거가 같은 키를 쓴다. */
    private String artistLock() {
        return "SELECT pg_advisory_xact_lock(hashtextextended('performance_video_links:' || '" + artist.getId()
                + "', 0))";
    }

    /** 추가 트랜잭션을 열어 두고 커밋하지 않는다. 같은 서비스 메서드라 users 행 잠금과 아티스트별 잠금도 실제와 같다. */
    private HeldAdd holdAdd(String url) throws Exception {
        CountDownLatch added = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> transaction =
                CompletableFuture.runAsync(() -> new TransactionTemplate(transactionManager)
                        .executeWithoutResult(status -> {
                            service.add(artist.getId(), new PerformanceVideoLinkRequest(url, "먼저"));
                            added.countDown();
                            if (!awaitRelease(release)) {
                                // 정상 해제가 아니면 커밋하지 않는다. 실패한 테스트가 행을 남기지 않게 한다
                                status.setRollbackOnly();
                            }
                        }));
        assertThat(added.await(WAIT_SECONDS, TimeUnit.SECONDS)).as("추가가 실행됐다").isTrue();
        return new HeldAdd(transaction, release);
    }

    private record HeldAdd(CompletableFuture<Void> transaction, CountDownLatch release) {

        void finish() throws Exception {
            release.countDown();
            transaction.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }
    }

    private static boolean awaitRelease(CountDownLatch latch) {
        try {
            return latch.await(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** 다른 연결이 잠금을 쥔 채 커밋하지 않는다. {@link #commit()}은 커밋, {@link #close()}는 롤백해서 잠금을 푼다. */
    private final class HeldLock implements AutoCloseable {

        private final Connection connection;

        HeldLock(String... statements) throws SQLException {
            connection = dataSource.getConnection();
            try {
                connection.setAutoCommit(false);
                try (Statement statement = connection.createStatement()) {
                    for (String sql : statements) {
                        statement.execute(sql);
                    }
                }
            } catch (SQLException | RuntimeException exception) {
                connection.close();
                throw exception;
            }
        }

        void execute(String sql) throws SQLException {
            try (Statement statement = connection.createStatement()) {
                statement.execute(sql);
            }
        }

        void commit() throws SQLException {
            connection.commit();
        }

        @Override
        public void close() throws SQLException {
            try {
                connection.rollback();
            } finally {
                connection.close();
            }
        }
    }

    /** 이 문장 조각을 가진 연결이 잠금을 기다리는 상태가 될 때까지 기다린다. 잠깐 자는 것으로 순서를 가정하지 않는다. */
    private void awaitLockWait(String queryFragment) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            Long waiting = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query LIKE ?",
                    Long.class,
                    "%" + queryFragment + "%");
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("잠금을 기다리는 문장이 없다: " + queryFragment);
    }
}

package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * main의 {@code withdraw_account()}(V36, NSU-167)가 공연 영상 링크, 신고 처리 기록, 지운 링크 기록을 파기한다(17 §5.3, ADR external_links/01 7번·15번).
 * 이 PR의 파기 장치는 {@code users.status} 전환에 거는 트리거이고, {@code withdraw_account()}는 링크를 따로 부르지 않는다.
 */
class PerformanceVideoLinkWithdrawAccountIntegrationTest extends PerformanceVideoLinkIntegrationTestBase {

    private static final String OTHER_VIDEO_ID = "AAAAAAAAA02";
    private static final String THIRD_VIDEO_ID = "AAAAAAAAA03";

    private static final long WAIT_SECONDS = 10;
    private static final Path RUNBOOK = Path.of("../docs/runbook/account_withdrawal.md");

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    DataSource dataSource;

    @Autowired
    PerformanceVideoLinkService service;

    private final ExecutorService executor = Executors.newCachedThreadPool();

    /** 스레드가 끝난 뒤에 부모 클래스의 정리가 돌게 한다. */
    @AfterEach
    void stopThreads() throws InterruptedException {
        executor.shutdownNow();
        executor.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    @Test
    void 탈퇴하면_그_아티스트의_링크와_신고_처리_기록과_지운_링크_기록이_모두_0이고_다른_행은_남는다() {
        User other = newUser(UserRole.ARTIST, "withdraw-other@example.com");
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "내 영상 하나");
        insertRow(artist, "YOUTUBE", OTHER_VIDEO_ID, null, "내 영상 둘");
        insertRow(other, "YOUTUBE", YOUTUBE_ID, null, "남의 영상");
        deleteRowDirectly(insertRow(artist, "YOUTUBE", THIRD_VIDEO_ID, null, "이미 지운 영상"));
        deleteRowDirectly(insertRow(other, "YOUTUBE", THIRD_VIDEO_ID, null, "남이 지운 영상"));
        insertTakedown(artist, "YOUTUBE", YOUTUBE_ID);
        insertTakedown(other, "YOUTUBE", OTHER_VIDEO_ID);
        insertTakedown(null, "YOUTUBE", THIRD_VIDEO_ID);

        String result = withdraw(artist);

        assertThat(result).isEqualTo("WITHDRAWN");
        assertThat(linkRows(artist)).as("탈퇴한 아티스트의 링크").isZero();
        assertThat(takedownRows(artist)).as("탈퇴한 아티스트를 대상으로 한 신고 처리 기록").isZero();
        assertThat(deletionRows(artist))
                .as("탈퇴한 아티스트의 지운 링크 기록(링크 삭제로 새로 생긴 것 포함)")
                .isZero();
        assertThat(linkRows(other)).as("다른 아티스트의 링크").isOne();
        assertThat(takedownRows(other)).as("다른 아티스트를 대상으로 한 신고 처리 기록").isOne();
        assertThat(deletionRows(other)).as("다른 아티스트의 지운 링크 기록").isOne();
        assertThat(untargetedTakedownRows()).as("대상을 비운 신고 처리 기록").isOne();
    }

    /** 상태만 바꾼 계정(백업 복원, 운영자 SQL)은 V41 트리거가 돌지 않았으므로 withdraw_account()가 세 표의 잔여물을 치운다(ADR 01 7번). */
    @Test
    void 트리거를_거치지_않고_상태만_WITHDRAWN이_된_계정은_withdraw_account가_세_표의_잔여물을_지우고_다시_불러도_오류가_없다() {
        User other = newUser(UserRole.ARTIST, "withdraw-leftover-other@example.com");
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "내 영상");
        insertRow(other, "YOUTUBE", YOUTUBE_ID, null, "남의 영상");
        insertExpiredRecord(artist, 10);
        insertExpiredRecord(other, 10);
        insertTakedown(artist, "YOUTUBE", YOUTUBE_ID);
        insertTakedown(other, "YOUTUBE", OTHER_VIDEO_ID);
        insertTakedown(null, "YOUTUBE", THIRD_VIDEO_ID);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbcTemplate.execute("SET LOCAL session_replication_role = replica");
            jdbcTemplate.update("UPDATE users SET status = 'WITHDRAWN' WHERE id = ?", artist.getId());
        });
        assertThat(linkRows(artist)).as("트리거가 돌지 않아 남은 링크").isOne();

        assertThat(withdraw(artist)).isEqualTo("ALREADY_WITHDRAWN");

        assertThat(linkRows(artist)).as("탈퇴한 아티스트의 링크").isZero();
        assertThat(takedownRows(artist)).as("탈퇴한 아티스트를 대상으로 한 신고 처리 기록").isZero();
        assertThat(deletionRows(artist)).as("탈퇴한 아티스트의 지운 링크 기록").isZero();
        assertThat(linkRows(other)).as("다른 아티스트의 링크").isOne();
        assertThat(takedownRows(other)).as("다른 아티스트를 대상으로 한 신고 처리 기록").isOne();
        assertThat(deletionRows(other)).as("다른 아티스트의 지운 링크 기록").isOne();
        assertThat(untargetedTakedownRows()).as("대상을 비운 신고 처리 기록").isOne();
        assertThat(withdraw(artist)).as("두 번째 호출").isEqualTo("ALREADY_WITHDRAWN");
    }

    @Test
    void 탈퇴_트랜잭션이_링크를_지워_생긴_기록은_같은_트랜잭션에서_지워지고_커밋_때_만료_정리와_커밋_검사가_돌아도_커밋된다() {
        User other = newUser(UserRole.ARTIST, "withdraw-expired-other@example.com");
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "내 영상");
        UUID ownExpired = insertExpiredRecord(artist, 40);
        UUID othersExpired = insertExpiredRecord(other, 40);
        UUID othersRecent = insertExpiredRecord(other, 10);

        String result = withdraw(artist);

        assertThat(result).as("커밋 때 지연 트리거가 돌아도 커밋된다").isEqualTo("WITHDRAWN");
        assertThat(deletionRows(artist)).as("탈퇴한 아티스트의 기록").isZero();
        assertThat(recordRows(ownExpired)).as("탈퇴한 아티스트의 만료 기록").isZero();
        assertThat(recordRows(othersExpired)).as("다른 아티스트의 만료 기록(커밋 뒤 정리)").isZero();
        assertThat(recordRows(othersRecent)).as("다른 아티스트의 35일 안 기록").isOne();
    }

    /** 탈퇴가 링크 여럿을 지워 기록이 여러 줄 생겨도 만료 기록 정리는 트랜잭션당 한 번이라 100개까지다(ADR 01 15번 "경계"). */
    @Test
    void 링크가_여럿인_아티스트의_탈퇴는_다른_아티스트의_만료_기록을_100개까지만_지우고_성공한다() {
        User other = newUser(UserRole.ARTIST, "withdraw-cleanup-other@example.com");
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "내 영상 하나");
        insertRow(artist, "YOUTUBE", OTHER_VIDEO_ID, null, "내 영상 둘");
        insertExpiredRecords(other, 150);

        String result = withdraw(artist);

        assertThat(result).isEqualTo("WITHDRAWN");
        assertThat(deletionRows(artist)).as("탈퇴한 아티스트의 기록").isZero();
        assertThat(expiredRecords()).as("한 트랜잭션이 지우고 남은 만료 기록").isEqualTo(50);
    }

    private void insertExpiredRecords(User owner, int count) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbcTemplate.execute("SET LOCAL session_replication_role = replica");
            jdbcTemplate.update(
                    "INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at)"
                            + " SELECT gen_random_uuid(), ?, now() - interval '40 days' - n * interval '1 second'"
                            + " FROM generate_series(1, ?) AS n",
                    owner.getId(),
                    count);
        });
    }

    private long expiredRecords() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM performance_video_link_deletions WHERE deleted_at < now() - interval '35 days'",
                Long.class);
    }

    /** 정리 트리거가 이 삽입에서 돌지 않게, 트리거를 끈 트랜잭션에서 {@code daysAgo}일 전 기록을 넣는다. */
    private UUID insertExpiredRecord(User owner, int daysAgo) {
        UUID id = UUID.randomUUID();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbcTemplate.execute("SET LOCAL session_replication_role = replica");
            jdbcTemplate.update("""
                    INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at)
                    VALUES (?, ?, now() - ? * interval '1 day')""", id, owner.getId(), daysAgo);
        });
        return id;
    }

    private long recordRows(UUID id) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM performance_video_link_deletions WHERE id = ?", Long.class, id);
    }

    @Test
    void 링크가_남은_두_아티스트가_엇갈려_withdraw_account로_동시에_탈퇴해도_교착_없이_둘_다_커밋되고_기록이_모두_지워진다() throws Exception {
        User other = newUser(UserRole.ARTIST, "withdraw-crossing-other@example.com");
        UUID firstLink = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "내 영상 하나");
        insertRow(artist, "YOUTUBE", OTHER_VIDEO_ID, null, "내 영상 둘");
        insertRow(other, "YOUTUBE", YOUTUBE_ID, null, "남의 영상");
        insertMixedExpiredRecords(artist, other, 240);
        List<String> failures = new CopyOnWriteArrayList<>();

        try (Connection first = dataSource.getConnection();
                Statement firstStatement = first.createStatement()) {
            first.setAutoCommit(false);
            firstStatement.execute("SET LOCAL lock_timeout = '8s'");
            firstStatement.executeUpdate("DELETE FROM performance_video_links WHERE id = '" + firstLink + "'");
            Future<?> second = executor.submit(() -> withdrawInOwnTransaction(other, failures));
            awaitLockWaitOrDone("withdraw_account", second);

            try (ResultSet result = firstStatement.executeQuery("SELECT withdraw_account('" + artist.getId() + "')")) {
                result.next();
                assertThat(result.getString(1)).isEqualTo("WITHDRAWN");
                first.commit();
            } catch (SQLException e) {
                failures.add("첫 연결 " + e.getSQLState());
                first.rollback();
            }
            second.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }

        assertThat(failures).as("교착이나 잠금 시간 초과로 실패한 연결").isEmpty();
        assertThat(userStatus(artist)).isEqualTo("WITHDRAWN");
        assertThat(userStatus(other)).isEqualTo("WITHDRAWN");
        assertThat(linkRows(artist) + linkRows(other)).as("두 아티스트의 링크").isZero();
        assertThat(deletionRows(artist) + deletionRows(other)).as("두 아티스트의 기록").isZero();
    }

    private void withdrawInOwnTransaction(User user, List<String> failures) {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            try {
                statement.execute("SET LOCAL lock_timeout = '8s'");
                statement.execute("SELECT withdraw_account('" + user.getId() + "')");
                connection.commit();
            } catch (SQLException e) {
                failures.add("둘째 연결 " + e.getSQLState());
                connection.rollback();
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 두 아티스트의 만료 기록이 번갈아 섞이게 {@code count}개를 넣는다. 정리 한 번이 지우는 100개를 넘긴다. */
    private void insertMixedExpiredRecords(User one, User two, int count) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbcTemplate.execute("SET LOCAL session_replication_role = replica");
            jdbcTemplate.update("""
                    INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at)
                    SELECT gen_random_uuid(), CASE WHEN n % 2 = 0 THEN CAST(? AS uuid) ELSE CAST(? AS uuid) END,
                           now() - interval '40 days' - n * interval '1 second'
                    FROM generate_series(1, ?) AS n""", one.getId(), two.getId(), count);
        });
    }

    private String userStatus(User user) {
        return jdbcTemplate.queryForObject("SELECT status FROM users WHERE id = ?", String.class, user.getId());
    }

    @Test
    void withdraw_account가_users_행을_잡은_동안_API_링크_추가는_기다렸다가_403이고_행이_남지_않는다() throws Exception {
        try (Connection withdrawal = dataSource.getConnection();
                Statement statement = withdrawal.createStatement()) {
            withdrawal.setAutoCommit(false);
            statement.execute("SELECT withdraw_account('" + artist.getId() + "')");
            Future<ResultActions> post =
                    executor.submit(() -> postLink(artist, body("https://youtu.be/dQw4w9WgXcQ", "축제")));
            awaitLockWaitOrDone("FOR SHARE", post);
            assertThat(post.isDone()).as("탈퇴가 커밋되기 전에는 추가가 끝나지 않는다").isFalse();
            withdrawal.commit();

            post.get(WAIT_SECONDS, TimeUnit.SECONDS)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }

        assertThat(linkRows(artist)).isZero();
    }

    @Test
    void API_링크_추가가_먼저_커밋되면_withdraw_account가_그_행을_지운다() throws Exception {
        CountDownLatch added = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> addTransaction = CompletableFuture.runAsync(() -> new TransactionTemplate(
                        transactionManager)
                .executeWithoutResult(status -> {
                    service.add(artist.getId(), new PerformanceVideoLinkRequest("https://youtu.be/dQw4w9WgXcQ", "먼저"));
                    added.countDown();
                    if (!awaitRelease(release)) {
                        status.setRollbackOnly();
                    }
                }));
        assertThat(added.await(WAIT_SECONDS, TimeUnit.SECONDS)).as("추가가 실행됐다").isTrue();
        Future<String> withdrawal = executor.submit(() -> withdraw(artist));
        awaitLockWaitOrDone("withdraw_account", withdrawal);
        assertThat(withdrawal.isDone()).as("추가가 커밋되기 전에는 탈퇴가 끝나지 않는다").isFalse();

        release.countDown();
        addTransaction.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(withdrawal.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo("WITHDRAWN");
        assertThat(linkRows(artist)).as("추가가 커밋한 행").isZero();
        assertThat(deletionRows(artist)).isZero();
    }

    private static boolean awaitRelease(CountDownLatch latch) {
        try {
            return latch.await(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @Test
    void 상태만_WITHDRAWN으로_바꾼_계정도_트리거가_돌아_남는_행이_없고_withdraw_account는_ALREADY_WITHDRAWN이다() {
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "내 영상");
        deleteRowDirectly(insertRow(artist, "YOUTUBE", OTHER_VIDEO_ID, null, "지운 영상"));
        insertTakedown(artist, "YOUTUBE", THIRD_VIDEO_ID);

        changeStatus(artist, "WITHDRAWN");

        assertThat(linkRows(artist)).as("상태만 바꿨을 때 링크").isZero();
        assertThat(takedownRows(artist)).as("상태만 바꿨을 때 신고 처리 기록").isZero();
        assertThat(deletionRows(artist)).as("상태만 바꿨을 때 지운 링크 기록").isZero();
        assertThat(withdraw(artist)).isEqualTo("ALREADY_WITHDRAWN");
        assertThat(withdraw(artist)).as("한 번 더 불러도 오류 없이").isEqualTo("ALREADY_WITHDRAWN");
        assertThat(linkRows(artist) + takedownRows(artist) + deletionRows(artist))
                .isZero();
    }

    @Test
    void 탈퇴_runbook_확인_조회는_세_표를_세고_탈퇴_뒤에는_0이다() throws Exception {
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "내 영상");
        deleteRowDirectly(insertRow(artist, "YOUTUBE", OTHER_VIDEO_ID, null, "지운 영상"));
        insertTakedown(artist, "YOUTUBE", THIRD_VIDEO_ID);
        List<String> items = List.of(
                "performance_video_links", "performance_video_link_takedowns", "performance_video_link_deletions");
        assertThat(confirmRemaining(artist, items)).as("탈퇴 전 확인 조회").containsExactly(1L, 1L, 1L);

        withdraw(artist);

        assertThat(confirmRemaining(artist, items)).as("탈퇴 뒤 확인 조회").containsExactly(0L, 0L, 0L);
    }

    /** runbook의 "확인" 절 첫 SQL 블록을 읽어 psql 변수만 값으로 바꿔 돌리고, 요청한 항목의 remaining을 그 순서로 돌려준다. */
    private List<Long> confirmRemaining(User user, List<String> items) throws IOException {
        Matcher matcher = Pattern.compile("(?s)\n## 확인\n.*?```sql\n(.*?)```").matcher(Files.readString(RUNBOOK));
        assertThat(matcher.find()).as("runbook의 '확인' 절").isTrue();
        String sql = matcher.group(1)
                .replaceAll("(?m)^\\\\.*\n", "")
                .replace(":'user_id'", "'" + user.getId() + "'")
                .replace(";", "");
        Map<String, Long> remaining = new HashMap<>();
        for (Map<String, Object> row : jdbcTemplate.queryForList(sql)) {
            remaining.put((String) row.get("item"), ((Number) row.get("remaining")).longValue());
        }
        return items.stream().map(item -> remaining.get(item)).toList();
    }

    private String withdraw(User user) {
        return jdbcTemplate.queryForObject("SELECT withdraw_account(?)", String.class, user.getId());
    }

    /** 운영자 SQL처럼 앱을 거치지 않고 한 행을 지운다. 지운 링크 기록은 트리거가 남긴다. */
    private void deleteRowDirectly(UUID linkId) {
        jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", linkId);
    }

    /** 대상 아티스트가 없으면 그 영상의 모든 아티스트를 대상으로 한 기록이다. */
    private void insertTakedown(User target, String platform, String videoId) {
        jdbcTemplate.update("""
                INSERT INTO performance_video_link_takedowns (id, platform, video_id, artist_id, recorded_at)
                VALUES (?, ?, ?, ?, now())""", UUID.randomUUID(), platform, videoId, target == null ? null : target.getId());
    }

    private long takedownRows(User target) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM performance_video_link_takedowns WHERE artist_id = ?",
                Long.class,
                target.getId());
    }

    private long untargetedTakedownRows() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM performance_video_link_takedowns WHERE artist_id IS NULL", Long.class);
    }

    private long deletionRows(User owner) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM performance_video_link_deletions WHERE artist_id = ?", Long.class, owner.getId());
    }
}

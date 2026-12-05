package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** 곡 쓰기 허가는 `MusicTransactions.write`가 트랜잭션 동안만 잡는다(ADR music_upload/07). */
@TestPropertySource(properties = {"music.storage.enabled=false", "music.write-permits=1", "music.write-wait=PT1S"})
class MusicWritePermitIntegrationTest extends EventIntegrationTestBase {

    @Autowired
    private MusicTransactions transactions;

    @Autowired
    private DataSource dataSource;

    private final ExecutorService threads = Executors.newCachedThreadPool();

    @AfterEach
    void stopThreads() throws InterruptedException {
        threads.shutdownNow();
        assertThat(threads.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void 첫_쓰기가_도는_동안_둘째_쓰기는_연결을_빌리지_않고_허가를_기다리다_503이다() throws Exception {
        HikariPoolMXBean pool = pool();
        int activeBefore = pool.getActiveConnections();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            Future<String> first = threads.submit(() -> write(scope -> {
                entered.countDown();
                await(release);
                return "first";
            }));
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            AtomicBoolean isSecondRun = new AtomicBoolean();
            Future<String> second = threads.submit(() -> write(scope -> {
                isSecondRun.set(true);
                return "second";
            }));
            // 연결을 먼저 빌리고 허가를 기다리는 구현이면 대기 중(마감 1초)에 늘어난다
            Thread.sleep(300);
            assertThat(pool.getActiveConnections()).isEqualTo(activeBefore + 1);

            assertThatThrownBy(() -> second.get(10, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .cause()
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MUSIC_UPLOAD_UNAVAILABLE));
            assertThat(isSecondRun).isFalse();

            release.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo("first");
        } finally {
            release.countDown();
        }
    }

    private <T> T write(Function<MusicTransactions.Scope, T> body) {
        return transactions.write(Deadline.in(Duration.ofSeconds(1)), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, body);
    }

    private HikariPoolMXBean pool() throws SQLException {
        return dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("대기가 중단됐다", e);
        }
    }
}

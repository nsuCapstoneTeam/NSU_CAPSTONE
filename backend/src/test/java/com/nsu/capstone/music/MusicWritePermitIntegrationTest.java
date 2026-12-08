package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.test.context.TestPropertySource;

/** 곡 쓰기 허가는 `MusicTransactions.write`가 트랜잭션 동안만 잡는다(ADR music_upload/07). */
@Import(MusicWritePermitIntegrationTest.ConnectionCloseHolding.class)
@TestPropertySource(properties = {"music.storage.enabled=false", "music.write-permits=1", "music.write-wait=PT1S"})
class MusicWritePermitIntegrationTest extends EventIntegrationTestBase {

    @Autowired
    private MusicTransactions transactions;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private CloseGate closeGate;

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

            assertWriteWaitsForPermitWithoutConnection(pool, activeBefore + 1);

            release.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo("first");
        } finally {
            release.countDown();
        }
    }

    @Test
    void 첫_쓰기가_연결을_돌려주기_전에는_둘째_쓰기가_허가를_받지_못한다() throws Exception {
        HikariPoolMXBean pool = pool();
        int activeBefore = pool.getActiveConnections();
        try {
            Future<String> first = threads.submit(() -> write(scope -> {
                closeGate.holdNextCloseOnThisThread();
                return "first";
            }));
            assertThat(closeGate.closing.await(10, TimeUnit.SECONDS)).isTrue();

            assertWriteWaitsForPermitWithoutConnection(pool, activeBefore + 1);

            closeGate.release.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo("first");
        } finally {
            closeGate.release.countDown();
        }
    }

    /** 허가가 하나뿐일 때 다른 쓰기가 연결을 더 빌리지 않고 기다리다 마감 뒤 503인지 본다. */
    private void assertWriteWaitsForPermitWithoutConnection(HikariPoolMXBean pool, int activeConnections)
            throws InterruptedException {
        AtomicBoolean isRun = new AtomicBoolean();
        Future<String> waiting = threads.submit(() -> write(scope -> {
            isRun.set(true);
            return "waiting";
        }));
        // 연결을 먼저 빌리고 허가를 기다리는 구현이면 대기 중(마감 1초)에 늘어난다
        Thread.sleep(300);
        assertThat(pool.getActiveConnections()).isEqualTo(activeConnections);

        assertThatThrownBy(() -> waiting.get(10, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MUSIC_UPLOAD_UNAVAILABLE));
        assertThat(isRun).isFalse();
        assertThat(pool.getActiveConnections()).isEqualTo(activeConnections);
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

    @TestConfiguration(proxyBeanMethods = false)
    static class ConnectionCloseHolding {

        @Bean
        static CloseGate closeGate() {
            return new CloseGate();
        }
    }

    /**
     * 켠 스레드의 다음 JDBC 연결 `close()`(Hikari에 돌려주는 호출)를 풀어 줄 때까지 멈춘다. 연결 반납 자체를 멈추므로 트랜잭션 동기화 콜백의 순서와
     * 상관없이, 반납 전에 허가를 놓는 구현이 드러난다.
     */
    static class CloseGate implements BeanPostProcessor {

        final CountDownLatch closing = new CountDownLatch(1);

        final CountDownLatch release = new CountDownLatch(1);

        private final AtomicReference<Thread> holder = new AtomicReference<>();

        void holdNextCloseOnThisThread() {
            holder.set(Thread.currentThread());
        }

        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
            if (!(bean instanceof HikariDataSource pool)) {
                return bean;
            }
            return new DelegatingDataSource(pool) {
                @Override
                public Connection getConnection() throws SQLException {
                    return holdingClose(super.getConnection());
                }
            };
        }

        private Connection holdingClose(Connection connection) {
            return (Connection) Proxy.newProxyInstance(
                    Connection.class.getClassLoader(), new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                        if (method.getName().equals("close") && holder.compareAndSet(Thread.currentThread(), null)) {
                            closing.countDown();
                            await(release);
                        }
                        try {
                            return method.invoke(connection, args);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
        }
    }
}

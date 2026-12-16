package com.nsu.capstone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.identity.security.CapturedLogs;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** 포트 확인의 거절 동작을 Docker 없이 본다(ADR test_infrastructure/00 테스트 기준 1). */
class PortCheckedContainersTest {

    @ParameterizedTest
    @EnumSource(FakeTcpServer.Reply.class)
    @Timeout(15)
    void Postgres_확인은_Postgres가_아닌_서버를_거절한다(FakeTcpServer.Reply reply) throws IOException {
        try (FakeTcpServer server = FakeTcpServer.start(reply)) {
            assertThatThrownBy(() -> PortCheckedContainers.checkPostgres(
                            "127.0.0.1",
                            server.port(),
                            "test",
                            "test",
                            "test",
                            () -> "1234",
                            PortCheckedContainers.DEADLINE))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(String.valueOf(server.port()));
            assertThat(server.acceptedCount()).isPositive();
        }
    }

    @Test
    @Timeout(15)
    void 컨테이너_안의_조회가_돌아오지_않으면_마감_시간_뒤에_실패한다() throws IOException {
        CountDownLatch neverReleased = new CountDownLatch(1);
        Callable<String> hanging = () -> {
            neverReleased.await();
            return "abcd";
        };
        try (FakeTcpServer server = FakeTcpServer.start(FakeTcpServer.Reply.CLOSE)) {
            assertThatThrownBy(() -> PortCheckedContainers.checkRedis(
                            "127.0.0.1", server.port(), hanging, Duration.ofSeconds(1)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(String.valueOf(server.port()))
                    .hasCauseInstanceOf(org.rnorth.ducttape.TimeoutException.class);
            assertThatThrownBy(() -> PortCheckedContainers.checkPostgres(
                            "127.0.0.1", server.port(), "test", "test", "test", hanging, Duration.ofSeconds(1)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasCauseInstanceOf(org.rnorth.ducttape.TimeoutException.class);
        } finally {
            neverReleased.countDown();
        }
    }

    @Test
    @Timeout(15)
    void 거절하면_서비스와_주소와_원인을_담은_WARN_한_줄을_남긴다() throws IOException {
        try (FakeTcpServer server = FakeTcpServer.start(FakeTcpServer.Reply.CLOSE);
                CapturedLogs logs = CapturedLogs.of(PortCheckedContainers.class)) {
            assertThatThrownBy(() -> PortCheckedContainers.checkRedis(
                            "127.0.0.1", server.port(), () -> "abcd", PortCheckedContainers.DEADLINE))
                    .isInstanceOf(IllegalStateException.class);

            assertThat(logs.linesStartingWith("테스트 컨테이너 포트 확인 실패"))
                    .singleElement()
                    .asString()
                    .startsWith("WARN ")
                    .contains("Redis", "127.0.0.1:" + server.port(), "RedisConnectionException")
                    .contains("이 포트에서 이 컨테이너가 아닌 곳이 답했을 수 있다");
        }
    }

    @ParameterizedTest
    @EnumSource(FakeTcpServer.Reply.class)
    @Timeout(15)
    void Redis_확인은_Redis가_아닌_서버를_거절한다(FakeTcpServer.Reply reply) throws IOException {
        try (FakeTcpServer server = FakeTcpServer.start(reply)) {
            assertThatThrownBy(() -> PortCheckedContainers.checkRedis(
                            "127.0.0.1", server.port(), () -> "abcd", PortCheckedContainers.DEADLINE))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(String.valueOf(server.port()));
            assertThat(server.acceptedCount()).isPositive();
        }
    }
}

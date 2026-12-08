package com.nsu.capstone;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import com.nsu.capstone.identity.security.CapturedLogs;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Docker Desktop이 *:P로 연 컨테이너 포트를 먼저 듣던 127.0.0.1:P가 가로채는 상황을 재현한다(ADR test_infrastructure/00 테스트 기준
 * 3, NSU-204). macOS의 바인드 허용 동작에 기대므로 macOS에서만 돈다.
 */
@EnabledOnOs(OS.MAC)
class PortShadowReproductionTest {

    @Test
    void Postgres의_첫_포트가_가로채이면_새_포트로_다시_떠서_연결된다() throws IOException, SQLException {
        DockerImageName image =
                DockerImageName.parse("pgvector/pgvector:0.8.6-pg18").asCompatibleSubstituteFor("postgres");
        try (FakeTcpServer shadow = FakeTcpServer.start(FakeTcpServer.Reply.HTTP_400);
                CapturedLogs logs = CapturedLogs.of(PortCheckedContainers.class);
                PostgreSQLContainer postgres = PortCheckedContainers.postgres(image)) {
            pinFirstAttempt(postgres, 5432, shadow.port());

            postgres.start();

            try (Connection connection = DriverManager.getConnection(
                            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                    Statement statement = connection.createStatement();
                    ResultSet result = statement.executeQuery("SELECT 1")) {
                assertThat(result.next()).isTrue();
            }
            assertShadowWasDetected(shadow, postgres.getMappedPort(5432), logs);
            assertThat(postgres.getHost()).isEqualTo("127.0.0.1");
            assertThat(postgres.getJdbcUrl()).startsWith("jdbc:postgresql://127.0.0.1:");
        }
    }

    @Test
    void Redis의_첫_포트가_가로채이면_새_포트로_다시_떠서_연결된다() throws IOException {
        try (FakeTcpServer shadow = FakeTcpServer.start(FakeTcpServer.Reply.HTTP_400);
                CapturedLogs logs = CapturedLogs.of(PortCheckedContainers.class);
                GenericContainer<?> redis = PortCheckedContainers.redis(DockerImageName.parse("redis:8.10.2"))) {
            pinFirstAttempt(redis, 6379, shadow.port());

            redis.start();

            RedisClient client = RedisClient.create(RedisURI.builder()
                    .withHost(redis.getHost())
                    .withPort(redis.getMappedPort(6379))
                    .withTimeout(Duration.ofSeconds(5))
                    .build());
            try (StatefulRedisConnection<String, String> connection = client.connect()) {
                assertThat(connection.sync().ping()).isEqualTo("PONG");
            } finally {
                client.shutdown();
            }
            assertShadowWasDetected(shadow, redis.getMappedPort(6379), logs);
            assertThat(redis.getHost()).isEqualTo("127.0.0.1");
        }
    }

    private static void pinFirstAttempt(GenericContainer<?> container, int containerPort, int hostPort) {
        AtomicBoolean first = new AtomicBoolean(true);
        container.withCreateContainerCmdModifier(command -> {
            if (first.getAndSet(false)) {
                command.getHostConfig()
                        .withPortBindings(
                                new PortBinding(Ports.Binding.bindPort(hostPort), new ExposedPort(containerPort)));
            }
        });
    }

    /** 가짜 서버가 연결을 받았고 로그에 그 포트가 남았는지까지 본다. 없으면 다른 이유의 재시도로도 통과한다. */
    private static void assertShadowWasDetected(FakeTcpServer shadow, int mappedPort, CapturedLogs logs) {
        assertThat(mappedPort).isNotEqualTo(shadow.port());
        assertThat(shadow.acceptedCount()).isPositive();
        assertThat(logs.linesStartingWith("테스트 컨테이너 포트 확인 실패"))
                .anySatisfy(line -> assertThat(line).contains(":" + shadow.port()));
    }
}

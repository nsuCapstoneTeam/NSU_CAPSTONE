package com.nsu.capstone;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.Properties;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.rnorth.ducttape.timeouts.Timeouts;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** 매핑 포트에서 그 컨테이너가 답하는지 확인하는 Postgres·Redis 테스트 컨테이너(docs/adr/test_infrastructure/00). */
@Slf4j
public final class PortCheckedContainers {

    private static final String SYSTEM_IDENTIFIER_QUERY = "SELECT system_identifier FROM pg_control_system()";

    private static final int REDIS_PORT = 6379;

    private static final int STARTUP_ATTEMPTS = 3;

    private static final Duration DEADLINE = Duration.ofSeconds(20);

    private PortCheckedContainers() {}

    public static PostgreSQLContainer postgres(DockerImageName image) {
        return new CheckedPostgres(image).withStartupAttempts(STARTUP_ATTEMPTS);
    }

    public static GenericContainer<?> redis(DockerImageName image) {
        return new CheckedRedis(image).withExposedPorts(REDIS_PORT).withStartupAttempts(STARTUP_ATTEMPTS);
    }

    /** `localhost`를 남기면 JVM마다 `::1`로 풀 수 있어, 확인한 주소와 테스트가 접속하는 주소가 갈릴 수 있다. */
    private static String numericLoopback(String host) {
        return "localhost".equals(host) ? "127.0.0.1" : host;
    }

    private static final class CheckedPostgres extends PostgreSQLContainer {

        private CheckedPostgres(DockerImageName image) {
            super(image);
        }

        @Override
        public String getHost() {
            return numericLoopback(super.getHost());
        }

        @Override
        protected void waitUntilContainerStarted() {
            super.waitUntilContainerStarted();
            checkPostgres(
                    getHost(),
                    getMappedPort(POSTGRESQL_PORT),
                    getDatabaseName(),
                    getUsername(),
                    getPassword(),
                    () -> postgresIdentityInContainer(this),
                    DEADLINE);
        }
    }

    private static final class CheckedRedis extends GenericContainer<CheckedRedis> {

        private CheckedRedis(DockerImageName image) {
            super(image);
        }

        @Override
        public String getHost() {
            return numericLoopback(super.getHost());
        }

        @Override
        protected void waitUntilContainerStarted() {
            super.waitUntilContainerStarted();
            checkRedis(getHost(), getMappedPort(REDIS_PORT), () -> redisIdentityInContainer(this), DEADLINE);
        }
    }

    static String postgresIdentityInContainer(PostgreSQLContainer postgres) throws IOException, InterruptedException {
        return inContainer(
                postgres,
                "psql",
                "-U",
                postgres.getUsername(),
                "-d",
                postgres.getDatabaseName(),
                "-tAc",
                SYSTEM_IDENTIFIER_QUERY);
    }

    static String redisIdentityInContainer(GenericContainer<?> redis) throws IOException, InterruptedException {
        return runId(inContainer(redis, "redis-cli", "INFO", "server"));
    }

    private static String inContainer(GenericContainer<?> container, String... command)
            throws IOException, InterruptedException {
        ExecResult result = container.execInContainer(command);
        if (result.getExitCode() != 0) {
            throw new IllegalStateException("컨테이너 안의 식별값 조회가 실패했다: " + result.getStderr());
        }
        return result.getStdout().strip();
    }

    private static String runId(String serverInfo) {
        return serverInfo
                .lines()
                .filter(line -> line.startsWith("run_id:"))
                .map(String::strip)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("INFO server 응답에 run_id가 없다"));
    }

    static void checkRedis(String host, int port, Callable<String> inContainerIdentity, Duration deadline) {
        check("Redis", host, port, inContainerIdentity, () -> redisRunId(host, port), deadline);
    }

    static void checkPostgres(
            String host,
            int port,
            String database,
            String username,
            String password,
            Callable<String> inContainerIdentity,
            Duration deadline) {
        check(
                "Postgres",
                host,
                port,
                inContainerIdentity,
                () -> postgresSystemIdentifier(host, port, database, username, password),
                deadline);
    }

    private static void check(
            String service,
            String host,
            int port,
            Callable<String> inContainerIdentity,
            Callable<String> portIdentity,
            Duration deadline) {
        try {
            Timeouts.getWithTimeout(Math.toIntExact(deadline.toMillis()), TimeUnit.MILLISECONDS, () -> {
                String expected = inContainerIdentity.call();
                String actual = portIdentity.call();
                if (!expected.equals(actual)) {
                    throw new IllegalStateException("식별값 불일치: 컨테이너 안 " + expected + ", 매핑 포트 " + actual);
                }
                return null;
            });
        } catch (RuntimeException e) {
            log.warn(
                    "테스트 컨테이너 포트 확인 실패: {} {}:{}, 원인: {}. 이 포트에서 이 컨테이너가 아닌 곳이 답했을 수 있다",
                    service,
                    host,
                    port,
                    e instanceof org.rnorth.ducttape.TimeoutException ? "마감 시간 초과" : String.valueOf(e.getCause()));
            throw new IllegalStateException(service + " 포트 확인에 실패했다: " + host + ":" + port, e);
        }
    }

    private static String redisRunId(String host, int port) {
        RedisURI uri = RedisURI.builder()
                .withHost(host)
                .withPort(port)
                .withTimeout(Duration.ofSeconds(5))
                .build();
        RedisClient client = RedisClient.create(uri);
        client.setOptions(ClientOptions.builder()
                .autoReconnect(false)
                .socketOptions(SocketOptions.builder()
                        .connectTimeout(Duration.ofSeconds(2))
                        .build())
                .build());
        try (StatefulRedisConnection<String, String> connection = client.connect()) {
            return runId(connection.sync().info("server"));
        } finally {
            client.shutdown();
        }
    }

    private static String postgresSystemIdentifier(
            String host, int port, String database, String username, String password) throws SQLException {
        Properties properties = new Properties();
        properties.setProperty("user", username);
        properties.setProperty("password", password);
        properties.setProperty("connectTimeout", "2");
        properties.setProperty("socketTimeout", "5");
        properties.setProperty("loginTimeout", "10");
        String url = "jdbc:postgresql://" + host + ":" + port + "/" + database;
        try (Connection connection = DriverManager.getConnection(url, properties);
                Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery(SYSTEM_IDENTIFIER_QUERY)) {
            result.next();
            return result.getString(1);
        }
    }
}

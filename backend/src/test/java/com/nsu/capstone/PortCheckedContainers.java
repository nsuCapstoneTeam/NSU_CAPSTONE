package com.nsu.capstone;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.api.StatefulRedisConnection;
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

/** 매핑 포트에서 그 컨테이너가 답하는지 확인하는 Postgres·Redis 테스트 컨테이너(docs/adr/test_infrastructure/00). */
@Slf4j
public final class PortCheckedContainers {

    private PortCheckedContainers() {}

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
                inContainerIdentity.call();
                portIdentity.call();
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
            return connection.sync().info("server");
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
                ResultSet result = statement.executeQuery("SELECT system_identifier FROM pg_control_system()")) {
            result.next();
            return result.getString(1);
        }
    }
}

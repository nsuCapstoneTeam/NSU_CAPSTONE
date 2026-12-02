package com.nsu.capstone.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.TestcontainersConfiguration;
import com.nsu.capstone.global.logging.LogCapture;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.security.JwtAccessTokenService;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.test.web.servlet.MockMvc;

/** 앱 연결 풀의 DB 시간 상한(docs/adr/db_timeouts/00_statement_and_socket_timeout.md). */
@SpringBootTest(
        properties = {
            // 개발자 셸이 LOG_LOCAL_MODE=true와 LOG_FORMAT=을 내보내도 배포 로그 형식으로 확인한다
            "nsu.logging.local-mode=false",
            "logging.structured.format.console=logstash"
        })
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class DatabaseTimeoutIntegrationTest {

    @Autowired
    DataSource dataSource;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JwtAccessTokenService jwtAccessTokenService;

    @Autowired
    Environment environment;

    @Test
    void 경로별_상한이_없는_API가_테이블_잠금을_기다리면_10초_뒤_500으로_끝난다() throws Exception {
        String bearer = "Bearer "
                + jwtAccessTokenService
                        .issue(UUID.randomUUID(), UserRole.ARTIST)
                        .value();
        HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
        try (Connection holder =
                        DriverManager.getConnection(pool.getJdbcUrl(), pool.getUsername(), pool.getPassword());
                LogCapture logs = LogCapture.start(environment)) {
            holder.setAutoCommit(false);
            execute(holder, "LOCK TABLE regions IN ACCESS EXCLUSIVE MODE");
            // 상한이 없으면 요청이 끝나지 않으므로 20초 뒤에는 잠금을 푼다.
            CompletableFuture<Void> safetyRelease = CompletableFuture.runAsync(
                    () -> rollback(holder), CompletableFuture.delayedExecutor(20, TimeUnit.SECONDS));
            long startedAt = System.nanoTime();

            mockMvc.perform(get("/api/v1/regions").header("Authorization", bearer))
                    .andExpect(status().isInternalServerError())
                    .andExpect(jsonPath("$.code").value("INTERNAL_SERVER_ERROR"));

            assertThat(Duration.ofNanos(System.nanoTime() - startedAt))
                    .isBetween(Duration.ofMillis(9_500), Duration.ofSeconds(13));
            assertThat(logs.lines())
                    .filteredOn(
                            line -> line.contains("Unexpected server error") && line.contains("\"level\":\"ERROR\""))
                    .singleElement()
                    .asString()
                    .contains("QueryTimeoutException")
                    .doesNotContain("canceling statement");
            safetyRelease.cancel(false);
            rollback(holder);
        }
        mockMvc.perform(get("/api/v1/regions").header("Authorization", bearer)).andExpect(status().isOk());
    }

    private static void rollback(Connection connection) {
        try {
            connection.rollback();
        } catch (SQLException exception) {
            throw new IllegalStateException("잠금 연결을 롤백하지 못했다", exception);
        }
    }

    @Test
    void 풀에서_빌린_연결의_statement_timeout은_10초다() throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            assertThat(show(connection, "statement_timeout")).isEqualTo("10s");
        }
    }

    @Test
    void 풀에서_빌린_연결의_응답_대기_상한은_30초다() throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            assertThat(connection.getNetworkTimeout()).isEqualTo(30_000);
        }
    }

    @Test
    void 트랜잭션에서_덮은_상한과_RESET_뒤에도_10초로_돌아온다() throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            execute(connection, "SELECT set_config('statement_timeout', '3000ms', true)");
            assertThat(show(connection, "statement_timeout")).isEqualTo("3s");
            connection.commit();
            assertThat(show(connection, "statement_timeout")).isEqualTo("10s");

            execute(connection, "RESET statement_timeout");
            assertThat(show(connection, "statement_timeout")).isEqualTo("10s");
            connection.commit();
        }
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static String show(Connection connection, String setting) throws SQLException {
        try (Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery("SHOW " + setting)) {
            result.next();
            return result.getString(1);
        }
    }
}

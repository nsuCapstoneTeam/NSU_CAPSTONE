package com.nsu.capstone.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.TestcontainersConfiguration;
import com.nsu.capstone.global.logging.LogCapture;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.repository.UserRepository;
import com.nsu.capstone.identity.security.JwtAccessTokenService;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.UUID;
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

    @Autowired
    UserRepository userRepository;

    @Test
    void 경로별_상한이_없는_API가_테이블_잠금을_기다리면_10초_뒤_500으로_끝난다() throws Exception {
        UUID id = UUID.randomUUID();
        userRepository.saveAndFlush(User.createArtist(id, id + "@example.com", null, "01000000000"));
        String bearer =
                "Bearer " + jwtAccessTokenService.issue(id, UserRole.ARTIST).value();
        HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
        // 첫 요청의 클래스 로딩과 쿼리 번역은 부하가 크면 몇 초가 걸린다. 아래 시간 측정에 섞이지 않게 먼저 한 번 부른다.
        mockMvc.perform(get("/api/v1/regions").header("Authorization", bearer)).andExpect(status().isOk());
        try (Connection holder =
                        DriverManager.getConnection(pool.getJdbcUrl(), pool.getUsername(), pool.getPassword());
                LogCapture logs = LogCapture.start(environment)) {
            holder.setAutoCommit(false);
            // 상한이 없으면 요청이 끝나지 않으므로 20초 뒤에는 DB가 이 세션을 끊어 잠금을 푼다. 이 연결은 테스트 스레드만 쓴다.
            execute(holder, "SET idle_in_transaction_session_timeout = '20s'");
            execute(holder, "LOCK TABLE regions IN ACCESS EXCLUSIVE MODE");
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
            holder.rollback();
        }
        mockMvc.perform(get("/api/v1/regions").header("Authorization", bearer)).andExpect(status().isOk());
    }

    /** URL에 상한 파라미터가 있으면 아래 두 검사는 database.properties가 없어도 통과한다. 파라미터는 Flyway 연결에만 둔다. */
    @Test
    void 앱_연결_URL에는_상한_파라미터가_없다() throws SQLException {
        assertThat(dataSource.unwrap(HikariDataSource.class).getJdbcUrl()).doesNotContain("options=", "socketTimeout=");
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

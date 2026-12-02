package com.nsu.capstone.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.TestcontainersConfiguration;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** 앱 연결 풀의 DB 시간 상한(docs/adr/db_timeouts/00_statement_and_socket_timeout.md). */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class DatabaseTimeoutIntegrationTest {

    @Autowired DataSource dataSource;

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

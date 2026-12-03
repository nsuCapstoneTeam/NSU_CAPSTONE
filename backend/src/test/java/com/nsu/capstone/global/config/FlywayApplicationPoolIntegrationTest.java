package com.nsu.capstone.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.FlywayOnApplicationPoolConfiguration;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** 운영 마이그레이션 경로: 모든 마이그레이션이 앱 연결 풀의 두 상한 아래에서 끝난다(docs/adr/db_timeouts/00 Decision 4). */
@SpringBootTest
@Import(FlywayOnApplicationPoolConfiguration.class)
class FlywayApplicationPoolIntegrationTest {

    @Autowired
    DataSource dataSource;

    @Autowired
    Flyway flyway;

    @Test
    void 마이그레이션은_시간_상한이_걸린_앱_연결_풀로_모두_끝난다() throws SQLException {
        DataSource migrationDataSource = flyway.getConfiguration().getDataSource();
        assertThat(migrationDataSource).isSameAs(dataSource);
        try (Connection connection = migrationDataSource.getConnection();
                Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery("SHOW statement_timeout")) {
            result.next();
            assertThat(result.getString(1)).isEqualTo("10s");
            assertThat(connection.getNetworkTimeout()).isEqualTo(30_000);
        }
        assertThat(flyway.info().applied()).isNotEmpty();
        assertThat(flyway.info().pending()).isEmpty();
    }
}

package com.nsu.capstone.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationInitializer;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * 시간 상한이 어긋난 앱은 마이그레이션을 한 문장도 실행하지 않고 시작에 실패한다(docs/adr/db_timeouts/00 Decision 6).
 * 레포의 설정 파일을 그대로 읽고 Flyway가 앱 연결 풀을 쓰는 최소 컨텍스트다. 실패한 뒤의 DB를 봐야 해서 컨테이너는
 * 컨텍스트 밖에서 띄운다.
 */
class DatabaseTimeoutStartupTest {

    private static final DockerImageName POSTGRES_IMAGE =
            DockerImageName.parse("pgvector/pgvector:0.8.6-pg18").asCompatibleSubstituteFor("postgres");

    @Test
    void 응답_대기_상한이_어긋나면_마이그레이션_없이_시작에_실패한다() throws SQLException {
        try (PostgreSQLContainer postgres = new PostgreSQLContainer(POSTGRES_IMAGE)) {
            postgres.start();

            new ApplicationContextRunner()
                    .withInitializer(new ConfigDataApplicationContextInitializer())
                    .withConfiguration(
                            AutoConfigurations.of(DataSourceAutoConfiguration.class, FlywayAutoConfiguration.class))
                    .withUserConfiguration(MigrationFirst.class, DatabaseTimeoutValidation.class)
                    .withPropertyValues(
                            "spring.datasource.url=" + postgres.getJdbcUrl(),
                            "spring.datasource.username=" + postgres.getUsername(),
                            "spring.datasource.password=" + postgres.getPassword(),
                            "spring.datasource.hikari.data-source-properties.socketTimeout=0")
                    .run(context -> {
                        assertThat(context).hasFailed();
                        assertThat(context.getStartupFailure())
                                .rootCause()
                                .isInstanceOf(IllegalStateException.class)
                                .hasMessageContaining("socketTimeout은 30000ms여야 한다(현재 0ms)");
                    });

            assertThat(publicTables(postgres)).isEmpty();
        }
    }

    /**
     * 검증 빈보다 마이그레이션을 먼저 만들게 한다. 실제 앱에서도 컴포넌트 스캔 순서가 앞선 빈이 JPA를 거쳐 마이그레이션을
     * 먼저 부를 수 있다.
     */
    @Configuration(proxyBeanMethods = false)
    static class MigrationFirst {

        MigrationFirst(FlywayMigrationInitializer initializer) {}
    }

    private static List<String> publicTables(PostgreSQLContainer postgres) throws SQLException {
        try (Connection connection = DriverManager.getConnection(
                        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery(
                        "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'")) {
            List<String> tables = new ArrayList<>();
            while (result.next()) {
                tables.add(result.getString(1));
            }
            return tables;
        }
    }
}

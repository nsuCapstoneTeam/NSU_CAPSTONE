package com.nsu.capstone.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.PortCheckedContainers;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationInitializer;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.FileSystemResource;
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
        try (PostgreSQLContainer postgres = PortCheckedContainers.postgres(POSTGRES_IMAGE)) {
            postgres.start();

            application(postgres)
                    .withPropertyValues("spring.datasource.hikari.data-source-properties.socketTimeout=0")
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

    /** 별도 연결은 앱 풀의 Hikari 연결 속성을 받지 않아 상한이 없다(ADR 테스트 기준 6-2). */
    @Test
    void Flyway에_상한_없는_URL을_따로_주면_마이그레이션_없이_시작에_실패한다() throws SQLException {
        try (PostgreSQLContainer postgres = PortCheckedContainers.postgres(POSTGRES_IMAGE)) {
            postgres.start();

            application(postgres)
                    .withPropertyValues(
                            "spring.flyway.url=" + postgres.getJdbcUrl(),
                            "spring.flyway.user=" + postgres.getUsername(),
                            "spring.flyway.password=" + postgres.getPassword())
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

    /** user만 주면 Spring Boot가 앱 DataSource의 URL만 이어받아 새 연결을 만든다. Hikari 연결 속성은 빠진다. */
    @Test
    void Flyway에_user만_따로_주면_마이그레이션_없이_시작에_실패한다() throws SQLException {
        try (PostgreSQLContainer postgres = PortCheckedContainers.postgres(POSTGRES_IMAGE)) {
            postgres.start();

            application(postgres)
                    .withPropertyValues(
                            "spring.flyway.user=" + postgres.getUsername(),
                            "spring.flyway.password=" + postgres.getPassword())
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

    /** 로컬 bootRun의 Flyway는 Compose 연결 정보로 만든 별도 연결이다. Spring Boot처럼 레이블 값을 URL의 '?' 뒤에 붙여 접속한다. */
    @Test
    void Compose_레이블의_URL_파라미터를_가진_별도_연결은_상한_아래에서_마이그레이션하고_시작한다() throws SQLException {
        String parameters = composeJdbcParameters();
        assertThat(parameters).as("compose.yaml postgres의 JDBC 파라미터 레이블").isNotBlank();
        try (PostgreSQLContainer postgres = PortCheckedContainers.postgres(POSTGRES_IMAGE)) {
            postgres.start();
            String url = "jdbc:postgresql://%s:%d/%s?%s&ApplicationName=capstone"
                    .formatted(
                            postgres.getHost(), postgres.getMappedPort(5432), postgres.getDatabaseName(), parameters);

            application(postgres)
                    .withPropertyValues(
                            "spring.flyway.url=" + url,
                            "spring.flyway.user=" + postgres.getUsername(),
                            "spring.flyway.password=" + postgres.getPassword())
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        DataSource migration =
                                context.getBean(Flyway.class).getConfiguration().getDataSource();
                        assertThat(migration).isNotSameAs(context.getBean(DataSource.class));
                        try (Connection connection = migration.getConnection();
                                Statement statement = connection.createStatement();
                                ResultSet result = statement.executeQuery("SHOW statement_timeout")) {
                            result.next();
                            assertThat(result.getString(1)).isEqualTo("10s");
                            assertThat(connection.getNetworkTimeout()).isEqualTo(30_000);
                        }
                    });

            assertThat(publicTables(postgres)).contains("flyway_schema_history");
        }
    }

    private static String composeJdbcParameters() {
        YamlPropertiesFactoryBean compose = new YamlPropertiesFactoryBean();
        compose.setResources(new FileSystemResource("compose.yaml"));
        return compose.getObject().getProperty("services.postgres.labels.org.springframework.boot.jdbc.parameters");
    }

    private static ApplicationContextRunner application(PostgreSQLContainer postgres) {
        return new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(
                        AutoConfigurations.of(DataSourceAutoConfiguration.class, FlywayAutoConfiguration.class))
                .withUserConfiguration(MigrationFirst.class, DatabaseTimeoutValidation.class)
                .withPropertyValues(
                        "spring.datasource.url=" + postgres.getJdbcUrl(),
                        "spring.datasource.username=" + postgres.getUsername(),
                        "spring.datasource.password=" + postgres.getPassword());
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

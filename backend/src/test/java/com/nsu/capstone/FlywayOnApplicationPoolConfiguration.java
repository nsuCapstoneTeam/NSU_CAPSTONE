package com.nsu.capstone;

import javax.sql.DataSource;
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 운영처럼 Flyway가 앱 연결 풀로 마이그레이션하는 컨텍스트(docs/adr/db_timeouts/00 Decision 4). PostgreSQL을
 * {@link JdbcConnectionDetails}로만 등록해 Flyway 전용 연결 정보를 만들지 않는다. 나머지는 {@link TestcontainersConfiguration}과
 * 같다.
 */
@TestConfiguration(proxyBeanMethods = false)
public class FlywayOnApplicationPoolConfiguration {

    private final TestcontainersConfiguration shared = new TestcontainersConfiguration();

    /** 환경 변수(SPRING_FLYWAY_URL 등)가 다른 DB를 가리키면 접속하기 전에 실패한다. 테스트 본문은 마이그레이션 뒤에야 돈다. */
    @Bean
    FlywayConfigurationCustomizer applicationPoolOnly(DataSource applicationPool) {
        return configuration -> {
            if (configuration.getDataSource() != applicationPool) {
                throw new IllegalStateException(
                        "Flyway가 앱 연결 풀이 아닌 DataSource를 골랐다. spring.flyway.url·user 설정을 지우고 다시 실행한다");
            }
        };
    }

    @Bean
    @ServiceConnection(type = JdbcConnectionDetails.class)
    PostgreSQLContainer postgresContainer() {
        return shared.postgresContainer();
    }

    @Bean
    @ServiceConnection(name = "redis")
    GenericContainer<?> redisContainer() {
        return shared.redisContainer();
    }

    @Bean
    DynamicPropertyRegistrar signupVerificationTestProperties() {
        return shared.signupVerificationTestProperties();
    }

    @Bean
    DynamicPropertyRegistrar identityVerificationTestProperties() {
        return shared.identityVerificationTestProperties();
    }

    @Bean
    DynamicPropertyRegistrar aiSearchTestProperties() {
        return shared.aiSearchTestProperties();
    }
}

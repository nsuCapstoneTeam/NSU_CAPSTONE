package com.nsu.capstone;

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
}

package com.nsu.capstone;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** 같은 종류의 다른 서버를 거절한다(ADR test_infrastructure/00 테스트 기준 2). */
class PortCheckedContainersDockerTest {

    private static final DockerImageName POSTGRES_IMAGE =
            DockerImageName.parse("pgvector/pgvector:0.8.6-pg18").asCompatibleSubstituteFor("postgres");

    private static final DockerImageName REDIS_IMAGE = DockerImageName.parse("redis:8.10.2");

    private static final Duration DEADLINE = Duration.ofSeconds(20);

    @Test
    void Postgres_확인은_다른_Postgres를_거절하고_자기_식별값은_통과시킨다() {
        try (PostgreSQLContainer mine = PortCheckedContainers.postgres(POSTGRES_IMAGE);
                PostgreSQLContainer other = PortCheckedContainers.postgres(POSTGRES_IMAGE)) {
            mine.start();
            other.start();

            assertThatThrownBy(() -> check(other, () -> PortCheckedContainers.postgresIdentityInContainer(mine)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasStackTraceContaining("식별값 불일치");
            assertThatCode(() -> check(other, () -> PortCheckedContainers.postgresIdentityInContainer(other)))
                    .doesNotThrowAnyException();
        }
    }

    @Test
    void Redis_확인은_다른_Redis를_거절하고_자기_식별값은_통과시킨다() {
        try (GenericContainer<?> mine = PortCheckedContainers.redis(REDIS_IMAGE);
                GenericContainer<?> other = PortCheckedContainers.redis(REDIS_IMAGE)) {
            mine.start();
            other.start();

            assertThatThrownBy(() -> check(other, () -> PortCheckedContainers.redisIdentityInContainer(mine)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasStackTraceContaining("식별값 불일치");
            assertThatCode(() -> check(other, () -> PortCheckedContainers.redisIdentityInContainer(other)))
                    .doesNotThrowAnyException();
        }
    }

    private static void check(PostgreSQLContainer port, Callable<String> identity) {
        PortCheckedContainers.checkPostgres(
                port.getHost(),
                port.getMappedPort(5432),
                port.getDatabaseName(),
                port.getUsername(),
                port.getPassword(),
                identity,
                DEADLINE);
    }

    private static void check(GenericContainer<?> port, Callable<String> identity) {
        PortCheckedContainers.checkRedis(port.getHost(), port.getMappedPort(6379), identity, DEADLINE);
    }
}

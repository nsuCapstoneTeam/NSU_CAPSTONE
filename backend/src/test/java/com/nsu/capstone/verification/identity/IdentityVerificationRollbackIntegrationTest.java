package com.nsu.capstone.verification.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.PortCheckedContainers;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.exception.FlywayValidateException;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** 기본 롤백은 앱 버전만 되돌리는 것이다(ADR identity_verification/01 "되돌리기"). 이전 앱이 V15 뒤의 DB에서 뜨는지 본다. */
@Testcontainers
class IdentityVerificationRollbackIntegrationTest {

    private static final DockerImageName POSTGRES_IMAGE =
            DockerImageName.parse("pgvector/pgvector:0.8.6-pg18").asCompatibleSubstituteFor("postgres");

    @Container
    static final PostgreSQLContainer POSTGRES = PortCheckedContainers.postgres(POSTGRES_IMAGE);

    @BeforeAll
    static void migrateToV15() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .target("15")
                .load()
                .migrate();
    }

    @Test
    void V15를_적용한_DB에서_V15가_없는_이전_앱의_Flyway가_그대로_뜬다() throws IOException {
        Path withoutV15 = migrationsBeforeV15();

        MigrateResult result = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("filesystem:" + withoutV15)
                .load()
                .migrate();

        assertThat(result.success).isTrue();
        assertThat(result.migrationsExecuted).isZero();
    }

    @Test
    void 기본_무시_패턴을_끄면_V15가_없는_이전_앱은_검증에서_막힌다() throws IOException {
        Path withoutV15 = migrationsBeforeV15();

        assertThatThrownBy(() -> Flyway.configure()
                        .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                        .locations("filesystem:" + withoutV15)
                        .ignoreMigrationPatterns(new String[0])
                        .load()
                        .migrate())
                .isInstanceOf(FlywayValidateException.class)
                .hasMessageContaining("resolved locally: 15.");
    }

    /** 이전 앱은 V15도 그 뒤 버전도 모른다. 뒤 버전을 남기면 V15만 중간에 빠진 앱이 되어 롤백한 앱과 다르다. */
    private static Path migrationsBeforeV15() throws IOException {
        Path source = classpathMigrations();
        Path target = Files.createTempDirectory("migrations-without-v15");
        try (Stream<Path> files = Files.list(source)) {
            for (Path file : files.filter(f -> version(f) < 15).toList()) {
                Files.copy(file, target.resolve(file.getFileName()));
            }
        }
        return target;
    }

    private static int version(Path migration) {
        String name = migration.getFileName().toString();
        return Integer.parseInt(name.substring(1, name.indexOf("__")));
    }

    private static Path classpathMigrations() {
        try {
            return Path.of(IdentityVerificationRollbackIntegrationTest.class
                    .getResource("/db/migration")
                    .toURI());
        } catch (java.net.URISyntaxException exception) {
            throw new IllegalStateException("마이그레이션 폴더 위치를 읽을 수 없다", exception);
        }
    }
}

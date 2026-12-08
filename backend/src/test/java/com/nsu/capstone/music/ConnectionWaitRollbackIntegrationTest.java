package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.TestcontainersConfiguration;
import com.zaxxer.hikari.HikariDataSource;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.sql.SQLException;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;

/**
 * 연결 대기 상한 되돌리기(docs/adr/db_timeouts/01 Decision 5). 환경 변수 이름이 실제 풀에 닿고, 시작 검사가 되돌린 값을 거절하지 않아
 * 컨텍스트가 떠야 한다.
 */
class ConnectionWaitRollbackIntegrationTest {

    /** 연결 대기 상한을 읽는 시작 검사(AI 음원 등록의 점유 여유)는 등록을 켠 서버에서만 돈다. 그래서 곡 패키지에 둔다. */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @SpringBootTest(
            properties = {
                "music.storage.enabled=true",
                "music.storage.bucket=nsu224-test",
                "music.ai-registration.enabled=true",
                "music.ai-registration.base-url=http://127.0.0.1:1",
                "music.ai-registration.tick=1h"
            })
    @Import({TestcontainersConfiguration.class, AudioRegistrationWiringIntegrationTest.StoreDouble.class})
    // 캐시에 남은 context의 등록 작업이 계속 돌지 않게 닫는다
    @DirtiesContext
    @interface RolledBackServer {}

    @Nested
    @RolledBackServer
    @ContextConfiguration(initializers = ConnectionWaitRolledBack.class)
    class ConnectionWaitOnly {

        @Autowired
        DataSource dataSource;

        @Test
        void 연결_대기만_30초로_되돌리면_확인_상한은_설정_파일_값이다() throws SQLException {
            HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);

            assertThat(pool.getConnectionTimeout()).isEqualTo(30_000);
            assertThat(pool.getValidationTimeout()).isEqualTo(500);
        }
    }

    @Nested
    @RolledBackServer
    @ContextConfiguration(initializers = BothRolledBack.class)
    class Both {

        @Autowired
        DataSource dataSource;

        @Test
        void 전체를_되돌리면_연결_대기_30초와_확인_상한_5초가_걸린다() throws SQLException {
            HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);

            assertThat(pool.getConnectionTimeout()).isEqualTo(30_000);
            assertThat(pool.getValidationTimeout()).isEqualTo(5_000);
        }
    }

    static class ConnectionWaitRolledBack implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        @Override
        public void initialize(ConfigurableApplicationContext context) {
            addEnvironmentVariables(context, Map.of("SPRING_DATASOURCE_HIKARI_CONNECTIONTIMEOUT", "30000"));
        }
    }

    static class BothRolledBack implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        @Override
        public void initialize(ConfigurableApplicationContext context) {
            addEnvironmentVariables(
                    context,
                    Map.of(
                            "SPRING_DATASOURCE_HIKARI_CONNECTIONTIMEOUT", "30000",
                            "SPRING_DATASOURCE_HIKARI_VALIDATIONTIMEOUT", "5000"));
        }
    }

    /** 이름이 {@code -systemEnvironment}로 끝나야 Spring Boot가 OS 환경 변수의 이름 규칙으로 읽는다. */
    private static void addEnvironmentVariables(ConfigurableApplicationContext context, Map<String, Object> variables) {
        context.getEnvironment()
                .getPropertySources()
                .addFirst(new SystemEnvironmentPropertySource(
                        "rollback-" + StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, variables));
    }
}

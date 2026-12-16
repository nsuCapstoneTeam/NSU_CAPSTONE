package com.nsu.capstone;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.nsu.capstone.identity.security.DemoWriteAccess;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.flyway.autoconfigure.FlywayConnectionDetails;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    private static final String TEST_JWT_SECRET = Base64.getEncoder()
            .encodeToString("test-only-jwt-secret-at-least-32-bytes".getBytes(StandardCharsets.UTF_8));

    private static final String TEST_NAME_KEY = Base64.getEncoder().encodeToString(new byte[32]);

    private static final DockerImageName POSTGRES_IMAGE =
            DockerImageName.parse("pgvector/pgvector:0.8.6-pg18").asCompatibleSubstituteFor("postgres");

    private static final DockerImageName REDIS_IMAGE = DockerImageName.parse("redis:8.10.2");

    @Bean
    @ServiceConnection(type = JdbcConnectionDetails.class)
    PostgreSQLContainer postgresContainer() {
        return PortCheckedContainers.postgres(POSTGRES_IMAGE);
    }

    @Bean
    FlywayConnectionDetails flywayConnectionDetails(PostgreSQLContainer postgres) {
        return new FlywayConnectionDetails() {
            @Override
            public String getUsername() {
                return postgres.getUsername();
            }

            @Override
            public String getPassword() {
                return postgres.getPassword();
            }

            @Override
            public String getJdbcUrl() {
                return flywayJdbcUrl(postgres);
            }
        };
    }

    /** Flyway는 앱 풀의 연결 속성을 받지 않는 별도 연결이라, 시작 검증이 요구하는 두 상한을 URL 파라미터로 준다. */
    public static String flywayJdbcUrl(PostgreSQLContainer postgres) {
        String url = postgres.getJdbcUrl();
        return url + (url.contains("?") ? "&" : "?") + "options=-c%20statement_timeout%3D10s&socketTimeout=30";
    }

    @Bean
    @ServiceConnection(name = "redis")
    GenericContainer<?> redisContainer() {
        return PortCheckedContainers.redis(REDIS_IMAGE)
                .withExposedPorts(6379)
                .withCommand("redis-server", "--maxmemory", "256mb", "--maxmemory-policy", "noeviction");
    }

    @Bean
    DynamicPropertyRegistrar signupVerificationTestProperties() {
        return registry -> {
            registry.add("app.environment", () -> "DEMO");
            registry.add("auth.signup-verification.hmac-secret", () -> "test-only-signup-verification-hmac-secret");
            registry.add(
                    "auth.signup-verification.required-terms",
                    () -> "service:v1,privacy:v1,demo-notice:v1,overseas-transfer:v1");
            registry.add("auth.jwt.access-token.secret", () -> TEST_JWT_SECRET);
        };
    }

    /**
     * 시연 쓰기 차단의 계정 판정을 모두 허용으로 바꾼다. 다른 시험의 계정은 허용 목록에 없기 때문이다. 실제 판정을 보는 시험만
     * {@code nsu.test.demo-write.real-decision=true}를 준다. 운영 코드는 이 값을 읽지 않는다.
     */
    @Bean
    @Primary
    @ConditionalOnProperty(name = "nsu.test.demo-write.real-decision", havingValue = "false", matchIfMissing = true)
    DemoWriteAccess allowEveryDemoWrite() {
        DemoWriteAccess access = mock(DemoWriteAccess.class);
        when(access.allows(any())).thenReturn(true);
        return access;
    }

    /** AI 곡 검색의 주소. 아무도 듣지 않는 포트라 시험이 실제 AI 서버를 부르지 않는다. */
    @Bean
    DynamicPropertyRegistrar aiSearchTestProperties() {
        return registry -> registry.add("recommendation.ai.base-url", () -> "http://127.0.0.1:1");
    }

    /** 즉시 추천 재생 표의 서명 키. 재생 스위치를 켠 시험이 시작할 수 있게 하는 시험용 값이고 운영 값과 관계없다. */
    @Bean
    DynamicPropertyRegistrar playbackTokenTestProperties() {
        return registry -> registry.add(
                "recommendation.instant.playback-token-secret", () -> "Zad10ifPLmEqOx36uY4+5+uhveXMS6sgFu911WpzcS4=");
    }

    /** 실명 본인확인 설정. 비밀 값처럼 보이는 값도 시험용 가짜다. */
    @Bean
    DynamicPropertyRegistrar identityVerificationTestProperties() {
        return registry -> {
            registry.add("identity-verification.provider", () -> "PORTONE_TEST");
            registry.add("identity-verification.name-encryption-key", () -> TEST_NAME_KEY);
            registry.add("identity-verification.portone.api-secret", () -> "test-only-portone-api-secret");
            registry.add("identity-verification.portone.store-id", () -> "test-store-id");
            registry.add("identity-verification.portone.channel-key", () -> "test-channel-key");
            registry.add("identity-verification.portone.test-channel.pg-provider", () -> "kcp");
            registry.add("identity-verification.portone.test-channel.pg-merchant-id", () -> "AO6R1");
        };
    }
}

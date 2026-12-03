package com.nsu.capstone.global.config;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import javax.sql.DataSource;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 앱 연결과 Flyway 연결의 DB 시간 상한을 시작할 때 확인한다(docs/adr/db_timeouts/00_statement_and_socket_timeout.md Decision 6).
 * URL 파라미터나 환경 변수가 덮은 값도 잡도록 설정 파일이 아니라 실제 연결을 본다.
 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class DatabaseTimeoutValidation implements InitializingBean {

    /** 코드·마이그레이션·런북의 가장 긴 잠금 대기 상한(런북 5초). 순서 검사 테스트가 실제 값과 맞춘다. */
    static final Duration MAX_LOCK_TIMEOUT = Duration.ofSeconds(5);

    private static final Duration STATEMENT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration SOCKET_TIMEOUT = Duration.ofSeconds(30);

    private final DataSource dataSource;

    @Override
    public void afterPropertiesSet() throws SQLException {
        checkConnection(dataSource);
    }

    /**
     * {@code FlywayMigrationInitializer}도 {@code afterPropertiesSet()}에서 마이그레이션하므로 빈 순서로는 검증이 먼저라는
     * 보장이 없다. 이 빈은 설정 빈이 검증을 마친 뒤에 만들어지고, Boot는 마이그레이션 전에 이 빈을 가져온다. Flyway가 별도 연결을
     * 받으면 앱 풀의 연결 속성이 빠지므로 마이그레이션에 쓸 연결도 확인한다.
     */
    @Bean
    FlywayMigrationStrategy timeoutCheckedMigration() {
        return flyway -> {
            try {
                checkConnection(flyway.getConfiguration().getDataSource());
            } catch (SQLException exception) {
                throw new IllegalStateException("Flyway 연결의 DB 시간 상한을 확인하지 못했다", exception);
            }
            flyway.migrate();
        };
    }

    /** 채택 값과 다르면 IllegalStateException. */
    static void check(Duration statementTimeout, Duration socketTimeout) {
        requireValue("statement_timeout", STATEMENT_TIMEOUT, statementTimeout);
        requireValue("socketTimeout", SOCKET_TIMEOUT, socketTimeout);
    }

    private static void checkConnection(DataSource target) throws SQLException {
        try (Connection connection = target.getConnection()) {
            // 응답 대기 상한이 없으면 아래 조회가 돌아오지 않을 수 있어 DB 왕복이 없는 값부터 본다.
            Duration socketTimeout = Duration.ofMillis(connection.getNetworkTimeout());
            requireValue("socketTimeout", SOCKET_TIMEOUT, socketTimeout);
            try (Statement statement = connection.createStatement();
                    ResultSet result = statement.executeQuery(
                            "SELECT setting::bigint FROM pg_settings WHERE name = 'statement_timeout'")) {
                result.next();
                check(Duration.ofMillis(result.getLong(1)), socketTimeout);
            }
        }
    }

    private static void requireValue(String name, Duration expected, Duration actual) {
        if (!expected.equals(actual)) {
            throw new IllegalStateException("DB 시간 상한이 설정과 다르다: " + name + "은 " + expected.toMillis() + "ms여야 한다(현재 "
                    + actual.toMillis() + "ms)");
        }
    }
}

package com.nsu.capstone.global.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class DatabaseTimeoutValidationTest {

    private static final Duration STATEMENT = Duration.ofSeconds(10);
    private static final Duration SOCKET = Duration.ofSeconds(30);

    @ParameterizedTest
    @CsvSource({"10000, 0", "6000, 12000", "10000, 30000000"})
    void 응답_대기_상한이_30초가_아니면_거절한다(long statementMillis, long socketMillis) {
        assertThatThrownBy(() -> DatabaseTimeoutValidation.check(
                        Duration.ofMillis(statementMillis), Duration.ofMillis(socketMillis)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DB 시간 상한이 설정과 다르다");
    }

    @ParameterizedTest
    @ValueSource(longs = {30_000_000, 0})
    void 응답_대기_상한_거절_메시지는_실제_값과_기대_값을_담는다(long socketMillis) {
        assertThatThrownBy(() -> DatabaseTimeoutValidation.check(STATEMENT, Duration.ofMillis(socketMillis)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("socketTimeout")
                .hasMessageContaining("30000ms")
                .hasMessageContaining("현재 " + socketMillis + "ms");
    }

    @Test
    void 응답_대기_상한이_없는_연결은_DB에_묻기_전에_거절한다() throws SQLException {
        Connection connection = mock(Connection.class, RETURNS_DEEP_STUBS);
        when(connection.getNetworkTimeout()).thenReturn(0);
        // 응답 대기 상한이 없으면 이 조회는 돌아오지 않을 수 있다.
        when(connection.createStatement().executeQuery(anyString())).thenThrow(new SQLException("응답 없는 DB"));
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenReturn(connection);

        assertThatThrownBy(() -> new DatabaseTimeoutValidation(dataSource).afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("socketTimeout은 30000ms여야 한다(현재 0ms)");
    }

    @Test
    void 채택한_값은_통과한다() {
        assertThatCode(() -> DatabaseTimeoutValidation.check(STATEMENT, SOCKET)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 6_000})
    void 문장_상한이_10초가_아니면_실제_값과_기대_값을_알리며_거절한다(long statementMillis) {
        assertThatThrownBy(() -> DatabaseTimeoutValidation.check(Duration.ofMillis(statementMillis), SOCKET))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("statement_timeout")
                .hasMessageContaining("10000ms")
                .hasMessageContaining("현재 " + statementMillis + "ms");
    }
}

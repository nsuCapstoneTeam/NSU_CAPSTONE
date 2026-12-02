package com.nsu.capstone.global.config;

import java.time.Duration;

public class DatabaseTimeoutValidation {

    private static final Duration STATEMENT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration SOCKET_TIMEOUT = Duration.ofSeconds(30);

    /** 채택 값과 다르면 IllegalStateException. */
    static void check(Duration statementTimeout, Duration socketTimeout) {
        requireValue("statement_timeout", STATEMENT_TIMEOUT, statementTimeout);
        requireValue("socketTimeout", SOCKET_TIMEOUT, socketTimeout);
    }

    private static void requireValue(String name, Duration expected, Duration actual) {
        if (!expected.equals(actual)) {
            throw new IllegalStateException("DB 시간 상한이 설정과 다르다: " + name + "은 " + expected.toMillis() + "ms여야 한다(현재 "
                    + actual.toMillis() + "ms)");
        }
    }
}

package com.nsu.capstone.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** DB 상한의 순서를 파일로 고정한다(docs/adr/db_timeouts/00 Decision 2·7). */
class DatabaseTimeoutOrderTest {

    private static final String ADR = "docs/adr/db_timeouts/00_statement_and_socket_timeout.md";

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '"',
            value = {
                "V99__a.sql | SET LOCAL lock_timeout = '6s'; | 6s",
                "runbook.md | SET LOCAL lock_timeout = '5001ms'; | 5001ms",
                "Repo.java | jdbc.sql(\"SET LOCAL lock_timeout = '0s'\") | 0s"
            })
    void 잠금_대기_상한은_1ms_이상_5초_이하다(String file, String content, String value) {
        assertSingleViolation(file, content, value);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '"',
            value = {
                "V99__a.sql | SET LOCAL statement_timeout = '16s'; | 16s",
                "V99__a.sql | SET LOCAL statement_timeout = '0s'; | 0s"
            })
    void 문장_상한은_1ms_이상_응답_대기_상한의_절반_이하다(String file, String content, String value) {
        assertSingleViolation(file, content, value);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '"',
            value = {
                "V99__a.sql | SET statement_timeout = '5s'; | SET statement_timeout",
                "V99__a.sql | SET SESSION lock_timeout TO '3s'; | SET SESSION lock_timeout",
                "V99__a.sql | ALTER ROLE app SET statement_timeout = '5s'; | SET statement_timeout",
                "EventRegistrationService.java | set_config('statement_timeout', '3s', false) | false"
            })
    void 풀_연결에_남는_세션_수준_설정은_쓸_수_없다(String file, String content, String value) {
        assertSingleViolation(file, content, value);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '"',
            value = {
                "V99__a.sql | SET LOCAL lock_timeout = '1min'; | 1min",
                "V99__a.sql | SET LOCAL lock_timeout = 3000; | SET LOCAL lock_timeout",
                "V99__a.sql | SET LOCAL statement_timeout TO '60s'; | SET LOCAL statement_timeout",
                "Repo.java | jdbc.sql(\"SET LOCAL lock_timeout = '\" + limit + \"'\") | SET LOCAL lock_timeout"
            })
    void 값을_읽을_수_없는_형식은_통과시키지_않는다(String file, String content, String value) {
        assertSingleViolation(file, content, value);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '"',
            value = {
                "NewRepository.java | set_config('lock_timeout', ?1, true) | set_config('lock_timeout'",
                "V99__a.sql | SELECT set_config('statement_timeout', '5s', true); | set_config('statement_timeout'"
            })
    void set_config로_상한을_거는_파일은_정해진_두_곳뿐이다(String file, String content, String value) {
        assertSingleViolation(file, content, value);
    }

    @Test
    void 마이그레이션에는_CONCURRENTLY를_쓰지_않고_주석_줄은_보지_않는다() {
        assertThat(DatabaseTimeoutRules.violations(
                        "V99__a.sql", "-- CONCURRENTLY는 런북으로\nCREATE INDEX CONCURRENTLY i ON t (c);"))
                .singleElement()
                .asString()
                .contains("V99__a.sql", "CONCURRENTLY", ADR);
    }

    private static void assertSingleViolation(String file, String content, String value) {
        assertThat(DatabaseTimeoutRules.violations(file, content))
                .singleElement()
                .asString()
                .contains(file, value, ADR);
    }
}

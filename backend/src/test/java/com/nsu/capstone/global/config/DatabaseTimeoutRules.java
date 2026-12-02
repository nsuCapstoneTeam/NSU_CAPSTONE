package com.nsu.capstone.global.config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 코드·마이그레이션·런북의 DB 상한 문장이 지켜야 하는 규칙(docs/adr/db_timeouts/00 테스트 기준 8). */
final class DatabaseTimeoutRules {

    private static final String ADR = "docs/adr/db_timeouts/00_statement_and_socket_timeout.md";

    /** 마이그레이션과 코드가 올릴 수 있는 가장 긴 문장 상한. 응답 대기 상한(30초)의 절반이다. */
    static final Duration MAX_STATEMENT_TIMEOUT = Duration.ofSeconds(15);

    private static final Pattern LOCAL_SET =
            Pattern.compile("(?i)\\bSET\\s+LOCAL\\s+(lock_timeout|statement_timeout)\\s*=\\s*'([^']*)'");

    /** LOCAL 없는 SET(ALTER ... SET 포함)과 set_config의 false는 풀 연결에 남아 다음 요청에 걸린다. */
    private static final Pattern SESSION_LEVEL = Pattern.compile(
            "(?i)\\bSET\\s+(?:SESSION\\s+)?(?:lock_timeout|statement_timeout)\\b"
                    + "|set_config\\(\\s*'(?:lock_timeout|statement_timeout)'\\s*,[^,()]+,\\s*false\\s*\\)");

    private static final Pattern VALUE = Pattern.compile("(\\d+)(ms|s)");

    private DatabaseTimeoutRules() {}

    /** 어긴 곳마다 파일과 값, ADR 경로를 담은 설명 하나. file은 확장자(.java, .sql, .md)로 규칙을 고른다. */
    static List<String> violations(String file, String content) {
        List<String> violations = new ArrayList<>();
        Matcher set = LOCAL_SET.matcher(content);
        while (set.find()) {
            Duration max = set.group(1).equalsIgnoreCase("lock_timeout")
                    ? DatabaseTimeoutValidation.MAX_LOCK_TIMEOUT
                    : MAX_STATEMENT_TIMEOUT;
            requireRange(violations, file, set.group(1), set.group(2), max);
        }
        Matcher session = SESSION_LEVEL.matcher(content);
        while (session.find()) {
            violations.add(file + ": " + session.group() + "는 세션 수준 설정이라 쓸 수 없다. " + ADR);
        }
        return violations;
    }

    static void requireRange(List<String> violations, String file, String setting, String value, Duration max) {
        Matcher parsed = VALUE.matcher(value);
        if (!parsed.matches()) {
            return;
        }
        long amount = Long.parseLong(parsed.group(1));
        Duration duration = parsed.group(2).equals("s") ? Duration.ofSeconds(amount) : Duration.ofMillis(amount);
        if (duration.compareTo(Duration.ofMillis(1)) < 0 || duration.compareTo(max) > 0) {
            violations.add(file + ": " + setting + " " + value + "은 1ms 이상 " + max.toMillis() + "ms 이하여야 한다. " + ADR);
        }
    }
}

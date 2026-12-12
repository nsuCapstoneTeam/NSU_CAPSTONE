package com.nsu.capstone.global.config;

import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 코드·설정·마이그레이션·런북의 DB 상한 문장이 지켜야 하는 규칙(docs/adr/db_timeouts/00 테스트 기준 8). */
// shortcut: 정규식 검사라 따옴표 친 식별자, 문장 속 SQL 주석, 문자열 연결, 설정 이름을 바인드로 넘긴 set_config,
// .properties의 여러 문서(#---) 사이에 겹친 키, src/seed는 보지 않는다. 마이그레이션의 RESET ALL, DO 블록 안의 문장,
// 짝보다 앞의 SAVEPOINT로 되돌리는 ROLLBACK TO도 transaction_timeout을 풀지만 보지 않는다. 새 경로별 상한 코드, seed 코드,
// 여러 문서 설정이 상한을 쓸 때, 마이그레이션이 이 문장을 쓸 때 다시 본다
final class DatabaseTimeoutRules {

    /** 마이그레이션과 코드가 올릴 수 있는 가장 긴 문장 상한. 응답 대기 상한(30초)의 절반이다. */
    static final Duration MAX_STATEMENT_TIMEOUT = Duration.ofSeconds(15);

    /** 마이그레이션 한 파일이 락을 쥘 수 있는 누적 시간(db_timeouts/00 결정 4). */
    static final Duration MAX_MIGRATION_TRANSACTION_TIMEOUT = Duration.ofSeconds(10);

    private static final String ADR = "docs/adr/db_timeouts/00_statement_and_socket_timeout.md";

    private static final Pattern LOCAL_SET = Pattern.compile("(?i)\\bSET LOCAL (lock_timeout|statement_timeout)\\b");

    /** psql 세션에서는 LOCAL 없는 SET도 쓴다(CONCURRENTLY는 트랜잭션 밖에서 돌아 SET LOCAL이 듣지 않는다). */
    private static final Pattern RUNBOOK_LOCK_SET =
            Pattern.compile("(?i)\\bSET (?:(?:LOCAL|SESSION) )?(lock_timeout)\\b");

    /** 읽을 수 있는 형식은 {@code = '<n>s'}와 {@code = '<n>ms'}뿐이다. n은 9자리까지라 long 범위를 넘지 않는다. */
    private static final Pattern ASSIGNED_VALUE = Pattern.compile("='((\\d{1,9})(ms|s))'");

    /** LOCAL 없는 SET(ALTER ... SET 포함)은 풀 연결에 남아 다음 요청에 걸린다. */
    private static final Pattern SESSION_LEVEL =
            Pattern.compile("(?i)\\bSET (?:SESSION )?(?:lock_timeout|statement_timeout|transaction_timeout)\\b");

    private static final Pattern TRANSACTION_TIMEOUT = Pattern.compile("(?i)SET LOCAL transaction_timeout\\b(.*)");

    /** 물려받은 값으로 되돌려 누적 상한을 푼다. */
    private static final Pattern RESET_TRANSACTION_TIMEOUT = Pattern.compile("(?i)RESET transaction_timeout\\b.*");

    private static final Pattern LINE_COMMENT = Pattern.compile("--[^\\n]*");

    private static final Pattern SET_CONFIG =
            Pattern.compile("(?i)set_config\\('(?:lock_timeout|statement_timeout|transaction_timeout)'");

    /** set_config로 상한을 거는 운영 파일. 새 파일을 더하려면 값의 순서를 리뷰에서 확인한다. */
    static final Set<Path> SET_CONFIG_FILES = Set.of(
            Path.of("src/main/java/com/nsu/capstone/event/application/EventRegistrationService.java"),
            Path.of("src/main/java/com/nsu/capstone/verification/identity/IdentityVerificationRepository.java"),
            Path.of("src/main/java/com/nsu/capstone/music/MusicTransactions.java"));

    /** 허용한 파일에서 읽을 수 있는 형식. 값은 바인드 변수이고, 세 번째 인자 false(세션 수준)는 쓸 수 없다. */
    private static final Pattern BOUND_LOCAL = Pattern.compile("(?i),(?:\\?\\d*|:\\w+),true\\)");

    /** 트랜잭션 수명 함수가 transaction_timeout을 거는 마이그레이션. 이 파일만 이름이 transaction_timeout인 set_config를 쓴다. */
    private static final Path TRANSACTION_LIFETIME_MIGRATION =
            Path.of("src/main/resources/db/migration/V34__create_performance_video_links.sql");

    private static final Pattern CONCURRENTLY = Pattern.compile("(?i)\\bCONCURRENTLY\\b");

    private static final Pattern STATEMENT_TIMEOUT_OPTION = Pattern.compile("(?i)\\bstatement_timeout\\s*=");

    /** CONCURRENTLY를 금지하는 곳. 런북의 SQL은 사람이 트랜잭션 밖에서 실행하므로 쓸 수 있다. */
    private static final Path MIGRATIONS = Path.of("src/main/resources/db/migration");

    /** 운영자 전용 psql 세션의 SQL이라 lock_timeout 값만 본다. 문장 상한과 세션 수준 설정은 운영자가 정한다. */
    private static final Path RUNBOOK = Path.of("../docs/runbook");

    private DatabaseTimeoutRules() {}

    /** 어긴 곳마다 파일과 값, ADR 경로를 담은 설명 하나. file의 확장자로 읽는 법을, 경로로 허용 대상을 고른다. */
    static List<String> violations(String file, String source) {
        List<String> violations = new ArrayList<>();
        String text = source;
        if (file.endsWith(".properties")) {
            List<String> values = propertyValues(source);
            // 연결 options에서 같은 설정을 두 번 쓰면 PostgreSQL은 뒤의 값을 쓰고, 순서 검사는 앞의 값만 읽는다.
            values.stream()
                    .filter(value ->
                            STATEMENT_TIMEOUT_OPTION.matcher(value).results().count() > 1)
                    .forEach(value -> violations.add(file + ": statement_timeout을 두 번 이상 설정했다: " + value + ". " + ADR));
            // ';'로 나눠 서로 다른 값이 한 문장으로 읽히지 않게 한다.
            text = String.join(";\n", values);
        }
        String content = normalized(text);
        boolean runbook = Path.of(file).normalize().startsWith(RUNBOOK);
        Matcher set = (runbook ? RUNBOOK_LOCK_SET : LOCAL_SET).matcher(content);
        while (set.find()) {
            Matcher assigned = ASSIGNED_VALUE.matcher(content).region(set.end(), content.length());
            if (!assigned.lookingAt()) {
                violations.add(
                        file + ": " + statementFrom(content, set.start()) + " 값을 읽을 수 없다. '<n>s'나 '<n>ms'로 쓴다. " + ADR);
                continue;
            }
            Duration max = set.group(1).equalsIgnoreCase("lock_timeout")
                    ? DatabaseTimeoutValidation.MAX_LOCK_TIMEOUT
                    : MAX_STATEMENT_TIMEOUT;
            long amount = Long.parseLong(assigned.group(2));
            Duration value = assigned.group(3).equals("s") ? Duration.ofSeconds(amount) : Duration.ofMillis(amount);
            if (value.isZero() || value.compareTo(max) > 0) {
                violations.add(file + ": " + set.group(1) + " " + assigned.group(1) + "은 1ms 이상 " + max.toMillis()
                        + "ms 이하여야 한다. " + ADR);
            }
        }
        Matcher session = SESSION_LEVEL.matcher(content);
        while (!runbook && session.find()) {
            violations.add(file + ": " + session.group() + "는 세션 수준 설정이라 쓸 수 없다. " + ADR);
        }
        Matcher setConfig = SET_CONFIG.matcher(content);
        boolean allowed = SET_CONFIG_FILES.contains(Path.of(file).normalize());
        while (!runbook && setConfig.find()) {
            if (Path.of(file).normalize().equals(TRANSACTION_LIFETIME_MIGRATION)) {
                SetConfigCall call = setConfigCall(content, setConfig.start());
                if (!setConfig.group().equalsIgnoreCase("set_config('transaction_timeout'")
                        || !call.lastArgument().equalsIgnoreCase("true")) {
                    violations.add(file + ": " + call.text()
                            + "는 transaction_timeout만 리터럴 true로 쓴다(false는 세션 수준 설정이다). " + ADR);
                }
            } else if (!allowed) {
                violations.add(file + ": " + setConfig.group() + ")를 쓸 수 있는 파일은 " + SET_CONFIG_FILES + "뿐이다. " + ADR);
            } else if (!BOUND_LOCAL
                    .matcher(content)
                    .region(setConfig.end(), content.length())
                    .lookingAt()) {
                violations.add(file + ": " + statementFrom(content, setConfig.start())
                        + "는 바인드 값과 리터럴 true로만 쓴다(false는 세션 수준 설정이다). " + ADR);
            }
        }
        if (Path.of(file).normalize().startsWith(MIGRATIONS)) {
            violations.addAll(transactionTimeoutViolations(file, source));
        }
        if (Path.of(file).normalize().startsWith(MIGRATIONS)
                && source.lines()
                        .filter(line -> !line.strip().startsWith("--"))
                        .anyMatch(line -> CONCURRENTLY.matcher(line).find())) {
            violations.add(file + ": CONCURRENTLY 문장은 마이그레이션에 넣지 않고 런북으로 한다. " + ADR);
        }
        return violations;
    }

    /**
     * 물려받은 타이머는 SET LOCAL로 줄지 않으므로(board_posts/01 "누적 10초를 DB로 강제하는 것"), 값 문장 바로 앞은
     * {@code = 0}이고 {@code = 0} 바로 다음은 값 문장이다.
     */
    private static List<String> transactionTimeoutViolations(String file, String source) {
        List<String> violations = new ArrayList<>();
        List<String> statements =
                List.of(normalized(LINE_COMMENT.matcher(source).replaceAll("")).split(";"));
        String previous = "";
        boolean valueSet = false;
        for (int index = 0; index < statements.size(); index++) {
            String statement = statements.get(index).strip();
            if (RESET_TRANSACTION_TIMEOUT.matcher(statement).matches()) {
                violations.add(file + ": " + statement + "는 누적 상한을 풀어 쓸 수 없다. " + ADR);
            }
            Matcher set = TRANSACTION_TIMEOUT.matcher(statement);
            boolean previousIsZero = previous.equalsIgnoreCase("SET LOCAL transaction_timeout=0");
            previous = statement;
            if (!set.matches()) {
                continue;
            }
            if (set.group(1).equals("=0")) {
                String next = index + 1 < statements.size()
                        ? statements.get(index + 1).strip()
                        : "";
                Matcher nextSet = TRANSACTION_TIMEOUT.matcher(next);
                if (!nextSet.matches() || nextSet.group(1).equals("=0")) {
                    violations.add(file + ": SET LOCAL transaction_timeout = 0 바로 다음에 값을 거는 문장이 없다. " + ADR);
                }
                continue;
            }
            Matcher assigned = ASSIGNED_VALUE.matcher(set.group(1));
            if (!assigned.matches()) {
                violations.add(file + ": " + statement + " 값을 읽을 수 없다. '<n>s'나 '<n>ms'로 쓴다. " + ADR);
                continue;
            }
            if (valueSet) {
                violations.add(file + ": transaction_timeout 값은 한 파일에 한 번만 건다. 다시 걸면 누적 시간이 새로 시작된다. " + ADR);
            }
            valueSet = true;
            if (!previousIsZero) {
                violations.add(file + ": " + statement + " 앞에 SET LOCAL transaction_timeout = 0이 없다."
                        + " 물려받은 타이머가 줄지 않는다. " + ADR);
            }
            long amount = Long.parseLong(assigned.group(2));
            Duration value = assigned.group(3).equals("s") ? Duration.ofSeconds(amount) : Duration.ofMillis(amount);
            if (value.isZero() || value.compareTo(MAX_MIGRATION_TRANSACTION_TIMEOUT) > 0) {
                violations.add(file + ": transaction_timeout " + assigned.group(1) + "은 1ms 이상 "
                        + MAX_MIGRATION_TRANSACTION_TIMEOUT.toMillis() + "ms 이하여야 한다. " + ADR);
            }
        }
        return violations;
    }

    /** 연속 공백과 줄바꿈을 한 칸으로, '(' ')' ',' '=' 둘레는 빈칸 없이 맞춘다. 서식 차이가 아래 정규식을 비켜 가지 않게 한다. */
    private static String normalized(String text) {
        return text.replaceAll("\\s+", " ").replaceAll(" ?([(),=]) ?", "$1");
    }

    /** set_config 호출 하나의 글자와 마지막 최상위 인자. 같은 문장에 호출이 여럿이어도 호출마다 본다. */
    private record SetConfigCall(String text, String lastArgument) {}

    /** start의 set_config( 여는 괄호부터 짝이 맞는 닫는 괄호까지 읽는다. 따옴표 안의 괄호와 쉼표는 세지 않는다. */
    private static SetConfigCall setConfigCall(String content, int start) {
        int open = content.indexOf('(', start);
        int depth = 0;
        int lastArgumentStart = open + 1;
        boolean quoted = false;
        for (int index = open; index < content.length(); index++) {
            char current = content.charAt(index);
            if (current == '\'') {
                quoted = !quoted;
            } else if (quoted) {
                continue;
            } else if (current == '(') {
                depth++;
            } else if (current == ',' && depth == 1) {
                lastArgumentStart = index + 1;
            } else if (current == ')' && --depth == 0) {
                return new SetConfigCall(
                        content.substring(start, index + 1),
                        content.substring(lastArgumentStart, index).strip());
            }
        }
        return new SetConfigCall(content.substring(start), "");
    }

    /** 위반 위치부터 ';' 앞까지. 맞춘 내용은 한 줄이라 길이도 자른다. */
    private static String statementFrom(String content, int start) {
        int end = content.indexOf(';', start);
        return content.substring(start, Math.min(end < 0 ? content.length() : end, start + 80));
    }

    /** Spring처럼 줄 이어쓰기와 이스케이프를 푼 값. */
    private static List<String> propertyValues(String source) {
        Properties properties = new Properties();
        try {
            properties.load(new StringReader(source));
        } catch (IOException exception) {
            throw new UncheckedIOException("설정 파일 내용을 읽지 못했다", exception);
        }
        return properties.stringPropertyNames().stream()
                .map(properties::getProperty)
                .toList();
    }
}

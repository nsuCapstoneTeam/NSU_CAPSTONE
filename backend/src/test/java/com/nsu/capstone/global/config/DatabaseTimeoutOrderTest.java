package com.nsu.capstone.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.event.config.EventRegistrationProperties;
import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.convert.DurationStyle;

/** DB 상한의 순서를 파일로 고정한다(docs/adr/db_timeouts/00 Decision 2·7). */
class DatabaseTimeoutOrderTest {

    private static final String ADR = "docs/adr/db_timeouts/00_statement_and_socket_timeout.md";
    private static final String MIGRATION = "src/main/resources/db/migration/V99__a.sql";
    private static final String V34 = "src/main/resources/db/migration/V34__create_performance_video_links.sql";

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
                "V99__a.sql | SET transaction_timeout = '5s'; | SET transaction_timeout",
                "V99__a.sql | ALTER DATABASE app SET transaction_timeout = '5s'; | SET transaction_timeout",
                "src/main/java/com/nsu/capstone/event/application/EventRegistrationService.java | set_config('statement_timeout', '3s', false) | false"
            })
    void 풀_연결에_남는_세션_수준_설정은_쓸_수_없다(String file, String content, String value) {
        assertSingleViolation(file, content, value);
    }

    /** 물려받은 타이머는 SET LOCAL로 줄지 않으므로 0으로 끈 뒤 건다(board_posts/01 "누적 10초를 DB로 강제하는 것"). */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '"',
            value = {
                "SET LOCAL transaction_timeout = '10s'; | '10s' 앞에",
                "SET LOCAL transaction_timeout = 0; SELECT 1; | 0 바로 다음",
                "SET LOCAL transaction_timeout = 0; | 0 바로 다음",
                "SET LOCAL transaction_timeout = 0; SET LOCAL transaction_timeout = '11s'; | 11s",
                "SET LOCAL transaction_timeout = 0; SET LOCAL transaction_timeout = '0s'; | 0s",
                "SET LOCAL transaction_timeout = 0; SET LOCAL transaction_timeout TO '5s'; | 읽을 수 없다",
                "SET LOCAL transaction_timeout = 0; SET LOCAL transaction_timeout = '10s'; SELECT 1;"
                        + " SET LOCAL transaction_timeout = 0; SET LOCAL transaction_timeout = '10s'; | 한 번만",
                "SELECT set_config('transaction_timeout', '1h', true); | set_config('transaction_timeout'",
                "RESET transaction_timeout; | RESET transaction_timeout"
            })
    void 마이그레이션의_transaction_timeout은_0으로_끈_뒤_10초_이하로_건다(String content, String value) {
        assertSingleViolation(MIGRATION, content, value);
    }

    /** 설명이 배포 직전 확인의 조회 키라 파일을 설명으로 찾는다(board_posts/01 "V33 스케치"). */
    @Test
    void 게시글_분류_인덱스_교체_마이그레이션은_누적_10초를_첫_두_문장으로_건다() throws IOException {
        List<Path> files = filesUnder("src/main/resources/db/migration", "__replace_board_post_category_index.sql");
        assertThat(files).hasSize(1);
        List<String> statements = Stream.of(Files.readString(files.getFirst())
                        .replaceAll("--[^\n]*", "")
                        .split(";"))
                .map(statement -> statement.strip().replaceAll("\\s+", " "))
                .toList();

        assertThat(statements.subList(0, 2))
                .containsExactly("SET LOCAL transaction_timeout = 0", "SET LOCAL transaction_timeout = '10s'");
    }

    @Test
    void 주석의_transaction_timeout은_문장으로_보지_않는다() {
        assertThat(DatabaseTimeoutRules.violations(MIGRATION, """
                        -- transaction_timeout을 건 때부터 10초를 넘으면 끊는다.
                        SET LOCAL transaction_timeout = 0;
                        SET LOCAL transaction_timeout = '10s'; -- 누적 상한
                        SET LOCAL lock_timeout = '3s';
                        """)).isEmpty();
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
    void set_config로_상한을_거는_파일은_정해진_곳뿐이다(String file, String content, String value) {
        assertSingleViolation(file, content, value);
    }

    /** PostgreSQL은 뒤의 값을 쓰는데 순서 검사는 앞의 값을 읽는다. */
    @Test
    void 연결_옵션에_statement_timeout을_두_번_쓰면_거절한다() {
        assertSingleViolation(
                "database.properties",
                "spring.datasource.hikari.data-source-properties.options=-c statement_timeout=10s -c statement_timeout=20s",
                "statement_timeout=20s");
    }

    @Test
    void 읽을_수_없을_만큼_큰_값은_그_문장의_위반으로_남긴다() {
        assertSingleViolation(
                "V99__a.sql", "SET LOCAL lock_timeout = '9223372036854775808ms';", "9223372036854775808ms");
    }

    /** 트랜잭션 수명 함수가 쓰는 V34만 transaction_timeout 전용 set_config를 쓴다(db_timeouts/00 테스트 기준 8-5). */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "SELECT set_config('transaction_timeout', '0', true);",
                "SELECT set_config('transaction_timeout', (extract(epoch FROM max_age) * 1000)::bigint::text, true);"
            })
    void V34는_transaction_timeout의_set_config를_리터럴_true로_쓸_수_있다(String sql) {
        assertThat(DatabaseTimeoutRules.violations(V34, sql)).isEmpty();
    }

    @Test
    void V34도_세션_수준_false는_거절한다() {
        assertSingleViolation(
                V34, "SELECT set_config('transaction_timeout', '0', false);", "set_config('transaction_timeout'");
    }

    @Test
    void V34의_한_문장에_섞인_set_config도_호출마다_세_번째_인자를_본다() {
        assertSingleViolation(
                V34,
                "SELECT set_config('transaction_timeout', '0', false), set_config('transaction_timeout', '1s', true);",
                "set_config('transaction_timeout','0',false)");
    }

    @Test
    void V34도_transaction_timeout_말고는_set_config를_쓸_수_없다() {
        assertSingleViolation(
                V34, "SELECT set_config('statement_timeout', '1s', true);", "set_config('statement_timeout'");
    }

    @Test
    void V34가_아닌_마이그레이션은_transaction_timeout의_set_config도_쓸_수_없다() {
        assertSingleViolation(
                "src/main/resources/db/migration/V99__x.sql",
                "SELECT set_config('transaction_timeout', '0', true);",
                "set_config('transaction_timeout'");
    }

    @Test
    void 이름이_같아도_경로가_다른_파일은_set_config를_쓸_수_없다() {
        assertSingleViolation(
                "src/main/java/com/nsu/capstone/other/EventRegistrationService.java",
                "set_config('lock_timeout', ?1, true)",
                "set_config('lock_timeout'");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '"',
            value = {
                "src/main/java/com/nsu/capstone/event/application/EventRegistrationService.java | set_config('statement_timeout', '60s', true) | '60s'",
                "src/main/java/com/nsu/capstone/event/application/EventRegistrationService.java | set_config('statement_timeout', ?1, 'false') | 'false'",
                "src/main/java/com/nsu/capstone/verification/identity/IdentityVerificationRepository.java | set_config('lock_timeout', :limit, ?2) | ?2"
            })
    void 정해진_파일의_set_config도_바인드_값과_리터럴_true만_쓴다(String file, String content, String value) {
        assertSingleViolation(file, content, value);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "SELECT set_config ('statement_timeout', '0', false);",
                "SELECT set_config\n(\n  'statement_timeout' , '0', false);",
                "SET\n  statement_timeout = '0';",
                "SET LOCAL  lock_timeout\n=\n'6s';"
            })
    void 공백과_줄바꿈이_달라도_같은_문장으로_본다(String sql) {
        assertThat(DatabaseTimeoutRules.violations("V99__a.sql", sql))
                .singleElement()
                .asString()
                .contains("V99__a.sql", ADR);
    }

    @Test
    void 설정_파일은_줄_이어쓰기를_합친_값으로_본다() {
        assertSingleViolation(
                "application.properties",
                "spring.flyway.init-sqls=SET \\\n  statement_timeout = '0'",
                "SET statement_timeout");
    }

    /** 런북은 운영자 전용 psql 세션이고 15초를 넘는 작업을 맡는다(ADR 테스트 기준 8-3·8-4). */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "SET lock_timeout = '5s';",
                "SET LOCAL statement_timeout = '60s';",
                "SET statement_timeout = '60s';",
                "SELECT set_config('statement_timeout', '60s', false);"
            })
    void 런북에는_문장_상한과_세션_수준_설정_금지를_적용하지_않는다(String sql) {
        assertThat(DatabaseTimeoutRules.violations("../docs/runbook/maintenance.sql", sql))
                .isEmpty();
    }

    /** CONCURRENTLY는 트랜잭션 밖에서 돌아 SET LOCAL이 듣지 않으므로 런북은 세션 수준 SET을 쓴다. */
    @ParameterizedTest
    @ValueSource(strings = {"SET lock_timeout = '6s';", "SET SESSION lock_timeout = '6s';"})
    void 런북의_세션_수준_lock_timeout도_5초_이하다(String sql) {
        assertSingleViolation("../docs/runbook/maintenance.sql", sql, "6s");
    }

    @Test
    void 런북의_sql_파일에서는_CONCURRENTLY를_쓸_수_있다() {
        assertThat(DatabaseTimeoutRules.violations(
                        "../docs/runbook/maintenance.sql", "CREATE INDEX CONCURRENTLY i ON t (c);"))
                .isEmpty();
    }

    @Test
    void 런북은_md와_sql_파일을_모두_검사한다(@TempDir Path directory) throws IOException {
        Path guide = Files.writeString(directory.resolve("guide.md"), "");
        Path script = Files.writeString(directory.resolve("maintenance.sql"), "");

        assertThat(runbookFiles(directory)).containsExactlyInAnyOrder(guide, script);
    }

    @Test
    void 런북이_하나만_바뀌어도_test가_다시_실행된다() throws IOException {
        assertThat(Files.readString(Path.of("build.gradle"))).contains("inputs.dir('../docs/runbook')");
    }

    /** SPRING_FLYWAY_URL 같은 환경 변수가 테스트 컨텍스트의 Flyway를 외부 DB로 보내지 못하게 한다. */
    @Test
    void test_JVM에는_SPRING_FLYWAY_환경_변수를_넘기지_않는다() throws IOException {
        assertThat(Files.readString(Path.of("build.gradle")).lines().map(String::strip))
                .contains("environment.keySet().removeIf { it.startsWith('SPRING_FLYWAY_') }");
    }

    @Test
    void 마이그레이션에는_CONCURRENTLY를_쓰지_않는다() {
        assertSingleViolation(MIGRATION, "CREATE INDEX CONCURRENTLY i ON t (c);", "CONCURRENTLY");
    }

    @Test
    void CONCURRENTLY가_든_식별자는_거절하지_않는다() {
        assertThat(DatabaseTimeoutRules.violations(MIGRATION, "CREATE TABLE sample (concurrently_processed boolean);"))
                .isEmpty();
    }

    @Test
    void 주석_줄의_CONCURRENTLY는_보지_않는다() {
        assertThat(DatabaseTimeoutRules.violations(MIGRATION, "-- CONCURRENTLY는 런북으로\nSELECT 1;"))
                .isEmpty();
    }

    @Test
    void 설정_파일의_문장_상한과_응답_대기_상한이_순서를_지킨다() throws IOException {
        assertDatabaseTimeouts(properties(Path.of("src/main/resources/config/database.properties")));
    }

    /** socketTimeout은 초 단위라 ms 값을 적어도 순서는 맞는다(ADR 테스트 기준 8-1). */
    @Test
    void 순서는_맞아도_채택_값과_다른_설정은_거절한다() {
        Properties database = new Properties();
        database.setProperty("spring.datasource.hikari.data-source-properties.options", "-c statement_timeout=10s");
        database.setProperty("spring.datasource.hikari.data-source-properties.socketTimeout", "30000");

        assertThatThrownBy(() -> assertDatabaseTimeouts(database))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("socketTimeout은 30000ms여야 한다(현재 30000000ms)");
    }

    private static void assertDatabaseTimeouts(Properties database) {
        String options = database.getProperty("spring.datasource.hikari.data-source-properties.options", "");
        Matcher statement = Pattern.compile("-c statement_timeout=(\\d+m?s)").matcher(options);
        assertThat(statement.find())
                .as("options에 statement_timeout이 있어야 한다. %s", ADR)
                .isTrue();
        Duration statementTimeout = DurationStyle.detectAndParse(statement.group(1));
        Duration socketTimeout = Duration.ofSeconds(Long.parseLong(
                database.getProperty("spring.datasource.hikari.data-source-properties.socketTimeout", "0")));

        assertThat(statementTimeout)
                .as("잠금 대기 상한 < 문장 상한. %s", ADR)
                .isGreaterThan(DatabaseTimeoutValidation.MAX_LOCK_TIMEOUT);
        assertThat(socketTimeout)
                .as("문장 상한 x 2 <= 응답 대기 상한. %s", ADR)
                .isGreaterThanOrEqualTo(statementTimeout.multipliedBy(2))
                .isGreaterThanOrEqualTo(DatabaseTimeoutRules.MAX_STATEMENT_TIMEOUT.multipliedBy(2));
        DatabaseTimeoutValidation.check(statementTimeout, socketTimeout);
    }

    @Test
    void 레포의_코드와_설정과_마이그레이션과_런북은_상한_규칙을_지킨다() throws IOException {
        List<Path> files = new ArrayList<>();
        files.addAll(filesUnder("src/main/java", ".java"));
        // spring.flyway.init-sqls나 connection-init-sql로 거는 상한은 풀 연결에 남는다.
        files.addAll(filesUnder("src/main/resources", ".properties"));
        files.addAll(filesUnder("src/main/resources/db/migration", ".sql"));
        files.addAll(runbookFiles(Path.of("../docs/runbook")));

        List<String> violations = new ArrayList<>();
        for (Path file : files) {
            violations.addAll(DatabaseTimeoutRules.violations(file.toString(), Files.readString(file)));
        }

        assertThat(violations).isEmpty();
    }

    @Test
    void set_config로_상한을_거는_파일의_값은_5초_이하다() throws IOException {
        List<Duration> limits = new ArrayList<>();
        limits.add(new Binder(new MapConfigurationPropertySource())
                .bindOrCreate("event.registration", EventRegistrationProperties.class)
                .dbTimeout());
        for (Path file : filesUnder("src/main/resources", ".properties")) {
            String configured = properties(file).getProperty("event.registration.db-timeout");
            if (configured != null) {
                limits.add(DurationStyle.detectAndParse(configured));
            }
        }
        Matcher identity = Pattern.compile("DB_TIME_LIMIT = \"(\\d+m?s)\"")
                .matcher(Files.readString(Path.of(
                        "src/main/java/com/nsu/capstone/verification/identity/IdentityVerificationRepository.java")));
        assertThat(identity.find())
                .as("IdentityVerificationRepository의 DB_TIME_LIMIT을 읽는다. %s", ADR)
                .isTrue();
        limits.add(DurationStyle.detectAndParse(identity.group(1)));
        // 곡 쓰기의 잠금 대기 값은 쓰기 마감(music.write-wait)까지 남은 시간이다
        List<Duration> musicWriteWaits = new ArrayList<>();
        for (Path file : filesUnder("src/main/resources", ".properties")) {
            String configured = properties(file).getProperty("music.write-wait");
            if (configured != null) {
                musicWriteWaits.add(DurationStyle.detectAndParse(configured));
            }
        }
        assertThat(musicWriteWaits).as("music.write-wait 설정을 읽는다. %s", ADR).isNotEmpty();
        limits.addAll(musicWriteWaits);

        assertThat(limits)
                .as("set_config로 거는 상한. %s", ADR)
                .allSatisfy(limit ->
                        assertThat(limit).isBetween(Duration.ofMillis(1), DatabaseTimeoutValidation.MAX_LOCK_TIMEOUT));
    }

    /** 위 검사는 DB_TIME_LIMIT 선언만 읽으므로, set_config의 :limit에 그 상수를 넘기는지도 본다. */
    @Test
    void 본인확인의_set_config에는_검사한_상수를_바인딩한다() throws IOException {
        String source = Files.readString(
                Path.of("src/main/java/com/nsu/capstone/verification/identity/IdentityVerificationRepository.java"));

        assertThat(Pattern.compile("\\.param\\(\\s*\"limit\",\\s*([^)]*)\\)")
                        .matcher(source)
                        .results()
                        .map(result -> result.group(1)))
                .containsExactly("DB_TIME_LIMIT");
    }

    private static List<Path> runbookFiles(Path directory) throws IOException {
        return filesUnder(directory.toString(), ".md", ".sql");
    }

    private static Properties properties(Path file) throws IOException {
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file)) {
            properties.load(reader);
        }
        return properties;
    }

    /** 검사 대상이 없으면 규칙이 아무것도 보지 않고 통과하므로 실패한다. */
    private static List<Path> filesUnder(String directory, String... extensions) throws IOException {
        try (Stream<Path> paths = Files.walk(Path.of(directory))) {
            List<Path> files = paths.filter(path -> Stream.of(extensions).anyMatch(path.toString()::endsWith))
                    .toList();
            assertThat(files).as(directory).isNotEmpty();
            return files;
        }
    }

    private static void assertSingleViolation(String file, String content, String value) {
        assertThat(DatabaseTimeoutRules.violations(file, content))
                .singleElement()
                .asString()
                .contains(file, value, ADR);
    }
}

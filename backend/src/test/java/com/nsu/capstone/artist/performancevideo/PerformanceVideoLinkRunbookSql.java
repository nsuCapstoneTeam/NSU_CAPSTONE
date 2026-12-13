package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * runbook의 sql 블록(공연 영상 링크 절과 외부 계정 절 시험이 함께 쓴다)을 psql처럼 읽어 JDBC로 돌린다. psql은 {@code \bind :a :b \g} 줄을 만나면
 * 앞 문장의 {@code $1}, {@code $2}를 그 변수의 값으로 서버에 따로 넘긴다(값이 문장에 붙지 않는다, ADR external_links/01 13번). 여기서도 {@code
 * $n}을 {@code ?}로 바꾸고 변수 값을 PreparedStatement 매개변수로 넣는다. {@code \set}·{@code \prompt} 줄은 읽지 않고, 값은 호출한 쪽이 준다.
 */
public final class PerformanceVideoLinkRunbookSql {

    private static final Path RUNBOOK = Paths.get("../docs/runbook/external_account_takedown.md");
    private static final Pattern PARAMETER = Pattern.compile("\\$(\\d+)");

    /**
     * 한 번에 서버로 보내는 덩어리. {@code bindNames}가 비면 매개변수 없이 보내는 문장들이고, 있으면 {@code \bind} 줄이 붙은 문장 하나다.
     * {@code gset}이면 {@code \bind … \gset}으로 결과 한 줄의 열을 psql 변수에 담는 문장이고, 그중 {@code input_ok}를 받는 것이
     * {@code checksInput}인 형식 확인 문장이다. {@code guards}는 이 덩어리를 실행하려면 참이어야 하는 {@code \if} 변수들이다("이름", 반대
     * 가지는 "!이름"). {@code directive}가 있으면 SQL 없이 {@code \set}·{@code \echo}만 하는 덩어리다.
     */
    public record Step(
            String sql,
            List<String> bindNames,
            boolean checksInput,
            List<String> guards,
            boolean gset,
            Directive directive) {

        Step(String sql, List<String> bindNames) {
            this(sql, bindNames, false);
        }

        public Step(String sql, List<String> bindNames, boolean checksInput) {
            this(sql, bindNames, checksInput, List.of(), checksInput, null);
        }

        Step withSql(String changed) {
            return new Step(changed, bindNames, checksInput, guards, gset, directive);
        }
    }

    /** {@code \set 이름 값}({@code kind}가 set) 또는 {@code \echo 글}({@code kind}가 echo, 글은 {@code value}). */
    public record Directive(String kind, String name, String value) {}

    private PerformanceVideoLinkRunbookSql() {}

    static List<Step> lookupSteps() throws IOException {
        return steps(rawBlock("### 공연 영상 링크 찾기"));
    }

    static List<Step> takedownSteps() throws IOException {
        return steps(rawBlock("### 공연 영상 링크 신고 처리 SQL"));
    }

    /** "기록 만료 정리(앱 롤백 중)" 절의 SQL을 한 연결에서 끝까지 돌린다. */
    static void expiredCleanup(JdbcTemplate jdbc) throws IOException {
        List<Step> steps = steps(rawBlock("### 공연 영상 링크 기록 만료 정리(앱 롤백 중)"));
        jdbc.execute((ConnectionCallback<List<Map<String, String>>>) connection -> run(connection, steps, Map.of()));
    }

    /** 제목 아래 첫 sql 블록의 본문. {@code \set}·{@code \bind} 줄도 그대로 둔다. */
    public static String rawBlock(String heading) throws IOException {
        String runbook = Files.readString(RUNBOOK);
        int start = runbook.indexOf(heading);
        assertThat(start).as("runbook의 '" + heading + "'").isNotNegative();
        int open = runbook.indexOf("```sql\n", start);
        assertThat(open).as("'" + heading + "' 아래 sql 블록").isNotNegative();
        int close = runbook.indexOf("```", open + 7);
        return runbook.substring(open + 7, close);
    }

    /**
     * sql 블록 본문을 {@code \bind} 줄과 {@code \if}·{@code \else}·{@code \endif}·{@code \set}·{@code \echo} 줄 기준으로 나눈다.
     * {@code \bind} 앞 문장은 그 앞의 마지막 {@code ;} 뒤부터다. 덩어리마다 그때 열려 있던 {@code \if} 변수를 guards로 단다.
     */
    public static List<Step> steps(String block) {
        List<Step> steps = new ArrayList<>();
        List<String[]> open = new ArrayList<>();
        StringBuilder pending = new StringBuilder();
        for (String line : block.lines().toList()) {
            if (line.startsWith("\\bind ")) {
                List<String> names = new ArrayList<>();
                for (String token : line.trim().split("\\s+")) {
                    if (token.startsWith(":")) {
                        names.add(token.substring(1));
                    }
                }
                String text = pending.toString();
                int cut = text.lastIndexOf(';') + 1;
                if (cut > 0) {
                    steps.add(new Step(text.substring(0, cut), List.of(), false, guards(open), false, null));
                }
                boolean gset = line.contains("\\gset");
                String statement = text.substring(cut);
                steps.add(new Step(
                        statement, names, gset && statement.contains("AS input_ok"), guards(open), gset, null));
                pending.setLength(0);
            } else if (line.startsWith("\\if ")) {
                flush(steps, pending, open);
                open.add(new String[] {line.substring(4).trim().replaceFirst("^:", ""), ""});
            } else if (line.startsWith("\\else")) {
                flush(steps, pending, open);
                String[] top = open.get(open.size() - 1);
                top[1] = top[1].isEmpty() ? "!" : "";
            } else if (line.startsWith("\\endif")) {
                flush(steps, pending, open);
                open.remove(open.size() - 1);
            } else if (line.startsWith("\\set ") && !line.startsWith("\\set ON_ERROR_STOP")) {
                flush(steps, pending, open);
                String[] parts = line.trim().split("\\s+", 3);
                steps.add(directive(open, new Directive("set", parts[1], parts[2])));
            } else if (line.startsWith("\\echo ")) {
                flush(steps, pending, open);
                steps.add(directive(
                        open, new Directive("echo", "", line.substring(6).trim())));
            } else if (!line.startsWith("\\")) {
                pending.append(line).append('\n');
            }
        }
        flush(steps, pending, open);
        return steps;
    }

    private static void flush(List<Step> steps, StringBuilder pending, List<String[]> open) {
        if (!pending.toString().isBlank()) {
            steps.add(new Step(pending.toString(), List.of(), false, guards(open), false, null));
        }
        pending.setLength(0);
    }

    private static Step directive(List<String[]> open, Directive directive) {
        return new Step("", List.of(), false, guards(open), false, directive);
    }

    private static List<String> guards(List<String[]> open) {
        return open.stream().map(entry -> entry[1] + entry[0]).toList();
    }

    /** 문서의 {@code SET LOCAL lock_timeout = '5s'}를 시험이 기다릴 수 있는 시간으로 바꾼다. */
    public static List<Step> withLockTimeout(List<Step> steps, String lockTimeout) {
        return steps.stream()
                .map(step ->
                        step.withSql(step.sql().replace("lock_timeout = '5s'", "lock_timeout = '" + lockTimeout + "'")))
                .toList();
    }

    static List<Step> withoutCommit(List<Step> steps) {
        return steps.stream()
                .map(step -> step.withSql(step.sql().replace("COMMIT;", "")))
                .toList();
    }

    /** 새 신고 처리 ID를 runbook "신고 처리 ID 만들기" 절의 SQL로 만든다. */
    static String newTakedownId(JdbcTemplate jdbc) throws IOException {
        List<Step> steps = steps(rawBlock("### 공연 영상 링크 신고 처리 ID 만들기"));
        List<Map<String, String>> rows = jdbc.execute(
                (ConnectionCallback<List<Map<String, String>>>) connection -> run(connection, steps, Map.of()));
        assertThat(rows).as("신고 처리 ID 만들기 결과").hasSize(1);
        return rows.get(0).get("takedown_id");
    }

    /** 새 신고 처리 ID로 신고 처리 SQL을 한 연결에서 끝까지 돌리고 모든 결과 줄을 돌려준다. 영상 전체가 대상이면 "ALL"이다. */
    static List<Map<String, String>> takedown(JdbcTemplate jdbc, String platform, String videoId, String targetArtistId)
            throws IOException {
        return takedown(jdbc, UUID.randomUUID().toString(), platform, videoId, targetArtistId);
    }

    /** 접수 기록의 신고 처리 ID로 신고 처리 SQL을 돌린다. 같은 ID로 다시 실행하는 것도 이것이다. */
    static List<Map<String, String>> takedown(
            JdbcTemplate jdbc, String takedownId, String platform, String videoId, String targetArtistId)
            throws IOException {
        return takedown(jdbc, takedownId, platform, videoId, targetArtistId, new ArrayList<>());
    }

    /** 위와 같고, {@code \echo}로 낸 안내 글을 {@code echoes}에 모은다. */
    static List<Map<String, String>> takedown(
            JdbcTemplate jdbc,
            String takedownId,
            String platform,
            String videoId,
            String targetArtistId,
            List<String> echoes)
            throws IOException {
        List<Step> steps = takedownSteps();
        Map<String, String> variables = takedownVariables(takedownId, platform, videoId, targetArtistId);
        return jdbc.execute((ConnectionCallback<List<Map<String, String>>>)
                connection -> run(connection, steps, variables, echoes));
    }

    static List<Map<String, String>> lookup(JdbcTemplate jdbc, String platform, String videoId) throws IOException {
        List<Step> steps = lookupSteps();
        Map<String, String> variables = Map.of("platform", platform, "video_id", videoId);
        return jdbc.execute(
                (ConnectionCallback<List<Map<String, String>>>) connection -> run(connection, steps, variables));
    }

    /** "신고 처리 기록 찾기" 절(읽기 전용)의 SQL을 플랫폼과 영상 ID로 돌린다. 기록을 `recorded_at` 순으로 돌려준다. */
    static List<Map<String, String>> takedownRecords(JdbcTemplate jdbc, String platform, String videoId)
            throws IOException {
        List<Step> steps = steps(rawBlock("### 공연 영상 링크 신고 처리 기록 찾기"));
        Map<String, String> variables = Map.of("platform", platform, "video_id", videoId);
        return jdbc.execute(
                (ConnectionCallback<List<Map<String, String>>>) connection -> run(connection, steps, variables));
    }

    static Map<String, String> takedownVariables(String platform, String videoId, String targetArtistId) {
        return takedownVariables(UUID.randomUUID().toString(), platform, videoId, targetArtistId);
    }

    static Map<String, String> takedownVariables(
            String takedownId, String platform, String videoId, String targetArtistId) {
        return Map.of(
                "takedown_id",
                takedownId,
                "platform",
                platform,
                "video_id",
                videoId,
                "target_artist_id",
                targetArtistId);
    }

    /**
     * 단계를 차례로 돌린다. 실패하면 psql에서 운영자가 하듯 ROLLBACK하고 예외를 올린다(BEGIN 뒤에 실패한 채 풀로 돌려보내지 않는다). 값이 없는 변수를
     * 넘긴 {@code \bind}는 시험 실패다.
     */
    public static List<Map<String, String>> run(Connection connection, List<Step> steps, Map<String, String> variables)
            throws SQLException {
        return run(connection, steps, variables, new ArrayList<>());
    }

    /** {@link #run(Connection, List, Map)}과 같고, {@code \echo}로 낸 안내 글을 {@code echoes}에 모은다. */
    public static List<Map<String, String>> run(
            Connection connection, List<Step> steps, Map<String, String> variables, List<String> echoes)
            throws SQLException {
        try {
            return runInSession(connection, steps, variables, echoes);
        } catch (SQLException e) {
            try (Statement rollback = connection.createStatement()) {
                rollback.execute("ROLLBACK");
            }
            throw e;
        }
    }

    /** {@link #run}과 같지만 실패해도 ROLLBACK하지 않는다. 운영자가 대화형 psql에서 실패한 채 다시 붙여 넣는 상황을 그대로 만든다. */
    static List<Map<String, String>> runInSession(
            Connection connection, List<Step> steps, Map<String, String> variables) throws SQLException {
        return runInSession(connection, steps, variables, new ArrayList<>());
    }

    static List<Map<String, String>> runInSession(
            Connection connection, List<Step> steps, Map<String, String> variables, List<String> echoes)
            throws SQLException {
        return execute(connection, steps, new HashMap<>(variables), echoes);
    }

    /**
     * 한 psql 세션을 나눠 돌린다. {@code sessionVariables}(바꿀 수 있는 맵)가 단계 사이에 이어져 \set·\gset으로 정한 변수가 다음 호출에서도 남는다. 실패하면
     * {@link #run}처럼 ROLLBACK하고 예외를 올린다.
     */
    static List<Map<String, String>> runContinuing(
            Connection connection, List<Step> steps, Map<String, String> sessionVariables) throws SQLException {
        try {
            return execute(connection, steps, sessionVariables, new ArrayList<>());
        } catch (SQLException e) {
            try (Statement rollback = connection.createStatement()) {
                rollback.execute("ROLLBACK");
            }
            throw e;
        }
    }

    private static List<Map<String, String>> execute(
            Connection connection, List<Step> steps, Map<String, String> psqlVariables, List<String> echoes)
            throws SQLException {
        List<Map<String, String>> rows = new ArrayList<>();
        for (Step step : steps) {
            if (!guardsHold(step, psqlVariables)) {
                continue;
            }
            Directive directive = step.directive();
            if (directive != null) {
                if (directive.kind().equals("set")) {
                    psqlVariables.put(directive.name(), directive.value());
                } else {
                    echoes.add(directive.value());
                }
            } else if (step.gset()) {
                // psql은 \gset으로 결과 한 줄의 열을 변수에 담는다. 형식 확인이 거짓이면 \if 안의 나머지 문장은 건너뛴다
                setVariables(connection, step, psqlVariables);
                if (step.checksInput() && !isTrue(psqlVariables.get("input_ok"))) {
                    return rows;
                }
            } else if (step.bindNames().isEmpty()) {
                try (Statement statement = connection.createStatement()) {
                    collect(statement, statement.execute(step.sql()), rows);
                }
            } else {
                List<String> values = new ArrayList<>();
                String sql = bindParameters(step, psqlVariables, values);
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    for (int index = 0; index < values.size(); index++) {
                        statement.setString(index + 1, values.get(index));
                    }
                    collect(statement, statement.execute(), rows);
                }
            }
        }
        return rows;
    }

    private static boolean guardsHold(Step step, Map<String, String> psqlVariables) {
        for (String guard : step.guards()) {
            boolean negated = guard.startsWith("!");
            String name = negated ? guard.substring(1) : guard;
            assertThat(psqlVariables).as("\\if :" + name + "에 쓰는 변수").containsKey(name);
            if (isTrue(psqlVariables.get(name)) == negated) {
                return false;
            }
        }
        return true;
    }

    private static boolean isTrue(String value) {
        return value != null && List.of("t", "true", "on", "1", "yes").contains(value.toLowerCase());
    }

    private static void setVariables(Connection connection, Step step, Map<String, String> psqlVariables)
            throws SQLException {
        List<String> values = new ArrayList<>();
        String sql = bindParameters(step, psqlVariables, values);
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int index = 0; index < values.size(); index++) {
                statement.setString(index + 1, values.get(index));
            }
            try (ResultSet result = statement.executeQuery()) {
                assertThat(result.next()).as("\\gset 문장은 한 줄을 돌려준다").isTrue();
                for (int column = 1; column <= result.getMetaData().getColumnCount(); column++) {
                    psqlVariables.put(result.getMetaData().getColumnLabel(column), result.getString(column));
                }
            }
        }
    }

    /** {@code $n}을 {@code ?}로 바꾸고, 나온 순서대로 {@code \bind}의 n번째 변수 값을 {@code values}에 담는다. */
    private static String bindParameters(Step step, Map<String, String> variables, List<String> values) {
        Matcher parameter = PARAMETER.matcher(step.sql());
        StringBuilder sql = new StringBuilder();
        while (parameter.find()) {
            int number = Integer.parseInt(parameter.group(1));
            assertThat(number)
                    .as("\\bind가 넘기는 매개변수 수")
                    .isBetween(1, step.bindNames().size());
            String name = step.bindNames().get(number - 1);
            assertThat(variables).as("\\bind :" + name + "에 줄 값").containsKey(name);
            values.add(variables.get(name));
            parameter.appendReplacement(sql, "?");
        }
        parameter.appendTail(sql);
        return sql.toString();
    }

    private static void collect(Statement statement, boolean hasResultSet, List<Map<String, String>> rows)
            throws SQLException {
        while (hasResultSet || statement.getUpdateCount() != -1) {
            if (hasResultSet) {
                try (ResultSet result = statement.getResultSet()) {
                    while (result.next()) {
                        Map<String, String> row = new LinkedHashMap<>();
                        for (int column = 1; column <= result.getMetaData().getColumnCount(); column++) {
                            row.put(result.getMetaData().getColumnLabel(column), result.getString(column));
                        }
                        rows.add(row);
                    }
                }
            }
            hasResultSet = statement.getMoreResults();
        }
    }
}

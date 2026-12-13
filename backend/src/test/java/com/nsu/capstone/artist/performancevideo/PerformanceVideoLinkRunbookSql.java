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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * runbook "공연 영상 링크 찾기"·"공연 영상 링크 신고 처리 SQL" 절의 sql 블록을 psql처럼 읽어 JDBC로 돌린다. psql은 {@code \bind :a :b \g} 줄을 만나면
 * 앞 문장의 {@code $1}, {@code $2}를 그 변수의 값으로 서버에 따로 넘긴다(값이 문장에 붙지 않는다, ADR external_links/01 13번). 여기서도 {@code
 * $n}을 {@code ?}로 바꾸고 변수 값을 PreparedStatement 매개변수로 넣는다. {@code \set}·{@code \prompt} 줄은 읽지 않고, 값은 호출한 쪽이 준다.
 */
final class PerformanceVideoLinkRunbookSql {

    private static final Path RUNBOOK = Paths.get("../docs/runbook/external_account_takedown.md");
    private static final Pattern PARAMETER = Pattern.compile("\\$(\\d+)");

    /** 한 번에 서버로 보내는 덩어리. {@code bindNames}가 비면 매개변수 없이 보내는 문장들이고, 있으면 {@code \bind} 줄이 붙은 문장 하나다. */
    record Step(String sql, List<String> bindNames) {}

    private PerformanceVideoLinkRunbookSql() {}

    static List<Step> lookupSteps() throws IOException {
        return steps(rawBlock("### 공연 영상 링크 찾기"));
    }

    static List<Step> takedownSteps() throws IOException {
        return steps(rawBlock("### 공연 영상 링크 신고 처리 SQL"));
    }

    static List<Step> verifySteps() throws IOException {
        return steps(rawBlock("### 공연 영상 링크 신고 처리 뒤 확인"));
    }

    /** "기록 만료 정리(앱 롤백 중)" 절의 SQL을 한 연결에서 끝까지 돌린다. */
    static void expiredCleanup(JdbcTemplate jdbc) throws IOException {
        List<Step> steps = steps(rawBlock("### 공연 영상 링크 기록 만료 정리(앱 롤백 중)"));
        jdbc.execute((ConnectionCallback<List<Map<String, String>>>) connection -> run(connection, steps, Map.of()));
    }

    /** "신고 처리 뒤 확인" 절의 확인 SQL을 신고 처리 기록 ID 하나로 돌린다. */
    static List<Map<String, String>> verify(JdbcTemplate jdbc, Object takedownId) throws IOException {
        List<Step> steps = verifySteps();
        Map<String, String> variables = Map.of("takedown_id", takedownId.toString());
        return jdbc.execute(
                (ConnectionCallback<List<Map<String, String>>>) connection -> run(connection, steps, variables));
    }

    /** "신고 처리 뒤 확인" 절의 대상 아티스트 상태 조회. 절 안의 들여쓴 두 번째 sql 블록이다. */
    static List<Map<String, String>> targetStatus(JdbcTemplate jdbc, String targetArtistId) throws IOException {
        String runbook = Files.readString(RUNBOOK);
        int query = runbook.indexOf("SELECT status FROM users");
        assertThat(query).as("runbook의 대상 상태 조회").isNotNegative();
        int open = runbook.lastIndexOf("```sql\n", query) + 7;
        List<Step> steps =
                steps(runbook.substring(open, runbook.indexOf("```", open)).stripIndent());
        Map<String, String> variables = Map.of("target_artist_id", targetArtistId);
        return jdbc.execute(
                (ConnectionCallback<List<Map<String, String>>>) connection -> run(connection, steps, variables));
    }

    /** 제목 아래 첫 sql 블록의 본문. {@code \set}·{@code \bind} 줄도 그대로 둔다. */
    static String rawBlock(String heading) throws IOException {
        String runbook = Files.readString(RUNBOOK);
        int start = runbook.indexOf(heading);
        assertThat(start).as("runbook의 '" + heading + "'").isNotNegative();
        int open = runbook.indexOf("```sql\n", start);
        assertThat(open).as("'" + heading + "' 아래 sql 블록").isNotNegative();
        int close = runbook.indexOf("```", open + 7);
        return runbook.substring(open + 7, close);
    }

    /** sql 블록 본문을 {@code \bind} 줄 기준으로 나눈다. {@code \bind} 앞 문장은 그 앞의 마지막 {@code ;} 뒤부터다. */
    static List<Step> steps(String block) {
        List<Step> steps = new ArrayList<>();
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
                    steps.add(new Step(text.substring(0, cut), List.of()));
                }
                steps.add(new Step(text.substring(cut), names));
                pending.setLength(0);
            } else if (!line.startsWith("\\")) {
                pending.append(line).append('\n');
            }
        }
        if (!pending.toString().isBlank()) {
            steps.add(new Step(pending.toString(), List.of()));
        }
        return steps;
    }

    static List<Step> withoutCommit(List<Step> steps) {
        return steps.stream()
                .map(step -> new Step(step.sql().replace("COMMIT;", ""), step.bindNames()))
                .toList();
    }

    /** 신고 처리 SQL을 한 연결에서 끝까지 돌리고 모든 결과 줄을 돌려준다. 대상 아티스트가 없으면 빈 문자열이다. */
    static List<Map<String, String>> takedown(JdbcTemplate jdbc, String platform, String videoId, String targetArtistId)
            throws IOException {
        List<Step> steps = takedownSteps();
        Map<String, String> variables = takedownVariables(platform, videoId, targetArtistId);
        return jdbc.execute(
                (ConnectionCallback<List<Map<String, String>>>) connection -> run(connection, steps, variables));
    }

    static List<Map<String, String>> lookup(JdbcTemplate jdbc, String platform, String videoId) throws IOException {
        List<Step> steps = lookupSteps();
        Map<String, String> variables = Map.of("platform", platform, "video_id", videoId);
        return jdbc.execute(
                (ConnectionCallback<List<Map<String, String>>>) connection -> run(connection, steps, variables));
    }

    static Map<String, String> takedownVariables(String platform, String videoId, String targetArtistId) {
        return Map.of("platform", platform, "video_id", videoId, "target_artist_id", targetArtistId);
    }

    /**
     * 단계를 차례로 돌린다. 실패하면 psql에서 운영자가 하듯 ROLLBACK하고 예외를 올린다(BEGIN 뒤에 실패한 채 풀로 돌려보내지 않는다). 값이 없는 변수를
     * 넘긴 {@code \bind}는 시험 실패다.
     */
    static List<Map<String, String>> run(Connection connection, List<Step> steps, Map<String, String> variables)
            throws SQLException {
        try {
            return runInSession(connection, steps, variables);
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
        List<Map<String, String>> rows = new ArrayList<>();
        for (Step step : steps) {
            if (step.bindNames().isEmpty()) {
                try (Statement statement = connection.createStatement()) {
                    collect(statement, statement.execute(step.sql()), rows);
                }
            } else {
                List<String> values = new ArrayList<>();
                String sql = bindParameters(step, variables, values);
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

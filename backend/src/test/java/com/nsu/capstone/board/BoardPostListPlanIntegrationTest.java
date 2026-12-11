package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.StatementCountingConfiguration;
import com.nsu.capstone.StatementLog;
import com.nsu.capstone.board.application.BoardCategory;
import com.nsu.capstone.identity.domain.User;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;

/**
 * 목록 문장의 generic plan이 분류마다 그 분류의 부분 인덱스를 거르지 않고 정방향으로 읽는다(14 게시판 API §10 "목록의 실행 계획",
 * ADR board_posts/01 "분류마다 부분 인덱스(V33)"). 인덱스 선택만 보고 시간과 버퍼는 보지 않는다.
 */
@Import(StatementCountingConfiguration.class)
class BoardPostListPlanIntegrationTest extends BoardPostIntegrationTestBase {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\?");

    @Autowired
    StatementLog statementLog;

    @Autowired
    PostgreSQLContainer postgres;

    /** 3만 행(10% 지움). 살아 있는 행이 ANALYZE 표본(기본 3만 행)보다 적어 통계가 실행마다 같다. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '"',
            value = {
                "모집 다음 쪽 cursor 바로 아래에 자유 글 구간"
                        + " | CASE WHEN g % 5 = 0 AND (g <= 22500 OR g > 29900) THEN 'RECRUITMENT' ELSE 'FREE' END",
                "자유 다음 쪽 cursor 바로 아래에 모집 글 구간"
                        + " | CASE WHEN (g > 22500 AND g <= 29900) OR (g <= 22500 AND g % 5 = 0)"
                        + " OR (g > 29900 AND g % 5 <> 0) THEN 'RECRUITMENT' ELSE 'FREE' END"
            })
    void 목록_문장은_Limit_바로_아래에서_그_분류의_인덱스를_거르지_않고_정방향으로_읽는다(String data, String category) throws Exception {
        User reader = partnerWithProfile("reader@example.com", "읽는 담당", "읽는 기획사");
        insertPosts(reader, category);

        Map<String, String> actual = new LinkedHashMap<>();
        Map<String, String> expected = new LinkedHashMap<>();
        for (BoardCategory boardCategory : BoardCategory.values()) {
            String index = "idx_board_posts_" + boardCategory.name().toLowerCase(Locale.ROOT) + "_latest";
            recordBothPages(reader, "category=" + boardCategory.name(), index, actual, expected);
        }
        recordBothPages(reader, "", "idx_board_posts_latest", actual, expected);

        assertThat(actual).as(data).isEqualTo(expected);
    }

    /** 앞 테스트의 DELETE가 남긴 dead tuple을 치운 새 표에 넣는다(측정과 같은 조건). VACUUM은 트랜잭션 밖에서만 돈다. */
    private void insertPosts(User author, String category) {
        jdbcTemplate.execute("VACUUM board_posts");
        jdbcTemplate.update("""
                INSERT INTO board_posts
                    (id, author_id, category, title, body, created_at, deleted_at, idempotency_key, request_hash)
                SELECT gen_random_uuid(), ?, {category},
                    CASE WHEN g % 10 = 3 THEN NULL ELSE '제목 ' || g END,
                    CASE WHEN g % 10 = 3 THEN NULL ELSE '본문 ' || g END,
                    timestamptz '2026-01-01' + g * interval '1 second' + (g % 7) * interval '1 microsecond',
                    CASE WHEN g % 10 = 3 THEN timestamptz '2026-12-01' END,
                    gen_random_uuid(),
                    CASE WHEN g % 10 = 3 THEN NULL ELSE repeat('a', 64) END
                FROM generate_series(1, 30000) g""".replace("{category}", category), author.getId());
        jdbcTemplate.execute("ANALYZE board_posts");
    }

    private void recordBothPages(
            User reader, String query, String index, Map<String, String> actual, Map<String, String> expected)
            throws Exception {
        String label = query.isEmpty() ? "분류 없음" : query;
        String scan = "Limit > Index Scan using " + index + " (Forward)";

        statementLog.clear();
        JsonNode first = objectMapper.readTree(listBoard(reader, query)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        actual.put(label + " 첫 쪽", plan(listStatement(), List.of("int")));
        expected.put(label + " 첫 쪽", scan);

        String cursor = "cursor=" + first.get("nextCursor").asString();
        statementLog.clear();
        listBoard(reader, query.isEmpty() ? cursor : query + "&" + cursor).andExpect(status().isOk());
        actual.put(label + " 다음 쪽", plan(listStatement(), List.of("timestamptz", "uuid", "int")));
        expected.put(label + " 다음 쪽", scan + " Index Cond: (ROW(created_at, id) < ROW($1, $2))");
    }

    /** 목록 GET이 보낸 board_posts 목록 문장. 인증·작성자 이름 문장은 거른다. */
    private String listStatement() {
        return statementLog.statements().stream()
                .filter(sql -> sql.contains("FROM board_posts") && sql.contains("ORDER BY created_at DESC, id DESC"))
                .reduce((one, other) -> {
                    throw new AssertionError("목록 문장이 둘 이상이다: " + one + " / " + other);
                })
                .orElseThrow(() -> new AssertionError("목록 문장이 없다: " + statementLog.statements()));
    }

    /**
     * 확장 쿼리 프로토콜은 $n의 바인딩 값을 요구해 계획을 받기 전에 실패하므로, simple query 프로토콜 연결에서 보낸다(ADR
     * board_posts/01 "구현과 테스트 기준").
     */
    private String plan(String sql, List<String> parameterTypes) throws Exception {
        String url = postgres.getJdbcUrl();
        try (Connection connection = DriverManager.getConnection(
                        url + (url.contains("?") ? "&" : "?") + "preferQueryMode=simple",
                        postgres.getUsername(),
                        postgres.getPassword());
                Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery(
                        "EXPLAIN (GENERIC_PLAN, FORMAT JSON) " + typedParameters(sql, parameterTypes))) {
            result.next();
            return shape(objectMapper.readTree(result.getString(1)).get(0).get("Plan"));
        }
    }

    private static String typedParameters(String sql, List<String> types) {
        Matcher placeholder = PLACEHOLDER.matcher(sql);
        StringBuilder typed = new StringBuilder();
        int count = 0;
        while (placeholder.find()) {
            assertThat(count).as("자리표시자 수: %s", sql).isLessThan(types.size());
            placeholder.appendReplacement(typed, Matcher.quoteReplacement("$" + (count + 1) + "::" + types.get(count)));
            count++;
        }
        assertThat(count).as("자리표시자 수: %s", sql).isEqualTo(types.size());
        return placeholder.appendTail(typed).toString();
    }

    /** 노드 종류, 인덱스와 방향, Index Cond, Filter를 위에서 아래로 이은 한 줄. Sort·Bitmap 노드도 그대로 드러난다. */
    private static String shape(JsonNode node) {
        StringBuilder text = new StringBuilder(node.get("Node Type").asString());
        if (node.has("Index Name")) {
            text.append(" using ")
                    .append(node.get("Index Name").asString())
                    .append(" (")
                    .append(node.get("Scan Direction").asString())
                    .append(")");
        }
        if (node.has("Index Cond")) {
            text.append(" Index Cond: ").append(node.get("Index Cond").asString());
        }
        if (node.has("Filter")) {
            text.append(" Filter: ").append(node.get("Filter").asString());
        }
        for (JsonNode child : node.path("Plans")) {
            text.append(" > ").append(shape(child));
        }
        return text.toString();
    }
}

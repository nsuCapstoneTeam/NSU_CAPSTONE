package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.StatementCountingConfiguration;
import com.nsu.capstone.StatementLog;
import com.nsu.capstone.identity.domain.User;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;

/**
 * 검색 문장의 실행 계획은 인덱스 선택만 본다(14 게시판 API §10 "검색의 실행 계획", ADR board_posts/03 "구현과 테스트 기준").
 * 시간과 버퍼는 보지 않는다.
 */
@Import(StatementCountingConfiguration.class)
class BoardPostSearchPlanIntegrationTest extends BoardPostIntegrationTestBase {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\?");
    private static final String RARE = "아쿠아리움";
    private static final String COMMON = "공연";
    private static final String AUTHORS_NONE = "'{}'::uuid[]";

    @Autowired
    StatementLog statementLog;

    @Autowired
    PostgreSQLContainer postgres;

    private User reader;

    /** 앞 테스트의 DELETE가 남긴 dead tuple을 치운 새 표에 3,000행을 넣는다. VACUUM은 트랜잭션 밖에서만 돈다. */
    @BeforeEach
    void data() {
        reader = partnerWithProfile("reader@example.com", "읽는 담당", "읽는 기획사");
        jdbcTemplate.execute("VACUUM board_posts");
        jdbcTemplate.update("""
                INSERT INTO board_posts
                    (id, author_id, category, title, body, created_at, deleted_at, idempotency_key, request_hash)
                SELECT gen_random_uuid(), ?,
                    CASE WHEN g % 7 < 3 THEN 'RECRUITMENT' ELSE 'FREE' END,
                    CASE WHEN g % 10 = 3 THEN NULL
                         WHEN g % 150 = 0 THEN '제목 ' || g || ' 아쿠아리움'
                         WHEN g % 5 = 1 THEN '제목 ' || g || ' 공연'
                         ELSE '제목 ' || g END,
                    CASE WHEN g % 10 = 3 THEN NULL
                         WHEN g % 300 = 50 THEN '본문 ' || g || ' 아쿠아리움'
                         ELSE '본문 ' || g END,
                    timestamptz '2026-01-01' + g * interval '1 second' + (g % 7) * interval '1 microsecond',
                    CASE WHEN g % 10 = 3 THEN timestamptz '2026-12-01' END,
                    gen_random_uuid(),
                    CASE WHEN g % 10 = 3 THEN NULL ELSE repeat('a', 64) END
                FROM generate_series(1, 3000) g""", reader.getId());
        jdbcTemplate.execute("ANALYZE board_posts");
    }

    @Test
    void 드문_검색어는_세_분류_첫_쪽과_다음_쪽_모두_제목과_본문의_trigram_인덱스를_Bitmap으로_읽고_Seq_Scan이_없다() throws Exception {
        for (String category : List.of("", "RECRUITMENT", "FREE")) {
            for (boolean next : List.of(false, true)) {
                String label = "분류 '" + category + "' " + (next ? "다음" : "첫") + " 쪽";
                List<String> nodes = nodesOf(RARE, category, next);

                assertThat(nodes).as(label).contains("BitmapOr");
                assertThat(nodes)
                        .as(label)
                        .contains(
                                "Bitmap Index Scan using idx_board_posts_title_trgm",
                                "Bitmap Index Scan using idx_board_posts_body_trgm");
                assertThat(nodes).as(label).noneMatch(node -> node.startsWith("Seq Scan"));
            }
        }
    }

    @Test
    void 흔한_검색어는_Limit_바로_아래에서_그_분류의_목록_인덱스를_정방향으로_읽고_Sort와_Bitmap이_없다() throws Exception {
        for (String category : List.of("", "RECRUITMENT", "FREE")) {
            String index = category.isEmpty()
                    ? "idx_board_posts_latest"
                    : "idx_board_posts_" + category.toLowerCase() + "_latest";
            for (boolean next : List.of(false, true)) {
                String label = "분류 '" + category + "' " + (next ? "다음" : "첫") + " 쪽";
                List<String> nodes = nodesOf(COMMON, category, next);

                assertThat(nodes).as(label).startsWith("Limit", "Index Scan using " + index);
                assertThat(nodes).as(label).noneMatch(node -> node.startsWith("Sort") || node.contains("Bitmap"));
            }
        }
    }

    /** 검색 GET이 보낸 board_posts 문장의 계획에 나온 노드를 위에서 아래로 모은다. 인덱스가 있으면 이름을 붙인다. */
    private List<String> nodesOf(String term, String category, boolean next) throws Exception {
        if (!next) {
            search(term, category, null);
            return explain(
                    searchStatement(),
                    List.of("text", "text", "uuid[]", "int"),
                    List.of(pattern(term), pattern(term), AUTHORS_NONE, "21"));
        }
        // 맞는 글이 적어도 다음 쪽 문장이 나가도록, 그 분류의 목록에서 cursor와 위치 값을 얻는다
        JsonNode listed =
                objectMapper.readTree(listBoard(reader, "size=1" + (category.isEmpty() ? "" : "&category=" + category))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString());
        JsonNode last = listed.get("items").get(0);
        search(term, category, listed.get("nextCursor").asString());
        return explain(
                searchStatement(),
                List.of("timestamptz", "uuid", "text", "text", "uuid[]", "int"),
                List.of(
                        "timestamptz '" + last.get("createdAt").asString() + "'",
                        "'" + last.get("id").asString() + "'::uuid",
                        pattern(term),
                        pattern(term),
                        AUTHORS_NONE,
                        "21"));
    }

    private static String pattern(String term) {
        return "'%" + term + "%'";
    }

    private JsonNode search(String term, String category, String cursor) throws Exception {
        statementLog.clear();
        var request = get("/api/v1/board-posts").queryParam("q", term).header("Authorization", bearer(reader));
        if (!category.isEmpty()) {
            request = request.queryParam("category", category);
        }
        if (cursor != null) {
            request = request.queryParam("cursor", cursor);
        }
        return objectMapper.readTree(mockMvc.perform(request)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
    }

    /** 검색 GET이 보낸 board_posts 글 문장. 인증·프로필 문장은 거른다. */
    private String searchStatement() {
        return statementLog.statements().stream()
                .filter(sql -> sql.contains("FROM board_posts") && sql.contains("ILIKE"))
                .reduce((one, other) -> {
                    throw new AssertionError("검색 글 문장이 둘 이상이다: " + one + " / " + other);
                })
                .orElseThrow(() -> new AssertionError("검색 글 문장이 없다: " + statementLog.statements()));
    }

    /**
     * 확장 쿼리 프로토콜은 계획을 받기 전에 바인딩 값을 요구하므로 simple query 연결에서 `PREPARE`한 문장을 `force_custom_plan`으로
     * `EXECUTE`해 실제 값을 본 계획을 받는다(ADR board_posts/03 결정 7).
     */
    private List<String> explain(String sql, List<String> types, List<String> values) throws Exception {
        String url = postgres.getJdbcUrl();
        try (Connection connection = DriverManager.getConnection(
                        url + (url.contains("?") ? "&" : "?") + "preferQueryMode=simple",
                        postgres.getUsername(),
                        postgres.getPassword());
                Statement statement = connection.createStatement()) {
            statement.execute("SET plan_cache_mode = force_custom_plan");
            statement.execute(
                    "PREPARE search_plan(" + String.join(", ", types) + ") AS " + numbered(sql, types.size()));
            try (ResultSet result = statement.executeQuery(
                    "EXPLAIN (FORMAT JSON) EXECUTE search_plan(" + String.join(", ", values) + ")")) {
                result.next();
                List<String> nodes = new ArrayList<>();
                collect(objectMapper.readTree(result.getString(1)).get(0).get("Plan"), nodes);
                return nodes;
            }
        }
    }

    private static String numbered(String sql, int expectedCount) {
        Matcher placeholder = PLACEHOLDER.matcher(sql);
        StringBuilder numbered = new StringBuilder();
        int count = 0;
        while (placeholder.find()) {
            count++;
            placeholder.appendReplacement(numbered, Matcher.quoteReplacement("$" + count));
        }
        assertThat(count).as("자리표시자 수: %s", sql).isEqualTo(expectedCount);
        return placeholder.appendTail(numbered).toString();
    }

    private static void collect(JsonNode node, List<String> nodes) {
        String type = node.get("Node Type").asString();
        nodes.add(
                node.has("Index Name")
                        ? type + " using " + node.get("Index Name").asString()
                        : type);
        for (JsonNode child : node.path("Plans")) {
            collect(child, nodes);
        }
    }
}

package com.nsu.capstone.global.codestyle;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("JDBC 직접 접근 검사기")
class JdbcAccessCheckerTest {

    @Test
    void JdbcClient를_필드로_쓰는_소스는_JDBC를_쓴다고_본다() {
        String source = """
                package sample;

                import org.springframework.jdbc.core.simple.JdbcClient;

                class FooTable {
                    private final JdbcClient jdbc;

                    FooTable(JdbcClient jdbc) {
                        this.jdbc = jdbc;
                    }
                }
                """;

        assertThat(JdbcAccessChecker.usesJdbc(source)).isTrue();
    }

    @Test
    void 주석과_문자열에만_나오거나_이름이_비슷한_것은_JDBC로_보지_않는다() {
        String source = """
                package sample;

                /** 예전에는 JdbcClient를 썼다. JdbcTemplate도 쓰지 않는다. */
                class JdbcMusicCatalog {
                    // NamedParameterJdbcTemplate으로 옮기지 않는다
                    private static final String NOTE = "JdbcClient";
                    private final Object jdbcTemplate = null;
                    private final MyJdbcClientAdapter adapter = null;
                }
                """;

        assertThat(JdbcAccessChecker.usesJdbc(source)).isFalse();
    }

    @Test
    void query_바로_뒤의_stream은_닫지_않는_스트림으로_보고_줄_번호를_준다() {
        String source = """
                class A {
                    Map<String, String> activeKeys() {
                        return jdbc
                                .sql("SELECT user_id, object_key FROM profile_images")
                                .query((row, index) -> Map.entry(row.getString("user_id"), row.getString("object_key")))
                                .stream()
                                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
                    }
                }
                """;

        assertThat(JdbcAccessChecker.unclosedStreamLines(source)).containsExactly(6);
    }

    @Test
    void JdbcTemplate의_queryForStream도_닫지_않는_스트림으로_본다() {
        String source = """
                class A {
                    void run() {
                        jdbcTemplate.queryForStream("SELECT 1", (row, index) -> row.getString(1));
                    }
                }
                """;

        assertThat(JdbcAccessChecker.unclosedStreamLines(source)).containsExactly(3);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "jdbc.sql(\"select 1\").query(String.class).stream /* rows */ ()",
                "jdbc.sql(\"select 1\").query(String.class).stream ()",
                "jdbcTemplate.queryForStream /* rows */ (\"select 1\", mapper)",
                "jdbc.sql(\"select 1\").query(String.class).\\u0073tream()",
                "jdbcTemplate.queryFor\\u0053tream(\"select 1\", mapper)",
            })
    void 이름과_괄호_사이의_공백_주석이나_이름의_유니코드_이스케이프가_있어도_닫지_않는_스트림으로_본다(String call) {
        String source = "class A { void run() { " + call + "; } }";

        assertThat(JdbcAccessChecker.unclosedStreamLines(source)).containsExactly(1);
    }

    @Test
    void 이름에_유니코드_이스케이프가_있어도_JDBC로_본다() {
        String source = "class A { \\u004AdbcClient client; }";

        assertThat(JdbcAccessChecker.usesJdbc(source)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "queryForStream(\"select 1\", mapper)",
                "this.queryForStream(\"select 1\", mapper)",
            })
    void 수신자가_없어도_queryForStream은_닫지_않는_스트림으로_본다(String call) {
        String source = "class A extends JdbcTemplate { void run() { " + call + "; } }";

        assertThat(JdbcAccessChecker.unclosedStreamLines(source)).containsExactly(1);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "(jdbc.sql(\"select 1\").query(String.class)).stream().toList()",
                "((jdbc.sql(\"select 1\").query(String.class))).stream().toList()",
            })
    void query_결과를_괄호로_감싸도_닫지_않는_스트림으로_본다(String call) {
        String source = "class A { void run() { " + call + "; } }";

        assertThat(JdbcAccessChecker.unclosedStreamLines(source)).containsExactly(1);
    }

    @Test
    void 메모리_목록의_stream은_허용한다() {
        String source = """
                class A {
                    void run(List<String> names) {
                        names.stream().map(String::strip).toList();
                        jdbc.sql("SELECT 1").query(String.class).list().stream().distinct().toList();
                        jdbc.sql("SELECT 1").query(String.class).set().stream().toList();
                        Stream.concat(names.stream(), names.stream());
                    }
                }
                """;

        assertThat(JdbcAccessChecker.unclosedStreamLines(source)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "class A { JdbcTemplate template; }",
                "class A { NamedParameterJdbcTemplate template; }",
                "class A { JdbcOperations operations; }",
                "class A { NamedParameterJdbcOperations operations; }",
                "class A { SimpleJdbcInsert insert; }",
                "class A { SimpleJdbcCall call; }",
                "class A { org.springframework.jdbc.core.simple.JdbcClient jdbc; }",
                "import org.springframework.jdbc.core.*;\nclass A { RowMapper<String> mapper; }",
                "import org.springframework.jdbc.core.namedparam.*;\nclass A {}",
            })
    void JdbcClient_밖의_JDBC_계열_타입과_와일드카드_import도_JDBC를_쓴다고_본다(String source) {
        assertThat(JdbcAccessChecker.usesJdbc(source)).isTrue();
    }
}

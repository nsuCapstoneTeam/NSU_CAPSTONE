package com.nsu.capstone.global.codestyle;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@DisplayName("JDBC 직접 접근 허용 목록")
class JdbcAccessFilesTest {

    private static final String JDBC_SOURCE = """
            package sample;

            import org.springframework.jdbc.core.simple.JdbcClient;

            class FooTable {
                private final JdbcClient jdbc;

                FooTable(JdbcClient jdbc) {
                    this.jdbc = jdbc;
                }
            }
            """;

    private static final String PLAIN_SOURCE = "package sample;\n\nclass Plain {}\n";

    @TempDir
    Path root;

    private void write(String path, String content) throws IOException {
        Path file = root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    @Test
    void 허용_목록_밖의_파일이_JDBC를_쓰면_경로와_JPA_안내를_담아_실패한다() throws IOException {
        write("src/main/java/sample/FooTable.java", JDBC_SOURCE);

        List<String> failures = JdbcAccessFiles.check(root, "");

        assertThat(failures)
                .singleElement()
                .asString()
                .contains("src/main/java/sample/FooTable.java")
                .contains("새 데이터 접근은 JPA로 쓴다")
                .contains("jpa-practice")
                .contains("NSU-270")
                .contains("사용자 결정을 받아 허용 목록에 더한다");
    }

    @Test
    void 허용_목록에_있는_파일의_JDBC_사용은_통과하고_주석과_빈_줄은_무시한다() throws IOException {
        write("src/main/java/sample/FooTable.java", JDBC_SOURCE);
        write("src/main/java/sample/Plain.java", PLAIN_SOURCE);

        List<String> failures =
                JdbcAccessFiles.check(root, "# 옮기기 전까지 허용\n\n   \nsrc/main/java/sample/FooTable.java\n# 끝\n");

        assertThat(failures).isEmpty();
    }

    @Test
    void 허용_목록의_경로_표기가_달라도_같은_파일이면_같은_것으로_본다() throws IOException {
        write("src/main/java/sample/FooTable.java", JDBC_SOURCE);

        List<String> failures = JdbcAccessFiles.check(root, "src/main/java/./sample//FooTable.java\n");

        assertThat(failures).isEmpty();
    }

    @Test
    void 허용_목록에_있지만_JDBC를_쓰지_않거나_없는_파일은_목록에서_지우라며_실패한다() throws IOException {
        write("src/main/java/sample/Plain.java", PLAIN_SOURCE);

        List<String> failures =
                JdbcAccessFiles.check(root, "src/main/java/sample/Plain.java\nsrc/main/java/sample/Gone.java\n");

        assertThat(failures)
                .hasSize(2)
                .anySatisfy(failure -> assertThat(failure)
                        .contains("src/main/java/sample/Plain.java")
                        .contains("더는 JDBC를 쓰지 않는다")
                        .contains("목록에서 지운다"))
                .anySatisfy(failure -> assertThat(failure)
                        .contains("src/main/java/sample/Gone.java")
                        .contains("더는 JDBC를 쓰지 않는다")
                        .contains("목록에서 지운다"));
    }

    @Test
    void 허용_목록에_있어도_닫지_않는_스트림은_경로와_줄_번호를_담아_실패한다() throws IOException {
        write("src/main/java/sample/FooTable.java", """
                package sample;

                import org.springframework.jdbc.core.simple.JdbcClient;

                class FooTable {
                    private final JdbcClient jdbc;

                    List<String> names() {
                        return jdbc.sql("SELECT name FROM foo")
                                .query(String.class)
                                .stream()
                                .toList();
                    }
                }
                """);

        List<String> failures = JdbcAccessFiles.check(root, "src/main/java/sample/FooTable.java\n");

        assertThat(failures)
                .singleElement()
                .asString()
                .contains("src/main/java/sample/FooTable.java:11")
                .contains("닫지 않는 스트림")
                .contains("DB 연결")
                .contains("list()");
    }

    @Test
    void 저장소의_운영_코드는_허용_목록_밖에서_JDBC를_쓰지_않고_닫지_않는_스트림도_없다() throws IOException {
        String list;
        try (InputStream resource = getClass().getResourceAsStream("/jdbc-access-allowlist.txt")) {
            assertThat(resource).as("허용 목록 리소스 jdbc-access-allowlist.txt").isNotNull();
            list = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
        }

        Path backendRoot = LombokStyleFiles.backendRoot(Path.of(System.getProperty("user.dir")));

        assertThat(JdbcAccessFiles.check(backendRoot, list))
                .as("JDBC 직접 접근 위반 (허용 목록: src/test/resources/jdbc-access-allowlist.txt)")
                .isEmpty();
    }
}

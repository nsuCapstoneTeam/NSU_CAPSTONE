package com.nsu.capstone.global.codestyle;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * ADR ci_lint/02 7절 3번: backend 코드와 빌드가 frontend/ 폴더를 읽지 않는다.
 * frontend만 바뀐 PR은 backend 테스트를 건너뛰므로, backend가 frontend 파일을 읽으면 그 PR에서 깨짐을 놓친다.
 * 경로 문자열만 본다. 경로를 조립해 읽는 코드는 못 잡으며, 놓친 것은 main push 실행이 잡는다.
 */
@DisplayName("backend의 frontend 폴더 독립")
class FrontendIndependenceTest {

    private static final Pattern FRONTEND_PATH =
            Pattern.compile("(?:\\.\\./)+frontend\\b|(?<![A-Za-z0-9._:/-])frontend/");

    private static final Pattern PATH_CALL =
            Pattern.compile("(?:Path\\.of|Paths\\.get|new\\s+File|\\.resolve|\\.resolveSibling)\\s*\\(");

    private static final Pattern FRONTEND_LITERAL = Pattern.compile("\"frontend\"");

    static List<String> violations(String source) {
        List<String> found = new ArrayList<>(
                FRONTEND_PATH.matcher(source).results().map(MatchResult::group).toList());
        PATH_CALL.matcher(source).results().forEach(call -> {
            String arguments = argumentsFrom(source, call.end());
            if (FRONTEND_LITERAL.matcher(arguments).find()) {
                found.add(call.group().strip() + arguments + ")");
            }
        });
        return found;
    }

    private static final String THIS_FILE = "FrontendIndependenceTest.java";

    static List<String> violations(Path backendRoot) throws IOException {
        List<Path> files = new ArrayList<>(List.of(backendRoot.resolve("build.gradle")));
        for (String sourceDir : List.of("src/main/java", "src/test/java")) {
            Path dir = backendRoot.resolve(sourceDir);
            if (Files.isDirectory(dir)) {
                try (Stream<Path> walk = Files.walk(dir)) {
                    walk.filter(path -> path.toString().endsWith(".java"))
                            .filter(path -> !path.getFileName().toString().equals(THIS_FILE))
                            .forEach(files::add);
                }
            }
        }
        List<String> found = new ArrayList<>();
        for (Path file : files) {
            if (Files.isRegularFile(file)) {
                String relative = backendRoot.relativize(file).toString().replace('\\', '/');
                violations(Files.readString(file)).forEach(line -> found.add(relative + ": " + line));
            }
        }
        return found;
    }

    /** 여는 괄호 바로 뒤부터 짝이 맞는 닫는 괄호 앞까지의 글자. 짝이 없으면 끝까지. */
    private static String argumentsFrom(String source, int start) {
        int depth = 1;
        for (int i = start; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')' && --depth == 0) {
                return source.substring(start, i);
            }
        }
        return source.substring(start);
    }

    @Test
    void backend_코드와_빌드는_frontend_폴더를_읽지_않는다() throws IOException {
        Path backendRoot = LombokStyleFiles.backendRoot(Path.of("").toAbsolutePath());

        assertThat(violations(backendRoot))
                .as("frontend/를 가리키는 경로 (규칙: docs/adr/ci_lint/02_backend_test_shards.md 7절 3번)")
                .isEmpty();
    }

    @Test
    void 폴더_검사는_운영_코드와_테스트_코드와_build_gradle의_위반을_파일_경로와_함께_돌려준다(@TempDir Path root) throws IOException {
        write(root.resolve("src/main/java/a/Bad.java"), "Path.of(\"../frontend/dist\");");
        write(root.resolve("src/test/java/a/BadTest.java"), "repo.resolve(\"frontend\");");
        write(root.resolve("src/main/java/a/Good.java"), "class Good {}");
        write(root.resolve("build.gradle"), "inputs.dir('frontend/src')");
        write(
                root.resolve("src/test/java/com/nsu/capstone/global/codestyle/FrontendIndependenceTest.java"),
                "\"../frontend/\"");
        write(root.resolve("src/main/resources/application.yml"), "path: frontend/x");

        assertThat(violations(root))
                .hasSize(3)
                .anyMatch(line -> line.startsWith("src/main/java/a/Bad.java: "))
                .anyMatch(line -> line.startsWith("src/test/java/a/BadTest.java: "))
                .anyMatch(line -> line.startsWith("build.gradle: "));
    }

    private static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    @Test
    void 상위_폴더를_거쳐_frontend를_가리키는_경로는_위반이다() {
        assertThat(violations("Path.of(\"../frontend/dist\")")).isNotEmpty();
        assertThat(violations("Path.of(\"../../frontend\")")).isNotEmpty();
    }

    @Test
    void frontend_폴더_아래_경로_문자열은_위반이다() {
        assertThat(violations("var p = \"frontend/package.json\";")).isNotEmpty();
        assertThat(violations("inputs.dir('frontend/src')")).isNotEmpty();
    }

    @Test
    void 경로_호출의_인자가_frontend_글자_그대로면_위반이다() {
        for (String source : List.of(
                "Path.of(\"frontend\")",
                "Paths.get(root, \"frontend\", \"dist\")",
                "new File(base, \"frontend\")",
                "repoRoot.resolve(\"frontend\")",
                "dir.resolveSibling(\"frontend\")",
                "Path.of(\n    \"..\", \"frontend\")")) {
            assertThat(violations(source)).as(source).isNotEmpty();
        }
    }

    @Test
    void 이름에_frontend가_들어갈_뿐인_글자는_위반이_아니다() {
        for (String source : List.of(
                "\"https://frontend.test/oauth/result\"",
                "external-account.frontend-base-uri",
                "setFrontendRedirectUri(uri)",
                "OAuthFrontendRedirectService service",
                "frontendBaseUri.toString()",
                "template.formatted(\"frontend\", 1)",
                "working-directory: frontend",
                "\"backend/frontend/x\"",
                "\"../frontendx/a\"",
                "\"frontend-old/a\"",
                "Path.of(\"frontend-old\")",
                "Path.of(\"backend\").resolve(\"src\")",
                "log.info(\"frontend\")",
                "assertThat(name).isEqualTo(\"frontend\")")) {
            assertThat(violations(source)).as(source).isEmpty();
        }
    }
}

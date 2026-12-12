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
 * 경로 문자열만 본다. Java 파일은 주석을 빼고 보고, build.gradle은 주석도 본다.
 * 경로를 조립해 읽는 코드는 못 잡으며, 놓친 것은 main push 실행이 잡는다.
 */
@DisplayName("backend의 frontend 폴더 독립")
class FrontendIndependenceTest {

    private static final Pattern FRONTEND_PATH = Pattern.compile(
            "(?:\\.{1,2}/)*\\.\\./(?:\\.{1,2}/)*frontend(?![A-Za-z0-9_.-])|(?<![A-Za-z0-9._:/-])frontend/");

    private static final Pattern PATH_CALL =
            Pattern.compile("(?:Path\\.of|Paths\\.get|new\\s+File|\\.resolve|\\.resolveSibling)\\s*\\(");

    private static final Pattern FRONTEND_LITERAL = Pattern.compile("([\"'])frontend\\1");

    static List<String> violations(String source) {
        return pathViolations(withoutComments(source));
    }

    /** 주석을 공백으로 바꾼 Java 소스. 문자열·텍스트 블록·문자 리터럴 안의 주석 기호는 주석이 아니다. */
    private static String withoutComments(String source) {
        StringBuilder code = new StringBuilder(source.length());
        int i = 0;
        while (i < source.length()) {
            int end;
            if (source.startsWith("//", i)) {
                end = source.indexOf('\n', i);
                end = end < 0 ? source.length() : end;
                code.append(' ');
            } else if (source.startsWith("/*", i)) {
                end = source.indexOf("*/", i + 2);
                end = end < 0 ? source.length() : end + 2;
                code.append(' ');
            } else if (source.startsWith("\"\"\"", i)) {
                end = literalEnd(source, i + 3, "\"\"\"");
                code.append(source, i, end);
            } else if (source.charAt(i) == '"' || source.charAt(i) == '\'') {
                end = literalEnd(source, i + 1, String.valueOf(source.charAt(i)));
                code.append(source, i, end);
            } else {
                end = i + 1;
                code.append(source.charAt(i));
            }
            i = end;
        }
        return code.toString();
    }

    /** 닫는 기호 바로 뒤의 위치. 역슬래시 뒤 글자는 건너뛴다. 닫히지 않으면 소스 끝. */
    private static int literalEnd(String source, int start, String close) {
        for (int i = start; i < source.length(); i++) {
            if (source.charAt(i) == '\\') {
                i++;
            } else if (source.startsWith(close, i)) {
                return i + close.length();
            }
        }
        return source.length();
    }

    private static List<String> pathViolations(String source) {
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
                String text = Files.readString(file);
                List<String> fileViolations = relative.endsWith(".java") ? violations(text) : pathViolations(text);
                fileViolations.forEach(line -> found.add(relative + ": " + line));
            }
        }
        return found;
    }

    /**
     * 여는 괄호 바로 뒤부터 짝이 맞는 닫는 괄호 앞까지의 글자. 짝이 없으면 끝까지.
     * 문자열·텍스트 블록·문자 리터럴(build.gradle의 작은따옴표 문자열 포함) 안의 괄호는 세지 않는다.
     */
    private static String argumentsFrom(String source, int start) {
        int depth = 1;
        int i = start;
        while (i < source.length()) {
            char c = source.charAt(i);
            int end = i + 1;
            if (source.startsWith("\"\"\"", i)) {
                end = literalEnd(source, i + 3, "\"\"\"");
            } else if (c == '"' || c == '\'') {
                end = literalEnd(source, i + 1, String.valueOf(c));
            } else if (c == '(') {
                depth++;
            } else if (c == ')' && --depth == 0) {
                return source.substring(start, i);
            }
            i = end;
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

    @Test
    void 폴더_검사는_build_gradle의_주석은_보고_Java_파일의_주석은_보지_않는다(@TempDir Path root) throws IOException {
        write(root.resolve("build.gradle"), "// frontend/x");
        write(root.resolve("src/main/java/a/Commented.java"), "// frontend/x\nclass Commented {}");

        assertThat(violations(root)).containsExactly("build.gradle: frontend/");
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
    void 현재_폴더_구간이_섞인_상위_폴더_경로로_frontend를_가리켜도_위반이다() {
        for (String source : List.of(
                "Files.readString(Path.of(\".././frontend/package.json\"))",
                "var p = \"./../frontend\";",
                "var p = \"../././../frontend/dist\";")) {
            assertThat(violations(source)).as(source).isNotEmpty();
        }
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

    @Test
    void 상위_폴더를_거쳐도_이름이_frontend로_시작할_뿐인_폴더는_위반이_아니다() {
        for (String source : List.of(
                "var p = \"../frontend-old/package.json\";",
                "Path.of(\"../frontend-old/package.json\")",
                "var p = \"../frontend.bak/a\";")) {
            assertThat(violations(source)).as(source).isEmpty();
        }
    }

    @Test
    void 경로_호출_인자의_리터럴_안_괄호는_인자_깊이에_세지_않는다() {
        for (String source : List.of(
                "Path.of(\"reports(\"); log.info(\"frontend\");",
                "Path.of(\"\"\"\n    a(\n    \"\"\"); log.info(\"frontend\");",
                "new File(base, '('); log.info(\"frontend\");",
                "def f = new File('reports('); println \"frontend\"")) {
            assertThat(violations(source)).as(source).isEmpty();
        }
        assertThat(violations("Path.of(\"frontend\")")).isNotEmpty();
    }

    @Test
    void build_gradle의_경로_호출_인자도_작은따옴표_리터럴_안_괄호를_세지_않는다(@TempDir Path root) throws IOException {
        write(root.resolve("build.gradle"), "def reports = new File('reports(')\nprintln \"frontend\"\n");

        assertThat(violations(root)).isEmpty();
    }

    @Test
    void build_gradle의_경로_호출_인자가_작은따옴표_frontend_글자_그대로면_위반이다(@TempDir Path root) throws IOException {
        write(
                root.resolve("build.gradle"),
                "def ui = new File('..', 'frontend')\ndef old = new File('..', 'frontend-old')\n");

        assertThat(violations(root)).containsExactly("build.gradle: new File('..', 'frontend')");
    }

    @Test
    void 설명_주석_안의_frontend_경로는_위반이_아니다() {
        for (String source : List.of(
                "/**\n * frontend/ 폴더를 읽지 않는다.\n */\nclass A {}",
                "/* ../frontend 경로 */ class A {}",
                "// Path.of(\"frontend\")는 쓰지 않는다\nclass A {}",
                "class A {} // frontend/dist")) {
            assertThat(violations(source)).as(source).isEmpty();
        }
    }

    @Test
    void 같은_줄의_주석_뒤에_있는_경로_사용은_위반이다() {
        assertThat(violations("/* 설명 */ Path.of(\"../frontend/dist\");")).isNotEmpty();
    }

    @Test
    void 문자열_안의_주석_기호_뒤에_있는_경로_사용은_위반이다() {
        for (String source : List.of(
                "String u = \"http://a\"; Path.of(\"../frontend/x\");",
                "String s = \"/*\"; Path.of(\"../frontend/x\"); String t = \"*/\";",
                "String e = \"a\\\"//\"; Path.of(\"../frontend/x\");",
                "String b = \"a\\\\\"; Path.of(\"../frontend/x\"); // \"")) {
            assertThat(violations(source)).as(source).isNotEmpty();
        }
    }

    @Test
    void 문자_리터럴과_텍스트_블록_뒤에_있는_경로_사용은_위반이다() {
        for (String source : List.of(
                "char q = '\"'; String u = \"http://a\"; Path.of(\"../frontend/x\");",
                "String t = \"\"\"\n    a \"/* b\n    \"\"\";\nPath.of(\"../frontend/x\");",
                "String t = \"\"\"\n    a \" b\n    // c \"\"\"; Path.of(\"../frontend/x\");")) {
            assertThat(violations(source)).as(source).isNotEmpty();
        }
    }
}

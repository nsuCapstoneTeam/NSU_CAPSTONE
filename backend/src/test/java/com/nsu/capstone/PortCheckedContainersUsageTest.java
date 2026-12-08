package com.nsu.capstone;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * 테스트의 Postgres·Redis 컨테이너는 {@link PortCheckedContainers}로 만든다(ADR test_infrastructure/00 Decision 5). 소스 문자열
 * 검사라 실수로 직접 만드는 코드를 잡을 뿐, 이미지 이름을 숨기는 우회까지 막지는 않는다.
 */
class PortCheckedContainersUsageTest {

    private static final Map<String, String> EXCEPTIONS = Map.of(
            "SignupLimitAdminIntegrationTest.java", "격리 Redis는 컨테이너 안에서 redis-cli만 실행해 호스트 포트를 쓰지 않는다",
            "RedisFixture.java", "열린 PR과 겹치는 파일이라 별도 커밋에서 바꾼다");

    private static final Pattern POSTGRES = Pattern.compile("new\\s+(?:[\\w.]+\\.)?PostgreSQLContainer\\b");

    private static final Pattern GENERIC =
            Pattern.compile("new\\s+(?:[\\w.]+\\.)?GenericContainer\\s*(?:<[^>]*>)?\\s*\\(");

    @Test
    void Postgres와_Redis_컨테이너를_직접_만드는_테스트가_없다() throws IOException {
        Path root = Path.of("src/test/java");
        try (Stream<Path> paths = Files.walk(root)) {
            List<String> direct = paths.filter(path -> path.toString().endsWith(".java"))
                    .filter(path -> !EXCEPTIONS.containsKey(path.getFileName().toString()))
                    .filter(path -> createsDirectly(read(path)))
                    .map(path -> path.getFileName().toString())
                    .sorted()
                    .toList();

            assertThat(direct).as("PortCheckedContainers.postgres·redis로 만든다").isEmpty();
        }
    }

    private static boolean createsDirectly(String source) {
        if (POSTGRES.matcher(source).find()) {
            return true;
        }
        Matcher generic = GENERIC.matcher(source);
        while (generic.find()) {
            if (arguments(source, generic.end()).toLowerCase().contains("redis")) {
                return true;
            }
        }
        return false;
    }

    /** 여는 괄호 다음 위치부터 짝이 맞는 닫는 괄호까지. */
    private static String arguments(String source, int start) {
        int depth = 1;
        int end = start;
        while (end < source.length() && depth > 0) {
            char c = source.charAt(end++);
            depth += c == '(' ? 1 : c == ')' ? -1 : 0;
        }
        return source.substring(start, end);
    }

    private static String read(Path path) {
        try {
            return Files.readString(path);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

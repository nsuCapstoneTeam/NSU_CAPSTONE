package com.nsu.capstone.global.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** multipart 본문을 직접 파싱하는 곳은 {@code global/web} 하나다(ADR profile_image/00 O3). */
class MultipartParserOwnershipTest {

    private static final Path SOURCES = Path.of("src/main/java/com/nsu/capstone");

    private static final Pattern SERVLET_PARSING = Pattern.compile("\\.getParts?\\(");

    @Test
    void 서블릿의_파트_파싱은_global_web에서만_부른다() throws IOException {
        List<String> callers;
        try (Stream<Path> files = Files.walk(SOURCES)) {
            callers = files.filter(file -> file.toString().endsWith(".java"))
                    .filter(MultipartParserOwnershipTest::parses)
                    .map(file -> SOURCES.relativize(file).toString())
                    .toList();
        }

        assertThat(callers).isNotEmpty().allMatch(file -> file.startsWith("global/web/"));
    }

    private static boolean parses(Path file) {
        try {
            return SERVLET_PARSING.matcher(Files.readString(file)).find();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

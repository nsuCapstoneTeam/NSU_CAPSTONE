package com.nsu.capstone.global.alert;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** ADR operator_alert/00 원칙 테스트 7: 알림 포트는 업무 모듈에 기대지 않는다. */
class OperatorAlertModuleBoundaryScanTest {

    private static final Path MODULE = Path.of("src/main/java/com/nsu/capstone/global/alert");
    private static final Pattern OUTSIDE_GLOBAL = Pattern.compile("com\\.nsu\\.capstone\\.(?!global\\.)");

    @Test
    void global_alert는_global_밖의_패키지를_쓰지_않는다() throws IOException {
        List<Path> sources;
        try (Stream<Path> files = Files.walk(MODULE)) {
            sources = files.filter(path -> path.toString().endsWith(".java")).toList();
        }

        // 경로가 틀려 아무 파일도 못 보고 통과하지 않게 한다
        assertThat(sources).isNotEmpty();
        assertThat(sources)
                .filteredOn(OperatorAlertModuleBoundaryScanTest::usesOutsideGlobal)
                .isEmpty();
    }

    private static boolean usesOutsideGlobal(Path source) {
        try {
            return OUTSIDE_GLOBAL.matcher(Files.readString(source)).find();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}

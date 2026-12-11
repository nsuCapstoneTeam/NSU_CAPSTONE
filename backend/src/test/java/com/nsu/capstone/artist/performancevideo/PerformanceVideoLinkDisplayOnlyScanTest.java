package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * ADR external_links/01 10번: 공연 영상 링크는 표시 전용이다. 추천·유사도·AI 입력 등 모듈 밖 코드가 링크에 닿는 길을 막는다. 모듈 밖
 * {@code src/main} 파일(Java, SQL, 설정)에 패키지 이름이나 테이블 이름이 문자열로라도 나오면 실패한다.
 */
class PerformanceVideoLinkDisplayOnlyScanTest {

    private static final Path MAIN = Paths.get("src/main");
    private static final Path MODULE = Paths.get("src/main/java/com/nsu/capstone/artist/performancevideo");
    private static final List<String> FORBIDDEN = List.of("artist.performancevideo", "performance_video_links");

    /** 이 모듈이 만든 마이그레이션만 테이블 이름을 쓸 수 있다. */
    private static final Set<String> ALLOWED_MIGRATIONS =
            Set.of("src/main/resources/db/migration/V34__create_performance_video_links.sql");

    @Test
    void 모듈_밖_운영_파일은_공연_영상_링크_패키지나_테이블_이름을_문자열로도_쓰지_않는다() throws IOException {
        List<String> violations;
        try (Stream<Path> files = Files.walk(MAIN)) {
            violations = files.filter(Files::isRegularFile)
                    .filter(path -> !path.startsWith(MODULE))
                    .filter(path -> !ALLOWED_MIGRATIONS.contains(path.toString().replace('\\', '/')))
                    .filter(PerformanceVideoLinkDisplayOnlyScanTest::mentionsForbidden)
                    .map(Path::toString)
                    .toList();
        }

        assertThat(violations).as("공연 영상 링크에 닿는 모듈 밖 파일").isEmpty();
    }

    @Test
    void 스캔이_실제로_모듈_안의_금지_문자열을_찾을_수_있다() throws IOException {
        List<String> hits;
        try (Stream<Path> files = Files.walk(MODULE)) {
            hits = files.filter(Files::isRegularFile)
                    .filter(PerformanceVideoLinkDisplayOnlyScanTest::mentionsForbidden)
                    .map(Path::toString)
                    .toList();
        }

        assertThat(hits).isNotEmpty();
    }

    private static boolean mentionsForbidden(Path path) {
        try {
            String content = Files.readString(path);
            return FORBIDDEN.stream().anyMatch(content::contains);
        } catch (IOException e) {
            // 바이너리 등 글자로 읽을 수 없는 파일은 문자열을 담지 않는다
            return false;
        }
    }
}

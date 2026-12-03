package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class SearchQueryOriginScanTest {

    private static final Pattern CONSTRUCTION = Pattern.compile("new\\s+SearchQuery\\s*\\(|SearchQuery\\s*::\\s*new");

    /** AI에 보내는 검색 문구는 매핑 검증 관문을 지난 것뿐이어야 한다(ADR recommendation_generation/01). */
    @Test
    void onlyTheMappingGateMakesASearchQuery() throws IOException {
        List<String> makers = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path file :
                    files.filter(path -> path.toString().endsWith(".java")).toList()) {
                if (CONSTRUCTION.matcher(Files.readString(file)).find()) {
                    makers.add(file.getFileName().toString());
                }
            }
        }

        assertThat(makers).containsExactly("MappingGate.java");
    }
}

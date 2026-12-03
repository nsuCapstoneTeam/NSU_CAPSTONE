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

class MusicTableSqlScanTest {

    /** 곡 표를 가리키는 SQL. 곡 표의 모양이 바뀌면 고칠 곳이 한 파일이어야 한다(ADR recommendation_generation/00 §9.3). */
    private static final Pattern MUSIC_TABLE = Pattern.compile(
            "(?i)\\b(from|join|into|update|delete from)\\s+music\\b|music_audio_revisions|music_rights_licenses");

    @Test
    void onlyJdbcMusicCatalogReadsTheMusicTables() throws IOException {
        List<String> readers = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java/com/nsu/capstone/recommendation/result"))) {
            for (Path file :
                    files.filter(path -> path.toString().endsWith(".java")).toList()) {
                if (MUSIC_TABLE.matcher(Files.readString(file)).find()) {
                    readers.add(file.getFileName().toString());
                }
            }
        }

        assertThat(readers).containsExactly("JdbcMusicCatalog.java");
    }
}

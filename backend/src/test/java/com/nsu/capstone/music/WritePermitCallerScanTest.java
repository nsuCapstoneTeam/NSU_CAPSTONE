package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** 호출자가 쓰기 허가를 잡은 채 `write`를 부르면 한 스레드가 허가 둘을 요구한다. 같은 패키지라 소스로 막는다(ADR music_upload/07 §8). */
class WritePermitCallerScanTest {

    @Test
    void 쓰기_허가는_MusicTransactions만_잡는다() throws IOException {
        List<String> mentions = new ArrayList<>();
        for (String root : List.of("src/main/java", "src/seed/java")) {
            try (Stream<Path> files = Files.walk(Path.of(root))) {
                for (Path file :
                        files.filter(path -> path.toString().endsWith(".java")).toList()) {
                    if (Files.readString(file).contains("writePermit(")) {
                        mentions.add(file.getFileName().toString());
                    }
                }
            }
        }

        assertThat(mentions).containsExactlyInAnyOrder("MusicRequestSlots.java", "MusicTransactions.java");
    }
}

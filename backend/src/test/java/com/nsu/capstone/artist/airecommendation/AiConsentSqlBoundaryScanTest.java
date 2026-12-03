package com.nsu.capstone.artist.airecommendation;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** 동의 표를 직접 읽는 곳이 늘면 판정 정의가 갈라진다. 다른 모듈은 공개 뷰만 읽는다(API 13 §6, §10 경계). */
class AiConsentSqlBoundaryScanTest {

    private static final String MIGRATIONS = "src/main/resources/db/migration/";

    @Test
    void onlyThisModuleReadsTheConsentTableAndTheStatusView() throws IOException {
        assertThat(sourcesMentioning("\\b(ai_analysis_consents|ai_recommendation_status)\\b"))
                .containsExactly("AiConsentTable.java");
    }

    @Test
    void otherModulesReadTheEnabledArtistsViewOnlyFromTheAllowedPlaces() throws IOException {
        // RegistrationSendGate는 NSU-63 PR-B의 AI 전송 전 확인이다(ADR ai_recommendation_optin/00 결정 12)
        assertThat(sourcesMentioning("\\bai_recommendation_enabled_artists\\b"))
                .contains("AiConsentTable.java", "JdbcMusicCatalog.java")
                .isSubsetOf(Set.of("AiConsentTable.java", "JdbcMusicCatalog.java", "RegistrationSendGate.java"));
    }

    /** 마이그레이션을 뺀 운영 소스와 설정 가운데 regex가 나오는 파일 이름. */
    private static List<String> sourcesMentioning(String regex) throws IOException {
        Pattern pattern = Pattern.compile("(?i)" + regex);
        List<String> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main"))) {
            for (Path file : files.filter(Files::isRegularFile)
                    .filter(path -> !path.toString().startsWith(MIGRATIONS))
                    .filter(path -> path.toString().matches(".*\\.(java|sql|properties|ya?ml|xml)"))
                    .toList()) {
                if (pattern.matcher(Files.readString(file)).find()) {
                    found.add(file.getFileName().toString());
                }
            }
        }
        return found;
    }
}

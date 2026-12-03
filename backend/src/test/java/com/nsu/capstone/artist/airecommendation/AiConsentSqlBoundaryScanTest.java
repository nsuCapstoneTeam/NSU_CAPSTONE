package com.nsu.capstone.artist.airecommendation;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 동의 표를 직접 읽는 곳이 늘면 판정 정의가 갈라진다. 다른 모듈은 공개 뷰만 읽는다(API 13 §6, §10 경계). */
class AiConsentSqlBoundaryScanTest {

    private static final Path MAIN = Path.of("src/main");
    private static final Path MIGRATIONS = Path.of("resources/db/migration");
    private static final String TABLE_CLASS = "java/com/nsu/capstone/artist/airecommendation/AiConsentTable.java";
    private static final String CATALOG = "java/com/nsu/capstone/recommendation/result/JdbcMusicCatalog.java";
    private static final String SEND_GATE = "java/com/nsu/capstone/music/RegistrationSendGate.java";
    private static final String TABLE_AND_STATUS_VIEW = "\\b(ai_analysis_consents|ai_recommendation_status)\\b";

    @Test
    void onlyThisModuleReadsTheConsentTableAndTheStatusView() throws IOException {
        assertThat(sourcesMentioning(MAIN, TABLE_AND_STATUS_VIEW)).containsExactly(TABLE_CLASS);
    }

    /** 허용하는 것은 파일 이름이 아니라 그 자리의 파일이다. */
    @Test
    void aFileNamedLikeAnAllowedOneInAnotherPackageIsReportedByItsPath(@TempDir Path main) throws IOException {
        Path copy = Files.createDirectories(main.resolve("java/com/other")).resolve("AiConsentTable.java");
        Files.writeString(copy, "SELECT * FROM ai_analysis_consents");
        Path migration =
                Files.createDirectories(main.resolve("resources/db/migration")).resolve("V1__consents.sql");
        Files.writeString(migration, "CREATE TABLE ai_analysis_consents ()");

        assertThat(sourcesMentioning(main, TABLE_AND_STATUS_VIEW))
                .containsExactly("java/com/other/AiConsentTable.java");
    }

    @Test
    void otherModulesReadTheEnabledArtistsViewOnlyFromTheAllowedPlaces() throws IOException {
        // RegistrationSendGate는 NSU-63 PR-B의 AI 전송 전 확인이다(ADR ai_recommendation_optin/00 결정 12)
        assertThat(sourcesMentioning(MAIN, "\\bai_recommendation_enabled_artists\\b"))
                .contains(TABLE_CLASS, CATALOG)
                .isSubsetOf(Set.of(TABLE_CLASS, CATALOG, SEND_GATE));
    }

    /** 마이그레이션을 뺀 운영 소스와 설정 가운데 regex가 나오는 파일. main 기준 상대 경로를 {@code /}로 적는다. */
    private static List<String> sourcesMentioning(Path main, String regex) throws IOException {
        Pattern pattern = Pattern.compile("(?i)" + regex);
        List<String> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(main)) {
            for (Path file : files.filter(Files::isRegularFile)
                    .filter(path -> !main.relativize(path).startsWith(MIGRATIONS))
                    .filter(path -> path.toString().matches(".*\\.(java|sql|properties|ya?ml|xml)"))
                    .toList()) {
                if (pattern.matcher(Files.readString(file)).find()) {
                    found.add(main.relativize(file).toString().replace(File.separatorChar, '/'));
                }
            }
        }
        return found;
    }
}

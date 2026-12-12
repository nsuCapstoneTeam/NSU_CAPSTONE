package com.nsu.capstone.verification.evidence;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * 원칙 테스트(ADR artist_trust_architecture/10 9번, NSU-33 AC "Trust Signal이 Matching Score와 별도로 관리된다"):
 * 증빙 확인 기록은 표시 전용이다. 추천·유사도·AI 입력 등 모듈 밖 코드가 이 기록에 닿는 길을 막는다. import만 보지 않고,
 * 모듈 밖 {@code src/main} 파일(Java, SQL, 설정)에 패키지 이름이나 테이블 이름이 문자열로라도 나오면 실패한다.
 * 완전 수식 이름(FQN)이나 native SQL로 읽는 경로도 이렇게 걸린다.
 */
class EvidenceVerificationDisplayOnlyScanTest {

    private static final Path MAIN = Paths.get("src/main");
    private static final Path MODULE = Paths.get("src/main/java/com/nsu/capstone/verification/evidence");
    private static final Path WISH = MODULE.resolve("wish");
    private static final List<String> FORBIDDEN = List.of("verification.evidence", "evidence_verification");
    private static final Pattern WRITE_STATEMENT = Pattern.compile(
            "\\b(?:INSERT\\s+INTO|DELETE\\s+FROM|MERGE\\s+INTO"
                    + "|UPDATE\\s+(?:[\\w.\"]+\\s+(?:(?:AS\\s+)?[\\w\"]+\\s+)?)?SET)\\b",
            Pattern.CASE_INSENSITIVE);

    /**
     * 이 모듈이 만든 마이그레이션과 탈퇴 파기 절차(ADR authentication/02 D5, V36과 그것을 다시 정의한 V39·V40·V41)만 테이블 이름을 쓸
     * 수 있다. 희망 항목 표의 마이그레이션은 번호가 바뀌어도 맞게 이름 끝으로 고른다.
     */
    private static final Set<String> ALLOWED_MIGRATIONS = Set.of(
            "src/main/resources/db/migration/V12__create_evidence_verifications.sql",
            "src/main/resources/db/migration/V36__account_withdrawal.sql",
            "src/main/resources/db/migration/V39__offers.sql",
            "src/main/resources/db/migration/V40__add_event_venue_address.sql",
            "src/main/resources/db/migration/V41__create_performance_video_links.sql");

    private static final String WISH_MIGRATION_SUFFIX = "__create_evidence_verification_wishes.sql";

    private static boolean isAllowedMigration(Path path) {
        String name = path.toString().replace('\\', '/');
        return ALLOWED_MIGRATIONS.contains(name)
                || (name.startsWith("src/main/resources/db/migration/") && name.endsWith(WISH_MIGRATION_SUFFIX));
    }

    @Test
    void 모듈_밖_운영_파일은_증빙_확인_패키지나_테이블_이름을_문자열로도_쓰지_않는다() throws IOException {
        List<String> violations;
        try (Stream<Path> files = Files.walk(MAIN)) {
            violations = files.filter(Files::isRegularFile)
                    .filter(path -> !path.startsWith(MODULE))
                    .filter(path -> !isAllowedMigration(path))
                    .filter(EvidenceVerificationDisplayOnlyScanTest::mentionsForbidden)
                    .map(Path::toString)
                    .toList();
        }

        assertThat(violations).as("증빙 확인 기록에 닿는 모듈 밖 파일").isEmpty();
    }

    @Test
    void 스캔이_실제로_모듈_안의_금지_문자열을_찾을_수_있다() throws IOException {
        // 이 검사가 아무것도 못 찾는 상태(경로 오류 등)로 통과하지 않게, 모듈 안에서는 찾아지는지 확인한다
        List<String> hits;
        try (Stream<Path> files = Files.walk(MODULE)) {
            hits = files.filter(Files::isRegularFile)
                    .filter(EvidenceVerificationDisplayOnlyScanTest::mentionsForbidden)
                    .map(Path::toString)
                    .toList();
        }

        assertThat(hits).isNotEmpty();
    }

    @Test
    void 희망_항목_마이그레이션_예외는_파일_하나뿐이다() throws IOException {
        try (Stream<Path> files = Files.walk(MAIN.resolve("resources/db/migration"))) {
            assertThat(files.filter(path -> path.toString().endsWith(WISH_MIGRATION_SUFFIX)))
                    .hasSize(1);
        }
    }

    @Test
    void 모듈에서_wish_밖의_파일은_희망_항목_표와_패키지를_쓰지_않는다() throws IOException {
        List<String> violations;
        try (Stream<Path> files = Files.walk(MODULE)) {
            violations = files.filter(Files::isRegularFile)
                    .filter(path -> !path.startsWith(WISH))
                    .filter(path ->
                            mentions(path, List.of("evidence_verification_wishes", "verification.evidence.wish")))
                    .map(Path::toString)
                    .toList();
        }

        assertThat(violations).as("희망 항목에 닿는 wish 밖 파일").isEmpty();
    }

    @Test
    void wish_패키지의_파일은_기록_표를_쓰지_않는다() throws IOException {
        List<String> violations;
        try (Stream<Path> files = Files.walk(WISH)) {
            violations = files.filter(Files::isRegularFile)
                    .filter(path ->
                            mentions(path, List.of("evidence_verifications", "evidence_verification_audit_events")))
                    .map(Path::toString)
                    .toList();
        }

        assertThat(violations).as("기록 표에 닿는 wish 파일").isEmpty();
    }

    @Test
    void 모듈에서_wish_밖의_파일에는_SQL_쓰기_문장이_없다() throws IOException {
        List<String> violations;
        try (Stream<Path> files = Files.walk(MODULE)) {
            violations = files.filter(Files::isRegularFile)
                    .filter(path -> !path.startsWith(WISH))
                    .filter(path -> matches(path, WRITE_STATEMENT))
                    .map(Path::toString)
                    .toList();
        }

        assertThat(violations).as("SQL 쓰기 문장이 있는 wish 밖 파일").isEmpty();
    }

    @Test
    void 쓰기_문장_스캔이_실제로_wish_안의_쓰기_문장을_찾을_수_있다() throws IOException {
        try (Stream<Path> files = Files.walk(WISH)) {
            assertThat(files.filter(Files::isRegularFile).filter(path -> matches(path, WRITE_STATEMENT)))
                    .isNotEmpty();
        }
    }

    @Test
    void 쓰기_문장_패턴은_SQL_없는_선언과_주석에_맞지_않는다() {
        List<String> notSql = List.of(
                "void delete(UUID artistId, VerificationType type) {", "// 삭제는 delete로 한다", "/** update 하지 않는다 */");

        assertThat(notSql).noneMatch(line -> WRITE_STATEMENT.matcher(line).find());
    }

    @Test
    void 쓰기_문장_패턴은_실제_SQL_쓰기_문장에_맞는다() {
        List<String> sql = List.of(
                "INSERT INTO t (a) VALUES (1)",
                "UPDATE t SET a = 1",
                "UPDATE users u SET a = 1",
                "DELETE FROM t WHERE a = 1",
                "INSERT INTO t (a) VALUES (1) ON CONFLICT (a) DO UPDATE SET a = 2",
                "delete\n  from t");

        assertThat(sql).allMatch(statement -> WRITE_STATEMENT.matcher(statement).find());
    }

    private static boolean mentions(Path path, List<String> words) {
        try {
            String content = Files.readString(path);
            return words.stream().anyMatch(content::contains);
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean matches(Path path, Pattern pattern) {
        try {
            return pattern.matcher(Files.readString(path)).find();
        } catch (IOException e) {
            return false;
        }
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

package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.event.domain.EventType;
import com.nsu.capstone.event.domain.Genre;
import com.nsu.capstone.event.domain.Mood;
import com.nsu.capstone.event.domain.Tempo;
import com.nsu.capstone.event.domain.Vocal;
import com.nsu.capstone.recommendation.eligibility.domain.EligibilityCondition;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;

/** 추천 결과 두 표의 칸과 제약(ADR recommendation_generation/00 §9.1). */
class ResultSchemaIntegrationTest extends EventIntegrationTestBase {

    static Stream<Arguments> enumColumns() {
        return Stream.of(
                Arguments.of("recommendation_results", "event_type", names(EventType.values())),
                Arguments.of("recommendation_results", "genres", names(Genre.values())),
                Arguments.of("recommendation_results", "mood", names(Mood.values())),
                Arguments.of("recommendation_results", "tempo", names(Tempo.values())),
                Arguments.of("recommendation_results", "vocal", names(Vocal.values())),
                Arguments.of("recommendation_result_items", "passed_conditions", names(EligibilityCondition.values())));
    }

    /** enum에 값을 더하고 마이그레이션의 CHECK를 빠뜨리면 저장하는 순간 500이 된다. */
    @ParameterizedTest(name = "{0}.{1}")
    @MethodSource("enumColumns")
    void allowsExactlyTheValuesOfTheEnum(String table, String column, List<String> values) {
        List<String> definitions = jdbcTemplate.queryForList("""
                SELECT pg_get_constraintdef(c.oid)
                FROM pg_constraint c
                JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY (c.conkey)
                WHERE c.conrelid = CAST(? AS regclass) AND c.contype = 'c' AND a.attname = ?
                """, String.class, table, column);

        Set<String> allowed = new TreeSet<>();
        for (String definition : definitions) {
            Matcher literal = Pattern.compile("'([^']*)'").matcher(definition);
            while (literal.find()) {
                allowed.add(literal.group(1));
            }
        }
        assertThat(allowed).containsExactlyInAnyOrderElementsOf(values);
    }

    /** 행사의 이름·장소·설명 같은 자유 입력 값은 결과에 복사하지 않는다. 칸을 더하려면 이 목록을 고쳐야 한다. */
    @Test
    void keepsNoColumnBeyondTheAgreedOnes() {
        assertThat(columnsOf("recommendation_results"))
                .containsExactly(
                        "id",
                        "event_id",
                        "requested_by",
                        "created_at",
                        "event_type",
                        "genres",
                        "mood",
                        "tempo",
                        "vocal",
                        "keyphrase",
                        "mapping_version",
                        "result_version",
                        "event_fingerprint",
                        "fingerprint_version");
        assertThat(columnsOf("recommendation_result_items"))
                .containsExactly(
                        "result_id", "rank", "music_id", "audio_revision", "music_similarity", "passed_conditions");
    }

    @ParameterizedTest
    @ValueSource(strings = {"NaN", "Infinity", "-0.001", "100.001"})
    void rejectsASimilarityOutsideZeroToOneHundred(String similarity) throws Exception {
        UUID resultId = insertHead(UUID.fromString(registeredId(validBody())));

        assertThatThrownBy(() -> jdbcTemplate.update("""
                        INSERT INTO recommendation_result_items
                            (result_id, rank, music_id, audio_revision, music_similarity, passed_conditions)
                        VALUES (?, 1, ?, 1, CAST(? AS double precision), '{}')
                        """, resultId, uuidV7Generator.generate(), similarity))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_recommendation_result_items_music_similarity");
    }

    @Test
    void rejectsAnItemForASongThatDoesNotExist() throws Exception {
        UUID resultId = insertHead(UUID.fromString(registeredId(validBody())));

        assertThatThrownBy(() -> jdbcTemplate.update("""
                        INSERT INTO recommendation_result_items
                            (result_id, rank, music_id, audio_revision, music_similarity, passed_conditions)
                        VALUES (?, 1, ?, 1, 50, '{}')
                        """, resultId, uuidV7Generator.generate()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("recommendation_result_items_music_id_fkey");
    }

    private UUID insertHead(UUID eventId) {
        UUID id = uuidV7Generator.generate();
        jdbcTemplate.update("""
                INSERT INTO recommendation_results
                    (id, event_id, requested_by, created_at, event_type, genres, keyphrase, mapping_version,
                     event_fingerprint, fingerprint_version)
                VALUES (?, ?, ?, now(), 'CONCERT', '{POP}', 'a pop song', 1, repeat('a', 64), 1)
                """, id, eventId, partner.getId());
        return id;
    }

    private List<String> columnsOf(String table) {
        return jdbcTemplate.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_name = ? ORDER BY ordinal_position",
                String.class,
                table);
    }

    private static List<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).toList();
    }
}

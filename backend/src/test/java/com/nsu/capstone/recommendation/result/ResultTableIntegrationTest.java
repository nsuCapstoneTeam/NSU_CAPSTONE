package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.event.domain.EventType;
import com.nsu.capstone.event.domain.Genre;
import com.nsu.capstone.event.domain.Mood;
import com.nsu.capstone.event.domain.MusicConditions;
import com.nsu.capstone.event.domain.Vocal;
import com.nsu.capstone.event.recommendation.EventFingerprint;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.recommendation.eligibility.domain.EligibilityCondition;
import com.nsu.capstone.recommendation.eligibility.domain.EligibleMusic;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class ResultTableIntegrationTest extends EventIntegrationTestBase {

    private static final List<EligibilityCondition> PASSED =
            List.of(EligibilityCondition.ACCOUNT_ACTIVE, EligibilityCondition.COPYRIGHT_SATISFIED);
    private static final MusicConditions CONDITIONS = new MusicConditions(
            EventType.UNIVERSITY_FESTIVAL, List.of(Genre.POP, Genre.ROCK), Mood.ENERGETIC, null, Vocal.WITH_VOCALS);
    private static final EventFingerprint FINGERPRINT = new EventFingerprint("0123456789abcdef".repeat(4));

    @Autowired
    private ResultTable results;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void storesTheDraftAsOneHeadRowAndItsSongsInRankOrder() throws Exception {
        RankedMusic first = ranked(3, 91.25);
        RankedMusic second = ranked(1, 80.0);
        ResultDraft draft = draft(new Ranking("clap-2026.11", List.of(first, second)));

        // TIMESTAMPTZ는 마이크로초까지다. 돌려준 값이 저장한 값과 같아야 다시 읽은 결과와 어긋나지 않는다.
        StoredResult saved = insert(draft, Instant.parse("2026-10-18T01:00:00.123456789Z"));

        Instant createdAt = Instant.parse("2026-10-18T01:00:00.123456Z");
        assertThat(saved)
                .isEqualTo(new StoredResult(
                        draft.id(),
                        draft.eventId(),
                        createdAt,
                        CONDITIONS,
                        FINGERPRINT,
                        1,
                        List.of(
                                new StoredItem(1, first.revision(), 91.25, PASSED),
                                new StoredItem(2, second.revision(), 80.0, PASSED))));
        assertThat(jdbcTemplate.queryForMap("""
                        SELECT event_id, requested_by, event_type, array_to_string(genres, ',') AS genres, mood, tempo,
                               vocal, keyphrase, mapping_version, result_version, event_fingerprint, fingerprint_version
                        FROM recommendation_results WHERE id = ?
                        """, draft.id()))
                .containsEntry("event_id", draft.eventId())
                .containsEntry("requested_by", partner.getId())
                .containsEntry("event_type", "UNIVERSITY_FESTIVAL")
                .containsEntry("genres", "POP,ROCK")
                .containsEntry("mood", "ENERGETIC")
                .containsEntry("tempo", null)
                .containsEntry("vocal", "WITH_VOCALS")
                .containsEntry("keyphrase", "an energetic rock song")
                .containsEntry("mapping_version", 1)
                .containsEntry("result_version", "clap-2026.11")
                .containsEntry("event_fingerprint", FINGERPRINT.value())
                .containsEntry("fingerprint_version", 1);
        assertThat(jdbcTemplate
                        .queryForObject(
                                "SELECT created_at FROM recommendation_results WHERE id = ?",
                                OffsetDateTime.class,
                                draft.id())
                        .toInstant())
                .isEqualTo(createdAt);
        assertThat(jdbcTemplate.query(
                        """
                        SELECT rank, music_id, audio_revision, music_similarity,
                               array_to_string(passed_conditions, ',') AS passed
                        FROM recommendation_result_items WHERE result_id = ? ORDER BY rank
                        """,
                        (rs, row) -> tuple(
                                rs.getInt("rank"),
                                rs.getObject("music_id", UUID.class),
                                rs.getLong("audio_revision"),
                                rs.getDouble("music_similarity"),
                                rs.getString("passed")),
                        draft.id()))
                .containsExactly(
                        tuple(1, first.music().musicId(), 3L, 91.25, "ACCOUNT_ACTIVE,COPYRIGHT_SATISFIED"),
                        tuple(2, second.music().musicId(), 1L, 80.0, "ACCOUNT_ACTIVE,COPYRIGHT_SATISFIED"));
    }

    @Test
    void storesAResultWithoutSongsAndWithoutAResultVersion() throws Exception {
        ResultDraft draft = draft(Ranking.empty());

        StoredResult saved = insert(draft, NOW);

        assertThat(saved.items()).isEmpty();
        assertThat(jdbcTemplate.queryForMap(
                        "SELECT result_version FROM recommendation_results WHERE id = ?", draft.id()))
                .containsEntry("result_version", null);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM recommendation_result_items", Integer.class))
                .isZero();
    }

    private ResultDraft draft(Ranking ranking) throws Exception {
        return new ResultDraft(
                uuidV7Generator.generate(),
                UUID.fromString(registeredId(validBody())),
                partner.getId(),
                CONDITIONS,
                "an energetic rock song",
                1,
                FINGERPRINT,
                ranking);
    }

    private StoredResult insert(ResultDraft draft, Instant createdAt) {
        return new TransactionTemplate(transactionManager).execute(status -> results.insert(draft, createdAt));
    }

    private RankedMusic ranked(long audioRevision, double similarity) {
        UUID artistId =
                newUser(UserRole.ARTIST, UUID.randomUUID() + "@example.com").getId();
        UUID musicId = new SongRows(jdbcTemplate, uuidV7Generator).song(artistId, "곡");
        return new RankedMusic(new EligibleMusic(musicId, audioRevision, artistId, PASSED), similarity);
    }
}

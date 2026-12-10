package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.StatementCountingConfiguration;
import com.nsu.capstone.StatementLog;
import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.music.domain.RightsBasis;
import com.nsu.capstone.recommendation.eligibility.domain.MusicCandidate;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Import(StatementCountingConfiguration.class)
class JdbcMusicCatalogIntegrationTest extends EventIntegrationTestBase {

    @Autowired
    private MusicCatalog catalog;

    @Autowired
    private StatementLog statements;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private static final String AI_RECOMMENDATION = "/api/v1/me/ai-recommendation";

    private SongRows songs;
    private User artist;

    /** 동의와 revision이 users를 참조하므로 부모 클래스의 사용자 정리보다 먼저 지운다. */
    @AfterEach
    void deleteAiRecommendationRows() {
        jdbcTemplate.update("DELETE FROM ai_analysis_consents");
        jdbcTemplate.update("DELETE FROM ai_recommendation_revisions");
    }

    @BeforeEach
    void prepareArtist() {
        songs = new SongRows(jdbcTemplate, uuidV7Generator);
        artist = newUser(UserRole.ARTIST, "artist@example.com");
        jdbcTemplate.update("UPDATE users SET created_at = '2026-09-01T00:00:00Z' WHERE id = ?", artist.getId());
    }

    @Test
    void readsTheActiveRevisionAndTheCurrentValuesOfASong() {
        UUID musicId = songs.song(artist.getId(), "첫 곡");
        songs.revision(musicId, 1, "FAILED");
        songs.revision(musicId, 2, "ACTIVE");

        assertThat(catalog.facts(List.of(musicId)))
                .containsExactly(entry(
                        musicId,
                        new MusicFacts(
                                musicId,
                                artist.getId(),
                                "첫 곡",
                                false,
                                OptionalLong.of(2),
                                RightsBasis.DECLARED,
                                false,
                                false,
                                Instant.parse("2026-09-01T00:00:00Z"))));
    }

    /** 교체한 새 음원이 처리 중이면 곡은 있고 지금 쓸 revision이 없다. */
    @Test
    void knowsASongThatHasNoActiveRevision() {
        UUID musicId = songs.song(artist.getId(), "첫 곡");
        songs.revision(musicId, 1, "FAILED");
        songs.revision(musicId, 2, "PROCESSING");

        assertThat(catalog.facts(List.of(musicId)))
                .hasEntrySatisfying(
                        musicId, facts -> assertThat(facts.activeRevision()).isEmpty());
    }

    @Test
    void tellsWhichSongsAreDeletedOrSuspended() {
        UUID deleted = activeSong("지운 곡");
        UUID suspended = activeSong("중단한 곡");
        jdbcTemplate.update(
                "UPDATE music SET deleted_at = now(), deleted_reason = 'AI_INPUT_REJECTED' WHERE id = ?", deleted);
        jdbcTemplate.update("UPDATE music SET suspended_at = now() WHERE id = ?", suspended);

        assertThat(catalog.facts(List.of(deleted, suspended)).values())
                .extracting(MusicFacts::musicId, MusicFacts::deleted, MusicFacts::suspended)
                .containsExactlyInAnyOrder(tuple(deleted, true, false), tuple(suspended, false, true));
    }

    @Test
    void leavesOutUnknownSongsAndAsksNothingForNoSongs() {
        UUID known = activeSong("첫 곡");

        assertThat(catalog.facts(List.of(known, uuidV7Generator.generate()))).containsOnlyKeys(known);

        statements.clear();
        assertThat(catalog.facts(List.of())).isEmpty();
        assertThat(statements.count()).isZero();
    }

    @Test
    void offersTheActiveRevisionOfEachSong() {
        UUID replaced = songs.song(artist.getId(), "교체한 곡");
        songs.revision(replaced, 1, "FAILED");
        songs.revision(replaced, 2, "ACTIVE");
        songs.revision(replaced, 3, "PROCESSING");
        songs.revision(songs.song(artist.getId(), "처리 중인 곡"), 1, "PROCESSING");
        songs.revision(songs.song(artist.getId(), "처리에 실패한 곡"), 1, "FAILED");

        assertThat(catalogRecommending(artist).activeCandidates())
                .containsExactly(new MusicCandidate(replaced, 2, artist.getId(), RightsBasis.DECLARED, false));
    }

    @Test
    void doesNotOfferADeletedSong() {
        UUID kept = activeSong("남긴 곡");
        UUID deleted = activeSong("지운 곡");
        jdbcTemplate.update(
                "UPDATE music SET deleted_at = now(), deleted_reason = 'AI_INPUT_REJECTED' WHERE id = ?", deleted);

        assertThat(catalogRecommending(artist).activeCandidates())
                .extracting(MusicCandidate::musicId)
                .containsExactly(kept);
    }

    /** 권리 중단(NSU-129)은 운영자가 이 칸을 채운다. 제외는 Eligibility의 저작권 조건이 한다. */
    @Test
    void marksASuspendedSongSoThatEligibilityRejectsIt() {
        UUID suspended = activeSong("중단한 곡");
        jdbcTemplate.update("UPDATE music SET suspended_at = now() WHERE id = ?", suspended);

        assertThat(catalogRecommending(artist).activeCandidates())
                .extracting(MusicCandidate::musicId, MusicCandidate::isSuspended)
                .containsExactly(tuple(suspended, true));
    }

    @Test
    void tellsWhetherTheArtistHasRecommendationTurnedOn() {
        UUID enabled = activeSong("켠 아티스트의 곡");
        User other = newUser(UserRole.ARTIST, "other@example.com");
        UUID disabled = songs.song(other.getId(), "끈 아티스트의 곡");
        songs.revision(disabled, 1, "ACTIVE");

        assertThat(catalogRecommending(artist).facts(List.of(enabled, disabled)).values())
                .extracting(MusicFacts::musicId, MusicFacts::artistRecommendationEnabled)
                .containsExactlyInAnyOrder(tuple(enabled, true), tuple(disabled, false));
    }

    /** 켠 아티스트의 곡만 AI로 보낼 수 있고, 끈 커밋 뒤에 시작한 읽기에서 바로 빠진다(SSOT AI-031, API 13 §10). */
    @Test
    void offersAnArtistsSongsOnlyWhileRecommendationIsTurnedOn() throws Exception {
        UUID musicId = activeSong("첫 곡");
        assertThat(catalog.activeCandidates()).isEmpty();

        turnOnRecommendation(artist);

        assertThat(catalog.activeCandidates())
                .extracting(MusicCandidate::musicId)
                .containsExactly(musicId);
        assertThat(catalog.facts(List.of(musicId)).get(musicId).artistRecommendationEnabled())
                .isTrue();

        turnOffRecommendation(artist);

        assertThat(catalog.activeCandidates()).isEmpty();
        assertThat(catalog.facts(List.of(musicId)).get(musicId).artistRecommendationEnabled())
                .isFalse();
    }

    /** 끄기 전에 시작한 스냅숏은 처음 상태를 끝까지 본다(recommendation_generation/00 §7.2 경계). */
    @Test
    void aSnapshotStartedBeforeTheTurnOffStillSeesTheSong() throws Exception {
        UUID musicId = activeSong("첫 곡");
        turnOnRecommendation(artist);
        TransactionTemplate snapshot = new TransactionTemplate(transactionManager);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);

        try (ExecutorService otherRequest = Executors.newSingleThreadExecutor()) {
            snapshot.executeWithoutResult(transaction -> {
                assertThat(catalog.activeCandidates()).hasSize(1);
                Future<Void> turnOff = otherRequest.submit(() -> {
                    turnOffRecommendation(artist);
                    return null;
                });
                assertThat(turnOff).succeedsWithin(Duration.ofSeconds(10));

                assertThat(catalog.facts(List.of(musicId)).get(musicId).artistRecommendationEnabled())
                        .isTrue();
            });
        }

        assertThat(catalog.activeCandidates()).isEmpty();
    }

    /** 곡 하나의 사실을 읽는 비용은 아티스트 수에 비례하지 않는다. 재생할 때마다 부르는 읽기다. */
    @Test
    void doesNotJudgeEveryArtistToReadOneSong() {
        UUID musicId = activeSong("첫 곡");
        addTurnedOnArtists(1000);

        new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
            long before = userRowsReadInThisSession();
            assertThat(catalog.facts(List.of(musicId)).get(musicId).artistRecommendationEnabled())
                    .isTrue();

            assertThat(userRowsReadInThisSession() - before).isLessThan(10);
        });
    }

    /** 기준 아티스트까지 모두 AI 추천을 켜고 곡을 가진 상태로 만든다. 통계를 갱신해 실행 계획이 크기를 알게 한다. */
    private void addTurnedOnArtists(int count) {
        jdbcTemplate.update("""
                INSERT INTO users
                SELECT (jsonb_populate_record(u, jsonb_build_object(
                           'id', gen_random_uuid(), 'email', 'bulk' || n || '@example.com'))).*
                FROM users u, generate_series(1, ?) AS n
                WHERE u.id = ?
                """, count, artist.getId());
        jdbcTemplate.update("""
                INSERT INTO music
                    (id, artist_id, title, is_cover, is_own_composition, has_third_party_rights,
                     is_collectively_managed, rights_basis, rights_warranty_version, rights_warranted_at,
                     upload_sha256, audio_revision, created_at)
                SELECT gen_random_uuid(), id, '다른 곡', FALSE, TRUE, FALSE, FALSE, 'DECLARED', 'v1', now(),
                       sha256(convert_to(id::text, 'UTF8')), 1, now()
                FROM users WHERE role = 'ARTIST' AND id <> ?
                """, artist.getId());
        jdbcTemplate.update("""
                INSERT INTO ai_analysis_consents (id, artist_id, consent_version, consented_at)
                SELECT gen_random_uuid(), id, 'v1', now() FROM users WHERE role = 'ARTIST'
                """);
        jdbcTemplate.execute("ANALYZE users, music, ai_analysis_consents, music_audio_revisions");
    }

    private long userRowsReadInThisSession() {
        return jdbcTemplate.queryForObject(
                "SELECT coalesce(sum(seq_tup_read + coalesce(idx_tup_fetch, 0)), 0) "
                        + "FROM pg_stat_xact_user_tables WHERE relname = 'users'",
                Long.class);
    }

    private void turnOnRecommendation(User user) throws Exception {
        mockMvc.perform(put(AI_RECOMMENDATION)
                        .header("Authorization", bearer(user))
                        .contentType(APPLICATION_JSON)
                        .content("{\"consentVersion\": \"v1\", \"revision\": 0}"))
                .andExpect(status().isOk());
    }

    private void turnOffRecommendation(User user) throws Exception {
        mockMvc.perform(delete(AI_RECOMMENDATION).header("Authorization", bearer(user)))
                .andExpect(status().isNoContent());
    }

    /** 동의를 만들지 않고 곡 조건만 본다. 켠 아티스트를 정하는 조각을 갈아 끼운다. */
    private JdbcMusicCatalog catalogRecommending(User enabled) {
        return new JdbcMusicCatalog(jdbc, "SELECT id FROM users WHERE id = '%s'".formatted(enabled.getId()));
    }

    private UUID activeSong(String title) {
        UUID musicId = songs.song(artist.getId(), title);
        songs.revision(musicId, 1, "ACTIVE");
        return musicId;
    }
}

package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.UserRole;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** AI 등록 점유와 해제(ADR music_upload/06 §5) */
class AudioRegistrationClaimIntegrationTest extends EventIntegrationTestBase {

    private static final RegistrationSendGate.Budgets BUDGETS = new RegistrationSendGate.Budgets(
            Duration.ofSeconds(63), Duration.ofSeconds(125), Duration.ofSeconds(63), Duration.ofMinutes(5));

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private UUID artistId;

    @BeforeEach
    void createArtist() {
        artistId = newUser(UserRole.ARTIST, "registration-claim@example.com").getId();
    }

    @Test
    void 등록_대기_곡을_점유하면_새_시도_행과_점유_토큰을_주고_곡_값을_돌려준다() {
        UUID musicId = song();

        List<ClaimedRevision> claimed = table(2).claim(2);

        assertThat(claimed).hasSize(1);
        ClaimedRevision revision = claimed.getFirst();
        assertThat(revision.ref()).isEqualTo(new RevisionRef(musicId, 1));
        assertThat(revision.artistId()).isEqualTo(artistId);
        assertThat(revision.sizeBytes()).isEqualTo(4);
        assertThat(revision.profile()).isEmpty();
        assertThat(revision.verdict()).isEmpty();
        Map<String, Object> stored = jdbcTemplate.queryForMap(
                "SELECT object_key, encode(sha256, 'hex') AS sha256 FROM music_audio_revisions WHERE music_id = ?",
                musicId);
        assertThat(revision.key().getValue()).isEqualTo(stored.get("object_key"));
        assertThat(revision.sha256().hex()).isEqualTo(stored.get("sha256"));
        Map<String, Object> attempt = jdbcTemplate.queryForMap("""
                SELECT attempts, lease_token, lease_until > now() + interval '9 minutes' AS leased
                FROM music_audio_registrations WHERE music_id = ?
                """, musicId);
        assertThat(attempt).containsEntry("attempts", 0).containsEntry("lease_token", revision.leaseToken());
        assertThat(attempt).containsEntry("leased", true);
    }

    private void setAttempt(UUID musicId, String assignments) {
        jdbcTemplate.update("UPDATE music_audio_registrations SET " + assignments + " WHERE music_id = ?", musicId);
    }

    private UUID song() {
        return RegistrationFixtures.processingSong(jdbcTemplate, artistId);
    }

    private AudioRegistrationTable table(int maxInFlight) {
        return table(maxInFlight, new RegistrationSendGate(jdbc, BUDGETS, "SELECT id FROM users"));
    }

    private AudioRegistrationTable table(int maxInFlight, RegistrationSendGate gate) {
        return new AudioRegistrationTable(
                jdbc,
                transactionManager,
                gate.eligibleSql(),
                maxInFlight,
                Duration.ofMinutes(10),
                Duration.ofMinutes(1),
                Duration.ofHours(1));
    }

    @Test
    void 자격이_없는_곡과_동의를_켜지_않은_아티스트의_곡은_점유하지_않는다() {
        UUID eligible = song();
        jdbcTemplate.update(
                "UPDATE music SET deleted_at = now(), deleted_reason = 'AI_INPUT_REJECTED' WHERE id = ?", song());
        jdbcTemplate.update("UPDATE music SET suspended_at = now() WHERE id = ?", song());
        jdbcTemplate.update("""
                UPDATE music SET rights_basis = 'DEMO_SEED', is_cover = NULL, is_own_composition = NULL,
                    has_third_party_rights = NULL, is_collectively_managed = NULL, rights_warranty_version = NULL,
                    rights_warranted_at = NULL
                WHERE id = ?
                """, song());
        jdbcTemplate.update("UPDATE music_audio_revisions SET processing_status = 'FAILED' WHERE music_id = ?", song());
        jdbcTemplate.update("UPDATE music SET audio_revision = 2 WHERE id = ?", song());

        assertThat(table(10, new RegistrationSendGate(jdbc, BUDGETS)).claim(10)).isEmpty();
        assertThat(table(10).claim(10))
                .extracting(revision -> revision.ref().musicId())
                .containsExactly(eligible);
    }

    @Test
    void 점유_중이거나_다음_시각_전인_곡은_점유하지_않고_만료된_점유는_새_토큰으로_넘겨받는다() {
        UUID musicId = song();
        AudioRegistrationTable table = table(10);
        ClaimedRevision first = table.claim(10).getFirst();

        assertThat(table.claim(10)).isEmpty();
        setAttempt(musicId, "lease_token = NULL, lease_until = NULL, next_attempt_at = now() + interval '1 minute'");
        assertThat(table.claim(10)).isEmpty();

        UUID expired = UUID.randomUUID();
        setAttempt(musicId, """
                lease_token = '%s', lease_until = now() - interval '1 second', next_attempt_at = now(),
                attempts = 3, generation_profile_sha256 = decode(repeat('ab', 32), 'hex'),
                ai_verdict = 'INPUT_REJECTED', ai_verdict_reason = 'silent'""".formatted(expired));
        ClaimedRevision again = table.claim(10).getFirst();

        assertThat(again.leaseToken())
                .isNotEqualTo(expired)
                .isEqualTo(jdbcTemplate.queryForObject(
                        "SELECT lease_token FROM music_audio_registrations WHERE music_id = ?", UUID.class, musicId));
        assertThat(again.profile()).contains(new Sha256("ab".repeat(32)));
        assertThat(again.verdict())
                .contains(new AttemptPolicy.AiVerdict(
                        AttemptPolicy.AiVerdict.Kind.INPUT_REJECTED, Optional.of("silent")));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT attempts FROM music_audio_registrations WHERE music_id = ?", Integer.class, musicId))
                .isEqualTo(3);
    }

    @Test
    void 후보로_읽은_뒤_다른_작업자가_연기한_곡은_점유하지_않는다() {
        UUID musicId = song();
        AudioRegistrationTable table = table(10);
        ClaimedRevision first = table.claim(10).getFirst();
        setAttempt(musicId, "lease_until = now() - interval '1 second'");

        CompletableFuture<List<ClaimedRevision>> successor = new TransactionTemplate(transactionManager)
                .execute(status -> {
                    // 커밋 전의 연기라 다음 점유는 옛 값으로 후보를 읽고, 갱신에서 이 행의 잠금을 기다린다
                    table.backOff(first, Duration.ZERO);
                    CompletableFuture<List<ClaimedRevision>> claiming =
                            CompletableFuture.supplyAsync(() -> table.claim(10));
                    awaitLockWait();
                    return claiming;
                });

        assertThat(successor.orTimeout(5, TimeUnit.SECONDS).join()).isEmpty();
    }

    private void awaitLockWait() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (jdbcTemplate.queryForObject("SELECT count(*) FROM pg_locks WHERE NOT granted", Integer.class) == 0) {
            assertThat(System.nanoTime()).as("점유가 행 잠금을 기다리지 않는다").isLessThan(deadline);
            Thread.onSpinWait();
        }
    }

    @Test
    void 시도_행이_없는_곡은_업로드_시각_있는_곡은_다음_시도_시각이_빠른_순서로_점유한다() {
        UUID returned = song();
        AudioRegistrationTable table = table(10);
        table.claim(1);
        setAttempt(returned, "lease_token = NULL, lease_until = NULL, next_attempt_at = now() - interval '1 minute'");
        uploadedAgo(returned, "10 minutes");
        UUID newer = song();
        uploadedAgo(newer, "30 seconds");
        UUID waiting = song();
        uploadedAgo(waiting, "5 minutes");

        assertThat(List.of(claimOne(table), claimOne(table), claimOne(table)))
                .containsExactly(waiting, returned, newer);
    }

    private static UUID claimOne(AudioRegistrationTable table) {
        return table.claim(1).getFirst().ref().musicId();
    }

    private void uploadedAgo(UUID musicId, String interval) {
        jdbcTemplate.update(
                "UPDATE music_audio_revisions SET created_at = now() - CAST(? AS interval) WHERE music_id = ?",
                interval,
                musicId);
    }

    @Test
    void AI가_처리_중일_수_있는_revision은_max_in_flight를_넘지_않고_끝난_행은_자리를_잡지_않는다() {
        song();
        song();
        song();
        AudioRegistrationTable table = table(2);

        List<ClaimedRevision> first = table.claim(10);

        assertThat(first).hasSize(2);
        assertThat(table.claim(10)).isEmpty();
        jdbcTemplate.update(
                "UPDATE music_audio_revisions SET processing_status = 'FAILED' WHERE music_id = ?",
                first.getFirst().ref().musicId());
        assertThat(table.claim(10)).hasSize(1);
    }

    @Test
    void AI가_처리_중일_수_있는_점유_없는_곡은_전역_여유와_무관하게_먼저_점유하고_새_곡은_남은_자리만큼_고른다() {
        UUID busy = song();
        table(1).claim(1);
        releaseBusy(busy);
        UUID oldest = song();
        uploadedAgo(oldest, "10 minutes");
        uploadedAgo(song(), "5 minutes");

        assertThat(table(2).claim(10))
                .extracting(revision -> revision.ref().musicId())
                .containsExactly(busy, oldest);

        releaseBusy(busy);
        setAttempt(oldest, "lease_token = NULL, lease_until = NULL, next_attempt_at = now()");
        assertThat(table(1).claim(10))
                .extracting(revision -> revision.ref().musicId())
                .containsExactly(busy);
    }

    private void releaseBusy(UUID musicId) {
        setAttempt(musicId, """
                lease_token = NULL, lease_until = NULL, next_attempt_at = now(),
                ai_busy_until = now() + interval '5 minutes'""");
    }

    @Test
    void 다른_서버가_점유_잠금을_잡고_있으면_기다리지_않고_아무것도_점유하지_않는다() {
        song();
        AudioRegistrationTable table = table(2);

        List<ClaimedRevision> claimed = new TransactionTemplate(transactionManager).execute(status -> {
            jdbcTemplate.execute("SELECT pg_advisory_xact_lock(hashtextextended('music-ai-registration:claim', 0))");
            return CompletableFuture.supplyAsync(() -> table.claim(2))
                    .orTimeout(5, TimeUnit.SECONDS)
                    .join();
        });

        assertThat(claimed).isEmpty();
        assertThat(table.claim(2)).hasSize(1);
    }

    @Test
    void 실패로_세는_연기는_점유를_풀고_횟수에_따라_간격을_두_배씩_늘리되_상한과_Retry_After를_따른다() {
        UUID musicId = song();
        AudioRegistrationTable table = table(2);

        backOffAfterClaim(table, musicId, 0, Duration.ZERO);
        assertAttempt(musicId, 1, 60);
        backOffAfterClaim(table, musicId, 1, Duration.ZERO);
        assertAttempt(musicId, 2, 120);
        backOffAfterClaim(table, musicId, 2, Duration.ofMinutes(30));
        assertAttempt(musicId, 3, 1800);
        backOffAfterClaim(table, musicId, 40, Duration.ZERO);
        assertAttempt(musicId, 41, 3600);
    }

    private void backOffAfterClaim(AudioRegistrationTable table, UUID musicId, int attempts, Duration retryAfter) {
        jdbcTemplate.update("UPDATE music_audio_registrations SET next_attempt_at = now() WHERE music_id = ?", musicId);
        ClaimedRevision claimed = table.claim(1).getFirst();
        setAttempt(musicId, "attempts = " + attempts);
        table.backOff(claimed, retryAfter);
    }

    /** 점유가 풀렸고 다음 시각이 마지막 갱신에서 {@code seconds}초 뒤다. */
    private void assertAttempt(UUID musicId, int attempts, long seconds) {
        assertThat(jdbcTemplate.queryForMap("""
                        SELECT attempts, lease_token, lease_until,
                            CAST(extract(epoch FROM next_attempt_at - updated_at) AS bigint) AS delay
                        FROM music_audio_registrations WHERE music_id = ?
                        """, musicId))
                .containsEntry("attempts", attempts)
                .containsEntry("lease_token", null)
                .containsEntry("lease_until", null)
                .containsEntry("delay", seconds);
    }

    @Test
    void 실패로_세지_않는_해제는_횟수를_두고_바로_다시_점유할_수_있게_하며_옛_토큰은_새_점유를_풀지_못한다() {
        UUID musicId = song();
        AudioRegistrationTable table = table(2);
        ClaimedRevision old = table.claim(1).getFirst();
        setAttempt(musicId, "attempts = 4, lease_until = now() - interval '1 second'");
        ClaimedRevision current = table.claim(1).getFirst();

        table.release(old);
        table.backOff(old, Duration.ZERO);

        assertThat(jdbcTemplate.queryForMap(
                        "SELECT attempts, lease_token FROM music_audio_registrations WHERE music_id = ?", musicId))
                .containsEntry("attempts", 4)
                .containsEntry("lease_token", current.leaseToken());
        table.release(current);
        assertAttempt(musicId, 4, 0);
        assertThat(table.claim(1)).hasSize(1);
    }
}

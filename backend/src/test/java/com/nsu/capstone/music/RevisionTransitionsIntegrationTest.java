package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.domain.UserRole;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

/** AI 등록의 상태 전이와 점유 토큰 펜싱(ADR music_upload/06 §10) */
class RevisionTransitionsIntegrationTest extends EventIntegrationTestBase {

    private static final Sha256 PROFILE = new Sha256("cd".repeat(32));

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private MusicTransactions transactions;

    @Autowired
    private MusicTable songs;

    @Autowired
    private MusicRequestSlots slots;

    @Autowired
    private MusicProperties properties;

    private UUID artistId;

    private UUID musicId;

    private AudioRegistrationTable attempts;

    private RevisionTransitions transitions;

    @BeforeEach
    void createSong() {
        artistId =
                newUser(UserRole.ARTIST, "registration-transition@example.com").getId();
        musicId = RegistrationFixtures.processingSong(jdbcTemplate, artistId);
        String eligible = new RegistrationSendGate(
                        jdbc,
                        new RegistrationSendGate.Budgets(
                                Duration.ofSeconds(1),
                                Duration.ofSeconds(1),
                                Duration.ofSeconds(1),
                                Duration.ofSeconds(1)),
                        "SELECT id FROM users")
                .eligibleSql();
        attempts = new AudioRegistrationTable(
                jdbc,
                transactionManager,
                eligible,
                1,
                Duration.ofMinutes(10),
                Duration.ofMinutes(1),
                Duration.ofHours(1));
        transitions = transitions(false);
    }

    @Test
    void activate는_revision을_ACTIVE로_바꾸고_확정한_profile을_남기며_점유와_AI_처리_중_기한을_지운다() {
        ClaimedRevision claimed = claim();
        setAttempt("attempts = 3, ai_busy_until = now() + interval '5 minutes', "
                + "generation_profile_sha256 = decode(repeat('ee', 32), 'hex')");

        RevisionTransitions.Outcome outcome = transitions.activate(claimed, Optional.of(PROFILE));

        assertThat(outcome).isEqualTo(RevisionTransitions.Outcome.APPLIED);
        assertThat(status()).isEqualTo("ACTIVE");
        assertThat(attempt())
                .containsEntry("attempts", 0)
                .containsEntry("lease_token", null)
                .containsEntry("ai_busy_until", null)
                .containsEntry("profile", PROFILE.hex())
                .containsEntry("due", true);
    }

    @Test
    void 통지를_켜면_activate는_바로_보낼_작업자_몫으로_다음_시각을_lease만큼_뒤에_둔다() {
        ClaimedRevision claimed = claim();

        transitions(true).activate(claimed, Optional.of(PROFILE));

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT extract(epoch FROM next_attempt_at - now()) FROM music_audio_registrations"
                                + " WHERE music_id = ?",
                        Double.class,
                        musicId))
                .isBetween(590.0, 600.0);
    }

    @Test
    void 쓰기_허가를_모두_잡아_두면_activate와_fail은_상한_안에_503이고_revision과_시도_행을_바꾸지_않는다() {
        ClaimedRevision claimed = claim();
        Map<String, Object> before = attempt();
        List<MusicRequestSlots.Slot> held = IntStream.range(0, properties.writePermits())
                .mapToObj(number ->
                        slots.writePermit(Deadline.in(Duration.ofSeconds(1)), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE))
                .toList();
        try {
            assertUnavailableWithinLimit(() -> transitions.activate(claimed, Optional.of(PROFILE)));
            assertUnavailableWithinLimit(() -> transitions.fail(claimed));
        } finally {
            held.forEach(MusicRequestSlots.Slot::close);
        }

        assertThat(status()).isEqualTo("PROCESSING");
        assertThat(attempt()).isEqualTo(before);
    }

    /** 이 테스트의 대기 상한은 3초다. */
    private static void assertUnavailableWithinLimit(ThrowingCallable call) {
        long started = System.nanoTime();

        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MUSIC_UPLOAD_UNAVAILABLE));

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(6));
    }

    private RevisionTransitions transitions(boolean notifyOnActivate) {
        return new RevisionTransitions(slots, transactions, songs, attempts, Duration.ofSeconds(3), notifyOnActivate);
    }

    private ClaimedRevision claim() {
        return attempts.claim(1).getFirst();
    }

    private String status() {
        return jdbcTemplate.queryForObject(
                "SELECT processing_status FROM music_audio_revisions WHERE music_id = ?", String.class, musicId);
    }

    private Map<String, Object> attempt() {
        return jdbcTemplate.queryForMap("""
                SELECT attempts, lease_token, ai_busy_until, encode(generation_profile_sha256, 'hex') AS profile,
                    next_attempt_at <= now() AS due
                FROM music_audio_registrations WHERE music_id = ?
                """, musicId);
    }

    private void setAttempt(String assignments) {
        jdbcTemplate.update("UPDATE music_audio_registrations SET " + assignments + " WHERE music_id = ?", musicId);
    }

    @Test
    void 만료된_점유를_넘겨받은_뒤_옛_작업자의_fail은_아무것도_바꾸지_않고_새_작업자의_fail만_적용된다() {
        ClaimedRevision old = claim();
        setAttempt("lease_until = now() - interval '1 second'");
        ClaimedRevision current = claim();

        assertThat(transitions.fail(old)).isEqualTo(RevisionTransitions.Outcome.LEASE_LOST);
        assertThat(status()).isEqualTo("PROCESSING");
        assertThat(attempt()).containsEntry("lease_token", current.leaseToken());

        setAttempt("ai_busy_until = now() + interval '5 minutes'");
        assertThat(transitions.fail(current)).isEqualTo(RevisionTransitions.Outcome.APPLIED);
        assertThat(status()).isEqualTo("FAILED");
        assertThat(attempt()).containsEntry("lease_token", null).containsEntry("ai_busy_until", null);
    }

    @Test
    void 점유를_넘겨받은_새_작업자의_activate는_옛_작업자의_fail_뒤에도_이긴다() {
        ClaimedRevision old = claim();
        setAttempt("lease_until = now() - interval '1 second'");
        ClaimedRevision current = claim();

        assertThat(transitions.fail(old)).isEqualTo(RevisionTransitions.Outcome.LEASE_LOST);

        assertThat(transitions.activate(current, Optional.of(PROFILE))).isEqualTo(RevisionTransitions.Outcome.APPLIED);
        assertThat(status()).isEqualTo("ACTIVE");
    }

    @Test
    void FAILED가_된_곡의_시도_행은_다시_고를_시각이_오지_않아_통지_조회_범위에서_빠진다() {
        ClaimedRevision claimed = claim();
        setAttempt("generation_profile_sha256 = decode(repeat('ee', 32), 'hex')");

        transitions.fail(claimed);

        assertThat(attempt()).containsEntry("due", false);
    }

    @Test
    void 지운_곡의_전이는_상태를_두고_점유만_푼다() {
        ClaimedRevision claimed = claim();
        setAttempt("attempts = 2");
        jdbcTemplate.update(
                "UPDATE music SET deleted_at = now(), deleted_reason = 'AI_INPUT_REJECTED' WHERE id = ?", musicId);

        assertThat(transitions.activate(claimed, Optional.of(PROFILE)))
                .isEqualTo(RevisionTransitions.Outcome.NOT_APPLICABLE);
        assertThat(status()).isEqualTo("PROCESSING");
        assertThat(attempt())
                .containsEntry("lease_token", null)
                .containsEntry("attempts", 2)
                .containsEntry("profile", null);
    }
}

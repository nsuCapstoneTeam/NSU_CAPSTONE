package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.UserRole;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

/** 020 ACTIVE 통지(ADR music_upload/06 §12). AI는 로컬 HTTP 대역이다. */
@ExtendWith(OutputCaptureExtension.class)
class ActiveNotifierIntegrationTest extends EventIntegrationTestBase {

    private static final String PROFILE = "cd".repeat(32);

    private static final Duration LEASE = Duration.ofMinutes(10);

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final FakeAudioAi ai = new FakeAudioAi();

    private final RecordingAlertSender operator = new RecordingAlertSender();

    private final RegistrationAlerts alerts = new RegistrationAlerts(operator, Duration.ZERO, Clock.systemUTC());

    private UUID artistId;

    @BeforeEach
    void createArtist() {
        artistId = newUser(UserRole.ARTIST, "registration-notify@example.com").getId();
    }

    @AfterEach
    void stop() {
        ai.close();
        alerts.stop();
    }

    @Test
    void 통지_대기인_ACTIVE만_잡아_보내고_받았으면_통지_시각을_남겨_다시_잡지_않는다() {
        UUID waiting = activeSong(PROFILE);
        activeSong(null);
        UUID deleted = activeSong(PROFILE);
        jdbcTemplate.update(
                "UPDATE music SET deleted_at = now(), deleted_reason = 'AI_INPUT_REJECTED' WHERE id = ?", deleted);
        ai.answer(204, "");
        ActiveNotifier notifier = notifier(true);

        List<ActiveNotifier.ActiveRevision> claimed = notifier.claimDue(10);

        assertThat(claimed).extracting(due -> due.ref().musicId()).containsExactly(waiting);
        assertThat(notifier.claimDue(10)).isEmpty();
        notifier.send(claimed.getFirst());
        assertThat(ai.requests)
                .singleElement()
                .satisfies(request -> assertThat(request.text()).contains(PROFILE));
        makeDue(waiting);
        assertThat(notifier.claimDue(10)).isEmpty();
    }

    @Test
    void 잡은_뒤_지워진_곡은_보내지_않는다() {
        UUID musicId = activeSong(PROFILE);
        ai.answer(204, "");
        ActiveNotifier notifier = notifier(true);
        ActiveNotifier.ActiveRevision claimed = notifier.claimDue(10).getFirst();
        jdbcTemplate.update(
                "UPDATE music SET deleted_at = now(), deleted_reason = 'AI_INPUT_REJECTED' WHERE id = ?", musicId);

        notifier.send(claimed);

        assertThat(ai.requests).isEmpty();
    }

    @Test
    void 받지_못한_통지는_실패마다_두_배가_되는_backoff_뒤에_다시_잡힌다() throws InterruptedException {
        UUID musicId = activeSong(PROFILE);
        ai.answer(503, "{}");
        ai.answer(404, "");
        ActiveNotifier notifier = notifier(true);

        notifier.send(notifier.claimDue(10).getFirst());

        assertThat(secondsUntilNext(musicId)).isBetween(50.0, 60.0);
        makeDue(musicId);
        notifier.send(notifier.claimDue(10).getFirst());
        assertThat(secondsUntilNext(musicId)).isBetween(110.0, 120.0);
        assertThat(operator.nothingMore()).isTrue();
    }

    @Test
    void 거절된_통지는_backoff하고_설정_오류로_알린다() throws InterruptedException {
        UUID musicId = activeSong(PROFILE);
        ai.answer(401, "{}");
        ActiveNotifier notifier = notifier(true);

        notifier.send(notifier.claimDue(10).getFirst());

        assertThat(operator.next()).isEqualTo("[NSU] AI 음원 등록 설정 오류: 통지 거절");
        assertThat(secondsUntilNext(musicId)).isBetween(50.0, 60.0);
    }

    @Test
    void 통지_결과를_남기지_못해도_예외를_올리지_않고_경고를_남긴다(CapturedOutput output) {
        UUID musicId = activeSong(PROFILE);
        ai.answer(204, "");
        ActiveNotifier notifier = notifier(true);
        ActiveNotifier.ActiveRevision claimed = notifier.claimDue(10).getFirst();
        jdbcTemplate.execute("""
                CREATE FUNCTION reject_notified_mark() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.active_notified_at IS NOT NULL THEN RAISE EXCEPTION 'notified mark rejected'; END IF;
                    RETURN NEW;
                END $$
                """);
        jdbcTemplate.execute("""
                CREATE TRIGGER reject_notified_mark BEFORE UPDATE ON music_audio_registrations
                FOR EACH ROW EXECUTE FUNCTION reject_notified_mark()
                """);

        try {
            notifier.send(claimed);
        } finally {
            jdbcTemplate.execute("DROP FUNCTION reject_notified_mark() CASCADE");
        }

        assertThat(output).contains("AI 음원 ACTIVE 통지를 끝내지 못했다. musicId=" + musicId);
    }

    @Test
    void 통지를_끄면_통지_대기가_있어도_잡지_않고_바로_보내지도_않는다() {
        UUID musicId = activeSong(PROFILE);
        ai.answer(204, "");
        ActiveNotifier notifier = notifier(false);

        notifier.notifyNow(new RevisionRef(musicId, 1), Optional.of(new Sha256(PROFILE)));

        assertThat(notifier.claimDue(10)).isEmpty();
        assertThat(ai.requests).isEmpty();
    }

    private double secondsUntilNext(UUID musicId) {
        return jdbcTemplate.queryForObject(
                "SELECT extract(epoch FROM next_attempt_at - now()) FROM music_audio_registrations WHERE music_id = ?",
                Double.class,
                musicId);
    }

    private ActiveNotifier notifier(boolean enabled) {
        RegistrationSendGate gate = new RegistrationSendGate(
                jdbc,
                new RegistrationSendGate.Budgets(
                        Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofMinutes(5)));
        HttpAudioEmbeddingClient.Timeouts timeouts =
                new HttpAudioEmbeddingClient.Timeouts(Duration.ofSeconds(2), Duration.ofSeconds(2));
        AudioRegistrationTable attempts = new AudioRegistrationTable(
                jdbc, transactionManager, gate.eligibleSql(), 1, LEASE, Duration.ofMinutes(1), Duration.ofHours(1));
        return new ActiveNotifier(
                enabled,
                gate,
                new HttpAudioEmbeddingClient(ai.baseUrl(), timeouts, timeouts, ai.noToken()),
                attempts,
                alerts);
    }

    /** 방금 ACTIVE가 된 곡. {@code profile}이 없으면 통지할 수 없다. */
    private UUID activeSong(String profile) {
        UUID musicId = RegistrationFixtures.processingSong(jdbcTemplate, artistId);
        jdbcTemplate.update(
                "UPDATE music_audio_revisions SET processing_status = 'ACTIVE' WHERE music_id = ?", musicId);
        jdbcTemplate.update("""
                INSERT INTO music_audio_registrations (music_id, audio_revision, attempts, next_attempt_at,
                    generation_profile_sha256, created_at, updated_at)
                VALUES (?, 1, 0, now(), decode(CAST(? AS text), 'hex'), now(), now())
                """, musicId, profile);
        return musicId;
    }

    private void makeDue(UUID musicId) {
        jdbcTemplate.update("UPDATE music_audio_registrations SET next_attempt_at = now() WHERE music_id = ?", musicId);
    }
}

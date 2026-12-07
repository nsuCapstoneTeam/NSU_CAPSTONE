package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.UserRole;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

/** AI 등록 tick과 작업 스레드(ADR music_upload/06 §5) */
@ExtendWith(OutputCaptureExtension.class)
class AudioRegistrationJobIntegrationTest extends EventIntegrationTestBase {

    private static final RegistrationSendGate.Budgets BUDGETS = new RegistrationSendGate.Budgets(
            Duration.ofSeconds(63), Duration.ofSeconds(125), Duration.ofSeconds(63), Duration.ofMinutes(5));

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final BlockingQueue<ClaimedRevision> processing = new LinkedBlockingQueue<>();

    private final CountDownLatch finish = new CountDownLatch(1);

    private final RecordingAlertSender operator = new RecordingAlertSender();

    private final RegistrationAlerts alerts = new RegistrationAlerts(operator, Duration.ZERO, Clock.systemUTC());

    private final FakeAudioAi ai = new FakeAudioAi();

    private AudioRegistrationJob job;

    private UUID artistId;

    @BeforeEach
    void createArtist() {
        artistId = newUser(UserRole.ARTIST, "registration-job@example.com").getId();
    }

    @AfterEach
    void stopJob() {
        finish.countDown();
        job.stop();
        alerts.stop();
        ai.close();
    }

    @Test
    void tick은_남은_자리만큼_점유해_작업_스레드에서_처리하고_자리가_없으면_점유하지_않는다() throws InterruptedException {
        song();
        song();
        song();
        job = job(true, 2, this::holdUntilFinished);

        job.tick();
        job.tick();

        assertThat(processing.poll(5, TimeUnit.SECONDS)).isNotNull();
        assertThat(processing.poll(5, TimeUnit.SECONDS)).isNotNull();
        assertThat(leased()).isEqualTo(2);
    }

    @Test
    void 꺼져_있으면_점유하지_않는다() {
        song();
        job = job(false, 1, this::holdUntilFinished);

        job.tick();

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM music_audio_registrations", Integer.class))
                .isZero();
    }

    @Test
    void 작업_스레드에_맡기지_못한_점유는_바로_푼다() {
        song();
        job = job(true, 1, this::holdUntilFinished);
        job.stop();

        job.tick();

        assertThat(leased()).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM music_audio_registrations", Integer.class))
                .isOne();
    }

    @Test
    void 업로드_30분이_지난_처리_중_곡은_점유하지_못한_곡까지_곡마다_한_번_세어_알린다(CapturedOutput output) throws InterruptedException {
        UUID first = song();
        UUID second = song();
        uploadedAgo(first, 32);
        uploadedAgo(second, 31);
        job = job(true, 1, this::holdUntilFinished);

        job.tick();
        job.tick();

        assertThat(operator.next()).isEqualTo("[NSU] AI 음원 등록 지연: 새로 센 곡 2건");
        assertThat(operator.nothingMore()).isTrue();
        assertThat(output).contains(first.toString(), second.toString());
        // 점유하지 못한 곡의 새 행은 업로드 시각 순서를 그대로 지킨다
        assertThat(jdbcTemplate.queryForMap("""
                        SELECT g.attempts, g.lease_token, g.next_attempt_at = r.created_at AS in_upload_order
                        FROM music_audio_registrations g
                        JOIN music_audio_revisions r ON r.music_id = g.music_id AND r.audio_revision = g.audio_revision
                        WHERE g.music_id = ?
                        """, second))
                .containsEntry("attempts", 0)
                .containsEntry("lease_token", null)
                .containsEntry("in_upload_order", true);
    }

    @Test
    void 지연_곡을_세는_문장이_실패해도_경고만_남기고_점유한_곡은_처리한다(CapturedOutput output) throws InterruptedException {
        uploadedAgo(song(), 31);
        job = job(true, 1, this::holdUntilFinished);
        jdbcTemplate.execute("""
                CREATE FUNCTION reject_stuck_mark() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.stuck_alerted_at IS NOT NULL THEN RAISE EXCEPTION 'stuck mark rejected'; END IF;
                    RETURN NEW;
                END $$
                """);
        jdbcTemplate.execute("""
                CREATE TRIGGER reject_stuck_mark BEFORE INSERT OR UPDATE ON music_audio_registrations
                FOR EACH ROW EXECUTE FUNCTION reject_stuck_mark()
                """);
        try {
            job.tick();
        } finally {
            jdbcTemplate.execute("DROP FUNCTION reject_stuck_mark() CASCADE");
        }

        assertThat(processing.poll(5, TimeUnit.SECONDS)).isNotNull();
        assertThat(output).contains("AI 음원 등록 지연 곡을 세지 못했다");
    }

    @Test
    void 갓_올린_곡과_자격이_없는_곡과_이미_센_곡은_지연으로_세지_않는다() throws InterruptedException {
        UUID counted = song();
        uploadedAgo(counted, 40);
        job = job(true, 1, this::holdUntilFinished);
        job.tick();
        operator.next();
        song();
        UUID suspended = song();
        uploadedAgo(suspended, 40);
        jdbcTemplate.update("UPDATE music SET suspended_at = now() WHERE id = ?", suspended);
        uploadedAgo(song(), 31);

        job.tick();

        assertThat(operator.next()).isEqualTo("[NSU] AI 음원 등록 지연: 새로 센 곡 1건");
    }

    @Test
    void tick은_점유하고_남은_자리만큼_통지_대기를_작업_스레드에_넘긴다() throws InterruptedException {
        song();
        activeSong();
        activeSong();
        ai.answer(204, "");
        ai.answer(204, "");
        job = job(true, 2, this::holdUntilFinished);

        job.tick();

        assertThat(processing.poll(5, TimeUnit.SECONDS)).isNotNull();
        await().atMost(Duration.ofSeconds(5)).until(() -> notified() == 1);
        assertThat(ai.requests)
                .singleElement()
                .satisfies(request -> assertThat(request.uri().getPath()).endsWith("/active"));
    }

    private void activeSong() {
        UUID musicId = song();
        jdbcTemplate.update(
                "UPDATE music_audio_revisions SET processing_status = 'ACTIVE' WHERE music_id = ?", musicId);
        jdbcTemplate.update("""
                INSERT INTO music_audio_registrations (music_id, audio_revision, attempts, next_attempt_at,
                    generation_profile_sha256, created_at, updated_at)
                VALUES (?, 1, 0, now(), decode(repeat('cd', 32), 'hex'), now(), now())
                """, musicId);
    }

    private Integer notified() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM music_audio_registrations WHERE active_notified_at IS NOT NULL", Integer.class);
    }

    private void uploadedAgo(UUID musicId, int minutes) {
        jdbcTemplate.update(
                "UPDATE music_audio_revisions SET created_at = now() - make_interval(mins => ?) WHERE music_id = ?",
                minutes,
                musicId);
    }

    private void holdUntilFinished(ClaimedRevision claimed) {
        processing.add(claimed);
        try {
            finish.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private AudioRegistrationJob job(boolean enabled, int maxInFlight, Consumer<ClaimedRevision> process) {
        RegistrationSendGate gate = new RegistrationSendGate(jdbc, BUDGETS, "SELECT id FROM users");
        AudioRegistrationTable table = new AudioRegistrationTable(
                jdbc,
                transactionManager,
                gate.eligibleSql(),
                10,
                Duration.ofMinutes(10),
                Duration.ofMinutes(1),
                Duration.ofHours(1));
        HttpAudioEmbeddingClient.Timeouts timeouts =
                new HttpAudioEmbeddingClient.Timeouts(Duration.ofSeconds(2), Duration.ofSeconds(2));
        ActiveNotifier notifier = new ActiveNotifier(
                true,
                gate,
                new HttpAudioEmbeddingClient(ai.baseUrl(), timeouts, timeouts, ai.noToken()),
                table,
                alerts);
        return new AudioRegistrationJob(
                enabled, maxInFlight, table, process, alerts, Duration.ofMinutes(30), 100, notifier);
    }

    private UUID song() {
        return RegistrationFixtures.processingSong(jdbcTemplate, artistId);
    }

    private Integer leased() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM music_audio_registrations WHERE lease_token IS NOT NULL", Integer.class);
    }
}

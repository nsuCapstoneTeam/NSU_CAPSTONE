package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.UserRole;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

/** AI 등록 tick과 작업 스레드(ADR music_upload/06 §5) */
class AudioRegistrationJobIntegrationTest extends EventIntegrationTestBase {

    private static final RegistrationSendGate.Budgets BUDGETS = new RegistrationSendGate.Budgets(
            Duration.ofSeconds(63), Duration.ofSeconds(125), Duration.ofSeconds(63), Duration.ofMinutes(5));

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final BlockingQueue<ClaimedRevision> processing = new LinkedBlockingQueue<>();

    private final CountDownLatch finish = new CountDownLatch(1);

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

    private void holdUntilFinished(ClaimedRevision claimed) {
        processing.add(claimed);
        try {
            finish.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private AudioRegistrationJob job(boolean enabled, int maxInFlight, Consumer<ClaimedRevision> process) {
        AudioRegistrationTable table = new AudioRegistrationTable(
                jdbc,
                transactionManager,
                new RegistrationSendGate(jdbc, BUDGETS, "SELECT id FROM users").eligibleSql(),
                10,
                Duration.ofMinutes(10),
                Duration.ofMinutes(1),
                Duration.ofHours(1));
        return new AudioRegistrationJob(enabled, maxInFlight, table, process);
    }

    private void song() {
        RegistrationFixtures.processingSong(jdbcTemplate, artistId);
    }

    private Integer leased() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM music_audio_registrations WHERE lease_token IS NOT NULL", Integer.class);
    }
}

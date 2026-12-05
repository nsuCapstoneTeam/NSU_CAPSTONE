package com.nsu.capstone.music;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.UserRole;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 삭제를 켠 서버에서 AI의 입력 거절이 곡에 닿는 길(ADR music_upload/06 §11). 거절 창구는 서버에 조립한 빈이다. */
@Import(AiInputRejectionsIntegrationTest.StoreDouble.class)
@TestPropertySource(
        properties = {
            "music.storage.enabled=true",
            "music.storage.bucket=nsu205-test",
            "music.ai-rejection.delete-enabled=true"
        })
class AudioRegistrationInputRejectionIntegrationTest extends EventIntegrationTestBase {

    private static final byte[] CONTENT = "원본 음원".getBytes(UTF_8);

    private static final String INPUT_REJECTED =
            "{\"code\":\"INVALID_AUDIO_INPUT\",\"retryable\":false,\"reason\":\"audio_decode_failed\"}";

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
    private InputRejections rejections;

    @Autowired
    private RecordingObjectStore store;

    private final FakeAudioAi ai = new FakeAudioAi();

    private final RecordingAlertSender operator = new RecordingAlertSender();

    private final RegistrationAlerts alerts =
            new RegistrationAlerts(operator, Duration.ofMinutes(10), Clock.systemUTC());

    private UUID musicId;

    private AudioRegistrationTable attempts;

    private AudioRegistrationRun run;

    @BeforeEach
    void createSong() {
        store.reset();
        UUID artistId =
                newUser(UserRole.ARTIST, "registration-rejection@example.com").getId();
        musicId = RegistrationFixtures.processingSong(jdbcTemplate, artistId, CONTENT);
        store.contents.put(
                jdbcTemplate.queryForObject(
                        "SELECT object_key FROM music_audio_revisions WHERE music_id = ?", String.class, musicId),
                CONTENT);
        RegistrationSendGate gate = new RegistrationSendGate(
                jdbc,
                new RegistrationSendGate.Budgets(
                        Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofMinutes(5)),
                "SELECT id FROM users");
        attempts = new AudioRegistrationTable(
                jdbc,
                transactionManager,
                gate.eligibleSql(),
                1,
                Duration.ofMinutes(10),
                Duration.ofMinutes(1),
                Duration.ofHours(1));
        HttpAudioEmbeddingClient.Timeouts timeouts =
                new HttpAudioEmbeddingClient.Timeouts(Duration.ofSeconds(2), Duration.ofSeconds(2));
        HttpAudioEmbeddingClient client = new HttpAudioEmbeddingClient(ai.baseUrl(), timeouts, timeouts);
        run = new AudioRegistrationRun(
                new AttemptPolicy(Duration.ofMillis(10), Duration.ofMillis(10), 2),
                gate,
                client,
                store,
                attempts,
                new RevisionTransitions(slots, transactions, songs, attempts, Duration.ofSeconds(3), false),
                rejections,
                alerts,
                new ActiveNotifier(false, gate, client, attempts, alerts));
    }

    @AfterEach
    void stopAi() {
        ai.close();
        alerts.stop();
    }

    @Test
    void 확정된_입력_거절은_창구가_곡을_지우고_점유를_풀며_한_번_알린다() throws InterruptedException {
        ai.answer(422, INPUT_REJECTED);

        run.process(claim());

        assertThat(song())
                .containsEntry("deleted_reason", "AI_INPUT_REJECTED")
                .containsEntry("processing_status", "FAILED")
                .containsEntry("lease_token", null);
        assertThat(operator.next()).isEqualTo("[NSU] AI 음원 등록 입력 거절: 해석 실패(곡 삭제)");
        assertThat(operator.nothingMore()).isTrue();
    }

    @Test
    void 만료된_점유를_넘겨받는_사이에_옛_작업자가_남긴_입력_거절은_AI를_다시_부르지_않고_창구로_간다() throws InterruptedException {
        ClaimedRevision old = claim();
        jdbcTemplate.update(
                "UPDATE music_audio_registrations SET lease_until = now() - interval '1 second' WHERE music_id = ?",
                musicId);
        ai.answer(422, INPUT_REJECTED);

        CompletableFuture<ClaimedRevision> successor = new TransactionTemplate(transactionManager).execute(status -> {
            // 커밋 전의 판정이라 새 점유는 판정 없는 값으로 후보를 읽고, 갱신에서 이 행의 잠금을 기다린다
            attempts.recordVerdict(
                    old,
                    new AttemptPolicy.AiVerdict(
                            AttemptPolicy.AiVerdict.Kind.INPUT_REJECTED, Optional.of("audio_decode_failed")));
            CompletableFuture<ClaimedRevision> claiming = CompletableFuture.supplyAsync(this::claim);
            awaitLockWait();
            return claiming;
        });
        run.process(successor.orTimeout(5, TimeUnit.SECONDS).join());

        assertThat(ai.requests).isEmpty();
        assertThat(song())
                .containsEntry("deleted_reason", "AI_INPUT_REJECTED")
                .containsEntry("processing_status", "FAILED")
                .containsEntry("lease_token", null);
        assertThat(operator.next()).isEqualTo("[NSU] AI 음원 등록 입력 거절: 해석 실패(곡 삭제)");
        assertThat(operator.nothingMore()).isTrue();
    }

    private void awaitLockWait() {
        await().atMost(Duration.ofSeconds(5))
                .pollDelay(Duration.ZERO)
                .pollInterval(Duration.ofMillis(10))
                .pollInSameThread()
                .until(() ->
                        jdbcTemplate.queryForObject("SELECT count(*) FROM pg_locks WHERE NOT granted", Integer.class)
                                > 0);
    }

    private ClaimedRevision claim() {
        return attempts.claim(1).getFirst();
    }

    private Map<String, Object> song() {
        return jdbcTemplate.queryForMap("""
                SELECT m.deleted_reason, r.processing_status, g.lease_token
                FROM music m
                JOIN music_audio_revisions r ON r.music_id = m.id
                JOIN music_audio_registrations g ON g.music_id = r.music_id AND g.audio_revision = r.audio_revision
                WHERE m.id = ?
                """, musicId);
    }
}

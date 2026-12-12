package com.nsu.capstone.music;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.application.ArtistWriteAccess;
import com.nsu.capstone.identity.domain.UserRole;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

/**
 * DB 연결을 기다리다 만 AI 음원 등록은 실패로 세지 않는다(NSU-228, ADR db_timeouts/02 Decision 3). 운영 설정 그대로 풀을 채우므로 이
 * 클래스에서는 {@code connection-timeout}을 덮지 않는다.
 */
@ExtendWith(OutputCaptureExtension.class)
class AudioRegistrationConnectionWaitIntegrationTest extends EventIntegrationTestBase {

    private static final byte[] CONTENT = "원본 음원".getBytes(UTF_8);

    private static final String READY = "{\"generationProfileSha256\":\"" + "cd".repeat(32) + "\"}";

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private MusicTable songs;

    @Autowired
    private MusicRequestSlots slots;

    @Autowired
    private MusicProperties properties;

    @Autowired
    private InputRejections rejections;

    @Autowired
    private ArtistWriteAccess artistAccess;

    private final FakeAudioAi ai = new FakeAudioAi();

    private final RecordingObjectStore store = new RecordingObjectStore();

    private final RecordingAlertSender operator = new RecordingAlertSender();

    private final RegistrationAlerts alerts =
            new RegistrationAlerts(operator, Duration.ofMinutes(10), Clock.systemUTC());

    private UUID artistId;

    private UUID musicId;

    private RegistrationSendGate gate;

    private AudioRegistrationTable attempts;

    @BeforeEach
    void createSong() {
        artistId = newUser(UserRole.ARTIST, "registration-wait@example.com").getId();
        musicId = RegistrationFixtures.processingSong(jdbcTemplate, artistId, CONTENT);
        store.contents.put(objectKey(musicId), CONTENT);
        gate = new RegistrationSendGate(
                jdbc,
                new RegistrationSendGate.Budgets(
                        Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofMinutes(5)),
                "SELECT id FROM users");
        attempts = attemptsBackingOff(Duration.ofMinutes(1));
    }

    @AfterEach
    void stopAi() {
        ai.close();
        alerts.stop();
    }

    @Test
    void ACTIVE_전이의_트랜잭션이_연결_대기로_시작하지_못하면_세지_않고_바로_다시_잡을_수_있게_푼다() {
        ai.answer(201, READY);
        run(exhaustedAtStart()).process(claim());

        assertThat(attempt())
                .containsEntry("attempts", 0)
                .containsEntry("lease_token", null)
                .containsEntry("due", true);
    }

    @Test
    void 연결_대기가_아닌_이유로_전이를_시작하지_못하면_실패로_세어_연기한다() {
        ai.answer(201, READY);
        run(startingWith(() -> {
                    throw new CannotCreateTransactionException("시작 실패", new SQLException("연결 거부"));
                }))
                .process(claim());

        assertThat(attempt())
                .containsEntry("attempts", 1)
                .containsEntry("lease_token", null)
                .containsEntry("due", false);
    }

    @Test
    void 해제도_연결_대기로_실패하면_풀이_돌아온_뒤_다시_풀고_세지_않는다() {
        ai.answer(201, READY);
        byte[] otherContent = "다른 원본".getBytes(UTF_8);
        UUID other = RegistrationFixtures.processingSong(jdbcTemplate, artistId, otherContent);
        store.contents.put(objectKey(other), otherContent);
        AtomicBoolean first = new AtomicBoolean(true);
        attempts = spy(attempts);
        doAnswer(release -> {
                    List<Connection> held = first.getAndSet(false) ? takeAll() : List.of();
                    try {
                        return release.callRealMethod();
                    } finally {
                        closeAll(held);
                    }
                })
                .when(attempts)
                .release(any());
        ClaimedRevision claimed = claim();
        musicId = claimed.ref().musicId();

        run(exhaustedAtStart()).process(claimed);

        assertThat(attempt())
                .containsEntry("attempts", 0)
                .containsEntry("lease_token", null)
                .containsEntry("due", true);
        // max-in-flight=1이라 점유가 남아 있으면 아무 곡도 잡지 못한다
        assertThat(attempts.claim(1)).hasSize(1);
    }

    @Test
    void 해제가_점유_끝_deadline_margin_전까지_계속_연결_대기로_실패하면_점유가_끝나기_전에_포기하고_만료에_맡긴다(CapturedOutput output) {
        ai.answer(201, READY);
        attempts = spy(attemptsWith(Duration.ofSeconds(6), Duration.ofSeconds(10)));
        doAnswer(release -> {
                    List<Connection> held = takeAll();
                    try {
                        return release.callRealMethod();
                    } finally {
                        closeAll(held);
                    }
                })
                .when(attempts)
                .release(any());
        ClaimedRevision claimed = claim();

        run(exhaustedAtStart()).process(claimed);

        assertThat(attempt()).containsEntry("attempts", 0).containsEntry("lease_token", claimed.leaseToken());
        assertThat(leaseHeld()).isTrue();
        verify(attempts, atLeast(2)).release(claimed);
        verify(attempts, never()).backOff(any(), any());
        assertThat(output.getAll().lines().filter(line -> line.contains("result=RELEASE_PENDING")))
                .singleElement()
                .asString()
                .contains("\"level\":\"WARN\"", "musicId=" + musicId, "attempts=0");
    }

    @Test
    void 연결_대기가_아닌_해제_실패는_실패로_세어_연기한다() {
        ai.answer(201, READY);
        attempts = spy(attempts);
        doThrow(new QueryTimeoutException("문장 상한")).when(attempts).release(any());

        run(exhaustedAtStart()).process(claim());

        assertThat(attempt()).containsEntry("attempts", 1).containsEntry("lease_token", null);
    }

    @Test
    void 전이_밖의_DB_문장이_연결_대기로_실패해도_세지_않고_점유를_푼다() {
        ai.answer(201, READY);
        attempts = spy(attempts);
        doAnswer(statement -> {
                    List<Connection> held = takeAll();
                    try {
                        return statement.callRealMethod();
                    } finally {
                        closeAll(held);
                    }
                })
                .when(attempts)
                .rememberProfile(any(), any());

        run(transactionManager).process(claim());

        assertThat(attempt())
                .containsEntry("attempts", 0)
                .containsEntry("lease_token", null)
                .containsEntry("due", true);
    }

    @Test
    void 전이_밖의_연결_대기가_아닌_실패는_실패로_세어_연기한다() {
        ai.answer(201, READY);
        attempts = spy(attempts);
        doThrow(new QueryTimeoutException("문장 상한")).when(attempts).rememberProfile(any(), any());

        run(transactionManager).process(claim());

        assertThat(attempt()).containsEntry("attempts", 1).containsEntry("lease_token", null);
    }

    @Test
    void 연결_대기_뒤의_해제가_다른_이유로_실패하면_실패로_세어_연기한다() {
        ai.answer(201, READY);
        attempts = spy(attempts);
        doThrow(new CannotCreateTransactionException("시작 실패", new SQLTransientConnectionException("연결 대기")))
                .when(attempts)
                .rememberProfile(any(), any());
        doThrow(new QueryTimeoutException("문장 상한")).when(attempts).release(any());

        run(transactionManager).process(claim());

        assertThat(attempt()).containsEntry("attempts", 1).containsEntry("lease_token", null);
    }

    @Test
    void 입력_거절_뒤의_해제가_연결_대기로_실패해도_다시_풀고_한_번_알린다() throws InterruptedException {
        ai.answer(422, "{\"code\":\"INVALID_AUDIO_INPUT\",\"retryable\":false,\"reason\":\"audio_decode_failed\"}");
        AtomicBoolean first = new AtomicBoolean(true);
        attempts = spy(attempts);
        doAnswer(release -> {
                    List<Connection> held = first.getAndSet(false) ? takeAll() : List.of();
                    try {
                        return release.callRealMethod();
                    } finally {
                        closeAll(held);
                    }
                })
                .when(attempts)
                .release(any());

        run(transactionManager).process(claim());

        assertThat(attempt()).containsEntry("attempts", 0).containsEntry("lease_token", null);
        // 삭제 스위치(music.ai-rejection.delete-enabled)가 꺼진 기본 설정이라 곡은 남는다
        assertThat(operator.next()).isEqualTo("[NSU] AI 음원 등록 입력 거절: 해석 실패(곡 유지)");
        assertThat(operator.nothingMore()).isTrue();
    }

    @Test
    void BACKOFF_쓰기가_연결_대기로_실패해도_다시_써서_한_번_세고_Retry_After를_지킨다() {
        ai.answer(429, Map.of("Retry-After", "600"), "{\"retryable\":true}");
        AtomicBoolean first = new AtomicBoolean(true);
        attempts = spy(attempts);
        doAnswer(backOff -> {
                    List<Connection> held = first.getAndSet(false) ? takeAll() : List.of();
                    try {
                        return backOff.callRealMethod();
                    } finally {
                        closeAll(held);
                    }
                })
                .when(attempts)
                .backOff(any(), any());

        run(transactionManager).process(claim());

        assertThat(attempt()).containsEntry("attempts", 1).containsEntry("lease_token", null);
        assertThat(secondsUntilNextAttempt()).isBetween(590.0, 600.0);
        verify(attempts, never()).release(any());
    }

    @Test
    void BACKOFF_쓰기가_backoff_base보다_길게_연결_대기로_실패해도_점유가_끝나기_전에_돌아오면_Retry_After를_지킨다() {
        ai.answer(429, Map.of("Retry-After", "600"), "{\"retryable\":true}");
        attempts = spy(attemptsWith(Duration.ofMinutes(10), Duration.ofSeconds(1)));
        ClaimedRevision claimed = claim();
        AtomicInteger backOffCalls = new AtomicInteger();
        doAnswer(backOff -> {
                    List<Connection> held = backOffCalls.incrementAndGet() <= 2 ? takeAll() : List.of();
                    try {
                        return backOff.callRealMethod();
                    } finally {
                        closeAll(held);
                    }
                })
                .when(attempts)
                .backOff(any(), any());

        run(transactionManager).process(claimed);

        assertThat(attempt()).containsEntry("attempts", 1).containsEntry("lease_token", null);
        assertThat(secondsUntilNextAttempt()).isBetween(590.0, 600.0);
        verify(attempts, times(3)).backOff(any(), any());
        verify(attempts, never()).release(any());
    }

    @Test
    void BACKOFF_쓰기가_계속_연결_대기로_실패하면_점유가_끝나기_전에_포기하고_세지_않은_것으로_남긴다(CapturedOutput output) {
        ai.answer(429, Map.of("Retry-After", "600"), "{\"retryable\":true}");
        attempts = spy(attemptsWith(Duration.ofSeconds(6), Duration.ofSeconds(10)));
        doAnswer(backOff -> {
                    List<Connection> held = takeAll();
                    try {
                        return backOff.callRealMethod();
                    } finally {
                        closeAll(held);
                    }
                })
                .when(attempts)
                .backOff(any(), any());
        ClaimedRevision claimed = claim();

        run(transactionManager).process(claimed);

        assertThat(attempt()).containsEntry("attempts", 0).containsEntry("lease_token", claimed.leaseToken());
        assertThat(leaseHeld()).isTrue();
        assertThat(output.getAll().lines().filter(line -> line.contains("result=RELEASE_PENDING")))
                .singleElement()
                .asString()
                .contains("\"level\":\"WARN\"", "musicId=" + musicId, "attempts=0");
    }

    @Test
    void 쓰기를_다시_시도하다_중단되면_예외_없이_점유를_만료에_맡긴다() throws InterruptedException {
        ai.answer(201, READY);
        CountDownLatch failedOnce = new CountDownLatch(1);
        attempts = spy(attempts);
        doThrow(new QueryTimeoutException("문장 상한")).when(attempts).rememberProfile(any(), any());
        doAnswer(backOff -> {
                    List<Connection> held = takeAll();
                    try {
                        return backOff.callRealMethod();
                    } finally {
                        closeAll(held);
                        failedOnce.countDown();
                    }
                })
                .when(attempts)
                .backOff(any(), any());
        ClaimedRevision claimed = claim();
        AudioRegistrationRun run = run(transactionManager);
        AtomicReference<Throwable> escaped = new AtomicReference<>();
        Thread worker = Thread.ofPlatform()
                .uncaughtExceptionHandler((thread, thrown) -> escaped.set(thrown))
                .start(() -> run.process(claimed));

        assertThat(failedOnce.await(10, TimeUnit.SECONDS)).isTrue();
        // 다음 시도 전의 1초 쉬기 안에서 끊는다
        Thread.sleep(200);
        worker.interrupt();
        worker.join(Duration.ofSeconds(5));

        assertThat(worker.isAlive()).isFalse();
        assertThat(escaped.get()).isNull();
        assertThat(attempt()).containsEntry("attempts", 0).containsEntry("lease_token", claimed.leaseToken());
        assertThat(leaseHeld()).isTrue();
    }

    @Test
    void 처리_전_거절_뒤의_되돌리기가_연결_대기로_실패해도_시도를_끊지_않고_Retry_After를_지킨다() {
        ai.answer(429, Map.of("Retry-After", "600"), "{\"retryable\":true}");
        AtomicReference<Timestamp> markedByGate = new AtomicReference<>();
        attempts = spy(attempts);
        doAnswer(restore -> {
                    markedByGate.set(busyUntil());
                    List<Connection> held = takeAll();
                    try {
                        return restore.callRealMethod();
                    } finally {
                        closeAll(held);
                    }
                })
                .when(attempts)
                .restoreBusy(any(), any());

        run(transactionManager).process(claim());

        assertThat(attempt()).containsEntry("attempts", 1).containsEntry("lease_token", null);
        assertThat(secondsUntilNextAttempt()).isBetween(590.0, 600.0);
        assertThat(busyUntil()).isNotNull().isEqualTo(markedByGate.get());
    }

    @Test
    void 연결_대기가_아닌_되돌리기_실패는_시도를_끊고_실패로_세어_연기한다() {
        ai.answer(429, Map.of("Retry-After", "600"), "{\"retryable\":true}");
        attempts = spy(attempts);
        doThrow(new QueryTimeoutException("문장 상한")).when(attempts).restoreBusy(any(), any());

        run(transactionManager).process(claim());

        assertThat(attempt()).containsEntry("attempts", 1).containsEntry("lease_token", null);
        // AI 답까지 가지 못해 Retry-After가 아니라 backoff 간격이다
        assertThat(secondsUntilNextAttempt()).isLessThan(590.0);
    }

    private Timestamp busyUntil() {
        return jdbcTemplate.queryForObject(
                "SELECT ai_busy_until FROM music_audio_registrations WHERE music_id = ?", Timestamp.class, musicId);
    }

    private Double secondsUntilNextAttempt() {
        return jdbcTemplate.queryForObject(
                "SELECT extract(epoch FROM next_attempt_at - now()) FROM music_audio_registrations WHERE music_id = ?",
                Double.class,
                musicId);
    }

    private AudioRegistrationTable attemptsBackingOff(Duration base) {
        return attemptsWith(Duration.ofMinutes(10), base);
    }

    private AudioRegistrationTable attemptsWith(Duration lease, Duration base) {
        return new AudioRegistrationTable(
                jdbc, transactionManager, gate.eligibleSql(), 1, lease, base, Duration.ofHours(1));
    }

    private Boolean leaseHeld() {
        return jdbcTemplate.queryForObject(
                "SELECT lease_until > now() FROM music_audio_registrations WHERE music_id = ?", Boolean.class, musicId);
    }

    private AudioRegistrationRun run(PlatformTransactionManager transitionTransactions) {
        MusicTransactions transactions = new MusicTransactions(
                slots, transitionTransactions, jdbc, artistAccess, store, properties.transactionTimeout());
        HttpAudioEmbeddingClient.Timeouts timeouts =
                new HttpAudioEmbeddingClient.Timeouts(Duration.ofSeconds(2), Duration.ofSeconds(2));
        HttpAudioEmbeddingClient client = new HttpAudioEmbeddingClient(ai.baseUrl(), timeouts, timeouts, ai.noToken());
        return new AudioRegistrationRun(
                new AttemptPolicy(Duration.ofMillis(10), Duration.ofMillis(10), 2),
                gate,
                client,
                store,
                attempts,
                new RevisionTransitions(transactions, songs, attempts, Duration.ofSeconds(3), false),
                rejections,
                alerts,
                new ActiveNotifier(false, gate, client, attempts, alerts),
                Duration.ofSeconds(3));
    }

    /** 전이 트랜잭션을 시작하는 순간에만 풀이 차 있다. */
    private PlatformTransactionManager exhaustedAtStart() {
        return startingWith(() -> {});
    }

    private PlatformTransactionManager startingWith(Runnable beforeStart) {
        return new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                beforeStart.run();
                List<Connection> held = takeAll();
                try {
                    return transactionManager.getTransaction(definition);
                } finally {
                    closeAll(held);
                }
            }

            @Override
            public void commit(TransactionStatus status) {
                transactionManager.commit(status);
            }

            @Override
            public void rollback(TransactionStatus status) {
                transactionManager.rollback(status);
            }
        };
    }

    private List<Connection> takeAll() {
        List<Connection> held = new ArrayList<>();
        try {
            int size = dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize();
            for (int i = 0; i < size; i++) {
                held.add(dataSource.getConnection());
            }
        } catch (SQLException e) {
            closeAll(held);
            throw new IllegalStateException(e);
        }
        return held;
    }

    private static void closeAll(List<Connection> held) {
        for (Connection connection : held) {
            try {
                connection.close();
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private ClaimedRevision claim() {
        return attempts.claim(1).getFirst();
    }

    private String objectKey(UUID id) {
        return jdbcTemplate.queryForObject(
                "SELECT object_key FROM music_audio_revisions WHERE music_id = ?", String.class, id);
    }

    private Map<String, Object> attempt() {
        return jdbcTemplate.queryForMap("""
                SELECT attempts, lease_token, next_attempt_at <= now() AS due
                FROM music_audio_registrations WHERE music_id = ?
                """, musicId);
    }
}

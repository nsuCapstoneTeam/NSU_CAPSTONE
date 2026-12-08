package com.nsu.capstone.music;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.application.ArtistWriteAccess;
import com.nsu.capstone.identity.domain.UserRole;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

/**
 * DB 연결을 기다리다 만 AI 음원 등록은 실패로 세지 않는다(NSU-228, ADR db_timeouts/02 Decision 3). 운영 설정 그대로 풀을 채우므로 이
 * 클래스에서는 {@code connection-timeout}을 덮지 않는다.
 */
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

    private final RegistrationAlerts alerts =
            new RegistrationAlerts(new RecordingAlertSender(), Duration.ofMinutes(10), Clock.systemUTC());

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
        attempts = new AudioRegistrationTable(
                jdbc,
                transactionManager,
                gate.eligibleSql(),
                1,
                Duration.ofMinutes(10),
                Duration.ofMinutes(1),
                Duration.ofHours(1));
        ai.answer(201, READY);
    }

    @AfterEach
    void stopAi() {
        ai.close();
        alerts.stop();
    }

    @Test
    void ACTIVE_전이의_트랜잭션이_연결_대기로_시작하지_못하면_세지_않고_바로_다시_잡을_수_있게_푼다() {
        run(exhaustedAtStart()).process(claim());

        assertThat(attempt())
                .containsEntry("attempts", 0)
                .containsEntry("lease_token", null)
                .containsEntry("due", true);
    }

    @Test
    void 연결_대기가_아닌_이유로_전이를_시작하지_못하면_실패로_세어_연기한다() {
        run(startingWith(() -> {
                    throw new CannotCreateTransactionException("시작 실패", new SQLException("연결 거부"));
                }))
                .process(claim());

        assertThat(attempt())
                .containsEntry("attempts", 1)
                .containsEntry("lease_token", null)
                .containsEntry("due", false);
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
                new ActiveNotifier(false, gate, client, attempts, alerts));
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

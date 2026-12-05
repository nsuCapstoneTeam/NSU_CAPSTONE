package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;

/** NSU-209 회귀: 커밋 뒤 삭제 동안의 쓰기 허가와 곡 표 배타 잠금 중의 AI 거절(ADR music_upload/07). */
@Import(WritePermitReleaseReproIntegrationTest.StoreDouble.class)
@TestPropertySource(
        properties = {
            "music.storage.enabled=true",
            "music.storage.bucket=nsu209-test",
            "music.write-permits=1",
            "music.write-wait=PT1S",
            "music.ai-rejection.delete-enabled=true"
        })
class WritePermitReleaseReproIntegrationTest extends EventIntegrationTestBase {

    @TestConfiguration(proxyBeanMethods = false)
    static class StoreDouble {
        @Bean
        @Primary
        BlockingObjectStore blockingObjectStore() {
            return new BlockingObjectStore();
        }
    }

    /** 켠 뒤의 첫 삭제 호출 하나만 풀어 줄 때까지 멈춘다. */
    static class BlockingObjectStore extends RecordingObjectStore {

        final AtomicBoolean isArmed = new AtomicBoolean();

        volatile CountDownLatch deleting = new CountDownLatch(1);

        volatile CountDownLatch release = new CountDownLatch(1);

        @Override
        void reset() {
            super.reset();
            isArmed.set(false);
            deleting = new CountDownLatch(1);
            release = new CountDownLatch(1);
        }

        @Override
        public void delete(List<ObjectKey> keys) {
            super.delete(keys);
            if (isArmed.compareAndSet(true, false)) {
                deleting.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("삭제 대기가 중단됐다", e);
                }
            }
        }
    }

    @Autowired
    private AiInputRejections rejections;

    @Autowired
    private MusicTransactions transactions;

    @Autowired
    private MusicTable table;

    @Autowired
    private BlockingObjectStore store;

    @Autowired
    private MusicRequestSlots slots;

    @Autowired
    private MusicProperties properties;

    @Autowired
    private DataSource dataSource;

    private final SecureRandom random = new SecureRandom();

    @BeforeEach
    void resetStore() {
        store.reset();
    }

    /** 곡 표가 users를 참조하므로 다른 테스트의 사용자 정리가 막히지 않게 지운다. */
    @AfterEach
    void deleteMusicRows() {
        jdbcTemplate.update("DELETE FROM music_rights_licenses");
        jdbcTemplate.update("DELETE FROM music_audio_revisions");
        jdbcTemplate.update("DELETE FROM music");
    }

    @Test
    void 커밋_뒤_객체를_지우는_동안에도_다른_곡의_쓰기는_허가를_얻는다() throws Exception {
        // 아티스트를 나눠 곡 쓰기 잠금 경합을 뺀다
        MusicTable.NewSong first = uploadedSong(newUser(UserRole.ARTIST, "nsu209-first@example.com"));
        MusicTable.NewSong second = uploadedSong(newUser(UserRole.ARTIST, "nsu209-second@example.com"));
        HikariPoolMXBean pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
        int activeBefore = pool.getActiveConnections();
        // 곡을 넣는 쓰기도 빈 목록으로 삭제를 부르므로 곡을 넣은 뒤에 켠다
        store.isArmed.set(true);
        ExecutorService thread = Executors.newSingleThreadExecutor();
        try {
            Future<AiInputRejections.Outcome> blocked = thread.submit(() -> rejections.reject(first.musicId(), 1));
            assertThat(store.deleting.await(10, TimeUnit.SECONDS)).isTrue();
            int activeWhileDeleting = pool.getActiveConnections();
            report("A active 연결 수: 시작 전=" + activeBefore + ", 삭제 중=" + activeWhileDeleting);
            assertThat(activeWhileDeleting).isEqualTo(activeBefore);

            long started = System.nanoTime();
            try {
                assertThat(rejections.reject(second.musicId(), 1)).isEqualTo(AiInputRejections.Outcome.DELETED);
            } finally {
                report("A 둘째 곡 거절에 걸린 시간: " + since(started).toMillis() + "ms");
            }

            store.release.countDown();
            assertThat(blocked.get(10, TimeUnit.SECONDS)).isEqualTo(AiInputRejections.Outcome.DELETED);
        } finally {
            store.release.countDown();
            thread.shutdown();
            assertThat(thread.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void 곡_표가_배타_잠금이어도_AI_거절은_쓰기_대기_상한_안에_끝난다() throws SQLException {
        MusicTable.NewSong song = uploadedSong(newUser(UserRole.ARTIST, "nsu209-locked@example.com"));
        // 이 재현은 기본 대기 상한(3초)으로 본다
        AiInputRejections defaultWait = new AiInputRejections(transactions, table, Duration.ofSeconds(3), true);
        report("B SHOW lock_timeout=" + show("lock_timeout") + ", statement_timeout=" + show("statement_timeout"));

        Throwable thrown;
        Duration elapsed;
        try (Connection other = dataSource.getConnection()) {
            other.setAutoCommit(false);
            try (Statement statement = other.createStatement()) {
                statement.execute("LOCK TABLE music IN ACCESS EXCLUSIVE MODE");
                long started = System.nanoTime();
                thrown = catchThrowable(() -> defaultWait.reject(song.musicId(), 1));
                elapsed = since(started);
            } finally {
                other.rollback();
            }
        }
        report("B 걸린 시간: " + elapsed.toMillis() + "ms, 원인 사슬: " + causeChain(thrown));

        takeAllWritePermits().forEach(MusicRequestSlots.Slot::close);
        assertThat(thrown)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MUSIC_UPLOAD_UNAVAILABLE));
        assertThat(elapsed).isLessThan(Duration.ofSeconds(6));
    }

    private static void report(String measurement) {
        System.out.println("[NSU209] " + measurement);
    }

    private static Duration since(long startedNanos) {
        return Duration.ofNanos(System.nanoTime() - startedNanos);
    }

    private static String causeChain(Throwable thrown) {
        return Stream.iterate(thrown, Objects::nonNull, Throwable::getCause)
                .map(cause -> cause.getClass().getName()
                        + (cause instanceof SQLException sql ? "(SQLState " + sql.getSQLState() + ")" : ""))
                .collect(Collectors.joining(" <- "));
    }

    private String show(String setting) {
        return jdbcTemplate.queryForObject("SHOW " + setting, String.class);
    }

    private List<MusicRequestSlots.Slot> takeAllWritePermits() {
        return IntStream.range(0, properties.writePermits())
                .mapToObj(number ->
                        slots.writePermit(Deadline.in(Duration.ofSeconds(1)), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE))
                .toList();
    }

    /** 업로드가 만드는 것과 같은 곡. 쓰기 허가는 잡지 않는다. */
    private MusicTable.NewSong uploadedSong(User artist) {
        IncomingFile document = MusicFixtures.file(new byte[] {1});
        MusicTable.NewSong song = new MusicTable.NewSong(
                uuidV7Generator.generate(),
                new MusicTitle("재현용 곡"),
                new RightsDeclaration(false, true, true, false, "v1"),
                ObjectKey.aiSample(UUID.randomUUID()),
                new AudioFacts(AudioFormat.MP3, 58_000_000L),
                1,
                randomSha256(),
                NOW,
                List.of(new MusicTable.NewLicense(
                        uuidV7Generator.generate(),
                        ObjectKey.rightsEvidence(UUID.randomUUID()),
                        new ContentVerdict.License(document, randomSha256(), EvidenceFormat.PDF))));
        return transactions.write(Deadline.in(Duration.ofSeconds(3)), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> {
            table.insertUpload(scope.lockArtist(artist.getId()), song);
            return song;
        });
    }

    private Sha256 randomSha256() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return new Sha256(HexFormat.of().formatHex(bytes));
    }
}

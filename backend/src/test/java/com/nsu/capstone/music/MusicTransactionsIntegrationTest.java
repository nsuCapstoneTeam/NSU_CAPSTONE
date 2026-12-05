package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.ArtistWriteAccess;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.zaxxer.hikari.HikariDataSource;
import java.io.ByteArrayInputStream;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectsResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Error;

/** 곡 쓰기 트랜잭션의 잠금, 대기 상한, 커밋 결과, S3 객체(ADR music_upload/04 §5·§6, §13). 저장소는 대역이다. */
@ExtendWith(OutputCaptureExtension.class)
class MusicTransactionsIntegrationTest extends EventIntegrationTestBase {

    private static final Duration WAIT = Duration.ofSeconds(3);

    private static final Duration CAP = Duration.ofMinutes(2);

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ArtistWriteAccess artistAccess;

    @Autowired
    private DataSource dataSource;

    private final RecordingObjectStore store = new RecordingObjectStore();

    @Autowired
    private MusicRequestSlots slots;

    @Autowired
    private MusicProperties properties;

    private User artist;

    @BeforeEach
    void createArtist() {
        artist = newUser(UserRole.ARTIST, "music-writer@example.com");
    }

    @Test
    void 커밋하면_본문_결과를_돌려주고_지우기로_한_객체만_지운다() {
        ObjectKey uploaded = ObjectKey.aiSample(UUID.randomUUID());
        ObjectKey replaced = ObjectKey.rightsEvidence(UUID.randomUUID());

        String result = write(scope -> {
            scope.lockArtist(artist.getId());
            scope.put(uploaded, file(), "audio/mpeg");
            scope.deleteAfterCommit(replaced);
            return "saved";
        });

        assertThat(result).isEqualTo("saved");
        assertThat(store.puts).containsExactly(uploaded.getValue());
        assertThat(store.deletes).containsExactly(replaced.getValue());
    }

    @Test
    void 잠금_증표는_커밋이든_롤백이든_쓰기가_끝나면_쓸_수_없다() {
        MusicTransactions.LockedMusicArtist committed = write(scope -> scope.lockArtist(artist.getId()));
        AtomicReference<MusicTransactions.LockedMusicArtist> rolledBack = new AtomicReference<>();
        assertThatThrownBy(() -> write(scope -> {
                    rolledBack.set(scope.lockArtist(artist.getId()));
                    throw new IllegalStateException("롤백");
                }))
                .hasMessage("롤백");

        assertThatThrownBy(committed::getArtistId).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(rolledBack.get()::getArtistId).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void 가운데_PUT이_실패하면_롤백하고_기록한_키를_모두_지운다() {
        ObjectKey first = ObjectKey.aiSample(UUID.randomUUID());
        ObjectKey second = ObjectKey.rightsEvidence(UUID.randomUUID());
        ObjectKey previous = ObjectKey.rightsEvidence(UUID.randomUUID());
        IllegalStateException failure = new IllegalStateException("put failed");
        store.failures.put(second.getValue(), failure);

        assertThatThrownBy(() -> write(scope -> {
                    scope.lockArtist(artist.getId());
                    scope.deleteAfterCommit(previous);
                    scope.put(first, file(), "audio/mpeg");
                    scope.put(second, file(), "application/pdf");
                    return "unreachable";
                }))
                .isSameAs(failure);

        assertThat(store.deletes).containsExactly(first.getValue(), second.getValue());
        assertThat(advisoryLockIsFree()).isTrue();
    }

    @Test
    void 거절된_412의_키는_SDK_재시도로_이_요청이_올린_객체일_수_있어_롤백_때_지우고_실패한다() {
        ObjectKey first = ObjectKey.aiSample(UUID.randomUUID());
        ObjectKey existing = ObjectKey.rightsEvidence(UUID.randomUUID());
        store.existing.add(existing.getValue());

        assertThatThrownBy(() -> write(scope -> {
                    scope.lockArtist(artist.getId());
                    scope.put(first, file(), "audio/mpeg");
                    scope.put(existing, file(), "application/pdf");
                    return "unreachable";
                }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(store.deletes).containsExactly(first.getValue(), existing.getValue());
    }

    @Test
    void 롤백이_실패해도_본문의_원래_예외를_던지고_올린_객체를_지운다() {
        ObjectKey uploaded = ObjectKey.aiSample(UUID.randomUUID());
        IllegalStateException failure = new IllegalStateException("body failed");
        TransactionSystemException rollbackFailure = new TransactionSystemException("rollback failed");
        MusicTransactions transactions =
                new MusicTransactions(slots, rollbackThenFail(rollbackFailure), jdbc, artistAccess, store, CAP);

        assertThatThrownBy(() -> transactions.write(Deadline.in(WAIT), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> {
                    scope.lockArtist(artist.getId());
                    scope.put(uploaded, file(), "audio/mpeg");
                    throw failure;
                }))
                .isSameAs(failure)
                .hasSuppressedException(rollbackFailure);

        assertThat(store.deletes).containsExactly(uploaded.getValue());
    }

    @Test
    void 본문이_Error를_던지면_올린_객체를_지우고_그_Error를_던지며_허가를_모두_다시_잡을_수_있다() {
        ObjectKey uploaded = ObjectKey.aiSample(UUID.randomUUID());
        AssertionError failure = new AssertionError("본문이 던진 Error");

        assertThatThrownBy(() -> write(scope -> {
                    scope.lockArtist(artist.getId());
                    scope.put(uploaded, file(), "audio/mpeg");
                    throw failure;
                }))
                .isSameAs(failure);

        assertThat(store.deletes).containsExactly(uploaded.getValue());
        assertAllWritePermitsAreFree();
    }

    @Test
    void 바깥_트랜잭션_안에서_부르면_IllegalStateException이고_본문을_실행하지_않는다() {
        TransactionTemplate outer = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> outer.execute(status -> write(scope -> {
                    scope.lockArtist(artist.getId());
                    scope.put(ObjectKey.aiSample(UUID.randomUUID()), file(), "audio/mpeg");
                    return "unreachable";
                })))
                .isInstanceOf(IllegalStateException.class);

        assertThat(store.puts).isEmpty();
    }

    @Test
    void 커밋_결과를_모르면_올린_객체와_이전_객체를_남기고_500과_ERROR_한_줄이다(CapturedOutput output) {
        ObjectKey uploaded = ObjectKey.aiSample(UUID.randomUUID());
        PlatformTransactionManager lostResponse = commitThenFail(new TransactionSystemException("connection lost"));

        assertThatThrownBy(() -> new MusicTransactions(slots, lostResponse, jdbc, artistAccess, store, CAP)
                        .write(Deadline.in(WAIT), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> {
                            scope.lockArtist(artist.getId());
                            scope.put(uploaded, file(), "audio/mpeg");
                            scope.deleteAfterCommit(ObjectKey.rightsEvidence(UUID.randomUUID()));
                            return "unknown";
                        }))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_SERVER_ERROR));

        assertThat(store.deletes).isEmpty();
        assertThat(errorLines(output)).hasSize(1);
    }

    @Test
    void 커밋_결과를_모르는_쓰기_뒤에도_허가를_모두_다시_잡을_수_있다() {
        MusicTransactions unsure = new MusicTransactions(
                slots,
                commitThenFail(new TransactionSystemException("connection lost")),
                jdbc,
                artistAccess,
                store,
                CAP);

        assertThatThrownBy(() -> unsure.write(
                        Deadline.in(WAIT),
                        ErrorCode.MUSIC_UPLOAD_UNAVAILABLE,
                        scope -> scope.lockArtist(artist.getId())))
                .isInstanceOf(BusinessException.class);

        assertAllWritePermitsAreFree();
    }

    @Test
    void 커밋에서_제약_위반이_나면_올린_객체를_지우고_원래_예외를_던진다() {
        ObjectKey uploaded = ObjectKey.aiSample(UUID.randomUUID());
        ObjectKey previous = ObjectKey.rightsEvidence(UUID.randomUUID());

        assertThatThrownBy(() -> write(scope -> {
                    scope.lockArtist(artist.getId());
                    scope.put(uploaded, file(), "audio/mpeg");
                    scope.deleteAfterCommit(previous);
                    violateConstraintAtCommit();
                    return "unreachable";
                }))
                .isNotInstanceOf(BusinessException.class)
                .hasStackTraceContaining("duplicate key");

        assertThat(store.deletes).containsExactly(uploaded.getValue());
    }

    /** 커밋할 때에야 23505가 나는 지연 제약을 만든다. 임시 테이블은 롤백과 함께 없어진다. */
    private void violateConstraintAtCommit() {
        jdbc.sql("CREATE TEMP TABLE deferred_check (id int UNIQUE DEFERRABLE INITIALLY DEFERRED) ON COMMIT DROP")
                .update();
        jdbc.sql("INSERT INTO deferred_check VALUES (1), (1)").update();
    }

    @Test
    void 커밋_뒤_이전_객체를_지우지_못해도_성공이고_WARN을_남긴다(CapturedOutput output) {
        ObjectKey previous = ObjectKey.rightsEvidence(UUID.randomUUID());
        ObjectKey older = ObjectKey.rightsEvidence(UUID.randomUUID());
        store.deleteFailures.add(previous.getValue());

        String result = write(scope -> {
            scope.lockArtist(artist.getId());
            scope.deleteAfterCommit(previous);
            scope.deleteAfterCommit(older);
            return "saved";
        });

        assertThat(result).isEqualTo("saved");
        assertThat(store.deletes).containsExactly(previous.getValue(), older.getValue());
        assertThat(output.getAll().lines().filter(line -> line.contains("\"level\":\"WARN\"")))
                .anyMatch(line -> line.contains(previous.getValue()));
    }

    @Test
    void 삭제_응답의_키별_실패는_원래_실패를_바꾸지_않고_지우지_못한_키마다_WARN을_남긴다(CapturedOutput output) {
        ObjectKey removed = ObjectKey.aiSample(UUID.randomUUID());
        ObjectKey stuck = ObjectKey.rightsEvidence(UUID.randomUUID());
        ObjectKey alsoStuck = ObjectKey.rightsEvidence(UUID.randomUUID());
        IllegalStateException failure = new IllegalStateException("body failed");
        MusicTransactions transactions = transactions(s3Store(request -> DeleteObjectsResponse.builder()
                .errors(rejected(stuck), rejected(alsoStuck))
                .build()));

        assertThatThrownBy(() -> transactions.write(Deadline.in(WAIT), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> {
                    scope.lockArtist(artist.getId());
                    scope.put(removed, file(), "audio/mpeg");
                    scope.put(stuck, file(), "application/pdf");
                    scope.put(alsoStuck, file(), "application/pdf");
                    throw failure;
                }))
                .isSameAs(failure);

        assertThat(warnLines(output))
                .filteredOn(line -> line.contains(stuck.getValue()))
                .hasSize(1);
        assertThat(warnLines(output))
                .filteredOn(line -> line.contains(alsoStuck.getValue()))
                .hasSize(1);
        assertThat(warnLines(output)).noneMatch(line -> line.contains(removed.getValue()));
    }

    @Test
    void 커밋_뒤_삭제_응답에_키별_실패가_있어도_성공이고_WARN을_남긴다(CapturedOutput output) {
        ObjectKey previous = ObjectKey.rightsEvidence(UUID.randomUUID());
        MusicTransactions transactions = transactions(s3Store(request ->
                DeleteObjectsResponse.builder().errors(rejected(previous)).build()));

        String result = transactions.write(Deadline.in(WAIT), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> {
            scope.lockArtist(artist.getId());
            scope.deleteAfterCommit(previous);
            return "saved";
        });

        assertThat(result).isEqualTo("saved");
        assertThat(warnLines(output))
                .filteredOn(line -> line.contains(previous.getValue()))
                .hasSize(1);
    }

    @Test
    void 삭제_묶음_하나가_실패하면_지운_묶음의_키는_WARN에_남기지_않는다(CapturedOutput output) {
        List<ObjectKey> keys = Stream.generate(() -> ObjectKey.aiSample(UUID.randomUUID()))
                .limit(1001)
                .toList();
        MusicTransactions transactions = transactions(s3Store(request -> {
            if (request.delete().objects().size() == 1000) {
                throw SdkClientException.create("첫 묶음 실패");
            }
            return DeleteObjectsResponse.builder().build();
        }));

        String result = transactions.write(Deadline.in(WAIT), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> {
            keys.forEach(scope::deleteAfterCommit);
            return "saved";
        });

        assertThat(result).isEqualTo("saved");
        assertThat(warnLines(output))
                .filteredOn(line -> line.contains(keys.getFirst().getValue()))
                .hasSize(1);
        assertThat(warnLines(output))
                .noneMatch(line -> line.contains(keys.getLast().getValue()));
    }

    @Test
    void 삭제_호출이_실패해도_원래_실패를_던지고_키마다_WARN을_남긴다(CapturedOutput output) {
        ObjectKey first = ObjectKey.aiSample(UUID.randomUUID());
        ObjectKey second = ObjectKey.rightsEvidence(UUID.randomUUID());
        IllegalStateException failure = new IllegalStateException("body failed");
        MusicTransactions transactions = transactions(s3Store(request -> {
            throw SdkClientException.create("delete timed out");
        }));

        assertThatThrownBy(() -> transactions.write(Deadline.in(WAIT), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> {
                    scope.lockArtist(artist.getId());
                    scope.put(first, file(), "audio/mpeg");
                    scope.put(second, file(), "application/pdf");
                    throw failure;
                }))
                .isSameAs(failure);

        assertThat(warnLines(output))
                .filteredOn(line -> line.contains(first.getValue()))
                .hasSize(1);
        assertThat(warnLines(output))
                .filteredOn(line -> line.contains(second.getValue()))
                .hasSize(1);
    }

    @Test
    void 같은_아티스트의_곡_쓰기_잠금을_마감까지_못_잡으면_호출자가_정한_503이다() throws Exception {
        try (HeldLock held = hold(
                "SELECT pg_advisory_xact_lock(hashtextextended('music:" + artist.getId() + "', 0))",
                Duration.ofSeconds(8))) {
            long started = System.nanoTime();

            assertThatThrownBy(() -> transactions(CAP)
                            .write(Deadline.in(Duration.ofSeconds(1)), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> {
                                scope.lockArtist(artist.getId());
                                scope.put(ObjectKey.aiSample(UUID.randomUUID()), file(), "audio/mpeg");
                                return "unreachable";
                            }))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MUSIC_UPLOAD_UNAVAILABLE));

            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
            assertThat(store.puts).isEmpty();
        }
    }

    @Test
    void 계정_행_잠금을_마감까지_못_잡아도_호출자가_정한_503이다() throws Exception {
        try (HeldLock held =
                hold("SELECT 1 FROM users WHERE id = '" + artist.getId() + "' FOR UPDATE", Duration.ofSeconds(8))) {
            long started = System.nanoTime();

            assertThatThrownBy(() -> transactions(CAP)
                            .write(Deadline.in(Duration.ofSeconds(1)), ErrorCode.COPYRIGHT_REGISTRATION_BUSY, scope -> {
                                scope.lockArtist(artist.getId());
                                return "unreachable";
                            }))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.COPYRIGHT_REGISTRATION_BUSY));

            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
        }
    }

    @Test
    void 마감이_지난_요청은_잠그거나_올리지_않고_503이다() {
        assertThatThrownBy(() -> transactions(CAP)
                        .write(Deadline.in(Duration.ZERO), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> {
                            scope.lockArtist(artist.getId());
                            scope.put(ObjectKey.aiSample(UUID.randomUUID()), file(), "audio/mpeg");
                            return "unreachable";
                        }))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MUSIC_UPLOAD_UNAVAILABLE));

        assertThat(store.puts).isEmpty();
    }

    @Test
    void 마감이_지난_쓰기는_본문을_실행하지_않고_503이다() {
        AtomicBoolean isBodyRun = new AtomicBoolean();

        assertThatThrownBy(() -> transactions(CAP)
                        .write(Deadline.in(Duration.ZERO), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> {
                            isBodyRun.set(true);
                            return "unreachable";
                        }))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MUSIC_UPLOAD_UNAVAILABLE));

        assertThat(isBodyRun).isFalse();
    }

    @Test
    void 잠금_메서드_앞의_문장도_곡_표가_잠겨_있으면_마감_안에_503이다() throws Exception {
        try (HeldLock held = hold("LOCK TABLE music IN ACCESS EXCLUSIVE MODE", Duration.ofSeconds(8))) {
            long started = System.nanoTime();

            assertThatThrownBy(() -> transactions(CAP)
                            .write(
                                    Deadline.in(Duration.ofSeconds(1)),
                                    ErrorCode.MUSIC_UPLOAD_UNAVAILABLE,
                                    scope -> jdbc.sql("SELECT count(*) FROM music")
                                            .query(Long.class)
                                            .single()))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MUSIC_UPLOAD_UNAVAILABLE));

            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
        }
    }

    @Test
    void 계정_행과_곡_잠금을_차례로_기다려도_대기는_마감_하나를_나눠_쓴다() throws Exception {
        try (HeldLock account = hold(
                        "SELECT 1 FROM users WHERE id = '" + artist.getId() + "' FOR UPDATE", Duration.ofSeconds(2));
                HeldLock songs = hold(
                        "SELECT pg_advisory_xact_lock(hashtextextended('music:" + artist.getId() + "', 0))",
                        Duration.ofSeconds(12))) {
            long started = System.nanoTime();

            assertThatThrownBy(() -> write(scope -> {
                        scope.lockArtist(artist.getId());
                        return "unreachable";
                    }))
                    .isInstanceOf(BusinessException.class);

            // 시도마다 3초를 새로 주면 2초 + 3초로 5초를 넘는다
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(4500));
        }
    }

    @Test
    void 상속한_트랜잭션_수명이_없으면_설정한_상한을_건다() {
        String inside = write(scope -> currentTransactionTimeout());

        assertThat(inside).isEqualTo("2min");
    }

    @Test
    void 상속한_트랜잭션_수명이_상한보다_길면_올리지_않고_500과_ERROR_한_줄이다(CapturedOutput output) {
        withRoleTimeout(
                "2h",
                () -> assertThatThrownBy(() -> write(scope -> {
                            scope.lockArtist(artist.getId());
                            scope.put(ObjectKey.aiSample(UUID.randomUUID()), file(), "audio/mpeg");
                            return "unreachable";
                        }))
                        .isInstanceOfSatisfying(
                                BusinessException.class,
                                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_SERVER_ERROR)));

        assertThat(store.puts).isEmpty();
        assertThat(errorLines(output)).singleElement().asString().contains("상속된 transaction_timeout이 상한보다 길다");
    }

    @Test
    void 상속한_트랜잭션_수명이_상한보다_짧으면_그_값을_그대로_둔다() {
        withRoleTimeout(
                "30s",
                () -> assertThat((String) write(scope -> currentTransactionTimeout()))
                        .isEqualTo("30s"));
    }

    @Test
    void 설정한_상한이_지나면_DB가_세션을_끝내고_올린_객체를_지운다() {
        ObjectKey uploaded = ObjectKey.aiSample(UUID.randomUUID());

        // 상한은 잠금과 올리기가 끝날 만큼 길어야 한다. 1초면 부하가 높을 때 올리기 전에 끊긴다
        assertThatThrownBy(() -> transactions(Duration.ofSeconds(3))
                        .write(Deadline.in(WAIT), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> {
                            scope.lockArtist(artist.getId());
                            scope.put(uploaded, file(), "audio/mpeg");
                            return jdbc.sql("SELECT pg_sleep(10)").query().singleRow();
                        }))
                .isNotInstanceOf(BusinessException.class);

        assertThat(store.deletes).containsExactly(uploaded.getValue());
    }

    /** 역할 설정은 새 연결에만 적용되므로, 앞뒤로 풀의 연결을 새로 만들게 한다. */
    private void withRoleTimeout(String timeout, Runnable assertion) {
        jdbc.sql("ALTER ROLE CURRENT_USER SET transaction_timeout = '" + timeout + "'")
                .update();
        try {
            evictConnections();
            assertion.run();
        } finally {
            jdbc.sql("ALTER ROLE CURRENT_USER RESET transaction_timeout").update();
            evictConnections();
        }
    }

    private void evictConnections() {
        ((HikariDataSource) dataSource).getHikariPoolMXBean().softEvictConnections();
    }

    private String currentTransactionTimeout() {
        return jdbc.sql("SELECT current_setting('transaction_timeout')")
                .query(String.class)
                .single();
    }

    /** 다른 연결에서 잠금을 잡는다. 실패한 테스트가 멈추지 않게 시간이 지나면 스스로 놓는다. */
    private HeldLock hold(String lockingSql, Duration holdFor) throws SQLException {
        Connection connection = dataSource.getConnection();
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
            statement.execute(lockingSql);
        }
        return new HeldLock(connection, holdFor);
    }

    private static final class HeldLock implements AutoCloseable {

        private final Connection connection;

        private final ScheduledExecutorService releaser = Executors.newSingleThreadScheduledExecutor();

        private boolean released;

        private HeldLock(Connection connection, Duration holdFor) {
            this.connection = connection;
            releaser.schedule(this::release, holdFor.toMillis(), TimeUnit.MILLISECONDS);
        }

        private synchronized void release() {
            if (released) {
                return;
            }
            released = true;
            try (connection) {
                connection.rollback();
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        public void close() {
            releaser.shutdownNow();
            release();
        }
    }

    /** 저장은 받고 삭제 호출에는 정한 대로 답하는 S3 */
    private static S3PrivateObjectStore s3Store(Function<DeleteObjectsRequest, DeleteObjectsResponse> deletion) {
        S3Client s3 = new S3Client() {
            @Override
            public PutObjectResponse putObject(PutObjectRequest request, RequestBody body) {
                return PutObjectResponse.builder().build();
            }

            @Override
            public DeleteObjectsResponse deleteObjects(DeleteObjectsRequest request) {
                return deletion.apply(request);
            }

            @Override
            public String serviceName() {
                return S3Client.SERVICE_NAME;
            }

            @Override
            public void close() {}
        };
        return new S3PrivateObjectStore(s3, "nsu89-private", Duration.ofSeconds(30));
    }

    private static S3Error rejected(ObjectKey key) {
        return S3Error.builder().key(key.getValue()).code("AccessDenied").build();
    }

    private MusicTransactions transactions(PrivateObjectStore objects) {
        return new MusicTransactions(slots, transactionManager, jdbc, artistAccess, objects, CAP);
    }

    private static List<String> warnLines(CapturedOutput output) {
        return output.getAll()
                .lines()
                .filter(line -> line.contains("\"level\":\"WARN\""))
                .toList();
    }

    private static List<String> errorLines(CapturedOutput output) {
        return output.getAll()
                .lines()
                .filter(line -> line.contains("\"level\":\"ERROR\""))
                .toList();
    }

    /** 실제로 커밋한 뒤 응답을 잃은 것처럼 예외를 던지는 트랜잭션 관리자 대역. */
    private PlatformTransactionManager commitThenFail(RuntimeException failure) {
        return new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return transactionManager.getTransaction(definition);
            }

            @Override
            public void commit(TransactionStatus status) {
                transactionManager.commit(status);
                throw failure;
            }

            @Override
            public void rollback(TransactionStatus status) {
                transactionManager.rollback(status);
            }
        };
    }

    /** 실제로 롤백한 뒤 응답을 잃은 것처럼 예외를 던지는 트랜잭션 관리자 대역. */
    private PlatformTransactionManager rollbackThenFail(RuntimeException failure) {
        return new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return transactionManager.getTransaction(definition);
            }

            @Override
            public void commit(TransactionStatus status) {
                transactionManager.commit(status);
            }

            @Override
            public void rollback(TransactionStatus status) {
                transactionManager.rollback(status);
                throw failure;
            }
        };
    }

    private boolean advisoryLockIsFree() {
        return jdbc.sql("SELECT pg_try_advisory_xact_lock(hashtextextended('music:' || :artistId, 0))")
                .param("artistId", artist.getId().toString())
                .query(Boolean.class)
                .single();
    }

    private <T> T write(java.util.function.Function<MusicTransactions.Scope, T> body) {
        return transactions(CAP).write(Deadline.in(WAIT), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, body);
    }

    private MusicTransactions transactions(Duration cap) {
        return new MusicTransactions(slots, transactionManager, jdbc, artistAccess, store, cap);
    }

    /** 쓰기 허가를 설정한 수만큼 모두 다시 잡는다. 돌아오지 않은 것이 있으면 503이다. */
    private void assertAllWritePermitsAreFree() {
        IntStream.range(0, properties.writePermits())
                .mapToObj(number ->
                        slots.writePermit(Deadline.in(Duration.ofSeconds(1)), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE))
                .toList()
                .forEach(MusicRequestSlots.Slot::close);
    }

    private static IncomingFile file() {
        return new IncomingFile(1, () -> new ByteArrayInputStream(new byte[] {1}));
    }
}

package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.ArtistWriteAccess;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.ByteArrayInputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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

    private final RecordingStore store = new RecordingStore();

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
    void 이미_있는_객체라서_저장되지_않은_키는_지우지_않고_실패한다() {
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

        assertThat(store.deletes).containsExactly(first.getValue());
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

        assertThatThrownBy(() -> new MusicTransactions(lostResponse, jdbc, artistAccess, store, CAP)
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
        return new MusicTransactions(transactionManager, jdbc, artistAccess, store, cap);
    }

    private static IncomingFile file() {
        return new IncomingFile(1, () -> new ByteArrayInputStream(new byte[] {1}));
    }

    private static final class RecordingStore implements PrivateObjectStore {

        private final List<String> puts = new ArrayList<>();

        private final List<String> deletes = new ArrayList<>();

        private final Map<String, RuntimeException> failures = new HashMap<>();

        private final Set<String> existing = new HashSet<>();

        private final Set<String> deleteFailures = new HashSet<>();

        @Override
        public boolean put(ObjectKey key, IncomingFile content, String contentType) {
            puts.add(key.getValue());
            if (failures.containsKey(key.getValue())) {
                throw failures.get(key.getValue());
            }
            return !existing.contains(key.getValue());
        }

        @Override
        public void delete(ObjectKey key) {
            deletes.add(key.getValue());
            if (deleteFailures.contains(key.getValue())) {
                throw new IllegalStateException("delete failed");
            }
        }
    }
}

package com.nsu.capstone.music;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ConnectionWaitFailure;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.ArtistWriteAccess;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 곡을 바꾸는 트랜잭션. 쓰기 허가·DB·S3의 순서 규칙은 여기에만 있다(ADR music_upload/04 §5·§6, 07). */
@Slf4j
@RequiredArgsConstructor
class MusicTransactions {

    /** PostgreSQL SQL state {@code lock_not_available}: {@code lock_timeout}을 넘겨 끊긴 대기 */
    private static final String LOCK_NOT_AVAILABLE = "55P03";

    private final MusicRequestSlots slots;

    private final PlatformTransactionManager transactionManager;

    private final JdbcClient jdbc;

    private final ArtistWriteAccess artistAccess;

    private final PrivateObjectStore store;

    private final Duration transactionTimeout;

    /**
     * 쓰기 허가를 잡고 트랜잭션 하나에서 {@code body}를 돌린다.
     *
     * <ul>
     *   <li>바깥 트랜잭션 안에서 부르면 기다리지 않고 IllegalStateException이다.
     *   <li>허가 대기와 잠금 대기는 {@code deadline} 하나를 나눠 쓴다. 넘으면 BusinessException({@code busy})다. DB 연결 대기는 마감
     *       밖이다(Hikari connectionTimeout).
     *   <li>커밋하면 허가를 놓고 {@link Scope#deleteAfterCommit}에 넣은 키를 지운 뒤 본문 결과를 돌려준다. 삭제 실패는 WARN만 남기고 결과를
     *       바꾸지 않는다.
     *   <li>본문이나 커밋이 실패하면 롤백하고, 허가를 놓고, 올린 객체를 지운 뒤 원래 예외를 던진다({@code 55P03}이면 {@code busy}). 커밋
     *       결과를 모르면 허가만 놓고 객체를 남긴 채 500이다.
     * </ul>
     */
    <T> T write(Deadline deadline, ErrorCode busy, Function<Scope, T> body) {
        // 기다리기 전에 호출자 버그를 드러낸다
        requireNoOuterTransaction();
        Scope scope = new Scope(deadline, busy);
        try {
            try (MusicRequestSlots.Slot _ = slots.writePermit(deadline, busy)) {
                try {
                    TransactionStatus status = transactionManager.getTransaction(new DefaultTransactionDefinition());
                    return finish(status, scope, body);
                } finally {
                    // 허가를 놓기 전에 잠금 증표를 무효로 한다
                    scope.expireLocks();
                }
            }
        } finally {
            // 느린 삭제가 다른 곡 쓰기를 막지 않게 연결과 허가를 놓은 뒤에 지운다
            if (scope.keysToDelete != null) {
                deleteObjects(scope.keysToDelete);
            }
        }
    }

    private static void requireNoOuterTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            // 바깥 트랜잭션에 참여하면 커밋 시점을 알 수 없어 객체를 지울지 정할 수 없다
            throw new IllegalStateException("곡 쓰기는 다른 트랜잭션 안에서 시작할 수 없다");
        }
    }

    private <T> T finish(TransactionStatus status, Scope scope, Function<Scope, T> body) {
        T result;
        try {
            limitLifetime();
            // 잠금 메서드보다 앞선 문장도 마감 안에서 끝나게 한다(ADR music_upload/07 D2)
            scope.limitLockWait();
            result = body.apply(scope);
        } catch (RuntimeException | Error e) {
            // COMMIT을 보낸 적이 없으니 롤백이 확실하다. 롤백이 실패해도 올린 객체는 지우고 처음 실패를 던진다
            scope.keysToDelete = scope.created;
            try {
                transactionManager.rollback(status);
            } catch (RuntimeException rollbackFailure) {
                e.addSuppressed(rollbackFailure);
            }
            if (isLockTimeout(e)) {
                throw new BusinessException(scope.busy);
            }
            throw e;
        }
        try {
            transactionManager.commit(status);
        } catch (RuntimeException e) {
            if (CommitOutcome.ofFailedCommit(e) == CommitOutcome.ROLLED_BACK) {
                scope.keysToDelete = scope.created;
                throw e;
            }
            // 커밋됐을 수 있으면 지우지 않는다. 남은 객체는 정리 작업이 유예 뒤에 지운다
            log.error("곡 쓰기의 커밋 결과를 알 수 없어 올린 객체를 남긴다", e);
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }
        scope.keysToDelete = scope.deleteAfterCommit;
        return result;
    }

    /** 남은 객체는 정리 작업이 지우므로, 삭제 실패는 이미 정해진 결과를 바꾸지 않는다. */
    private void deleteObjects(List<ObjectKey> keys) {
        try {
            store.delete(keys);
        } catch (RuntimeException e) {
            keys.forEach(key -> log.warn("객체를 지우지 못해 정리 작업에 맡긴다: {}", key.getValue(), e));
        }
    }

    /**
     * 이 트랜잭션의 수명 상한을 DB에 맡긴다. PostgreSQL은 이미 도는 타이머를 줄이지 않으므로, 물려받은 값이 없을 때만 새로
     * 건다(ADR music_upload/04 §5).
     */
    private void limitLifetime() {
        long inherited = jdbc.sql(
                        "SELECT (EXTRACT(EPOCH FROM current_setting('transaction_timeout')::interval) * 1000)::bigint")
                .query(Long.class)
                .single();
        if (inherited > transactionTimeout.toMillis()) {
            log.error("상속된 transaction_timeout이 상한보다 길다");
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }
        if (inherited == 0) {
            jdbc.sql("SELECT set_config('transaction_timeout', :limit, true)")
                    .param("limit", transactionTimeout.toMillis() + "ms")
                    .query(String.class)
                    .single();
        }
    }

    /**
     * 유스케이스 전체를 감싼다. DB 연결을 기다리다 끝난 실패는 어디서 났든 {@code unavailable}이다. Spring이 감싸는 타입은 호출 위치마다
     * 달라서 원인 사슬로 가른다(ADR music_upload/04 §5).
     *
     * <p>원인을 버리고 {@code unavailable}로 바꾸므로 HTTP 응답을 정하는 데 쓰지 않는다. 요청 처리 중 연결 대기 실패는 원인을 남긴 채 던져
     * {@code ConnectionWaitFailureHandler}가 {@code 503 SERVER_BUSY}로 답하게 한다(ADR db_timeouts/03 Decision 5). HTTP 응답이 없는 백그라운드
     * 작업(AI 음원 등록)에서만 쓴다.
     */
    static <T> T unlessConnectionWaitEnds(ErrorCode unavailable, Supplier<T> useCase) {
        try {
            return useCase.get();
        } catch (RuntimeException e) {
            if (ConnectionWaitFailure.isCauseOf(e)) {
                throw new BusinessException(unavailable);
            }
            throw e;
        }
    }

    private static boolean isLockTimeout(Throwable thrown) {
        return Stream.iterate(thrown, Objects::nonNull, Throwable::getCause)
                .anyMatch(cause -> cause instanceof SQLException sql && LOCK_NOT_AVAILABLE.equals(sql.getSQLState()));
    }

    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    final class Scope {

        private final Deadline deadline;

        private final ErrorCode busy;

        /** 이 트랜잭션이 올린 객체. 응답을 잃은 PUT도 객체가 생겼을 수 있어 올리기 전에 기록한다. */
        private final List<ObjectKey> created = new ArrayList<>();

        private final List<ObjectKey> deleteAfterCommit = new ArrayList<>();

        private final List<LockedMusicArtist> locks = new ArrayList<>();

        /** 트랜잭션 결과가 지우기로 정한 객체. 정하지 않았으면(커밋 결과 불명, 시작 전 실패) null이다. */
        private List<ObjectKey> keysToDelete;

        /** 아티스트가 자기 곡을 바꿀 때 쓴다. ACTIVE가 아니면 ACCESS_DENIED다. */
        LockedMusicArtist lockArtist(UUID artistId) {
            limitLockWait();
            artistAccess.require(artistId);
            return lockSongs(artistId);
        }

        /**
         * 계정 상태를 보지 않는 쓰기(서버의 AI 거절 처리, 아티스트의 곡 삭제)에 쓴다. 정지·탈퇴한 계정의 곡도 처리한다(ADR
         * music_upload/05 §6, 09 §4). 잠금 순서는 {@link #lockArtist}와 같다.
         */
        LockedMusicArtist lockArtistOfAnyStatus(UUID artistId) {
            limitLockWait();
            jdbc.sql("SELECT 1 FROM users WHERE id = :id FOR SHARE")
                    .param("id", artistId)
                    .query(Integer.class)
                    .single();
            return lockSongs(artistId);
        }

        private LockedMusicArtist lockSongs(UUID artistId) {
            limitLockWait();
            jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended('music:' || :artistId, 0))")
                    .param("artistId", artistId.toString())
                    .query((row, number) -> 0)
                    .single();
            LockedMusicArtist locked = new LockedMusicArtist(artistId);
            locks.add(locked);
            return locked;
        }

        private void expireLocks() {
            locks.forEach(locked -> locked.expired = true);
        }

        void put(ObjectKey key, IncomingFile content, String contentType) {
            created.add(key);
            if (!store.put(key, content, contentType)) {
                // SDK 재시도는 첫 PUT이 저장된 뒤 응답을 잃어도 412를 받는다. 키를 기록에 남겨 롤백 때 지운다(ADR §6)
                throw new IllegalStateException("저장하려는 키의 객체가 이미 있다");
            }
        }

        void deleteAfterCommit(ObjectKey key) {
            deleteAfterCommit.add(key);
        }

        /** lock_timeout은 잠금 시도마다 새로 재므로, 시도마다 마감까지 남은 시간만 준다. */
        void limitLockWait() {
            long remaining = deadline.remainingMillis();
            if (remaining <= 0) {
                // 0은 PostgreSQL에서 상한 없음이므로 걸지 않고 끝낸다
                throw new BusinessException(busy);
            }
            jdbc.sql("SELECT set_config('lock_timeout', :limit, true)")
                    .param("limit", remaining + "ms")
                    .query(String.class)
                    .single();
        }
    }

    /** 아티스트의 곡 쓰기 잠금을 잡았다는 증표. {@link Scope}의 잠금 메서드만 만든다. */
    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    static final class LockedMusicArtist {

        private final UUID artistId;

        /** 트랜잭션이 끝나면 잠금도 풀리므로 증표도 못 쓰게 한다 */
        private boolean expired;

        UUID getArtistId() {
            if (expired) {
                throw new IllegalStateException("끝난 곡 쓰기의 잠금 증표는 쓸 수 없다");
            }
            return artistId;
        }
    }
}

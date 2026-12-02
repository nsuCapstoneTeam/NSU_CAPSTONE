package com.nsu.capstone.music;

import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.ArtistWriteAccess;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;

/** 곡을 바꾸는 트랜잭션. S3와 DB의 순서 규칙은 여기에만 있다(ADR music_upload/04 §5·§6). */
@RequiredArgsConstructor
class MusicTransactions {

    private final PlatformTransactionManager transactionManager;

    private final JdbcClient jdbc;

    private final ArtistWriteAccess artistAccess;

    private final PrivateObjectStore store;

    private final Duration transactionTimeout;

    <T> T write(Deadline deadline, ErrorCode busy, Function<Scope, T> body) {
        TransactionStatus status = transactionManager.getTransaction(new DefaultTransactionDefinition());
        Scope scope = new Scope();
        T result = body.apply(scope);
        transactionManager.commit(status);
        scope.deleteAfterCommit.forEach(store::delete);
        return result;
    }

    final class Scope {

        private final List<ObjectKey> deleteAfterCommit = new ArrayList<>();

        LockedMusicArtist lockArtist(UUID artistId) {
            artistAccess.require(artistId);
            jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended('music:' || :artistId, 0))")
                    .param("artistId", artistId.toString())
                    .query((row, number) -> 0)
                    .single();
            return new LockedMusicArtist(artistId);
        }

        void put(ObjectKey key, IncomingFile content, String contentType) {
            store.put(key, content, contentType);
        }

        void deleteAfterCommit(ObjectKey key) {
            deleteAfterCommit.add(key);
        }
    }

    /** 아티스트의 곡 쓰기 잠금을 잡았다는 증표. {@link Scope#lockArtist}만 만든다. */
    @Getter
    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    static final class LockedMusicArtist {

        private final UUID artistId;
    }
}

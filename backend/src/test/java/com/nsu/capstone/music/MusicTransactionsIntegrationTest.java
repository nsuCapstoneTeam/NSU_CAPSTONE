package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.ArtistWriteAccess;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.ByteArrayInputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

/** 곡 쓰기 트랜잭션의 잠금, 대기 상한, 커밋 결과, S3 객체(ADR music_upload/04 §5·§6, §13). 저장소는 대역이다. */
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

        @Override
        public boolean put(ObjectKey key, IncomingFile content, String contentType) {
            puts.add(key.getValue());
            return true;
        }

        @Override
        public void delete(ObjectKey key) {
            deletes.add(key.getValue());
        }
    }
}

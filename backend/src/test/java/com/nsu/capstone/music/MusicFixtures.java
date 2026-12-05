package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.identity.support.UuidV7Generator;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import javax.sql.DataSource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.JdbcTemplate;

/** `src/test/resources/music`의 파일과 업로드 파일 대역 */
final class MusicFixtures {

    private MusicFixtures() {}

    /** `music/mp3/generate.sh`가 LAME으로 만든 파일 */
    static byte[] lameMp3(String name) {
        try (InputStream gzip = MusicFixtures.class.getResourceAsStream("/music/mp3/" + name + ".mp3.gz");
                InputStream audio = new GZIPInputStream(gzip)) {
            return audio.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 이름이 없는 SANDBOX 본인확인 기록을 남긴다. 지우는 것은 부른 테스트가 한다. */
    static void recordSandboxVerification(JdbcTemplate jdbc, UuidV7Generator ids, UUID userId) {
        UUID attemptId = ids.generate();
        jdbc.update("""
                INSERT INTO identity_verification_attempts
                    (id, user_id, status, rejection_reason, created_at, expires_at, closed_at)
                VALUES (?, ?, 'VERIFIED', NULL, now(), now() + interval '15 minutes', now())
                """, attemptId, userId);
        jdbc.update("""
                INSERT INTO identity_verifications
                    (id, user_id, attempt_id, source, mock_name_ciphertext, verified_at)
                VALUES (?, ?, ?, 'SANDBOX', NULL, now())
                """, ids.generate(), userId, attemptId);
    }

    /** 다른 연결에서 그 아티스트의 곡 쓰기 잠금을 잡는다. 돌려준 연결을 롤백하면 풀린다. */
    static Connection holdSongLock(DataSource dataSource, UUID artistId) throws SQLException {
        Connection connection = dataSource.getConnection();
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
            statement.execute("SELECT pg_advisory_xact_lock(hashtextextended('music:" + artistId + "', 0))");
        }
        return connection;
    }

    /** 곡 쓰기 잠금을 기다리는 연결이 그 수가 될 때까지 기다린다. */
    static void awaitSongLockWaiters(JdbcTemplate jdbc, int count) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (jdbc.queryForObject(
                        "SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted", Integer.class)
                < count) {
            assertThat(System.nanoTime()).isLessThan(deadline);
            Thread.sleep(20);
        }
    }

    static IncomingFile file(byte[] content) {
        return new IncomingFile(content.length, new ByteArrayResource(content));
    }
}

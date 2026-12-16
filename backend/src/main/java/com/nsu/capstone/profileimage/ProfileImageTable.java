package com.nsu.capstone.profileimage;

import com.nsu.capstone.global.image.NormalizedImage;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 이미지 표와 삭제 대기열의 SQL(ADR profile_image/00 D6~D8). 트랜잭션 경계는 부르는 쪽이 정한다. */
@Repository
@RequiredArgsConstructor
class ProfileImageTable {

    private final JdbcClient jdbc;

    /** 이 트랜잭션의 잠금 대기를 3초로 제한한다. */
    void limitLockWait() {
        jdbc.sql("SET LOCAL lock_timeout = '3s'").update();
    }

    /** @return 지운 행의 객체 키. 이미지가 없었으면 빈 값 */
    Optional<String> remove(UUID userId) {
        return jdbc.sql("DELETE FROM profile_images WHERE user_id = :userId RETURNING object_key")
                .param("userId", userId)
                .query(String.class)
                .optional();
    }

    /** 올리기 전에 새 키를 대기열에 적는다. 올린 뒤 멈춰도 유예 시간 뒤에 정리 작업이 지운다. */
    void recordIntent(String objectKey, Duration grace) {
        jdbc.sql("INSERT INTO profile_image_deletions (object_key, due_at)"
                        + " VALUES (:objectKey, now() + make_interval(secs => :graceSeconds))")
                .param("objectKey", objectKey)
                .param("graceSeconds", grace.toSeconds())
                .update();
    }

    /** @return 올린 키를 대기열에서 뺐는지. 정리 작업이 이미 빌렸거나 지운 키는 빼지 않는다 */
    boolean reclaimIntent(String objectKey) {
        return jdbc.sql("DELETE FROM profile_image_deletions"
                                + " WHERE object_key = :objectKey AND attempts = 0 AND deleted_at IS NULL")
                        .param("objectKey", objectKey)
                        .update()
                == 1;
    }

    /** 잠그지 않는 확인이다. 저장 트랜잭션은 계정 행을 잠그고 다시 확인한다. */
    boolean isActiveAccount(UUID userId) {
        return jdbc.sql("SELECT 1 FROM users WHERE id = :userId AND status = 'ACTIVE'")
                .param("userId", userId)
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    Optional<String> keyOf(UUID userId) {
        return jdbc.sql("SELECT object_key FROM profile_images WHERE user_id = :userId")
                .param("userId", userId)
                .query(String.class)
                .optional();
    }

    Map<UUID, String> activeArtistKeys(Collection<UUID> artistIds) {
        return jdbc
                .sql("SELECT p.user_id, p.object_key FROM profile_images p JOIN users u ON u.id = p.user_id"
                        + " WHERE p.user_id = ANY(:artistIds) AND u.role = 'ARTIST' AND u.status = 'ACTIVE'")
                .param("artistIds", artistIds.toArray(UUID[]::new))
                .query((row, index) -> Map.entry(row.getObject("user_id", UUID.class), row.getString("object_key")))
                .list()
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** @return 바뀌기 전의 객체 키. 처음 올리면 빈 값 */
    Optional<String> save(UUID userId, String objectKey, NormalizedImage image) {
        // RETURNING old는 PostgreSQL 18부터다. 조회 뒤 저장으로 나누지 않아 동시 올리기에도 옛 키를 잃지 않는다
        return jdbc.sql("INSERT INTO profile_images (user_id, object_key, width, height, byte_size, updated_at)"
                        + " VALUES (:userId, :objectKey, :width, :height, :byteSize, now())"
                        + " ON CONFLICT (user_id) DO UPDATE SET object_key = excluded.object_key,"
                        + " width = excluded.width, height = excluded.height, byte_size = excluded.byte_size,"
                        + " updated_at = excluded.updated_at RETURNING old.object_key")
                .param("userId", userId)
                .param("objectKey", objectKey)
                .param("width", image.width())
                .param("height", image.height())
                .param("byteSize", image.byteSize())
                .query(String.class)
                .optional();
    }

    /** 객체를 지웠다고 적는다. 늦게 도착한 업로드가 되살렸을 수 있어 유예 시간 뒤에 한 번 더 지운다. */
    void markDeleted(Collection<String> objectKeys, Duration grace) {
        if (objectKeys.isEmpty()) {
            return;
        }
        jdbc.sql("UPDATE profile_image_deletions SET deleted_at = now(),"
                        + " due_at = now() + make_interval(secs => :graceSeconds) WHERE object_key IN (:objectKeys)")
                .param("graceSeconds", grace.toSeconds())
                .param("objectKeys", objectKeys)
                .update();
    }

    /**
     * 때가 된 행을 1,000개까지 빌린다. 빌리면서 다음 시각을 1·2·4…분(최대 1시간) 뒤로 미뤄, 지우지 못해도 다시 시도한다.
     * 다른 서버가 빌리는 중인 행은 건너뛴다.
     */
    List<ClaimedDeletion> claimDue() {
        // MATERIALIZED: 잠그는 부질의가 다시 실행되면 상한보다 많이 빌릴 수 있다
        return jdbc.sql("""
                        WITH due AS MATERIALIZED (
                            SELECT object_key FROM profile_image_deletions
                            WHERE due_at <= now()
                            ORDER BY due_at
                            LIMIT 1000
                            FOR UPDATE SKIP LOCKED)
                        UPDATE profile_image_deletions q
                        SET attempts = q.attempts + 1,
                            due_at = now() + least(INTERVAL '1 minute' * power(2, least(q.attempts, 6)), INTERVAL '1 hour')
                        FROM due
                        WHERE q.object_key = due.object_key
                        RETURNING q.object_key, q.deleted_at IS NOT NULL AS deleted_before, q.attempts""")
                .query((row, index) -> new ClaimedDeletion(
                        row.getString("object_key"), row.getBoolean("deleted_before"), row.getInt("attempts")))
                .list();
    }

    void forget(Collection<String> objectKeys) {
        if (objectKeys.isEmpty()) {
            return;
        }
        jdbc.sql("DELETE FROM profile_image_deletions WHERE object_key IN (:objectKeys)")
                .param("objectKeys", objectKeys)
                .update();
    }

    /** 객체를 바로 지울 대상으로 대기열에 넣는다. */
    void enqueueDeletion(String objectKey) {
        jdbc.sql("INSERT INTO profile_image_deletions (object_key, due_at) VALUES (:objectKey, now())")
                .param("objectKey", objectKey)
                .update();
    }
}

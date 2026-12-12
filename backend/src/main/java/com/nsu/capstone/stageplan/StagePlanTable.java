package com.nsu.capstone.stageplan;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 도면 표와 삭제 대기열의 SQL(ADR event_stage_plan/00 D7·D8). 트랜잭션 경계는 부르는 쪽이 정한다.
 *
 * <p>shortcut: 프로필 이미지 저장·서명·정리 코드를 복사했다, 세 번째 파일 기능을 만들 때 global로 합친다
 */
@Repository
@RequiredArgsConstructor
class StagePlanTable {

    private final JdbcClient jdbc;

    /** 이 트랜잭션의 잠금 대기를 3초로 제한한다. */
    void limitLockWait() {
        jdbc.sql("SET LOCAL lock_timeout = '3s'").update();
    }

    /**
     * 도면이 바뀌면 옛 키는 트리거가 대기열에 넣는다.
     *
     * @return 바뀌기 전의 객체 키. 처음 올리면 빈 값
     */
    Optional<String> save(UUID eventId, String objectKey, int byteSize) {
        // RETURNING old는 PostgreSQL 18부터다. 조회 뒤 저장으로 나누지 않아 동시 올리기에도 옛 키를 잃지 않는다
        return jdbc.sql("INSERT INTO event_stage_plans (event_id, object_key, byte_size, updated_at)"
                        + " VALUES (:eventId, :objectKey, :byteSize, now())"
                        + " ON CONFLICT (event_id) DO UPDATE SET object_key = excluded.object_key,"
                        + " byte_size = excluded.byte_size, updated_at = excluded.updated_at"
                        + " RETURNING old.object_key")
                .param("eventId", eventId)
                .param("objectKey", objectKey)
                .param("byteSize", byteSize)
                .query(String.class)
                .optional();
    }

    /** @return 지운 행의 객체 키. 도면이 없었으면 빈 값. 키는 트리거가 대기열에 넣는다 */
    Optional<String> remove(UUID eventId) {
        return jdbc.sql("DELETE FROM event_stage_plans WHERE event_id = :eventId RETURNING object_key")
                .param("eventId", eventId)
                .query(String.class)
                .optional();
    }

    Optional<StoredStagePlan> find(UUID eventId) {
        return jdbc.sql("SELECT object_key, byte_size FROM event_stage_plans WHERE event_id = :eventId")
                .param("eventId", eventId)
                .query((row, index) -> new StoredStagePlan(row.getString("object_key"), row.getInt("byte_size")))
                .optional();
    }

    /** 올리기 전에 새 키를 대기열에 적는다. 올린 뒤 멈춰도 유예 시간 뒤에 정리 작업이 지운다. */
    void recordIntent(String objectKey, Duration grace) {
        jdbc.sql("INSERT INTO event_stage_plan_deletions (object_key, due_at)"
                        + " VALUES (:objectKey, now() + make_interval(secs => :graceSeconds))")
                .param("objectKey", objectKey)
                .param("graceSeconds", grace.toSeconds())
                .update();
    }

    /** @return 올린 키를 대기열에서 뺐는지. 정리 작업이 이미 빌렸거나 지운 키는 빼지 않는다 */
    boolean reclaimIntent(String objectKey) {
        return jdbc.sql("DELETE FROM event_stage_plan_deletions"
                                + " WHERE object_key = :objectKey AND attempts = 0 AND deleted_at IS NULL")
                        .param("objectKey", objectKey)
                        .update()
                == 1;
    }

    /** 객체를 지웠다고 적는다. 늦게 도착한 업로드가 되살렸을 수 있어 유예 시간 뒤에 한 번 더 지운다. */
    void markDeleted(Collection<String> objectKeys, Duration grace) {
        if (objectKeys.isEmpty()) {
            return;
        }
        jdbc.sql("UPDATE event_stage_plan_deletions SET deleted_at = now(),"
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
                            SELECT object_key FROM event_stage_plan_deletions
                            WHERE due_at <= now()
                            ORDER BY due_at
                            LIMIT 1000
                            FOR UPDATE SKIP LOCKED)
                        UPDATE event_stage_plan_deletions q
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
        jdbc.sql("DELETE FROM event_stage_plan_deletions WHERE object_key IN (:objectKeys)")
                .param("objectKeys", objectKeys)
                .update();
    }
}

package com.nsu.capstone.music;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 정리 작업이 맡을 곡을 빌리고 표시하는 SQL(ADR music_upload/09 §5). 문장마다 따로 커밋한다. */
@RequiredArgsConstructor
class DeletedMusicFiles {

    private final JdbcClient jdbc;

    /** 정리할 곡을 빌리고 다음 시각을 먼저 미룬다. 서버 여러 대가 함께 돌아도 SKIP LOCKED로 나눈다. */
    List<ClaimedSong> claim(int batchSize) {
        return jdbc.sql("""
                        WITH due AS MATERIALIZED (
                            SELECT id FROM music
                            WHERE deleted_at IS NOT NULL AND objects_purged_at IS NULL
                                AND COALESCE(objects_purge_due_at, deleted_at) <= now()
                            ORDER BY COALESCE(objects_purge_due_at, deleted_at), id
                            LIMIT :batchSize
                            FOR NO KEY UPDATE SKIP LOCKED)
                        UPDATE music m
                        SET objects_purge_attempts = m.objects_purge_attempts + 1,
                            objects_purge_due_at = now() + least(
                                interval '1 minute' * power(2, least(m.objects_purge_attempts, 6)), interval '1 hour')
                        FROM due
                        WHERE m.id = due.id
                        RETURNING m.id, m.objects_purge_attempts
                        """)
                .param("batchSize", batchSize)
                .query((rs, rowNum) -> new ClaimedSong(rs.getObject("id", UUID.class), rs.getInt("objects_purge_attempts")))
                .list();
    }

    /** 키를 모두 지운 곡을 표시한다. 이미 표시한 곡은 다시 쓰지 않는다. */
    void markPurged(Collection<UUID> musicIds) {
        if (musicIds.isEmpty()) {
            return;
        }
        jdbc.sql("""
                        UPDATE music SET objects_purged_at = now()
                        WHERE id IN (:ids) AND deleted_at IS NOT NULL AND objects_purged_at IS NULL
                        """)
                .param("ids", musicIds)
                .update();
    }

    /** 빌린 곡과 이번까지 맡은 횟수 */
    record ClaimedSong(UUID musicId, int attempts) {}
}

package com.nsu.capstone.artist.performancevideo;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** {@code performance_video_links} 표의 읽기·쓰기. */
@Repository
@RequiredArgsConstructor
class PerformanceVideoLinkRepository {

    private final JdbcClient jdbc;

    /**
     * 이 트랜잭션이 잠금을 기다리는 시간을 3초로 제한한다(17 §5.2). SET LOCAL이라 이 트랜잭션에만 적용되고, 트랜잭션 밖에서 부르면 아무것도
     * 제한하지 못해 MANDATORY가 거절한다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void limitLockWait() {
        jdbc.sql("SET LOCAL lock_timeout = '3s'").update();
    }

    /**
     * 같은 아티스트의 추가를 한 줄로 세운다. 키는 삽입 가드 트리거({@code performance_video_links_insert_guard})의 잠금과 같아야 한다.
     * 트랜잭션이 끝나면 풀리므로 MANDATORY가 트랜잭션 밖 호출을 거절한다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void lockArtist(UUID artistId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended('performance_video_links:' || :artistId, 0))")
                .param("artistId", artistId)
                .query()
                .singleRow();
    }

    /** 같은 아티스트가 같은 영상을 이미 등록했는지 본다. Vimeo 해시는 보지 않는다(유일 제약과 같다). */
    boolean exists(UUID artistId, ParsedVideo video) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM performance_video_links
                            WHERE artist_id = :artistId AND platform = :platform AND video_id = :videoId)""")
                .param("artistId", artistId)
                .param("platform", video.platform().name())
                .param("videoId", video.videoId())
                .query(Boolean.class)
                .single();
    }

    /** 링크 한 행을 넣는다. 상한·계정 상태는 삽입 가드 트리거가, 같은 영상은 유일 제약이 거절한다(17 §5.1). */
    void insert(UUID artistId, PerformanceVideoLink link, Instant createdAt) {
        jdbc.sql("""
                        INSERT INTO performance_video_links (id, artist_id, platform, video_id, vimeo_hash, title, created_at)
                        VALUES (:id, :artistId, :platform, :videoId, :vimeoHash, :title, :createdAt)""")
                .param("id", link.id())
                .param("artistId", artistId)
                .param("platform", link.platform().name())
                .param("videoId", link.videoId())
                .param("vimeoHash", link.vimeoHash())
                .param("title", link.title())
                .param("createdAt", OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC))
                .update();
    }

    /**
     * 0행을 지웠고 그 {@code id}의 행이 표에 없으면 같은 트랜잭션에서 직접 기록한다. 사고로 행이 사라진 동안에는 기록 트리거가 돌지 않아, 이 기록이 없으면 표
     * 복원이 그 링크를 되살린다(ADR external_links/01 15번). 기록의 소유 아티스트는 요청한 아티스트다. 이 요청자가 링크의 주인이 아니어도 주인의
     * 행은 {@code (id, artist_id)}가 달라 복원에서 제외되지 않고, 주인의 사고 {@code DELETE} 기록도 건드리지 않는다. 다른 아티스트의 남아 있는 행은
     * 기록하지 않는다. 같은 {@code (id, artist_id)} 기록이 이미 있으면 지운 시각을 이번 시각으로 바꿔, 복원이 사고 시각의 기록을 지울 때 이 삭제가
     * 함께 지워지지 않게 한다. 요청한 아티스트가 탈퇴했으면 기록하지 않는다(탈퇴 트리거가 지운 기록이 남은 토큰으로 되살아나지 않게). 35일보다 오래된 기록은 기록 트리거와 같이 `deleted_at` 색인으로 100개까지, 다른 트랜잭션이 잠근 기록은 건너뛰고 정리한다(기다리면 교착).
     */
    void delete(UUID artistId, UUID id) {
        int deleted = jdbc.sql("DELETE FROM performance_video_links WHERE id = :id AND artist_id = :artistId")
                .param("id", id)
                .param("artistId", artistId)
                .update();
        if (deleted == 0) {
            // 탈퇴 UPDATE와 순서를 정한다. 잠금은 users → 기록 순이다(탈퇴 트리거와 같다). 다음 문장은 새 스냅숏이라 잠금을 기다린 뒤의 탈퇴가 보인다.
            jdbc.sql("SELECT 1 FROM users WHERE id = :artistId FOR SHARE")
                    .param("artistId", artistId)
                    .query()
                    .listOfRows();
            jdbc.sql("""
                            INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at)
                            SELECT :id, :artistId, now()
                            WHERE NOT EXISTS (SELECT 1 FROM performance_video_links WHERE id = :id)
                              AND NOT EXISTS (SELECT 1 FROM users WHERE id = :artistId AND status = 'WITHDRAWN')
                            ON CONFLICT (id, artist_id) DO UPDATE SET deleted_at = EXCLUDED.deleted_at""").param("id", id).param("artistId", artistId).update();
            jdbc.sql("""
                            DELETE FROM performance_video_link_deletions WHERE (id, artist_id) IN (
                                SELECT id, artist_id FROM performance_video_link_deletions
                                WHERE deleted_at < now() - interval '35 days'
                                ORDER BY deleted_at LIMIT 100 FOR UPDATE SKIP LOCKED)""").update();
        }
    }

    /** 한 아티스트의 링크를 최근 추가 순으로 읽는다(17 §3). 많아야 10개라 정렬용 색인 없이 메모리에서 정렬한다. */
    List<PerformanceVideoLink> findByArtist(UUID artistId) {
        return jdbc.sql("""
                        SELECT id, platform, video_id, vimeo_hash, title
                        FROM performance_video_links
                        WHERE artist_id = :artistId
                        ORDER BY created_at DESC, id DESC""")
                .param("artistId", artistId)
                .query((rs, rowNum) -> new PerformanceVideoLink(
                        rs.getObject("id", UUID.class),
                        VideoPlatform.valueOf(rs.getString("platform")),
                        rs.getString("video_id"),
                        rs.getString("vimeo_hash"),
                        rs.getString("title")))
                .list();
    }
}

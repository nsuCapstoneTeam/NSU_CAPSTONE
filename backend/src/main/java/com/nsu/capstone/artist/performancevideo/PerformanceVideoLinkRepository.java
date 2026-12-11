package com.nsu.capstone.artist.performancevideo;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** {@code performance_video_links} 표의 읽기·쓰기. */
@Repository
@RequiredArgsConstructor
class PerformanceVideoLinkRepository {

    private final JdbcClient jdbc;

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

    void delete(UUID artistId, UUID id) {
        jdbc.sql("DELETE FROM performance_video_links WHERE id = :id AND artist_id = :artistId")
                .param("id", id)
                .param("artistId", artistId)
                .update();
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

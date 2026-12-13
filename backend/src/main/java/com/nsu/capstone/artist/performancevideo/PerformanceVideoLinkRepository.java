package com.nsu.capstone.artist.performancevideo;

import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** {@code performance_video_links} 표의 읽기·쓰기. */
@Repository
@RequiredArgsConstructor
class PerformanceVideoLinkRepository {

    private static final int EXPIRED_BATCH = 100;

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

    /**
     * 링크 한 행을 넣는다. 상한·계정 상태는 삽입 가드 트리거가, 같은 영상은 유일 제약이 거절한다(17 §5.1). 등록 시각은 DB 시각이다. 신고 처리 기록의
     * 시각({@code recorded_at})이 DB 시각이라, 앱 서버 시계가 어긋나도 신고 처리 앞뒤가 뒤집히지 않는다(ADR external_links/01 15번).
     */
    void insert(UUID artistId, PerformanceVideoLink link) {
        jdbc.sql("""
                        INSERT INTO performance_video_links (id, artist_id, platform, video_id, vimeo_hash, title, created_at)
                        VALUES (:id, :artistId, :platform, :videoId, :vimeoHash, :title, now())""")
                .param("id", link.id())
                .param("artistId", artistId)
                .param("platform", link.platform().name())
                .param("videoId", link.videoId())
                .param("vimeoHash", link.vimeoHash())
                .param("title", link.title())
                .update();
    }

    /**
     * 0행을 지웠고 그 {@code id}의 행이 표에 없으면 같은 트랜잭션에서 직접 기록한다. 사고로 행이 사라진 동안에는 기록 트리거가 돌지 않아, 이 기록이 없으면 표
     * 복원이 그 링크를 되살린다(ADR external_links/01 15번). 기록의 소유 아티스트는 요청한 아티스트다. 이 요청자가 링크의 주인이 아니어도 주인의
     * 행은 {@code (id, artist_id)}가 달라 복원에서 제외되지 않고, 주인의 사고 {@code DELETE} 기록도 건드리지 않는다. 다른 아티스트의 남아 있는 행은
     * 기록하지 않는다. 같은 {@code (id, artist_id)} 기록이 이미 있으면 지운 시각을 이번 시각으로 바꿔, 복원이 사고 시각의 기록을 지울 때 이 삭제가
     * 함께 지워지지 않게 한다. 먼저 시작한 트랜잭션의 {@code now()}가 다른 연결이 나중에 커밋한 기록의 시각보다 이를 수 있어, 늦은 쪽({@code GREATEST})을 남긴다. 요청한 아티스트가 탈퇴했으면 기록하지 않는다(탈퇴 트리거가 지운 기록이 남은 토큰으로 되살아나지 않게). 35일보다 오래된 기록의 정리는 기록 표의 지연 제약 트리거가 커밋 때 한다(기다리면 교착하므로 트랜잭션 중간에 하지 않는다).
     */
    void delete(UUID artistId, UUID id) {
        // 탈퇴 UPDATE와 순서를 정한다. 잠금은 users → 링크 → 기록 순이다(탈퇴 트리거·복원·신고 처리와 같다). 링크 표를 먼저 잡은 채 users를
        // 기다리면 다른 연결과 서로 기다릴 수 있어, 지울 행이 있든 없든 users를 먼저 잡는다. 다음 문장은 새 스냅숏이라 잠금을 기다린 뒤의 탈퇴가 보인다.
        jdbc.sql("SELECT 1 FROM users WHERE id = :artistId FOR SHARE")
                .param("artistId", artistId)
                .query()
                .listOfRows();
        int deleted = jdbc.sql("DELETE FROM performance_video_links WHERE id = :id AND artist_id = :artistId")
                .param("id", id)
                .param("artistId", artistId)
                .update();
        if (deleted == 0) {
            jdbc.sql("""
                            INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at)
                            SELECT :id, :artistId, now()
                            WHERE NOT EXISTS (SELECT 1 FROM performance_video_links WHERE id = :id)
                              AND NOT EXISTS (SELECT 1 FROM users WHERE id = :artistId AND status = 'WITHDRAWN')
                            ON CONFLICT (id, artist_id) DO UPDATE
                            SET deleted_at = GREATEST(performance_video_link_deletions.deleted_at, EXCLUDED.deleted_at)""").param("id", id).param("artistId", artistId).update();
        }
    }

    /**
     * 35일보다 오래된 지운 링크 기록과 신고 처리 기록을 각각 100개까지 지운다(예약 정리 한 묶음, ADR external_links/01 15번). 지운 링크 기록 정리 트리거가
     * 쓰는 기준과 같다. 링크 표를 `ROW EXCLUSIVE`로 잠근 뒤에 지운다. 후속 표 복원 절차가 링크 표를 `SHARE ROW EXCLUSIVE`로 잠근 동안에는 기다리다
     * `lock_timeout`으로 끝나, 복원이 보는 기록을 지우지 못한다. 다른 트랜잭션이 잠근 기록은 건너뛴다(`SKIP LOCKED`, 기다리면 앱의 삭제와 교착한다).
     * 앱의 삭제와 같은 `READ COMMITTED`로 지정한다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    ExpiredRecordsDeleted deleteExpiredRecords() {
        jdbc.sql("SET LOCAL lock_timeout = '3s'").update();
        jdbc.sql("LOCK TABLE performance_video_links IN ROW EXCLUSIVE MODE").update();
        int deletions = jdbc.sql("""
                        DELETE FROM performance_video_link_deletions
                        WHERE (id, artist_id) IN (
                            SELECT id, artist_id FROM performance_video_link_deletions
                            WHERE deleted_at < now() - interval '35 days'
                            ORDER BY deleted_at LIMIT :batch FOR UPDATE SKIP LOCKED)""").param("batch", EXPIRED_BATCH).update();
        int takedowns = jdbc.sql("""
                        DELETE FROM performance_video_link_takedowns
                        WHERE id IN (
                            SELECT id FROM performance_video_link_takedowns
                            WHERE recorded_at < now() - interval '35 days'
                            ORDER BY recorded_at LIMIT :batch FOR UPDATE SKIP LOCKED)""").param("batch", EXPIRED_BATCH).update();
        return new ExpiredRecordsDeleted(deletions, takedowns);
    }

    /** 한 묶음이 지운 개수. 한 표라도 묶음을 채웠으면 만료 기록이 더 남았을 수 있다. */
    record ExpiredRecordsDeleted(int deletions, int takedowns) {

        boolean mayHaveMore() {
            return deletions >= EXPIRED_BATCH || takedowns >= EXPIRED_BATCH;
        }
    }

    /**
     * 한 아티스트의 링크를 최근 추가 순으로 읽는다(17 §3). 순서는 잠금 안에서 매기는 등록 번호({@code seq})다.
     * {@code created_at}은 트랜잭션 시작 시각이라 겹친 추가에서 저장 순서와 어긋난다.
     * 많아야 10개라 정렬용 색인 없이 메모리에서 정렬한다.
     */
    List<PerformanceVideoLink> findByArtist(UUID artistId) {
        return jdbc.sql("""
                        SELECT id, platform, video_id, vimeo_hash, title
                        FROM performance_video_links
                        WHERE artist_id = :artistId
                        ORDER BY seq DESC""")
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

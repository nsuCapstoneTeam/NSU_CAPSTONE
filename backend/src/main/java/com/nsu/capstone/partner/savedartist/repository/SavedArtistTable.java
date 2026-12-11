package com.nsu.capstone.partner.savedartist.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** saved_artists 표 접근. 목록과 개수는 지금 ACTIVE인 ARTIST의 저장만 본다(계약 18 §2.2). */
@Repository
@RequiredArgsConstructor
public class SavedArtistTable {

    private final JdbcClient jdbc;

    /** 대상이 지금 ACTIVE ARTIST인지 보고, 그 users 행을 FOR SHARE로 잠가 정지·탈퇴가 이 트랜잭션을 기다리게 한다. */
    public boolean lockActiveArtist(UUID artistId) {
        return jdbc.sql("SELECT 1 FROM users WHERE id = :artistId AND role = 'ARTIST' AND status = 'ACTIVE' FOR SHARE")
                .param("artistId", artistId)
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    /**
     * 이 트랜잭션이 잠금 하나를 기다리는 시간을 3초로 제한한다(계약 18 §6.2). SET LOCAL이라 이 트랜잭션에만 적용된다.
     * 트랜잭션 밖에서 부르면 아무것도 제한하지 못해 MANDATORY가 거절한다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void limitLockWait() {
        jdbc.sql("SET LOCAL lock_timeout = '3s'").update();
    }

    /**
     * 같은 EVENT_PARTNER의 저장을 한 줄로 세워 상한 검사와 삽입 사이에 다른 저장이 끼지 않게 한다(계약 18 §6.2 3번).
     * 트랜잭션이 끝나면 풀린다. 트랜잭션 밖에서 부르면 바로 풀려 아무것도 막지 못하므로 MANDATORY가 거절한다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockEventPartner(UUID eventPartnerId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended('saved_artists:' || :eventPartnerId, 0))")
                .param("eventPartnerId", eventPartnerId)
                .query()
                .singleRow();
    }

    public boolean exists(UUID eventPartnerId, UUID artistId) {
        return jdbc.sql(
                        "SELECT 1 FROM saved_artists WHERE event_partner_id = :eventPartnerId AND artist_id = :artistId")
                .param("eventPartnerId", eventPartnerId)
                .param("artistId", artistId)
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    public void insert(UUID eventPartnerId, UUID artistId, Instant savedAt) {
        jdbc.sql("""
                        INSERT INTO saved_artists (event_partner_id, artist_id, saved_at)
                        VALUES (:eventPartnerId, :artistId, :savedAt)
                        ON CONFLICT DO NOTHING""")
                .param("eventPartnerId", eventPartnerId)
                .param("artistId", artistId)
                .param("savedAt", savedAt.atOffset(ZoneOffset.UTC))
                .update();
    }

    public void delete(UUID eventPartnerId, UUID artistId) {
        jdbc.sql("DELETE FROM saved_artists WHERE event_partner_id = :eventPartnerId AND artist_id = :artistId")
                .param("eventPartnerId", eventPartnerId)
                .param("artistId", artistId)
                .update();
    }

    /** 정렬은 목록 인덱스와 같은 순서다(savedAt 내림차순, 같으면 artistId 내림차순). */
    public List<SavedArtistRow> findVisiblePage(UUID eventPartnerId, long offset, int limit) {
        return jdbc.sql("""
                        SELECT s.artist_id, s.saved_at
                        FROM saved_artists s JOIN users u ON u.id = s.artist_id
                        WHERE s.event_partner_id = :eventPartnerId AND u.role = 'ARTIST' AND u.status = 'ACTIVE'
                        ORDER BY s.saved_at DESC, s.artist_id DESC
                        LIMIT :limit OFFSET :offset""")
                .param("eventPartnerId", eventPartnerId)
                .param("limit", limit)
                .param("offset", offset)
                .query((row, number) -> new SavedArtistRow(
                        row.getObject("artist_id", UUID.class),
                        row.getObject("saved_at", Timestamp.class).toInstant()))
                .list();
    }

    public long countVisible(UUID eventPartnerId) {
        return jdbc.sql("""
                        SELECT count(*)
                        FROM saved_artists s JOIN users u ON u.id = s.artist_id
                        WHERE s.event_partner_id = :eventPartnerId AND u.role = 'ARTIST' AND u.status = 'ACTIVE'""")
                .param("eventPartnerId", eventPartnerId)
                .query(Long.class)
                .single();
    }
}

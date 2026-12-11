package com.nsu.capstone.partner.savedartist.repository;

import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** saved_artists 표 접근. 목록과 개수는 지금 ACTIVE인 ARTIST의 저장만 본다(계약 18 §2.2). */
@Repository
@RequiredArgsConstructor
public class SavedArtistTable {

    private final JdbcClient jdbc;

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

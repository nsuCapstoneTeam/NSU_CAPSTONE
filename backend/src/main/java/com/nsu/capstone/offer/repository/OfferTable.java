package com.nsu.capstone.offer.repository;

import com.nsu.capstone.offer.domain.OfferInitiator;
import com.nsu.capstone.offer.domain.OfferStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** offers 표 접근. */
@Repository
@RequiredArgsConstructor
public class OfferTable {

    private static final String COLUMNS = """
            o.id, o.event_id, o.event_partner_id, o.artist_id, o.initiator, o.status, o.fee, o.message,
            o.event_revision, o.created_at, o.closed_at""";

    private final JdbcClient jdbc;

    /**
     * 이 트랜잭션이 잠금 하나를 기다리는 시간을 3초로 제한한다(계약 22 §6). 트랜잭션 밖에서 부르면 아무것도 제한하지
     * 못해 MANDATORY가 거절한다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void limitLockWait() {
        jdbc.sql("SET LOCAL lock_timeout = '3s'").update();
    }

    /** 그 사용자가 지금 ACTIVE인지 보고, 그 users 행을 FOR SHARE로 잠가 정지·탈퇴가 이 트랜잭션을 기다리게 한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockActiveUser(UUID userId) {
        return jdbc.sql("SELECT 1 FROM users WHERE id = :userId AND status = 'ACTIVE' FOR SHARE")
                .param("userId", userId)
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    /** 그 사용자가 지금 ACTIVE이고 그 역할이면 그 users 행을 FOR SHARE로 잠그고 true다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockActiveUser(UUID userId, String role) {
        return jdbc.sql("SELECT 1 FROM users WHERE id = :userId AND status = 'ACTIVE' AND role = :role FOR SHARE")
                .param("userId", userId)
                .param("role", role)
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    /** 같은 행사·아티스트의 진행 중(SENT) 섭외 건이 있는지 보고, 있으면 그 행을 FOR SHARE로 잠근다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockSentOffer(UUID eventId, UUID artistId) {
        return jdbc.sql("SELECT 1 FROM offers WHERE event_id = :eventId AND artist_id = :artistId AND status = 'SENT'"
                        + " FOR SHARE")
                .param("eventId", eventId)
                .param("artistId", artistId)
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    /** 행사의 섭외 건 중 아티스트가 ACTIVE인 것의 한 페이지. 정렬은 보낸 시각 내림차순, 같으면 id 내림차순이다. */
    public List<OfferRow> findPageForEvent(UUID eventId, OfferInitiator initiator, long offset, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM offers o JOIN users a ON a.id = o.artist_id AND a.role = 'ARTIST' AND a.status = 'ACTIVE'
                        WHERE o.event_id = :eventId AND (CAST(:initiator AS VARCHAR) IS NULL OR o.initiator = :initiator)
                        ORDER BY o.created_at DESC, o.id DESC
                        LIMIT :limit OFFSET :offset""")
                .param("eventId", eventId)
                .param("initiator", initiator == null ? null : initiator.name(), Types.VARCHAR)
                .param("limit", limit)
                .param("offset", offset)
                .query(OfferTable::row)
                .list();
    }

    public long countForEvent(UUID eventId, OfferInitiator initiator) {
        return jdbc.sql("""
                        SELECT count(*)
                         FROM offers o JOIN users a ON a.id = o.artist_id AND a.role = 'ARTIST' AND a.status = 'ACTIVE'
                        WHERE o.event_id = :eventId AND (CAST(:initiator AS VARCHAR) IS NULL OR o.initiator = :initiator)""")
                .param("eventId", eventId)
                .param("initiator", initiator == null ? null : initiator.name(), Types.VARCHAR)
                .query(Long.class)
                .single();
    }

    /** 같은 행사·아티스트의 진행 중(SENT) 섭외 건이 있는지 잠금 없이 본다. */
    public boolean hasSent(UUID eventId, UUID artistId) {
        return jdbc.sql("SELECT 1 FROM offers WHERE event_id = :eventId AND artist_id = :artistId AND status = 'SENT'")
                .param("eventId", eventId)
                .param("artistId", artistId)
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    /** 같은 행사·아티스트에 그 방향으로 보낸 섭외 건이 거절된 적이 있는지 본다. */
    public boolean hasRejected(UUID eventId, UUID artistId, OfferInitiator initiator) {
        return jdbc.sql("SELECT 1 FROM offers WHERE event_id = :eventId AND artist_id = :artistId"
                        + " AND initiator = :initiator AND status = 'REJECTED'")
                .param("eventId", eventId)
                .param("artistId", artistId)
                .param("initiator", initiator.name())
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    /** 새 섭외 건을 SENT로 넣고 저장된 행을 돌려준다. 보낸 시각은 DB 시각이다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public OfferRow insert(
            UUID id,
            UUID eventId,
            UUID eventPartnerId,
            UUID artistId,
            OfferInitiator initiator,
            long fee,
            String message,
            long eventRevision) {
        return jdbc.sql("""
                        INSERT INTO offers (id, event_id, event_partner_id, artist_id, initiator, status, fee, message,
                                            event_revision)
                        VALUES (:id, :eventId, :eventPartnerId, :artistId, :initiator, 'SENT', :fee, :message,
                                :eventRevision)
                        RETURNING id, event_id, event_partner_id, artist_id, initiator, status, fee, message,
                                  event_revision, created_at, closed_at""")
                .param("id", id)
                .param("eventId", eventId)
                .param("eventPartnerId", eventPartnerId)
                .param("artistId", artistId)
                .param("initiator", initiator.name())
                .param("fee", fee)
                .param("message", message)
                .param("eventRevision", eventRevision)
                .query(OfferTable::row)
                .single();
    }

    /** 호출자가 당사자이고 행사가 지워지지 않은 섭외 건을 잠그지 않고 읽는다. */
    public Optional<OfferRow> findVisibleToParty(UUID offerId, UUID callerId) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM offers o JOIN events e ON e.id = o.event_id AND e.deleted_at IS NULL
                        WHERE o.id = :offerId AND (o.event_partner_id = :callerId OR o.artist_id = :callerId)""")
                .param("offerId", offerId)
                .param("callerId", callerId)
                .query(OfferTable::row)
                .optional();
    }

    /** {@link #findVisibleToParty}와 같은 조건으로 섭외 건 행을 FOR UPDATE로 잠그고 읽는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<OfferRow> lockVisibleToParty(UUID offerId, UUID callerId) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM offers o JOIN events e ON e.id = o.event_id AND e.deleted_at IS NULL
                        WHERE o.id = :offerId AND (o.event_partner_id = :callerId OR o.artist_id = :callerId)
                        FOR UPDATE OF o""")
                .param("offerId", offerId)
                .param("callerId", callerId)
                .query(OfferTable::row)
                .optional();
    }

    public void close(UUID offerId, OfferStatus status) {
        jdbc.sql("UPDATE offers SET status = :status, closed_at = now() WHERE id = :offerId")
                .param("status", status.name())
                .param("offerId", offerId)
                .update();
    }

    private static OfferRow row(ResultSet rows, int number) throws SQLException {
        Timestamp closedAt = rows.getTimestamp("closed_at");
        return new OfferRow(
                rows.getObject("id", UUID.class),
                rows.getObject("event_id", UUID.class),
                rows.getObject("event_partner_id", UUID.class),
                rows.getObject("artist_id", UUID.class),
                OfferInitiator.valueOf(rows.getString("initiator")),
                OfferStatus.valueOf(rows.getString("status")),
                rows.getLong("fee"),
                rows.getString("message"),
                rows.getLong("event_revision"),
                rows.getTimestamp("created_at").toInstant(),
                closedAt == null ? null : closedAt.toInstant());
    }
}

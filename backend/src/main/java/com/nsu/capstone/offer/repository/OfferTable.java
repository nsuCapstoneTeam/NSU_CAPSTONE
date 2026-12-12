package com.nsu.capstone.offer.repository;

import com.nsu.capstone.event.domain.EventDetails;
import com.nsu.capstone.event.domain.EventStatus;
import com.nsu.capstone.event.domain.Visibility;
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

    private static final String MINE_FROM = """
             FROM offers o
             JOIN events e ON e.id = o.event_id AND e.deleted_at IS NULL
             JOIN users p ON p.id = o.event_partner_id AND p.status = 'ACTIVE'
            WHERE o.artist_id = :artistId""";

    /** 아티스트의 섭외 건 중 행사가 지워지지 않고 등록자가 ACTIVE인 것의 한 페이지. 정렬은 등록자 목록과 같다. */
    public List<MyOfferRow> findPageForArtist(
            UUID artistId, OfferInitiator initiator, UUID eventId, long offset, int limit) {
        return mine(
                        "SELECT " + COLUMNS + """
                                , e.name AS e_name, e.status AS e_status, e.visibility AS e_visibility,
                                e.start_at AS e_start_at, e.end_at AS e_end_at,
                                e.performance_minutes AS e_performance_minutes, e.region_code AS e_region_code,
                                e.venue AS e_venue, e.revision AS e_revision,
                                e.rehearsal, e.stage_size, e.pa_provided, e.microphones, e.instruments,
                                e.waiting_room_provided, e.meal_provided, e.transportation_fee_provided,
                                e.accommodation_provided, e.other_conditions
                                """ + MINE_FROM,
                        " ORDER BY o.created_at DESC, o.id DESC LIMIT :limit OFFSET :offset",
                        artistId,
                        initiator,
                        eventId)
                .param("limit", limit)
                .param("offset", offset)
                .query(OfferTable::myRow)
                .list();
    }

    public long countForArtist(UUID artistId, OfferInitiator initiator, UUID eventId) {
        return mine("SELECT count(*)" + MINE_FROM, "", artistId, initiator, eventId)
                .query(Long.class)
                .single();
    }

    private JdbcClient.StatementSpec mine(
            String select, String tail, UUID artistId, OfferInitiator initiator, UUID eventId) {
        String filters = (initiator == null ? "" : " AND o.initiator = :initiator")
                + (eventId == null ? "" : " AND o.event_id = :eventId");
        JdbcClient.StatementSpec statement = jdbc.sql(select + filters + tail).param("artistId", artistId);
        if (initiator != null) {
            statement = statement.param("initiator", initiator.name());
        }
        if (eventId != null) {
            statement = statement.param("eventId", eventId);
        }
        return statement;
    }

    /**
     * 행사에 보이는(아티스트가 ACTIVE인) 섭외 건이 있는지 본다. 먼저 잠그지 않고 보아, 있으면 다른 아티스트의 계정 잠금을
     * 기다리지 않고 true다. 없을 때만 그 행사 섭외 건의 아티스트 users 행을 중복 없이 id 순서로 FOR SHARE 잠근 뒤 ACTIVE를
     * 다시 본다. 잠그면 정지 해제가 이 트랜잭션이 끝날 때까지 기다리고, 잠그는 순서를 정해 두면 정지·탈퇴를 처리하는 쪽과
     * 교착하지 않는다(ADR offers/00 D17).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hasVisibleOffers(UUID eventId) {
        boolean visible = jdbc.sql("""
                        SELECT 1 FROM users u
                         WHERE u.id IN (SELECT o.artist_id FROM offers o WHERE o.event_id = :eventId)
                           AND u.status = 'ACTIVE'
                         LIMIT 1""")
                .param("eventId", eventId)
                .query(Integer.class)
                .optional()
                .isPresent();
        if (visible) {
            return true;
        }
        limitLockWait();
        return jdbc.sql("""
                        SELECT u.status FROM users u
                         WHERE u.id IN (SELECT o.artist_id FROM offers o WHERE o.event_id = :eventId)
                         ORDER BY u.id
                           FOR SHARE OF u""").param("eventId", eventId).query(String.class).list().stream()
                .anyMatch("ACTIVE"::equals);
    }

    /** 그 사용자가 지금 ACTIVE인지 잠그지 않고 읽는다. */
    public boolean isActive(UUID userId) {
        return jdbc.sql("SELECT 1 FROM users WHERE id = :userId AND status = 'ACTIVE'")
                .param("userId", userId)
                .query(Integer.class)
                .optional()
                .isPresent();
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

    private static MyOfferRow myRow(ResultSet rows, int number) throws SQLException {
        EventDetails details = new EventDetails(
                rows.getString("rehearsal"),
                rows.getString("stage_size"),
                rows.getObject("pa_provided", Boolean.class),
                rows.getString("microphones"),
                rows.getString("instruments"),
                rows.getObject("waiting_room_provided", Boolean.class),
                rows.getObject("meal_provided", Boolean.class),
                rows.getObject("transportation_fee_provided", Boolean.class),
                rows.getObject("accommodation_provided", Boolean.class),
                rows.getString("other_conditions"));
        OfferEventRow event = new OfferEventRow(
                rows.getString("e_name"),
                EventStatus.valueOf(rows.getString("e_status")),
                Visibility.valueOf(rows.getString("e_visibility")),
                rows.getTimestamp("e_start_at").toInstant(),
                rows.getTimestamp("e_end_at").toInstant(),
                rows.getInt("e_performance_minutes"),
                rows.getString("e_region_code"),
                rows.getString("e_venue"),
                rows.getLong("e_revision"),
                details);
        return new MyOfferRow(row(rows, number), event);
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

package com.nsu.capstone.event.repository;

import com.nsu.capstone.event.application.EventCursor;
import com.nsu.capstone.event.application.EventSearchCondition;
import com.nsu.capstone.event.application.RegionCounts;
import com.nsu.capstone.event.domain.Event;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

/**
 * 행사 찾기의 질의(15 행사 찾기 API, ADR event_management/07 결정 4·6). 배열 조건과 `(start_at, id)` 위치 비교가
 * 필요해 native SQL로 읽고, 한 문장으로 엔티티까지 만든다. 모든 질의가 같은 목록 범위와 검색 조건을 쓴다.
 */
@Repository
@RequiredArgsConstructor
public class EventSearchRepository {

    private final EntityManager entityManager;

    /** PRIVATE 판정 후보: 목록 범위와 조건에 맞고 `cursor` 뒤에 있는, 보는 사람이 등록하지 않은 PRIVATE 행사. */
    public List<Event> findPrivateCandidates(
            EventSearchCondition condition, UUID viewerId, Instant now, @Nullable EventCursor cursor) {
        Where where = new Where(condition, now, cursor);
        where.and("visibility = 'PRIVATE' AND event_partner_id <> :viewerId", "viewerId", viewerId);
        return events("SELECT * FROM events\n" + where.sql, where.parameters);
    }

    /**
     * 보이는 행사(PUBLIC, 내가 등록한 것, 판정을 통과한 `visiblePrivateIds`)를 시작이 빠른 순, 같으면 `id` 순으로
     * `limit`개까지 읽는다(keyset).
     */
    public List<Event> findPage(
            EventSearchCondition condition,
            UUID viewerId,
            Set<UUID> visiblePrivateIds,
            Instant now,
            @Nullable EventCursor cursor,
            int limit) {
        Where where = new Where(condition, now, cursor);
        where.andVisibleTo(viewerId, visiblePrivateIds);
        where.parameters.put("limit", limit);
        return events("SELECT * FROM events\n" + where.sql + "ORDER BY start_at, id LIMIT :limit", where.parameters);
    }

    /** {@link #findPage}에서 보이는 행사를 시·군·구별로 센다. 코드 오름차순이다. */
    @SuppressWarnings("unchecked")
    public List<RegionCounts.RegionCount> countByRegion(
            EventSearchCondition condition, UUID viewerId, Set<UUID> visiblePrivateIds, Instant now) {
        Where where = new Where(condition, now, null);
        where.andVisibleTo(viewerId, visiblePrivateIds);
        Query query = entityManager.createNativeQuery(
                "SELECT region_code, count(*) FROM events\n" + where.sql + "GROUP BY region_code ORDER BY region_code");
        where.parameters.forEach(query::setParameter);
        List<Object[]> rows = query.getResultList();
        return rows.stream()
                .map(row -> new RegionCounts.RegionCount((String) row[0], ((Number) row[1]).longValue()))
                .toList();
    }

    @SuppressWarnings("unchecked")
    private List<Event> events(String sql, Map<String, Object> parameters) {
        Query query = entityManager.createNativeQuery(sql, Event.class);
        parameters.forEach(query::setParameter);
        return query.getResultList();
    }

    /** 목록 범위(15 §2), 검색 조건(15 §3), cursor 위치를 담은 `WHERE` 절. */
    private static final class Where {

        private final StringBuilder sql = new StringBuilder("WHERE deleted_at IS NULL AND status = 'OPEN'\n");
        private final Map<String, Object> parameters = new HashMap<>();

        private Where(EventSearchCondition condition, Instant now, @Nullable EventCursor cursor) {
            // cursor 조건이 이미 보장하는 start_at 하한은 걸지 않는다. 함께 걸면 PostgreSQL이 그 하한부터 cursor까지
            // 인덱스를 훑어 뒤 페이지일수록 느려진다
            if (cursor == null || !cursor.startAt().isAfter(now)) {
                and("start_at > :now", "now", now);
            }
            if (condition.provinceCode() != null) {
                and("region_code LIKE :province", "province", condition.provinceCode() + "%");
            }
            if (condition.districtCode() != null) {
                and("region_code = :district", "district", condition.districtCode());
            }
            if (condition.startDateFrom() != null) {
                Instant startsFrom = startOfDay(condition.startDateFrom());
                if (cursor == null || cursor.startAt().isBefore(startsFrom)) {
                    and("start_at >= :startsFrom", "startsFrom", startsFrom);
                }
            }
            if (condition.startDateTo() != null) {
                and(
                        "start_at < :startsBefore",
                        "startsBefore",
                        startOfDay(condition.startDateTo().plusDays(1)));
            }
            if (!condition.genres().isEmpty()) {
                and("genres && CAST(:genres AS varchar[])", "genres", names(condition.genres()));
            }
            if (!condition.eventTypes().isEmpty()) {
                and("event_type = ANY(CAST(:eventTypes AS varchar[]))", "eventTypes", names(condition.eventTypes()));
            }
            if (!condition.venueTypes().isEmpty()) {
                and("venue_type = ANY(CAST(:venueTypes AS varchar[]))", "venueTypes", names(condition.venueTypes()));
            }
            if (condition.feeMin() != null) {
                and("budget_max >= :feeMin", "feeMin", condition.feeMin());
            }
            if (condition.visibility() != null) {
                and(
                        "visibility = :visibility",
                        "visibility",
                        condition.visibility().name());
            }
            if (cursor != null) {
                and("(start_at, id) > (:cursorStartAt, :cursorId)", "cursorStartAt", cursor.startAt());
                parameters.put("cursorId", cursor.id());
            }
        }

        private void andVisibleTo(UUID viewerId, Set<UUID> visiblePrivateIds) {
            and(
                    "(visibility = 'PUBLIC' OR event_partner_id = :viewerId OR id = ANY(CAST(:visibleIds AS uuid[])))",
                    "viewerId",
                    viewerId);
            // 바인드 수가 판정을 통과한 행사 수와 관계없게 배열 하나로 넘긴다
            parameters.put(
                    "visibleIds", visiblePrivateIds.stream().map(UUID::toString).toArray(String[]::new));
        }

        private void and(String clause, String name, Object value) {
            sql.append("  AND ").append(clause).append('\n');
            parameters.put(name, value);
        }

        private static String[] names(Set<? extends Enum<?>> codes) {
            return codes.stream().map(Enum::name).toArray(String[]::new);
        }

        private static Instant startOfDay(LocalDate date) {
            return date.atStartOfDay(Event.ZONE).toInstant();
        }
    }
}

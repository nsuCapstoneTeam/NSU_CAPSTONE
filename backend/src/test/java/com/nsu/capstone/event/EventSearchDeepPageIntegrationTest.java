package com.nsu.capstone.event;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.application.EventCursor;
import com.nsu.capstone.event.application.EventSearchCondition;
import com.nsu.capstone.event.repository.EventSearchRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** keyset 페이지는 뒤로 갈수록 느려지지 않아야 한다(ADR event_management/07 결정 4). 읽은 인덱스 블록 수로 확인한다. */
@DisplayName("행사 찾기: 깊은 페이지의 비용")
class EventSearchDeepPageIntegrationTest extends EventIntegrationTestBase {

    private static final int EVENTS = 20_000;

    @Autowired
    EventSearchRepository repository;

    @Autowired
    PlatformTransactionManager transactionManager;

    @ParameterizedTest(name = "startDateFrom={0}")
    @NullSource
    @ValueSource(strings = "2026-10-19")
    @DisplayName("끝 가까운 페이지도 cursor 위치부터 읽는다")
    void deepPageStartsReadingAtTheCursor(LocalDate startDateFrom) {
        // 지금부터 1분 간격의 PUBLIC 행사
        jdbcTemplate.update("""
                INSERT INTO events (
                    id, event_partner_id, status, name, event_type, start_at, end_at,
                    performance_minutes, venue, region_code, genres, budget_min, budget_max,
                    expected_audience, description, visibility, created_at, updated_at,
                    idempotency_key, request_hash
                )
                SELECT gen_random_uuid(), ?, 'OPEN', '행사', 'CONCERT',
                    CAST(? AS timestamptz) + make_interval(mins => n),
                    CAST(? AS timestamptz) + make_interval(mins => n + 60),
                    40, '장소', '11680', '{POP}', 0, 0, 1, '설명', 'PUBLIC', now(), now(),
                    gen_random_uuid(), repeat('a', 64)
                FROM generate_series(1, ?) AS n
                """, partner.getId(), NOW.toString(), NOW.toString(), EVENTS);
        jdbcTemplate.execute("ANALYZE events");
        Instant deep = NOW.plusSeconds((EVENTS - 100) * 60L);
        EventSearchCondition condition =
                new EventSearchCondition(null, null, startDateFrom, null, Set.of(), Set.of(), Set.of(), null, null);

        Long blocks = new TransactionTemplate(transactionManager).execute(tx -> {
            long before = indexBlocksRead();
            assertThat(repository.findPage(
                            condition, partner.getId(), Set.of(), NOW, new EventCursor(deep, new UUID(0, 0)), 21))
                    .hasSize(21);
            return indexBlocksRead() - before;
        });

        // 첫 페이지는 블록 몇 개다. 지금 시각부터 cursor까지 훑으면 백 개가 넘는다
        assertThat(blocks).isBetween(1L, 20L);
    }

    private long indexBlocksRead() {
        return jdbcTemplate.queryForObject(
                "SELECT pg_stat_get_xact_blocks_fetched('idx_events_open_start_at'::regclass)", Long.class);
    }
}

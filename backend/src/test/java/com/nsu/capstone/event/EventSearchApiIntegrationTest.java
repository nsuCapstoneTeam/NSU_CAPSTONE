package com.nsu.capstone.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("행사 찾기: 범위, 정렬, 응답 모양(15 §2·§4·§5)")
class EventSearchApiIntegrationTest extends EventSearchTestBase {

    @Test
    @DisplayName("목록 범위의 정렬 순서를 읽는 부분 인덱스가 있다")
    void hasPartialIndexForTheListOrder() {
        assertThat(jdbcTemplate.queryForList(
                        "SELECT indexdef FROM pg_indexes WHERE indexname = 'idx_events_open_start_at'", String.class))
                .singleElement()
                .asString()
                .contains("(start_at, id)", "deleted_at IS NULL", "OPEN");
    }

    @Test
    @DisplayName("시작 전의 OPEN 행사가 시작이 빠른 순으로 나오고, 취소·시작·지난·삭제한 행사는 나오지 않는다")
    void listsUpcomingOpenEventsSoonestFirst() throws Exception {
        String later = registeredId(startingAt("2026-11-08", "18:00"));
        String sameStartA = registeredId(startingAt("2026-11-06", "18:00"));
        String sameStartB = registeredId(startingAt("2026-11-06", "18:00"));
        String justAhead = registeredId(startingAt("2026-10-18", "10:31"));
        registeredId(startingAt("2026-10-18", "10:30"));
        registeredId(startingAt("2026-10-18", "10:15"));
        String cancelled = registeredId(startingAt("2026-11-07", "18:00"));
        mockMvc.perform(put("/api/v1/events/" + cancelled + "/cancellation").header("Authorization", bearer(partner)))
                .andExpect(status().isOk());
        String deleted = registeredId(startingAt("2026-11-07", "19:00"));
        mockMvc.perform(delete("/api/v1/events/" + deleted).header("Authorization", bearer(partner)))
                .andExpect(status().isNoContent());
        clock.set(Instant.parse("2026-10-18T01:30:00Z")); // 10:30 (Asia/Seoul)

        List<String> sameStart = Stream.of(sameStartA, sameStartB).sorted().toList();
        assertThat(foundIds(partner)).containsExactly(justAhead, sameStart.get(0), sameStart.get(1), later);
        search(partner).andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @Test
    @DisplayName("원소는 상세 조회의 응답과 같고, 맞는 행사가 없으면 빈 목록이다")
    void itemsHaveTheSameShapeAsTheDetail() throws Exception {
        search(partner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
        String id = registeredId(validBody());

        assertThat(json(search(partner)).path("items").get(0))
                .isEqualTo(json(perform("/api/v1/events/" + id, partner)));
    }
}

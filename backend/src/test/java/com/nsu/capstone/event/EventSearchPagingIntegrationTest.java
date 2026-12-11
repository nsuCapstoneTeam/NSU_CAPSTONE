package com.nsu.capstone.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

@DisplayName("행사 찾기: cursor 페이지(15 §4)")
class EventSearchPagingIntegrationTest extends EventSearchTestBase {

    /** 11월 1일부터 하루씩 뒤에 시작하는 행사 `count`개를 시작 순서대로 돌려준다. */
    private List<String> registerDaily(int count) throws Exception {
        List<String> ids = new ArrayList<>();
        for (int day = 1; day <= count; day++) {
            ids.add(registeredId(startingAt("2026-11-%02d".formatted(day), "18:00")));
        }
        return ids;
    }

    private JsonNode page(String... query) throws Exception {
        return json(search(partner, query).andExpect(status().isOk()));
    }

    private static List<String> idsOf(JsonNode page) {
        List<String> ids = new ArrayList<>();
        page.path("items").forEach(item -> ids.add(item.path("id").asString()));
        return ids;
    }

    @Test
    @DisplayName("size만큼 끝까지 넘기면 한 번씩 순서대로 나오고 마지막 nextCursor는 null이다")
    void walksEveryEventOnceInOrder() throws Exception {
        List<String> expected = registerDaily(5);

        JsonNode first = page("size=2");
        JsonNode second = page("size=2", "cursor=" + first.path("nextCursor").asString());
        JsonNode third = page("size=2", "cursor=" + second.path("nextCursor").asString());

        assertThat(idsOf(first)).containsExactlyElementsOf(expected.subList(0, 2));
        assertThat(idsOf(second)).containsExactlyElementsOf(expected.subList(2, 4));
        assertThat(idsOf(third)).containsExactlyElementsOf(expected.subList(4, 5));
        assertThat(third.path("nextCursor").isNull()).isTrue();
    }

    @Test
    @DisplayName("cursor가 조건이나 지금 시각보다 앞이면 그 하한을 그대로 지킨다")
    void keepsTheLowerBoundsThatTheCursorDoesNotCover() throws Exception {
        List<String> ids = registerDaily(3);
        String afterFirst = "cursor=" + page("size=1").path("nextCursor").asString();

        assertThat(idsOf(page(afterFirst, "startDateFrom=2026-11-03"))).containsExactly(ids.get(2));

        clock.set(Instant.parse("2026-11-02T10:00:00Z"));
        assertThat(idsOf(page(afterFirst))).containsExactly(ids.get(2));
    }

    @Test
    @DisplayName("시작이 같은 행사 사이에서 페이지가 갈려도 겹치거나 빠지지 않는다")
    void keepsEventsThatStartAtTheSameTime() throws Exception {
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            expected.add(registeredId(startingAt("2026-11-06", "18:00")));
        }
        expected.sort(null);

        JsonNode first = page("size=2");
        JsonNode second = page("size=2", "cursor=" + first.path("nextCursor").asString());

        assertThat(idsOf(first)).containsExactlyElementsOf(expected.subList(0, 2));
        assertThat(idsOf(second)).containsExactly(expected.get(2));
    }

    @Test
    @DisplayName("남은 행사가 정확히 size개면 nextCursor는 null이다")
    void noCursorWhenTheLastPageIsFull() throws Exception {
        registerDaily(2);

        assertThat(page("size=2").path("nextCursor").isNull()).isTrue();
    }

    @Test
    @DisplayName("size를 보내지 않으면 20개씩이다")
    void defaultSizeIsTwenty() throws Exception {
        registerDaily(21);

        JsonNode first = page();

        assertThat(first.path("items").size()).isEqualTo(20);
        assertThat(first.path("nextCursor").isNull()).isFalse();
    }

    @Test
    @DisplayName("넘기는 사이에 첫 페이지의 행사를 취소해도 다음 페이지가 밀리지 않는다")
    void nextPageDoesNotShiftWhenAnEarlierEventLeaves() throws Exception {
        List<String> expected = registerDaily(4);
        JsonNode first = page("size=2");
        mockMvc.perform(put("/api/v1/events/" + expected.get(0) + "/cancellation")
                        .header("Authorization", bearer(partner)))
                .andExpect(status().isOk());

        JsonNode second = page("size=2", "cursor=" + first.path("nextCursor").asString());

        assertThat(idsOf(second)).containsExactlyElementsOf(expected.subList(2, 4));
    }

    @ParameterizedTest
    @ValueSource(strings = {"size=0", "size=101", "size=abc", "size=", "cursor=", "cursor=abc"})
    @DisplayName("범위 밖 size와 형식이 틀린 cursor는 400 VALIDATION_ERROR다")
    void rejectsBadSizeAndCursor(String query) throws Exception {
        search(partner, query)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("다른 목록(댓글)의 cursor는 400이다")
    void rejectsACursorFromAnotherList() throws Exception {
        String commentCursor = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(("v1:1796612400000000:" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8));

        search(partner, "cursor=" + commentCursor)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("size와 cursor를 두 번 보내면 같은 값이어도 400이다")
    void rejectsRepeatedSizeAndCursor() throws Exception {
        registerDaily(3);
        String cursor = page("size=2").path("nextCursor").asString();

        search(partner, "size=2", "size=2").andExpect(status().isBadRequest());
        search(partner, "cursor=" + cursor, "cursor=" + cursor).andExpect(status().isBadRequest());
    }
}

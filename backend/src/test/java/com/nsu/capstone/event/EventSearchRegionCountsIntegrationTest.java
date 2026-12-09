package com.nsu.capstone.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.application.EventSearchService;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.security.CapturedLogs;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

@DisplayName("지역별 행사 수: 같은 조건의 목록을 끝까지 넘긴 것을 시·군·구별로 센 값이다(15 §6)")
class EventSearchRegionCountsIntegrationTest extends EventSearchTestBase {

    private static final String PATH = "/api/v1/events/region-counts";

    private ResultActions counts(User viewer, String... query) throws Exception {
        return perform(PATH, viewer, query);
    }

    private Map<String, Integer> countedFromList(User viewer, String... query) throws Exception {
        Map<String, Integer> counted = new TreeMap<>();
        for (JsonNode item : json(search(viewer, query)).path("items")) {
            counted.merge(item.path("regionCode").asString(), 1, Integer::sum);
        }
        return counted;
    }

    private String register(String regionCode, String date, String visibility, String venueType) throws Exception {
        Map<String, Object> body = weddingOn(date);
        body.put("regionCode", regionCode);
        body.put("visibility", visibility);
        body.put("venueType", venueType);
        return registeredId(body);
    }

    @Test
    @DisplayName("보이는 행사만 시·군·구 코드 오름차순으로 세고, total은 합이며, 허용 로그는 남기지 않는다")
    void countsOnlyViewableEventsByDistrict() throws Exception {
        User artist = verifiedArtist("singer@example.com");
        register("11680", "2026-11-07", "PRIVATE", null);
        addSchedule(artist, "2026-11-07", "10:00", "14:00", "AVAILABLE");
        register("11680", "2026-11-14", "PRIVATE", null);
        register("11680", "2026-11-15", "PUBLIC", "OUTDOOR");
        register("11440", "2026-11-16", "PUBLIC", "CAFE_BAR");
        register("26350", "2026-11-17", "PUBLIC", null);

        try (CapturedLogs logs = CapturedLogs.of(EventSearchService.class)) {
            counts(artist).andExpect(status().isOk()).andExpect(content().json("""
                            {"total": 4, "regions": [
                              {"regionCode": "11440", "count": 1},
                              {"regionCode": "11680", "count": 2},
                              {"regionCode": "26350", "count": 1}]}""", JsonCompareMode.STRICT));
            assertThat(logs.linesStartingWith("PRIVATE 행사 목록")).isEmpty();
        }
        assertThat(countedFromList(artist)).isEqualTo(Map.of("11440", 1, "11680", 2, "26350", 1));
        for (String condition :
                new String[] {"venueTypes=CAFE_BAR,OUTDOOR", "regionCode=11", "visibility=PRIVATE", "visibility=PUBLIC"
                }) {
            Map<String, Integer> expected = countedFromList(artist, condition);
            Map<String, Integer> actual = new TreeMap<>();
            JsonNode body = json(counts(artist, condition).andExpect(status().isOk()));
            body.path("regions")
                    .forEach(region -> actual.put(
                            region.path("regionCode").asString(),
                            region.path("count").asInt()));
            assertThat(actual).as(condition).isNotEmpty().isEqualTo(expected);
            assertThat(body.path("total").asInt())
                    .as(condition)
                    .isEqualTo(expected.values().stream()
                            .mapToInt(Integer::intValue)
                            .sum());
        }
    }

    @Test
    @DisplayName("맞는 행사가 없으면 total 0과 빈 배열이고 cursor와 size는 무시한다")
    void ignoresPagingParametersAndReturnsAnEmptyResult() throws Exception {
        counts(partner, "cursor=abc", "size=abc")
                .andExpect(status().isOk())
                .andExpect(content().json("{\"total\": 0, \"regions\": []}", JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("조건 검사는 목록과 같고, 토큰이 없으면 401이다")
    void validatesConditionsAndRequiresAuthentication() throws Exception {
        counts(partner, "genres=NOISE")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        counts(partner, "regionCode=99")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mockMvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/events")).andExpect(status().isUnauthorized());
    }
}

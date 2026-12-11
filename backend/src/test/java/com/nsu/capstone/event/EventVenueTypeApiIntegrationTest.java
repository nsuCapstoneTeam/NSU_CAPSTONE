package com.nsu.capstone.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** 행사의 장소 종류 venueType을 HTTP로 등록·조회·수정하는 왕복(ADR event_management/08, 03 행사 API §3.1·§3.3·§11). */
@DisplayName("행사 장소 종류 API")
class EventVenueTypeApiIntegrationTest extends EventIntegrationTestBase {

    static final List<String> CODES =
            List.of("PERFORMANCE_HALL", "OUTDOOR", "CAFE_BAR", "HOTEL_WEDDING_HALL", "SCHOOL_AUDITORIUM", "OTHER");

    Map<String, Object> bodyWithVenueType(Object venueType) {
        Map<String, Object> body = validBody();
        body.put("venueType", venueType);
        return body;
    }

    @Test
    @DisplayName("API 문서의 요청·응답 venueType은 enum 값과 null을 허용한다")
    void documentedSchemaAllowsEveryCodeAndNull() throws Exception {
        JsonNode schemas = objectMapper
                .readTree(mockMvc.perform(get("/v3/api-docs"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .path("components")
                .path("schemas");

        for (String schema : List.of("EventRequest", "EventResponse")) {
            JsonNode venueType = schemas.path(schema).path("properties").path("venueType");
            assertThat(venueType.path("type").toString()).as("%s의 타입", schema).contains("string", "null");
            List<String> allowed = new ArrayList<>();
            boolean[] hasJsonNull = {false};
            venueType.path("enum").forEach(value -> {
                hasJsonNull[0] |= value.isNull();
                allowed.add(value.asString(null));
            });
            assertThat(allowed).as("%s의 허용 값", schema).containsAll(CODES);
            assertThat(hasJsonNull[0]).as("%s의 enum에 JSON null", schema).isTrue();
        }
    }

    @Test
    @DisplayName("여섯 값마다 등록·상세·내 행사 목록이 같은 값을 돌려준다")
    void everyCodeComesBackFromRegistrationDetailAndMyEvents() throws Exception {
        for (String code : CODES) {
            jdbcTemplate.update("DELETE FROM events");
            String registered = register(partner, bodyWithVenueType(code))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.venueType").value(code))
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            String id = objectMapper.readTree(registered).get("id").asString();

            mockMvc.perform(get("/api/v1/events/" + id).header("Authorization", bearer(partner)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.venueType").value(code));
            mockMvc.perform(get("/api/v1/me/events").header("Authorization", bearer(partner)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].venueType").value(code));
        }
    }

    ResultActions update(String id, Map<String, Object> body) throws Exception {
        return mockMvc.perform(put("/api/v1/events/" + id)
                .header("Authorization", bearer(partner))
                .contentType(APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    int eventCount() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM events", Integer.class);
    }

    @Test
    @DisplayName("보내지 않거나 null로 보내면 응답에 venueType이 null로 있다")
    void omittedOrNullIsReturnedAsNull() throws Exception {
        for (Map<String, Object> body : List.of(validBody(), bodyWithVenueType(null))) {
            String json = register(partner, body)
                    .andExpect(status().isCreated())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            JsonNode response = objectMapper.readTree(json);

            assertThat(response.has("venueType")).isTrue();
            assertThat(response.get("venueType").isNull()).isTrue();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "outdoor", " OUTDOOR", "HALL"})
    @DisplayName("빈 문자열, 소문자, 공백이 붙은 값, 목록 밖 값은 400 VALIDATION_ERROR다")
    void unknownCodesAreRejected(String bad) throws Exception {
        register(partner, bodyWithVenueType(bad))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(eventCount()).isZero();
    }

    @Test
    @DisplayName("배열을 보내면 ProblemDetail 400이고 행사는 만들어지지 않는다")
    void anArrayIsAProblemDetail() throws Exception {
        register(partner, bodyWithVenueType(List.of("OUTDOOR")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").doesNotExist());
        assertThat(eventCount()).isZero();
    }

    @Test
    @DisplayName("PUT은 전체 교체라 venueType을 빼면 저장된 값을 지운다")
    void replaceWithoutItClearsIt() throws Exception {
        String id = registeredId(bodyWithVenueType("OUTDOOR"));

        update(id, validBody())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.venueType").value(nullValue()));
        mockMvc.perform(get("/api/v1/events/" + id).header("Authorization", bearer(partner)))
                .andExpect(jsonPath("$.venueType").value(nullValue()));
    }

    @Test
    @DisplayName("같은 멱등 키에서 생략과 null은 같은 본문이고, 장소 종류를 더하면 422다")
    void theIdempotencyKeyComparesTheVenueType() throws Exception {
        String key = UUID.randomUUID().toString();
        register(partner, validBody(), key).andExpect(status().isCreated());

        register(partner, bodyWithVenueType(null), key).andExpect(status().isCreated());
        register(partner, bodyWithVenueType("OUTDOOR"), key)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        assertThat(eventCount()).isEqualTo(1);
    }
}

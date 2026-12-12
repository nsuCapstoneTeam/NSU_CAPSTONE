package com.nsu.capstone.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.global.logging.LogCapture;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** 행사의 장소 주소 venueAddress를 HTTP로 등록·조회·수정하는 왕복(ADR event_management/09, 03 행사 API §3.1·§3.5·§11). */
@DisplayName("행사 장소 주소 API")
class EventVenueAddressApiIntegrationTest extends EventIntegrationTestBase {

    static final String ADDRESS = "서울 강남구 테헤란로 152";
    static final String OTHER_ADDRESS = "서울 서초구 서초대로 301";

    @Autowired
    Environment environment;

    Map<String, Object> bodyWithAddress(Object address) {
        Map<String, Object> body = validBody();
        body.put("venueAddress", address);
        return body;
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
    @DisplayName("events.venue_address는 NULL 허용 VARCHAR(200)이고 기본값이 없다(ADR 09 결정 6)")
    void columnIsNullableVarchar200WithoutDefault() {
        Map<String, Object> column = jdbcTemplate.queryForMap(
                "SELECT data_type, character_maximum_length, is_nullable, column_default FROM information_schema.columns "
                        + "WHERE table_name = 'events' AND column_name = 'venue_address'");

        assertThat(column.get("data_type")).isEqualTo("character varying");
        assertThat(column.get("character_maximum_length")).isEqualTo(200);
        assertThat(column.get("is_nullable")).isEqualTo("YES");
        assertThat(column.get("column_default")).isNull();
    }

    @Test
    @DisplayName("등록 응답·상세·내 행사 목록이 같은 주소를 돌려준다")
    void addressComesBackFromRegistrationDetailAndMyEvents() throws Exception {
        String registered = register(partner, bodyWithAddress(ADDRESS))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.venueAddress").value(ADDRESS))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String id = objectMapper.readTree(registered).get("id").asString();

        mockMvc.perform(get("/api/v1/events/" + id).header("Authorization", bearer(partner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.venueAddress").value(ADDRESS));
        mockMvc.perform(get("/api/v1/me/events").header("Authorization", bearer(partner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].venueAddress").value(ADDRESS));
    }

    @Test
    @DisplayName("보내지 않거나 null·빈 문자열·공백만 보내면 응답에 venueAddress가 null로 있다")
    void omittedNullOrBlankIsReturnedAsNull() throws Exception {
        for (Map<String, Object> body :
                List.of(validBody(), bodyWithAddress(null), bodyWithAddress(""), bodyWithAddress("   "))) {
            String json = register(partner, body)
                    .andExpect(status().isCreated())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            JsonNode response = objectMapper.readTree(json);

            assertThat(response.has("venueAddress")).isTrue();
            assertThat(response.get("venueAddress").isNull()).isTrue();
        }
    }

    @Test
    @DisplayName("앞뒤 공백은 지우고 저장한다")
    void surroundingWhitespaceIsStripped() throws Exception {
        register(partner, bodyWithAddress("  " + ADDRESS + "  "))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.venueAddress").value(ADDRESS));
    }

    @Test
    @DisplayName("공백을 지운 뒤 200자는 등록되고 201자와 NUL 문자는 400 VALIDATION_ERROR다")
    void lengthBoundaryAndNul() throws Exception {
        register(partner, bodyWithAddress(" " + "가".repeat(200) + " ")).andExpect(status().isCreated());

        for (String bad : List.of("가".repeat(201), "서울\0")) {
            register(partner, bodyWithAddress(bad))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        assertThat(eventCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("PUT은 전체 교체라 venueAddress를 빼면 저장된 주소를 지운다")
    void replaceWithoutItClearsIt() throws Exception {
        String id = registeredId(bodyWithAddress(ADDRESS));

        update(id, bodyWithAddress(OTHER_ADDRESS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.venueAddress").value(OTHER_ADDRESS));
        update(id, validBody())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.venueAddress").value(nullValue()));
        mockMvc.perform(get("/api/v1/events/" + id).header("Authorization", bearer(partner)))
                .andExpect(jsonPath("$.venueAddress").value(nullValue()));
    }

    @Test
    @DisplayName("같은 멱등 키에서 생략·null·빈 문자열은 같은 본문이고, 주소를 더하면 422다")
    void theIdempotencyKeyComparesTheAddress() throws Exception {
        String key = UUID.randomUUID().toString();
        register(partner, validBody(), key).andExpect(status().isCreated());

        register(partner, bodyWithAddress(null), key).andExpect(status().isCreated());
        register(partner, bodyWithAddress(""), key).andExpect(status().isCreated());
        register(partner, bodyWithAddress(ADDRESS), key)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        assertThat(eventCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("다시 보낸 등록은 처음 본문이 아니라 지금 행사 행의 주소를 돌려준다")
    void replayedRegistrationReturnsTheCurrentAddress() throws Exception {
        String key = UUID.randomUUID().toString();
        String id = objectMapper
                .readTree(register(partner, bodyWithAddress(ADDRESS), key)
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("id")
                .asString();
        update(id, bodyWithAddress(OTHER_ADDRESS)).andExpect(status().isOk());

        register(partner, bodyWithAddress(ADDRESS), key)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.venueAddress").value(OTHER_ADDRESS));
    }

    @ParameterizedTest
    @ValueSource(strings = {"venueLat", "venueLng"})
    @DisplayName("본문에 좌표를 넣어도 등록되고 응답에 좌표 필드가 없다(ADR 09 결정 3)")
    void coordinatesAreIgnored(String field) throws Exception {
        Map<String, Object> body = bodyWithAddress(ADDRESS);
        body.put(field, 37.5);

        String json = register(partner, body)
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(objectMapper.readTree(json).propertyNames()).doesNotContain("venueLat", "venueLng");
    }

    @Test
    @DisplayName("API 문서의 요청·응답 venueAddress는 문자열 또는 null이다")
    void documentedSchemaAllowsStringAndNull() throws Exception {
        JsonNode schemas = objectMapper
                .readTree(mockMvc.perform(get("/v3/api-docs"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .path("components")
                .path("schemas");

        for (String schema : List.of("EventRequest", "EventResponse")) {
            JsonNode property = schemas.path(schema).path("properties").path("venueAddress");
            assertThat(property.path("type").toString()).as("%s의 타입", schema).contains("string", "null");
        }
        assertThat(schemas.path("EventRequest").path("required").toString()).doesNotContain("venueAddress");
    }

    @Test
    @DisplayName("등록·수정·검증 실패의 출력 바이트에 주소가 없다(ADR 09 결정 8, logging/00)")
    void addressIsNeverLogged() throws Exception {
        String secret = "비밀로그주소 99번지";
        try (LogCapture capture = LogCapture.start(environment)) {
            String id = registeredId(bodyWithAddress(secret));
            update(id, bodyWithAddress(secret + " 수정")).andExpect(status().isOk());
            register(partner, bodyWithAddress(secret + "가".repeat(201))).andExpect(status().isBadRequest());
            register(partner, bodyWithAddress(secret + "\0")).andExpect(status().isBadRequest());

            assertThat(capture.lines()).as("양성 대조: 로그가 찍힌다").isNotEmpty();
            assertThat(capture.lines()).as("출력 바이트").noneMatch(line -> line.contains("비밀로그주소"));
        }
    }
}

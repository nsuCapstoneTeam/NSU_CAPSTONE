package com.nsu.capstone.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

@DisplayName("행사 찾기 두 연산의 API 문서(15 §11 \"문서\")")
class EventSearchOpenApiIntegrationTest extends EventIntegrationTestBase {

    private static final List<String> CONDITIONS = List.of(
            "regionCode", "startDateFrom", "startDateTo", "genres", "eventTypes", "venueTypes", "feeMin", "visibility");

    @Test
    @DisplayName("조건 파라미터와 허용 값, 400·401, nextCursor의 null이 문서에 있다")
    void documentsParametersResponsesAndNullableCursor() throws Exception {
        JsonNode docs = objectMapper.readTree(
                mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString());
        JsonNode search = docs.path("paths").path("/api/v1/events").path("get");
        JsonNode counts =
                docs.path("paths").path("/api/v1/events/region-counts").path("get");

        assertThat(parameters(search).keySet()).containsExactlyInAnyOrderElementsOf(with(CONDITIONS, "cursor", "size"));
        assertThat(parameters(counts).keySet()).containsExactlyInAnyOrderElementsOf(CONDITIONS);
        for (JsonNode operation : List.of(search, counts)) {
            Map<String, JsonNode> parameters = parameters(operation);
            assertThat(allowed(docs, parameters.get("genres").path("items"))).contains("BALLAD", "ROCK");
            assertThat(allowed(docs, parameters.get("eventTypes").path("items")))
                    .contains("WEDDING");
            assertThat(allowed(docs, parameters.get("venueTypes").path("items")))
                    .contains("OUTDOOR", "OTHER");
            assertThat(allowed(docs, parameters.get("visibility"))).containsExactlyInAnyOrder("PUBLIC", "PRIVATE");
            assertThat(operation.path("responses").has("400")).isTrue();
            assertThat(operation.path("responses").has("401")).isTrue();
        }
        assertThat(docs.path("components")
                        .path("schemas")
                        .path("EventSliceResponse")
                        .path("properties")
                        .path("nextCursor")
                        .path("type")
                        .toString())
                .contains("string", "null");
    }

    @Test
    @DisplayName("두 연산에 503 EVENT_SEARCH_UNAVAILABLE 오류 응답이 있고 연산 수는 그대로다")
    void documentsUnavailableResponse() throws Exception {
        JsonNode docs = objectMapper.readTree(
                mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString());
        JsonNode search = docs.path("paths").path("/api/v1/events").path("get");
        JsonNode counts =
                docs.path("paths").path("/api/v1/events/region-counts").path("get");

        for (JsonNode operation : List.of(search, counts)) {
            assertThat(operation
                            .path("responses")
                            .path("503")
                            .path("description")
                            .asString())
                    .contains("EVENT_SEARCH_UNAVAILABLE");
        }
        assertThat(docs.path("paths").path("/api/v1/events").propertyNames()).containsExactlyInAnyOrder("get", "post");
    }

    private static List<String> with(List<String> names, String... more) {
        List<String> all = new ArrayList<>(names);
        all.addAll(List.of(more));
        return all;
    }

    /** 쿼리 파라미터 이름별 스키마. */
    private static Map<String, JsonNode> parameters(JsonNode operation) {
        Map<String, JsonNode> schemas = new LinkedHashMap<>();
        operation.path("parameters").forEach(parameter -> {
            assertThat(parameter.path("in").asString()).isEqualTo("query");
            schemas.put(parameter.path("name").asString(), parameter.path("schema"));
        });
        return schemas;
    }

    /** 스키마의 enum 값. {@code $ref}면 따라간다. */
    private static List<String> allowed(JsonNode docs, JsonNode schema) {
        JsonNode resolved =
                schema.has("$ref") ? docs.at(schema.path("$ref").asString().substring(1)) : schema;
        List<String> values = new ArrayList<>();
        resolved.path("enum").forEach(value -> values.add(value.asString()));
        return values;
    }
}

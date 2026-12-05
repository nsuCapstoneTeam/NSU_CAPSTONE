package com.nsu.capstone.artist.airecommendation;

import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.BooleanSchema;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import org.junit.jupiter.api.Test;
import org.springdoc.core.customizers.OpenApiCustomizer;

/** `springdoc.paths-to-exclude` 같은 설정으로 응답 스키마가 만들어지지 않아도 전체 API 문서는 만들어져야 한다. */
class AiRecommendationOpenApiConfigTest {

    private final OpenApiCustomizer customizer =
            new AiRecommendationOpenApiConfig().nullableAiRecommendationConsentCustomizer();

    @Test
    void leavesTheDocumentAloneWithoutTheResponseSchema() {
        OpenAPI openApi = new OpenAPI().components(new Components().addSchemas("Other", new ObjectSchema()));

        customizer.customise(openApi);

        assertThat(openApi.getComponents().getSchemas()).containsOnlyKeys("Other");
    }

    @Test
    void leavesTheDocumentAloneWithoutComponents() {
        OpenAPI openApi = new OpenAPI();

        customizer.customise(openApi);

        assertThat(openApi.getComponents()).isNull();
    }

    @Test
    void leavesTheDocumentAloneWithoutAnySchema() {
        OpenAPI openApi = new OpenAPI().components(new Components());

        customizer.customise(openApi);

        assertThat(openApi.getComponents().getSchemas()).isNull();
    }

    @Test
    void leavesTheResponseSchemaAloneWithoutProperties() {
        OpenAPI openApi = withResponseSchema(new ObjectSchema());

        customizer.customise(openApi);

        assertThat(responseSchema(openApi).getProperties()).isNull();
    }

    @Test
    void leavesTheResponseSchemaAloneWithoutTheConsentProperty() {
        OpenAPI openApi = withResponseSchema(new ObjectSchema().addProperty("enabled", new BooleanSchema()));

        customizer.customise(openApi);

        assertThat(responseSchema(openApi).getProperties()).containsOnlyKeys("enabled");
    }

    private static OpenAPI withResponseSchema(Schema<?> response) {
        return new OpenAPI().components(new Components().addSchemas("AiRecommendationResponse", response));
    }

    private static Schema<?> responseSchema(OpenAPI openApi) {
        return openApi.getComponents().getSchemas().get("AiRecommendationResponse");
    }
}

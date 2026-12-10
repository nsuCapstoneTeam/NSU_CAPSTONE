package com.nsu.capstone.artist.airecommendation;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.media.JsonSchema;
import io.swagger.v3.oas.models.media.Schema;
import java.util.List;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** AI 추천 설정 응답 스키마 가운데 애너테이션으로 적을 수 없는 부분(API 13 §3). */
@Configuration(proxyBeanMethods = false)
class AiRecommendationOpenApiConfig {

    /** 꺼진 상태의 `consent`는 null이다. `$ref` 옆에 적은 null 타입은 가리키는 object 타입이 거절하므로 `oneOf`로 나눈다. */
    @Bean
    OpenApiCustomizer nullableAiRecommendationConsentCustomizer() {
        return openApi -> {
            Components components = openApi.getComponents();
            if (components == null || components.getSchemas() == null) {
                return;
            }
            Schema<?> response = components.getSchemas().get("AiRecommendationResponse");
            if (response == null || response.getProperties() == null) {
                return;
            }
            Schema<?> consent = (Schema<?>) response.getProperties().get("consent");
            if (consent != null && consent.get$ref() != null) {
                Schema<?> none = new JsonSchema();
                none.addType("null");
                response.addProperty("consent", new JsonSchema().oneOf(List.of(consent, none)));
            }
        };
    }
}

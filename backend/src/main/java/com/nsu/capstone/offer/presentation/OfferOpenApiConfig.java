package com.nsu.capstone.offer.presentation;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.media.JsonSchema;
import io.swagger.v3.oas.models.media.Schema;
import java.util.List;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 섭외 목록 응답 스키마 가운데 애너테이션으로 적을 수 없는 부분(API 22 §3.2). */
@Configuration(proxyBeanMethods = false)
class OfferOpenApiConfig {

    /** 줄인 요약의 `details`는 null이다. `$ref` 옆에 적은 null 타입은 가리키는 object 타입이 거절하므로 `oneOf`로 나눈다. */
    @Bean
    OpenApiCustomizer nullableOfferEventSummaryDetailsCustomizer() {
        return openApi -> {
            Components components = openApi.getComponents();
            if (components == null || components.getSchemas() == null) {
                return;
            }
            Schema<?> summary = components.getSchemas().get("EventSummary");
            if (summary == null || summary.getProperties() == null) {
                return;
            }
            Schema<?> details = (Schema<?>) summary.getProperties().get("details");
            if (details != null && details.get$ref() != null) {
                Schema<?> none = new JsonSchema();
                none.addType("null");
                summary.addProperty("details", new JsonSchema().oneOf(List.of(details, none)));
            }
        };
    }
}

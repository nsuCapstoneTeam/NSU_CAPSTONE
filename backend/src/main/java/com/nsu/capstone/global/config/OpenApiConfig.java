package com.nsu.capstone.global.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** Scalar(/scalar)에 보이는 OpenAPI 문서 설정(ADR api_documentation/00). */
@Configuration
@RequiredArgsConstructor
public class OpenApiConfig implements InitializingBean {

    private static final String BEARER_AUTH = "bearerAuth";

    private static final String API_DOCS_ENABLED = "springdoc.api-docs.enabled";

    /** 500과 413은 API마다 적지 않고 여기에 한 번 적는다(00 공통 규칙 §10.1, §12). */
    private static final String DESCRIPTION = """
        오류 응답 본문은 `{code, message}`(`ErrorResponse`)다. 클라이언트는 `code`로 분기하고, \
        `message`는 문구가 바뀔 수 있으므로 파싱하지 않는다.

        모든 API는 `500 INTERNAL_SERVER_ERROR`가 날 수 있다. DB 연결을 기다리다 실패하면 `503 SERVER_BUSY`와 `Retry-After`다.

        요청 본문이 64KiB를 넘으면 `413 REQUEST_BODY_TOO_LARGE`다. \
        앞단 프록시가 먼저 거절한 `413`은 `{code, message}`가 아닐 수 있으므로, 클라이언트는 `413`을 상태 코드로 분기한다.

        잘못된 JSON처럼 Spring MVC가 직접 처리하는 `400`은 `code`가 없는 `ProblemDetail`이다.

        서버가 처리한 모든 응답에 `X-Request-Id` 헤더가 있다. 문의할 때 이 값을 알려 주면 서버 로그의 requestId로 그 요청의 로그를 찾는다.

        필드 규칙, null 조건, 결정 근거는 GitHub `docs/api`의 계약 문서에 있다.
        """;

    private final Environment environment;

    /**
     * springdoc은 값이 false일 때만(대소문자 무관) 문서를 끈다. 뒤에 공백이 붙은 값은 조용히 문서를 열므로 true나 false가 아닌
     * 값은 기동을 막는다(ADR api_documentation/01).
     */
    @Override
    public void afterPropertiesSet() {
        String enabled = environment.getProperty(API_DOCS_ENABLED);
        if (enabled != null && !enabled.equalsIgnoreCase("true") && !enabled.equalsIgnoreCase("false")) {
            throw new IllegalStateException(
                    API_DOCS_ENABLED + "(SPRINGDOC_API_DOCS_ENABLED)는 true 또는 false여야 한다 (받은 값 '" + enabled + "')");
        }
    }

    /**
     * type에 "null"을 적은 enum 속성의 enum에도 null을 더한다. JSON Schema는 type과 enum을 따로 검사하므로
     * enum에 null이 없으면 type이 null을 허용해도 null을 보낼 수 없는 스키마가 된다(ADR event_management/05).
     */
    @Bean
    OpenApiCustomizer nullableEnumCustomizer() {
        return openApi -> {
            Components components = openApi.getComponents();
            if (components == null || components.getSchemas() == null) {
                return;
            }
            for (Schema<?> schema : components.getSchemas().values()) {
                if (schema.getProperties() != null) {
                    for (Schema<?> property : schema.getProperties().values()) {
                        allowNullInEnum(property);
                    }
                }
            }
        };
    }

    private static void allowNullInEnum(Schema<?> property) {
        boolean typeAllowsNull =
                property.getTypes() != null && property.getTypes().contains("null");
        if (typeAllowsNull && property.getEnum() != null && !property.getEnum().contains(null)) {
            property.addEnumItemObject(null);
        }
    }

    /** 모든 API에 bearer JWT를 기본으로 건다. 공개 API는 컨트롤러에서 빈 @SecurityRequirements로 뺀다. */
    @Bean
    OpenAPI openApi() {
        return new OpenAPI()
                .info(new Info().title("NSU_CAPSTONE API").version("v1").description(DESCRIPTION))
                .components(new Components()
                        .addSecuritySchemes(
                                BEARER_AUTH,
                                new SecurityScheme()
                                        .type(SecurityScheme.Type.HTTP)
                                        .scheme("bearer")
                                        .bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_AUTH));
    }
}

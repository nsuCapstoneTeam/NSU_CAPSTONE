package com.nsu.capstone.comment.presentation;

import io.swagger.v3.oas.models.media.JsonSchema;
import io.swagger.v3.oas.models.media.Schema;
import java.util.List;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 댓글 응답 스키마 가운데 애너테이션으로 적을 수 없는 부분(10 행사 댓글 API §4). */
@Configuration(proxyBeanMethods = false)
class CommentOpenApiConfig {

    /**
     * 지운 댓글의 `author`는 null이다. 객체 속성은 `$ref`가 되는데, 그 옆에 null 타입을 적어도 가리키는 object 타입이
     * null을 거절한다. 그래서 `oneOf`로 바꿔 null을 따로 허용한다.
     */
    @Bean
    OpenApiCustomizer nullableCommentAuthorCustomizer() {
        return openApi -> {
            Schema<?> response = openApi.getComponents().getSchemas().get("CommentResponse");
            Schema<?> author = (Schema<?>) response.getProperties().get("author");
            if (author.get$ref() != null) {
                Schema<?> none = new JsonSchema();
                none.addType("null");
                response.addProperty("author", new JsonSchema().oneOf(List.of(author, none)));
            }
        };
    }
}

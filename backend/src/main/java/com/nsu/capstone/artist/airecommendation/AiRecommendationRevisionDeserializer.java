package com.nsu.capstone.artist.airecommendation;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/**
 * 소수점·지수 표기 숫자를 거절한다. Jackson 기본 설정은 {@code -0.5}를 0으로 잘라, 음수 검사와 revision 비교를 통과한 동의가
 * 저장된다. 거절은 다른 타입 오류와 같은 Spring 표준 400(ProblemDetail)이다(API 13 §4). 나머지 값은 Long 기본 변환을 따른다.
 */
final class AiRecommendationRevisionDeserializer extends ValueDeserializer<Long> {

    @Override
    public Long deserialize(JsonParser parser, DeserializationContext context) {
        if (parser.currentToken() == JsonToken.VALUE_NUMBER_FLOAT) {
            return (Long) context.handleUnexpectedToken(Long.class, parser);
        }
        return context.readValue(parser, Long.class);
    }
}

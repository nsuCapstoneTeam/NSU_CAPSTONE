package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.event.domain.EventType;
import com.nsu.capstone.event.domain.Genre;
import com.nsu.capstone.event.domain.Mood;
import com.nsu.capstone.event.domain.MusicChoice;
import com.nsu.capstone.event.domain.MusicConditions;
import com.nsu.capstone.event.domain.Tempo;
import com.nsu.capstone.event.domain.Vocal;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * 검색창 즉시 추천 본문(02 §8.2). 코드를 문자열로 받아, 목록에 없는 값이 VALIDATION_ERROR가 되게 한다. 그래서 API 문서의 허용
 * 값은 `@Schema`로 보정한다(00 §10.1).
 */
record InstantRecommendationRequest(
        @Schema(
                implementation = EventType.class,
                types = {"string", "null"})
        String eventType,

        @Schema(types = {"array", "null"})
        @ArraySchema(maxItems = 3, uniqueItems = true, schema = @Schema(implementation = Genre.class))
        List<String> genres,

        @Schema(
                implementation = Mood.class,
                types = {"string", "null"})
        String mood,

        @Schema(
                implementation = Tempo.class,
                types = {"string", "null"})
        String tempo,

        @Schema(
                implementation = Vocal.class,
                types = {"string", "null"})
        String vocal) {

    MusicConditions toConditions() {
        return new MusicConditions(
                MusicChoice.parse(EventType.class, eventType),
                MusicChoice.parseAll(Genre.class, genres),
                MusicChoice.parse(Mood.class, mood),
                MusicChoice.parse(Tempo.class, tempo),
                MusicChoice.parse(Vocal.class, vocal));
    }
}

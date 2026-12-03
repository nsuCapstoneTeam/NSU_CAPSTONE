package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.event.domain.EventType;
import com.nsu.capstone.event.domain.Genre;
import com.nsu.capstone.event.domain.Mood;
import com.nsu.capstone.event.domain.MusicChoice;
import com.nsu.capstone.event.domain.MusicConditions;
import com.nsu.capstone.event.domain.Tempo;
import com.nsu.capstone.event.domain.Vocal;
import java.util.List;

/** 검색창 즉시 추천 본문(02 §8.2). 코드를 문자열로 받아, 목록에 없는 값이 VALIDATION_ERROR가 되게 한다. */
record InstantRecommendationRequest(String eventType, List<String> genres, String mood, String tempo, String vocal) {

    MusicConditions toConditions() {
        return new MusicConditions(
                MusicChoice.parse(EventType.class, eventType),
                MusicChoice.parseAll(Genre.class, genres),
                MusicChoice.parse(Mood.class, mood),
                MusicChoice.parse(Tempo.class, tempo),
                MusicChoice.parse(Vocal.class, vocal));
    }
}

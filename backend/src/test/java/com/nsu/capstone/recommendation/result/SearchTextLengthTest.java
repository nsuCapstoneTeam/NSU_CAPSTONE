package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.domain.EventType;
import com.nsu.capstone.event.domain.Genre;
import com.nsu.capstone.event.domain.Keyphrase;
import com.nsu.capstone.event.domain.Mood;
import com.nsu.capstone.event.domain.MusicConditions;
import com.nsu.capstone.event.domain.Tempo;
import com.nsu.capstone.event.domain.Vocal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** AI는 canonicalText를 1000자까지 받는다(서버 협의 017). 어휘가 바뀌어도 넘지 않는지 지킨다. */
class SearchTextLengthTest {

    @Test
    void noChoiceOfConditionsMakesASearchTextLongerThanTheAiAccepts() {
        int longest = 0;
        for (EventType eventType : withNone(EventType.values())) {
            for (Mood mood : withNone(Mood.values())) {
                for (Tempo tempo : withNone(Tempo.values())) {
                    for (Vocal vocal : withNone(Vocal.values())) {
                        for (List<Genre> genres : genreTriples()) {
                            MusicConditions conditions = new MusicConditions(eventType, genres, mood, tempo, vocal);
                            longest = Math.max(
                                    longest, Keyphrase.of(conditions).text().length());
                        }
                    }
                }
            }
        }

        assertThat(longest).isBetween(1, 1000);
    }

    /** 장르는 많이 고를수록 문구가 길어지므로 세 개를 고른 조합만 본다. */
    private static List<List<Genre>> genreTriples() {
        Genre[] genres = Genre.values();
        List<List<Genre>> triples = new ArrayList<>();
        for (int a = 0; a < genres.length; a++) {
            for (int b = a + 1; b < genres.length; b++) {
                for (int c = b + 1; c < genres.length; c++) {
                    triples.add(List.of(genres[a], genres[b], genres[c]));
                }
            }
        }
        return triples;
    }

    private static <T> List<T> withNone(T[] values) {
        List<T> choices = new ArrayList<>(Arrays.asList(values));
        choices.add(null);
        return choices;
    }
}

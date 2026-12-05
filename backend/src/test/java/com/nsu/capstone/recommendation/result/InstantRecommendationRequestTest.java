package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.event.domain.EventType;
import com.nsu.capstone.event.domain.Genre;
import com.nsu.capstone.event.domain.Mood;
import com.nsu.capstone.event.domain.MusicConditions;
import com.nsu.capstone.event.domain.Tempo;
import com.nsu.capstone.event.domain.Vocal;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class InstantRecommendationRequestTest {

    @Test
    void makesMusicConditionsFromTheChosenFieldsAndNoGenresWhenOmitted() {
        InstantRecommendationRequest all = new InstantRecommendationRequest(
                "UNIVERSITY_FESTIVAL", List.of("POP", "ELECTRONIC"), "ENERGETIC", "FAST", "WITH_VOCALS");
        InstantRecommendationRequest moodOnly = new InstantRecommendationRequest(null, null, "ENERGETIC", null, null);

        assertThat(all.toConditions())
                .isEqualTo(new MusicConditions(
                        EventType.UNIVERSITY_FESTIVAL,
                        List.of(Genre.POP, Genre.ELECTRONIC),
                        Mood.ENERGETIC,
                        Tempo.FAST,
                        Vocal.WITH_VOCALS));
        assertThat(moodOnly.toConditions()).isEqualTo(new MusicConditions(null, List.of(), Mood.ENERGETIC, null, null));
    }

    @Test
    void rejectsABodyThatChoosesNothing() {
        assertRejected(new InstantRecommendationRequest(null, null, null, null, null));
        assertRejected(new InstantRecommendationRequest(null, List.of(), null, null, null));
    }

    @Test
    void rejectsTheOtherEventTypeAloneBecauseItAddsNothingToTheSearch() {
        assertRejected(new InstantRecommendationRequest("OTHER", null, null, null, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "energetic", " ENERGETIC", "NOPE"})
    void rejectsACodeThatIsNotExactlyOnTheList(String code) {
        assertRejected(new InstantRecommendationRequest(code, null, "CALM", null, null));
        assertRejected(new InstantRecommendationRequest(null, List.of(code), "CALM", null, null));
        assertRejected(new InstantRecommendationRequest(null, null, code, "FAST", null));
        assertRejected(new InstantRecommendationRequest(null, null, "CALM", code, null));
        assertRejected(new InstantRecommendationRequest(null, null, "CALM", null, code));
    }

    @Test
    void rejectsFourGenresDuplicatesAndNullElements() {
        assertRejected(
                new InstantRecommendationRequest(null, List.of("POP", "ROCK", "JAZZ", "ELECTRONIC"), null, null, null));
        assertRejected(new InstantRecommendationRequest(null, List.of("POP", "POP"), null, null, null));
        assertRejected(new InstantRecommendationRequest(null, Arrays.asList("POP", null), null, null, null));
    }

    private static void assertRejected(InstantRecommendationRequest request) {
        assertThatThrownBy(request::toConditions)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        rejected -> assertThat(rejected.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
    }
}

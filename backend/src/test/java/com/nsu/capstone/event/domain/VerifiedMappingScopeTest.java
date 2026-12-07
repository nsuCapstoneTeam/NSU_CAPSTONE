package com.nsu.capstone.event.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** 검색 문구 매핑의 검증 범위(ADR recommendation_search_input/01). */
@DisplayName("Keyphrase 검증 범위")
class VerifiedMappingScopeTest {

    static boolean verified(EventType eventType, List<Genre> genres, Mood mood, Tempo tempo, Vocal vocal) {
        return Keyphrase.of(new MusicConditions(eventType, genres, mood, tempo, vocal))
                .mappingVerified();
    }

    @Test
    @DisplayName("검증 범위 안 값만 고르면 mappingVerified가 true다")
    void choicesInsideTheScopeAreVerified() {
        assertThat(verified(EventType.WEDDING, List.of(Genre.JAZZ), Mood.CALM, null, Vocal.INSTRUMENTAL))
                .isTrue();
    }

    @Test
    @DisplayName("고르지 않은 축은 보지 않는다")
    void axesLeftUnchosenAreIgnored() {
        assertThat(verified(null, List.of(Genre.JAZZ), null, null, null)).isTrue();
    }

    @Test
    @DisplayName("행사 종류 OTHER는 문장에 들어가지 않으므로 보지 않는다")
    void theOtherEventTypeIsIgnored() {
        assertThat(verified(EventType.OTHER, List.of(Genre.JAZZ), null, null, null))
                .isTrue();
    }

    static Stream<Arguments> oneAxisOutsideTheScope() {
        return Stream.of(
                Arguments.of("행사 종류", EventType.CAMPUS_EVENT, Genre.JAZZ, Mood.CALM, null, Vocal.INSTRUMENTAL),
                Arguments.of("장르", EventType.WEDDING, Genre.POP, Mood.CALM, null, Vocal.INSTRUMENTAL),
                Arguments.of("분위기", EventType.WEDDING, Genre.JAZZ, Mood.ENERGETIC, null, Vocal.INSTRUMENTAL),
                Arguments.of("템포", EventType.WEDDING, Genre.JAZZ, Mood.CALM, Tempo.SLOW, Vocal.INSTRUMENTAL),
                Arguments.of("보컬", EventType.WEDDING, Genre.JAZZ, Mood.CALM, null, Vocal.WITH_VOCALS));
    }

    @ParameterizedTest(name = "{0}만 범위 밖")
    @MethodSource("oneAxisOutsideTheScope")
    @DisplayName("한 축만 범위 밖 값이어도 mappingVerified가 false다")
    void oneChoiceOutsideTheScopeIsNotVerified(
            String axis, EventType eventType, Genre genre, Mood mood, Tempo tempo, Vocal vocal) {
        assertThat(verified(eventType, List.of(genre), mood, tempo, vocal)).isFalse();
    }
}

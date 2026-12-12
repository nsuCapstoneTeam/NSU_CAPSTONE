package com.nsu.capstone.global.text;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class UserTextTest {

    @Test
    void optionalTrimsSpacingAroundVisibleText() {
        assertThat(UserText.optional("  노을밴드 ​", 40)).isEqualTo("노을밴드");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "​", "ㅤ", "⠀", "́"})
    void optionalReturnsNullWhenNothingIsVisible(String blank) {
        assertThat(UserText.optional(blank, 40)).isNull();
    }

    @Test
    void optionalReturnsNullForNull() {
        assertThat(UserText.optional(null, 40)).isNull();
    }

    @Test
    void optionalCountsCodePointsAfterTrimming() {
        assertThat(UserText.optional(" " + "가".repeat(40) + " ", 40)).hasSize(40);
        assertThat(UserText.optional("😀".repeat(40), 40)).isNotNull();
        assertThatThrownBy(() -> UserText.optional("가".repeat(41), 40)).satisfies(UserTextTest::isValidationError);
    }

    @Test
    void optionalRejectsNulCharacter() {
        assertThatThrownBy(() -> UserText.optional("가\u0000나", 40)).satisfies(UserTextTest::isValidationError);
    }

    @Test
    void optionalRejectsLoneSurrogate() {
        assertThatThrownBy(() -> UserText.optional("가\uD83D나", 40)).satisfies(UserTextTest::isValidationError);
    }

    @Test
    void tidyTrimsSpacingAndKeepsVisibleText() {
        assertThat(UserText.tidy("  가나\u00A0\u200B")).isEqualTo("가나");
        assertThat(UserText.tidy("가 나")).isEqualTo("가 나");
        assertThat(UserText.tidy(null)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\u200B", "\u3164", "\u2800", "\u0301"})
    void tidyReturnsNullWhenNothingIsVisible(String blank) {
        assertThat(UserText.tidy(blank)).isNull();
    }

    /** 저장된 값을 읽을 때 쓰므로 optional이 거절하는 값(NUL, 짝 없는 서로게이트, 길이 초과)도 예외 없이 돌려준다. */
    @Test
    void tidyNeverThrowsOnValuesThatOptionalRejects() {
        String tooLong = "가".repeat(41);

        assertThat(UserText.tidy("가\u0000나")).isEqualTo("가\u0000나");
        assertThat(UserText.tidy("가\uD83D나")).isEqualTo("가\uD83D나");
        assertThat(UserText.tidy(tooLong)).isEqualTo(tooLong);
    }

    @Test
    void requiredReturnsTrimmedText() {
        assertThat(UserText.required("  노을밴드 ", 40)).isEqualTo("노을밴드");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "​"})
    void requiredRejectsBlank(String blank) {
        assertThatThrownBy(() -> UserText.required(blank, 40)).satisfies(UserTextTest::isValidationError);
    }

    @Test
    void requiredRejectsNull() {
        assertThatThrownBy(() -> UserText.required(null, 40)).satisfies(UserTextTest::isValidationError);
    }

    @Test
    void requiredMultilineNormalizesLineBreaksToLf() {
        assertThat(UserText.requiredMultiline("첫 줄\r\n둘째 줄\r셋째 줄\n넷째 줄", 100)).isEqualTo("첫 줄\n둘째 줄\n셋째 줄\n넷째 줄");
    }

    @ParameterizedTest
    @ValueSource(strings = {"가\007나", "가\205나", "가\013나", "가\014나", "가\177나"})
    void requiredMultilineRejectsControlCharactersOtherThanLfAndTab(String text) {
        assertThatThrownBy(() -> UserText.requiredMultiline(text, 100)).satisfies(UserTextTest::isValidationError);
    }

    @Test
    void requiredMultilineKeepsInnerLfAndTab() {
        assertThat(UserText.requiredMultiline("가\t나\n다", 100)).isEqualTo("가\t나\n다");
    }

    @Test
    void optionalMultilineNormalizesLineBreaksAndTrims() {
        assertThat(UserText.optionalMultiline("  첫 줄\r\n둘째 줄\r  ", 100)).isEqualTo("첫 줄\n둘째 줄");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\n\t ", "​"})
    void optionalMultilineReturnsNullWhenNothingVisible(String blank) {
        assertThat(UserText.optionalMultiline(blank, 100)).isNull();
    }

    @Test
    void optionalMultilineReturnsNullForNull() {
        assertThat(UserText.optionalMultiline(null, 100)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"가\007나", "가\205나", "가\013나", "가\014나", "가\177나", "\000", "\013"})
    void optionalMultilineRejectsControlCharactersEvenWhenNothingVisible(String text) {
        assertThatThrownBy(() -> UserText.optionalMultiline(text, 100)).satisfies(UserTextTest::isValidationError);
    }

    @Test
    void optionalMultilineCountsCodePointsAgainstMax() {
        assertThat(UserText.optionalMultiline("가".repeat(1000), 1000)).hasSize(1000);
        assertThatThrownBy(() -> UserText.optionalMultiline("가".repeat(1001), 1000))
                .satisfies(UserTextTest::isValidationError);
    }

    private static void isValidationError(Throwable thrown) {
        assertThat(thrown).isInstanceOf(BusinessException.class);
        assertThat(((BusinessException) thrown).getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
    }
}

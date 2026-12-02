package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class RegistrationFormTest {

    private static final IncomingFile CERTIFICATE = MusicFixtures.file(new byte[] {1});

    private static final FormPart NUMBER = new FormPart.Text("registrationNumber", "C-2026-000001");

    private static final FormPart FILE = new FormPart.Attachment("certificate", CERTIFICATE);

    @Test
    void 앞뒤_공백을_지운_등록번호와_등록증으로_바꾼다() {
        RegistrationForm form = RegistrationForm.parse(
                List.of(new FormPart.Text("registrationNumber", "  C-2026-000001  "), FILE));

        assertThat(form).isEqualTo(new RegistrationForm(new RegistrationNumber("C-2026-000001"), CERTIFICATE));
    }

    static Stream<List<FormPart>> 계약과_다른_파트() {
        return Stream.of(
                List.of(NUMBER),
                List.of(FILE),
                List.of(new FormPart.Text("registrationNumber", "  "), FILE),
                List.of(new FormPart.Text("registrationNumber", "1".repeat(31)), FILE),
                List.of(NUMBER, FILE, NUMBER),
                List.of(NUMBER, FILE, FILE),
                List.of(NUMBER, FILE, new FormPart.Text("memo", "x")),
                List.of(NUMBER, FILE, new FormPart.Attachment("extra", CERTIFICATE)),
                List.of(NUMBER, new FormPart.Text("certificate", "x"), FILE),
                List.of(NUMBER, FILE, new FormPart.Attachment("registrationNumber", CERTIFICATE)));
    }

    @ParameterizedTest
    @MethodSource("계약과_다른_파트")
    void 빠졌거나_계약과_다른_파트는_VALIDATION_ERROR다(List<FormPart> parts) {
        assertThatThrownBy(() -> RegistrationForm.parse(parts))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
    }
}

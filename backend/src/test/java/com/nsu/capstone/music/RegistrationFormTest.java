package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class RegistrationFormTest {

    private final IncomingFile certificate = MusicFixtures.file(new byte[] {1});

    @Test
    void 앞뒤_공백을_지운_등록번호와_등록증으로_바꾼다() {
        RegistrationForm form = RegistrationForm.parse(List.of(
                new FormPart.Text("registrationNumber", "  C-2026-000001  "),
                new FormPart.Attachment("certificate", certificate)));

        assertThat(form).isEqualTo(new RegistrationForm(new RegistrationNumber("C-2026-000001"), certificate));
    }
}

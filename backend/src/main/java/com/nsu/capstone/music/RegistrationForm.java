package com.nsu.capstone.music;

import java.util.List;
import java.util.Set;

/** 저작권 등록 정보 제출의 파트를 값으로 바꾼 것(04 §3.1) */
record RegistrationForm(RegistrationNumber number, IncomingFile certificate) {

    private static final String REGISTRATION_NUMBER = "registrationNumber";
    private static final String CERTIFICATE = "certificate";

    static RegistrationForm parse(List<FormPart> parts) {
        FormFields fields = FormFields.collect(parts, Set.of(REGISTRATION_NUMBER), Set.of(CERTIFICATE));
        return new RegistrationForm(
                RegistrationNumber.of(fields.text(REGISTRATION_NUMBER)), fields.file(CERTIFICATE));
    }
}

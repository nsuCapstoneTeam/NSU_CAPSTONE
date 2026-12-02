package com.nsu.capstone.music;

import com.nsu.capstone.global.text.UserText;

/** 아티스트가 낸 저작권 등록번호. 앞뒤 공백을 지운 값이다. */
record RegistrationNumber(String value) {

    private static final int MAX_LENGTH = 30;

    /** 앞뒤 공백을 지운 뒤 1~30자가 아니면 VALIDATION_ERROR다. 정확한 형식은 정하지 않았다(04 §3.1). */
    static RegistrationNumber of(String raw) {
        return new RegistrationNumber(UserText.required(raw, MAX_LENGTH));
    }
}

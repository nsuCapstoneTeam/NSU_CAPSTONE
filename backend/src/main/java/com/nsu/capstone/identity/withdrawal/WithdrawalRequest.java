package com.nsu.capstone.identity.withdrawal;

import com.nsu.capstone.global.web.JsonStringOnlyDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

/** 둘 중 하나만 보낸다. 비밀번호로 가입한 계정은 {@code password}, 소셜 가입 계정은 {@code verificationCode}다. */
record WithdrawalRequest(
        @JsonDeserialize(using = JsonStringOnlyDeserializer.class)
        String password,

        @JsonDeserialize(using = JsonStringOnlyDeserializer.class)
        String verificationCode) {

    /** 비밀번호와 인증번호가 로그에 남지 않게 한다. */
    @Override
    public String toString() {
        return "WithdrawalRequest[]";
    }
}

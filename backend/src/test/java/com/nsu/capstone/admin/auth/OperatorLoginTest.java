package com.nsu.capstone.admin.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class OperatorLoginTest {

    /** 아이디를 담은 값이 문자열로 남아도 아이디는 나가지 않는다(ADR admin_system/00 13번). */
    @Test
    void 아이디는_값과_그_값을_담은_객체의_문자열에_나오지_않는다() {
        OperatorLogin login = new OperatorLogin("zz-operator-sample");

        assertThat(login.toString()).doesNotContain(login.value());
        assertThat(new AdminOperator(login, UUID.randomUUID()).toString()).doesNotContain(login.value());
    }
}

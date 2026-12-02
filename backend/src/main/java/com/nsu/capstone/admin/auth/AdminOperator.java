package com.nsu.capstone.admin.auth;

import java.util.UUID;

/** 인증된 운영자. 관리자 컨트롤러는 `@AuthenticationPrincipal AdminOperator`로 받는다. */
public record AdminOperator(OperatorLogin login, UUID keyId) {

    /** 보안 로그는 인증 객체를 문자열로 남긴다. 아이디는 싣지 않는다(ADR admin_system/00 13번). */
    @Override
    public String toString() {
        return "AdminOperator[keyId=" + keyId + "]";
    }
}

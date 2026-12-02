package com.nsu.capstone.admin.auth;

import java.util.regex.Pattern;

/** 운영자의 GitHub 아이디. 운영자 표와 증빙 감사 `operator`의 CHECK와 같은 규칙이다(ADR admin_system/00 13번). */
public record OperatorLogin(String value) {

    private static final Pattern GITHUB_LOGIN = Pattern.compile("[A-Za-z0-9-]{1,39}");

    public OperatorLogin {
        if (value == null || !GITHUB_LOGIN.matcher(value).matches()) {
            throw new IllegalArgumentException("운영자 아이디 형식이 올바르지 않다");
        }
    }

    /** 보안 DEBUG 로그처럼 객체를 문자열로 남기는 곳에 아이디가 나가지 않게 한다(ADR admin_system/00 13번). 값은 `value()`로만 꺼낸다. */
    @Override
    public String toString() {
        return "OperatorLogin[value=***]";
    }
}

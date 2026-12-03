package com.nsu.capstone.admin.auth;

/** 관리자 API의 권한 이름. 사용자 JWT의 권한은 `ROLE_` + `UserRole`이라 겹치지 않는다. */
public final class AdminAuthority {

    public static final String OPERATOR = "OPERATOR";

    private AdminAuthority() {}
}

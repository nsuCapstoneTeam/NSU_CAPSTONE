package com.nsu.capstone.admin.auth;

import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;

/** 인증된 운영자를 principal로 담는다. 키 값은 들고 있지 않는다. */
final class AdminAuthentication extends AbstractAuthenticationToken {

    private final AdminOperator operator;

    AdminAuthentication(AdminOperator operator) {
        super(AuthorityUtils.createAuthorityList(AdminAuthority.OPERATOR));
        this.operator = operator;
        setAuthenticated(true);
    }

    @Override
    public Object getCredentials() {
        return "";
    }

    @Override
    public AdminOperator getPrincipal() {
        return operator;
    }
}

package com.nsu.capstone.admin.auth;

import java.time.Clock;
import java.util.Collection;
import java.util.Map;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector;

/**
 * 운영자 키를 인증한다. 인증할 수 없는 값은 {@link BadOpaqueTokenException} → 401이다. 빈으로 등록하지 않고 관리자 체인 설정이 만든다.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class AdminKeyIntrospector implements OpaqueTokenIntrospector, OpaqueTokenAuthenticationConverter {

    private final AdminKeyRepository keys;
    private final Clock clock;

    @Override
    public OAuth2AuthenticatedPrincipal introspect(String token) {
        return AdminKeyDigest.digestOf(token)
                .flatMap(digest -> keys.findActive(digest, clock.instant()))
                .map(KeyPrincipal::new)
                .orElseThrow(() -> new BadOpaqueTokenException("관리자 키를 인증할 수 없다"));
    }

    @Override
    public Authentication convert(String token, OAuth2AuthenticatedPrincipal principal) {
        return new AdminAuthentication(((KeyPrincipal) principal).operator());
    }

    /** `introspect`가 찾은 운영자를 `convert`로 넘긴다. */
    private record KeyPrincipal(AdminOperator operator) implements OAuth2AuthenticatedPrincipal {

        @Override
        public Map<String, Object> getAttributes() {
            return Map.of();
        }

        @Override
        public Collection<? extends GrantedAuthority> getAuthorities() {
            return AuthorityUtils.createAuthorityList(AdminAuthority.OPERATOR);
        }

        @Override
        public String getName() {
            return operator.keyId().toString();
        }
    }
}

package com.nsu.capstone.identity.security;

import com.nsu.capstone.identity.signup.SignupIdentityNormalizer;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 시연 서버의 쓰기 허용 계정 판정. 이메일 인증으로 가입한 계정(비밀번호가 있는 계정)의 이메일이 설정 목록에 있어야 한다. OAuth로 가입한 계정은 이메일이
 * 같아도 아니다(ADR identity_verification/00 "공개 쓰기").
 */
@Component
@EnableConfigurationProperties(DemoWriteProperties.class)
public class DemoWriteAccess {

    private final JdbcClient jdbc;
    private final Set<String> allowedEmails;

    DemoWriteAccess(JdbcClient jdbc, DemoWriteProperties properties) {
        this.jdbc = jdbc;
        this.allowedEmails = Set.copyOf(properties.allowedEmails());
    }

    /** {@code userId}는 서명을 확인한 Access Token의 subject다. 디코더가 UUID만 받는다(JwtConfig). */
    public boolean allows(String userId) {
        return jdbc.sql("SELECT email FROM users WHERE id = :userId AND password_hash IS NOT NULL")
                .param("userId", UUID.fromString(userId))
                .query(String.class)
                .optional()
                .map(email -> allowedEmails.contains(SignupIdentityNormalizer.email(email)))
                .orElse(false);
    }
}

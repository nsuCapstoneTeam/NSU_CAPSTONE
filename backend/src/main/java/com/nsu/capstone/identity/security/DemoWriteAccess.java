package com.nsu.capstone.identity.security;

import com.nsu.capstone.identity.signup.SignupIdentityNormalizer;
import java.util.Set;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 시연 서버의 쓰기 허용 계정 판정. 이메일 인증으로 가입한 계정(비밀번호가 있는 계정)의 이메일이 설정 목록에 있어야 한다. OAuth로 가입한 계정은 이메일이
 * 같아도 아니다(ADR identity_verification/00 "공개 쓰기").
 */
@Component
@EnableConfigurationProperties(DemoWriteProperties.class)
public class DemoWriteAccess {

    private final Set<String> allowedEmails;

    DemoWriteAccess(DemoWriteProperties properties) {
        this.allowedEmails = Set.copyOf(properties.allowedEmails());
    }

    /** {@code passwordLoginEmail}은 비밀번호로 가입한 계정의 이메일이다. 소셜 가입 계정이면 null이다. */
    public boolean allows(String passwordLoginEmail) {
        return passwordLoginEmail != null && allowedEmails.contains(SignupIdentityNormalizer.email(passwordLoginEmail));
    }
}

package com.nsu.capstone.identity.security;

import com.nsu.capstone.identity.signup.SignupIdentityNormalizer;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.Email;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 시연 서버에서 쓰기를 할 수 있는 팀 계정의 이메일(ADR identity_verification/00 "공개 쓰기"). 비면 아무도 허용하지 않는다. 값이 틀리면 기동에 실패하고,
 * 실패 출력에는 몇 번째 값인지만 담는다.
 */
@ConfigurationProperties("app.demo-write")
public record DemoWriteProperties(List<String> allowedEmails) {

    public DemoWriteProperties {
        List<String> values = allowedEmails == null ? new ArrayList<>() : allowedEmails;
        Set<String> normalized = new LinkedHashSet<>();
        try (ValidatorFactory validation = Validation.buildDefaultValidatorFactory()) {
            for (int index = 0; index < values.size(); index++) {
                String email = SignupIdentityNormalizer.email(values.get(index));
                if (email.isEmpty()) {
                    continue;
                }
                if (!validation.getValidator().validate(new Address(email)).isEmpty()) {
                    throw new IllegalArgumentException(
                            "app.demo-write.allowed-emails의 " + (index + 1) + "번째 값이 이메일 형식이 아니다");
                }
                normalized.add(email);
            }
        }
        allowedEmails = List.copyOf(normalized);
    }

    /** 가입·로그인 요청과 같은 {@code @Email} 문법으로 본다. 가입할 수 없는 주소는 오타다. */
    private record Address(@Email String value) {}
}

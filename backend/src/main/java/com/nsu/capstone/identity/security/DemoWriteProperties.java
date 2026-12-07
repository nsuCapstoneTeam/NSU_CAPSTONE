package com.nsu.capstone.identity.security;

import com.nsu.capstone.identity.signup.SignupIdentityNormalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 시연 서버에서 쓰기를 할 수 있는 팀 계정의 이메일(ADR identity_verification/00 "공개 쓰기"). 비면 아무도 허용하지 않는다. 값이 틀리면 기동에 실패하고,
 * 실패 출력에는 몇 번째 값인지만 담는다.
 */
@ConfigurationProperties("app.demo-write")
public record DemoWriteProperties(List<String> allowedEmails) {

    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+");

    public DemoWriteProperties {
        List<String> values = allowedEmails == null ? new ArrayList<>() : allowedEmails;
        Set<String> normalized = new LinkedHashSet<>();
        for (int index = 0; index < values.size(); index++) {
            String email = SignupIdentityNormalizer.email(values.get(index));
            if (email.isEmpty()) {
                continue;
            }
            if (!EMAIL.matcher(email).matches()) {
                throw new IllegalArgumentException(
                        "app.demo-write.allowed-emails의 " + (index + 1) + "번째 값이 이메일 형식이 아니다");
            }
            normalized.add(email);
        }
        allowedEmails = List.copyOf(normalized);
    }
}

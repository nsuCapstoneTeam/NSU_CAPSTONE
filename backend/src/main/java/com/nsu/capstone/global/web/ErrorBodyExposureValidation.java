package com.nsu.capstone.global.web;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.autoconfigure.web.ErrorProperties;
import org.springframework.boot.autoconfigure.web.ErrorProperties.IncludeAttribute;
import org.springframework.boot.autoconfigure.web.WebProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

/**
 * Boot 오류 본문에 내부 정보를 싣는 설정(spring.web.error.include-*)이면 기동을 막는다(ADR authentication/03 Decision 3). 인증 전에 거절된
 * 익명 요청도 이 본문을 받으므로, 환경 변수 하나로 익명 응답에 스택 트레이스나 예외 메시지가 실리지 않게 한다.
 *
 * <p>아무도 이 bean을 주입받지 않으므로, 지연 초기화(spring.main.lazy-initialization=true)에서도 검사가 돌도록 즉시 만든다.
 */
@Lazy(false)
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(WebProperties.class)
@RequiredArgsConstructor
class ErrorBodyExposureValidation implements InitializingBean {

    private final WebProperties web;

    @Override
    public void afterPropertiesSet() {
        ErrorProperties error = web.getError();
        requireNever("include-stacktrace", error.getIncludeStacktrace());
        requireNever("include-message", error.getIncludeMessage());
        requireNever("include-binding-errors", error.getIncludeBindingErrors());
        if (error.isIncludeException()) {
            throw new IllegalStateException("spring.web.error.include-exception은 false여야 한다 (현재 true)");
        }
    }

    private static void requireNever(String name, IncludeAttribute actual) {
        if (actual != IncludeAttribute.NEVER) {
            throw new IllegalStateException("spring.web.error." + name + "는 never여야 한다 (현재 " + actual + ")");
        }
    }
}

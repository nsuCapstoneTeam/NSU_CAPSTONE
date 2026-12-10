package com.nsu.capstone.verification.identity;

import java.time.Clock;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/** {@link ArrivalTime} 인자에 서버 시계의 지금 시각을 넣는다. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class ArrivalTimeArgumentResolver implements HandlerMethodArgumentResolver {

    private final Clock clock;

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.hasParameterAnnotation(ArrivalTime.class);
    }

    @Override
    public Object resolveArgument(
            MethodParameter parameter,
            ModelAndViewContainer mavContainer,
            NativeWebRequest webRequest,
            WebDataBinderFactory binderFactory) {
        return clock.instant();
    }
}

package com.nsu.capstone.global.web;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** @MultipartEndpoint가 붙은 매핑의 메서드·경로. 목록을 손으로 적지 않고 시작할 때 매핑에서 모은다. */
@Component
@RequiredArgsConstructor
class MultipartEndpoints implements SmartInitializingSingleton {

    private final ObjectProvider<RequestMappingHandlerMapping> mappings;

    @Override
    public void afterSingletonsInstantiated() {}

    boolean accepts(HttpServletRequest request) {
        return false;
    }
}

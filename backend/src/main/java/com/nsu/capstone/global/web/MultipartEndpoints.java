package com.nsu.capstone.global.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** @MultipartEndpoint가 붙은 매핑의 메서드·경로. 목록을 손으로 적지 않고 시작할 때 매핑에서 모은다. */
@Component
@RequiredArgsConstructor
class MultipartEndpoints implements SmartInitializingSingleton {

    // 필터는 MVC 매핑보다 먼저 만들어지므로 매핑을 나중에 읽는다
    private final ObjectProvider<RequestMappingHandlerMapping> mappings;

    private volatile List<RequestMappingInfo> endpoints = List.of();

    @Override
    public void afterSingletonsInstantiated() {
        endpoints = mappings.orderedStream()
                .flatMap(mapping -> mapping.getHandlerMethods().entrySet().stream())
                .filter(entry -> entry.getValue().hasMethodAnnotation(MultipartEndpoint.class))
                .map(Map.Entry::getKey)
                .toList();
    }

    /** 요청의 메서드와 경로가 업로드 매핑과 같은가. 경로는 DispatcherServlet과 같은 PathPattern으로 대조한다. */
    boolean accepts(HttpServletRequest request) {
        RequestMethod method = RequestMethod.resolve(request.getMethod());
        PathContainer path = PathContainer.parsePath(
                request.getRequestURI().substring(request.getContextPath().length()));
        return endpoints.stream()
                .anyMatch(
                        endpoint -> endpoint.getMethodsCondition().getMethods().contains(method)
                                && endpoint.getPathPatternsCondition().getPatterns().stream()
                                        .anyMatch(pattern -> pattern.matches(path)));
    }
}

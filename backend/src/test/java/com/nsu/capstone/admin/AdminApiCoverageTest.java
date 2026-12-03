package com.nsu.capstone.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.admin.auth.AdminApi;
import com.nsu.capstone.admin.auth.AdminAuthority;
import java.lang.reflect.InvocationTargetException;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationContext;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** 관리자 핸들러가 늘 때 따라야 하는 구조(ADR admin_system/00 3번·7번). 목록은 실행 중인 매핑에서 만든다. */
class AdminApiCoverageTest extends AdminIntegrationTestBase {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    @Autowired
    private ApplicationContext context;

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void api_admin_아래의_핸들러는_모두_AdminApi_클래스에_있다() {
        assertThat(handlerMapping.getHandlerMethods().entrySet())
                .filteredOn(entry -> entry.getKey().getPatternValues().stream()
                        .anyMatch(pattern -> pattern.startsWith("/api/admin")))
                .isNotEmpty()
                .allSatisfy(entry -> assertThat(isAdminApi(entry.getValue()))
                        .as(entry.getValue().toString())
                        .isTrue());
    }

    @Test
    void AdminApi_핸들러의_경로는_모두_api_admin_v1로_시작한다() {
        assertThat(adminHandlers().keySet())
                .isNotEmpty()
                .allSatisfy(mapping -> assertThat(mapping.getPatternValues())
                        .isNotEmpty()
                        .allMatch(pattern -> pattern.startsWith("/api/admin/v1/")));
    }

    @Test
    void AdminApi의_PreAuthorize는_운영자_권한을_요구한다() {
        assertThat(AdminApi.class.getAnnotation(PreAuthorize.class).value())
                .isEqualTo("hasAuthority('" + AdminAuthority.OPERATOR + "')");
    }

    /** 관리자 체인의 URL 규칙이 빠져 사용자 인증이 핸들러에 닿아도 거절한다. */
    @Test
    void 모든_AdminApi_핸들러는_사용자_인증으로_부르면_거절된다() {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "HS256")
                .subject("artist")
                .build();
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList("ROLE_ARTIST")));

        assertThat(adminHandlers().values()).isNotEmpty().allSatisfy(handler -> {
            Object bean = context.getBean(handler.getBeanType());
            Object[] arguments = new Object[handler.getMethod().getParameterCount()];
            assertThatThrownBy(() -> handler.getMethod().invoke(bean, arguments))
                    .isInstanceOf(InvocationTargetException.class)
                    .hasCauseInstanceOf(AccessDeniedException.class);
        });
    }

    private Map<RequestMappingInfo, HandlerMethod> adminHandlers() {
        return handlerMapping.getHandlerMethods().entrySet().stream()
                .filter(entry -> isAdminApi(entry.getValue()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private static boolean isAdminApi(HandlerMethod handler) {
        return handler.getBeanType().isAnnotationPresent(AdminApi.class);
    }
}

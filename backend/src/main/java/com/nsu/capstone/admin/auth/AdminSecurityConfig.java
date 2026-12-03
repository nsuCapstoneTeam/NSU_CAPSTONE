package com.nsu.capstone.admin.auth;

import com.nsu.capstone.identity.config.JsonAccessDeniedHandler;
import com.nsu.capstone.identity.config.JsonAuthenticationEntryPoint;
import com.nsu.capstone.identity.support.UuidV7Generator;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.servlet.filter.OrderedFormContentFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.OpaqueTokenAuthenticationProvider;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AuthenticationEntryPointFailureHandler;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** 관리자 API의 보안 체인(ADR admin_system/00 4번). 사용자 체인 {@code securityFilterChain}은 바꾸지 않는다. */
@Configuration(proxyBeanMethods = false)
@PropertySource("classpath:config/admin.properties")
@RequiredArgsConstructor
@Slf4j
public class AdminSecurityConfig {

    private final AdminServerProperties server;

    /** 관리자 포트로 온 요청 전부. */
    @Bean
    @Order(1)
    SecurityFilterChain adminSecurityFilterChain(
            HttpSecurity http,
            AdminKeyRepository keys,
            Clock clock,
            JsonAuthenticationEntryPoint entryPoint,
            JsonAccessDeniedHandler deniedHandler,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver errors)
            throws Exception {
        AdminKeyIntrospector introspector = new AdminKeyIntrospector(keys, clock);
        // 인증 실패는 접속기록 표에 남기지 않고 로그 한 줄을 남긴다. 키 값은 적지 않는다. 요청 ID는 로그 형식이 붙인다
        AuthenticationEntryPoint unauthorized = (request, response, failure) -> {
            log.warn("관리자 API 인증에 실패했다");
            entryPoint.commence(request, response, failure);
        };
        http.securityMatcher(new AdminPortRequestMatcher(server))
                .authorizeHttpRequests(authorize -> authorize
                        // 컨테이너가 `sendError`한 요청의 `/error` 재전송은 원래 상태 코드를 그대로 돌려준다
                        .dispatcherTypeMatchers(DispatcherType.ERROR)
                        .permitAll()
                        .requestMatchers("/api/admin/**")
                        .hasAuthority(AdminAuthority.OPERATOR)
                        .anyRequest()
                        .denyAll())
                .csrf(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.requestCache(new NullRequestCache()))
                .exceptionHandling(exceptions ->
                        exceptions.authenticationEntryPoint(unauthorized).accessDeniedHandler(deniedHandler))
                .addFilterBefore(jsonOnlyFilter(), SecurityContextHolderFilter.class)
                .addFilterBefore(databaseFailureFilter(errors), BearerTokenAuthenticationFilter.class)
                .addFilterAt(bearerFilter(introspector, unauthorized), BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    /** `oauth2ResourceServer()` DSL은 `OAuth2ProtectedResourceMetadataFilter`를 인가보다 앞에 항상 더하고 끌 수 없어, 필터를 직접 등록한다. */
    private static BearerTokenAuthenticationFilter bearerFilter(
            AdminKeyIntrospector introspector, AuthenticationEntryPoint unauthorized) {
        OpaqueTokenAuthenticationProvider provider = new OpaqueTokenAuthenticationProvider(introspector);
        provider.setAuthenticationConverter(introspector);
        BearerTokenAuthenticationFilter filter = new BearerTokenAuthenticationFilter(new ProviderManager(provider));
        // 기본 BearerTokenResolver는 Authorization 헤더만 읽는다
        filter.setAuthenticationEntryPoint(unauthorized);
        filter.setAuthenticationFailureHandler(new AuthenticationEntryPointFailureHandler(unauthorized));
        return filter;
    }

    /**
     * 관리자 포트는 `Accept`를 보지 않고 JSON으로 답한다(계약 12 §1.4). `ErrorResponse`에는 대체 미디어 타입이 없어, `Accept`가 JSON을 받지 않으면
     * 오류 처리기가 본문을 쓰지 못해 상태 코드까지 500으로 바뀐다.
     */
    private static Filter jsonOnlyFilter() {
        return (request, response, chain) -> chain.doFilter(
                new HttpServletRequestWrapper((HttpServletRequest) request) {
                    @Override
                    public String getHeader(String name) {
                        return HttpHeaders.ACCEPT.equalsIgnoreCase(name)
                                ? MediaType.APPLICATION_JSON_VALUE
                                : super.getHeader(name);
                    }

                    @Override
                    public Enumeration<String> getHeaders(String name) {
                        return HttpHeaders.ACCEPT.equalsIgnoreCase(name)
                                ? Collections.enumeration(List.of(MediaType.APPLICATION_JSON_VALUE))
                                : super.getHeaders(name);
                    }
                },
                response);
    }

    /** 키 조회의 DB 오류는 보안 필터에서 나 `@RestControllerAdvice`에 닿지 않는다. 같은 500 본문이 되도록 넘긴다(계약 12 §1.4). */
    static Filter databaseFailureFilter(HandlerExceptionResolver errors) {
        return (request, response, chain) -> {
            try {
                chain.doFilter(request, response);
            } catch (DataAccessException e) {
                if (errors.resolveException((HttpServletRequest) request, (HttpServletResponse) response, null, e)
                        == null) {
                    throw e;
                }
            }
        };
    }

    /**
     * Boot의 `FormContentFilter`를 대신한다. 이 필터는 `PUT`·`PATCH`·`DELETE`의 폼 본문을 인증보다 먼저 읽어, 잘못 인코딩된 본문이 500이 된다.
     * 관리자 API는 폼을 받지 않으므로 관리자 포트에서는 건너뛴다(계약 12 §6). 공개 포트의 동작은 Boot 기본과 같다.
     */
    @Bean
    @ConditionalOnBooleanProperty(name = "spring.mvc.formcontent.filter.enabled", matchIfMissing = true)
    OrderedFormContentFilter formContentFilter() {
        RequestMatcher adminPort = new AdminPortRequestMatcher(server);
        return new OrderedFormContentFilter() {
            @Override
            protected boolean shouldNotFilter(HttpServletRequest request) {
                return adminPort.matches(request);
            }
        };
    }

    /** `@Component`로 두면 `@WebMvcTest` 슬라이스가 스캔해 깨진다. 설정 클래스의 `@Bean`으로만 등록한다. */
    @Bean
    WebMvcConfigurer adminAccessRecordConfigurer(
            AdminAccessRecordRepository records,
            PlatformTransactionManager transactionManager,
            UuidV7Generator ids,
            Clock clock) {
        // 바깥 트랜잭션이 있어도 접속기록은 따로 커밋한다. 공유 TransactionTemplate 빈(REQUIRED)은 쓰지 않는다
        TransactionTemplate own = new TransactionTemplate(transactionManager);
        own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        AdminAccessRecorder recorder = new AdminAccessRecorder(records, own, ids, clock);
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(recorder);
            }
        };
    }

    /** 공개 포트로 온 관리자 경로. Bearer 필터가 없어 키를 읽지 않고, 본문 없는 404만 돌려준다. */
    @Bean
    @Order(2)
    SecurityFilterChain adminPublicPortFilterChain(HttpSecurity http) throws Exception {
        http.securityMatcher(PathPatternRequestMatcher.pathPattern("/api/admin/**"))
                .authorizeHttpRequests(authorize -> authorize.anyRequest().denyAll())
                .exceptionHandling(exceptions ->
                        exceptions.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.NOT_FOUND)))
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        return http.build();
    }
}

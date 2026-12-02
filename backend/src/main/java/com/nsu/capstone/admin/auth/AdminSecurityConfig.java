package com.nsu.capstone.admin.auth;

import com.nsu.capstone.identity.config.JsonAccessDeniedHandler;
import com.nsu.capstone.identity.config.JsonAuthenticationEntryPoint;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

/** 관리자 API의 보안 체인(ADR admin_system/00 4번). 사용자 체인 {@code securityFilterChain}은 바꾸지 않는다. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AdminServerProperties.class)
@PropertySource("classpath:config/admin.properties")
@RequiredArgsConstructor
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
            JsonAccessDeniedHandler deniedHandler)
            throws Exception {
        AdminKeyIntrospector introspector = new AdminKeyIntrospector(keys, clock);
        http.securityMatcher(new AdminPortRequestMatcher(server))
                .authorizeHttpRequests(authorize -> authorize.anyRequest().denyAll())
                .csrf(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.requestCache(new NullRequestCache()))
                .exceptionHandling(exceptions ->
                        exceptions.authenticationEntryPoint(entryPoint).accessDeniedHandler(deniedHandler))
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(deniedHandler)
                        .opaqueToken(
                                opaque -> opaque.introspector(introspector).authenticationConverter(introspector)));
        return http.build();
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

package com.nsu.capstone.identity.config;

import com.nsu.capstone.identity.security.DemoWriteAccess;
import com.nsu.capstone.identity.security.DemoWriteFilter;
import com.nsu.capstone.identity.security.WithdrawnAccountFilter;
import com.nsu.capstone.identity.security.WithdrawnAccounts;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import tools.jackson.databind.ObjectMapper;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    // 컨테이너가 sendError·처리되지 않은 예외로 /error에 다시 보낸 요청(ERROR 디스패치)은 인증 없이 지나가게 한다. 클라이언트는 디스패치
    // 유형을 정할 수 없고, 직접 부른 /error는 REQUEST 디스패치라 계속 401이다. 가짜 요청(WebInvocationPrivilegeEvaluator)은
    // getDispatcherType()을 지원하지 않으므로 ERROR가 아닌 것으로 보고 나머지 규칙으로 판정한다(ADR authentication/03 Decision 1)
    private static final RequestMatcher ERROR_DISPATCH_ENDPOINT = request -> {
        try {
            return request.getDispatcherType() == DispatcherType.ERROR;
        } catch (UnsupportedOperationException e) {
            return false;
        }
    };

    private static final RequestMatcher LOGIN_ENDPOINT =
            PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/v1/auth/login");

    // Access Token이 만료된 뒤에도 부르는 경로라 공개한다. 본문의 Refresh Token이 자격 증명이다.
    // 기본 LogoutFilter가 아니라 인증 필터 뒤의 컨트롤러로 만든다(ADR authentication/00 Decision 4).
    // Authorization 헤더는 읽지 않는다. 만료된 Bearer가 붙어 401이 나면 로그아웃이 토큰을 지우지 못한다(07 §4·§5)
    private static final RequestMatcher TOKEN_ENDPOINTS = new OrRequestMatcher(
            PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/v1/auth/refresh"),
            PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/v1/auth/logout"));

    private static final RequestMatcher OAUTH_AUTHORIZATION_ENDPOINT =
            PathPatternRequestMatcher.pathPattern(HttpMethod.GET, "/api/v1/auth/oauth/authorization/{provider}");

    private static final RequestMatcher OAUTH_CALLBACK_ENDPOINT =
            PathPatternRequestMatcher.pathPattern(HttpMethod.GET, "/api/v1/auth/oauth/callback/{registrationId}");

    private static final RequestMatcher OAUTH_RESULT_ENDPOINT =
            PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/v1/auth/oauth/result");

    private static final RequestMatcher OAUTH_PUBLIC_ENDPOINTS =
            new OrRequestMatcher(OAUTH_AUTHORIZATION_ENDPOINT, OAUTH_CALLBACK_ENDPOINT, OAUTH_RESULT_ENDPOINT);

    // 외부 계정 연결의 Google OAuth 콜백(API 06 §4). Google이 로그인 없이 브라우저를 돌려보내는 공개 경로이고,
    // 컨트롤러는 값을 프론트 주소로 넘기기만 한다. 로그인용 콜백과 달리 이 경로는 저장·외부 호출을 하지 않는다
    private static final RequestMatcher EXTERNAL_ACCOUNT_CALLBACK_ENDPOINT =
            PathPatternRequestMatcher.pathPattern(HttpMethod.GET, "/api/v1/external-accounts/oauth/callback/youtube");

    // 역할 검사를 본문 파싱보다 먼저 한다. @PreAuthorize만 두면 깨진 JSON을 보낸 ARTIST가 403이 아니라 400을 받는다(05 §4 검사 순서)
    private static final RequestMatcher EVENT_PARTNER_PROFILE_ENDPOINT =
            PathPatternRequestMatcher.pathPattern("/api/v1/me/event-partner-profile");

    // 실명 본인확인 세 경로는 ARTIST 전용이다. 역할 검사를 경로 값 검사와 요청 제한보다 먼저 한다(08 §3 2번)
    private static final RequestMatcher IDENTITY_VERIFICATION_ENDPOINTS =
            PathPatternRequestMatcher.pathPattern("/api/v1/me/identity-verification/**");

    // 09 §4.1 검사 순서도 같다. 역할(403)이 본문 검증(400)보다 앞이어야 한다
    private static final RequestMatcher ARTIST_PROFILE_ENDPOINT =
            PathPatternRequestMatcher.pathPattern("/api/v1/me/artist-profile");

    // 11 §4 검사 순서도 같다. 역할(403)이 본문 검증(400)보다 앞이어야 한다
    private static final RequestMatcher ARTIST_SCHEDULE_ENDPOINTS = new OrRequestMatcher(
            PathPatternRequestMatcher.pathPattern("/api/v1/me/artist-schedules"),
            PathPatternRequestMatcher.pathPattern("/api/v1/me/artist-schedules/**"));

    /** 곡 API. 아티스트가 아닌 요청은 multipart 본문을 해석하기 전에 거절한다(ADR music_upload/04 §8) */
    private static final RequestMatcher MUSIC_ENDPOINTS = new OrRequestMatcher(
            PathPatternRequestMatcher.pathPattern("/api/v1/me/music"),
            PathPatternRequestMatcher.pathPattern("/api/v1/me/music/**"));

    // 13 §4 검사 순서도 같다. 역할(403)이 본문 해석(400)보다 앞이어야 한다
    private static final RequestMatcher AI_RECOMMENDATION_ENDPOINT =
            PathPatternRequestMatcher.pathPattern("/api/v1/me/ai-recommendation");

    // 18 §1. 관심 아티스트는 EVENT_PARTNER 전용이다. 역할(403)이 경로 값 검사(400)·요청 제한보다 앞이어야 한다
    private static final RequestMatcher SAVED_ARTIST_ENDPOINTS = new OrRequestMatcher(
            PathPatternRequestMatcher.pathPattern("/api/v1/me/saved-artists"),
            PathPatternRequestMatcher.pathPattern("/api/v1/me/saved-artists/**"));

    // 17 §4.4 검사 순서도 같다. 역할(403)이 본문 해석(400)과 경로 값 검사보다 앞이어야 한다
    private static final RequestMatcher PERFORMANCE_VIDEO_LINK_ENDPOINTS = new OrRequestMatcher(
            PathPatternRequestMatcher.pathPattern("/api/v1/me/performance-video-links"),
            PathPatternRequestMatcher.pathPattern("/api/v1/me/performance-video-links/**"));

    // 22 §1. 지원·내 섭외 건 목록은 ARTIST 전용, 섭외 요청·행사의 섭외 건 목록은 EVENT_PARTNER 전용이다. 취소·거절은 로그인한 누구나
    private static final RequestMatcher ARTIST_OFFER_ENDPOINTS = new OrRequestMatcher(
            PathPatternRequestMatcher.pathPattern("/api/v1/events/*/applications"),
            PathPatternRequestMatcher.pathPattern("/api/v1/me/offers"));

    private static final RequestMatcher EVENT_PARTNER_OFFER_ENDPOINTS =
            PathPatternRequestMatcher.pathPattern("/api/v1/events/*/offers");

    // 계약 21 §1. 증빙 확인 희망 항목은 ARTIST 전용이다. 역할(403)이 경로 값 검사(400)·요청 제한보다 앞이어야 한다
    private static final RequestMatcher EVIDENCE_VERIFICATION_WISH_ENDPOINTS = new OrRequestMatcher(
            PathPatternRequestMatcher.pathPattern("/api/v1/me/evidence-verification-wishes"),
            PathPatternRequestMatcher.pathPattern("/api/v1/me/evidence-verification-wishes/**"));

    // shortcut: API 문서 경로를 로그인 없이 연다, app.environment에 운영 환경 값이 생길 때 다시 본다(ADR api_documentation/01)
    // 배포는 SPRINGDOC_API_DOCS_ENABLED=false로 문서를 끄며, 이 값을 빠뜨리면 열린다
    private static final RequestMatcher API_DOCS_ENDPOINTS = new OrRequestMatcher(
            PathPatternRequestMatcher.pathPattern(HttpMethod.GET, "/v3/api-docs/**"),
            PathPatternRequestMatcher.pathPattern(HttpMethod.GET, "/scalar/**"));

    // 배포 환경의 헬스 체크(로드밸런서·컨테이너)는 토큰 없이 부른다. 정확한 경로의 GET만 연다.
    // 하위 경로(liveness·readiness·구성 요소)와 다른 actuator 주소는 배포 설계(NSU-150·152) 때 정한다
    private static final RequestMatcher HEALTH_ENDPOINT =
            PathPatternRequestMatcher.pathPattern(HttpMethod.GET, "/actuator/health");

    private static final RequestMatcher PRE_LOGIN_SIGNUP_ENDPOINTS = new OrRequestMatcher(
            PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/v1/auth/signup/artist/oauth/session"),
            PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/v1/auth/signup/artist/oauth"),
            signupEndpoints("artist"),
            signupEndpoints("event-partner"));

    // 시연 서버에서 허용 목록 밖 계정도 쓸 수 있는 경로(ADR identity_verification/00 "공개 쓰기"). 여기에 없는 쓰기는 모두 막는다.
    // 회원 탈퇴와 탈퇴 재인증은 어느 계정이든 자기 정보를 지울 수 있어야 해서 연다(ADR authentication/02 D3)
    private static final RequestMatcher DEMO_WRITE_OPEN_ENDPOINTS = new OrRequestMatcher(
            PRE_LOGIN_SIGNUP_ENDPOINTS,
            LOGIN_ENDPOINT,
            TOKEN_ENDPOINTS,
            OAUTH_RESULT_ENDPOINT,
            PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/v1/me/identity-verification/attempts"),
            PathPatternRequestMatcher.pathPattern(
                    HttpMethod.PUT, "/api/v1/me/identity-verification/attempts/{identityVerificationId}/completion"),
            PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/v1/instant-recommendations"),
            PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/v1/me/withdrawal"),
            PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/v1/me/withdrawal/phone-verification/send"));

    // 로그인 없이 부르는 경로. 탈퇴한 계정의 토큰이 붙어 와도 막지 않는다(ADR authentication/02 D3)
    private static final RequestMatcher PUBLIC_ENDPOINTS = new OrRequestMatcher(
            PRE_LOGIN_SIGNUP_ENDPOINTS,
            LOGIN_ENDPOINT,
            TOKEN_ENDPOINTS,
            OAUTH_PUBLIC_ENDPOINTS,
            EXTERNAL_ACCOUNT_CALLBACK_ENDPOINT,
            API_DOCS_ENDPOINTS,
            HEALTH_ENDPOINT);

    private static RequestMatcher signupEndpoints(String rolePath) {
        String basePath = "/api/v1/auth/signup/" + rolePath;
        return new OrRequestMatcher(
                PathPatternRequestMatcher.pathPattern(HttpMethod.POST, basePath),
                PathPatternRequestMatcher.pathPattern(HttpMethod.POST, basePath + "/session"),
                PathPatternRequestMatcher.pathPattern(HttpMethod.POST, basePath + "/session/email-verification/send"),
                PathPatternRequestMatcher.pathPattern(
                        HttpMethod.POST, basePath + "/session/email-verification/confirm"),
                PathPatternRequestMatcher.pathPattern(HttpMethod.POST, basePath + "/session/phone-verification/send"),
                PathPatternRequestMatcher.pathPattern(
                        HttpMethod.POST, basePath + "/session/phone-verification/confirm"),
                PathPatternRequestMatcher.pathPattern(HttpMethod.POST, basePath + "/session/adult-confirmation"));
    }

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            DemoWriteAccess demoWriteAccess,
            WithdrawnAccounts withdrawnAccounts,
            ObjectMapper objectMapper,
            JwtAuthenticationConverter jwtAuthenticationConverter,
            JsonAuthenticationEntryPoint authenticationEntryPoint,
            JsonAccessDeniedHandler accessDeniedHandler,
            ObjectProvider<OAuthSecurityConfigurer> oauthSecurityConfigurerProvider)
            throws Exception {
        http.authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(ERROR_DISPATCH_ENDPOINT)
                        .permitAll()
                        .requestMatchers(PUBLIC_ENDPOINTS)
                        .permitAll()
                        .requestMatchers(EVENT_PARTNER_PROFILE_ENDPOINT)
                        .hasRole("EVENT_PARTNER")
                        .requestMatchers(ARTIST_PROFILE_ENDPOINT)
                        .hasRole("ARTIST")
                        .requestMatchers(ARTIST_SCHEDULE_ENDPOINTS)
                        .hasRole("ARTIST")
                        .requestMatchers(IDENTITY_VERIFICATION_ENDPOINTS)
                        .hasRole("ARTIST")
                        .requestMatchers(MUSIC_ENDPOINTS)
                        .hasRole("ARTIST")
                        .requestMatchers(AI_RECOMMENDATION_ENDPOINT)
                        .hasRole("ARTIST")
                        .requestMatchers(SAVED_ARTIST_ENDPOINTS)
                        .hasRole("EVENT_PARTNER")
                        .requestMatchers(PERFORMANCE_VIDEO_LINK_ENDPOINTS)
                        .hasRole("ARTIST")
                        .requestMatchers(ARTIST_OFFER_ENDPOINTS)
                        .hasRole("ARTIST")
                        .requestMatchers(EVENT_PARTNER_OFFER_ENDPOINTS)
                        .hasRole("EVENT_PARTNER")
                        .requestMatchers(EVIDENCE_VERIFICATION_WISH_ENDPOINTS)
                        .hasRole("ARTIST")
                        .anyRequest()
                        .authenticated())
                // CSRF는 브라우저가 쿠키·세션 같은 자격 증명을 자동으로 붙일 때만 의미가 있다.
                // 이 서버는 Authorization 헤더의 Bearer 토큰으로만 인증한다.
                // 쿠키·세션·폼 로그인·HTTP Basic을 도입하면 다시 판단한다(ADR authentication/00).
                // 인가 검사보다 먼저 쓰기 요청에 응답하는 필터(요청 제한 등)를 추가할 때도 다시 판단한다.
                .csrf(AbstractHttpConfigurer::disable)
                // 세션이 없어 지울 것이 없다. CSRF를 끄면 기본 logout이 모든 메서드의 /logout을 302로 받는다(ADR Decision 4)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.requestCache(new NullRequestCache()))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .bearerTokenResolver(tokenEndpointIgnoringResolver())
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler)
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter)));

        http.addFilterAfter(
                new WithdrawnAccountFilter(withdrawnAccounts, PUBLIC_ENDPOINTS, authenticationEntryPoint, objectMapper),
                BearerTokenAuthenticationFilter.class);
        http.addFilterAfter(
                new DemoWriteFilter(demoWriteAccess, DEMO_WRITE_OPEN_ENDPOINTS, objectMapper),
                WithdrawnAccountFilter.class);

        OAuthSecurityConfigurer oauthSecurityConfigurer = oauthSecurityConfigurerProvider.getIfAvailable();
        if (oauthSecurityConfigurer != null) {
            oauthSecurityConfigurer.configure(http);
        }

        return http.build();
    }

    private static BearerTokenResolver tokenEndpointIgnoringResolver() {
        BearerTokenResolver defaultResolver = new DefaultBearerTokenResolver();
        return request -> TOKEN_ENDPOINTS.matches(request) ? null : defaultResolver.resolve(request);
    }

    @Bean
    AuthenticationManager authenticationManager(
            UserDetailsService userDetailsService, PasswordEncoder passwordEncoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);
        return new ProviderManager(provider);
    }

    @Bean
    JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter authoritiesConverter = new JwtGrantedAuthoritiesConverter();
        authoritiesConverter.setAuthoritiesClaimName("role");
        authoritiesConverter.setAuthorityPrefix("ROLE_");

        JwtAuthenticationConverter authenticationConverter = new JwtAuthenticationConverter();
        authenticationConverter.setJwtGrantedAuthoritiesConverter(authoritiesConverter);
        return authenticationConverter;
    }
}

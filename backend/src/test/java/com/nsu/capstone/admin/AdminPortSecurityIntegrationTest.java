package com.nsu.capstone.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.server.resource.web.OAuth2ProtectedResourceMetadataFilter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.WebInvocationPrivilegeEvaluator;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.logout.LogoutFilter;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.test.web.servlet.MvcResult;

/** 포트로 가르는 두 보안 체인(계약 12 §1.1·§1.3·§1.4, ADR admin_system/00 4·6번). */
class AdminPortSecurityIntegrationTest extends AdminIntegrationTestBase {

    private static final String SUMMARY = "/api/admin/v1/artists/0192f3a4-7b1c-7a00-9e2f-3b5c1d2e4f60";

    private static final Authentication ANONYMOUS = new AnonymousAuthenticationToken(
            "anonymous-key", "anonymous", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"));

    @Autowired
    private WebInvocationPrivilegeEvaluator privilegeEvaluator;

    @Test
    void 관리자_포트로_키_없이_부르면_401_AUTHENTICATION_REQUIRED다() throws Exception {
        mockMvc.perform(get(SUMMARY).with(adminPort()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    /** 권한 평가용 가짜 요청에는 소켓이 없다. 매처가 예외를 내면 모든 경로의 권한 평가가 깨진다. */
    @Test
    void 소켓_없는_가짜_요청의_권한_평가가_예외_없이_관리자_경로를_거절한다() {
        assertThat(privilegeEvaluator.isAllowed(null, SUMMARY, "GET", ANONYMOUS))
                .isFalse();
    }

    @Autowired
    private FilterChainProxy filterChainProxy;

    @Autowired
    @Qualifier("adminSecurityFilterChain")
    private SecurityFilterChain adminChain;

    @Autowired
    @Qualifier("adminPublicPortFilterChain")
    private SecurityFilterChain publicPortChain;

    @Autowired
    @Qualifier("securityFilterChain")
    private SecurityFilterChain userChain;

    @Test
    void 체인은_관리자_공개_포트_차단_사용자_순서다() {
        assertThat(filterChainProxy.getFilterChains()).containsExactly(adminChain, publicPortChain, userChain);
    }

    @Test
    void 관리자_체인은_Bearer만_받고_CSRF_로그아웃_폼_Basic_필터가_없다() {
        assertThat(filterTypes(adminChain))
                .contains(BearerTokenAuthenticationFilter.class)
                .doesNotContain(
                        OAuth2ProtectedResourceMetadataFilter.class,
                        CsrfFilter.class,
                        LogoutFilter.class,
                        UsernamePasswordAuthenticationFilter.class,
                        BasicAuthenticationFilter.class);
        assertThat(filterTypes(publicPortChain)).doesNotContain(BearerTokenAuthenticationFilter.class);
    }

    /** `oauth2ResourceServer()` DSL이 더하는 메타데이터 필터는 인가보다 앞에서 키 없이 응답한다(계약 12 §1.1). */
    @Test
    void 관리자_포트의_보호_자원_메타데이터_경로는_키_없이_401이고_유효한_키로_403이다() throws Exception {
        AdminTestKey key = issueKeyTo("octocat");
        String path = "/.well-known/oauth-protected-resource";

        mockMvc.perform(get(path).with(adminPort())).andExpect(status().isUnauthorized());
        adminGet(key, path).andExpect(status().isForbidden());
    }

    private static List<Class<?>> filterTypes(SecurityFilterChain chain) {
        return chain.getFilters().stream().<Class<?>>map(Object::getClass).toList();
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "X-Forwarded-Port | 18081",
                "X-Forwarded-Host | localhost:18081",
                "Forwarded        | host=localhost:18081"
            })
    void 전달_헤더로_관리자_포트를_흉내_내도_404다(String header, String value) throws Exception {
        AdminTestKey key = issueKeyTo("octocat");

        mockMvc.perform(get(SUMMARY)
                        .header(HttpHeaders.AUTHORIZATION, key.bearer())
                        .header(header, value))
                .andExpect(status().isNotFound())
                .andExpect(content().string(""));
    }

    @Test
    void 사용자_JWT는_역할과_상관없이_관리자_포트에서_401이다() throws Exception {
        for (User user : List.of(partner, newUser(UserRole.ARTIST, "artist@example.com"))) {
            mockMvc.perform(get(SUMMARY).with(adminPort()).header(HttpHeaders.AUTHORIZATION, bearer(user)))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/me/event-partner-profile", "/api/v1/me/events"})
    void 관리자_키는_인증이_필요한_사용자_API에서_401이다(String path) throws Exception {
        AdminTestKey key = issueKeyTo("octocat");

        mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, key.bearer()))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/evidence-events", "/external-account-events"})
    void 공개_포트의_세_경로는_누가_불러도_본문_없는_404이고_접속기록이_없다(String suffix) throws Exception {
        AdminTestKey key = issueKeyTo("octocat");

        mockMvc.perform(get(SUMMARY + suffix))
                .andExpect(status().isNotFound())
                .andExpect(content().string(""));
        for (String authorization : List.of(key.bearer(), bearer(partner))) {
            mockMvc.perform(get(SUMMARY + suffix).header(HttpHeaders.AUTHORIZATION, authorization))
                    .andExpect(status().isNotFound())
                    .andExpect(content().string(""));
        }

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM admin_access_records", Long.class))
                .isZero();
    }

    /** 검사 순서에서 키 인증이 경로, 메서드, 경로 변수보다 앞이다(계약 12 §1.4). */
    @ParameterizedTest
    @CsvSource({
        "GET, /api/admin/v1/unknown",
        "POST, /api/admin/v1/artists/0192f3a4-7b1c-7a00-9e2f-3b5c1d2e4f60",
        "GET, /api/admin/v1/artists/1-2-3-4-5"
    })
    void 키_없는_요청은_없는_경로와_메서드와_틀린_ID에서도_401이다(String method, String path) throws Exception {
        mockMvc.perform(request(HttpMethod.valueOf(method), path).with(adminPort()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Basic b2N0b2NhdDpzZWNyZXQ=",
                "Bearer ",
                "Bearer",
                "nsuadm_without_scheme",
                "Bearer without-prefix-0123456789012345678901234567890",
                "Bearer nsuadm_012345678901234567890123456789012345678901"
            })
    void Bearer_키가_아닌_Authorization_값은_401이다(String authorization) throws Exception {
        mockMvc.perform(get(SUMMARY).with(adminPort()).header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    @Test
    void 쿼리나_폼으로_보낸_유효한_키는_401이다() throws Exception {
        AdminTestKey key = issueKeyTo("octocat");

        mockMvc.perform(get(SUMMARY).queryParam("access_token", key.value()).with(adminPort()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post(SUMMARY)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("access_token", key.value())
                        .with(adminPort()))
                .andExpect(status().isUnauthorized());
    }

    /** 키가 있든 없든 관리자 요청은 세션을 만들지 않고 쿠키를 주지 않는다. */
    @Test
    void 관리자_요청_뒤에_HttpSession과_Set_Cookie가_없다() throws Exception {
        AdminTestKey key = issueKeyTo("octocat");

        for (String authorization : List.of(key.bearer(), "Bearer nsuadm_unknown")) {
            MvcResult result = mockMvc.perform(
                            get(SUMMARY).with(adminPort()).header(HttpHeaders.AUTHORIZATION, authorization))
                    .andReturn();

            assertThat(result.getRequest().getSession(false)).isNull();
            assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
            assertThat(result.getResponse().getCookies()).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/api/v1/users/me",
                "/api/v1/artists/0192f3a4-7b1c-7a00-9e2f-3b5c1d2e4f60/trust-profile",
                "/actuator/health",
                "/v3/api-docs"
            })
    void 관리자_포트의_관리자_경로_밖은_키가_있으면_403이고_없으면_401이다(String path) throws Exception {
        AdminTestKey key = issueKeyTo("octocat");

        mockMvc.perform(get(path).with(adminPort()).header(HttpHeaders.AUTHORIZATION, key.bearer()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(path).with(adminPort())).andExpect(status().isUnauthorized());
    }
}

package com.nsu.capstone.identity.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.http.MediaType.MULTIPART_FORM_DATA;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** 시연 서버의 공개 쓰기 차단(00 §8, ADR identity_verification/00 "공개 쓰기"). 다른 시험과 달리 실제 계정 판정을 쓴다. */
@TestPropertySource(
        properties = {
            "nsu.test.demo-write.real-decision=true",
            "app.demo-write.allowed-emails= Team+Demo-01@Example.com ,team+demo-02@example.com"
        })
class DemoWriteBlockIntegrationTest extends EventIntegrationTestBase {

    private static final String BLOCKED = "DEMO_WRITE_NOT_ALLOWED";

    /** 허용 목록 밖 계정도 쓸 수 있는 경로의 전부. 늘리려면 ADR identity_verification/00 "공개 쓰기"를 먼저 고친다. */
    private static final Set<String> OPEN_TO_EVERY_ACCOUNT = Set.of(
            "POST /api/v1/auth/signup/artist",
            "POST /api/v1/auth/signup/artist/session",
            "POST /api/v1/auth/signup/artist/session/email-verification/send",
            "POST /api/v1/auth/signup/artist/session/email-verification/confirm",
            "POST /api/v1/auth/signup/artist/session/phone-verification/send",
            "POST /api/v1/auth/signup/artist/session/phone-verification/confirm",
            "POST /api/v1/auth/signup/artist/session/adult-confirmation",
            "POST /api/v1/auth/signup/artist/oauth",
            "POST /api/v1/auth/signup/artist/oauth/session",
            "POST /api/v1/auth/signup/event-partner",
            "POST /api/v1/auth/signup/event-partner/session",
            "POST /api/v1/auth/signup/event-partner/session/email-verification/send",
            "POST /api/v1/auth/signup/event-partner/session/email-verification/confirm",
            "POST /api/v1/auth/signup/event-partner/session/phone-verification/send",
            "POST /api/v1/auth/signup/event-partner/session/phone-verification/confirm",
            "POST /api/v1/auth/signup/event-partner/session/adult-confirmation",
            "POST /api/v1/auth/login",
            "POST /api/v1/auth/refresh",
            "POST /api/v1/auth/logout",
            "POST /api/v1/auth/oauth/result",
            "POST /api/v1/me/identity-verification/attempts",
            "PUT /api/v1/me/identity-verification/attempts/{identityVerificationId}/completion",
            "POST /api/v1/instant-recommendations",
            "POST /api/v1/me/withdrawal",
            "POST /api/v1/me/withdrawal/phone-verification/send");

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    // 본인확인 시작은 허용 경로라 시도 행이 남는다
    @AfterEach
    void deleteIdentityVerificationAttempts() {
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
    }

    @Test
    void 허용_목록_밖_계정은_허용_경로를_뺀_모든_쓰기가_403이다() throws Exception {
        assertThat(writeMappings()).contains("POST /api/v1/events").containsAll(OPEN_TO_EVERY_ACCOUNT);

        for (User outsider : List.of(partner, newUser(UserRole.ARTIST, "outsider-artist@example.com"))) {
            for (String mapping : writeMappings()) {
                MockHttpServletResponse response = send(mapping, bearer(outsider));
                if (OPEN_TO_EVERY_ACCOUNT.contains(mapping)) {
                    assertThat(response.getContentAsString()).as(mapping).doesNotContain(BLOCKED);
                } else {
                    assertThat(response.getStatus()).as(mapping).isEqualTo(403);
                    assertThat(objectMapper
                                    .readTree(response.getContentAsString())
                                    .path("code")
                                    .asString())
                            .as(mapping)
                            .isEqualTo(BLOCKED);
                }
            }
        }
    }

    @Test
    void 토큰_없이_401이_아닌_쓰기는_허용_경로뿐이다() throws Exception {
        for (String mapping : writeMappings()) {
            if (send(mapping, null).getStatus() != 401) {
                assertThat(OPEN_TO_EVERY_ACCOUNT).contains(mapping);
            }
        }
    }

    @Test
    void 허용_목록_계정은_어느_쓰기에서도_막히지_않는다() throws Exception {
        User listed = newUser(UserRole.EVENT_PARTNER, "team+demo-01@example.com");

        for (String mapping : writeMappings()) {
            assertThat(send(mapping, bearer(listed)).getContentAsString())
                    .as(mapping)
                    .doesNotContain(BLOCKED);
        }
    }

    @Test
    void 메서드를_지정하지_않은_앱_매핑은_없다() {
        // 그런 매핑은 GET으로도 닿는다. GET은 막지 않으므로 상태를 바꾸는 코드가 차단을 지난다
        assertThat(handlerMapping.getHandlerMethods().entrySet())
                .filteredOn(entry -> entry.getValue().getBeanType().getName().startsWith("com.nsu.capstone."))
                .isNotEmpty()
                .allSatisfy(
                        entry -> assertThat(entry.getKey().getMethodsCondition().getMethods())
                                .as(entry.getValue().toString())
                                .isNotEmpty());
    }

    @Test
    void 설정의_대소문자와_공백이_달라도_허용_목록_계정은_행사를_등록한다() throws Exception {
        register(newUser(UserRole.EVENT_PARTNER, "team+demo-01@example.com"), validBody())
                .andExpect(status().isCreated());
    }

    @Test
    void 관리자_API에는_쓰기_매핑이_없다() {
        // 관리자 체인(별도 포트)에는 이 필터가 없다. 관리자 쓰기를 만들면 시연 서버의 차단을 함께 정한다
        assertThat(writeMappings()).noneMatch(mapping -> mapping.contains(" /api/admin"));
    }

    @Test
    void 허용_목록과_이메일이_같아도_비밀번호가_없는_OAuth_가입_계정은_막힌다() throws Exception {
        User oauth = userRepository.saveAndFlush(
                User.createArtist(uuidV7Generator.generate(), "team+demo-02@example.com", null, "01011112222"));

        expectBlocked(post("/api/v1/me/artist-schedules").header("Authorization", bearer(oauth)));
    }

    @Test
    void 없는_계정의_토큰은_이_검사_전에_401이다() throws Exception {
        String token = jwtAccessTokenService
                .issue(UUID.randomUUID(), UserRole.EVENT_PARTNER)
                .value();

        mockMvc.perform(post("/api/v1/events").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    @Test
    void 역할_검사와_본문_해석보다_먼저_막는다() throws Exception {
        expectBlocked(post("/api/v1/me/artist-schedules").header("Authorization", bearer(partner)));
        expectBlocked(post("/api/v1/events")
                .header("Authorization", bearer(partner))
                .contentType(APPLICATION_JSON)
                .content("{"));
    }

    @Test
    void 본문_크기_413과_업로드_밖_multipart_415와_401은_이_검사보다_먼저다() throws Exception {
        mockMvc.perform(post("/api/v1/events")
                        .header("Authorization", bearer(partner))
                        .contentType(APPLICATION_JSON)
                        .content(new byte[65_537]))
                .andExpect(status().isContentTooLarge());
        mockMvc.perform(post("/api/v1/events")
                        .header("Authorization", bearer(partner))
                        .contentType(MULTIPART_FORM_DATA))
                .andExpect(status().isUnsupportedMediaType());
        mockMvc.perform(post("/api/v1/events")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/events").header("Authorization", "Bearer not-a-token"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 허용_목록_밖_계정은_프로필_이미지를_올리거나_지우지_못한다() throws Exception {
        String artist = bearer(newUser(UserRole.ARTIST, "outsider-artist@example.com"));

        mockMvc.perform(multipart(HttpMethod.PUT, "/api/v1/me/profile-image")
                        .file(new MockMultipartFile("image", new byte[] {1}))
                        .header("Authorization", artist))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(BLOCKED));
        expectBlocked(delete("/api/v1/me/profile-image").header("Authorization", artist));
    }

    @Test
    void 조회는_막지_않는다() throws Exception {
        mockMvc.perform(get("/api/v1/me/events").header("Authorization", bearer(partner)))
                .andExpect(status().isOk());
    }

    private void expectBlocked(MockHttpServletRequestBuilder builder) throws Exception {
        mockMvc.perform(builder)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(BLOCKED));
    }

    /** 실행 중인 앱의 매핑에서 만든 {@code 메서드 경로} 목록. 메서드를 지정하지 않은 매핑은 모든 쓰기 메서드로 센다. */
    private Set<String> writeMappings() {
        Set<String> mappings = new LinkedHashSet<>();
        handlerMapping.getHandlerMethods().forEach((info, handler) -> {
            if (!handler.getBeanType().getName().startsWith("com.nsu.capstone.")) {
                return;
            }
            Set<RequestMethod> declared = info.getMethodsCondition().getMethods();
            for (RequestMethod method :
                    List.of(RequestMethod.POST, RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE)) {
                if (declared.isEmpty() || declared.contains(method)) {
                    info.getPatternValues().forEach(pattern -> mappings.add(method + " " + pattern));
                }
            }
        });
        return mappings;
    }

    private MockHttpServletResponse send(String mapping, String authorization) throws Exception {
        String[] parts = mapping.split(" ");
        MockHttpServletRequestBuilder builder = request(
                HttpMethod.valueOf(parts[0]),
                parts[1].replaceAll("\\{[^}]+}", UUID.randomUUID().toString()));
        if (authorization != null) {
            builder.header("Authorization", authorization);
        }
        return mockMvc.perform(builder).andReturn().getResponse();
    }
}

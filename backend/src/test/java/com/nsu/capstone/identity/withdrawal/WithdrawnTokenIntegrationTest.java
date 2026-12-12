package com.nsu.capstone.identity.withdrawal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** 탈퇴 커밋 뒤의 Access Token은 인증이 필요한 모든 요청에서 401이다(ADR authentication/02 D3). */
class WithdrawnTokenIntegrationTest extends AccountWithdrawalIntegrationTestBase {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    @Test
    void 탈퇴한_계정의_토큰은_인증이_필요한_모든_요청에서_401이다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        String artistToken = bearer(artist);
        String partnerToken = bearer(partner);
        withdraw(artist.getId());
        withdraw(partner.getId());
        List<String> notRejected = new ArrayList<>();
        int checked = 0;

        for (RequestMappingInfo mapping : mappings.getHandlerMethods().keySet()) {
            for (String pattern : mapping.getPathPatternsCondition().getPatternValues()) {
                // 로그인 전 경로와 외부 서비스의 콜백은 공개다. 운영자 API는 다른 인증을 쓴다
                if (!pattern.startsWith("/api/v1/")
                        || pattern.startsWith("/api/v1/auth/")
                        || pattern.startsWith("/api/v1/external-accounts/oauth/callback/")) {
                    continue;
                }
                String path = pattern.replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
                for (RequestMethod method : mapping.getMethodsCondition().getMethods()) {
                    for (String token : List.of(artistToken, partnerToken)) {
                        int actual = mockMvc.perform(request(HttpMethod.valueOf(method.name()), path)
                                        .header("Authorization", token))
                                .andReturn()
                                .getResponse()
                                .getStatus();
                        checked++;
                        if (actual != 401) {
                            notRejected.add(method + " " + pattern + " → " + actual);
                        }
                    }
                }
            }
        }

        assertThat(checked).as("확인한 요청 수").isGreaterThan(40);
        assertThat(notRejected).isEmpty();
    }

    @Test
    void 응답은_토큰이_없을_때와_같은_401_본문이다() throws Exception {
        String token = bearer(partner);
        withdraw(partner.getId());

        mockMvc.perform(get("/api/v1/me/events").header("Authorization", token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    @Test
    void 계정_행이_없는_토큰도_401이다() throws Exception {
        String token = "Bearer "
                + jwtAccessTokenService
                        .issue(UUID.randomUUID(), UserRole.EVENT_PARTNER)
                        .value();

        mockMvc.perform(get("/api/v1/me/events").header("Authorization", token)).andExpect(status().isUnauthorized());
    }

    @Test
    void 정지한_계정의_읽기는_그대로다() throws Exception {
        changeStatus(partner, "SUSPENDED");

        mockMvc.perform(get("/api/v1/me/events").header("Authorization", bearer(partner)))
                .andExpect(status().isOk());
    }

    @Test
    void 공개_경로는_탈퇴한_계정의_토큰이_붙어도_기존대로_답한다() throws Exception {
        String token = bearer(partner);
        withdraw(partner.getId());

        mockMvc.perform(post("/api/v1/auth/login")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
    }
}

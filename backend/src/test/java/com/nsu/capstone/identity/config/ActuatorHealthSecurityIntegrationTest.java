package com.nsu.capstone.identity.config;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.EventIntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * NSU-147: 배포 환경의 헬스 체크는 토큰 없이 서버 상태만 본다. 상세 정보와 다른 actuator 주소는 계속 막는다.
 * Boot 기본값에서 probe 그룹 이름(groups)은 응답에 함께 나온다. 구성 요소(DB·Redis)와 details는 나오지 않아야 한다.
 */
class ActuatorHealthSecurityIntegrationTest extends EventIntegrationTestBase {

    private static final String HEALTH = "/actuator/health";

    @Test
    void 토큰이_없어도_health는_상태와_그룹_이름만_돌려준다() throws Exception {
        mockMvc.perform(get(HEALTH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.*", hasSize(2)))
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.groups", contains("liveness", "readiness")))
                .andExpect(jsonPath("$.components").doesNotExist())
                .andExpect(jsonPath("$.details").doesNotExist());
    }

    @Test
    void 로그인해도_health에_상세_정보가_없다() throws Exception {
        mockMvc.perform(get(HEALTH).header("Authorization", bearer(partner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.*", hasSize(2)))
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.groups", contains("liveness", "readiness")))
                .andExpect(jsonPath("$.components").doesNotExist())
                .andExpect(jsonPath("$.details").doesNotExist());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/actuator",
                "/actuator/info",
                "/actuator/loggers",
                "/actuator/health/db",
                "/actuator/health/liveness",
                "/actuator/health/readiness"
            })
    void health_밖의_actuator_경로는_토큰_없이_열리지_않는다(String path) throws Exception {
        mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
    }

    @Test
    void health의_GET_이외_메서드는_열려_있지_않다() throws Exception {
        mockMvc.perform(post(HEALTH)).andExpect(status().isUnauthorized());
        mockMvc.perform(head(HEALTH)).andExpect(status().isUnauthorized());
    }
}

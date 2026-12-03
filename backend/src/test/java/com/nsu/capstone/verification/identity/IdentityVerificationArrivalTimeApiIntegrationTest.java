package com.nsu.capstone.verification.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.global.requestlimit.UserRequestLimit;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.Advisor;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Role;
import org.springframework.security.authorization.method.AuthorizationInterceptorsOrder;

/** 계약 08 §10 "도착 시각" 행. 만료 판정에 쓰는 도착 시각은 요청 한도를 확인하기 전에 읽는다. */
@Import(IdentityVerificationArrivalTimeApiIntegrationTest.SlowLimitCheck.class)
class IdentityVerificationArrivalTimeApiIntegrationTest extends IdentityVerificationApiIntegrationTestBase {

    private static final Duration ATTEMPT_LIFETIME = Duration.ofMinutes(15);

    @AfterEach
    void stopDelaying() {
        SlowLimitCheck.DURING.set(() -> {});
    }

    @Test
    void 만료_전에_도착한_완료는_한도_확인_중에_만료_시각이_지나도_200이고_기록을_만든다() throws Exception {
        String id = startedId(artist);
        mock().script(IdentityVerificationId.parse(id), new ProviderOutcome.Verified(IdentitySource.SANDBOX, null));
        Instant expiresAt = NOW.plus(ATTEMPT_LIFETIME);
        clock.set(expiresAt.minusSeconds(1));
        SlowLimitCheck.DURING.set(() -> clock.set(expiresAt.plusSeconds(5)));

        complete(artist, id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isVerified").value(true));

        assertThat(clock.instant()).isEqualTo(expiresAt.plusSeconds(5));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM identity_verifications", Long.class))
                .isEqualTo(1);
    }

    @Test
    void 요청_파라미터로_보낸_도착_시각은_무시돼_만료된_시도의_완료는_409다() throws Exception {
        String id = startedId(artist);
        mock().script(IdentityVerificationId.parse(id), new ProviderOutcome.Verified(IdentitySource.SANDBOX, null));
        clock.set(NOW.plus(ATTEMPT_LIFETIME).plusSeconds(1));

        assertError(
                mockMvc.perform(put(BASE + "/attempts/" + id + "/completion")
                        .queryParam("arrivedAt", NOW.toString())
                        .header("Authorization", bearer(artist))),
                409,
                "IDENTITY_VERIFICATION_ATTEMPT_EXPIRED");
    }

    @Test
    void 완료의_API_문서_인자에는_도착_시각이_없다() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/v1/me/identity-verification/attempts/"
                                + "{identityVerificationId}/completion'].put.parameters[*].name")
                        .value(contains("identityVerificationId")));
    }

    /** 한도 확인(순서 201) 바로 뒤, 컨트롤러 본문 앞에서 시간이 흐르게 한다. 한도 확인이 오래 걸린 상황과 같다. */
    @TestConfiguration(proxyBeanMethods = false)
    static class SlowLimitCheck {

        static final AtomicReference<Runnable> DURING = new AtomicReference<>(() -> {});

        @Bean
        @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
        static Advisor delayAfterRequestLimitAdvisor() {
            MethodInterceptor delay = invocation -> {
                DURING.get().run();
                return invocation.proceed();
            };
            DefaultPointcutAdvisor advisor = new DefaultPointcutAdvisor(
                    AnnotationMatchingPointcut.forMethodAnnotation(UserRequestLimit.class), delay);
            advisor.setOrder(AuthorizationInterceptorsOrder.PRE_AUTHORIZE.getOrder() + 2);
            return advisor;
        }
    }
}

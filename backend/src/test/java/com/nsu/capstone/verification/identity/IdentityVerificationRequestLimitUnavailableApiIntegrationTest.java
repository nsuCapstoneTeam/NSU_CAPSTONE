package com.nsu.capstone.verification.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;

/**
 * 계약 08 §9, §10 "Redis를 멈추면" 행. 이 컨텍스트의 Redis 컨테이너를 멈추고(docker pause) 시작과 완료의 응답을 본다. 한도 원장이 장애를 기억하므로 끝나면
 * 컨텍스트를 버린다.
 */
@DirtiesContext
class IdentityVerificationRequestLimitUnavailableApiIntegrationTest extends IdentityVerificationApiIntegrationTestBase {

    @Autowired
    @Qualifier("redisContainer")
    GenericContainer<?> redisContainer;

    @Test
    void 시작과_완료는_503_RATE_LIMIT_UNAVAILABLE이고_Retry_After가_없으며_시도도_제공자_호출도_만들지_않는다() throws Exception {
        var docker = redisContainer.getDockerClient();
        docker.pauseContainerCmd(redisContainer.getContainerId()).exec();
        try {
            ResultActions started = start(artist);
            ResultActions completed = complete(artist, NO_SUCH_ATTEMPT);

            assertError(started, 503, "RATE_LIMIT_UNAVAILABLE");
            started.andExpect(header().doesNotExist("Retry-After"));
            assertError(completed, 503, "RATE_LIMIT_UNAVAILABLE");
            completed.andExpect(header().doesNotExist("Retry-After"));
            assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM identity_verification_attempts", Long.class))
                    .isZero();
            assertThat(lookupsInThisTest()).isZero();
        } finally {
            docker.unpauseContainerCmd(redisContainer.getContainerId()).exec();
        }
    }
}

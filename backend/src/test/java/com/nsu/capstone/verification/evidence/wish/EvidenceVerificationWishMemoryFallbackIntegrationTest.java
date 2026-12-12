package com.nsu.capstone.verification.evidence.wish;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.GenericContainer;

/**
 * 요청 한도의 Redis 장애 동작(계약 21 §5, §10 "요청 한도"). Redis를 멈추면(docker pause) 서버 메모리로 센다. 서버 수가 2면 서버마다 연달아 5건, 간격 60초다.
 * 한도 원장이 장애를 기억하므로 끝나면 컨텍스트를 버린다.
 */
@DirtiesContext
@TestPropertySource(
        properties = {
            "user-request-limit.server-count=2",
            "user-request-limit.budgets.evidence-verification-wish.capacity=10",
            "user-request-limit.budgets.evidence-verification-wish.refill-every=PT30S"
        })
class EvidenceVerificationWishMemoryFallbackIntegrationTest extends EvidenceVerificationWishIntegrationTestBase {

    @Autowired
    @Qualifier("redisContainer")
    GenericContainer<?> redisContainer;

    @Test
    void Redis를_쓸_수_없고_서버_수가_2면_6번째_요청이_429이고_Retry_After가_30을_넘는다() throws Exception {
        var docker = redisContainer.getDockerClient();
        docker.pauseContainerCmd(redisContainer.getContainerId()).exec();
        try {
            for (int i = 0; i < 5; i++) {
                save(artist, "BUSINESS_REGISTRATION").andExpect(status().isNoContent());
            }

            String retryAfter = save(artist, "BUSINESS_REGISTRATION")
                    .andExpect(status().isTooManyRequests())
                    .andReturn()
                    .getResponse()
                    .getHeader("Retry-After");
            assertThat(Integer.parseInt(retryAfter)).isGreaterThan(30);
        } finally {
            docker.unpauseContainerCmd(redisContainer.getContainerId()).exec();
        }
    }
}

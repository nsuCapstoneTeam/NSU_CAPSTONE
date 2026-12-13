package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** 배포가 1시간보다 잦아도 정리가 밀리지 않도록, 첫 실행은 간격이 아니라 따로 정한 첫 지연 뒤에 돈다(ADR external_links/01 15번). */
// 짧은 첫 지연으로 도는 정리 작업이 뒤 테스트의 기록 표를 건드리지 않게 컨텍스트를 닫는다
@DirtiesContext
class PerformanceVideoLinkRecordSweeperFirstRunIntegrationTest extends PerformanceVideoLinkIntegrationTestBase {

    @DynamicPropertySource
    static void longIntervalShortInitialDelay(DynamicPropertyRegistry registry) {
        registry.add("performance-video-link.record-sweep-interval", () -> "PT1H");
        registry.add("performance-video-link.record-sweep-initial-delay", () -> "PT2S");
    }

    @MockitoSpyBean
    private PerformanceVideoLinkRepository repository;

    @Test
    void 첫_실행은_간격이_아니라_첫_지연_뒤에_돈다() {
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> verify(repository, atLeastOnce()).deleteExpiredRecords());
        assertThat(repository).isNotNull();
    }
}

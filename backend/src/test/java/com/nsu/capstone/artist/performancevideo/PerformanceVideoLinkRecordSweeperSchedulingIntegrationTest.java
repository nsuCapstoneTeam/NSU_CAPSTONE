package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doAnswer;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** 정리 작업이 오래 걸려도(잠금을 3초 기다리는 묶음이 이어져도) 다른 예약 작업은 밀리지 않는다. */
// 2초마다 도는 정리 작업이 뒤 테스트의 기록 표를 건드리지 않게 컨텍스트를 닫는다
@DirtiesContext
class PerformanceVideoLinkRecordSweeperSchedulingIntegrationTest extends PerformanceVideoLinkIntegrationTestBase {

    @DynamicPropertySource
    static void shortSweepInterval(DynamicPropertyRegistry registry) {
        registry.add("performance-video-link.record-sweep-interval", () -> "PT2S");
        registry.add("performance-video-link.record-sweep-initial-delay", () -> "PT2S");
    }

    @MockitoSpyBean
    private PerformanceVideoLinkRepository repository;

    @Autowired
    private OtherJob otherJob;

    @Test
    void 정리_작업이_막혀_있어도_다른_예약_작업은_돈다() throws Exception {
        CountDownLatch blocked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<String> sweepThread = new AtomicReference<>();
        doAnswer(invocation -> {
                    sweepThread.set(Thread.currentThread().getName());
                    blocked.countDown();
                    release.await(30, TimeUnit.SECONDS);
                    return new PerformanceVideoLinkRepository.ExpiredRecordsDeleted(0, 0);
                })
                .when(repository)
                .deleteExpiredRecords();
        try {
            assertThat(blocked.await(10, TimeUnit.SECONDS)).as("정리 작업이 돈다").isTrue();
            assertThat(sweepThread.get()).as("정리 작업 전용 스레드").startsWith("performance-video-link-sweep-");
            int before = otherJob.runs.get();

            await().atMost(Duration.ofSeconds(3))
                    .untilAsserted(() -> assertThat(otherJob.runs.get()).isGreaterThanOrEqualTo(before + 3));
        } finally {
            release.countDown();
        }
    }

    static class OtherJob {

        private final AtomicInteger runs = new AtomicInteger();

        @Scheduled(fixedDelay = 100)
        void run() {
            runs.incrementAndGet();
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class OtherJobConfig {

        @Bean
        OtherJob otherJob() {
            return new OtherJob();
        }
    }
}

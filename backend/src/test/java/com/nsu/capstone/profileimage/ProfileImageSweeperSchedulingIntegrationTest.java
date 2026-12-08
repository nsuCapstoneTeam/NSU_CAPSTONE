package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doAnswer;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** 저장소가 느려 정리 작업이 오래 걸려도 다른 예약 작업(곡 등록 등)은 밀리지 않는다. */
// 2초마다 도는 정리 작업이 뒤 테스트의 삭제 대기열을 건드리지 않게 컨텍스트를 닫는다
@DirtiesContext
class ProfileImageSweeperSchedulingIntegrationTest extends ProfileImageIntegrationTestBase {

    /** 저장소 기반 클래스는 예약 실행을 사실상 끄므로, 같은 LocalStack에 간격만 짧게 해서 붙는다. */
    @DynamicPropertySource
    static void storageWithShortSweepInterval(DynamicPropertyRegistry registry) {
        var localStack = ProfileImageStorageIntegrationTestBase.LOCALSTACK;
        registry.add("profile-image.storage.enabled", () -> "true");
        registry.add("profile-image.storage.bucket", () -> ProfileImageStorageIntegrationTestBase.BUCKET);
        registry.add("profile-image.storage.region", localStack::getRegion);
        registry.add(
                "profile-image.storage.endpoint", () -> localStack.getEndpoint().toString());
        registry.add("profile-image.sweep-interval", () -> "PT2S");
    }

    @MockitoSpyBean
    private ProfileImageTable table;

    @Autowired
    private OtherJob otherJob;

    @Test
    void 정리_작업이_막혀_있어도_다른_예약_작업은_돈다() throws Exception {
        CountDownLatch blocked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
                    blocked.countDown();
                    release.await(30, TimeUnit.SECONDS);
                    return List.of();
                })
                .when(table)
                .claimDue();
        try {
            assertThat(blocked.await(10, TimeUnit.SECONDS)).as("정리 작업이 돈다").isTrue();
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

package com.nsu.capstone.recommendation.result;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 생성 횟수 제한의 설정값(02 §5.2). */
@ConfigurationProperties("recommendation.quota")
record GenerationQuotaProperties(Duration eventInterval, int dailyLimit) {

    GenerationQuotaProperties {
        if (eventInterval == null || !eventInterval.isPositive()) {
            throw new IllegalArgumentException("recommendation.quota.event-interval은 0보다 커야 한다: " + eventInterval);
        }
        if (dailyLimit < 1) {
            throw new IllegalArgumentException("recommendation.quota.daily-limit은 1 이상이어야 한다: " + dailyLimit);
        }
    }
}

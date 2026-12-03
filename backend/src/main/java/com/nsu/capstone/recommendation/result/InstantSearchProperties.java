package com.nsu.capstone.recommendation.result;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** 검색창 즉시 추천의 설정값(02 §8.4). */
@ConfigurationProperties("recommendation.instant")
record InstantSearchProperties(int maxConcurrent) {

    InstantSearchProperties {
        if (maxConcurrent < 1) {
            throw new IllegalArgumentException("recommendation.instant.max-concurrent는 1 이상이어야 한다: " + maxConcurrent);
        }
    }
}

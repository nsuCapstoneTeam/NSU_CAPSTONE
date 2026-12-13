package com.nsu.capstone.recommendation.result;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** 검색창 즉시 추천의 설정값(02 §8.4). playbackTokenSecret은 재생 표의 서명 키(Base64)이고 빈 값은 "없음"이다. */
@ConfigurationProperties("recommendation.instant")
record InstantSearchProperties(
        int maxConcurrent, @DefaultValue("") String playbackTokenSecret) {

    InstantSearchProperties {
        if (maxConcurrent < 1) {
            throw new IllegalArgumentException("recommendation.instant.max-concurrent는 1 이상이어야 한다: " + maxConcurrent);
        }
    }

    @Override
    public String toString() {
        return "InstantSearchProperties[maxConcurrent=" + maxConcurrent + ", playbackTokenSecret="
                + (playbackTokenSecret.isEmpty() ? "없음" : "설정됨") + "]";
    }
}

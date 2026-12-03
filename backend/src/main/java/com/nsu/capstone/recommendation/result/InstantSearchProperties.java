package com.nsu.capstone.recommendation.result;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** 검색창 즉시 추천의 설정값(02 §8.4). */
@ConfigurationProperties("recommendation.instant")
record InstantSearchProperties(int maxConcurrent) {}

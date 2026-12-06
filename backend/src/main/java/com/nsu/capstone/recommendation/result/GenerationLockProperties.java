package com.nsu.capstone.recommendation.result;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 추천 생성 잠금의 설정값(02 §5.1, ADR recommendation_generation/02 D5). */
@ConfigurationProperties("recommendation.generation-lock")
record GenerationLockProperties(Duration ttl) {}

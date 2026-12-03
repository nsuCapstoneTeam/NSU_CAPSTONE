package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Duration;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 추천 생성의 사용자 잠금(02 §5.1, ADR recommendation_generation/02). recommendation-lock:* 키를 읽고 쓰는 유일한 곳. */
class GenerationLocks {

    private static final String KEY_PREFIX = "recommendation-lock:EVENT_GENERATION:";

    private final StringRedisTemplate redis;
    private final Duration ttl;

    GenerationLocks(StringRedisTemplate redis, GenerationLockProperties lock, AiSearchProperties ai) {
        this.redis = redis;
        this.ttl = lock.ttl();
    }

    GenerationLock acquire(UUID userId) {
        String key = KEY_PREFIX + userId;
        String token = UUID.randomUUID().toString();
        Boolean acquired = redis.opsForValue().setIfAbsent(key, token, ttl);
        if (!Boolean.TRUE.equals(acquired)) {
            throw new BusinessException(ErrorCode.RECOMMENDATION_IN_PROGRESS);
        }
        return new GenerationLock(redis, key, token);
    }
}

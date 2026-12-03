package com.nsu.capstone.recommendation.result;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 잡은 잠금 하나. 요청 스레드 하나만 쓴다. */
@RequiredArgsConstructor
final class GenerationLock implements AutoCloseable {

    private final StringRedisTemplate redis;
    private final String key;

    @Override
    public void close() {
        redis.delete(key);
    }
}

package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/** 추천 생성의 사용자 잠금(02 §5.1, ADR recommendation_generation/02). recommendation-lock:* 키를 읽고 쓰는 유일한 곳. */
class GenerationLocks {

    /** 잠금을 잡은 뒤 AI 호출 앞뒤의 DB 작업과 저장(잠금 대기 3초 포함)에 쓰는 여유. */
    static final Duration MARGIN_OVER_AI = Duration.ofSeconds(30);

    private static final String KEY_PREFIX = "recommendation-lock:EVENT_GENERATION:";

    /** SET NX PX가 실패해도 값이 자기 토큰이면 1이다(재전송된 명령). 두 번 실행해도 결과가 같고 만료는 처음 것이다. */
    private static final DefaultRedisScript<Long> ACQUIRE = new DefaultRedisScript<>("""
            if redis.call('SET', KEYS[1], ARGV[1], 'NX', 'PX', ARGV[2]) then return 1 end
            if redis.call('GET', KEYS[1]) == ARGV[1] then return 1 end
            return 0""", Long.class);

    private final StringRedisTemplate redis;
    private final Duration ttl;

    GenerationLocks(StringRedisTemplate redis, GenerationLockProperties lock, AiSearchProperties ai) {
        if (lock.ttl() == null || lock.ttl().compareTo(ai.totalTimeout().plus(MARGIN_OVER_AI)) < 0) {
            throw new IllegalArgumentException(
                    "recommendation.generation-lock.ttl은 recommendation.ai.total-timeout에 30초를 더한 값 이상이어야 한다");
        }
        this.redis = redis;
        this.ttl = lock.ttl();
    }

    GenerationLock acquire(UUID userId) {
        String key = KEY_PREFIX + userId;
        String token = UUID.randomUUID().toString();
        if (!claim(key, token)) {
            throw new BusinessException(ErrorCode.RECOMMENDATION_IN_PROGRESS);
        }
        return new GenerationLock(redis, key, token);
    }

    /** 키를 이 토큰으로 잡는다. 다른 토큰이 있으면 false다. */
    boolean claim(String key, String token) {
        return redis.execute(ACQUIRE, List.of(key), token, Long.toString(ttl.toMillis())) == 1L;
    }
}

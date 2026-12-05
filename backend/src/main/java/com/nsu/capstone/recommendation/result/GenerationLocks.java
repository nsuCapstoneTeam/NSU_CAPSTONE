package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.ReturnType;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/** 추천 생성의 사용자 잠금(02 §5.1, ADR recommendation_generation/02). recommendation-lock:* 키는 이 클래스와 {@link GenerationLock}만 읽고 쓴다. */
@Slf4j
@Component
class GenerationLocks {

    /** 잠금을 잡은 뒤 AI 호출 앞뒤의 DB 작업과 저장(잠금 대기 3초 포함)에 쓰는 여유. */
    private static final Duration MARGIN_OVER_AI = Duration.ofSeconds(30);

    private static final String KEY_PREFIX = "recommendation-lock:EVENT_GENERATION:";

    /** SET NX PX가 실패해도 값이 자기 토큰이면 1이다(재전송된 명령). 두 번 실행해도 결과가 같고 만료는 처음 것이다. */
    private static final DefaultRedisScript<Long> ACQUIRE = new DefaultRedisScript<>("""
            if redis.call('SET', KEYS[1], ARGV[1], 'NX', 'PX', ARGV[2]) then return 1 end
            if redis.call('GET', KEYS[1]) == ARGV[1] then return 1 end
            return 0""", Long.class);

    // shortcut: 공유 연결(명령 1초)을 써서 그 연결을 새로 만드는 동안의 대기는 묶지 않는다,
    // 부분 연결 장애를 관측하거나 생성 요청이 늘면 전용 연결 + 전체 기한으로 바꾼다(ADR recommendation_generation/02 D4)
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
        boolean claimed;
        try {
            claimed = claim(key, token);
        } catch (DataAccessException failure) {
            log.error("추천 생성 잠금을 Redis에 걸지 못해 생성을 거절했다", failure);
            discard(key, token);
            throw new BusinessException(ErrorCode.RECOMMENDATION_UNAVAILABLE);
        }
        if (!claimed) {
            throw new BusinessException(ErrorCode.RECOMMENDATION_IN_PROGRESS);
        }
        return new GenerationLock(redis, key, token);
    }

    /**
     * 시간 초과면 잠금이 걸렸는지 모른다. 같은 연결에서 뒤에 보낸 삭제는 걸었던 명령 뒤에 실행된다. EVALSHA는 스크립트가 캐시에 없으면 다시 보내야 하는데
     * 그때는 이미 응답을 포기한 뒤라, 본문을 EVAL로 한 번에 보낸다.
     */
    private void discard(String key, String token) {
        byte[][] keyAndToken = {key.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8)};
        byte[] script = GenerationLock.RELEASE.getScriptAsString().getBytes(StandardCharsets.UTF_8);
        try {
            redis.execute((RedisCallback<Long>)
                    connection -> connection.scriptingCommands().eval(script, ReturnType.INTEGER, 1, keyAndToken));
        } catch (DataAccessException failure) {
            log.warn(
                    "결과를 모르는 추천 생성 잠금을 지우지 못했다. 만료 시간 뒤에 풀린다. 예외: {}",
                    failure.getClass().getSimpleName());
        }
    }

    /** 키를 이 토큰으로 잡는다. 다른 토큰이 있으면 false다. */
    boolean claim(String key, String token) {
        return redis.execute(ACQUIRE, List.of(key), token, Long.toString(ttl.toMillis())) == 1L;
    }
}

package com.nsu.capstone.recommendation.result;

import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/** 잡은 잠금 하나. 요청 스레드 하나만 쓴다. */
@Slf4j
@RequiredArgsConstructor
final class GenerationLock implements AutoCloseable {

    /** 자기 값일 때만 지운다(RefreshJobState와 같은 스크립트). 만료된 뒤 다른 요청이 잡은 잠금을 지우지 않는다. */
    static final DefaultRedisScript<Long> RELEASE = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) end
            return 0""", Long.class);

    private final StringRedisTemplate redis;
    private final String key;
    private final String token;
    private boolean releaseOnClose = true;

    /** 저장 커밋의 결과를 모를 때 부른다. 그 뒤 close()는 지우지 않고 만료에 맡긴다. */
    void keepUntilExpiry() {
        releaseOnClose = false;
    }

    /** 자기 토큰일 때만 지운다. 두 번 불러도 명령은 한 번만 보낸다. 응답을 바꾸지 않도록 Redis 오류는 던지지 않는다. */
    @Override
    public void close() {
        if (!releaseOnClose) {
            return;
        }
        releaseOnClose = false;
        try {
            redis.execute(RELEASE, List.of(key), token);
        } catch (DataAccessException failure) {
            log.warn(
                    "추천 생성 잠금을 풀지 못했다. 만료 시간 뒤에 풀린다. 예외: {}", failure.getClass().getSimpleName());
        }
    }
}

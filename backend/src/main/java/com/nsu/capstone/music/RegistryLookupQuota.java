package com.nsu.capstone.music;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/** 등록부 조회 한도(04 §3.2 검사 10). 사용자마다 서울 시간 정각에 시작하는 1시간 고정 창으로 센다(ADR music_upload/04 §9). */
// shortcut: 등록부 조회 전용 고정 창 카운터, 메모리 대체 정책이 같은 공용 고정 창 장치가 생기면 옮긴다
@RequiredArgsConstructor
class RegistryLookupQuota {

    private static final String KEY_PREFIX = "music:registry-lookup:";

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    /** 따로 실행하면 그 사이의 실패로 만료 없는 키가 남아 한 스크립트로 묶는다. */
    private static final DefaultRedisScript<Long> COUNT = new DefaultRedisScript<>("""
            local used = redis.call('INCR', KEYS[1])
            if used == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
            return used
            """, Long.class);

    private final StringRedisTemplate redis;

    private final Clock clock;

    private final int hourlyLimit;

    /** 조회 한 번을 센다. 이번 창의 한도를 넘었으면 창이 끝날 때까지의 {@code Retry-After}와 함께 429다. */
    void count(UUID userId) {
        Instant now = clock.instant();
        Instant start = now.atZone(SEOUL).truncatedTo(ChronoUnit.HOURS).toInstant();
        long remainingMillis = start.plus(1, ChronoUnit.HOURS).toEpochMilli() - now.toEpochMilli();
        String key = KEY_PREFIX + userId + ":" + start.getEpochSecond();
        Long used = redis.execute(COUNT, List.of(key), Long.toString(remainingMillis));
        if (used > hourlyLimit) {
            throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS, (remainingMillis + 999) / 1000);
        }
    }
}

package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 등록부 조회 한도(ADR music_upload/04 §9). Redis 장애 때의 동작은 대역으로 확인한다. */
class RegistryLookupQuotaTest {

    private static final Clock HALF_PAST = Clock.fixed(Instant.parse("2026-10-18T01:30:00Z"), ZoneOffset.UTC);

    @Test
    void Redis에_접속할_수_없으면_서버_메모리로_사용자마다_같은_한도를_센다() {
        StringRedisTemplate down = mock(StringRedisTemplate.class, call -> {
            throw new RedisConnectionFailureException("대역: Redis에 접속할 수 없다");
        });
        RegistryLookupQuota quota = new RegistryLookupQuota(down, HALF_PAST, 2);
        UUID user = UUID.randomUUID();
        quota.count(user);
        quota.count(user);

        assertThatThrownBy(() -> quota.count(user)).isInstanceOfSatisfying(BusinessException.class, refused -> {
            assertThat(refused.getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS);
            assertThat(refused.getRetryAfterSeconds()).isEqualTo(1800);
        });
        assertThatCode(() -> quota.count(UUID.randomUUID())).doesNotThrowAnyException();
    }
}

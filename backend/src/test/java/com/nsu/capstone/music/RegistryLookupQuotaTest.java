package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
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

    @Test
    void 정각을_넘긴_뒤에_늦게_온_지난_창의_요청이_새_창의_횟수를_비우지_않는다() {
        StringRedisTemplate down = mock(StringRedisTemplate.class, call -> {
            throw new RedisConnectionFailureException("대역: Redis에 접속할 수 없다");
        });
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-10-18T02:00:01Z"));
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(call -> now.get());
        RegistryLookupQuota quota = new RegistryLookupQuota(down, clock, 2);
        UUID user = UUID.randomUUID();
        quota.count(user);
        quota.count(user);

        // Redis 응답 시간 초과를 기다리느라 지난 창의 시각을 든 요청이 뒤늦게 센다
        now.set(Instant.parse("2026-10-18T01:59:59Z"));
        quota.count(UUID.randomUUID());
        now.set(Instant.parse("2026-10-18T02:00:02Z"));

        assertThatThrownBy(() -> quota.count(user)).isInstanceOf(BusinessException.class);
    }
}

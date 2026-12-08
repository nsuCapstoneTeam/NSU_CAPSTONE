package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.PortCheckedContainers;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.security.CapturedLogs;
import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/** 실제 Redis로 생성 잠금만 시험한다(ADR recommendation_generation/02 L1~L11). 이 클래스만 쓰는 컨테이너를 쓴다. */
class GenerationLocksIntegrationTest {

    private static final Duration TTL = Duration.ofSeconds(60);

    private static final GenericContainer<?> CONTAINER =
            PortCheckedContainers.redis(DockerImageName.parse("redis:8.10.2"));

    private static LettuceConnectionFactory factory;
    private static StringRedisTemplate redis;

    private final UUID userId = UUID.randomUUID();

    @BeforeAll
    static void startRedis() {
        CONTAINER.start();
        factory = factory(CONTAINER.getHost(), CONTAINER.getMappedPort(6379));
        redis = new StringRedisTemplate(factory);
        redis.afterPropertiesSet();
    }

    @AfterAll
    static void stopRedis() {
        factory.destroy();
        CONTAINER.stop();
    }

    @BeforeEach
    void clear() {
        redis.execute((RedisCallback<Object>) connection -> {
            connection.serverCommands().flushAll();
            return null;
        });
    }

    @Test
    void holdsTheCallersKeyWithAnExpiryWhileLocked() {
        locks().acquire(userId);

        assertThat(redis.opsForValue().get(key(userId))).isNotBlank();
        assertThat(redis.getExpire(key(userId), TimeUnit.MILLISECONDS)).isBetween(1L, TTL.toMillis());
    }

    @Test
    void refusesTheSameUserWhileTheLockIsHeldAndLetsAnotherUserIn() {
        GenerationLocks locks = locks();
        locks.acquire(userId);

        assertRefused(() -> locks.acquire(userId), ErrorCode.RECOMMENDATION_IN_PROGRESS);
        assertThatCode(() -> locks.acquire(UUID.randomUUID())).doesNotThrowAnyException();
    }

    @Test
    void releasesTheCallersKeyWhenTheLockIsClosed() {
        GenerationLocks locks = locks();

        locks.acquire(userId).close();

        assertThat(redis.hasKey(key(userId))).isFalse();
    }

    /** 만료된 뒤 다른 요청이 같은 키를 잡은 상황이다. */
    @Test
    void leavesAnotherRequestsLockInPlaceWhenClosed() {
        GenerationLock lock = locks().acquire(userId);
        redis.opsForValue().set(key(userId), "other-token");

        lock.close();

        assertThat(redis.opsForValue().get(key(userId))).isEqualTo("other-token");
    }

    /** 응답을 받지 못한 명령은 재연결 뒤 다시 실행될 수 있다(at-least-once). */
    @Test
    void claimsAgainForTheSameTokenWithoutExtendingTheExpiry() {
        GenerationLocks locks = locks();
        assertThat(locks.claim(key(userId), "token-a")).isTrue();
        redis.expire(key(userId), Duration.ofSeconds(5));

        assertThat(locks.claim(key(userId), "token-a")).isTrue();
        assertThat(redis.getExpire(key(userId), TimeUnit.MILLISECONDS)).isBetween(1L, 5_000L);
        assertThat(locks.claim(key(userId), "token-b")).isFalse();
        assertThat(redis.opsForValue().get(key(userId))).isEqualTo("token-a");
    }

    /** 거절된 획득이 재전송되어 앞 요청이 푼 뒤에 실행되면 잡는다. 어느 때도 두 토큰이 함께 쥐지 않는다. */
    @Test
    void letsAReplayedRefusalInOnlyAfterTheHolderReleases() {
        GenerationLocks locks = locks();
        assertThat(locks.claim(key(userId), "token-a")).isTrue();
        assertThat(locks.claim(key(userId), "token-b")).isFalse();
        assertThat(redis.opsForValue().get(key(userId))).isEqualTo("token-a");

        new GenerationLock(redis, key(userId), "token-a").close();

        assertThat(locks.claim(key(userId), "token-b")).isTrue();
        assertThat(redis.opsForValue().get(key(userId))).isEqualTo("token-b");
    }

    /** 두 번째 close()가 명령을 보냈다면, 되돌려 놓은 같은 토큰의 키가 지워진다. */
    @Test
    void sendsNoCommandWhenClosedAgain() {
        GenerationLock lock = locks().acquire(userId);
        String token = redis.opsForValue().get(key(userId));
        lock.close();
        redis.opsForValue().set(key(userId), token);

        lock.close();

        assertThat(redis.opsForValue().get(key(userId))).isEqualTo(token);
    }

    @Test
    void keepsTheKeyUntilItExpiresAfterBeingToldTo() {
        GenerationLock lock = locks().acquire(userId);

        lock.keepUntilExpiry();
        lock.close();

        assertThat(redis.getExpire(key(userId), TimeUnit.MILLISECONDS)).isBetween(1L, TTL.toMillis());
    }

    @Test
    void refusesToStartUnlessTheTtlOutlivesTheAiBudgetByThirtySeconds() {
        AiSearchProperties ai = ai();

        assertThatThrownBy(() -> new GenerationLocks(redis, new GenerationLockProperties(null), ai))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("recommendation.generation-lock.ttl");
        assertThatThrownBy(
                        () -> new GenerationLocks(redis, new GenerationLockProperties(Duration.ofMillis(54_999)), ai))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("recommendation.generation-lock.ttl")
                .hasMessageNotContaining("54");
        assertThatCode(() -> new GenerationLocks(redis, new GenerationLockProperties(Duration.ofSeconds(55)), ai))
                .doesNotThrowAnyException();
    }

    /** 멈춘 동안 보낸 명령은 풀린 뒤에 실행된다. 같은 연결에서 뒤에 보낸 삭제가 그 뒤에 실행되어 키가 남지 않는다. */
    @ParameterizedTest(name = "스크립트 캐시 = {0}")
    @EnumSource(ScriptCache.class)
    void answersUnavailableAndLeavesNoKeyWhileRedisStopsTakingWrites(ScriptCache cached) throws Exception {
        GenerationLocks locks = locks();
        locks.acquire(userId).close();
        if (cached != ScriptCache.BOTH) {
            redis.execute((RedisCallback<Object>) connection -> {
                connection.scriptingCommands().scriptFlush();
                return null;
            });
        }
        // Redis 재시작 뒤 아직 아무도 해제하지 않은 상태다
        if (cached == ScriptCache.ACQUIRE_ONLY) {
            locks.claim(key(UUID.randomUUID()), "warm-up");
        }
        try (CapturedLogs logs = CapturedLogs.of(GenerationLocks.class)) {
            pauseWrites(Duration.ofSeconds(8));
            long started = System.nanoTime();
            try {
                assertRefused(() -> locks.acquire(userId), ErrorCode.RECOMMENDATION_UNAVAILABLE);
                assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
            } finally {
                resumeWrites();
            }
            redis.hasKey("behind-the-queued-commands");

            assertThat(redis.hasKey(key(userId))).isFalse();
            assertThat(logs.linesStartingWith("추천 생성 잠금을"))
                    .containsExactly("ERROR 추천 생성 잠금을 Redis에 걸지 못해 생성을 거절했다")
                    .noneMatch(line -> line.contains(userId.toString()));
        }
    }

    private enum ScriptCache {
        BOTH,
        NONE,
        ACQUIRE_ONLY
    }

    @Test
    void answersUnavailableWhenRedisCannotBeReached() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        LettuceConnectionFactory unreachable = factory("127.0.0.1", closedPort);
        try {
            StringRedisTemplate template = new StringRedisTemplate(unreachable);
            template.afterPropertiesSet();
            GenerationLocks locks = locks(template);
            long started = System.nanoTime();

            assertRefused(() -> locks.acquire(userId), ErrorCode.RECOMMENDATION_UNAVAILABLE);

            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
        } finally {
            unreachable.destroy();
        }
    }

    @Test
    void closesQuietlyWithAWarningWhileRedisStopsTakingWrites() throws Exception {
        GenerationLock lock = locks().acquire(userId);
        String token = redis.opsForValue().get(key(userId));
        try (CapturedLogs logs = CapturedLogs.of(GenerationLock.class)) {
            pauseWrites(Duration.ofSeconds(4));
            try {
                assertThatCode(lock::close).doesNotThrowAnyException();
            } finally {
                resumeWrites();
            }

            assertThat(logs.linesStartingWith("추천 생성 잠금을"))
                    .containsExactly("WARN 추천 생성 잠금을 풀지 못했다. 만료 시간 뒤에 풀린다. 예외: QueryTimeoutException")
                    .noneMatch(line -> line.contains(userId.toString()) || line.contains(token));
        }
    }

    private static void assertRefused(ThrowingCallable acquire, ErrorCode code) {
        assertThatThrownBy(acquire)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        refused -> assertThat(refused.getErrorCode()).isEqualTo(code));
    }

    /** 앱 연결과 다른 연결로 멈춘다. 같은 연결이면 멈춘 명령 뒤에 줄을 선다. */
    private static void pauseWrites(Duration limit) throws IOException, InterruptedException {
        redisCli("CLIENT", "PAUSE", Long.toString(limit.toMillis()), "WRITE");
    }

    private static void resumeWrites() throws IOException, InterruptedException {
        redisCli("CLIENT", "UNPAUSE");
    }

    private static void redisCli(String... command) throws IOException, InterruptedException {
        String[] line =
                Stream.concat(Stream.of("redis-cli"), Stream.of(command)).toArray(String[]::new);
        assertThat(CONTAINER.execInContainer(line).getStdout()).contains("OK");
    }

    private static GenerationLocks locks() {
        return locks(redis);
    }

    private static GenerationLocks locks(StringRedisTemplate template) {
        return new GenerationLocks(template, new GenerationLockProperties(TTL), ai());
    }

    /** AI 전체 시간 한도가 25초라 만료 시간은 55초 이상이어야 한다. */
    private static AiSearchProperties ai() {
        return new AiSearchProperties(
                "http://127.0.0.1:1",
                Duration.ofSeconds(1),
                Duration.ofSeconds(10),
                Duration.ofSeconds(25),
                Duration.ofSeconds(2),
                100);
    }

    private static LettuceConnectionFactory factory(String host, int port) {
        LettuceConnectionFactory created = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration(host, port),
                LettuceClientConfiguration.builder()
                        .commandTimeout(Duration.ofSeconds(1))
                        .build());
        created.afterPropertiesSet();
        return created;
    }

    private static String key(UUID userId) {
        return "recommendation-lock:EVENT_GENERATION:" + userId;
    }
}

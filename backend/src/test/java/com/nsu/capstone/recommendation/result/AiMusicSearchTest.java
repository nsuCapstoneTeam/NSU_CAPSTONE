package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.nsu.capstone.global.aiserver.AiServerAuth;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.recommendation.eligibility.domain.EligibilityCondition;
import com.nsu.capstone.recommendation.eligibility.domain.EligibleMusic;
import java.io.IOException;
import java.net.http.HttpConnectTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

class AiMusicSearchTest {

    private static final SearchQuery QUERY = new SearchQuery("대학 축제에 어울리는 곡", 1);

    private final EligibleMusic first = music(3);
    private final EligibleMusic second = music(1);

    private FakeAiServer ai;
    private AiMusicSearch search;

    @BeforeEach
    void start() throws IOException {
        ai = new FakeAiServer();
        search = AiMusicSearch.create(properties(ai.baseUrl()), AiServerAuth.withoutToken());
    }

    @AfterEach
    void stop() {
        MDC.clear();
        search.close();
        ai.close();
    }

    @Test
    void asksTheAiToRankTheSongsAndReturnsItsRanking() {
        ai.respond(200, ranking(second, first));
        MDC.put("requestId", "req-1");

        Ranking ranking = search.search(QUERY, List.of(first, second), limit -> true);

        assertThat(ranking.resultVersion()).isEqualTo("v1");
        assertThat(ranking.entries())
                .extracting(entry -> entry.music(), RankedMusic::similarity)
                .containsExactly(tuple(second, 90.0), tuple(first, 89.0));
        assertThat(ai.requests()).singleElement().satisfies(request -> {
            assertThat(request.method()).isEqualTo("POST");
            assertThat(request.path()).isEqualTo("/internal/v1/recommendations/search");
            assertThat(request.contentType()).startsWith("application/json");
            assertThat(request.requestId()).isEqualTo("req-1");
            assertThat(JsonMapper.shared().readTree(request.body()))
                    .isEqualTo(JsonMapper.shared().readTree("""
                                    {"canonicalText":"대학 축제에 어울리는 곡",
                                     "candidates":[{"musicId":"%s","audioRevision":3},
                                                   {"musicId":"%s","audioRevision":1}]}
                                    """.formatted(first.musicId(), second.musicId())));
        });
    }

    /** AI 서버는 HTTP/2를 받지 않는다. JDK 기본값은 http 주소에 `Upgrade: h2c`를 붙인다(ADR recommendation_generation/00 §7). */
    @Test
    void speaksHttp11WithoutOfferingAnUpgrade() {
        ai.respond(200, ranking(first, second));

        search.search(QUERY, List.of(first, second), limit -> true);

        assertThat(ai.requests())
                .singleElement()
                .satisfies(request -> assertThat(request.upgrade()).isNull());
    }

    @Test
    void sendsNoAuthorizationHeaderWithoutAServiceToken() {
        ai.respond(200, ranking(first, second));

        search.search(QUERY, List.of(first, second), limit -> true);

        assertThat(ai.requests())
                .singleElement()
                .satisfies(request -> assertThat(request.authorization()).isNull());
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 413, 415, 422})
    void reportsARejectedRequestAsUnavailableWithoutResending(int status) {
        ai.respond(status, error(false));

        assertFails(ErrorCode.RECOMMENDATION_UNAVAILABLE);

        assertThat(ai.requests()).hasSize(1);
    }

    @Test
    void resendsTheSameRequestOnceAfterA503AndChecksTheSongsBeforeResending() {
        ai.respond(503, error(true));
        ai.respond(200, ranking(first, second));
        List<Integer> requestsSeenByRecheck = new ArrayList<>();

        Ranking ranking = search.search(QUERY, List.of(first, second), limit -> {
            requestsSeenByRecheck.add(ai.requests().size());
            return true;
        });

        assertThat(ranking.entries()).hasSize(2);
        assertThat(requestsSeenByRecheck).containsExactly(1);
        assertThat(ai.requests()).hasSize(2);
        assertThat(ai.requests().get(1).body()).isEqualTo(ai.requests().get(0).body());
    }

    @Test
    void doesNotResendOnceASentSongCanNoLongerBeRecommended() {
        ai.respond(503, error(true));
        ai.respond(200, ranking(first, second));

        assertFails(ErrorCode.RECOMMENDATION_UNAVAILABLE, limit -> false);

        assertThat(ai.requests()).hasSize(1);
    }

    @Test
    void givesUpOnARecheckThatOutlastsItsLimitWithoutWaitingForIt() {
        ai.respond(503, error(true));
        ai.respond(200, ranking(first, second));
        search.close();
        search = AiMusicSearch.create(
                new AiSearchProperties(
                        ai.baseUrl(),
                        Duration.ofSeconds(10),
                        Duration.ofSeconds(60),
                        Duration.ofSeconds(180),
                        Duration.ofSeconds(1),
                        100),
                AiServerAuth.withoutToken());
        long startedAt = System.nanoTime();

        assertFails(ErrorCode.RECOMMENDATION_UNAVAILABLE, limit -> {
            sleepUnlessCancelled(Duration.ofSeconds(60));
            return true;
        });

        assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofSeconds(40));
        assertThat(ai.requests()).hasSize(1);
    }

    @Test
    void waitsForRetryAfterAndStillResendsWhenTheRestFitsTheDeadline() {
        FakeTicker clock = new FakeTicker();
        ai.reply(exchange -> {
            clock.advance(Duration.ofSeconds(1));
            exchange.getResponseHeaders().add("Retry-After", "8");
            FakeAiServer.write(exchange, 429, error(true));
        });
        ai.respond(200, ranking(first, second));
        try (AiMusicSearch timed = searchWithMeasuredTimeouts(clock)) {
            timed.search(QUERY, List.of(first, second), limit -> {
                clock.advance(Duration.ofSeconds(2));
                return true;
            });
        }

        assertThat(clock.sleeps).containsExactly(Duration.ofSeconds(8));
        assertThat(ai.requests()).hasSize(2);
    }

    @Test
    void reportsATimeoutWhenTheRetryAfterWaitEndsPastTheWholeDeadline() {
        FakeTicker clock = new FakeTicker();
        // 1초 + 대기 8초 + 지각 16초 + 1ms라 마감 25초를 1ms 넘긴다.
        clock.oversleep = Duration.ofSeconds(16).plusMillis(1);
        ai.reply(exchange -> {
            clock.advance(Duration.ofSeconds(1));
            exchange.getResponseHeaders().add("Retry-After", "8");
            FakeAiServer.write(exchange, 429, error(true));
        });
        ai.respond(200, ranking(first, second));

        try (AiMusicSearch timed = searchWithMeasuredTimeouts(clock)) {
            assertThatThrownBy(() -> timed.search(QUERY, List.of(first, second), limit -> true))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.RECOMMENDATION_TIMEOUT));
        }

        assertThat(ai.requests()).hasSize(1);
    }

    @Test
    void reportsUnavailableWhenTheRetryAfterWaitEndsLateButStillWithinTheWholeDeadline() {
        FakeTicker clock = new FakeTicker();
        // 1초 + 대기 8초 + 지각 16초 = 25초라 마감을 넘지 않았고 재확인할 시간도 없다.
        clock.oversleep = Duration.ofSeconds(16);
        ai.reply(exchange -> {
            clock.advance(Duration.ofSeconds(1));
            exchange.getResponseHeaders().add("Retry-After", "8");
            FakeAiServer.write(exchange, 429, error(true));
        });
        ai.respond(200, ranking(first, second));

        try (AiMusicSearch timed = searchWithMeasuredTimeouts(clock)) {
            assertThatThrownBy(() -> timed.search(QUERY, List.of(first, second), limit -> true))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            failure ->
                                    assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.RECOMMENDATION_UNAVAILABLE));
        }

        assertThat(ai.requests()).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Wed, 21 Oct 2026 07:28:00 GMT", "soon", "-1", "99999999999999999999"})
    void doesNotResendWhenItCannotTellHowLongToWait(String retryAfter) {
        ai.reply(exchange -> {
            exchange.getResponseHeaders().add("Retry-After", retryAfter);
            FakeAiServer.write(exchange, 429, error(true));
        });
        ai.respond(200, ranking(first, second));

        assertFails(ErrorCode.RECOMMENDATION_UNAVAILABLE);

        assertThat(ai.requests()).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    503 | {"retryable":false}   | 1
                    429 | {"retryable":false}   | 1
                    503 | {"retryable":true}    | 2
                    503 | {}                    | 2
                    503 | <html>busy</html>     | 2
                    503 | {"retryable":"false"} | 2
                    500 | {"retryable":true}    | 2
                    500 | {"retryable":false}   | 1
                    500 | {}                    | 1
                    500 | {"retryable":"true"}  | 1
                    500 | <html>oops</html>     | 1
                    502 |                       | 1
                    """)
    void decidesWhetherToResendFromTheBooleanRetryableOfTheErrorBody(int status, String errorBody, int sends) {
        ai.respond(status, errorBody == null ? "" : errorBody);
        ai.respond(200, ranking(first, second));

        catchThrowable(() -> search.search(QUERY, List.of(first, second), limit -> true));

        assertThat(ai.requests()).hasSize(sends);
    }

    /** 뒤 값이 앞 값을 덮으면 {@code retryable = false}가 사라질 수 있어 다시 보낼지 정할 수 없다(ADR recommendation_generation/00 §7.2). */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    500 | {"code":"MODEL_BUSY","retryable":false,"retryable":true}
                    503 | {"code":"MODEL_BUSY","retryable":false,"retryable":true}
                    503 | {"code":"MODEL_BUSY","code":"MODEL_BUSY"}
                    503 | {"code":"MODEL_BUSY","detail":{"name":1,"name":2}}
                    """)
    void doesNotResendAnErrorWhoseBodyRepeatsAKey(int status, String errorBody) {
        ai.respond(status, errorBody);
        ai.respond(200, ranking(first, second));

        List<ILoggingEvent> events = logsOf(() -> assertFails(ErrorCode.RECOMMENDATION_UNAVAILABLE));

        assertThat(ai.requests()).hasSize(1);
        assertThat(events.getFirst().getFormattedMessage())
                .isEqualTo("AI 곡 검색 시도에 실패했다: 시도 1, 결과 HTTP " + status + ", AI code UNKNOWN");
    }

    @Test
    void reportsATimeoutWithoutResendingWhenNoResponseArrivesInTime() {
        ai.reply(exchange -> FakeAiServer.stall());
        ai.respond(200, ranking(first, second));
        useShortReadTimeout();

        assertFails(ErrorCode.RECOMMENDATION_TIMEOUT);

        assertThat(ai.requests()).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 503})
    void reportsATimeoutWithoutResendingWhenTheBodyStopsHalfway(int status) {
        ai.reply(exchange -> FakeAiServer.writeThenStall(exchange, status, "{\"resultVersion\":\"v1\",\"res"));
        ai.respond(200, ranking(first, second));
        useShortReadTimeout();

        assertFails(ErrorCode.RECOMMENDATION_TIMEOUT);

        assertThat(ai.requests()).hasSize(1);
    }

    @Test
    void triesOnceMoreWhenTheConnectionIsRefused() {
        ai.close();
        List<Duration> rechecks = new ArrayList<>();

        assertFails(ErrorCode.RECOMMENDATION_UNAVAILABLE, limit -> rechecks.add(limit));

        assertThat(rechecks).hasSize(1);
    }

    @Test
    void treatsAConnectTimeoutAsAFailedConnectionNotAReadTimeout() {
        ClientHttpRequestFactory unreachable = (uri, method) -> {
            throw new HttpConnectTimeoutException("connect timed out");
        };
        AiRetryPolicy policy = new AiRetryPolicy(
                Duration.ofSeconds(2), Duration.ofSeconds(10), Duration.ofSeconds(25), Duration.ofSeconds(2));
        search.close();
        search = new AiMusicSearch(
                RestClient.builder().requestFactory(unreachable).build(),
                policy,
                100,
                Executors.newVirtualThreadPerTaskExecutor(),
                AiMusicSearch.Ticker.system());
        List<Duration> rechecks = new ArrayList<>();

        assertFails(ErrorCode.RECOMMENDATION_UNAVAILABLE, limit -> rechecks.add(limit));

        assertThat(rechecks).hasSize(1);
    }

    /** 연결 timeout이 읽기 기한만큼 걸려 돌아와도 연결 실패라 한 번 더 보낸다. */
    @Test
    void treatsAConnectFailureAfterTheReadDeadlineAsAFailedConnection() {
        FakeTicker clock = new FakeTicker();
        ClientHttpRequestFactory unreachable = (uri, method) -> {
            clock.advance(Duration.ofSeconds(10));
            throw new HttpConnectTimeoutException("connect timed out");
        };
        AiRetryPolicy policy = new AiRetryPolicy(
                Duration.ofSeconds(2), Duration.ofSeconds(10), Duration.ofSeconds(25), Duration.ofSeconds(2));
        search.close();
        search = new AiMusicSearch(
                RestClient.builder().requestFactory(unreachable).build(),
                policy,
                100,
                Executors.newVirtualThreadPerTaskExecutor(),
                clock);
        List<Duration> rechecks = new ArrayList<>();

        assertFails(ErrorCode.RECOMMENDATION_UNAVAILABLE, limit -> rechecks.add(limit));

        assertThat(rechecks).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "<html>busy</html>",
                "",
                "[]",
                "{}",
                "{\"resultVersion\":\"v1\"}",
                "{\"resultVersion\":\"v1\",\"results\":{}}",
                "{\"resultVersion\":1,\"results\":[{\"musicId\":\"%1$s\",\"audioRevision\":3,\"rank\":1,\"musicSimilarity\":90,\"details\":null}]}",
                "{\"resultVersion\":\"v1\",\"results\":[null]}",
                "{\"resultVersion\":\"v1\",\"results\":[{\"musicId\":7,\"audioRevision\":3,\"rank\":1,\"musicSimilarity\":90,\"details\":null}]}",
                "{\"resultVersion\":\"v1\",\"results\":[{\"musicId\":\"not-a-uuid\",\"audioRevision\":3,\"rank\":1,\"musicSimilarity\":90,\"details\":null}]}",
                // 중복 키는 어느 값을 읽을지 정할 수 없다. 뒤의 값만 보면 정상인 응답이다.
                "{\"resultVersion\":\"v0\",\"resultVersion\":\"v1\",\"results\":[{\"musicId\":\"%1$s\",\"audioRevision\":3,\"rank\":1,\"musicSimilarity\":90,\"details\":null}]}",
                // 보낸 곡과 같은 UUID라도 대문자 표기는 보낸 값이 아니다.
                "{\"resultVersion\":\"v1\",\"results\":[{\"musicId\":\"%1$S\",\"audioRevision\":3,\"rank\":1,\"musicSimilarity\":90,\"details\":null}]}",
                "{\"resultVersion\":\"v1\",\"results\":[{\"musicId\":\"%1$s\",\"audioRevision\":\"3\",\"rank\":1,\"musicSimilarity\":90,\"details\":null}]}",
                "{\"resultVersion\":\"v1\",\"results\":[{\"musicId\":\"%1$s\",\"audioRevision\":3.5,\"rank\":1,\"musicSimilarity\":90,\"details\":null}]}",
                "{\"resultVersion\":\"v1\",\"results\":[{\"musicId\":\"%1$s\",\"rank\":1,\"musicSimilarity\":90,\"details\":null}]}",
                "{\"resultVersion\":\"v1\",\"results\":[{\"musicId\":\"%1$s\",\"audioRevision\":3,\"rank\":\"1\",\"musicSimilarity\":90,\"details\":null}]}",
                "{\"resultVersion\":\"v1\",\"results\":[{\"musicId\":\"%1$s\",\"audioRevision\":3,\"rank\":4294967297,\"musicSimilarity\":90,\"details\":null}]}",
                "{\"resultVersion\":\"v1\",\"results\":[{\"musicId\":\"%1$s\",\"audioRevision\":3,\"rank\":1,\"musicSimilarity\":\"90\",\"details\":null}]}",
                "{\"resultVersion\":\"v1\",\"results\":[{\"musicId\":\"%1$s\",\"audioRevision\":3,\"rank\":1,\"musicSimilarity\":90}]}",
                "{\"resultVersion\":\"v1\",\"results\":[{\"musicId\":\"%1$s\",\"audioRevision\":3,\"rank\":1,\"musicSimilarity\":90,\"details\":{}}]}",
                "{\"resultVersion\":\"v1\",\"results\":[{\"musicId\":\"0197c1c4-0000-7000-8000-000000000000\",\"audioRevision\":3,\"rank\":1,\"musicSimilarity\":90,\"details\":null}]}"
            })
    void reportsA2xxResponseThatBreaksTheContractAsUnavailableWithoutResending(String body) {
        ai.respond(200, body.formatted(first.musicId()));

        assertThatThrownBy(() -> search.search(QUERY, List.of(first), limit -> true))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.RECOMMENDATION_UNAVAILABLE));

        assertThat(ai.requests()).hasSize(1);
    }

    /** 상한 없이 읽으면 AI의 결함 하나가 heap을 고갈시킨다(ADR recommendation_generation/00 §7). */
    @Test
    void reportsAnOversizedRankingAsUnavailableWithoutResending() {
        ai.respond(200, ranking(first, second) + " ".repeat(1024 * 1024));

        assertFails(ErrorCode.RECOMMENDATION_UNAVAILABLE);

        assertThat(ai.requests()).hasSize(1);
    }

    /** 상한을 넘는 오류 본문은 읽지 않은 것으로 본다. retryable을 모르므로 500은 다시 보내지 않는다. */
    @Test
    void ignoresWhatAnOversizedErrorBodySays() {
        ai.respond(500, error(true) + " ".repeat(1024 * 1024));
        ai.respond(200, ranking(first, second));

        assertFails(ErrorCode.RECOMMENDATION_UNAVAILABLE);

        assertThat(ai.requests()).hasSize(1);
    }

    @Test
    void logsEveryFailedAttemptAndOneErrorWithoutAnythingTheAiSent() {
        ai.respond(503, "{\"code\":\"MODEL_BUSY\",\"message\":\"MARKER-message\",\"retryable\":true}");
        ai.respond(500, "{\"code\":\"MARKER-not-a-code\",\"retryable\":false}");

        List<ILoggingEvent> events = logsOf(() -> assertFails(ErrorCode.RECOMMENDATION_UNAVAILABLE));

        assertThat(events)
                .extracting(ILoggingEvent::getLevel, ILoggingEvent::getFormattedMessage)
                .containsExactly(
                        tuple(Level.WARN, "AI 곡 검색 시도에 실패했다: 시도 1, 결과 HTTP 503, AI code MODEL_BUSY"),
                        tuple(Level.WARN, "AI 곡 검색 시도에 실패했다: 시도 2, 결과 HTTP 500, AI code UNKNOWN"),
                        tuple(Level.ERROR, "AI 곡 검색에 실패했다: 응답 RECOMMENDATION_UNAVAILABLE, 시도 2회, 후보 2곡"));
        assertThat(events.get(2).getThrowableProxy()).isNotNull();
        assertThat(everything(events)).doesNotContain("MARKER", first.musicId().toString(), QUERY.text());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "MARKER-not-json",
                "{\"resultVersion\":\"MARKER version\",\"results\":[]}",
                "{\"resultVersion\":\"v1\",\"results\":[{\"musicId\":\"MARKER-id\"}]}"
            })
    void neverLogsWhatABrokenResponseContained(String body) {
        ai.respond(200, body);

        List<ILoggingEvent> events = logsOf(() -> assertFails(ErrorCode.RECOMMENDATION_UNAVAILABLE));

        assertThat(events).extracting(ILoggingEvent::getLevel).containsExactly(Level.WARN, Level.ERROR);
        assertThat(everything(events)).doesNotContain("MARKER");
    }

    private static List<ILoggingEvent> logsOf(Runnable work) {
        Logger logger = (Logger) LoggerFactory.getLogger(AiMusicSearch.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            work.run();
        } finally {
            logger.detachAppender(appender);
        }
        return appender.list;
    }

    /** 메시지와 예외의 원인 사슬 전체. 값이 어디에든 남았는지 찾는다. */
    private static String everything(List<ILoggingEvent> events) {
        return events.stream()
                .map(event -> event.getFormattedMessage()
                        + (event.getThrowableProxy() == null
                                ? ""
                                : ThrowableProxyUtil.asString(event.getThrowableProxy())))
                .collect(Collectors.joining("\n"));
    }

    private void useShortReadTimeout() {
        search.close();
        search = AiMusicSearch.create(
                new AiSearchProperties(
                        ai.baseUrl(),
                        Duration.ofSeconds(2),
                        Duration.ofMillis(500),
                        Duration.ofSeconds(20),
                        Duration.ofSeconds(1),
                        100),
                AiServerAuth.withoutToken());
    }

    @Test
    void treatsAnUnreadableErrorBodyAfterTheReadDeadlineAsAReadTimeout() {
        FakeTicker clock = new FakeTicker();
        ai.reply(exchange -> {
            clock.advance(Duration.ofSeconds(10));
            FakeAiServer.write(exchange, 503, "{\"retry");
        });
        ai.respond(200, ranking(first, second));

        try (AiMusicSearch timed = searchWithMeasuredTimeouts(clock)) {
            assertThatThrownBy(() -> timed.search(QUERY, List.of(first, second), limit -> true))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.RECOMMENDATION_TIMEOUT));
        }

        assertThat(ai.requests()).hasSize(1);
    }

    @Test
    void reportsATimeoutWhenTheWholeDeadlineHasPassedEvenIfTheResponseIsGood() {
        FakeTicker clock = new FakeTicker();
        ai.reply(exchange -> {
            clock.advance(Duration.ofSeconds(25).plusMillis(1));
            FakeAiServer.write(exchange, 200, ranking(first, second));
        });

        try (AiMusicSearch timed = searchWithMeasuredTimeouts(clock)) {
            assertThatThrownBy(() -> timed.search(QUERY, List.of(first, second), limit -> true))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.RECOMMENDATION_TIMEOUT));
        }
    }

    @Test
    void doesNotResendWhenTheRecheckLeftTooLittleTimeForAnotherAttempt() {
        FakeTicker clock = new FakeTicker();
        ai.respond(503, error(true));
        ai.respond(200, ranking(first, second));

        try (AiMusicSearch timed = searchWithMeasuredTimeouts(clock)) {
            assertThatThrownBy(() -> timed.search(QUERY, List.of(first, second), limit -> {
                        // 14초째에 끝나면 14 + 연결 2 + 읽기 10 = 26초라 마감 25초 안에 한 번 더 시도할 수 없다.
                        clock.advance(Duration.ofSeconds(14));
                        return true;
                    }))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            failure ->
                                    assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.RECOMMENDATION_UNAVAILABLE));
        }

        assertThat(ai.requests()).hasSize(1);
    }

    @Test
    void doesNotResendWhenTheRecheckFails() {
        ai.respond(503, error(true));
        ai.respond(200, ranking(first, second));

        assertFails(ErrorCode.RECOMMENDATION_UNAVAILABLE, limit -> {
            throw new IllegalStateException("재확인 조회 실패");
        });

        assertThat(ai.requests()).hasSize(1);
    }

    /** 마감 25초, 연결 2초, 읽기 10초, 재확인 2초. */
    private AiMusicSearch searchWithMeasuredTimeouts(FakeTicker clock) {
        return AiMusicSearch.create(
                new AiSearchProperties(
                        ai.baseUrl(),
                        Duration.ofSeconds(2),
                        Duration.ofSeconds(10),
                        Duration.ofSeconds(25),
                        Duration.ofSeconds(2),
                        100),
                AiServerAuth.withoutToken(),
                clock);
    }

    /** 기다리는 대신 시간을 앞으로 옮긴다. */
    private static final class FakeTicker implements AiMusicSearch.Ticker {

        private final AtomicLong nanos = new AtomicLong();
        private final List<Duration> sleeps = new CopyOnWriteArrayList<>();
        /** 대기가 요청보다 늦게 끝나는 시간 */
        private volatile Duration oversleep = Duration.ZERO;

        @Override
        public long nanoTime() {
            return nanos.get();
        }

        @Override
        public void sleep(Duration duration) {
            sleeps.add(duration);
            advance(duration.plus(oversleep));
        }

        void advance(Duration duration) {
            nanos.addAndGet(duration.toNanos());
        }
    }

    private static void sleepUnlessCancelled(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
        }
    }

    private void assertFails(ErrorCode expected) {
        assertFails(expected, limit -> true);
    }

    private void assertFails(ErrorCode expected, AiMusicSearch.SendRecheck recheck) {
        assertThatThrownBy(() -> search.search(QUERY, List.of(first, second), recheck))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        failure -> assertThat(failure.getErrorCode()).isEqualTo(expected));
    }

    /** 서버 협의 017의 AI 오류 본문 모양 */
    private static String error(boolean retryable) {
        return """
                {"code":"INVALID_REQUEST","message":"Request validation failed.","retryable":%s,"requestId":"req-example"}""".formatted(retryable);
    }

    /** 시간 초과를 보지 않는 시험은 부하가 커도 시간에 걸리지 않게 넉넉히 둔다. */
    private static AiSearchProperties properties(String baseUrl) {
        return new AiSearchProperties(
                baseUrl,
                Duration.ofSeconds(10),
                Duration.ofSeconds(60),
                Duration.ofSeconds(180),
                Duration.ofSeconds(30),
                100);
    }

    private static EligibleMusic music(long audioRevision) {
        return new EligibleMusic(
                UUID.randomUUID(), audioRevision, UUID.randomUUID(), List.of(EligibilityCondition.ACCOUNT_ACTIVE));
    }

    /** 넣은 순서가 rank이고 유사도는 90부터 1씩 내려간다. */
    private static String ranking(EligibleMusic... ranked) {
        String results = IntStream.range(0, ranked.length)
                .mapToObj(index ->
                        """
                        {"musicId":"%s","audioRevision":%d,"rank":%d,"musicSimilarity":%d,"details":null}""".formatted(ranked[index].musicId(), ranked[index].audioRevision(), index + 1, 90 - index))
                .collect(Collectors.joining(","));
        return "{\"resultVersion\":\"v1\",\"results\":[" + results + "]}";
    }
}

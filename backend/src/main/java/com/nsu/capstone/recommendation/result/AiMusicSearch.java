package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.logging.RequestIdExecutors;
import com.nsu.capstone.global.logging.RequestIdInterceptor;
import com.nsu.capstone.recommendation.eligibility.domain.EligibleMusic;
import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AI 곡 검색(서버 협의 017). wire 타입은 이 패키지 밖에 보이지 않는다. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class AiMusicSearch implements AutoCloseable {

    private static final String PATH = "/internal/v1/recommendations/search";
    private static final Pattern DELAY_SECONDS = Pattern.compile("[0-9]{1,9}");
    private static final Duration UNKNOWN_WAIT = Duration.ofSeconds(Long.MAX_VALUE);

    private final RestClient restClient;
    private final AiRetryPolicy retryPolicy;
    private final int resultLimit;
    private final ExecutorService recheckExecutor;
    private final Ticker ticker;

    /** 다시 보내기 직전에, 보낸 곡이 지금도 모두 추천에 들어갈 수 있는지 확인한다(02 §5.4). */
    interface SendRecheck {
        boolean stillSendable(Duration limit);
    }

    /** 경과 시간을 재고 기다리는 창구다. 테스트가 시간을 직접 흘린다. */
    interface Ticker {
        long nanoTime();

        void sleep(Duration duration) throws InterruptedException;

        static Ticker system() {
            return new Ticker() {
                @Override
                public long nanoTime() {
                    return System.nanoTime();
                }

                @Override
                public void sleep(Duration duration) throws InterruptedException {
                    Thread.sleep(duration);
                }
            };
        }
    }

    static AiMusicSearch create(AiSearchProperties properties) {
        return create(properties, Ticker.system());
    }

    static AiMusicSearch create(AiSearchProperties properties, Ticker ticker) {
        AiRetryPolicy retryPolicy = new AiRetryPolicy(
                properties.connectTimeout(),
                properties.readTimeout(),
                properties.totalTimeout(),
                properties.recheckTimeout());
        return new AiMusicSearch(
                restClient(properties),
                retryPolicy,
                properties.resultLimit(),
                RequestIdExecutors.wrap(Executors.newVirtualThreadPerTaskExecutor()),
                ticker);
    }

    /** 공유 RestClient.Builder 빈을 주입받지 않는다. 다른 모듈의 설정을 AI 호출이 물려받으면 안 된다. */
    private static RestClient restClient(AiSearchProperties properties) {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(client);
        requestFactory.setReadTimeout(properties.readTimeout());
        return RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .requestInterceptor(new RequestIdInterceptor())
                .build();
    }

    /** 같은 요청을 최대 한 번 더 보낸다. 실패는 모두 BusinessException(503·504)이다. */
    Ranking search(SearchQuery query, List<EligibleMusic> sent, SendRecheck recheck) {
        WireRequest body = WireRequest.of(query, sent);
        long startedAt = ticker.nanoTime();
        for (int attempt = 1; ; attempt++) {
            switch (send(body, sent)) {
                case Attempt.Ranked ranked -> {
                    if (elapsedSince(startedAt).compareTo(retryPolicy.totalTimeout()) > 0) {
                        throw new BusinessException(ErrorCode.RECOMMENDATION_TIMEOUT);
                    }
                    return ranked.ranking();
                }
                case Attempt.Failed failed -> awaitResend(failed.failure(), attempt, startedAt, recheck);
            }
        }
    }

    /**
     * 응답 헤더를 받은 뒤의 읽기 timeout은 본문 스트림이 닫혀 I/O 오류나 파싱 실패로 보인다. 그래서 읽기 기한이 지난 뒤의 실패는 읽기
     * timeout이다.
     */
    private Attempt send(WireRequest body, List<EligibleMusic> sent) {
        long attemptStartedAt = ticker.nanoTime();
        try {
            return exchange(body, sent, attemptStartedAt);
        } catch (ResourceAccessException | JacksonException | InvalidAiResponseException failure) {
            return new Attempt.Failed(
                    readDeadlinePassed(attemptStartedAt) ? new AiRetryPolicy.Failure.ReadTimedOut() : classify(failure));
        }
    }

    private boolean readDeadlinePassed(long attemptStartedAt) {
        return elapsedSince(attemptStartedAt).compareTo(retryPolicy.readTimeout()) >= 0;
    }

    private static AiRetryPolicy.Failure classify(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            // HttpConnectTimeoutException은 HttpTimeoutException의 하위 타입이라 먼저 본다.
            if (cause instanceof ConnectException || cause instanceof HttpConnectTimeoutException) {
                return new AiRetryPolicy.Failure.ConnectFailed();
            }
            if (cause instanceof HttpTimeoutException) {
                return new AiRetryPolicy.Failure.ReadTimedOut();
            }
        }
        return new AiRetryPolicy.Failure.InvalidResponse();
    }

    /** 상태 코드 오류는 여기서 직접 나눈다. Spring의 기본 오류 처리기는 응답 본문 일부를 예외 메시지에 넣는다. */
    private Attempt exchange(WireRequest body, List<EligibleMusic> sent, long attemptStartedAt) {
        return restClient
                .post()
                .uri(PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .exchange((request, response) -> {
                    if (!response.getStatusCode().is2xxSuccessful()) {
                        return new Attempt.Failed(new AiRetryPolicy.Failure.HttpError(
                                response.getStatusCode().value(),
                                retryable(response.getBody().readAllBytes(), attemptStartedAt),
                                retryAfter(response.getHeaders())));
                    }
                    return new Attempt.Ranked(
                            Ranking.fromAi(sent, parse(response.getBody().readAllBytes()), resultLimit));
                });
    }

    /** 다시 보낼 수 있으면 돌아오고, 아니면 던진다. */
    private void awaitResend(AiRetryPolicy.Failure failure, int attempt, long startedAt, SendRecheck recheck) {
        Duration wait =
                switch (retryPolicy.afterFailure(failure, attempt, elapsedSince(startedAt))) {
                    case AiRetryPolicy.Decision.Resend resend -> resend.waitBefore();
                    case AiRetryPolicy.Decision.Unavailable _ ->
                        throw new BusinessException(ErrorCode.RECOMMENDATION_UNAVAILABLE);
                    case AiRetryPolicy.Decision.TimedOut _ ->
                        throw new BusinessException(ErrorCode.RECOMMENDATION_TIMEOUT);
                };
        pause(wait);
        Duration limit = retryPolicy
                .recheckLimit(elapsedSince(startedAt))
                .orElseThrow(() -> new BusinessException(ErrorCode.RECOMMENDATION_UNAVAILABLE));
        requireStillSendable(recheck, limit);
    }

    /**
     * 확인은 다른 스레드에서 돌리고 한도까지만 기다린다. 연결 풀 대기나 조회가 얼마나 걸리든 전체 마감을 넘기지 않기 위해서다. 버린 확인은 읽기만 하므로 남는
     * 쓰기가 없다.
     */
    private void requireStillSendable(SendRecheck recheck, Duration limit) {
        Future<Boolean> check = recheckExecutor.submit(() -> recheck.stillSendable(limit));
        try {
            if (check.get(limit.toNanos(), TimeUnit.NANOSECONDS)) {
                return;
            }
        } catch (TimeoutException | ExecutionException failure) {
            check.cancel(true);
        } catch (InterruptedException interrupted) {
            check.cancel(true);
            Thread.currentThread().interrupt();
        }
        throw new BusinessException(ErrorCode.RECOMMENDATION_UNAVAILABLE);
    }

    /** 끝나지 않은 확인은 기다리지 않는다. */
    @Override
    public void close() {
        recheckExecutor.shutdownNow();
    }

    private void pause(Duration wait) {
        if (!wait.isPositive()) {
            return;
        }
        try {
            ticker.sleep(wait);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.RECOMMENDATION_UNAVAILABLE);
        }
    }

    private Duration elapsedSince(long startedAt) {
        return Duration.ofNanos(ticker.nanoTime() - startedAt);
    }

    /** 오류 본문의 retryable. 본문을 읽을 수 없거나 boolean이 아니면 없는 것(null)으로 본다. 읽기 기한이 지난 뒤라면 읽기 timeout이다. */
    private Boolean retryable(byte[] errorBody, long attemptStartedAt) {
        try {
            JsonNode value = JsonMapper.shared().readTree(errorBody).get("retryable");
            return value != null && value.isBoolean() ? value.asBoolean() : null;
        } catch (JacksonException unreadable) {
            if (readDeadlinePassed(attemptStartedAt)) {
                throw unreadable;
            }
            return null;
        }
    }

    /** Retry-After의 초 값. 헤더가 없으면 null이다. 초 수로 읽을 수 없으면 얼마나 기다려야 하는지 모르므로 마감 안에 들 수 없는 값을 준다. */
    private static Duration retryAfter(HttpHeaders headers) {
        String value = headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (value == null) {
            return null;
        }
        return DELAY_SECONDS.matcher(value.strip()).matches()
                ? Duration.ofSeconds(Long.parseLong(value.strip()))
                : UNKNOWN_WAIT;
    }

    private sealed interface Attempt {
        record Ranked(Ranking ranking) implements Attempt {}

        record Failed(AiRetryPolicy.Failure failure) implements Attempt {}
    }

    /** 필수 키가 없거나 타입이 다르면 계약 위반이다. Jackson의 기본 변환은 문자열 "3"도 숫자로 읽으므로 타입을 직접 확인한다. */
    private static WireResponse parse(byte[] body) {
        JsonNode root = JsonMapper.shared().readTree(body);
        List<WireResult> results = new ArrayList<>();
        for (JsonNode result : require(root.get("results"), JsonNode::isArray)) {
            results.add(new WireResult(
                    musicId(require(result.get("musicId"), JsonNode::isString).asString()),
                    require(result.get("audioRevision"), value -> value.isIntegralNumber() && value.canConvertToLong())
                            .asLong(),
                    require(result.get("rank"), value -> value.isIntegralNumber() && value.canConvertToInt())
                            .asInt(),
                    require(result.get("musicSimilarity"), JsonNode::isNumber).asDouble(),
                    result.get("details")));
        }
        return new WireResponse(
                require(root.get("resultVersion"), JsonNode::isString).asString(), results);
    }

    private static JsonNode require(JsonNode value, Predicate<JsonNode> hasExpectedType) {
        if (value == null || !hasExpectedType.test(value)) {
            throw new InvalidAiResponseException("AI 응답에 필수 값이 없거나 타입이 다르다");
        }
        return value;
    }

    private static UUID musicId(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException notUuid) {
            // 원인 예외의 메시지에는 AI가 보낸 값이 들어 있어 잇지 않는다.
            throw new InvalidAiResponseException("AI 응답의 musicId가 UUID가 아니다");
        }
    }

    record WireRequest(String canonicalText, List<WireCandidate> candidates) {
        static WireRequest of(SearchQuery query, List<EligibleMusic> sent) {
            return new WireRequest(
                    query.text(),
                    sent.stream()
                            .map(music -> new WireCandidate(music.musicId(), music.audioRevision()))
                            .toList());
        }
    }

    record WireCandidate(UUID musicId, long audioRevision) {}

    record WireResponse(String resultVersion, List<WireResult> results) {}

    record WireResult(UUID musicId, Long audioRevision, Integer rank, Double musicSimilarity, JsonNode details) {}
}

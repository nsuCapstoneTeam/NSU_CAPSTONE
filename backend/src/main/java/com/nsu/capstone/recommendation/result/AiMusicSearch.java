package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.global.aiserver.AiServerAuth;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ConnectionWaitFailure;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.logging.RequestIdExecutors;
import com.nsu.capstone.global.logging.RequestIdInterceptor;
import com.nsu.capstone.recommendation.eligibility.domain.EligibleMusic;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AI 곡 검색(서버 협의 017). wire 타입은 이 패키지 밖에 보이지 않는다. */
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class AiMusicSearch implements AutoCloseable {

    private static final String PATH = "/internal/v1/recommendations/search";
    private static final String NO_AI_CODE = "-";
    private static final Pattern DELAY_SECONDS = Pattern.compile("[0-9]{1,9}");
    private static final Duration UNKNOWN_WAIT = Duration.ofSeconds(Long.MAX_VALUE);
    private static final Pattern AI_CODE = Pattern.compile("[A-Z0-9_]{1,64}");

    // shortcut: 100곡 응답은 수십 KB라 넉넉한 상수다, 응답의 details에 값이 생기면 다시 본다.
    private static final int MAX_BODY_BYTES = 1024 * 1024;

    private static final JsonMapper STRICT_MAPPER = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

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

    static AiMusicSearch create(AiSearchProperties properties, AiServerAuth auth) {
        return create(properties, auth, Ticker.system());
    }

    static AiMusicSearch create(AiSearchProperties properties, AiServerAuth auth, Ticker ticker) {
        AiRetryPolicy retryPolicy = new AiRetryPolicy(
                properties.connectTimeout(),
                properties.readTimeout(),
                properties.totalTimeout(),
                properties.recheckTimeout());
        return new AiMusicSearch(
                restClient(properties, auth),
                retryPolicy,
                properties.resultLimit(),
                RequestIdExecutors.wrap(Executors.newVirtualThreadPerTaskExecutor()),
                ticker);
    }

    /** 공유 RestClient.Builder 빈을 주입받지 않는다. 다른 모듈의 설정을 AI 호출이 물려받으면 안 된다. */
    private static RestClient restClient(AiSearchProperties properties, AiServerAuth auth) {
        HttpClient client = HttpClient.newBuilder()
                // 기본값(HTTP_2)은 http 주소에 Upgrade: h2c를 붙인다. AI 서버는 HTTP/2를 받지 않는다.
                .version(HttpClient.Version.HTTP_1_1)
                // JVM 프록시 설정을 AI 호출이 물려받지 않는다. 물려받으면 http 요청의 서비스 토큰이 프록시에 평문으로 간다.
                .proxy(HttpClient.Builder.NO_PROXY)
                .connectTimeout(properties.connectTimeout())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(client);
        requestFactory.setReadTimeout(properties.readTimeout());
        return RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .requestInterceptor(new RequestIdInterceptor())
                .requestInterceptor(auth.interceptorFor(properties.baseUrl(), "recommendation.ai.base-url"))
                .build();
    }

    /** 같은 요청을 최대 한 번 더 보낸다. 실패는 모두 BusinessException(503·504)이다. */
    Ranking search(SearchQuery query, List<EligibleMusic> sent, SendRecheck recheck) {
        WireRequest body = WireRequest.of(query, sent);
        long startedAt = ticker.nanoTime();
        int attempt = 1;
        try {
            while (true) {
                switch (send(body, sent)) {
                    case Attempt.Ranked ranked -> {
                        if (deadlinePassed(startedAt)) {
                            throw new BusinessException(ErrorCode.RECOMMENDATION_TIMEOUT);
                        }
                        return ranked.ranking();
                    }
                    case Attempt.Failed failed -> {
                        log.warn(
                                "AI 곡 검색 시도에 실패했다: 시도 {}, 결과 {}, AI code {}",
                                attempt,
                                describe(failed.failure()),
                                failed.aiCode());
                        awaitResend(failed, attempt, startedAt, recheck);
                        attempt++;
                    }
                }
            }
        } catch (BusinessException failure) {
            // 연결 대기 실패는 응답을 만드는 자리(ConnectionWaitFailureHandler)가 한 번만 남긴다(ADR db_timeouts/03 Decision 7)
            if (ConnectionWaitFailure.isCauseOf(failure)) {
                throw failure;
            }
            log.error("AI 곡 검색에 실패했다: 응답 {}, 시도 {}회, 후보 {}곡", failure.getErrorCode(), attempt, sent.size(), failure);
            throw failure;
        }
    }

    private static String describe(AiRetryPolicy.Failure failure) {
        return switch (failure) {
            case AiRetryPolicy.Failure.HttpError error -> "HTTP " + error.status();
            case AiRetryPolicy.Failure.ConnectFailed _ -> "연결 실패";
            case AiRetryPolicy.Failure.ReadTimedOut _ -> "응답 대기 시간 초과";
            case AiRetryPolicy.Failure.InvalidResponse _ -> "읽을 수 없는 응답";
        };
    }

    /**
     * 응답 헤더를 받은 뒤의 읽기 timeout은 본문 스트림이 닫혀 I/O 오류나 파싱 실패로 보인다. 그래서 읽기 기한이 지난 뒤의 실패는 읽기
     * timeout이다. 원인 사슬로 알 수 있는 연결 실패는 기한과 상관없이 연결 실패다.
     */
    private Attempt send(WireRequest body, List<EligibleMusic> sent) {
        long attemptStartedAt = ticker.nanoTime();
        try {
            return exchange(body, sent, attemptStartedAt);
        } catch (ResourceAccessException | JacksonException | InvalidAiResponseException failure) {
            return new Attempt.Failed(
                    classify(failure, attemptStartedAt),
                    NO_AI_CODE,
                    // Jackson 예외의 메시지에는 AI가 보낸 본문 조각이 들어 있어 로그로 넘기지 않는다.
                    failure instanceof JacksonException
                            ? new InvalidAiResponseException("AI 응답을 JSON으로 읽을 수 없다")
                            : failure);
        }
    }

    private boolean deadlinePassed(long startedAt) {
        return elapsedSince(startedAt).compareTo(retryPolicy.totalTimeout()) > 0;
    }

    private boolean readDeadlinePassed(long attemptStartedAt) {
        return elapsedSince(attemptStartedAt).compareTo(retryPolicy.readTimeout()) >= 0;
    }

    private AiRetryPolicy.Failure classify(Throwable failure, long attemptStartedAt) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            // HttpConnectTimeoutException은 HttpTimeoutException의 하위 타입이라 먼저 본다.
            if (cause instanceof ConnectException || cause instanceof HttpConnectTimeoutException) {
                return new AiRetryPolicy.Failure.ConnectFailed();
            }
            if (cause instanceof HttpTimeoutException) {
                return new AiRetryPolicy.Failure.ReadTimedOut();
            }
        }
        return readDeadlinePassed(attemptStartedAt)
                ? new AiRetryPolicy.Failure.ReadTimedOut()
                : new AiRetryPolicy.Failure.InvalidResponse();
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
                        ErrorBody error = boundedBody(response)
                                .map(read -> errorBody(read, attemptStartedAt))
                                .orElse(new ErrorBody(null, "UNKNOWN"));
                        return new Attempt.Failed(
                                new AiRetryPolicy.Failure.HttpError(
                                        response.getStatusCode().value(),
                                        error.retryable(),
                                        retryAfter(response.getHeaders())),
                                error.code(),
                                null);
                    }
                    byte[] received = boundedBody(response)
                            .orElseThrow(() -> new InvalidAiResponseException("AI 응답 본문이 1 MiB를 넘는다"));
                    return new Attempt.Ranked(Ranking.fromAi(sent, parse(received), resultLimit));
                });
    }

    /** 본문이 상한을 넘으면 거기서 읽기를 멈추고 빈 값이다. */
    private static Optional<byte[]> boundedBody(ClientHttpResponse response) throws IOException {
        InputStream stream = response.getBody();
        byte[] body = stream.readNBytes(MAX_BODY_BYTES + 1);
        if (body.length <= MAX_BODY_BYTES) {
            return Optional.of(body);
        }
        // 닫지 않으면 응답을 닫을 때 남은 본문을 끝까지 읽는다.
        stream.close();
        return Optional.empty();
    }

    /** 다시 보낼 수 있으면 돌아오고, 아니면 던진다. */
    private void awaitResend(Attempt.Failed failed, int attempt, long startedAt, SendRecheck recheck) {
        Duration wait = switch (retryPolicy.afterFailure(failed.failure(), attempt, elapsedSince(startedAt))) {
            case AiRetryPolicy.Decision.Resend resend -> resend.waitBefore();
            case AiRetryPolicy.Decision.Unavailable _ ->
                throw failure(ErrorCode.RECOMMENDATION_UNAVAILABLE, failed.cause());
            case AiRetryPolicy.Decision.TimedOut _ -> throw failure(ErrorCode.RECOMMENDATION_TIMEOUT, failed.cause());
        };
        pause(wait);
        // 대기가 늦게 끝나 마감을 넘겼으면 확인할 시간이 남지 않은 503이 아니라 시간 초과다.
        if (deadlinePassed(startedAt)) {
            throw new BusinessException(ErrorCode.RECOMMENDATION_TIMEOUT);
        }
        Duration limit = retryPolicy
                .recheckLimit(elapsedSince(startedAt))
                .orElseThrow(() -> new BusinessException(ErrorCode.RECOMMENDATION_UNAVAILABLE));
        requireStillSendable(recheck, limit);
        if (!retryPolicy.fitsAnotherAttempt(elapsedSince(startedAt))) {
            throw new BusinessException(ErrorCode.RECOMMENDATION_UNAVAILABLE);
        }
    }

    /** cause는 서버 로그의 스택에만 남는다. 없으면 null이다. */
    private static BusinessException failure(ErrorCode errorCode, Throwable cause) {
        BusinessException failure = new BusinessException(errorCode);
        if (cause != null) {
            failure.initCause(cause);
        }
        return failure;
    }

    /**
     * 확인은 다른 스레드에서 돌리고 한도까지만 기다린다. 연결 풀 대기나 조회가 얼마나 걸리든 전체 마감을 넘기지 않기 위해서다. 버린 확인은 읽기만 하므로 남는
     * 쓰기가 없다.
     */
    private void requireStillSendable(SendRecheck recheck, Duration limit) {
        Future<Boolean> check = recheckExecutor.submit(() -> recheck.stillSendable(limit));
        Throwable cause = null;
        try {
            if (check.get(limit.toNanos(), TimeUnit.NANOSECONDS)) {
                return;
            }
        } catch (TimeoutException | ExecutionException failed) {
            check.cancel(true);
            cause = failed;
        } catch (InterruptedException interrupted) {
            check.cancel(true);
            Thread.currentThread().interrupt();
            cause = interrupted;
        }
        throw failure(ErrorCode.RECOMMENDATION_UNAVAILABLE, cause);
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

    /**
     * 오류 본문에서 retryable과 code만 읽는다. 한 객체에 같은 키가 두 번 있으면 다시 보내지 않는다. 본문을 읽을 수 없거나 retryable이
     * boolean이 아니면 retryable은 없는 것(null)이다. 읽기 기한이 지난 뒤에 읽을 수 없으면 읽기 timeout이다. code는 로그에 남기므로 정해진
     * 모양만 받는다.
     */
    private ErrorBody errorBody(byte[] body, long attemptStartedAt) {
        try {
            JsonNode root = JsonMapper.shared().readTree(body);
            if (repeatsAKey(body)) {
                return new ErrorBody(false, "UNKNOWN");
            }
            JsonNode retryable = root.get("retryable");
            JsonNode code = root.get("code");
            return new ErrorBody(
                    retryable != null && retryable.isBoolean() ? retryable.asBoolean() : null,
                    code != null
                                    && code.isString()
                                    && AI_CODE.matcher(code.asString()).matches()
                            ? code.asString()
                            : "UNKNOWN");
        } catch (JacksonException unreadable) {
            if (readDeadlinePassed(attemptStartedAt)) {
                throw unreadable;
            }
            return new ErrorBody(null, "UNKNOWN");
        }
    }

    /** 이미 읽힌 본문을 엄격한 읽기만 거절하면 한 객체에 같은 키가 두 번 있는 것이다. */
    private static boolean repeatsAKey(byte[] body) {
        try {
            STRICT_MAPPER.readTree(body);
            return false;
        } catch (JacksonException repeated) {
            return true;
        }
    }

    private record ErrorBody(Boolean retryable, String code) {}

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

        record Failed(AiRetryPolicy.Failure failure, String aiCode, Throwable cause) implements Attempt {}
    }

    /** 필수 키가 없거나 타입이 다르면 계약 위반이다. Jackson의 기본 변환은 문자열 "3"도 숫자로 읽으므로 타입을 직접 확인한다. */
    private static WireResponse parse(byte[] body) {
        JsonNode root = STRICT_MAPPER.readTree(body);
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

    /** 보낸 값과 같은 소문자 하이픈 표기만 받는다. UUID.fromString은 대문자나 자리를 줄인 표기도 읽는다. */
    private static UUID musicId(String value) {
        try {
            UUID musicId = UUID.fromString(value);
            if (musicId.toString().equals(value)) {
                return musicId;
            }
        } catch (IllegalArgumentException notUuid) {
            // 원인 예외의 메시지에는 AI가 보낸 값이 들어 있어 잇지 않는다.
        }
        throw new InvalidAiResponseException("AI 응답의 musicId가 소문자 UUID 표기가 아니다");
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

package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.logging.RequestIdInterceptor;
import com.nsu.capstone.recommendation.eligibility.domain.EligibleMusic;
import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AI 곡 검색(서버 협의 017). wire 타입은 이 패키지 밖에 보이지 않는다. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class AiMusicSearch {

    private static final String PATH = "/internal/v1/recommendations/search";

    private final RestClient restClient;
    private final AiRetryPolicy retryPolicy;
    private final int resultLimit;

    /** 다시 보내기 직전에, 보낸 곡이 지금도 모두 추천에 들어갈 수 있는지 확인한다(02 §5.4). */
    interface SendRecheck {
        boolean stillSendable(Duration limit);
    }

    static AiMusicSearch create(AiSearchProperties properties) {
        AiRetryPolicy retryPolicy = new AiRetryPolicy(
                properties.connectTimeout(),
                properties.readTimeout(),
                properties.totalTimeout(),
                properties.recheckTimeout());
        return new AiMusicSearch(restClient(properties), retryPolicy, properties.resultLimit());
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
        long startedAt = System.nanoTime();
        for (int attempt = 1; ; attempt++) {
            switch (send(body, sent)) {
                case Attempt.Ranked ranked -> {
                    return ranked.ranking();
                }
                case Attempt.Failed failed -> awaitResend(failed.failure(), attempt, startedAt, recheck);
            }
        }
    }

    private Attempt send(WireRequest body, List<EligibleMusic> sent) {
        return restClient
                .post()
                .uri(PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .exchange((request, response) -> {
                    if (!response.getStatusCode().is2xxSuccessful()) {
                        return new Attempt.Failed(new AiRetryPolicy.Failure.HttpError(
                                response.getStatusCode().value(), null, null));
                    }
                    return new Attempt.Ranked(
                            Ranking.fromAi(sent, parse(response.getBody().readAllBytes()), resultLimit));
                });
    }

    /** 다시 보낼 수 있으면 돌아오고, 아니면 던진다. */
    private void awaitResend(AiRetryPolicy.Failure failure, int attempt, long startedAt, SendRecheck recheck) {
        if (!(retryPolicy.afterFailure(failure, attempt, elapsedSince(startedAt))
                instanceof AiRetryPolicy.Decision.Resend)) {
            throw new BusinessException(ErrorCode.RECOMMENDATION_UNAVAILABLE);
        }
        Duration limit = retryPolicy
                .recheckLimit(elapsedSince(startedAt))
                .orElseThrow(() -> new BusinessException(ErrorCode.RECOMMENDATION_UNAVAILABLE));
        if (!recheck.stillSendable(limit)) {
            throw new BusinessException(ErrorCode.RECOMMENDATION_UNAVAILABLE);
        }
    }

    private static Duration elapsedSince(long startedAt) {
        return Duration.ofNanos(System.nanoTime() - startedAt);
    }

    private sealed interface Attempt {
        record Ranked(Ranking ranking) implements Attempt {}

        record Failed(AiRetryPolicy.Failure failure) implements Attempt {}
    }

    private static WireResponse parse(byte[] body) throws IOException {
        JsonNode root = JsonMapper.shared().readTree(body);
        List<WireResult> results = new ArrayList<>();
        for (JsonNode result : root.get("results")) {
            results.add(new WireResult(
                    UUID.fromString(result.get("musicId").asString()),
                    result.get("audioRevision").asLong(),
                    result.get("rank").asInt(),
                    result.get("musicSimilarity").asDouble(),
                    result.get("details")));
        }
        return new WireResponse(root.get("resultVersion").asString(), results);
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

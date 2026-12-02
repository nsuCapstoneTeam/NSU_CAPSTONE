package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.nsu.capstone.recommendation.eligibility.domain.EligibilityCondition;
import com.nsu.capstone.recommendation.eligibility.domain.EligibleMusic;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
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
        search = AiMusicSearch.create(properties(ai.baseUrl()));
    }

    @AfterEach
    void stop() {
        MDC.clear();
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
                    .isEqualTo(JsonMapper.shared()
                            .readTree(
                                    """
                                    {"canonicalText":"대학 축제에 어울리는 곡",
                                     "candidates":[{"musicId":"%s","audioRevision":3},
                                                   {"musicId":"%s","audioRevision":1}]}
                                    """
                                            .formatted(first.musicId(), second.musicId())));
        });
    }

    private static AiSearchProperties properties(String baseUrl) {
        return new AiSearchProperties(
                baseUrl,
                Duration.ofSeconds(2),
                Duration.ofSeconds(5),
                Duration.ofSeconds(20),
                Duration.ofSeconds(1),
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
                        {"musicId":"%s","audioRevision":%d,"rank":%d,"musicSimilarity":%d,"details":null}"""
                                .formatted(
                                        ranked[index].musicId(),
                                        ranked[index].audioRevision(),
                                        index + 1,
                                        90 - index))
                .collect(Collectors.joining(","));
        return "{\"resultVersion\":\"v1\",\"results\":[" + results + "]}";
    }
}

package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.anEmptyMap;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nsu.capstone.StatementCountingConfiguration;
import com.nsu.capstone.StatementLog;
import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.event.domain.EventType;
import com.nsu.capstone.event.domain.Genre;
import com.nsu.capstone.event.domain.MusicConditions;
import com.nsu.capstone.event.recommendation.EventFingerprint;
import com.nsu.capstone.event.repository.EventRepository;
import com.nsu.capstone.global.aiserver.AiServerAuth;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.security.CapturedLogs;
import com.nsu.capstone.music.AudioUrls;
import com.nsu.capstone.music.domain.RightsBasis;
import com.nsu.capstone.recommendation.eligibility.application.EligibilityFilter;
import com.nsu.capstone.recommendation.eligibility.domain.MusicCandidate;
import com.nsu.capstone.trust.profile.application.TrustProfileQueryService;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionExecution;
import org.springframework.transaction.TransactionExecutionListener;
import org.springframework.transaction.support.TransactionTemplate;

/** 추천 생성 `POST /api/v1/events/{eventId}/recommendations`(02 §1~§5). 곡 표는 NSU-89 전이라 대역을 둔다. */
@Import({StatementCountingConfiguration.class, RecommendationApiIntegrationTest.CommitProbeConfiguration.class})
// 풀을 비우는 시험은 연결 대기가 재확인 한도보다 길어야 한도를 본다. 운영 값(1초)이면 한도가 없어도 통과한다.
@TestPropertySource(properties = "spring.datasource.hikari.connection-timeout=30000")
class RecommendationApiIntegrationTest extends EventIntegrationTestBase {

    private static final FakeAiServer AI = startAi();

    /** 서버 협의 017의 AI 오류 본문 모양이다. */
    private static final String RETRYABLE_ERROR = """
            {"code":"MODEL_UNAVAILABLE","message":"Model is loading.","retryable":true,"requestId":"req-example"}""";

    @MockitoBean
    private MusicCatalog catalog;

    /** 매핑 버전이 검증되기 전이라 AI까지 가는 시험만 관문을 연다. */
    @MockitoSpyBean
    private MappingGate mappingGate;

    @Autowired
    private ResultTable results;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private EventRepository events;

    @Autowired
    private StatementLog statements;

    @Autowired
    private StringRedisTemplate redis;

    @MockitoSpyBean
    private RecommendationViews views;

    @MockitoSpyBean
    private AudioUrls audioUrls;

    @MockitoSpyBean
    private TrustProfileQueryService trustProfiles;

    @MockitoSpyBean
    private GenerationLocks locks;

    @Autowired
    private CommitProbe commits;

    private final Map<UUID, MusicCandidate> candidates = new LinkedHashMap<>();
    private final Map<UUID, MusicFacts> facts = new LinkedHashMap<>();

    /** 시험 설정의 DynamicPropertyRegistrar가 AI 주소를 덮어써서, 주소를 바꾸지 않고 검색 빈을 바꿔 끼운다. */
    @TestBean
    private AiMusicSearch aiSearch;

    static AiMusicSearch aiSearch() {
        return AiMusicSearch.create(
                new AiSearchProperties(
                        AI.baseUrl(),
                        Duration.ofSeconds(10),
                        Duration.ofSeconds(10),
                        Duration.ofSeconds(180),
                        Duration.ofSeconds(5),
                        100),
                AiServerAuth.withoutToken());
    }

    @BeforeEach
    void prepareSongs() {
        AI.reset();
        commits.reset();
        when(catalog.activeCandidates()).thenAnswer(invocation -> List.copyOf(candidates.values()));
        when(catalog.facts(anyCollection())).thenAnswer(invocation -> {
            Collection<UUID> asked = invocation.getArgument(0);
            return facts.entrySet().stream()
                    .filter(entry -> asked.contains(entry.getKey()))
                    .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        });
    }

    @Test
    void returnsTheAiRankingOfTheEligibleSongsWithTheirCurrentValues() throws Exception {
        String eventId = registeredId(validBody());
        User artist = eligibleArtist("노을밴드");
        UUID first = song(artist, "첫 곡");
        UUID second = song(artist, "둘째 곡");
        openTheMappingGate();
        AI.respond(200, ranking(Map.entry(second, 91.5), Map.entry(first, 80.0)));

        generate(eventId)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.excludedCount").value(0))
                .andExpect(jsonPath("$.recommendations.length()").value(2))
                .andExpect(jsonPath("$.recommendations[0].rank").value(1))
                .andExpect(jsonPath("$.recommendations[0].musicId").value(second.toString()))
                .andExpect(jsonPath("$.recommendations[0].music.title").value("둘째 곡"))
                .andExpect(jsonPath("$.recommendations[0].artistId")
                        .value(artist.getId().toString()))
                .andExpect(jsonPath("$.recommendations[0].artist.name").value("노을밴드"))
                .andExpect(
                        jsonPath("$.recommendations[0].artist.profileImageUrl").value(nullValue()))
                .andExpect(jsonPath("$.recommendations[0].isNewArtist").value(true))
                .andExpect(jsonPath("$.recommendations[0].availability").value("AVAILABLE"))
                .andExpect(jsonPath("$.recommendations[0].matching.musicSimilarity")
                        .value(92))
                .andExpect(jsonPath("$.recommendations[0].matching.details").value(anEmptyMap()))
                .andExpect(jsonPath("$.recommendations[0].matching.reasons[*].item")
                        .value(contains("MUSIC_SIMILARITY", "ELIGIBILITY")))
                .andExpect(jsonPath("$.recommendations[0].eligibility.passedConditions")
                        .value(contains(
                                "ACCOUNT_ACTIVE",
                                "COPYRIGHT_SATISFIED",
                                "SCHEDULE_AVAILABLE",
                                "REGION_REACHABLE",
                                "BUDGET_WITHIN_RANGE",
                                "PERFORMANCE_TYPE_MATCHED")))
                .andExpect(jsonPath("$.recommendations[0].trustProfile.artistId")
                        .value(artist.getId().toString()))
                .andExpect(jsonPath("$.recommendations[1].musicId").value(first.toString()));

        assertThat(AI.requests()).hasSize(1);
        assertThat(savedSimilarities()).containsExactly(91.5, 80.0);
    }

    @Test
    void savesAndReturnsAnEmptyRecommendationWhenThereIsNoCandidate() throws Exception {
        String eventId = registeredId(validBody());
        when(catalog.activeCandidates()).thenReturn(List.of());

        generate(eventId)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.recommendationId").isString())
                .andExpect(jsonPath("$.createdAt").value("2026-10-18T10:00:00+09:00"))
                .andExpect(jsonPath("$.isEventChanged").value(false))
                .andExpect(jsonPath("$.excludedCount").value(0))
                .andExpect(jsonPath("$.recommendations").isEmpty());

        assertThat(savedResults()).isEqualTo(1);
    }

    /** P2: 재생 스위치(music.playback.enabled)는 기본이 꺼짐이고, 응답은 그 서버 상태를 알려 준다(02 §2.0). */
    @Test
    void tellsThatPlaybackIsOffWhenTheServerSwitchIsOff() throws Exception {
        String eventId = registeredId(validBody());
        when(catalog.activeCandidates()).thenReturn(List.of());

        generate(eventId)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.isPlaybackEnabled").value(false));
    }

    @Test
    void tellsThatPlaybackIsOnWhenTheServerSwitchIsOn() throws Exception {
        String eventId = registeredId(validBody());
        when(catalog.activeCandidates()).thenReturn(List.of());
        doReturn(true).when(audioUrls).isEnabled();

        generate(eventId)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.isPlaybackEnabled").value(true));
    }

    @Test
    void rejectsAnEventIdThatIsNotALowercaseUuid() throws Exception {
        String eventId = registeredId(validBody());

        generate(eventId.toUpperCase(Locale.ROOT))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EVENT_ID"));
    }

    /** 연달아 5건, 3분마다 1건(02 §5.3). 거절되는 요청도 업무 판정 전에 한 건을 쓴다. */
    @Test
    void refusesTheSixthRequestInARowWithTheAccountLimit() throws Exception {
        for (int request = 0; request < 5; request++) {
            generate("not-an-event-id").andExpect(status().isBadRequest());
        }

        generate("not-an-event-id")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"))
                .andExpect(header().string("Retry-After", "180"));
    }

    @Test
    void refusesToGenerateTheSameEventAgainWithinAMinute() throws Exception {
        String eventId = registeredId(validBody());
        generate(eventId).andExpect(status().isCreated());

        generate(eventId)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"))
                .andExpect(header().string("Retry-After", "60"));

        assertThat(savedResults()).isEqualTo(1);
        assertTheGenerationLockIsReleased();
    }

    @Test
    void refusesWithoutCallingTheAiWhileTheKeyphraseMappingIsUnverified() throws Exception {
        String eventId = registeredId(validBody());
        song(eligibleArtist("노을밴드"), "첫 곡");
        closeTheMappingGate();

        generate(eventId)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("RECOMMENDATION_UNAVAILABLE"));

        assertThat(AI.requests()).isEmpty();
        assertThat(savedResults()).isZero();
        assertTheGenerationLockIsReleased();
    }

    @Test
    void failsWithoutCallingTheAiWhenTheCatalogReturnsASongTwice() throws Exception {
        String eventId = registeredId(validBody());
        UUID musicId = song(eligibleArtist("노을밴드"), "첫 곡");
        when(catalog.activeCandidates()).thenReturn(List.of(candidates.get(musicId), candidates.get(musicId)));
        openTheMappingGate();
        AI.respond(200, ranking(Map.entry(musicId, 90.0)));

        generate(eventId)
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_SERVER_ERROR"));

        assertThat(AI.requests()).isEmpty();
        assertThat(savedResults()).isZero();
    }

    /** 다시 보내기 직전에 보낸 곡을 다시 읽는다(ADR recommendation_generation/00 §7). */
    @ParameterizedTest
    @EnumSource(SentSongChange.class)
    void doesNotResendWhenASentSongStopsBeingEligible(SentSongChange change) throws Exception {
        String eventId = registeredId(validBody());
        User artist = eligibleArtist("노을밴드");
        UUID musicId = song(artist, "첫 곡");
        openTheMappingGate();
        AI.reply(exchange -> {
            apply(change, musicId, artist);
            FakeAiServer.write(exchange, 503, RETRYABLE_ERROR);
        });
        AI.respond(200, ranking(Map.entry(musicId, 90.0)));

        generate(eventId)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("RECOMMENDATION_UNAVAILABLE"));

        assertThat(AI.requests()).hasSize(1);
        assertThat(savedResults()).isZero();
    }

    private enum SentSongChange {
        DELETED,
        REVISED,
        RECOMMENDATION_DISABLED,
        RIGHTS_SUSPENDED,
        ACCOUNT_SUSPENDED
    }

    private void apply(SentSongChange change, UUID musicId, User artist) {
        switch (change) {
            case DELETED -> facts.put(musicId, changed(facts.get(musicId), true, 1, false, true));
            case REVISED -> facts.put(musicId, changed(facts.get(musicId), false, 2, false, true));
            case RECOMMENDATION_DISABLED -> facts.put(musicId, changed(facts.get(musicId), false, 1, false, false));
            case RIGHTS_SUSPENDED -> facts.put(musicId, changed(facts.get(musicId), false, 1, true, true));
            case ACCOUNT_SUSPENDED ->
                jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", artist.getId());
        }
    }

    private static MusicFacts changed(
            MusicFacts before, boolean deleted, long activeRevision, boolean suspended, boolean recommendationEnabled) {
        return new MusicFacts(
                before.musicId(),
                before.artistId(),
                before.title(),
                deleted,
                OptionalLong.of(activeRevision),
                before.rightsBasis(),
                suspended,
                recommendationEnabled,
                before.artistActivatedAt());
    }

    @Test
    void resendsTheSameSongsWhenTheyAreStillEligible() throws Exception {
        String eventId = registeredId(validBody());
        UUID musicId = song(eligibleArtist("노을밴드"), "첫 곡");
        openTheMappingGate();
        AI.respond(503, RETRYABLE_ERROR);
        AI.respond(200, ranking(Map.entry(musicId, 90.0)));

        generate(eventId)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.recommendations.length()").value(1));

        assertThat(AI.requests()).hasSize(2);
        assertThat(AI.requests().get(1).body()).isEqualTo(AI.requests().get(0).body());
    }

    /** AI를 기다리는 동안 바뀐 곡은 저장하지 않는다(02 §1.2). 응답에서 빼는 것과 달리 excludedCount에 들지 않는다. */
    @Test
    void doesNotSaveASongThatChangedWhileTheAiWasRanking() throws Exception {
        String eventId = registeredId(validBody());
        User artist = eligibleArtist("노을밴드");
        UUID revised = song(artist, "바뀌는 곡");
        UUID kept = song(artist, "남는 곡");
        openTheMappingGate();
        String body = ranking(Map.entry(revised, 91.5), Map.entry(kept, 80.0));
        AI.reply(exchange -> {
            apply(SentSongChange.REVISED, revised, artist);
            FakeAiServer.write(exchange, 200, body);
        });

        generate(eventId)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.excludedCount").value(0))
                .andExpect(jsonPath("$.recommendations.length()").value(1))
                .andExpect(jsonPath("$.recommendations[0].rank").value(1))
                .andExpect(jsonPath("$.recommendations[0].musicId").value(kept.toString()));

        assertThat(jdbcTemplate.queryForList(
                        "SELECT music_id::text || ':' || rank FROM recommendation_result_items", String.class))
                .containsExactly(kept + ":1");
    }

    /** 사용자 잠금이 두 번째 요청을 AI 전에 막는다. 행사가 달라도 같다(02 §5.1). */
    @Test
    void refusesASecondGenerationOfTheSameUserWhileTheFirstIsRanking() throws Exception {
        String first = registeredId(validBody());
        String second = registeredId(validBody());
        seedResultsToday(4);
        HeldRanking held = holdTheFirstRanking(song(eligibleArtist("노을밴드"), "첫 곡"));

        int firstStatus = statusOfTheFirstHeldWhile(first, held, () -> {
            generate(second)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("RECOMMENDATION_IN_PROGRESS"));
            assertThat(savedResults()).isEqualTo(4);
        });

        assertThat(firstStatus).isEqualTo(201);
        assertThat(AI.requests()).hasSize(1);
        assertThat(savedResults()).isEqualTo(5);
    }

    /** 첫 AI 호출만 붙잡는다. 그 뒤의 호출은 바로 응답한다. */
    private HeldRanking holdTheFirstRanking(UUID musicId) {
        openTheMappingGate();
        HeldRanking held = new HeldRanking(new CountDownLatch(1), new CountDownLatch(1));
        String body = ranking(Map.entry(musicId, 90.0));
        AI.reply(exchange -> {
            held.called().countDown();
            held.released().await(20, TimeUnit.SECONDS);
            FakeAiServer.write(exchange, 200, body);
        });
        AI.respond(200, body);
        return held;
    }

    /** 첫 요청을 AI에 붙잡아 둔 채 {@code meanwhile}을 하고, 풀어 준 뒤 첫 요청의 상태를 돌려준다. */
    private int statusOfTheFirstHeldWhile(String eventId, HeldRanking held, Meanwhile meanwhile) throws Exception {
        return responseOfTheFirstHeldWhile(eventId, held, meanwhile).getStatus();
    }

    private MockHttpServletResponse responseOfTheFirstHeldWhile(String eventId, HeldRanking held, Meanwhile meanwhile)
            throws Exception {
        try (ExecutorService requests = Executors.newSingleThreadExecutor()) {
            Future<MockHttpServletResponse> first =
                    requests.submit(() -> generate(eventId).andReturn().getResponse());
            try {
                held.awaitFirstCall();
                meanwhile.run();
            } finally {
                held.answer();
            }
            return first.get(30, TimeUnit.SECONDS);
        }
    }

    private interface Meanwhile {
        void run() throws Exception;
    }

    private record HeldRanking(CountDownLatch called, CountDownLatch released) {

        void awaitFirstCall() throws InterruptedException {
            assertThat(called.await(10, TimeUnit.SECONDS)).isTrue();
        }

        void answer() {
            released.countDown();
        }
    }

    /** 다음 요청이 방금 저장된 결과까지 세도록 커밋까지 쥐고, 조립하는 동안은 다음 생성을 막지 않는다(02 §5.1). */
    @Test
    void holdsTheLockUntilTheResultIsCommittedAndReleasesItBeforeAssembling() throws Exception {
        String eventId = registeredId(validBody());
        UUID musicId = song(eligibleArtist("노을밴드"), "첫 곡");
        openTheMappingGate();
        AtomicBoolean heldAtCommit = new AtomicBoolean();
        AtomicBoolean heldWhileAssembling = new AtomicBoolean(true);
        String body = ranking(Map.entry(musicId, 90.0));
        AI.reply(exchange -> {
            commits.afterNextWrite(() -> heldAtCommit.set(redis.hasKey(generationLockKey())));
            FakeAiServer.write(exchange, 200, body);
        });
        doAnswer(invocation -> {
                    heldWhileAssembling.set(redis.hasKey(generationLockKey()));
                    return invocation.callRealMethod();
                })
                .when(views)
                .assemble(any(), any());

        generate(eventId).andExpect(status().isCreated());

        assertThat(heldAtCommit).isTrue();
        assertThat(heldWhileAssembling).isFalse();
        assertTheGenerationLockIsReleased();
    }

    /** 커밋 명령이 실패하면 저장됐는지 모른다. 그동안 다음 생성이 AI를 다시 부르지 않게 잠금을 풀지 않는다(02 §5.1). */
    @ParameterizedTest(name = "커밋이 Error로 죽음 = {0}")
    @ValueSource(booleans = {false, true})
    void keepsTheLockWhenTheOutcomeOfTheCommitIsUnknown(boolean dies) throws Exception {
        String eventId = registeredId(validBody());
        UUID musicId = song(eligibleArtist("노을밴드"), "첫 곡");
        openTheMappingGate();
        String body = ranking(Map.entry(musicId, 90.0));
        AI.reply(exchange -> {
            commits.beforeNextWrite(() -> {
                if (dies) {
                    throw new Error("커밋 중 Error를 흉내 낸다");
                }
                throw new IllegalStateException("커밋 실패를 흉내 낸다");
            });
            FakeAiServer.write(exchange, 200, body);
        });

        try (CapturedLogs logs = CapturedLogs.of(Recommendations.class)) {
            generate(eventId)
                    .andExpect(status().isInternalServerError())
                    .andExpect(jsonPath("$.code").value("INTERNAL_SERVER_ERROR"));

            assertThat(logs.linesStartingWith("추천 결과 저장의"))
                    .containsExactly("WARN 추천 결과 저장의 커밋 결과를 알 수 없어 생성 잠금을 만료 시간까지 둔다");
        }
        assertThat(redis.getExpire(generationLockKey(), TimeUnit.MILLISECONDS)).isPositive();
        generate(eventId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RECOMMENDATION_IN_PROGRESS"));
    }

    /** 잠금이 만료된 뒤 들어온 요청은 AI를 함께 부른다. 마지막 한 번은 저장할 때의 재확인이 지킨다(02 §5.2). */
    @Test
    void letsOnlyOneOfTwoRequestsRankingTogetherTakeTheLastTurnOfTheDay() throws Exception {
        String first = registeredId(validBody());
        String second = registeredId(validBody());
        seedResultsToday(4);
        HeldRanking held = holdTheFirstRanking(song(eligibleArtist("노을밴드"), "첫 곡"));

        int firstStatus = statusOfTheFirstHeldWhile(first, held, () -> {
            expireTheGenerationLock();
            generate(second).andExpect(status().isCreated());
        });

        assertThat(firstStatus).isEqualTo(429);
        assertThat(AI.requests()).hasSize(2);
        assertThat(savedResults()).isEqualTo(5);
    }

    /** 잠금은 한 번에 하나만 저장하게 하지 않는다. 한도 안이면 겹친 두 생성이 모두 저장되고 각각 횟수에 든다(02 §5.1). */
    @Test
    void savesBothGenerationsWithinTheLimitWhenTheLockExpiresWhileTheFirstIsRanking() throws Exception {
        String first = registeredId(validBody());
        String second = registeredId(validBody());
        UUID earlier = seedResultsToday(3);
        HeldRanking held = holdTheFirstRanking(song(eligibleArtist("노을밴드"), "첫 곡"));

        int firstStatus = statusOfTheFirstHeldWhile(first, held, () -> {
            expireTheGenerationLock();
            generate(second).andExpect(status().isCreated());
        });

        assertThat(firstStatus).isEqualTo(201);
        assertThat(savedResults()).isEqualTo(5);
        generate(earlier.toString()).andExpect(status().isTooManyRequests());
    }

    /** 같은 행사의 두 요청이 모두 AI 전 검사를 통과해도, 저장할 때의 재확인이 1분 간격을 지킨다(02 §5.2). */
    @Test
    void savesOnlyOneOfTwoGenerationsOfTheSameEventWhenTheLockExpiresWhileTheFirstIsRanking() throws Exception {
        String eventId = registeredId(validBody());
        HeldRanking held = holdTheFirstRanking(song(eligibleArtist("노을밴드"), "첫 곡"));

        MockHttpServletResponse first = responseOfTheFirstHeldWhile(eventId, held, () -> {
            expireTheGenerationLock();
            generate(eventId).andExpect(status().isCreated());
        });

        assertThat(first.getStatus()).isEqualTo(429);
        assertThat(first.getHeader("Retry-After")).isEqualTo("60");
        assertThat(AI.requests()).hasSize(2);
        assertThat(savedResults()).isEqualTo(1);
        assertTheGenerationLockIsReleased();
    }

    /** Spring Boot가 트랜잭션 관리자에 붙이는 listener다. 다음에 커밋하는 쓰기 트랜잭션에 한 번 끼어든다. */
    static class CommitProbe implements TransactionExecutionListener {

        private final AtomicReference<Runnable> beforeWrite = new AtomicReference<>();
        private final AtomicReference<Runnable> afterWrite = new AtomicReference<>();

        /** 던지면 커밋 명령이 실패한 것과 같다. */
        void beforeNextWrite(Runnable probe) {
            beforeWrite.set(probe);
        }

        void afterNextWrite(Runnable probe) {
            afterWrite.set(probe);
        }

        void reset() {
            beforeWrite.set(null);
            afterWrite.set(null);
        }

        @Override
        public void beforeCommit(TransactionExecution transaction) {
            runOnce(beforeWrite, transaction);
        }

        @Override
        public void afterCommit(TransactionExecution transaction, Throwable commitFailure) {
            runOnce(afterWrite, transaction);
        }

        private static void runOnce(AtomicReference<Runnable> next, TransactionExecution transaction) {
            if (!transaction.isReadOnly()) {
                Runnable probe = next.getAndSet(null);
                if (probe != null) {
                    probe.run();
                }
            }
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class CommitProbeConfiguration {

        @Bean
        CommitProbe commitProbe() {
            return new CommitProbe();
        }
    }

    /** 오늘 이미 받은 결과를 다른 행사에 넣고 그 행사의 id를 돌려준다. */
    private UUID seedResultsToday(int count) throws Exception {
        UUID earlier = UUID.fromString(registeredId(validBody()));
        for (int hoursAgo = count; hoursAgo >= 1; hoursAgo--) {
            seedResult(earlier, NOW.minus(Duration.ofHours(hoursAgo)));
        }
        return earlier;
    }

    /** 생성 중인 요청의 잠금이 만료된 상태를 만든다. 시연 Redis가 재시작한 경우와 같다. */
    private void expireTheGenerationLock() {
        assertThat(redis.delete(generationLockKey())).isTrue();
    }

    /** 실패한 생성도 잠금을 풀어, 다음 요청이 만료를 기다리지 않는다(02 §5.1). */
    private void assertTheGenerationLockIsReleased() {
        assertThat(redis.hasKey(generationLockKey())).isFalse();
    }

    private String generationLockKey() {
        return generationLockKey(partner);
    }

    private static String generationLockKey(User requester) {
        return "recommendation-lock:EVENT_GENERATION:" + requester.getId();
    }

    /** DB 기본 격리 수준이 {@code REPEATABLE READ}여도 잠금을 기다린 저장은 앞 저장이 커밋한 결과를 센다(ADR recommendation_generation/00 §4.2). */
    @Test
    void stopsAtTheDailyLimitWhenTheDatabaseDefaultsToRepeatableRead() throws Exception {
        String first = registeredId(validBody());
        String second = registeredId(validBody());
        seedResultsToday(4);
        UUID musicId = song(eligibleArtist("노을밴드"), "첫 곡");
        openTheMappingGate();
        AI.respond(200, ranking(Map.entry(musicId, 90.0)));

        try (ExecutorService requests = Executors.newFixedThreadPool(2)) {
            // 바꾸다 실패해도 아래 finally가 되돌리게 try 안에서 바꾼다.
            useDefaultIsolation("= 'repeatable read'");
            assertThat(jdbcTemplate.queryForObject("SHOW default_transaction_isolation", String.class))
                    .isEqualTo("repeatable read");
            // 두 저장이 모두 요청자 잠금을 기다리기 시작한 뒤에 풀어, 어느 쪽도 앞 저장의 커밋 뒤에 기다리기 시작하지 않게 한다.
            List<Future<Integer>> saves = new TransactionTemplate(transactionManager).execute(status -> {
                results.lockRequester(partner.getId());
                Future<Integer> one = requests.submit(() -> statusOfGenerating(first));
                awaitWaitingAdvisoryLocks(1);
                // 같은 사용자의 두 번째 요청이 AI까지 가려면 첫 요청의 생성 잠금이 만료돼야 한다.
                expireTheGenerationLock();
                Future<Integer> other = requests.submit(() -> statusOfGenerating(second));
                awaitWaitingAdvisoryLocks(2);
                return List.of(one, other);
            });

            assertThat(List.of(
                            saves.get(0).get(30, TimeUnit.SECONDS), saves.get(1).get(30, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 429);
        } finally {
            useDefaultIsolation("TO DEFAULT");
        }
        assertThat(savedResults()).isEqualTo(5);
        assertTheGenerationLockIsReleased();
    }

    /**
     * 이 DB의 기본 격리 수준을 바꾸고, 풀의 연결을 새로 열게 한다.
     *
     * <p>연결을 모두 빌린 뒤에 비운다. 풀은 최대 크기를 넘겨 연결을 만들지 않으므로, 모두 빌린 동안에는 바꾸기 전 설정으로 만들던
     * 연결이 없다. 바로 비우면 그런 연결이 비운 뒤에 풀에 들어와 남아, 다음 시험이 바뀐 격리 수준을 물려받는다.
     *
     * <p>모두 빌리지 못해도 비운 뒤 예외를 던진다. 비우지 않으면 바꾸기 전 격리 수준의 연결이 풀에 남아 뒤 시험이 받는다.
     */
    private void useDefaultIsolation(String setting) throws SQLException, IOException {
        String database = jdbcTemplate.queryForObject("SELECT current_database()", String.class);
        jdbcTemplate.execute("ALTER DATABASE \"" + database + "\" SET default_transaction_isolation " + setting);
        HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
        List<Connection> borrowed = new ArrayList<>();
        try {
            borrowAll(pool, borrowed);
        } finally {
            pool.getHikariPoolMXBean().softEvictConnections();
            for (Connection connection : borrowed) {
                connection.close();
            }
        }
    }

    private void awaitWaitingAdvisoryLocks(int expected) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        int waiting = 0;
        while (waiting < expected && System.nanoTime() < deadline) {
            waiting = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted", Integer.class);
            // 다 모이면 바로 돌아간다. 더 쉬면 먼저 기다린 요청의 lock_timeout이 지날 수 있다.
            if (waiting < expected) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
            }
        }
        assertThat(waiting).isEqualTo(expected);
    }

    private int statusOfGenerating(String eventId) throws Exception {
        return generate(eventId).andReturn().getResponse().getStatus();
    }

    /** 곡이 없는 결과 한 건을 그 시각에 만든 것으로 저장한다. */
    private void seedResult(UUID eventId, Instant createdAt) {
        ResultDraft draft = new ResultDraft(
                uuidV7Generator.generate(),
                eventId,
                partner.getId(),
                new MusicConditions(EventType.CONCERT, List.of(Genre.POP), null, null, null),
                "a concert song",
                1,
                new EventFingerprint("a".repeat(64)),
                Ranking.empty());
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> results.insert(draft, createdAt));
    }

    /** 저장 INSERT의 FK 검사는 행사 행의 {@code FOR UPDATE}를 기다린다. 3초를 넘기면 저장하지 않는다. */
    @Test
    void givesUpSavingWhenARowLockIsNotReleasedWithinThreeSeconds() throws Exception {
        String eventId = registeredId(validBody());
        try (ExecutorService requests = Executors.newSingleThreadExecutor()) {
            Future<MockHttpServletResponse> response = new TransactionTemplate(transactionManager).execute(status -> {
                jdbcTemplate.queryForList("SELECT id FROM events WHERE id = CAST(? AS uuid) FOR UPDATE", eventId);
                Future<MockHttpServletResponse> request =
                        requests.submit(() -> generate(eventId).andReturn().getResponse());
                waitAtMost(request, Duration.ofSeconds(6));
                return request;
            });

            assertThat(response.get(10, TimeUnit.SECONDS).getStatus()).isEqualTo(503);
            assertThat(response.get().getContentAsString()).contains("RECOMMENDATION_UNAVAILABLE");
        }
        assertThat(savedResults()).isZero();
        assertTheGenerationLockIsReleased();
    }

    /**
     * 탈퇴(users 행 FOR UPDATE → 행사의 고유 키 칸 UPDATE)와 저장(행사 FOR KEY SHARE → users 대기)이 서로 기다리지 않아야 한다.
     * 저장이 INSERT 전에 요청자 행을 먼저 잠그면 행사 잠금을 쥔 채 기다리는 일이 없다(PR 428 리뷰 P2-1).
     */
    @Test
    void doesNotDeadlockWithAWithdrawalThatClearsTheEventKeyWhileSaving() throws Exception {
        String eventId = registeredId(validBody());
        try (ExecutorService requests = Executors.newSingleThreadExecutor()) {
            Future<MockHttpServletResponse> response = new TransactionTemplate(transactionManager).execute(status -> {
                jdbcTemplate.queryForList("SELECT id FROM users WHERE id = ? FOR UPDATE", partner.getId());
                int holderPid = jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class);
                Future<MockHttpServletResponse> request =
                        requests.submit(() -> generate(eventId).andReturn().getResponse());
                awaitBlockedBy(holderPid, request);
                // 잠금 강도를 명시한다. 저장이 행사 행을 먼저 쥐었다면 여기서 서로 기다려 교착이 난다.
                jdbcTemplate.queryForList("SELECT id FROM events WHERE id = CAST(? AS uuid) FOR UPDATE", eventId);
                jdbcTemplate.update(
                        "UPDATE events SET idempotency_key = NULL, request_hash = NULL WHERE id = CAST(? AS uuid)",
                        eventId);
                return request;
            });

            assertThat(response.get(10, TimeUnit.SECONDS).getStatus()).isEqualTo(201);
        }
        assertThat(savedResults()).isEqualTo(1);
    }

    /** 잠금을 쥔 연결({@code holderPid})이 다른 연결을 막을 때까지 기다린다. 요청이 먼저 끝나면 시험이 잘못된 것이다. */
    private void awaitBlockedBy(int holderPid, Future<?> request) {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        // 잠금을 쥔 트랜잭션과 따로 자동 커밋 연결로 조회해 매번 새 상태를 읽는다.
        try (Connection observer = dataSource.getConnection();
                PreparedStatement blocked = observer.prepareStatement(
                        "SELECT count(*) FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))")) {
            while (System.nanoTime() < deadline) {
                blocked.setInt(1, holderPid);
                try (ResultSet rows = blocked.executeQuery()) {
                    rows.next();
                    if (rows.getInt(1) >= 1) {
                        return;
                    }
                }
                assertThat(request.isDone()).as("잠금을 기다리지 않고 끝났다").isFalse();
                Thread.sleep(20);
            }
        } catch (SQLException failed) {
            throw new IllegalStateException(failed);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
        throw new AssertionError("요청이 잠금을 기다리지 않았다");
    }

    private static void waitAtMost(Future<?> request, Duration limit) {
        try {
            request.get(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException stillWaiting) {
            // 잠금을 풀어 요청이 끝나게 한다.
        } catch (InterruptedException | ExecutionException failed) {
            throw new IllegalStateException(failed);
        }
    }

    /** 결과는 저장하고 응답만 저장 시점의 행사 상태에 맞춘다(03 §8.4). 버리면 생성 중 삭제로 하루 횟수를 피한다. */
    @Test
    void savesButAnswersNotFoundWhenTheEventIsDeletedWhileTheAiIsRanking() throws Exception {
        String eventId = registeredId(validBody());
        UUID musicId = song(eligibleArtist("노을밴드"), "첫 곡");
        openTheMappingGate();
        String body = ranking(Map.entry(musicId, 90.0));
        AI.reply(exchange -> {
            deleteEvent(eventId);
            FakeAiServer.write(exchange, 200, body);
        });

        generate(eventId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));

        assertThat(AI.requests()).hasSize(1);
        assertThat(savedResults()).isEqualTo(1);
        assertTheGenerationLockIsReleased();
    }

    private void deleteEvent(String eventId) throws IOException {
        try {
            mockMvc.perform(delete("/api/v1/events/{eventId}", eventId).header("Authorization", bearer(partner)))
                    .andExpect(status().isNoContent());
        } catch (Exception failed) {
            throw new IOException("행사를 삭제하지 못했다", failed);
        }
    }

    /** 곡 읽기와 일정 읽기 사이에 커밋된 변경은 보지 않는다(ADR recommendation_generation/00 §13.1). */
    @Test
    void judgesTheCandidatesAgainstOneSnapshot() throws Exception {
        String eventId = registeredId(validBody());
        User artist = eligibleArtist("노을밴드");
        UUID musicId = song(artist, "첫 곡");
        jdbcTemplate.update("DELETE FROM artist_schedules WHERE user_id = ?", artist.getId());
        when(catalog.activeCandidates()).thenAnswer(invocation -> {
            // 실제 곡 읽기처럼 이 트랜잭션의 첫 조회가 스냅숏을 정한다.
            jdbcTemplate.queryForList("SELECT 1");
            commitOnAnotherConnection(() -> addAvailableSchedule(artist));
            return List.copyOf(candidates.values());
        });
        openTheMappingGate();
        AI.respond(200, ranking(Map.entry(musicId, 90.0)));

        generate(eventId)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.recommendations").isEmpty());

        assertThat(AI.requests()).isEmpty();
    }

    /** 변경이 예외로 끝나거나 10초 안에 끝나지 않으면 던진다. */
    private static void commitOnAnotherConnection(Runnable change)
            throws InterruptedException, ExecutionException, TimeoutException {
        FutureTask<Void> task = new FutureTask<>(change, null);
        Thread.ofPlatform().daemon().start(task);
        task.get(10, TimeUnit.SECONDS);
    }

    /** 곡 읽기와 프로필 읽기 사이에 커밋된 변경은 보지 않는다(ADR recommendation_generation/00 §10.2). */
    @Test
    void assemblesTheResponseFromOneSnapshot() throws Exception {
        String eventId = registeredId(validBody());
        User artist = eligibleArtist("노을밴드");
        UUID musicId = song(artist, "첫 곡");
        openTheMappingGate();
        String body = ranking(Map.entry(musicId, 90.0));
        AI.reply(exchange -> {
            jdbcTemplate.update("DELETE FROM artist_profiles WHERE user_id = ?", artist.getId());
            FakeAiServer.write(exchange, 200, body);
        });
        when(catalog.facts(anyCollection())).thenAnswer(invocation -> {
            // 결과가 저장된 뒤의 곡 읽기는 응답 조립이다. 이 조회가 조립 트랜잭션의 스냅숏을 정한다.
            if (savedResults() == 1) {
                commitOnAnotherConnection(() -> addProfile(artist, "노을밴드"));
            }
            return Map.of(musicId, facts.get(musicId));
        });

        generate(eventId)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.excludedCount").value(1))
                .andExpect(jsonPath("$.recommendations").isEmpty());
    }

    /** Eligibility 필터의 로그는 개수만 남겨, 이 값이 없으면 어느 요청의 것인지 알 수 없다. */
    @Test
    void tagsTheLogsOfAGenerationWithTheEventId() throws Exception {
        String eventId = registeredId(validBody());
        ListAppender<ILoggingEvent> logged = new ListAppender<>() {
            @Override
            protected void append(ILoggingEvent event) {
                // MDC는 처음 읽을 때 담기므로 남기는 시점에 고정한다.
                event.prepareForDeferredProcessing();
                super.append(event);
            }
        };
        logged.start();
        Logger filterLog = (Logger) LoggerFactory.getLogger(EligibilityFilter.class);
        filterLog.addAppender(logged);
        try {
            generate(eventId).andExpect(status().isCreated());
        } finally {
            filterLog.detachAppender(logged);
        }

        assertThat(logged.list)
                .isNotEmpty()
                .allSatisfy(line -> assertThat(line.getMDCPropertyMap()).containsEntry("eventId", eventId));
        assertThat(MDC.get("eventId")).isNull();
    }

    /** AI 응답은 수십 초가 걸릴 수 있다. 그동안 연결을 잡으면 몇 건의 생성만으로 풀이 바닥난다. */
    @Test
    void holdsNoDbConnectionWhileWaitingForTheAi() throws Exception {
        String eventId = registeredId(validBody());
        UUID musicId = song(eligibleArtist("노을밴드"), "첫 곡");
        openTheMappingGate();
        HikariPoolMXBean pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
        int before = pool.getActiveConnections();
        AtomicInteger whileWaiting = new AtomicInteger(-1);
        String body = ranking(Map.entry(musicId, 90.0));
        AI.reply(exchange -> {
            whileWaiting.set(pool.getActiveConnections());
            FakeAiServer.write(exchange, 200, body);
        });

        generate(eventId).andExpect(status().isCreated());

        assertThat(whileWaiting.get()).isEqualTo(before);
    }

    /** 행사 수정·취소가 잡는 잠금이다. 결과 INSERT의 외래 키 검사가 이를 기다리면 그동안의 생성이 503이 된다. */
    @Test
    void savesWhileAnotherTransactionHoldsTheEventWriteLock() throws Exception {
        String eventId = registeredId(validBody());
        try (ExecutorService requests = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                events.findWithLockByIdAndEventPartnerIdAndDeletedAtIsNull(UUID.fromString(eventId), partner.getId())
                        .orElseThrow();
                Future<MockHttpServletResponse> request =
                        requests.submit(() -> generate(eventId).andReturn().getResponse());
                waitAtMost(request, Duration.ofSeconds(10));
                assertThat(request.state()).isEqualTo(Future.State.SUCCESS);
                assertThat(request.resultNow().getStatus()).isEqualTo(201);
            });
        }
        assertThat(savedResults()).isEqualTo(1);
    }

    /** 연결 풀이 바닥나면 재확인은 연결을 기다린다. 그 대기가 재확인 한도를 넘으면 생성의 전체 마감을 지킬 수 없다. */
    @Test
    void answersWithinTheRecheckLimitWhenTheConnectionPoolIsExhausted() throws Exception {
        String eventId = registeredId(validBody());
        UUID musicId = song(eligibleArtist("노을밴드"), "첫 곡");
        openTheMappingGate();
        HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
        List<Connection> borrowed = new CopyOnWriteArrayList<>();
        AI.reply(exchange -> {
            borrowAll(pool, borrowed);
            FakeAiServer.write(exchange, 503, RETRYABLE_ERROR);
        });
        AI.respond(200, ranking(Map.entry(musicId, 90.0)));

        long startedAt = System.nanoTime();
        try {
            generate(eventId)
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("RECOMMENDATION_UNAVAILABLE"));
        } finally {
            for (Connection connection : borrowed) {
                connection.close();
            }
        }

        // 재확인 한도 5초보다 길고, 이 클래스의 연결 대기 상한 30초보다 짧다.
        assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofSeconds(20));
        assertThat(AI.requests()).hasSize(1);
        assertThat(savedResults()).isZero();
    }

    private static void borrowAll(HikariDataSource pool, List<Connection> borrowed) throws IOException {
        try {
            while (borrowed.size() < pool.getMaximumPoolSize()) {
                borrowed.add(pool.getConnection());
            }
        } catch (SQLException failed) {
            throw new IOException("연결 풀을 비우지 못했다", failed);
        }
    }

    /** 곡이 늘어도 아티스트마다 조회를 늘리지 않는다(ADR recommendation_generation/00 §13.1). */
    @Test
    void usesTheSameNumberOfStatementsForOneArtistAndForTwenty() throws Exception {
        openTheMappingGate();

        long forOne = statementsOfGenerating(1);
        candidates.clear();
        facts.clear();
        long forTwenty = statementsOfGenerating(20);

        assertThat(forTwenty).isEqualTo(forOne);
    }

    /** 아티스트마다 곡 하나를 두고 새 행사로 생성해, 모두 응답에 담긴 요청의 SQL 문장 수를 돌려준다. */
    private long statementsOfGenerating(int artists) throws Exception {
        String eventId = registeredId(validBody());
        List<Map.Entry<UUID, Double>> ranked = IntStream.range(0, artists)
                .mapToObj(index -> Map.entry(song(eligibleArtist("밴드 " + index), "곡 " + index), 90.0 - index))
                .toList();
        AI.reset();
        @SuppressWarnings("unchecked")
        Map.Entry<UUID, Double>[] entries = ranked.toArray(Map.Entry[]::new);
        AI.respond(200, ranking(entries));
        statements.clear();

        generate(eventId)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.recommendations.length()").value(artists));

        return statements.count();
    }

    @Test
    void answersUnavailableAndSavesNothingWhenTheAiFailsTwice() throws Exception {
        String eventId = registeredId(validBody());
        song(eligibleArtist("노을밴드"), "첫 곡");
        openTheMappingGate();
        AI.respond(503, RETRYABLE_ERROR);

        generate(eventId)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("RECOMMENDATION_UNAVAILABLE"));

        assertThat(AI.requests()).hasSize(2);
        assertThat(savedResults()).isZero();
        assertTheGenerationLockIsReleased();
    }

    @Test
    void answersTimeoutAndSavesNothingWhenTheAiDoesNotAnswer() throws Exception {
        assertTimesOutWithoutSaving(exchange -> FakeAiServer.stall());
    }

    private void assertTimesOutWithoutSaving(FakeAiServer.Reply reply) throws Exception {
        String eventId = registeredId(validBody());
        UUID musicId = song(eligibleArtist("노을밴드"), "첫 곡");
        openTheMappingGate();
        AI.reply(reply);
        AI.respond(200, ranking(Map.entry(musicId, 90.0)));

        generate(eventId)
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.code").value("RECOMMENDATION_TIMEOUT"));

        assertThat(AI.requests()).hasSize(1);
        assertThat(savedResults()).isZero();
        assertTheGenerationLockIsReleased();
        // 504 뒤에는 바로 다음 요청이 AI를 다시 부른다. AI 서버의 첫 추론과 겹칠 수 있는 것은 경계다(ADR recommendation_generation/02).
        generate(eventId).andExpect(status().isCreated());
        assertThat(AI.requests()).hasSize(2);
    }

    @Test
    void answersTimeoutAndSavesNothingWhenTheAiStopsInTheMiddleOfTheBody() throws Exception {
        assertTimesOutWithoutSaving(exchange -> FakeAiServer.writeThenStall(exchange, 200, "{\"resultVersion\":"));
    }

    /** 잠금을 걸 수 없으면 AI를 부르지 않는다(02 §5.1). Redis가 실패하는 경로는 {@code GenerationLocksIntegrationTest}가 본다. */
    @Test
    void answersUnavailableWithoutCallingTheAiWhenTheLockCannotBeTaken() throws Exception {
        String eventId = registeredId(validBody());
        UUID musicId = song(eligibleArtist("노을밴드"), "첫 곡");
        openTheMappingGate();
        AI.respond(200, ranking(Map.entry(musicId, 90.0)));
        doThrow(new BusinessException(ErrorCode.RECOMMENDATION_UNAVAILABLE))
                .when(locks)
                .acquire(partner.getId());

        generate(eventId)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("RECOMMENDATION_UNAVAILABLE"));

        assertThat(AI.requests()).isEmpty();
        assertThat(savedResults()).isZero();
    }

    /** 권한과 행사 상태를 잠금보다 먼저 본다(02 §5.2). 거절은 걸려 있는 잠금을 건드리지 않는다. */
    @Test
    void answersWithThePermissionAndEventStateBeforeLookingAtTheLock() throws Exception {
        String cancelled = registeredId(validBody());
        cancelEvent(cancelled);
        String open = registeredId(validBody());
        User stranger = newUser(UserRole.EVENT_PARTNER, "stranger@example.com");
        redis.opsForValue().set(generationLockKey(partner), "another-request", Duration.ofMinutes(1));
        redis.opsForValue().set(generationLockKey(stranger), "another-request", Duration.ofMinutes(1));

        generate(cancelled)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_CANCELLED"));
        generateAs(stranger, open)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        generate(UUID.randomUUID().toString())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));
        // 행사 시작(11-06 18:00, Asia/Seoul) 1초 뒤
        clock.set(Instant.parse("2026-11-06T09:00:01Z"));
        generate(open)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_ALREADY_STARTED"));

        assertThat(redis.opsForValue().get(generationLockKey(partner))).isEqualTo("another-request");
        assertThat(redis.opsForValue().get(generationLockKey(stranger))).isEqualTo("another-request");
    }

    /** 계정별 한도는 권한 판정보다 먼저 센다(02 §5). */
    @Test
    void countsForbiddenAndHiddenEventsAgainstTheAccountLimit() throws Exception {
        String publicId = registeredId(validBody());
        Map<String, Object> hidden = validBody();
        hidden.put("visibility", "PRIVATE");
        String privateId = registeredId(hidden);
        User artist = newUser(UserRole.ARTIST, "artist@example.com");

        generateAs(artist, privateId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));
        for (int request = 0; request < 4; request++) {
            generateAs(artist, publicId)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }

        generateAs(artist, publicId).andExpect(status().isTooManyRequests());
    }

    private ResultActions generateAs(User caller, String eventId) throws Exception {
        return mockMvc.perform(
                post("/api/v1/events/{eventId}/recommendations", eventId).header("Authorization", bearer(caller)));
    }

    @Test
    void refusesToGenerateForACancelledEvent() throws Exception {
        String eventId = registeredId(validBody());
        cancelEvent(eventId);

        generate(eventId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_CANCELLED"));

        assertThat(savedResults()).isZero();
    }

    private void cancelEvent(String eventId) throws IOException {
        try {
            mockMvc.perform(put("/api/v1/events/{eventId}/cancellation", eventId)
                            .header("Authorization", bearer(partner)))
                    .andExpect(status().isOk());
        } catch (Exception failed) {
            throw new IOException("행사를 취소하지 못했다", failed);
        }
    }

    @Test
    void refusesToGenerateForAStartedEvent() throws Exception {
        String eventId = registeredId(validBody());
        // 행사 시작(11-06 18:00, Asia/Seoul) 1초 뒤
        clock.set(Instant.parse("2026-11-06T09:00:01Z"));

        generate(eventId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_ALREADY_STARTED"));

        assertThat(savedResults()).isZero();
    }

    /** 한도 키의 자료형을 바꿔 Redis가 한도 확인에 오류로 답하게 한다. */
    @Test
    void refusesWithoutCallingTheAiWhenTheAccountLimitCannotBeChecked() throws Exception {
        String eventId = registeredId(validBody());
        song(eligibleArtist("노을밴드"), "첫 곡");
        openTheMappingGate();
        String limitKey = "user-request-limit:RECOMMENDATION:" + partner.getId();
        redis.opsForList().leftPush(limitKey, "broken");
        try {
            generate(eventId)
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("RATE_LIMIT_UNAVAILABLE"));
        } finally {
            redis.delete(limitKey);
            // 원장은 시계가 다음 확인 시각을 지나야 Redis를 다시 부른다. 뒤의 테스트를 위해 여기서 되돌린다.
            clock.set(NOW.plus(Duration.ofHours(1)));
            generate("not-an-event-id").andExpect(status().isBadRequest());
        }

        assertThat(AI.requests()).isEmpty();
        assertThat(savedResults()).isZero();
    }

    @Test
    void savesAndAnswersWhenTheEventIsCancelledWhileTheAiIsRanking() throws Exception {
        String eventId = registeredId(validBody());
        UUID musicId = song(eligibleArtist("노을밴드"), "첫 곡");
        openTheMappingGate();
        String body = ranking(Map.entry(musicId, 90.0));
        AI.reply(exchange -> {
            cancelEvent(eventId);
            FakeAiServer.write(exchange, 200, body);
        });

        generate(eventId)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.recommendations.length()").value(1));

        assertThat(savedResults()).isEqualTo(1);
    }

    @Test
    void marksTheResultAsChangedWhenTheEventConditionsChangeWhileTheAiIsRanking() throws Exception {
        String eventId = registeredId(validBody());
        UUID musicId = song(eligibleArtist("노을밴드"), "첫 곡");
        openTheMappingGate();
        String body = ranking(Map.entry(musicId, 90.0));
        Map<String, Object> changed = validBody();
        changed.put("budgetMax", 600000);
        AI.reply(exchange -> {
            updateEvent(eventId, changed);
            FakeAiServer.write(exchange, 200, body);
        });

        generate(eventId)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.isEventChanged").value(true));
    }

    private void updateEvent(String eventId, Map<String, Object> body) throws IOException {
        try {
            mockMvc.perform(put("/api/v1/events/{eventId}", eventId)
                            .header("Authorization", bearer(partner))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(body)))
                    .andExpect(status().isOk());
        } catch (Exception failed) {
            throw new IOException("행사를 수정하지 못했다", failed);
        }
    }

    @Test
    void answersWithAChangedMarkWhenTheEventIsDeletedRightAfterTheResultIsSaved() throws Exception {
        String eventId = registeredId(validBody());
        doAnswer(invocation -> {
                    // 저장은 커밋됐고 응답 조립은 아직 시작하지 않은 시점이다. 요청 스레드의 문맥을 건드리지 않게 다른 스레드에서 지운다.
                    commitOnAnotherConnection(() -> {
                        try {
                            deleteEvent(eventId);
                        } catch (IOException failed) {
                            throw new UncheckedIOException(failed);
                        }
                    });
                    return invocation.callRealMethod();
                })
                .when(views)
                .assemble(any(), any());

        generate(eventId)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.isEventChanged").value(true));

        assertThat(savedResults()).isEqualTo(1);
    }

    @Test
    void keepsButHidesASongWhoseArtistIsSuspendedWhileTheAiIsRanking() throws Exception {
        String eventId = registeredId(validBody());
        User artist = eligibleArtist("노을밴드");
        UUID musicId = song(artist, "첫 곡");
        openTheMappingGate();
        String body = ranking(Map.entry(musicId, 90.0));
        AI.reply(exchange -> {
            jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", artist.getId());
            FakeAiServer.write(exchange, 200, body);
        });

        generate(eventId)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.excludedCount").value(1))
                .andExpect(jsonPath("$.recommendations").isEmpty());

        assertThat(savedSimilarities()).containsExactly(90.0);
    }

    /** 부분 응답을 만들지 않는다. 저장은 이미 커밋돼 생성 횟수에 든다(02 §1). */
    @Test
    void keepsTheSavedResultWhenTheTrustProfilesCannotBeBuilt() throws Exception {
        String eventId = registeredId(validBody());
        doThrow(new IllegalStateException("Trust Profile 조합 실패"))
                .when(trustProfiles)
                .findByArtistIds(any());

        generate(eventId)
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_SERVER_ERROR"));

        assertThat(savedResults()).isEqualTo(1);
        assertTheGenerationLockIsReleased();
    }

    /** 저장 직전의 곡 읽기와 INSERT 사이에 바뀐 곡은 옛 revision으로 남고, 응답이 그 사실을 알린다. */
    @Test
    void marksASongRevisedBetweenTheLastCheckAndTheSave() throws Exception {
        String eventId = registeredId(validBody());
        UUID musicId = song(eligibleArtist("노을밴드"), "첫 곡");
        openTheMappingGate();
        AI.respond(200, ranking(Map.entry(musicId, 90.0)));
        when(catalog.facts(anyCollection())).thenAnswer(invocation -> {
            MusicFacts read = facts.get(musicId);
            if (!AI.requests().isEmpty() && savedResults() == 0) {
                facts.put(musicId, changed(read, false, 2, false, true));
            }
            return Map.of(musicId, read);
        });

        generate(eventId)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.recommendations[0].availability").value("MUSIC_REVISED"));
    }

    private ResultActions generate(String eventId) throws Exception {
        return mockMvc.perform(
                post("/api/v1/events/{eventId}/recommendations", eventId).header("Authorization", bearer(partner)));
    }

    private List<Double> savedSimilarities() {
        return jdbcTemplate.queryForList(
                "SELECT music_similarity FROM recommendation_result_items ORDER BY rank", Double.class);
    }

    /** 행사(11-06 18:00~19:00, 강남구, 30만~50만 원, 밴드)의 필수 조건을 모두 채운 아티스트. */
    private User eligibleArtist(String name) {
        User artist = newUser(UserRole.ARTIST, UUID.randomUUID() + "@example.com");
        addProfile(artist, name);
        addAvailableSchedule(artist);
        return artist;
    }

    private void addProfile(User artist, String name) {
        jdbcTemplate.update("""
                INSERT INTO artist_profiles
                    (user_id, name, bio, artist_types, genres, region_codes, fee_min, fee_max, updated_at)
                VALUES (?, ?, NULL, ARRAY['BAND'], ARRAY[]::varchar[], ARRAY['11680'], 300000, 500000, now())
                """, artist.getId(), name);
    }

    private void addAvailableSchedule(User artist) {
        jdbcTemplate.update("""
                INSERT INTO artist_schedules (id, user_id, start_at, end_at, status)
                VALUES (gen_random_uuid(), ?, '2026-11-06 17:00:00+09', '2026-11-06 20:00:00+09', 'AVAILABLE')
                """, artist.getId());
    }

    /** 곡 표 대역에 revision 1이 ACTIVE인 곡 하나를 둔다. 추천 곡 행의 외래 키가 가리킬 곡 행은 실제 표에 둔다. */
    private UUID song(User artist, String title) {
        UUID musicId = new SongRows(jdbcTemplate, uuidV7Generator).song(artist.getId(), title);
        candidates.put(musicId, new MusicCandidate(musicId, 1, artist.getId(), RightsBasis.DECLARED, false));
        facts.put(
                musicId,
                new MusicFacts(
                        musicId,
                        artist.getId(),
                        title,
                        false,
                        OptionalLong.of(1),
                        RightsBasis.DECLARED,
                        false,
                        true,
                        Instant.parse("2026-09-01T00:00:00Z")));
        return musicId;
    }

    /** 검증 범위가 줄었거나 매핑 버전이 달라져 관문이 닫힌 상태. 모든 선택이 범위 안이어도 닫을 수 있어야 한다. */
    private void closeTheMappingGate() {
        doReturn(Optional.empty()).when(mappingGate).admit(any());
    }

    private void openTheMappingGate() {
        doReturn(Optional.of(new SearchQuery("an energetic rock song", 1)))
                .when(mappingGate)
                .admit(any());
    }

    /** 넣은 순서가 rank다. */
    @SafeVarargs
    private static String ranking(Map.Entry<UUID, Double>... ranked) {
        String results = IntStream.range(0, ranked.length)
                .mapToObj(index -> """
                        {"musicId":"%s","audioRevision":1,"rank":%d,"musicSimilarity":%s,"details":null}""".formatted(ranked[index].getKey(), index + 1, ranked[index].getValue()))
                .collect(Collectors.joining(","));
        return "{\"resultVersion\":\"v1\",\"results\":[" + results + "]}";
    }

    private static FakeAiServer startAi() {
        try {
            return new FakeAiServer();
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    private int savedResults() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM recommendation_results", Integer.class);
    }
}

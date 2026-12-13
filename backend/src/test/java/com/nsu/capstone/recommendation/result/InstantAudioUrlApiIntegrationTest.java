package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.logging.LogCapture;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.music.AudioUrls;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

/**
 * 즉시 추천 곡의 재생 주소(02 §8.6, ADR recommendation_generation/04). 서명은 로컬 계산이라 S3 없이 시험용 자격 증명으로 서명한다.
 * 곡 표와 동의는 실제 표를 쓰고, AI만 대역이다.
 */
@TestPropertySource(
        properties = {
            "music.storage.enabled=true",
            "music.storage.bucket=audio-url-test",
            "music.storage.endpoint=http://localhost:9000",
            "music.playback.enabled=true",
            "recommendation.instant.max-concurrent=1"
        })
class InstantAudioUrlApiIntegrationTest extends EventIntegrationTestBase {

    private static final FakeAiServer AI = startAi();

    private static final String CHOSEN = """
            {"genres":["POP"],"mood":"ENERGETIC"}""";

    /** 이 시험에는 저장소가 없다. 기동할 때의 영구 삭제 확인만 대역으로 바꾼다. */
    @MockitoBean(name = "musicStorageDeletesPermanently")
    private SmartInitializingSingleton storageStartupCheck;

    /** 매핑 버전이 검증되기 전이라 AI까지 가는 시험만 관문을 연다. */
    @MockitoSpyBean
    private MappingGate mappingGate;

    @MockitoSpyBean
    private AudioUrls audioUrls;

    @MockitoSpyBean
    private AudioUrlIssuanceTable issuanceTable;

    @Autowired
    private Environment environment;

    @Autowired
    private StringRedisTemplate redis;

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
                com.nsu.capstone.global.aiserver.AiServerAuth.withoutToken());
    }

    private SongRows songs;
    private User artist;

    @BeforeAll
    static void useTestCredentials() {
        System.setProperty("aws.accessKeyId", "test");
        System.setProperty("aws.secretAccessKey", "test");
    }

    @AfterAll
    static void forgetTestCredentials() {
        System.clearProperty("aws.accessKeyId");
        System.clearProperty("aws.secretAccessKey");
    }

    @BeforeEach
    void prepareArtist() {
        AI.reset();
        songs = new SongRows(jdbcTemplate, uuidV7Generator);
        artist = newUser(UserRole.ARTIST, "artist@example.com");
        jdbcTemplate.update("""
                INSERT INTO artist_profiles
                    (user_id, name, bio, artist_types, genres, region_codes, fee_min, fee_max, updated_at)
                VALUES (?, '노을밴드', NULL, ARRAY['BAND'], ARRAY[]::varchar[], ARRAY['11680'], 300000, 500000, now())
                """, artist.getId());
        doReturn(Optional.of(new SearchQuery("an energetic pop song", 1)))
                .when(mappingGate)
                .admit(any());
    }

    /** 동의와 revision이 users를 참조하므로 부모 클래스의 사용자 정리보다 먼저 지운다. */
    @AfterEach
    void deleteAiRecommendationRows() {
        jdbcTemplate.update("DELETE FROM ai_analysis_consents");
        jdbcTemplate.update("DELETE FROM ai_recommendation_revisions");
    }

    @Test
    void givesTheMemberWhoReceivedTheSongASignedUrlOfTheOriginalAndRecordsTheIssuance() throws Exception {
        UUID musicId = playableSong();
        turnOnRecommendation(artist);
        String token = searchAndTakeTokenOf(musicId);

        String body = audioUrl(partner, musicId, token)
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$.expiresAt").value("2026-10-18T10:10:00+09:00"))
                .andExpect(jsonPath("$.availability").value("AVAILABLE"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        URI url = URI.create(objectMapper.readTree(body).get("url").asString());
        assertThat(url.getPath()).isEqualTo("/audio-url-test/" + objectKey(musicId, 1));
        assertThat(url.getQuery()).contains("X-Amz-Signature=", "X-Amz-Expires=600");
        assertThat(issuances())
                .singleElement()
                .satisfies(row -> assertThat(row)
                        .containsEntry("source", "INSTANT_RECOMMENDATION")
                        .containsEntry("user_id", partner.getId())
                        .containsEntry("recommendation_result_id", null)
                        .containsEntry("music_id", musicId)
                        .containsEntry("audio_revision", 1L)
                        .containsEntry("is_issued_now", true)
                        .containsEntry("lives_ten_minutes", true));
    }

    @Test
    void givesEverySearchedSongItsOwnPlaybackTokenOnlyWhenPlaybackIsOn() throws Exception {
        UUID first = playableSong();
        UUID second = playableSong();
        turnOnRecommendation(artist);
        AI.respond(200, ranking(List.of(first, second)));

        String body = search().andExpect(status().isOk())
                .andExpect(jsonPath("$.isPlaybackEnabled").value(true))
                .andReturn()
                .getResponse()
                .getContentAsString();

        String firstToken = objectMapper
                .readTree(body)
                .get("recommendations")
                .get(0)
                .get("playbackToken")
                .asString();
        String secondToken = objectMapper
                .readTree(body)
                .get("recommendations")
                .get(1)
                .get("playbackToken")
                .asString();
        assertThat(firstToken).hasSize(66).isNotEqualTo(secondToken);
        audioUrl(partner, first, firstToken).andExpect(status().isOk());
        expectError(audioUrl(partner, second, firstToken), 409, "INSTANT_RECOMMENDATION_EXPIRED");
        audioUrl(partner, second, secondToken).andExpect(status().isOk());
    }

    /** 다른 회원·다른 곡·바뀐 표·만료된 표는 같은 409로 답하고 기록하지 않는다. */
    @Test
    void refusesATokenOfAnotherMemberOrAnotherSongOrATamperedOrExpiredOne() throws Exception {
        UUID musicId = playableSong();
        UUID other = playableSong();
        turnOnRecommendation(artist);
        String token = searchAndTakeTokenOf(musicId, other);
        User stranger = newUser(UserRole.EVENT_PARTNER, "stranger@example.com");
        String tampered = token.substring(0, 20) + (token.charAt(20) == 'A' ? 'B' : 'A') + token.substring(21);

        expectError(audioUrl(stranger, musicId, token), 409, "INSTANT_RECOMMENDATION_EXPIRED");
        expectError(audioUrl(partner, other, token), 409, "INSTANT_RECOMMENDATION_EXPIRED");
        expectError(audioUrl(partner, musicId, tampered), 409, "INSTANT_RECOMMENDATION_EXPIRED");
        clock.set(NOW.plus(Duration.ofHours(24)));
        expectError(audioUrl(partner, musicId, token), 409, "INSTANT_RECOMMENDATION_EXPIRED");

        assertThat(issuances()).isEmpty();
    }

    @Test
    void answersValidationErrorForAMissingOrMalformedToken() throws Exception {
        UUID musicId = playableSong();

        expectError(
                mockMvc.perform(get("/api/v1/instant-recommendations/music/{musicId}/audio-url", musicId)
                        .header("Authorization", bearer(partner))),
                400,
                "VALIDATION_ERROR");
        expectError(audioUrl(partner, musicId, " "), 400, "VALIDATION_ERROR");
        expectError(audioUrl(partner, musicId, "not a token!"), 400, "VALIDATION_ERROR");
    }

    /** 후보가 0곡이어도 플래그는 서버 상태 그대로다(02 §8.3). */
    @Test
    void keepsTheServerStateInTheFlagWhenNoSongCanBeRecommended() throws Exception {
        search().andExpect(status().isOk())
                .andExpect(jsonPath("$.isPlaybackEnabled").value(true))
                .andExpect(jsonPath("$.recommendations.length()").value(0));
        assertThat(AI.requests()).isEmpty();
    }

    @Test
    void namesAMalformedMusicIdBeforeLookingAtTheToken() throws Exception {
        expectError(audioUrl(partner, "NOT-A-UUID", "not a token!"), 400, "INVALID_MUSIC_ID");
    }

    @Test
    void refusesAnArtistWithoutSpendingTheRequestLimit() throws Exception {
        expectError(audioUrl(artist, UUID.randomUUID(), "token"), 403, "ACCESS_DENIED");

        assertThat(redis.hasKey("user-request-limit:AUDIO_URL:" + artist.getId()))
                .isFalse();
    }

    @Test
    void answersUnavailableBeforeLookingAtTheRequestWhenPlaybackIsOff() throws Exception {
        turnOnRecommendation(artist);
        doReturn(false).when(audioUrls).isEnabled();

        expectError(audioUrl(partner, "NOT-A-UUID", "not a token!"), 503, "PLAYBACK_UNAVAILABLE");
        AI.respond(200, ranking(List.of(playableSong())));
        search().andExpect(status().isOk())
                .andExpect(jsonPath("$.isPlaybackEnabled").value(false))
                .andExpect(jsonPath("$.recommendations[0].playbackToken").value(nullValue()));
    }

    @Test
    void signsTheCurrentRevisionAndSaysTheMusicWasRevised() throws Exception {
        UUID musicId = playableSong();
        turnOnRecommendation(artist);
        String token = searchAndTakeTokenOf(musicId);
        reviseTo(musicId, 2);

        audioUrl(partner, musicId, token)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availability").value("MUSIC_REVISED"))
                .andExpect(jsonPath("$.url").value(containsString(objectKey(musicId, 2))));
        assertThat(issuances()).singleElement().satisfies(row -> assertThat(row).containsEntry("audio_revision", 2L));
    }

    /** 다시 보기에서 빠지는 곡은 재생 주소도 없다(02 §4.2). 즉시 추천도 같은 규칙이다. */
    private enum Hidden {
        DELETED,
        SUSPENDED,
        NO_ACTIVE_REVISION,
        ARTIST_TURNED_OFF,
        ARTIST_SUSPENDED,
        ARTIST_WITHDRAWN,
        NO_ARTIST_PROFILE
    }

    @ParameterizedTest
    @EnumSource(Hidden.class)
    void givesNoUrlForASongThatBecameUnplayableAfterTheSearch(Hidden hidden) throws Exception {
        UUID musicId = playableSong();
        turnOnRecommendation(artist);
        String token = searchAndTakeTokenOf(musicId);
        hide(musicId, hidden);

        expectError(audioUrl(partner, musicId, token), 404, "MUSIC_NOT_FOUND");
        assertThat(issuances()).isEmpty();
    }

    private void hide(UUID musicId, Hidden hidden) throws Exception {
        switch (hidden) {
            case DELETED ->
                jdbcTemplate.update(
                        "UPDATE music SET deleted_at = now(), deleted_reason = 'AI_INPUT_REJECTED' WHERE id = ?",
                        musicId);
            case SUSPENDED -> jdbcTemplate.update("UPDATE music SET suspended_at = now() WHERE id = ?", musicId);
            case NO_ACTIVE_REVISION ->
                jdbcTemplate.update(
                        "UPDATE music_audio_revisions SET processing_status = 'FAILED' WHERE music_id = ?", musicId);
            case ARTIST_TURNED_OFF ->
                mockMvc.perform(delete("/api/v1/me/ai-recommendation").header("Authorization", bearer(artist)))
                        .andExpect(status().isNoContent());
            case ARTIST_SUSPENDED ->
                jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", artist.getId());
            case ARTIST_WITHDRAWN ->
                jdbcTemplate.update("UPDATE users SET status = 'WITHDRAWN' WHERE id = ?", artist.getId());
            case NO_ARTIST_PROFILE ->
                jdbcTemplate.update("DELETE FROM artist_profiles WHERE user_id = ?", artist.getId());
        }
    }

    /** 행사 추천(02 §2.5)과 한 통이다. 404로 끝난 요청도 센다. */
    @Test
    void sharesOneRequestBudgetWithTheEventRecommendationUrl() throws Exception {
        for (int request = 1; request <= 15; request++) {
            eventAudioUrl(partner, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())
                    .andExpect(status().isNotFound());
        }
        for (int request = 1; request <= 15; request++) {
            audioUrl(partner, UUID.randomUUID(), "not a token!").andExpect(status().isBadRequest());
        }

        String retryAfter = audioUrl(partner, UUID.randomUUID(), "not a token!")
                .andExpect(status().isTooManyRequests())
                .andReturn()
                .getResponse()
                .getHeader("Retry-After");

        assertThat(Integer.parseInt(retryAfter)).isBetween(1, 2);
    }

    private ResultActions search() throws Exception {
        return mockMvc.perform(post("/api/v1/instant-recommendations")
                .header("Authorization", bearer(partner))
                .contentType(APPLICATION_JSON)
                .content(CHOSEN));
    }

    private ResultActions eventAudioUrl(User caller, Object event, Object resultId, Object musicId) throws Exception {
        return mockMvc.perform(get(
                        "/api/v1/events/{eventId}/recommendations/{recommendationId}/music/{musicId}/audio-url",
                        event,
                        resultId,
                        musicId)
                .header("Authorization", bearer(caller)));
    }

    private static void expectError(ResultActions response, int httpStatus, String code) throws Exception {
        response.andExpect(status().is(httpStatus)).andExpect(jsonPath("$.code").value(code));
    }

    private static void assertNoSignedUrlIn(LogCapture capture) {
        assertThat(capture.lines()).noneMatch(line -> line.contains("X-Amz-Signature"));
    }

    /** 서명한 뒤 기록하기 전(tx1과 tx2 사이)에 그 일이 커밋된다. */
    private void afterSigning(Runnable betweenTransactions) {
        doAnswer(invocation -> {
                    Object signed = invocation.callRealMethod();
                    betweenTransactions.run();
                    return signed;
                })
                .when(audioUrls)
                .sign(any(), anyLong());
    }

    @Test
    void refusesACallerWhoWithdrewAfterTheUrlWasSigned() throws Exception {
        UUID musicId = playableSong();
        turnOnRecommendation(artist);
        String token = searchAndTakeTokenOf(musicId);
        afterSigning(() -> jdbcTemplate.update("UPDATE users SET status = 'WITHDRAWN' WHERE id = ?", partner.getId()));

        expectError(audioUrl(partner, musicId, token), 403, "ACCESS_DENIED");
        assertThat(issuances()).isEmpty();
    }

    @Test
    void signsTheNewRevisionWhenTheMusicIsRevisedAfterSigning() throws Exception {
        UUID musicId = playableSong();
        turnOnRecommendation(artist);
        String token = searchAndTakeTokenOf(musicId);
        AtomicInteger signings = new AtomicInteger();
        afterSigning(() -> {
            if (signings.incrementAndGet() == 1) {
                reviseTo(musicId, 2);
            }
        });

        audioUrl(partner, musicId, token)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availability").value("MUSIC_REVISED"))
                .andExpect(jsonPath("$.url").value(containsString(objectKey(musicId, 2))));

        verify(audioUrls).sign(musicId, 1);
        verify(audioUrls).sign(musicId, 2);
        assertThat(signings).hasValue(2);
        assertThat(issuances()).singleElement().satisfies(row -> assertThat(row).containsEntry("audio_revision", 2L));
    }

    /** 다시 서명은 한 번뿐이다. 계속 바뀌는 음원 때문에 요청이 끝없이 돌지 않는다. */
    @Test
    void answersUnavailableWhenTheMusicIsRevisedAgainAfterSigningTwice() throws Exception {
        UUID musicId = playableSong();
        turnOnRecommendation(artist);
        String token = searchAndTakeTokenOf(musicId);
        AtomicInteger signings = new AtomicInteger();
        afterSigning(() -> reviseTo(musicId, signings.incrementAndGet() + 1));

        expectError(audioUrl(partner, musicId, token), 503, "PLAYBACK_UNAVAILABLE");

        assertThat(signings).hasValue(2);
        assertThat(issuances()).isEmpty();
    }

    /** 만료된 주소는 200으로 주지 않는다. 이미 커밋한 기록은 남는다. */
    @Test
    void doesNotAnswerWithAnExpiredUrl() throws Exception {
        UUID musicId = playableSong();
        turnOnRecommendation(artist);
        String token = searchAndTakeTokenOf(musicId);
        doAnswer(invocation -> {
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            clock.set(NOW.plus(Duration.ofMinutes(10)));
                        }
                    });
                    return invocation.callRealMethod();
                })
                .when(AopTestUtils.<AudioUrlIssuanceTable>getUltimateTargetObject(issuanceTable))
                .insertInstantRecommendation(any(), any(), any());

        try (LogCapture capture = LogCapture.start(environment)) {
            audioUrl(partner, musicId, token)
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("PLAYBACK_UNAVAILABLE"))
                    .andExpect(jsonPath("$.url").doesNotExist());
            assertNoSignedUrlIn(capture);
        }
        clock.set(NOW);
        assertThat(issuances()).hasSize(1);
    }

    /** 서명하지 못하면 기록하지 않는다. */
    @Test
    void answersUnavailableWhenSigningFails() throws Exception {
        UUID musicId = playableSong();
        turnOnRecommendation(artist);
        String token = searchAndTakeTokenOf(musicId);
        S3Presigner withoutCredentials = mock(S3Presigner.class);
        when(withoutCredentials.presignGetObject(ArgumentMatchers.<Consumer<GetObjectPresignRequest.Builder>>any()))
                .thenThrow(SdkClientException.create("자격 증명을 찾지 못했다"));
        Object presigner = ReflectionTestUtils.getField(audioUrls, "presigner");
        ReflectionTestUtils.setField(audioUrls, "presigner", withoutCredentials);

        try {
            expectError(audioUrl(partner, musicId, token), 503, "PLAYBACK_UNAVAILABLE");
        } finally {
            ReflectionTestUtils.setField(audioUrls, "presigner", presigner);
        }
        assertThat(issuances()).isEmpty();
    }

    /** 재생 표와 서명한 주소는 그 자체가 열쇠라서 로그에 남기지 않는다. */
    @Test
    void neverLogsThePlaybackTokenOrTheSignedUrl() throws Exception {
        UUID musicId = playableSong();
        turnOnRecommendation(artist);

        try (LogCapture capture = LogCapture.start(environment)) {
            String token = searchAndTakeTokenOf(musicId);
            audioUrl(partner, musicId, token)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.url").value(containsString("X-Amz-Signature")));
            String tampered = token.substring(0, 30) + (token.charAt(30) == 'A' ? 'B' : 'A') + token.substring(31);
            expectError(audioUrl(partner, musicId, tampered), 409, "INSTANT_RECOMMENDATION_EXPIRED");

            assertNoSignedUrlIn(capture);
            assertThat(capture.lines()).noneMatch(line -> line.contains(token) || line.contains(tampered));
        }
    }

    /** HEAD는 본문 없이 기록만 남기므로 405다. 서명·기록·한도가 0회다(ADR 04 P16, 02 §8.6). */
    @Test
    void refusesHeadOnTheInstantUrlWithoutSigningRecordingOrSpendingTheLimit() throws Exception {
        UUID musicId = playableSong();
        turnOnRecommendation(artist);
        String token = searchAndTakeTokenOf(musicId);

        mockMvc.perform(head("/api/v1/instant-recommendations/music/{musicId}/audio-url", musicId)
                        .header("Authorization", bearer(partner))
                        .header("Playback-Token", token))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", containsString("GET")));

        verify(audioUrls, never()).sign(any(), anyLong());
        assertThat(issuances()).isEmpty();
        for (int request = 1; request <= 30; request++) {
            audioUrl(partner, musicId, token).andExpect(status().isOk());
        }
    }

    /** HEAD 거절은 인증 다음이고 역할·한도보다 먼저다(ADR 04 P16). */
    @Test
    void refusesHeadOfAnArtistBeforeTheRoleAndAnAnonymousHeadWith401() throws Exception {
        String instantUrl = "/api/v1/instant-recommendations/music/" + UUID.randomUUID() + "/audio-url";
        String eventUrl = "/api/v1/events/" + UUID.randomUUID() + "/recommendations/" + UUID.randomUUID() + "/music/"
                + UUID.randomUUID() + "/audio-url";

        for (String url : List.of(instantUrl, eventUrl)) {
            mockMvc.perform(head(url).header("Authorization", bearer(artist)).header("Playback-Token", "token"))
                    .andExpect(status().isMethodNotAllowed())
                    .andExpect(header().string("Allow", containsString("GET")));
            mockMvc.perform(head(url)).andExpect(status().isUnauthorized());
        }

        assertThat(redis.hasKey("user-request-limit:AUDIO_URL:" + artist.getId()))
                .isFalse();
    }

    private ResultActions audioUrl(User caller, Object musicId, String token) throws Exception {
        return mockMvc.perform(get("/api/v1/instant-recommendations/music/{musicId}/audio-url", musicId)
                .header("Authorization", bearer(caller))
                .header("Playback-Token", token));
    }

    /** 검색해 그 곡이 든 응답을 받고, 곡의 재생 표를 돌려준다. AI는 모든 후보를 같은 순서로 순위 매긴다. */
    private String searchAndTakeTokenOf(UUID... musicIds) throws Exception {
        AI.respond(200, ranking(List.of(musicIds)));
        String body = mockMvc.perform(post("/api/v1/instant-recommendations")
                        .header("Authorization", bearer(partner))
                        .contentType(APPLICATION_JSON)
                        .content(CHOSEN))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper
                .readTree(body)
                .get("recommendations")
                .get(0)
                .get("playbackToken")
                .asString();
    }

    /** revision 1이 ACTIVE인 이 아티스트의 곡. */
    private UUID playableSong() {
        UUID musicId = songs.song(artist.getId(), "곡");
        songs.revision(musicId, 1, "ACTIVE");
        return musicId;
    }

    /** 지금의 음원을 내리고 새 revision을 ACTIVE로 만든다. */
    private void reviseTo(UUID musicId, long audioRevision) {
        jdbcTemplate.update(
                "UPDATE music_audio_revisions SET processing_status = 'FAILED' WHERE music_id = ?", musicId);
        songs.revision(musicId, audioRevision, "ACTIVE");
    }

    private void turnOnRecommendation(User user) throws Exception {
        mockMvc.perform(put("/api/v1/me/ai-recommendation")
                        .header("Authorization", bearer(user))
                        .contentType(APPLICATION_JSON)
                        .content("{\"consentVersion\": \"v2\", \"revision\": 0}"))
                .andExpect(status().isOk());
    }

    private String objectKey(UUID musicId, long audioRevision) {
        return jdbcTemplate.queryForObject(
                "SELECT object_key FROM music_audio_revisions WHERE music_id = ? AND audio_revision = ?",
                String.class,
                musicId,
                audioRevision);
    }

    /** 시각은 테스트의 '지금'(NOW)과 견준 결과로 읽는다. */
    private List<Map<String, Object>> issuances() {
        OffsetDateTime now = OffsetDateTime.ofInstant(NOW, java.time.ZoneOffset.UTC);
        return jdbcTemplate.queryForList("""
                SELECT source, user_id, recommendation_result_id, music_id, audio_revision,
                       issued_at = ? AS is_issued_now,
                       expires_at = issued_at + INTERVAL '10 minutes' AS lives_ten_minutes
                FROM audio_url_issuances
                """, now);
    }

    /** 넣은 순서가 rank다. */
    private static String ranking(List<UUID> ranked) {
        String results = IntStream.range(0, ranked.size())
                .mapToObj(index -> """
                        {"musicId":"%s","audioRevision":1,"rank":%d,"musicSimilarity":%s,"details":null}""".formatted(ranked.get(index), index + 1, 90.0 - index))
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
}

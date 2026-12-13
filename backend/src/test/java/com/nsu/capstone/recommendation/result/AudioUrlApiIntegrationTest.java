package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.event.domain.EventType;
import com.nsu.capstone.event.domain.Genre;
import com.nsu.capstone.event.domain.MusicConditions;
import com.nsu.capstone.event.recommendation.EventFingerprint;
import com.nsu.capstone.global.logging.LogCapture;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.music.AudioUrls;
import com.nsu.capstone.recommendation.eligibility.domain.EligibilityCondition;
import com.nsu.capstone.recommendation.eligibility.domain.EligibleMusic;
import java.net.URI;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

/**
 * 행사 추천 곡의 재생 주소(02 §2.5, ADR recommendation_generation/03). 서명은 로컬 계산이라 S3 없이 시험용 자격 증명으로
 * 서명한다. 곡 표와 동의는 실제 표를 쓴다.
 */
@TestPropertySource(
        properties = {
            "music.storage.enabled=true",
            "music.storage.bucket=audio-url-test",
            "music.storage.endpoint=http://localhost:9000",
            "music.playback.enabled=true"
        })
class AudioUrlApiIntegrationTest extends EventIntegrationTestBase {

    /** 이 시험에는 저장소가 없다. 기동할 때의 영구 삭제 확인만 대역으로 바꾼다. */
    @MockitoBean(name = "musicStorageDeletesPermanently")
    private SmartInitializingSingleton storageStartupCheck;

    @MockitoSpyBean
    private AudioUrls audioUrls;

    @MockitoSpyBean
    private AudioUrlIssuanceTable issuanceTable;

    @Autowired
    private ResultTable results;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Environment environment;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private SongRows songs;
    private User artist;
    private String eventId;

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
    void prepareEventAndArtist() throws Exception {
        songs = new SongRows(jdbcTemplate, uuidV7Generator);
        artist = newUser(UserRole.ARTIST, "artist@example.com");
        jdbcTemplate.update("""
                INSERT INTO artist_profiles
                    (user_id, name, bio, artist_types, genres, region_codes, fee_min, fee_max, updated_at)
                VALUES (?, '노을밴드', NULL, ARRAY['BAND'], ARRAY[]::varchar[], ARRAY['11680'], 300000, 500000, now())
                """, artist.getId());
        eventId = registeredId(validBody());
    }

    /** 동의와 revision이 users를 참조하므로 부모 클래스의 사용자 정리보다 먼저 지운다. */
    @AfterEach
    void deleteAiRecommendationRows() {
        jdbcTemplate.update("DELETE FROM ai_analysis_consents");
        jdbcTemplate.update("DELETE FROM ai_recommendation_revisions");
    }

    @Test
    void givesTheOwnerASignedUrlOfTheOriginalAndRecordsTheIssuance() throws Exception {
        UUID musicId = playableSong();
        UUID resultId = savedResult(NOW, musicId);
        turnOnRecommendation(artist);
        clock.set(NOW.plusMillis(700));

        String body = audioUrl(partner, eventId, resultId, musicId)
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
                        .containsEntry("source", "EVENT_RECOMMENDATION")
                        .containsEntry("user_id", partner.getId())
                        .containsEntry("recommendation_result_id", resultId)
                        .containsEntry("music_id", musicId)
                        .containsEntry("audio_revision", 1L)
                        .containsEntry("is_issued_now", true)
                        .containsEntry("lives_ten_minutes", true));
    }

    @Test
    void signsTheCurrentRevisionAndSaysTheMusicWasRevised() throws Exception {
        UUID musicId = playableSong();
        UUID resultId = savedResult(NOW, musicId);
        reviseTo(musicId, 2);
        turnOnRecommendation(artist);

        audioUrl(partner, eventId, resultId, musicId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availability").value("MUSIC_REVISED"))
                .andExpect(jsonPath("$.url").value(containsString(objectKey(musicId, 2))));
        assertThat(issuances()).singleElement().satisfies(row -> assertThat(row).containsEntry("audio_revision", 2L));
    }

    /** 다시 보기에서 빠지는 곡은 재생 주소도 없다(02 §4.2). */
    private enum Hidden {
        NOT_IN_RESULT,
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
    void givesNoUrlForASongTheResultViewWouldNotShow(Hidden hidden) throws Exception {
        UUID musicId = playableSong();
        UUID resultId = savedResult(NOW, hidden == Hidden.NOT_IN_RESULT ? playableSong() : musicId);
        turnOnRecommendation(artist);
        hide(musicId, hidden);

        audioUrl(partner, eventId, resultId, musicId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MUSIC_NOT_FOUND"));
        assertThat(issuances()).isEmpty();
    }

    private void hide(UUID musicId, Hidden hidden) throws Exception {
        switch (hidden) {
            case NOT_IN_RESULT -> {}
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

    @Test
    void givesAUrlOnlyToTheOwnerOfAnExistingEvent() throws Exception {
        UUID musicId = playableSong();
        UUID resultId = savedResult(NOW, musicId);
        turnOnRecommendation(artist);
        User stranger = newUser(UserRole.EVENT_PARTNER, "stranger@example.com");

        expectError(audioUrl(stranger, eventId, resultId, musicId), 403, "ACCESS_DENIED");
        jdbcTemplate.update("UPDATE events SET visibility = 'PRIVATE' WHERE id = ?", UUID.fromString(eventId));
        expectError(audioUrl(stranger, eventId, resultId, musicId), 404, "EVENT_NOT_FOUND");
        expectError(audioUrl(partner, UUID.randomUUID(), resultId, musicId), 404, "EVENT_NOT_FOUND");
        mockMvc.perform(delete("/api/v1/events/{eventId}", eventId).header("Authorization", bearer(partner)))
                .andExpect(status().isNoContent());
        expectError(audioUrl(partner, eventId, resultId, musicId), 404, "EVENT_NOT_FOUND");
        assertThat(issuances()).isEmpty();
    }

    @Test
    void stillGivesAUrlAfterTheOwnersEventIsCancelledAndStarted() throws Exception {
        UUID musicId = playableSong();
        UUID resultId = savedResult(NOW, musicId);
        turnOnRecommendation(artist);
        mockMvc.perform(put("/api/v1/events/{eventId}/cancellation", eventId).header("Authorization", bearer(partner)))
                .andExpect(status().isOk());
        clock.set(Instant.parse("2026-11-06T09:00:00Z"));

        audioUrl(partner, eventId, resultId, musicId).andExpect(status().isOk());
    }

    @Test
    void knowsOnlyTheResultsOfThisEvent() throws Exception {
        UUID musicId = playableSong();
        turnOnRecommendation(artist);
        String thisEvent = eventId;
        eventId = registeredId(validBody());
        UUID resultOfAnotherEvent = savedResult(NOW, musicId);

        expectError(audioUrl(partner, thisEvent, UUID.randomUUID(), musicId), 404, "RECOMMENDATION_NOT_FOUND");
        expectError(audioUrl(partner, thisEvent, resultOfAnotherEvent, musicId), 404, "RECOMMENDATION_NOT_FOUND");
        assertThat(issuances()).isEmpty();
    }

    @Test
    void playsOnlyTheLatestResultOfTheEvent() throws Exception {
        UUID musicId = playableSong();
        turnOnRecommendation(artist);
        UUID older = savedResult(NOW.minusSeconds(60), musicId);
        UUID oneOfTwo = savedResult(NOW, musicId);
        UUID otherOfTwo = savedResult(NOW, musicId);
        // 만든 시각이 같으면 ID가 큰 쪽이 최신이다. uuid의 대소는 문자열 순서와 같다
        boolean isOneLarger = oneOfTwo.toString().compareTo(otherOfTwo.toString()) > 0;

        expectError(audioUrl(partner, eventId, older, musicId), 409, "RECOMMENDATION_OUTDATED");
        expectError(
                audioUrl(partner, eventId, isOneLarger ? otherOfTwo : oneOfTwo, musicId),
                409,
                "RECOMMENDATION_OUTDATED");
        audioUrl(partner, eventId, isOneLarger ? oneOfTwo : otherOfTwo, musicId).andExpect(status().isOk());
        assertThat(issuances()).hasSize(1);
    }

    /** 경로 ID는 소문자 UUID만 받고, 앞의 것부터 알린다. */
    @Test
    void namesTheFirstMalformedIdOfThePath() throws Exception {
        UUID id = UUID.randomUUID();
        String upperCase = id.toString().toUpperCase(Locale.ROOT);

        expectError(audioUrl(partner, upperCase, id, id), 400, "INVALID_EVENT_ID");
        expectError(audioUrl(partner, id, "abc", id), 400, "INVALID_RECOMMENDATION_ID");
        expectError(audioUrl(partner, id, id, "1-1-1-1-1"), 400, "INVALID_MUSIC_ID");
        expectError(audioUrl(partner, "abc", "abc", "abc"), 400, "INVALID_EVENT_ID");
    }

    @Nested
    @TestPropertySource(properties = "music.playback.enabled=false")
    class WhenPlaybackIsOff {

        @Test
        void answersUnavailableBeforeLookingAtThePath() throws Exception {
            UUID musicId = playableSong();
            UUID resultId = savedResult(NOW, musicId);
            turnOnRecommendation(artist);

            expectError(audioUrl(partner, eventId, resultId, musicId), 503, "PLAYBACK_UNAVAILABLE");
            audioUrl(partner, "abc", "abc", "abc")
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("PLAYBACK_UNAVAILABLE"))
                    .andExpect(header().doesNotExist("Retry-After"));
            assertThat(issuances()).isEmpty();
        }
    }

    /** 계정마다 30번까지이고 2초에 하나가 찬다. 404로 끝난 요청도 센다(02 §2.5). */
    @Test
    void limitsTheRequestsOfOneAccount() throws Exception {
        for (int request = 1; request <= 30; request++) {
            audioUrl(partner, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())
                    .andExpect(status().isNotFound());
        }

        String retryAfter = audioUrl(partner, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())
                .andExpect(status().isTooManyRequests())
                .andReturn()
                .getResponse()
                .getHeader("Retry-After");

        assertThat(Integer.parseInt(retryAfter)).isBetween(1, 2);
    }

    /** HEAD는 본문 없이 기록만 남기므로 405다. 서명·기록·한도가 0회다(ADR 04 P16, 02 §2.5). */
    @Test
    void refusesHeadWithoutSigningRecordingOrSpendingTheLimit() throws Exception {
        UUID musicId = playableSong();
        UUID resultId = savedResult(NOW, musicId);
        turnOnRecommendation(artist);

        mockMvc.perform(head(
                                "/api/v1/events/{eventId}/recommendations/{recommendationId}/music/{musicId}/audio-url",
                                eventId,
                                resultId,
                                musicId)
                        .header("Authorization", bearer(partner)))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", containsString("GET")));

        verify(audioUrls, never()).sign(any(), anyLong());
        assertThat(issuances()).isEmpty();
        for (int request = 1; request <= 30; request++) {
            audioUrl(partner, eventId, resultId, musicId).andExpect(status().isOk());
        }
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
        UUID resultId = savedResult(NOW, musicId);
        turnOnRecommendation(artist);
        afterSigning(() -> jdbcTemplate.update("UPDATE users SET status = 'WITHDRAWN' WHERE id = ?", partner.getId()));

        expectError(audioUrl(partner, eventId, resultId, musicId), 403, "ACCESS_DENIED");
        assertThat(issuances()).isEmpty();
    }

    @Test
    void refusesAResultThatStoppedBeingTheLatestAfterTheUrlWasSigned() throws Exception {
        UUID musicId = playableSong();
        UUID resultId = savedResult(NOW, musicId);
        turnOnRecommendation(artist);
        afterSigning(() -> savedResult(NOW.plusSeconds(1), musicId));

        audioUrl(partner, eventId, resultId, musicId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RECOMMENDATION_OUTDATED"))
                .andExpect(jsonPath("$.url").doesNotExist());
        assertThat(issuances()).isEmpty();
    }

    @Test
    void signsTheNewRevisionWhenTheMusicIsRevisedAfterSigning() throws Exception {
        UUID musicId = playableSong();
        UUID resultId = savedResult(NOW, musicId);
        turnOnRecommendation(artist);
        AtomicInteger signings = new AtomicInteger();
        afterSigning(() -> {
            if (signings.incrementAndGet() == 1) {
                reviseTo(musicId, 2);
            }
        });

        audioUrl(partner, eventId, resultId, musicId)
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
        UUID resultId = savedResult(NOW, musicId);
        turnOnRecommendation(artist);
        AtomicInteger signings = new AtomicInteger();
        afterSigning(() -> reviseTo(musicId, signings.incrementAndGet() + 1));

        try (LogCapture capture = LogCapture.start(environment)) {
            audioUrl(partner, eventId, resultId, musicId)
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("PLAYBACK_UNAVAILABLE"))
                    .andExpect(jsonPath("$.url").doesNotExist());

            assertThat(capture.lines())
                    .filteredOn(line -> line.contains("\"level\":\"WARN\"") && line.contains("Recommendations"))
                    .hasSize(1);
            assertNoSignedUrlIn(capture);
        }
        assertThat(signings).hasValue(2);
        assertThat(issuances()).isEmpty();
    }

    @Test
    void answersUnavailableWhenTheCallersAccountStaysLocked() throws Exception {
        UUID musicId = playableSong();
        UUID resultId = savedResult(NOW, musicId);
        turnOnRecommendation(artist);

        // 닫는 순서가 연결 → 실행기라서, 실패해도 잠금이 먼저 풀려 요청 스레드가 끝난다
        try (ExecutorService requests = Executors.newSingleThreadExecutor();
                LogCapture capture = LogCapture.start(environment);
                Connection holder = dataSource.getConnection();
                Statement lock = holder.createStatement()) {
            holder.setAutoCommit(false);
            lock.execute("SELECT id FROM users WHERE id = '" + partner.getId() + "' FOR UPDATE");
            Future<ResultActions> response = requests.submit(() -> audioUrl(partner, eventId, resultId, musicId));

            assertThat(response).succeedsWithin(Duration.ofSeconds(10));
            expectError(response.get(), 503, "PLAYBACK_UNAVAILABLE");
            assertThat(capture.lines())
                    .filteredOn(line -> line.contains("\"level\":\"WARN\"") && line.contains("Recommendations"))
                    .hasSize(1);
            assertNoSignedUrlIn(capture);
            holder.rollback();
        }
        assertThat(issuances()).isEmpty();
    }

    /** 교착은 시험에서 만들기 어려워 기록 단계가 그 SQL state로 실패하게 한다. */
    @Test
    void answersUnavailableWhenRecordingDeadlocks() throws Exception {
        UUID musicId = playableSong();
        UUID resultId = savedResult(NOW, musicId);
        turnOnRecommendation(artist);
        doThrow(new PessimisticLockingFailureException("deadlock", new SQLException("deadlock detected", "40P01")))
                // MANDATORY 프록시 안쪽을 stub한다
                .when(AopTestUtils.<AudioUrlIssuanceTable>getUltimateTargetObject(issuanceTable))
                .insertEventRecommendation(any(), any(), any(), any());

        try (LogCapture capture = LogCapture.start(environment)) {
            expectError(audioUrl(partner, eventId, resultId, musicId), 503, "PLAYBACK_UNAVAILABLE");

            // 교착과 잠금 대기 초과를 로그에서 가를 수 있어야 한다
            assertThat(capture.lines())
                    .filteredOn(line -> line.contains("\"level\":\"WARN\"") && line.contains("Recommendations"))
                    .singleElement()
                    .asString()
                    .contains("40P01");
        }
    }

    /** 철회한 뒤에 새 주소가 나가면 안 된다(D8). */
    @ParameterizedTest
    @EnumSource(
            value = Hidden.class,
            names = {"ARTIST_TURNED_OFF", "ARTIST_WITHDRAWN"})
    void givesNoUrlWhenTheArtistLeftAfterItWasSigned(Hidden change) throws Exception {
        UUID musicId = playableSong();
        UUID resultId = savedResult(NOW, musicId);
        turnOnRecommendation(artist);
        afterSigning(() -> {
            try {
                hide(musicId, change);
            } catch (Exception failed) {
                throw new IllegalStateException(failed);
            }
        });

        expectError(audioUrl(partner, eventId, resultId, musicId), 404, "MUSIC_NOT_FOUND");
        assertThat(issuances()).isEmpty();
    }

    /** 끄기가 먼저 시작했으면 그 커밋을 기다린 뒤 다시 판정한다. */
    @Test
    void waitsForATurnOffInProgressAndThenGivesNoUrl() throws Exception {
        UUID musicId = playableSong();
        UUID resultId = savedResult(NOW, musicId);
        turnOnRecommendation(artist);

        try (ExecutorService requests = Executors.newSingleThreadExecutor();
                Connection turnOff = dataSource.getConnection();
                Statement statement = turnOff.createStatement()) {
            turnOff.setAutoCommit(false);
            statement.execute("SELECT id FROM users WHERE id = '" + artist.getId() + "' FOR SHARE");
            statement.execute("SELECT pg_advisory_xact_lock(hashtextextended('ai_analysis_consent:' || '"
                    + artist.getId() + "'::uuid, 0))");
            statement.execute("UPDATE ai_analysis_consents SET ended_at = consented_at, end_reason = 'WITHDRAWN' "
                    + "WHERE artist_id = '" + artist.getId() + "'");
            Future<ResultActions> response = requests.submit(() -> audioUrl(partner, eventId, resultId, musicId));
            awaitLockWait("pg_advisory_xact_lock_shared");

            turnOff.commit();

            assertThat(response).succeedsWithin(Duration.ofSeconds(10));
            expectError(response.get(), 404, "MUSIC_NOT_FOUND");
        }
        assertThat(issuances()).isEmpty();
    }

    /** 이 문장 조각을 가진 연결이 잠금을 기다릴 때까지 기다린다. 잠깐 자는 것으로 순서를 가정하지 않는다. */
    private void awaitLockWait(String queryFragment) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            Long waiting = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query LIKE ?",
                    Long.class,
                    "%" + queryFragment + "%");
            if (waiting != null && waiting >= 1) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("잠금을 기다리는 문장이 없다: " + queryFragment);
    }

    /** 같은 아티스트의 재생끼리는 기다리지 않고, 끄기만 두 요청이 끝나기를 기다린다. */
    @Test
    void doesNotSerializeTheRequestsForOneArtist() throws Exception {
        UUID first = playableSong();
        UUID second = playableSong();
        UUID resultId = savedResult(NOW, first, second);
        turnOnRecommendation(artist);
        CountDownLatch recording = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
                    if (recording.getCount() == 1) {
                        recording.countDown();
                        release.await(10, TimeUnit.SECONDS);
                    }
                    return invocation.callRealMethod();
                })
                .when(AopTestUtils.<AudioUrlIssuanceTable>getUltimateTargetObject(issuanceTable))
                .insertEventRecommendation(any(), any(), any(), any());

        try (ExecutorService requests = Executors.newCachedThreadPool()) {
            Future<ResultActions> paused = requests.submit(() -> audioUrl(partner, eventId, resultId, first));
            assertThat(recording.await(10, TimeUnit.SECONDS)).isTrue();

            audioUrl(partner, eventId, resultId, second).andExpect(status().isOk());
            Future<ResultActions> turnOff = requests.submit(() ->
                    mockMvc.perform(delete("/api/v1/me/ai-recommendation").header("Authorization", bearer(artist))));
            awaitLockWait("pg_advisory_xact_lock(");
            release.countDown();

            paused.get(10, TimeUnit.SECONDS).andExpect(status().isOk());
            turnOff.get(10, TimeUnit.SECONDS).andExpect(status().isNoContent());
        }
        assertThat(issuances()).hasSize(2);
    }

    /** 잠금과 조회에 시간을 써 남은 시간이 30초 미만이면 기록하지 않는다. */
    @Test
    void recordsNothingWhenTheSignedUrlIsAboutToExpire() throws Exception {
        UUID musicId = playableSong();
        UUID resultId = savedResult(NOW, musicId);
        turnOnRecommendation(artist);
        Instant expiresAt = NOW.plus(Duration.ofMinutes(10));
        afterSigning(() -> clock.set(expiresAt.minusSeconds(29)));

        try (LogCapture capture = LogCapture.start(environment)) {
            expectError(audioUrl(partner, eventId, resultId, musicId), 503, "PLAYBACK_UNAVAILABLE");

            assertThat(capture.lines())
                    .filteredOn(line -> line.contains("\"level\":\"WARN\"") && line.contains("Recommendations"))
                    .hasSize(1);
            assertNoSignedUrlIn(capture);
        }
        assertThat(issuances()).isEmpty();

        clock.set(NOW);
        afterSigning(() -> clock.set(expiresAt.minusSeconds(30)));
        audioUrl(partner, eventId, resultId, musicId).andExpect(status().isOk());
    }

    /** 만료된 주소는 200으로 주지 않는다. 이미 커밋한 기록은 남는다. */
    @Test
    void doesNotAnswerWithAnExpiredUrl() throws Exception {
        UUID musicId = playableSong();
        UUID resultId = savedResult(NOW, musicId);
        turnOnRecommendation(artist);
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
                .insertEventRecommendation(any(), any(), any(), any());

        try (LogCapture capture = LogCapture.start(environment)) {
            audioUrl(partner, eventId, resultId, musicId)
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("PLAYBACK_UNAVAILABLE"))
                    .andExpect(jsonPath("$.url").doesNotExist());

            assertThat(capture.lines())
                    .filteredOn(line -> line.contains("\"level\":\"WARN\"") && line.contains("Recommendations"))
                    .hasSize(1);
            assertNoSignedUrlIn(capture);
        }
        clock.set(NOW);
        assertThat(issuances()).hasSize(1);
    }

    /** 서명하지 못하면 기록하지 않는다. */
    @Test
    void answersUnavailableWhenSigningFails() throws Exception {
        UUID musicId = playableSong();
        UUID resultId = savedResult(NOW, musicId);
        turnOnRecommendation(artist);
        S3Presigner withoutCredentials = mock(S3Presigner.class);
        when(withoutCredentials.presignGetObject(ArgumentMatchers.<Consumer<GetObjectPresignRequest.Builder>>any()))
                .thenThrow(SdkClientException.create("자격 증명을 찾지 못했다"));
        Object presigner = ReflectionTestUtils.getField(audioUrls, "presigner");
        ReflectionTestUtils.setField(audioUrls, "presigner", withoutCredentials);

        try (LogCapture capture = LogCapture.start(environment)) {
            expectError(audioUrl(partner, eventId, resultId, musicId), 503, "PLAYBACK_UNAVAILABLE");

            assertThat(capture.lines())
                    .filteredOn(line -> line.contains("\"level\":\"ERROR\""))
                    .hasSize(1);
            assertNoSignedUrlIn(capture);
        } finally {
            ReflectionTestUtils.setField(audioUrls, "presigner", presigner);
        }
        assertThat(issuances()).isEmpty();
    }

    /** 기록이 커밋되지 않으면 주소를 주지 않는다. 커밋 때 실패하는 지연 트리거로 만든다. */
    @Test
    void givesNoUrlWhenTheRecordCannotBeCommitted() throws Exception {
        UUID musicId = playableSong();
        UUID resultId = savedResult(NOW, musicId);
        turnOnRecommendation(artist);
        jdbcTemplate.execute("CREATE FUNCTION test_fail_at_commit() RETURNS trigger LANGUAGE plpgsql "
                + "AS 'BEGIN RAISE EXCEPTION ''commit failure''; END'");
        try {
            jdbcTemplate.execute("CREATE CONSTRAINT TRIGGER test_fail_at_commit AFTER INSERT ON audio_url_issuances "
                    + "DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION test_fail_at_commit()");

            audioUrl(partner, eventId, resultId, musicId)
                    .andExpect(status().isInternalServerError())
                    .andExpect(jsonPath("$.url").doesNotExist());
        } finally {
            jdbcTemplate.execute("DROP FUNCTION test_fail_at_commit() CASCADE");
        }
        assertThat(issuances()).isEmpty();
    }

    /** 서명한 주소는 그 자체가 열쇠라서 로그에 남기지 않는다. */
    @Test
    void neverLogsTheSignedUrl() throws Exception {
        UUID musicId = playableSong();
        UUID resultId = savedResult(NOW, musicId);
        turnOnRecommendation(artist);

        try (LogCapture capture = LogCapture.start(environment)) {
            audioUrl(partner, eventId, resultId, musicId)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.url").value(containsString("X-Amz-Signature")));

            assertNoSignedUrlIn(capture);
        }
    }

    private static void assertNoSignedUrlIn(LogCapture capture) {
        assertThat(capture.lines()).noneMatch(line -> line.contains("X-Amz-Signature"));
    }

    private static void expectError(ResultActions response, int httpStatus, String code) throws Exception {
        response.andExpect(status().is(httpStatus)).andExpect(jsonPath("$.code").value(code));
    }

    private ResultActions audioUrl(User caller, Object event, Object resultId, Object musicId) throws Exception {
        return mockMvc.perform(get(
                        "/api/v1/events/{eventId}/recommendations/{recommendationId}/music/{musicId}/audio-url",
                        event,
                        resultId,
                        musicId)
                .header("Authorization", bearer(caller)));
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
                        .content("{\"consentVersion\": \"v1\", \"revision\": 0}"))
                .andExpect(status().isOk());
    }

    /** 곡마다 지금의 revision 1을 담은 추천 결과를 이 행사에 저장한다. 순서가 rank다. */
    private UUID savedResult(Instant createdAt, UUID... musicIds) {
        List<RankedMusic> ranked = Arrays.stream(musicIds)
                .map(musicId -> new RankedMusic(
                        new EligibleMusic(musicId, 1, artist.getId(), List.of(EligibilityCondition.ACCOUNT_ACTIVE)),
                        90.0))
                .toList();
        ResultDraft draft = new ResultDraft(
                uuidV7Generator.generate(),
                UUID.fromString(eventId),
                partner.getId(),
                new MusicConditions(EventType.UNIVERSITY_FESTIVAL, List.of(Genre.ROCK), null, null, null),
                "an energetic rock song",
                1,
                new EventFingerprint("0123456789abcdef".repeat(4)),
                new Ranking("v1", ranked));
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> results.insert(draft, createdAt));
        return draft.id();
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
}

package com.nsu.capstone.music;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * AI 추천 동의와 AI 전송의 인수 기준(ADR ai_recommendation_optin/00 결정 12). 게이트는 운영 생성자로 만들고, 동의는 설정 API로
 * 켜고 끈다. AI는 로컬 HTTP 대역이다.
 */
class AudioRegistrationConsentIntegrationTest extends EventIntegrationTestBase {

    private static final String SETTING_PATH = "/api/v1/me/ai-recommendation";

    private static final String PROFILE = "cd".repeat(32);

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private MusicTransactions transactions;

    @Autowired
    private MusicTable songs;

    @Autowired
    private MusicRequestSlots slots;

    @Autowired
    private InputRejections rejections;

    private final FakeAudioAi ai = new FakeAudioAi();

    private final RecordingObjectStore store = new RecordingObjectStore();

    private final RegistrationAlerts alerts =
            new RegistrationAlerts(new RecordingAlertSender(), Duration.ofMinutes(10), Clock.systemUTC());

    private AudioRegistrationTable attempts;

    private AudioRegistrationRun run;

    private User artist;

    @BeforeEach
    void assemble() {
        artist = newUser(UserRole.ARTIST, "registration-consent@example.com");
        RegistrationSendGate gate = new RegistrationSendGate(
                jdbc,
                new RegistrationSendGate.Budgets(
                        Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofMinutes(5)));
        attempts = new AudioRegistrationTable(
                jdbc,
                transactionManager,
                gate.eligibleSql(),
                2,
                Duration.ofMinutes(10),
                Duration.ofMinutes(1),
                Duration.ofHours(1));
        RevisionTransitions transitions =
                new RevisionTransitions(slots, transactions, songs, attempts, Duration.ofSeconds(3), false);
        HttpAudioEmbeddingClient.Timeouts timeouts =
                new HttpAudioEmbeddingClient.Timeouts(Duration.ofSeconds(2), Duration.ofSeconds(2));
        HttpAudioEmbeddingClient client = new HttpAudioEmbeddingClient(ai.baseUrl(), timeouts, timeouts);
        run = new AudioRegistrationRun(
                new AttemptPolicy(Duration.ofMillis(10), Duration.ofMillis(10), 2),
                gate,
                client,
                store,
                attempts,
                transitions,
                rejections,
                alerts,
                new ActiveNotifier(false, gate, client, attempts, alerts));
    }

    /** 동의와 revision이 users를 참조하므로 다른 테스트 클래스의 사용자 정리가 막히지 않게 지운다. */
    @AfterEach
    void cleanUp() {
        ai.close();
        alerts.stop();
        jdbcTemplate.update("DELETE FROM ai_analysis_consents");
        jdbcTemplate.update("DELETE FROM ai_recommendation_revisions");
    }

    @Test
    void 꺼진_동안_올린_PROCESSING_곡은_켠_뒤_다음_전송_시도에서_보낸다() throws Exception {
        UUID musicId = uploadSong();
        sendDueSongs();
        assertThat(ai.requests).isEmpty();

        turnOn();
        ai.answer(201, ready());
        sendDueSongs();

        assertThat(ai.requests).singleElement().satisfies(request -> {
            assertThat(request.method()).isEqualTo("PUT");
            assertThat(request.uri().getPath()).isEqualTo("/internal/v1/audio-embeddings/" + musicId);
        });
    }

    @Test
    void AI_추천을_켜지_않은_아티스트가_올린_곡은_AI를_부르지_않는다() {
        uploadSong();

        sendDueSongs();

        assertThat(ai.requests).isEmpty();
    }

    @Test
    void 점유한_뒤라도_끈_커밋_뒤에_시작한_전송_시도는_보내지_않는다() throws Exception {
        turnOn();
        uploadSong();
        List<ClaimedRevision> claimed = attempts.claim(2);
        assertThat(claimed).hasSize(1);

        turnOff();
        claimed.forEach(run::process);

        assertThat(ai.requests).isEmpty();
    }

    @Test
    void 곡_A만_자격일_때_동의를_철회하면_나중에_중단이_풀린_곡_B는_AI를_부르지_않는다() throws Exception {
        turnOn();
        UUID eligible = uploadSong();
        UUID suspended = uploadSong();
        setSuspended(suspended, true);
        ai.answer(201, ready());
        sendDueSongs();

        turnOff();
        setSuspended(suspended, false);
        sendDueSongs();

        assertThat(ai.requests)
                .extracting(request -> request.uri().getPath())
                .containsExactly("/internal/v1/audio-embeddings/" + eligible);
    }

    /** 배경 작업의 tick처럼 보낼 때가 된 곡을 점유해 처리한다. */
    private void sendDueSongs() {
        attempts.claim(2).forEach(run::process);
    }

    /** 같은 아티스트는 같은 원본을 두 번 올리지 못해 곡마다 내용이 다르다. */
    private UUID uploadSong() {
        byte[] content = ("원본 음원 " + UUID.randomUUID()).getBytes(UTF_8);
        UUID musicId = RegistrationFixtures.processingSong(jdbcTemplate, artist.getId(), content);
        store.contents.put(
                jdbcTemplate.queryForObject(
                        "SELECT object_key FROM music_audio_revisions WHERE music_id = ?", String.class, musicId),
                content);
        return musicId;
    }

    /** 한 번도 설정을 바꾸지 않은 아티스트의 revision은 0이다. */
    private void turnOn() throws Exception {
        mockMvc.perform(put(SETTING_PATH)
                        .header("Authorization", bearer(artist))
                        .contentType(APPLICATION_JSON)
                        .content("{\"consentVersion\": \"v1\", \"revision\": 0}"))
                .andExpect(status().isOk());
    }

    private void turnOff() throws Exception {
        mockMvc.perform(delete(SETTING_PATH).header("Authorization", bearer(artist)))
                .andExpect(status().isNoContent());
    }

    private void setSuspended(UUID musicId, boolean suspended) {
        jdbcTemplate.update(
                "UPDATE music SET suspended_at = CASE WHEN ? THEN now() END WHERE id = ?", suspended, musicId);
    }

    private static String ready() {
        return "{\"generationProfileSha256\":\"" + PROFILE + "\"}";
    }
}

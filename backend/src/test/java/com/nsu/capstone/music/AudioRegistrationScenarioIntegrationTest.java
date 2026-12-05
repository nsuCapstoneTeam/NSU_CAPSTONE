package com.nsu.capstone.music;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

/** 점유, AI 처리 중 구간, 게이트를 여러 시도에 걸쳐 본다(ADR music_upload/06 §19). AI는 로컬 HTTP 대역이다. */
@ExtendWith(OutputCaptureExtension.class)
class AudioRegistrationScenarioIntegrationTest extends EventIntegrationTestBase {

    private static final String PROFILE = "cd".repeat(32);

    private static final Duration HOLD = Duration.ofMinutes(5);

    private static final Duration READ_TIMEOUT = Duration.ofMillis(500);

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DataSource dataSource;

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

    private RegistrationSendGate gate;

    private AudioRegistrationTable attempts;

    private AudioRegistrationRun run;

    private UUID artistId;

    @BeforeEach
    void assemble() {
        artistId = newUser(UserRole.ARTIST, "registration-scenario@example.com").getId();
        gate = gate(Duration.ofSeconds(5));
        attempts = table(1);
        RevisionTransitions transitions =
                new RevisionTransitions(slots, transactions, songs, attempts, Duration.ofSeconds(1), false);
        HttpAudioEmbeddingClient.Timeouts timeouts =
                new HttpAudioEmbeddingClient.Timeouts(Duration.ofSeconds(2), READ_TIMEOUT);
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

    @AfterEach
    void stop() {
        ai.close();
        alerts.stop();
    }

    @Test
    void 응답만_끊긴_PUT_뒤에는_hold_동안_다른_곡을_점유하지_않고_그_곡을_다시_조회해_끝낸_뒤에_다음_곡을_점유한다() {
        UUID first = song(artistId);
        UUID second = song(artistId);
        jdbcTemplate.update("""
                INSERT INTO music_audio_registrations (music_id, audio_revision, attempts, next_attempt_at,
                    generation_profile_sha256, created_at, updated_at)
                VALUES (?, 1, 0, now() - interval '1 hour', decode(?, 'hex'), now(), now())
                """, first, PROFILE);
        ai.answer(404, "{}");
        stall();
        ai.answer(503, "{}");

        run.process(claimOnly(first));

        assertThat(ai.requests).extracting(FakeAudioAi.Request::method).containsExactly("GET", "PUT", "GET");
        assertThat(attempts.claim(1)).isEmpty();

        makeDue(first);
        ai.answer(200, "{\"state\":\"ready\",\"sourceSha256\":\"" + sha256(first) + "\"}");

        run.process(claimOnly(first));

        assertThat(status(first)).isEqualTo("ACTIVE");
        claimOnly(second);
    }

    @Test
    void PUT을_보낸_직후_죽은_작업의_점유가_만료돼도_hold_동안_다른_곡은_점유하지_않고_hold가_지나면_점유한다() {
        UUID first = song(artistId);
        UUID second = song(artistId);
        assertThat(gate.checkRegister(claimOnly(first), RegistrationSendGate.Call.PUT))
                .isInstanceOf(RegistrationSendGate.GateResult.Allowed.class);

        expireLease(first);

        claimOnly(first);

        expireLease(first);
        jdbcTemplate.update(
                "UPDATE music_audio_registrations SET ai_busy_until = now() - interval '1 second' WHERE music_id = ?",
                first);

        claimOnly(second);
    }

    @Test
    void 판정을_남기기_전에_죽은_시도_뒤에는_같은_원본을_한_번_더_보내_FAILED로_끝내고_다시_점유하지_않는다() {
        UUID only = song(artistId);
        gate.checkRegister(claimOnly(only), RegistrationSendGate.Call.PUT);
        expireLease(only);
        ai.answer(422, "{\"code\":\"INVALID_AUDIO_INPUT\",\"retryable\":false}");

        run.process(claimOnly(only));

        assertThat(ai.requests).extracting(FakeAudioAi.Request::method).containsExactly("PUT");
        assertThat(status(only)).isEqualTo("FAILED");
        assertThat(attempts.claim(1)).isEmpty();
    }

    @Test
    void 첫_PUT이_timeout되고_재전송만_401이면_첫_PUT이_남긴_기한까지_다른_곡을_점유하지_않는다() {
        UUID first = song(artistId);
        song(artistId);
        AtomicReference<OffsetDateTime> firstMark = new AtomicReference<>();
        AtomicReference<OffsetDateTime> resendMark = new AtomicReference<>();
        ai.answer(exchange -> {
            firstMark.set(busy(first));
            outlastReadTimeout();
        });
        ai.answer(exchange -> {
            resendMark.set(busy(first));
            exchange.sendResponseHeaders(401, -1);
        });

        run.process(claimOnly(first));

        assertThat(ai.requests).extracting(FakeAudioAi.Request::method).containsExactly("PUT", "PUT");
        assertThat(resendMark.get()).isAfter(firstMark.get());
        assertThat(busy(first)).isEqualTo(firstMark.get());
        assertThat(attempts.claim(1)).isEmpty();
    }

    @Test
    void 바로_거절되는_곡은_자리를_돌려줘_다음_tick에_다른_곡이_등록된다() {
        UUID refused = song(artistId);
        UUID second = song(artistId);
        ai.answer(413, "{}");
        run.process(claimOnly(refused));
        ai.answer(201, "{\"generationProfileSha256\":\"" + PROFILE + "\"}");

        run.process(claimOnly(second));

        assertThat(busy(refused)).isNull();
        assertThat(status(second)).isEqualTo("ACTIVE");
    }

    @Test
    void 처리_중이라는_답이_늘린_기한은_앞선_PUT의_되돌리기가_지우지_않는다() throws InterruptedException {
        UUID only = song(artistId);
        RegistrationSendGate quick = gate(Duration.ofMillis(1));
        ClaimedRevision claimed = claimOnly(only);
        RegistrationSendGate.GateResult.Allowed allowed =
                (RegistrationSendGate.GateResult.Allowed) quick.checkRegister(claimed, RegistrationSendGate.Call.PUT);
        Thread.sleep(20);
        quick.holdBusy(claimed);
        OffsetDateTime extended = busy(only);

        attempts.restoreBusy(claimed, allowed.mark().orElseThrow());

        assertThat(busy(only)).isEqualTo(extended);
    }

    @Test
    void 아티스트_잠금에_막혀_못_끝낸_곡_뒤에는_늦게_올린_다른_아티스트의_곡이_점유된다() throws SQLException {
        UUID blocked = song(artistId);
        UUID otherArtist = newUser(UserRole.ARTIST, "registration-scenario-other@example.com")
                .getId();
        UUID later = song(otherArtist);
        store.contents.put(objectKey(blocked), "다른 바이트".getBytes(UTF_8));

        try (Connection blocker = dataSource.getConnection()) {
            blocker.setAutoCommit(false);
            try (PreparedStatement lock = blocker.prepareStatement("SELECT 1 FROM users WHERE id = ? FOR UPDATE")) {
                lock.setObject(1, artistId);
                lock.executeQuery().close();
            }
            run.process(claimOnly(blocked));
            blocker.rollback();
        }

        assertThat(status(blocked)).isEqualTo("PROCESSING");
        claimOnly(later);
    }

    @Test
    void 상태_조회와_전송_사이에_지운_곡은_보내지_않는다() {
        UUID only = song(artistId);
        jdbcTemplate.update("""
                INSERT INTO music_audio_registrations (music_id, audio_revision, attempts, next_attempt_at,
                    generation_profile_sha256, created_at, updated_at)
                VALUES (?, 1, 0, now(), decode(?, 'hex'), now(), now())
                """, only, PROFILE);
        ai.answer(exchange -> {
            jdbcTemplate.update(
                    "UPDATE music SET deleted_at = now(), deleted_reason = 'AI_INPUT_REJECTED' WHERE id = ?", only);
            exchange.sendResponseHeaders(404, -1);
        });

        run.process(claimOnly(only));

        assertThat(ai.requests).extracting(FakeAudioAi.Request::method).containsExactly("GET");
    }

    @Test
    void 두_작업자가_동시에_점유해도_전역_사용_수가_max_in_flight를_넘지_않는다() throws Exception {
        for (int i = 0; i < 4; i++) {
            song(artistId);
        }
        for (int round = 0; round < 20; round++) {
            jdbcTemplate.update("DELETE FROM music_audio_registrations");

            List<ClaimedRevision> claimed = together(() -> attempts.claim(1));

            assertThat(claimed).hasSizeLessThanOrEqualTo(1);
        }
    }

    @Test
    void 지연_곡은_한_번에_batch까지만_세고_두_서버가_함께_세어도_한_곡은_한_번만_센다() throws Exception {
        for (int i = 0; i < 12; i++) {
            song(artistId);
        }
        jdbcTemplate.update("UPDATE music_audio_revisions SET created_at = now() - interval '1 hour'");
        AudioRegistrationTable eligible = attempts;

        assertThat(eligible.markStuck(Duration.ofMinutes(30), 2)).hasSize(2);
        List<RevisionRef> rest = together(() -> eligible.markStuck(Duration.ofMinutes(30), 100));

        assertThat(rest).hasSize(10).doesNotHaveDuplicates();
        assertThat(eligible.markStuck(Duration.ofMinutes(30), 100)).isEmpty();
    }

    @Test
    void 곡_제목과_저장_키와_AI_응답_본문은_어떤_로그_줄에도_남지_않는다(CapturedOutput output) {
        UUID only = song(artistId);
        jdbcTemplate.update("UPDATE music SET title = '로그에-없어야-할-제목' WHERE id = ?", only);
        ai.answer(400, "{\"code\":\"BAD_REQUEST\",\"message\":\"로그에-없어야-할-본문\"}");

        run.process(claimOnly(only));
        makeDue(only);
        ai.answer(201, "로그에-없어야-할-깨진-본문");
        ai.answer(201, "로그에-없어야-할-깨진-본문");
        run.process(claimOnly(only));

        assertThat(output).contains(only.toString()).doesNotContain("로그에-없어야-할", objectKey(only));
    }

    private RegistrationSendGate gate(Duration registerBudget) {
        return new RegistrationSendGate(
                jdbc,
                new RegistrationSendGate.Budgets(Duration.ofSeconds(5), registerBudget, Duration.ofSeconds(5), HOLD),
                "SELECT id FROM users");
    }

    private AudioRegistrationTable table(int maxInFlight) {
        return new AudioRegistrationTable(
                jdbc,
                transactionManager,
                gate.eligibleSql(),
                maxInFlight,
                Duration.ofMinutes(10),
                Duration.ofMinutes(1),
                Duration.ofMinutes(5));
    }

    /** 올린 순서가 곧 점유 순서가 되게 곡마다 따로 넣는다. 같은 아티스트는 같은 원본을 두 번 올리지 못해 곡마다 내용이 다르다. */
    private UUID song(UUID owner) {
        byte[] content = ("원본 음원 " + UUID.randomUUID()).getBytes(UTF_8);
        UUID musicId = RegistrationFixtures.processingSong(jdbcTemplate, owner, content);
        store.contents.put(objectKey(musicId), content);
        return musicId;
    }

    private String sha256(UUID musicId) {
        return jdbcTemplate.queryForObject(
                "SELECT encode(sha256, 'hex') FROM music_audio_revisions WHERE music_id = ?", String.class, musicId);
    }

    private ClaimedRevision claimOnly(UUID expected) {
        List<ClaimedRevision> claimed = attempts.claim(1);
        assertThat(claimed).extracting(revision -> revision.ref().musicId()).containsExactly(expected);
        return claimed.getFirst();
    }

    private static <T> List<T> together(Supplier<List<T>> work) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        Supplier<List<T>> synchronizedWork = () -> {
            try {
                start.await();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            return work.get();
        };
        try (ExecutorService two = Executors.newFixedThreadPool(2)) {
            CompletableFuture<List<T>> first = CompletableFuture.supplyAsync(synchronizedWork, two);
            CompletableFuture<List<T>> second = CompletableFuture.supplyAsync(synchronizedWork, two);
            List<T> all = new ArrayList<>(first.get());
            all.addAll(second.get());
            return all;
        }
    }

    /** 읽기 상한이 지나도록 답하지 않는다. */
    private void stall() {
        ai.answer(exchange -> outlastReadTimeout());
    }

    private static void outlastReadTimeout() {
        try {
            Thread.sleep(READ_TIMEOUT.multipliedBy(4));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void makeDue(UUID musicId) {
        jdbcTemplate.update("UPDATE music_audio_registrations SET next_attempt_at = now() WHERE music_id = ?", musicId);
    }

    private void expireLease(UUID musicId) {
        jdbcTemplate.update(
                "UPDATE music_audio_registrations SET lease_until = now() - interval '1 second' WHERE music_id = ?",
                musicId);
    }

    private OffsetDateTime busy(UUID musicId) {
        return jdbcTemplate.queryForObject(
                "SELECT ai_busy_until FROM music_audio_registrations WHERE music_id = ?",
                OffsetDateTime.class,
                musicId);
    }

    private String objectKey(UUID musicId) {
        return jdbcTemplate.queryForObject(
                "SELECT object_key FROM music_audio_revisions WHERE music_id = ?", String.class, musicId);
    }

    private String status(UUID musicId) {
        return jdbcTemplate.queryForObject(
                "SELECT processing_status FROM music_audio_revisions WHERE music_id = ?", String.class, musicId);
    }
}

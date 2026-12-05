package com.nsu.capstone.music;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.domain.UserRole;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

/** AI 음원 등록 한 시도(ADR music_upload/06 §7·§8·§9). AI는 로컬 HTTP 대역이다. */
@ExtendWith(OutputCaptureExtension.class)
class AudioRegistrationRunIntegrationTest extends EventIntegrationTestBase {

    private static final byte[] CONTENT = "원본 음원".getBytes(UTF_8);

    private static final String PROFILE = "cd".repeat(32);

    private static final Duration HOLD = Duration.ofMinutes(5);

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
    private MusicProperties properties;

    @Autowired
    private InputRejections rejections;

    private final FakeAudioAi ai = new FakeAudioAi();

    private final RecordingObjectStore store = new RecordingObjectStore();

    private final RecordingAlertSender operator = new RecordingAlertSender();

    private final RegistrationAlerts alerts =
            new RegistrationAlerts(operator, Duration.ofMinutes(10), Clock.systemUTC());

    private UUID artistId;

    private UUID musicId;

    private AudioRegistrationTable attempts;

    private AudioRegistrationRun run;

    @BeforeEach
    void createSong() {
        artistId = newUser(UserRole.ARTIST, "registration-run@example.com").getId();
        musicId = RegistrationFixtures.processingSong(jdbcTemplate, artistId, CONTENT);
        store.contents.put(objectKey(musicId), CONTENT);
        RegistrationSendGate gate = gate("SELECT id FROM users");
        attempts = new AudioRegistrationTable(
                jdbc,
                transactionManager,
                gate.eligibleSql(),
                1,
                Duration.ofMinutes(10),
                Duration.ofMinutes(1),
                Duration.ofHours(1));
        run = runWith(gate);
    }

    private RegistrationSendGate gate(String enabledArtists) {
        return new RegistrationSendGate(
                jdbc,
                new RegistrationSendGate.Budgets(
                        Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(5), HOLD),
                enabledArtists);
    }

    private AudioRegistrationRun runWith(RegistrationSendGate gate) {
        return runWith(gate, false);
    }

    private AudioRegistrationRun runWith(RegistrationSendGate gate, boolean notifyActive) {
        return runWith(gate, notifyActive, Duration.ofSeconds(2));
    }

    private AudioRegistrationRun runWith(RegistrationSendGate gate, boolean notifyActive, Duration readTimeout) {
        HttpAudioEmbeddingClient.Timeouts timeouts =
                new HttpAudioEmbeddingClient.Timeouts(Duration.ofSeconds(2), readTimeout);
        RevisionTransitions transitions =
                new RevisionTransitions(slots, transactions, songs, attempts, Duration.ofSeconds(3), notifyActive);
        HttpAudioEmbeddingClient client = new HttpAudioEmbeddingClient(ai.baseUrl(), timeouts, timeouts);
        return new AudioRegistrationRun(
                new AttemptPolicy(Duration.ofMillis(10), Duration.ofMillis(10), 2),
                gate,
                client,
                store,
                attempts,
                transitions,
                rejections,
                alerts,
                new ActiveNotifier(notifyActive, gate, client, attempts, alerts));
    }

    @Test
    void 통지를_켜면_ACTIVE를_커밋한_작업자가_바로_한_번_통지하고_통지_시각을_남긴다() {
        run = runWith(gate("SELECT id FROM users"), true);
        ai.answer(201, ready());
        ai.answer(204, "");

        run.process(claim());

        assertThat(ai.requests)
                .extracting(request -> request.uri().getPath())
                .containsExactly(
                        "/internal/v1/audio-embeddings/" + musicId,
                        "/internal/v1/audio-embeddings/" + musicId + "/active");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT active_notified_at IS NOT NULL FROM music_audio_registrations WHERE music_id = ?",
                        Boolean.class,
                        musicId))
                .isTrue();
    }

    @AfterEach
    void stopAi() {
        ai.close();
        alerts.stop();
    }

    @Test
    void 원본을_한_번_보내_ready를_받으면_ACTIVE가_되고_profile을_남기며_점유가_풀린다() {
        ai.answer(201, ready());

        run.process(claim());

        assertThat(status()).isEqualTo("ACTIVE");
        assertThat(attempt())
                .containsEntry("profile", PROFILE)
                .containsEntry("lease_token", null)
                .containsEntry("ai_busy_until", null);
        assertThat(ai.requests).singleElement().satisfies(request -> {
            assertThat(request.method()).isEqualTo("PUT");
            assertThat(request.text()).contains("원본 음원");
        });
    }

    @Test
    void 보내기_전_확인이_막으면_호출하지_않고_실패로_세지_않게_점유를_푼다() {
        ai.answer(201, ready());
        ClaimedRevision claimed = claim();
        jdbcTemplate.update("UPDATE music SET suspended_at = now() WHERE id = ?", musicId);

        run.process(claimed);

        assertThat(ai.requests).isEmpty();
        assertThat(status()).isEqualTo("PROCESSING");
        assertThat(attempt())
                .containsEntry("attempts", 0)
                .containsEntry("lease_token", null)
                .containsEntry("due", true);
    }

    @Test
    void 설정_오류_거절은_같은_시도에서_다시_보내지_않고_실패로_세어_연기한다() {
        ai.answer(413, "{}");

        run.process(claim());

        assertThat(ai.requests).hasSize(1);
        assertThat(status()).isEqualTo("PROCESSING");
        assertThat(attempt())
                .containsEntry("attempts", 1)
                .containsEntry("lease_token", null)
                .containsEntry("due", false);
    }

    @ParameterizedTest
    @CsvSource({"413, '{}'", "429, '{\"retryable\":false}'"})
    void 처리_전에_거절된_PUT은_AI_처리_중_기한을_보내기_전_값으로_되돌린다(int refusal, String body) {
        ai.answer(refusal, body);

        run.process(claim());

        assertThat(attempt()).containsEntry("ai_busy_until", null);
    }

    @ParameterizedTest
    @CsvSource({"500, '{}'", "409, '{\"code\":\"SOMETHING_ELSE\"}'", "409, '<html></html>'"})
    void AI가_처리했는지_모르는_답은_AI_처리_중_기한을_남긴다(int status, String body) {
        ai.answer(status, body);

        run.process(claim());

        assertThat(attempt().get("ai_busy_until")).isNotNull();
    }

    @Test
    void profile을_알면_상태부터_조회하고_같은_원본의_ready면_보내지_않고_ACTIVE다() {
        ai.answer(200, statusOf("ready"));
        ClaimedRevision claimed = claimKnowingProfile();
        store.contents.clear();

        run.process(claimed);

        assertThat(status()).isEqualTo("ACTIVE");
        assertThat(attempt()).containsEntry("profile", PROFILE);
        assertThat(ai.requests).singleElement().satisfies(request -> {
            assertThat(request.method()).isEqualTo("GET");
            assertThat(request.uri().getQuery()).contains("generationProfileSha256=" + PROFILE);
        });
    }

    private static String statusOf(String state) {
        return "{\"state\":\"" + state + "\",\"sourceSha256\":\""
                + Sha256.of(CONTENT).hex() + "\"}";
    }

    /** 앞 시도에서 profile을 받은 곡을 다시 점유한다. */
    private ClaimedRevision claimKnowingProfile() {
        claim();
        setAttempt(
                "lease_token = NULL, lease_until = NULL, generation_profile_sha256 = decode('" + PROFILE + "', 'hex')");
        return claim();
    }

    private void setAttempt(String assignments) {
        jdbcTemplate.update("UPDATE music_audio_registrations SET " + assignments + " WHERE music_id = ?", musicId);
    }

    @ParameterizedTest
    @ValueSource(strings = {"원본 읍원", "원본 음원 그리고 더"})
    void 저장된_원본의_크기나_SHA가_기록과_다르면_보내지_않고_FAILED다(String stored) {
        store.contents.put(objectKey(musicId), stored.getBytes(UTF_8));

        run.process(claim());

        assertThat(ai.requests).isEmpty();
        assertThat(status()).isEqualTo("FAILED");
        assertThat(attempt()).containsEntry("lease_token", null).containsEntry("ai_verdict", null);
    }

    @Test
    void 원본을_읽지_못하면_PROCESSING으로_두고_실패로_세어_연기한다() {
        for (SourceRead unread : List.of(
                new SourceRead.Unavailable("NoSuchKey"),
                new SourceRead.TimedOut(),
                new SourceRead.Failed("HTTP_500"))) {
            store.reads.put(objectKey(musicId), unread);

            run.process(claim());

            assertThat(status()).isEqualTo("PROCESSING");
            assertThat(attempt()).containsEntry("lease_token", null).containsEntry("due", false);
            setAttempt("next_attempt_at = now()");
        }
        assertThat(attempt()).containsEntry("attempts", 3);
        assertThat(ai.requests).isEmpty();
    }

    @Test
    void 재전송은_Retry_After만큼_기다린_뒤_원본을_다시_읽지_않고_같은_파일을_보낸다() {
        AtomicLong refusedAt = new AtomicLong();
        AtomicLong resentAt = new AtomicLong();
        ai.answer(exchange -> {
            refusedAt.set(System.nanoTime());
            exchange.getResponseHeaders().add("Retry-After", "1");
            respond(exchange, 429, "{\"retryable\":true}");
        });
        ai.answer(exchange -> {
            resentAt.set(System.nanoTime());
            respond(exchange, 201, ready());
        });

        run.process(claim());

        assertThat(Duration.ofNanos(resentAt.get() - refusedAt.get())).isGreaterThanOrEqualTo(Duration.ofSeconds(1));
        assertThat(status()).isEqualTo("ACTIVE");
        assertThat(ai.requests).hasSize(2);
        assertThat(ai.requests.get(1).text()).contains("원본 음원");
        assertThat(store.readKeys).hasSize(1);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    @ParameterizedTest
    @CsvSource({"REVISION_SOURCE_CONFLICT, SOURCE_CONFLICT", "AUDIO_DELETED, AI_DELETED"})
    void 확정_거절을_받으면_판정을_기록하고_FAILED다(String code, String verdict) {
        ai.answer(409, "{\"code\":\"" + code + "\"}");

        run.process(claim());

        assertThat(status()).isEqualTo("FAILED");
        assertThat(attempt()).containsEntry("ai_verdict", verdict).containsEntry("lease_token", null);
    }

    @Test
    void 판정_적용이_잠금_대기로_실패하면_실패로_세지_않고_다음_시도는_AI를_부르지_않고_같은_판정을_적용한다() throws SQLException {
        ai.answer(409, "{\"code\":\"REVISION_SOURCE_CONFLICT\"}");

        try (Connection blocker = dataSource.getConnection()) {
            lockArtist(blocker);
            run.process(claim());
            blocker.rollback();
        }

        assertThat(status()).isEqualTo("PROCESSING");
        assertThat(attempt())
                .containsEntry("ai_verdict", "SOURCE_CONFLICT")
                .containsEntry("attempts", 0)
                .containsEntry("lease_token", null)
                .containsEntry("due", true);

        run.process(claim());

        assertThat(status()).isEqualTo("FAILED");
        assertThat(ai.requests).hasSize(1);
    }

    /** 아티스트의 곡 쓰기 잠금이 기다리게 계정 행을 잡는다. */
    private void lockArtist(Connection blocker) throws SQLException {
        blocker.setAutoCommit(false);
        try (PreparedStatement lock = blocker.prepareStatement("SELECT 1 FROM users WHERE id = ? FOR UPDATE")) {
            lock.setObject(1, artistId);
            lock.executeQuery().close();
        }
    }

    @Test
    void 입력_거절은_판정과_이유를_기록하고_창구를_거쳐_FAILED다() {
        ai.answer(422, "{\"code\":\"INVALID_AUDIO_INPUT\",\"retryable\":false,\"reason\":\"audio_decode_failed\"}");

        run.process(claim());

        assertThat(status()).isEqualTo("FAILED");
        // 삭제를 켜지 않은 기본 설정에서 창구는 곡을 지우지 않는다
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT deleted_at IS NULL FROM music WHERE id = ?", Boolean.class, musicId))
                .isTrue();
        assertThat(attempt())
                .containsEntry("ai_verdict", "INPUT_REJECTED")
                .containsEntry("ai_verdict_reason", "audio_decode_failed")
                .containsEntry("lease_token", null);
    }

    @Test
    void 확인_문장이_실패하면_보내지도_창구를_부르지도_않고_실패로_세어_연기한다() {
        AudioRegistrationRun blind = runWith(gate("SELECT no_such_column FROM users"));

        blind.process(claim());

        assertThat(attempt()).containsEntry("attempts", 1).containsEntry("lease_token", null);

        setAttempt("next_attempt_at = now(), ai_verdict = 'INPUT_REJECTED'");
        blind.process(claim());

        assertThat(attempt()).containsEntry("attempts", 2).containsEntry("lease_token", null);
        assertThat(status()).isEqualTo("PROCESSING");
        assertThat(ai.requests).isEmpty();
    }

    @Test
    void AI에_닿지_않은_PUT은_AI_처리_중_기한을_보내기_전_값으로_되돌린다() {
        ai.close();

        run.process(claim());

        assertThat(attempt()).containsEntry("attempts", 1).containsEntry("ai_busy_until", null);
    }

    @Test
    void 상태가_processing이면_AI_처리_중_기한을_hold만큼_늘린다() {
        ai.answer(200, statusOf("processing"));
        ai.answer(500, "{}");

        run.process(claimKnowingProfile());

        assertThat(busySeconds()).isBetween(290L, 300L);
    }

    private Long busySeconds() {
        return jdbcTemplate.queryForObject(
                "SELECT CAST(round(extract(epoch FROM ai_busy_until - now())) AS bigint) "
                        + "FROM music_audio_registrations WHERE music_id = ?",
                Long.class,
                musicId);
    }

    @Test
    void 이미_처리_중이라는_409도_AI_처리_중_기한을_hold만큼_늘린다() {
        // 보낸 뒤 답이 오기까지 기한이 짧아진 상황을 만든다
        ai.answer(exchange -> {
            setAttempt("ai_busy_until = now() + interval '10 seconds'");
            byte[] body = "{\"code\":\"AUDIO_PROCESSING\"}".getBytes(UTF_8);
            exchange.sendResponseHeaders(409, body.length);
            exchange.getResponseBody().write(body);
        });

        run.process(claim());

        assertThat(busySeconds()).isBetween(290L, 300L);
    }

    @Test
    void ready를_받으면_적용이_실패해도_AI_처리_중_기한을_비운다() throws SQLException {
        ai.answer(201, ready());

        try (Connection blocker = dataSource.getConnection()) {
            lockArtist(blocker);
            run.process(claim());
            blocker.rollback();
        }

        assertThat(status()).isEqualTo("PROCESSING");
        assertThat(attempt()).containsEntry("ai_busy_until", null).containsEntry("lease_token", null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"state\":\"ready\"", "\"state\":\"failed\",\"retryable\":false", "\"state\":\"deleted\""})
    void 상태_조회가_처리_끝을_확인하면_적용이_실패해도_AI_처리_중_기한을_비운다(String finished) throws SQLException {
        ai.answer(
                200,
                "{" + finished + ",\"sourceSha256\":\"" + Sha256.of(CONTENT).hex() + "\"}");
        ClaimedRevision claimed = claimKnowingProfile();
        setAttempt("ai_busy_until = now() + interval '5 minutes'");

        try (Connection blocker = dataSource.getConnection()) {
            lockArtist(blocker);
            run.process(claimed);
            blocker.rollback();
        }

        assertThat(status()).isEqualTo("PROCESSING");
        assertThat(attempt()).containsEntry("ai_busy_until", null);
        assertThat(ai.requests).hasSize(1);
    }

    @Test
    void 받은_profile은_연기해도_남아_다음_시도가_상태부터_조회한다() {
        ai.answer(409, "{\"code\":\"AUDIO_PROCESSING\",\"generationProfileSha256\":\"" + PROFILE + "\"}");
        ai.answer(500, "{}");
        ai.answer(200, statusOf("ready"));
        run.process(claim());

        assertThat(attempt()).containsEntry("profile", PROFILE).containsEntry("attempts", 1);

        setAttempt("next_attempt_at = now()");
        run.process(claim());

        assertThat(status()).isEqualTo("ACTIVE");
        assertThat(ai.requests).extracting(FakeAudioAi.Request::method).containsExactly("PUT", "GET", "GET");
    }

    @Test
    void ready의_profile도_적용이_실패하면_남긴다() throws SQLException {
        ai.answer(201, ready());

        try (Connection blocker = dataSource.getConnection()) {
            lockArtist(blocker);
            run.process(claim());
            blocker.rollback();
        }

        assertThat(attempt()).containsEntry("profile", PROFILE);
    }

    @Test
    void ACTIVE의_profile은_확정한_답의_값이라_답에_없으면_비운다() {
        ai.answer(404, "{}");
        ai.answer(201, "{}");

        run.process(claimKnowingProfile());

        assertThat(status()).isEqualTo("ACTIVE");
        assertThat(attempt()).containsEntry("profile", null);
    }

    @Test
    void 창구가_예외를_던지면_실패로_세어_연기하고_다음_시도는_AI_없이_창구만_다시_부른다() throws SQLException {
        ai.answer(422, "{\"code\":\"INVALID_AUDIO_INPUT\",\"retryable\":false,\"reason\":\"audio_decode_failed\"}");

        try (Connection blocker = dataSource.getConnection()) {
            lockArtist(blocker);
            run.process(claim());
            blocker.rollback();
        }

        assertThat(status()).isEqualTo("PROCESSING");
        assertThat(attempt())
                .containsEntry("ai_verdict", "INPUT_REJECTED")
                .containsEntry("attempts", 1)
                .containsEntry("lease_token", null);

        setAttempt("next_attempt_at = now()");
        run.process(claim());

        assertThat(status()).isEqualTo("FAILED");
        assertThat(ai.requests).hasSize(1);
    }

    @Test
    void 판정을_기록하지_못해도_적용은_그대로_시도한다() {
        ai.answer(409, "{\"code\":\"REVISION_SOURCE_CONFLICT\"}");

        withVerdictWritesFailing(() -> run.process(claim()));

        assertThat(status()).isEqualTo("FAILED");
        assertThat(attempt()).containsEntry("ai_verdict", null).containsEntry("lease_token", null);
    }

    private void withVerdictWritesFailing(Runnable work) {
        jdbcTemplate.execute("""
                CREATE FUNCTION fail_verdict_write() RETURNS trigger LANGUAGE plpgsql
                AS 'BEGIN RAISE EXCEPTION ''verdict write''; END'
                """);
        jdbcTemplate.execute("CREATE TRIGGER fail_verdict_write BEFORE UPDATE OF ai_verdict "
                + "ON music_audio_registrations FOR EACH ROW EXECUTE FUNCTION fail_verdict_write()");
        try {
            work.run();
        } finally {
            jdbcTemplate.execute("DROP TRIGGER fail_verdict_write ON music_audio_registrations");
            jdbcTemplate.execute("DROP FUNCTION fail_verdict_write()");
        }
    }

    @Test
    void ACTIVE_전이가_문장_상한에_걸리면_PROCESSING으로_두고_실패로_세어_backoff만큼_미루며_허가를_돌려준다() {
        ai.answer(201, ready());
        jdbcTemplate.execute("CREATE FUNCTION nsu209_cancel_activate() RETURNS trigger LANGUAGE plpgsql AS "
                + "$$ BEGIN RAISE EXCEPTION 'canceled' USING ERRCODE = '57014'; END $$");
        jdbcTemplate.execute("CREATE TRIGGER nsu209_cancel_activate BEFORE UPDATE OF processing_status"
                + " ON music_audio_revisions FOR EACH ROW EXECUTE FUNCTION nsu209_cancel_activate()");
        try {
            run.process(claim());
        } finally {
            jdbcTemplate.execute("DROP FUNCTION nsu209_cancel_activate() CASCADE");
        }

        assertThat(status()).isEqualTo("PROCESSING");
        assertThat(attempt()).containsEntry("attempts", 1).containsEntry("lease_token", null);
        // 이 테스트의 backoff 시작값은 1분이다
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT extract(epoch FROM next_attempt_at - now()) FROM music_audio_registrations"
                                + " WHERE music_id = ?",
                        Double.class,
                        musicId))
                .isBetween(50.0, 60.0);
        IntStream.range(0, properties.writePermits())
                .mapToObj(number ->
                        slots.writePermit(Deadline.in(Duration.ofSeconds(1)), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE))
                .toList()
                .forEach(MusicRequestSlots.Slot::close);
    }

    @Test
    void 판정_기록과_적용이_모두_실패하면_실패로_세어_연기한다() throws SQLException {
        ai.answer(409, "{\"code\":\"REVISION_SOURCE_CONFLICT\"}");

        try (Connection blocker = dataSource.getConnection()) {
            lockArtist(blocker);
            withVerdictWritesFailing(() -> run.process(claim()));
            blocker.rollback();
        }

        assertThat(status()).isEqualTo("PROCESSING");
        assertThat(attempt()).containsEntry("attempts", 1).containsEntry("lease_token", null);
    }

    @Test
    void 이미_ACTIVE인_revision이_있어_바꾸지_못하면_점유를_풀고_ERROR로_남긴다(CapturedOutput output) {
        ai.answer(exchange -> {
            insertOtherActiveRevision();
            byte[] body = ready().getBytes(UTF_8);
            exchange.sendResponseHeaders(201, body.length);
            exchange.getResponseBody().write(body);
        });

        run.process(claim());

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT processing_status FROM music_audio_revisions WHERE music_id = ? AND audio_revision = 1",
                        String.class,
                        musicId))
                .isEqualTo("PROCESSING");
        assertThat(attempt()).containsEntry("lease_token", null);
        assertThat(output.getAll().lines().filter(line -> line.contains("\"level\":\"ERROR\"")))
                .singleElement()
                .asString()
                .contains(musicId.toString());
    }

    /** 확인을 지난 뒤에야 다른 revision이 ACTIVE가 된 상황 */
    private void insertOtherActiveRevision() {
        jdbcTemplate.update("""
                INSERT INTO music_audio_revisions (music_id, artist_id, audio_revision, object_key, audio_format,
                    size_bytes, sha256, duration_micros, processing_status, created_at)
                SELECT music_id, artist_id, 2, object_key || '-2', audio_format, size_bytes, sha256, duration_micros,
                    'ACTIVE', created_at
                FROM music_audio_revisions WHERE music_id = ? AND audio_revision = 1
                """, musicId);
    }

    @Test
    void 예상하지_못한_예외가_나도_점유를_풀고_실패로_세며_메시지는_남기지_않는다(CapturedOutput output) {
        store.readFailure = new IllegalStateException("저장소 속 비밀 경로");

        run.process(claim());

        assertThat(status()).isEqualTo("PROCESSING");
        assertThat(attempt()).containsEntry("attempts", 1).containsEntry("lease_token", null);
        assertThat(runLines(output.getAll()))
                .singleElement()
                .asString()
                .contains("IllegalStateException", "\"stack_trace\":", "AudioRegistrationRun")
                .doesNotContain("저장소 속 비밀 경로");
        assertThat(output.getAll()).doesNotContain("저장소 속 비밀 경로");
    }

    @Test
    void 기다리다_중단되면_더_보내지_않고_실패로_세지_않으며_점유는_만료에_맡긴다() throws InterruptedException {
        ai.answer(429, Map.of("Retry-After", "30"), "{\"retryable\":true}");
        ClaimedRevision claimed = claim();
        Thread worker = Thread.ofPlatform().start(() -> run.process(claimed));
        try {
            awaitResendWait(worker);

            worker.interrupt();
            worker.join(Duration.ofSeconds(5));

            assertThat(worker.isAlive()).isFalse();
            assertThat(ai.requests).hasSize(1);
            assertThat(attempt()).containsEntry("attempts", 0).containsEntry("lease_token", claimed.leaseToken());
        } finally {
            stop(worker);
        }
    }

    @Test
    void 상태_조회의_답을_기다리다_중단돼도_실패로_세지_않고_점유는_만료에_맡긴다() throws InterruptedException {
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(1);
        ai.answer(exchange -> {
            asked.countDown();
            try {
                done.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        // 읽기 timeout이 아니라 interrupt가 호출을 끝냈음을 가리려고, 읽기 상한을 아래 join 대기보다 길게 둔다
        run = runWith(gate("SELECT id FROM users"), false, Duration.ofSeconds(30));
        ClaimedRevision claimed = claimKnowingProfile();
        Thread worker = Thread.ofPlatform().start(() -> run.process(claimed));
        try {
            assertThat(asked.await(5, TimeUnit.SECONDS)).as("상태 조회가 AI에 닿지 않았다").isTrue();

            worker.interrupt();
            worker.join(Duration.ofSeconds(5));

            assertThat(worker.isAlive()).isFalse();
            assertThat(ai.requests).singleElement().satisfies(request -> {
                assertThat(request.method()).isEqualTo("GET");
                assertThat(request.uri().getPath()).isEqualTo("/internal/v1/audio-embeddings/" + musicId);
                assertThat(request.uri().getQuery()).contains("generationProfileSha256=" + PROFILE);
            });
            assertThat(attempt()).containsEntry("attempts", 0).containsEntry("lease_token", claimed.leaseToken());
        } finally {
            done.countDown();
            stop(worker);
        }
    }

    /** 응답을 받은 작업자가 재전송까지의 대기에 들어갈 때까지 기다린다. */
    private void awaitResendWait(Thread worker) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (ai.requests.isEmpty() || !pausing(worker)) {
            assertThat(System.nanoTime()).as("작업자가 재전송 대기에 들어가지 않았다").isLessThan(deadline);
            Thread.sleep(10);
        }
    }

    private static boolean pausing(Thread worker) {
        return worker.getState() == Thread.State.TIMED_WAITING
                && Arrays.stream(worker.getStackTrace())
                        .anyMatch(frame -> frame.getClassName().equals(AudioRegistrationRun.class.getName())
                                && frame.getMethodName().equals("pause"));
    }

    private static void stop(Thread worker) throws InterruptedException {
        worker.interrupt();
        worker.join(Duration.ofSeconds(5));
    }

    @Test
    void 아주_큰_Retry_After는_backoff_상한까지만_다음_시도를_미룬다() {
        ai.answer(429, Map.of("Retry-After", "999999999"), "{\"retryable\":true}");

        run.process(claim());

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT extract(epoch FROM next_attempt_at - now()) FROM music_audio_registrations"
                                + " WHERE music_id = ?",
                        Double.class,
                        musicId))
                .isBetween(3_590.0, 3_600.0);
    }

    @Test
    void 시도가_끝나면_곡_ID와_결과와_앞선_실패_수를_담은_한_줄을_남긴다(CapturedOutput output) {
        ai.answer(413, "{}");
        ai.answer(201, ready());
        run.process(claim());
        setAttempt("next_attempt_at = now()");
        int before = output.getAll().length();

        run.process(claim());

        assertThat(runLines(output.getAll().substring(before)))
                .singleElement()
                .asString()
                .contains("\"level\":\"INFO\"", "musicId=" + musicId, "audioRevision=1", "result=ACTIVE", "attempts=1")
                .doesNotContain(objectKey(musicId), "테스트 곡", PROFILE);
    }

    private static List<String> runLines(String logs) {
        return logs.lines()
                .filter(line -> line.contains("\"logger_name\":\"com.nsu.capstone.music.AudioRegistrationRun\""))
                .toList();
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "409 | {\"code\":\"REVISION_SOURCE_CONFLICT\"} | result=FAILED | cause=SOURCE_CONFLICT",
                "413 | {} | result=DEFERRED | alert=TOO_LARGE",
                "422 | {\"code\":\"INVALID_AUDIO_INPUT\",\"retryable\":false,\"reason\":\"audio_decode_failed\",\"requestId\":\"ai-req-1\",\"message\":\"본문 설명\"} | result=INPUT_REJECTED_KEPT | httpStatus=422 code=INVALID_AUDIO_INPUT reason=audio_decode_failed requestId=ai-req-1"
            })
    void FAILED와_설정_오류_연기와_입력_거절은_이유를_담아_WARN으로_남긴다(
            int status, String body, String result, String detail, CapturedOutput output) {
        ai.answer(status, body);

        run.process(claim());

        assertThat(runLines(output.getAll()))
                .singleElement()
                .asString()
                .contains("\"level\":\"WARN\"", "musicId=" + musicId, result, detail)
                .doesNotContain("본문 설명", objectKey(musicId), "테스트 곡");
    }

    @Test
    void 다른_작업자가_넘겨받은_뒤에_온_옛_작업자의_입력_거절은_아무것도_바꾸지_않는다() {
        // 창구는 점유 토큰을 보지 않아, 창구 직전 확인이 옛 작업자를 막는다(ADR music_upload/06 §11)
        List<ClaimedRevision> successor = new ArrayList<>();
        ai.answer(exchange -> {
            setAttempt("lease_until = now() - interval '1 second', ai_busy_until = NULL");
            successor.add(claim());
            byte[] body = "{\"code\":\"INVALID_AUDIO_INPUT\",\"retryable\":false}".getBytes(UTF_8);
            exchange.sendResponseHeaders(422, body.length);
            exchange.getResponseBody().write(body);
        });

        run.process(claim());

        assertThat(status()).isEqualTo("PROCESSING");
        assertThat(attempt())
                .containsEntry("ai_verdict", null)
                .containsEntry("attempts", 0)
                .containsEntry("lease_token", successor.getFirst().leaseToken());
    }

    @Test
    void FAILED가_적용되면_사유_라벨로_등록_실패를_알린다() throws InterruptedException {
        ai.answer(409, "{\"code\":\"AUDIO_DELETED\"}");

        run.process(claim());

        assertThat(status()).isEqualTo("FAILED");
        assertThat(operator.next()).isEqualTo("[NSU] AI 음원 등록 실패: AI에서 삭제됨");
    }

    @Test
    void profile을_아는_곡의_상태_조회가_401이면_보내지_않고_설정_오류를_알린다() throws InterruptedException {
        ai.answer(401, "{}");

        run.process(claimKnowingProfile());

        assertThat(ai.requests)
                .singleElement()
                .satisfies(request -> assertThat(request.method()).isEqualTo("GET"));
        assertThat(status()).isEqualTo("PROCESSING");
        assertThat(operator.next()).isEqualTo("[NSU] AI 음원 등록 설정 오류: 인증 401·403");
    }

    @Test
    void 등록의_401은_본문이_끊겨도_다시_보내지_않고_설정_오류로_연기한다() throws InterruptedException {
        ai.answerThenCut(401);

        run.process(claim());

        assertThat(ai.requests)
                .singleElement()
                .satisfies(request -> assertThat(request.method()).isEqualTo("PUT"));
        assertThat(status()).isEqualTo("PROCESSING");
        assertThat(attempt()).containsEntry("attempts", 1).containsEntry("ai_busy_until", null);
        assertThat(operator.next()).isEqualTo("[NSU] AI 음원 등록 설정 오류: 인증 401·403");
    }

    @Test
    void 본문이_끊긴_409는_처리_여부를_몰라_AI_처리_중_기한을_남긴다() {
        ai.answerThenCut(409);

        run.process(claim());

        assertThat(ai.requests).hasSize(1);
        assertThat(attempt().get("ai_busy_until")).isNotNull();
    }

    @Test
    void 입력_거절을_창구가_적용하면_사유와_곡_처리를_알린다() throws InterruptedException {
        ai.answer(422, "{\"code\":\"INVALID_AUDIO_INPUT\",\"retryable\":false,\"reason\":\"audio_decode_failed\"}");

        run.process(claim());

        assertThat(operator.next()).isEqualTo("[NSU] AI 음원 등록 입력 거절: 해석 실패(곡 유지)");
    }

    private static String ready() {
        return "{\"generationProfileSha256\":\"" + PROFILE + "\"}";
    }

    private ClaimedRevision claim() {
        return attempts.claim(1).getFirst();
    }

    private String objectKey(UUID id) {
        return jdbcTemplate.queryForObject(
                "SELECT object_key FROM music_audio_revisions WHERE music_id = ?", String.class, id);
    }

    private String status() {
        return jdbcTemplate.queryForObject(
                "SELECT processing_status FROM music_audio_revisions WHERE music_id = ?", String.class, musicId);
    }

    private Map<String, Object> attempt() {
        return jdbcTemplate.queryForMap("""
                SELECT attempts, lease_token, ai_busy_until, ai_verdict, ai_verdict_reason,
                    encode(generation_profile_sha256, 'hex') AS profile,
                    next_attempt_at <= now() AS due
                FROM music_audio_registrations WHERE music_id = ?
                """, musicId);
    }
}

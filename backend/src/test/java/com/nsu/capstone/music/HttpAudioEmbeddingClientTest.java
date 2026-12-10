package com.nsu.capstone.music;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** 019 wire와 응답 처리 표(ADR music_upload/06 §8·§13). AI는 로컬 HTTP 대역이다. */
class HttpAudioEmbeddingClientTest {

    private static final byte[] CONTENT = "원본 음원".getBytes(UTF_8);

    private static final Sha256 SOURCE = Sha256.of(CONTENT);

    private static final Sha256 PROFILE = new Sha256("cd".repeat(32));

    private static final RevisionRef REF = new RevisionRef(UUID.fromString("0199a000-0000-7000-8000-000000000001"), 3);

    private final FakeAudioAi ai = new FakeAudioAi();

    private final HttpAudioEmbeddingClient client = new HttpAudioEmbeddingClient(
            ai.baseUrl(), timeouts(Duration.ofSeconds(5)), timeouts(Duration.ofSeconds(5)), ai.noToken());

    @AfterEach
    void stop() {
        ai.close();
    }

    @Test
    void 원본을_multipart_PUT으로_보내고_201의_profile을_돌려준다() {
        ai.answer(201, """
                {"musicId":"%s","audioRevision":3,"sourceSha256":"%s","state":"ready","generationProfileSha256":"%s"}
                """.formatted(REF.musicId(), SOURCE.hex(), PROFILE.hex()));

        RegisterObservation observation = register();

        assertThat(observation).isEqualTo(new RegisterObservation.Ready(Optional.of(PROFILE)));
        FakeAudioAi.Request sent = ai.requests.getFirst();
        assertThat(sent.method()).isEqualTo("PUT");
        assertThat(sent.uri().toString()).isEqualTo("/internal/v1/audio-embeddings/" + REF.musicId());
        assertThat(sent.headers().getFirst("Content-Type")).startsWith("multipart/form-data");
        assertThat(sent.headers().containsKey("Upgrade")).isFalse();
        assertThat(sent.headers().containsKey("X-Request-Id")).isFalse();
        assertThat(sent.text())
                .containsPattern("name=\"audioRevision\"[\\s\\S]*?\r\n\r\n3\r\n")
                .containsPattern("name=\"sourceSha256\"[\\s\\S]*?\r\n\r\n" + SOURCE.hex() + "\r\n")
                .containsPattern("name=\"file\"; filename=\"audio.mp3\"[\\s\\S]*?\r\n\r\n원본 음원\r\n");
    }

    @Test
    void 성공_응답의_profile이_없거나_64자_hex가_아니면_빈_profile의_ready다() {
        ai.answer(200, "{\"state\":\"ready\"}");
        ai.answer(200, "{\"generationProfileSha256\":\"CDCD\"}");
        ai.answer(201, "{\"generationProfileSha256\":7}");

        for (int i = 0; i < 3; i++) {
            assertThat(register()).isEqualTo(new RegisterObservation.Ready(Optional.empty()));
        }
    }

    @Test
    void 성공_상태인데_JSON_객체가_아니거나_1MiB를_넘으면_ready가_아니라_계약_위반이다() {
        ai.answer(200, "<html>ok</html>");
        ai.answer(200, "[]");
        ai.answer(201, "{\"padding\":\"" + "x".repeat(1024 * 1024) + "\"}");
        ai.answer(200, "{\"state\":\"ready\",\"padding\":\"" + "x".repeat(1024 * 1024) + "\"}");

        for (int i = 0; i < 3; i++) {
            assertThat(register()).isEqualTo(new RegisterObservation.SetupFault(AttemptResult.SetupAlert.CONTRACT));
        }
        assertThat(status()).isEqualTo(new StatusObservation.Unknown());
    }

    @Test
    void 성공_응답의_필드가_보낸_값이나_ready와_다르면_계약_위반이다() {
        ai.answer(200, "{\"musicId\":\"" + UUID.randomUUID() + "\"}");
        ai.answer(200, "{\"audioRevision\":4}");
        ai.answer(200, "{\"audioRevision\":\"3\"}");
        ai.answer(200, "{\"sourceSha256\":\"" + "ee".repeat(32) + "\"}");
        ai.answer(200, "{\"state\":\"processing\"}");

        for (int i = 0; i < 5; i++) {
            assertThat(register()).isEqualTo(new RegisterObservation.SetupFault(AttemptResult.SetupAlert.CONTRACT));
        }
    }

    @Test
    void 처리_중_409는_본문의_profile을_든_processing이다() {
        ai.answer(409, "{\"code\":\"AUDIO_PROCESSING\",\"generationProfileSha256\":\"" + PROFILE.hex() + "\"}");
        ai.answer(409, "{\"code\":\"AUDIO_PROCESSING\"}");

        assertThat(register()).isEqualTo(new RegisterObservation.Processing(Optional.of(PROFILE)));
        assertThat(register()).isEqualTo(new RegisterObservation.Processing(Optional.empty()));
    }

    @Test
    void 원본_충돌과_삭제됨_409는_그_원인의_거절이고_모르는_409는_모르는_응답이다() {
        ai.answer(409, "{\"code\":\"REVISION_SOURCE_CONFLICT\"}");
        ai.answer(409, "{\"code\":\"AUDIO_DELETED\"}");
        ai.answer(409, "{\"code\":\"SOMETHING_ELSE\"}");
        ai.answer(409, "");

        assertThat(register()).isEqualTo(new RegisterObservation.Refused(AttemptResult.FailCause.SOURCE_CONFLICT));
        assertThat(register()).isEqualTo(new RegisterObservation.Refused(AttemptResult.FailCause.AI_DELETED));
        assertThat(register()).isEqualTo(setupFault(AttemptResult.SetupAlert.UNKNOWN_RESPONSE));
        assertThat(register()).isEqualTo(setupFault(AttemptResult.SetupAlert.UNKNOWN_RESPONSE));
    }

    @Test
    void ACTIVE_통지는_정수_audioRevision과_profile을_JSON_PUT으로_보내고_2xx면_받은_것이다() {
        ai.answer(204, "");

        AudioEmbeddingClient.NotifyOutcome outcome = client.notifyActive(REF, PROFILE);

        assertThat(outcome).isEqualTo(AudioEmbeddingClient.NotifyOutcome.ACKNOWLEDGED);
        FakeAudioAi.Request sent = ai.requests.getFirst();
        assertThat(sent.method()).isEqualTo("PUT");
        assertThat(sent.uri().toString()).isEqualTo("/internal/v1/audio-embeddings/" + REF.musicId() + "/active");
        assertThat(sent.headers().getFirst("Content-Type")).startsWith("application/json");
        assertThat(sent.text())
                .isEqualTo("{\"audioRevision\":3,\"generationProfileSha256\":\"" + PROFILE.hex() + "\"}");
    }

    @ParameterizedTest
    @CsvSource({
        "500, RETRY_LATER",
        "503, RETRY_LATER",
        "429, RETRY_LATER",
        "404, RETRY_LATER",
        "302, RETRY_LATER",
        "400, REJECTED",
        "401, REJECTED",
        "409, REJECTED",
        "422, REJECTED"
    })
    void ACTIVE_통지의_실패_응답은_다시_보낼_것과_거절을_가른다(int status, AudioEmbeddingClient.NotifyOutcome expected) {
        ai.answer(status, "{}");

        assertThat(client.notifyActive(REF, PROFILE)).isEqualTo(expected);
    }

    @Test
    void ACTIVE_통지의_401은_본문이_끊겨도_거절이다() {
        ai.answerThenCut(401);

        assertThat(client.notifyActive(REF, PROFILE)).isEqualTo(AudioEmbeddingClient.NotifyOutcome.REJECTED);
    }

    @Test
    void ACTIVE_통지가_닿지_않으면_예외_없이_다시_보낼_것이다() {
        ai.close();

        assertThat(client.notifyActive(REF, PROFILE)).isEqualTo(AudioEmbeddingClient.NotifyOutcome.RETRY_LATER);
    }

    @Test
    void 토큰이_없으면_세_호출_모두_Authorization_머리글이_없다() {
        ai.answer(201, "{}");
        ai.answer(404, "");
        ai.answer(204, "");

        register();
        status();
        client.notifyActive(REF, PROFILE);

        assertThat(ai.requests)
                .hasSize(3)
                .noneSatisfy(request -> assertThat(request.headers().containsKey("Authorization"))
                        .isTrue());
    }

    private static RegisterObservation setupFault(AttemptResult.SetupAlert label) {
        return new RegisterObservation.SetupFault(label);
    }

    @Test
    void 재시도_불가_입력_거절_422는_패턴을_통과한_사실만_든다() {
        ai.answer(422, """
                {"code":"INVALID_AUDIO_INPUT","retryable":false,"reason":"audio_decode_failed","requestId":"req-1_A",
                "message":"secret"}""");
        ai.answer(422, """
                {"code":"INVALID_AUDIO_INPUT","retryable":false,"reason":"Bad Reason","requestId":"a b"}""");

        assertThat(register()).isEqualTo(rejected("audio_decode_failed", "req-1_A"));
        assertThat(register()).isEqualTo(rejected("UNKNOWN", "UNKNOWN"));
    }

    private static RegisterObservation rejected(String reason, String requestId) {
        return new RegisterObservation.InputRejected(new AiErrorFacts(422, "INVALID_AUDIO_INPUT", reason, requestId));
    }

    @ParameterizedTest
    @CsvSource({
        "422, SOURCE_SHA_MISMATCH, SHA_MISMATCH",
        "422, INVALID_MUSIC_ID, UNKNOWN_RESPONSE",
        "400, INVALID_AUDIO_REQUEST, BAD_REQUEST",
        "401, UNAUTHORIZED, AUTH",
        "403, FORBIDDEN, AUTH",
        "413, AUDIO_TOO_LARGE, TOO_LARGE",
        "415, UNSUPPORTED, UNSUPPORTED_MEDIA",
        "404, NOT_FOUND, UNKNOWN_RESPONSE",
        "418, TEAPOT, UNKNOWN_RESPONSE",
        "302, MOVED, UNKNOWN_RESPONSE"
    })
    void 다시_보내도_같은_거절은_상태와_code의_설정_오류다(int status, String code, AttemptResult.SetupAlert label) {
        ai.answer(status, "{\"code\":\"" + code + "\",\"retryable\":true}");

        assertThat(register()).isEqualTo(setupFault(label));
    }

    @ParameterizedTest
    @CsvSource({
        "503, 17, CHECK_FIRST, 17",
        "429, 120, SEND_AGAIN, 120",
        "500, , SEND_AGAIN, 0",
        "502, soon, SEND_AGAIN, 0"
    })
    void retryable인_429와_5xx는_Retry_After의_초를_든_busy다(
            int status, String retryAfter, RegisterObservation.Resend resend, long seconds) {
        ai.answer(status, retryAfter == null ? Map.of() : Map.of("Retry-After", retryAfter), "{\"retryable\":true}");

        assertThat(register()).isEqualTo(new RegisterObservation.Busy(resend, Duration.ofSeconds(seconds)));
    }

    @ParameterizedTest
    @CsvSource({"429, '{\"retryable\":false}'", "429, ''", "503, '{}'", "503, '<html></html>'"})
    void retryable이_true가_아닌_429와_503은_나중에_보내는_busy다(int status, String body) {
        ai.answer(status, Map.of("Retry-After", "45"), body);

        assertThat(register())
                .isEqualTo(new RegisterObservation.Busy(RegisterObservation.Resend.LATER, Duration.ofSeconds(45)));
    }

    @ParameterizedTest
    @CsvSource({"500, '{\"retryable\":false}'", "502, ''", "504, '{\"retryable\":\"true\"}'"})
    void 그_밖의_5xx에_retryable_true가_없으면_AI_내부_오류다(int status, String body) {
        ai.answer(status, body);

        assertThat(register()).isEqualTo(new RegisterObservation.ServerFault(AttemptResult.SetupAlert.AI_INTERNAL));
    }

    @Test
    void 응답이_읽기_상한_안에_다_오지_않으면_결과를_모르는_timeout이다() {
        HttpAudioEmbeddingClient impatient = new HttpAudioEmbeddingClient(
                ai.baseUrl(), timeouts(Duration.ofMillis(500)), timeouts(Duration.ofMillis(500)), ai.noToken());
        ai.answer(exchange -> sleep(Duration.ofSeconds(2)));
        ai.answer(exchange -> {
            exchange.sendResponseHeaders(200, 100);
            exchange.getResponseBody().write('{');
            exchange.getResponseBody().flush();
            sleep(Duration.ofSeconds(2));
        });

        assertThat(register(impatient)).isEqualTo(new RegisterObservation.TimedOut());
        assertThat(register(impatient)).isEqualTo(new RegisterObservation.TimedOut());
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void 연결하지_못하면_AI에_닿지_않은_것이고_보낸_뒤_끊기면_결과를_모른다() {
        FakeAudioAi stopped = new FakeAudioAi();
        stopped.close();
        HttpAudioEmbeddingClient unreachable = new HttpAudioEmbeddingClient(
                stopped.baseUrl(), timeouts(Duration.ofSeconds(5)), timeouts(Duration.ofSeconds(5)), stopped.noToken());
        ai.answer(exchange -> {});

        assertThat(register(unreachable)).isEqualTo(new RegisterObservation.Unreachable());
        assertThat(register()).isEqualTo(new RegisterObservation.TimedOut());
        assertThat(ai.requests).hasSize(1);
    }

    @Test
    void 상태는_revision과_profile을_지정해_조회하고_ready의_원본_SHA를_돌려준다() {
        ai.answer(200, "{\"state\":\"ready\",\"sourceSha256\":\"" + SOURCE.hex() + "\"}");
        ai.answer(200, "{\"state\":\"ready\",\"sourceSha256\":\"nope\"}");

        assertThat(status()).isEqualTo(new StatusObservation.Ready(Optional.of(SOURCE)));
        assertThat(status()).isEqualTo(new StatusObservation.Ready(Optional.empty()));
        FakeAudioAi.Request sent = ai.requests.getFirst();
        assertThat(sent.method()).isEqualTo("GET");
        assertThat(sent.uri().toString())
                .isEqualTo("/internal/v1/audio-embeddings/" + REF.musicId()
                        + "?audioRevision=3&generationProfileSha256=" + PROFILE.hex());
        assertThat(sent.headers().containsKey("X-Request-Id")).isFalse();
    }

    @Test
    void 상태의_processing과_deleted를_구분한다() {
        ai.answer(200, "{\"state\":\"processing\"}");
        ai.answer(200, "{\"state\":\"deleted\"}");

        assertThat(status()).isEqualTo(new StatusObservation.Processing());
        assertThat(status()).isEqualTo(new StatusObservation.Tombstoned());
    }

    @Test
    void 상태의_failed는_retryable과_failure_kind로_가른다() {
        String failed = "{\"state\":\"failed\",\"sourceSha256\":\"" + SOURCE.hex() + "\",";
        ai.answer(
                200,
                failed + "\"retryable\":false,\"requestId\":\"req-2\","
                        + "\"failure\":{\"kind\":\"input\",\"reason\":\"unsupported_format\"}}");
        ai.answer(200, failed + "\"retryable\":false,\"failure\":{\"kind\":\"internal\"}}");
        ai.answer(200, failed + "\"retryable\":false}");
        ai.answer(200, failed + "\"retryable\":true,\"failure\":{\"kind\":\"input\"}}");
        ai.answer(200, failed + "\"failure\":{\"kind\":\"input\"}}");

        assertThat(status())
                .isEqualTo(new StatusObservation.InputRejected(
                        Optional.of(SOURCE), new AiErrorFacts(200, "UNKNOWN", "unsupported_format", "req-2")));
        assertThat(status()).isEqualTo(new StatusObservation.FailedFinal(Optional.of(SOURCE)));
        assertThat(status()).isEqualTo(new StatusObservation.FailedFinal(Optional.of(SOURCE)));
        assertThat(status()).isEqualTo(new StatusObservation.FailedRetryable());
        // retryable을 말하지 않은 failed는 깨진 본문이다
        assertThat(status()).isEqualTo(new StatusObservation.Unknown());
    }

    @Test
    void 상태_조회의_401은_본문이_끊겨도_설정_오류다() {
        ai.answerThenCut(401);

        assertThat(status()).isEqualTo(new StatusObservation.SetupFault(AttemptResult.SetupAlert.AUTH));
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 201})
    void 성공_상태라도_본문이_끊기면_성공으로_보지_않는다(int success) {
        ai.answerThenCut(success);
        ai.answerThenCut(success);
        ai.answerThenCut(success);

        assertThat(register()).isEqualTo(new RegisterObservation.TimedOut());
        assertThat(status()).isEqualTo(new StatusObservation.Unknown());
        assertThat(client.notifyActive(REF, PROFILE)).isEqualTo(AudioEmbeddingClient.NotifyOutcome.RETRY_LATER);
    }

    @Test
    void 상태_404는_등록한_적_없음이다() {
        ai.answer(404, "{\"code\":\"NOT_FOUND\"}");

        assertThat(status()).isEqualTo(new StatusObservation.NotRegistered());
    }

    @ParameterizedTest
    @CsvSource({
        "400, BAD_REQUEST",
        "401, AUTH",
        "403, AUTH",
        "413, TOO_LARGE",
        "415, UNSUPPORTED_MEDIA",
        "429, UNKNOWN_RESPONSE",
        "418, UNKNOWN_RESPONSE"
    })
    void 상태의_404가_아닌_4xx는_설정_오류다(int status, AttemptResult.SetupAlert label) {
        ai.answer(status, "{\"state\":\"ready\"}");

        assertThat(status()).isEqualTo(new StatusObservation.SetupFault(label));
    }

    @Test
    void 상태_조회의_5xx_timeout_연결_실패_깨진_본문은_알_수_없음이다() {
        HttpAudioEmbeddingClient impatient = new HttpAudioEmbeddingClient(
                ai.baseUrl(), timeouts(Duration.ofSeconds(5)), timeouts(Duration.ofMillis(500)), ai.noToken());
        FakeAudioAi stopped = new FakeAudioAi();
        stopped.close();
        HttpAudioEmbeddingClient unreachable = new HttpAudioEmbeddingClient(
                stopped.baseUrl(), timeouts(Duration.ofSeconds(5)), timeouts(Duration.ofSeconds(5)), stopped.noToken());
        ai.answer(500, "{\"state\":\"ready\"}");
        ai.answer(200, "<html></html>");
        ai.answer(302, "{\"state\":\"ready\"}");
        ai.answer(exchange -> sleep(Duration.ofSeconds(2)));

        assertThat(status()).isEqualTo(new StatusObservation.Unknown());
        assertThat(status()).isEqualTo(new StatusObservation.Unknown());
        assertThat(status()).isEqualTo(new StatusObservation.Unknown());
        assertThat(impatient.status(REF, PROFILE)).isEqualTo(new StatusObservation.Unknown());
        assertThat(unreachable.status(REF, PROFILE)).isEqualTo(new StatusObservation.Unknown());
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void 실패_응답은_상태와_패턴을_통과한_code_reason_requestId만_한_줄씩_남긴다(CapturedOutput output) {
        ai.answer(
                401,
                "{\"code\":\"UNAUTHORIZED\",\"reason\":\"bad_key\",\"requestId\":\"req-9\","
                        + "\"message\":\"secret-message\"}");
        ai.answer(
                500,
                "{\"code\":\"leaked-code\",\"reason\":\"Leaked Reason\",\"requestId\":\"leaked id\","
                        + "\"message\":\"secret-body\"}");

        register();
        status();

        String refused = "musicId=" + REF.musicId() + " audioRevision=3 ";
        assertThat(output.getOut().lines().filter(line -> line.contains(refused)))
                .satisfiesExactly(
                        line -> assertThat(line)
                                .contains("status=401 code=UNAUTHORIZED reason=bad_key requestId=req-9"),
                        line -> assertThat(line).contains("status=500 code=UNKNOWN reason=UNKNOWN requestId=UNKNOWN"));
        assertThat(output.getAll()).doesNotContain("secret-message", "secret-body", "leaked", "Leaked");
    }

    private StatusObservation status() {
        return client.status(REF, PROFILE);
    }

    @Test
    void 입력_거절_422인데_retryable이_false가_아니면_곡을_지우는_신호가_아니라_계약_위반이다() {
        ai.answer(422, "{\"code\":\"INVALID_AUDIO_INPUT\",\"retryable\":true}");
        ai.answer(422, "{\"code\":\"INVALID_AUDIO_INPUT\"}");
        ai.answer(422, "{\"code\":\"INVALID_AUDIO_INPUT\",\"retryable\":\"false\"}");
        ai.answer(422, "{\"code\":\"INVALID_AUDIO_INPUT\",\"retryable\":false,\"retryable\":false}");

        for (int i = 0; i < 3; i++) {
            assertThat(register()).isEqualTo(setupFault(AttemptResult.SetupAlert.CONTRACT));
        }
        // 같은 키가 두 번 있는 본문은 읽지 않으므로 code도 알 수 없다
        assertThat(register()).isEqualTo(setupFault(AttemptResult.SetupAlert.UNKNOWN_RESPONSE));
    }

    private RegisterObservation register() {
        return register(client);
    }

    private static RegisterObservation register(HttpAudioEmbeddingClient with) {
        return with.register(
                        REF,
                        VerifiedAudio.verify(CONTENT, CONTENT.length, SOURCE).orElseThrow())
                .observation();
    }

    private static HttpAudioEmbeddingClient.Timeouts timeouts(Duration read) {
        return new HttpAudioEmbeddingClient.Timeouts(Duration.ofSeconds(2), read);
    }
}

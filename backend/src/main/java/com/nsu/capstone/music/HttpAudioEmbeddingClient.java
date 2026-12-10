package com.nsu.capstone.music;

import com.nsu.capstone.global.logging.RequestIdInterceptor;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.time.Duration;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

@Slf4j
class HttpAudioEmbeddingClient implements AudioEmbeddingClient {

    private static final int MAX_BODY_BYTES = 1024 * 1024;

    private final RestClient registerClient;

    private final RestClient statusClient;

    HttpAudioEmbeddingClient(String baseUrl, Timeouts register, Timeouts status, ClientHttpRequestInterceptor auth) {
        this.registerClient = restClient(baseUrl, register, auth);
        this.statusClient = restClient(baseUrl, status, auth);
    }

    @Override
    public RegisterReply register(RevisionRef ref, VerifiedAudio audio) {
        try {
            return put(ref, audio);
        } catch (ResourceAccessException e) {
            return neverReached(e)
                    ? new RegisterReply(new RegisterObservation.Unreachable(), true)
                    : new RegisterReply(new RegisterObservation.TimedOut(), false);
        }
    }

    /** 연결을 맺지 못한 실패만 AI에 닿지 않은 것이다. 그 뒤의 실패는 AI가 처리 중일 수 있다. */
    private static boolean neverReached(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConnectException || cause instanceof HttpConnectTimeoutException) {
                return true;
            }
        }
        return false;
    }

    @Override
    public StatusObservation status(RevisionRef ref, Sha256 profile) {
        try {
            return statusClient
                    .get()
                    .uri(AiAudioWire.STATUS_PATH, ref.musicId(), ref.audioRevision(), profile.hex())
                    .exchange((request, response) -> {
                        int answered = response.getStatusCode().value();
                        Optional<byte[]> body = answeredBody(response);
                        logFailure(ref, answered, body);
                        return AiAudioWire.statusAnswer(answered, body);
                    });
        } catch (ResourceAccessException e) {
            return new StatusObservation.Unknown();
        }
    }

    @Override
    public NotifyOutcome notifyActive(RevisionRef ref, Sha256 profile) {
        try {
            return statusClient
                    .put()
                    .uri(AiAudioWire.ACTIVE_PATH, ref.musicId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(AiAudioWire.activeBody(ref, profile))
                    .exchange((request, response) -> {
                        int answered = response.getStatusCode().value();
                        logFailure(ref, answered, answeredBody(response));
                        return AiAudioWire.notifyAnswer(answered);
                    });
        } catch (ResourceAccessException e) {
            return NotifyOutcome.RETRY_LATER;
        }
    }

    private RegisterReply put(RevisionRef ref, VerifiedAudio audio) {
        return registerClient
                .put()
                .uri(AiAudioWire.PATH, ref.musicId())
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(AiAudioWire.registerBody(ref, audio))
                .exchange((request, response) -> {
                    int answered = response.getStatusCode().value();
                    Optional<byte[]> body = answeredBody(response);
                    logFailure(ref, answered, body);
                    RegisterObservation observation =
                            AiAudioWire.registerAnswer(ref, audio.getSha256(), answered, response.getHeaders(), body);
                    return new RegisterReply(observation, AiAudioWire.refusedUnprocessed(answered, observation));
                });
    }

    /** 관찰에는 AI의 code가 실리지 않아, 실패 응답은 여기서 남긴다(ADR music_upload/06 §14). */
    private static void logFailure(RevisionRef ref, int status, Optional<byte[]> body) {
        if (status < 300) {
            return;
        }
        AiErrorFacts facts = AiAudioWire.errorFacts(status, body);
        log.info(
                "AI 음원 서버가 실패 응답을 보냈다. musicId={} audioRevision={} status={} code={} reason={} requestId={}",
                ref.musicId(),
                ref.audioRevision(),
                facts.status(),
                facts.code(),
                facts.reason(),
                facts.requestId());
    }

    /** 실패 상태는 본문이 끊겨도 상태로 분류한다. 성공 상태는 본문을 다 읽어야 성공이라 읽기 실패를 그대로 던진다. */
    private static Optional<byte[]> answeredBody(ClientHttpResponse response) throws IOException {
        try {
            return boundedBody(response);
        } catch (IOException e) {
            if (response.getStatusCode().is2xxSuccessful()) {
                throw e;
            }
            return Optional.empty();
        }
    }

    // shortcut: PR #321 AiMusicSearch와 중복이다, 두 PR 머지 뒤 global로 뺄지 본다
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

    /** 공유 RestClient.Builder 빈을 주입받지 않는다. 다른 모듈의 설정을 AI 호출이 물려받으면 안 된다. */
    private static RestClient restClient(String baseUrl, Timeouts timeouts, ClientHttpRequestInterceptor auth) {
        HttpClient client = HttpClient.newBuilder()
                // 기본값(HTTP_2)은 http 주소에 Upgrade: h2c를 붙인다. AI 서버는 HTTP/2를 받지 않는다.
                .version(HttpClient.Version.HTTP_1_1)
                // JVM 프록시 설정을 AI 호출이 물려받지 않는다. 물려받으면 http 요청의 서비스 토큰이 프록시에 평문으로 간다.
                .proxy(HttpClient.Builder.NO_PROXY)
                .connectTimeout(timeouts.connect())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(client);
        requestFactory.setReadTimeout(timeouts.read());
        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .requestInterceptor(new RequestIdInterceptor())
                .requestInterceptor(auth)
                .build();
    }

    record Timeouts(Duration connect, Duration read) {}
}

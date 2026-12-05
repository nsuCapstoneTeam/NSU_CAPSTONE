package com.nsu.capstone.music;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

/** LocalStack으로 만들 수 없는 S3 실패는 로컬 HTTP 대역으로 확인한다(ADR music_upload/06 §8) */
class S3SourceReadFailureTest {

    private HttpServer server;

    private S3Client s3;

    @AfterEach
    void stop() {
        s3.close();
        server.stop(0);
    }

    @Test
    void 권한이_없으면_Unavailable이다() throws IOException {
        S3PrivateObjectStore store = storeAgainst(
                exchange -> {
                    byte[] error =
                            "<Error><Code>AccessDenied</Code><Message>Access Denied</Message></Error>".getBytes(UTF_8);
                    exchange.sendResponseHeaders(403, error.length);
                    try (OutputStream body = exchange.getResponseBody()) {
                        body.write(error);
                    }
                },
                Duration.ofSeconds(10));

        assertThat(store.read(ObjectKey.aiSample(UUID.randomUUID()), 1))
                .isEqualTo(new SourceRead.Unavailable("AccessDenied"));
    }

    @Test
    void 본문이_요청_상한_안에_다_오지_않으면_TimedOut이다() throws IOException {
        S3PrivateObjectStore store = storeAgainst(
                exchange -> {
                    exchange.sendResponseHeaders(200, 8);
                    try (OutputStream body = exchange.getResponseBody()) {
                        body.write('o');
                        body.flush();
                        Thread.sleep(Duration.ofSeconds(5));
                        body.write("riginal".getBytes(UTF_8));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                },
                Duration.ofSeconds(1));

        assertThat(store.read(ObjectKey.aiSample(UUID.randomUUID()), 8)).isEqualTo(new SourceRead.TimedOut());
    }

    @Test
    void 그_밖의_S3_오류는_예외가_아니라_Failed다() throws IOException {
        S3PrivateObjectStore store = storeAgainst(
                exchange -> {
                    exchange.sendResponseHeaders(500, -1);
                    exchange.close();
                },
                Duration.ofSeconds(10));

        assertThat(store.read(ObjectKey.aiSample(UUID.randomUUID()), 1)).isEqualTo(new SourceRead.Failed("HTTP_500"));
    }

    @Test
    void 본문이_중간에_끊겨도_예외가_아니라_Failed다() throws IOException {
        S3PrivateObjectStore store = storeAgainst(
                exchange -> {
                    exchange.sendResponseHeaders(200, 8);
                    exchange.getResponseBody().write('o');
                    exchange.close();
                },
                Duration.ofSeconds(10));

        assertThat(store.read(ObjectKey.aiSample(UUID.randomUUID()), 8)).isInstanceOf(SourceRead.Failed.class);
    }

    private S3PrivateObjectStore storeAgainst(HttpHandler handler, Duration sourceReadTimeout) throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", handler);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        s3 = S3Client.builder()
                .endpointOverride(
                        URI.create("http://127.0.0.1:" + server.getAddress().getPort()))
                .region(Region.AP_NORTHEAST_2)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
                .forcePathStyle(true)
                .build();
        return new S3PrivateObjectStore(s3, "bucket", sourceReadTimeout);
    }
}

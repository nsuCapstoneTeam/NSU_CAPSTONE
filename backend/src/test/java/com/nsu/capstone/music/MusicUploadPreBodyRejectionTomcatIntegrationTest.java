package com.nsu.capstone.music;

import static com.nsu.capstone.music.MusicRequests.validUpload;
import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * 본문을 읽기 전의 거절(ADR music_upload/04 §8·§11.2). 임시 디렉터리 자리에 파일을 두어, 본문을 파싱한 요청은 500이 되게 한다. 그래서 다른
 * 응답은 파싱하지 않았다는 뜻이다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MusicUploadIntegrationTest.StoreDouble.class)
@TestPropertySource(
        properties = {
            "music.storage.enabled=true",
            "music.storage.bucket=nsu89-test",
            "user-request-limit.budgets.music.capacity=1",
            "user-request-limit.budgets.music.refill-every=PT1H",
            "nsu.test.demo-write.real-decision=true",
            "app.demo-write.allowed-emails=prebody-unverified@example.com,prebody-verified@example.com,"
                    + "prebody-registration@example.com,prebody-partner@example.com,prebody-delete@example.com"
        })
class MusicUploadPreBodyRejectionTomcatIntegrationTest extends EventIntegrationTestBase {

    private static final Path LOCATION =
            Path.of(System.getProperty("java.io.tmpdir"), "nsu89-prebody-" + UUID.randomUUID());

    /** max-swallow-size 기본값(2MiB)보다 크고 요청 상한(36MiB)보다 작다. 정적 배열로 두면 전체 테스트 끝까지 힙에 남는다. */
    private static final int LARGE_BYTES = 30 * 1024 * 1024;

    @LocalServerPort
    int port;

    @DynamicPropertySource
    static void multipartLocation(DynamicPropertyRegistry registry) {
        registry.add("spring.servlet.multipart.location", LOCATION::toString);
    }

    @BeforeEach
    void blockLocation() throws IOException {
        Files.createFile(LOCATION);
    }

    @AfterEach
    void removeLocation() throws IOException {
        Files.delete(LOCATION);
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
    }

    @Test
    void 토큰_없는_30MiB_업로드는_연결이_끊기지_않고_401을_받는다() throws Exception {
        assertThat(upload(null).statusCode()).isEqualTo(401);
    }

    @Test
    void 시연_허용_목록_밖_아티스트의_30MiB_업로드는_본문을_읽기_전에_403을_받는다() throws Exception {
        User outsider = newUser(UserRole.ARTIST, "prebody-outsider@example.com");
        MusicFixtures.recordSandboxVerification(jdbcTemplate, uuidV7Generator, outsider.getId());

        HttpResponse<String> refused = upload(outsider);

        assertThat(refused.statusCode()).isEqualTo(403);
        assertThat(refused.body()).contains("\"DEMO_WRITE_NOT_ALLOWED\"");
    }

    @Test
    void 본인확인_전_아티스트의_30MiB_업로드는_403을_받고_한도를_넘으면_429를_받는다() throws Exception {
        User unverified = newUser(UserRole.ARTIST, "prebody-unverified@example.com");

        HttpResponse<String> first = upload(unverified);
        assertThat(first.statusCode()).isEqualTo(403);
        assertThat(first.body()).contains("\"IDENTITY_VERIFICATION_REQUIRED\"");
        assertThat(upload(unverified).statusCode()).isEqualTo(429);
    }

    @Test
    void 본문을_파싱하는_업로드는_이_설정에서_500이다() throws Exception {
        User verified = newUser(UserRole.ARTIST, "prebody-verified@example.com");
        MusicFixtures.recordSandboxVerification(jdbcTemplate, uuidV7Generator, verified.getId());

        assertThat(upload(verified).statusCode()).isEqualTo(500);
    }

    @Test
    void 등록_정보_제출도_곡_API_한도를_넘으면_Retry_After와_함께_429다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "prebody-registration@example.com");

        assertThat(submitRegistration(artist).statusCode()).isEqualTo(404);
        HttpResponse<String> refused = submitRegistration(artist);

        assertThat(refused.statusCode()).isEqualTo(429);
        assertThat(refused.headers().firstValue("Retry-After")).isPresent();
    }

    @Test
    void 곡_삭제도_업로드와_같은_곡_API_한도를_쓰고_넘으면_Retry_After와_함께_429다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "prebody-delete@example.com");

        assertThat(deleteSong(artist).statusCode()).isEqualTo(404);
        HttpResponse<String> refused = submitRegistration(artist);

        assertThat(refused.statusCode()).isEqualTo(429);
        assertThat(refused.headers().firstValue("Retry-After")).isPresent();
        assertThat(deleteSong(artist).statusCode()).isEqualTo(429);
    }

    @Test
    void EVENT_PARTNER의_곡_API_요청은_403이고_한도에_세지_않는다() throws Exception {
        User partner = newUser(UserRole.EVENT_PARTNER, "prebody-partner@example.com");

        assertThat(submitRegistration(partner).statusCode()).isEqualTo(403);
        assertThat(deleteSong(partner).statusCode()).isEqualTo(403);
        assertThat(submitRegistration(partner).statusCode()).isEqualTo(403);
        assertThat(upload(partner).statusCode()).isEqualTo(403);
    }

    private HttpResponse<String> deleteSong(User caller) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/v1/me/music/" + UUID.randomUUID()))
                .header("Authorization", bearer(caller))
                .DELETE()
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private HttpResponse<String> submitRegistration(User caller) throws IOException, InterruptedException {
        return MusicRequests.submitRegistration(
                port,
                bearer(caller),
                UUID.randomUUID().toString(),
                MusicRequests.registration("DEMO-C-2026-000001", new byte[1]));
    }

    private HttpResponse<String> upload(User caller) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/v1/me/music"))
                .header(
                        "Content-Type",
                        "multipart/form-data; boundary=" + MultipartFormPartsTomcatIntegrationTest.Body.BOUNDARY)
                .POST(HttpRequest.BodyPublishers.ofByteArray(
                        validUpload(new byte[LARGE_BYTES]).bytes()));
        if (caller != null) {
            request.header("Authorization", bearer(caller));
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}

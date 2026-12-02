package com.nsu.capstone.music;

import static com.nsu.capstone.music.MusicFixtures.lameMp3;
import static com.nsu.capstone.music.MusicRequests.brokenUpload;
import static com.nsu.capstone.music.MusicRequests.validUpload;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.IOException;
import java.net.Socket;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.json.JsonMapper;

/** 서버의 동시 처리 자리(ADR music_upload/04 §5). 자리를 적게 두고 실제 Tomcat에 요청을 겹친다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MusicUploadIntegrationTest.StoreDouble.class)
@TestPropertySource(
        properties = {
            "music.storage.enabled=true",
            "music.storage.bucket=nsu89-test",
            "music.parse-slots=2",
            "music.parse-slot-wait=PT0.2S",
            "music.write-permits=1",
            "music.write-wait=PT1S",
            "user-request-limit.budgets.music.capacity=1000",
            "user-request-limit.budgets.music.refill-every=PT1S"
        })
class MusicRequestSlotsIntegrationTest extends EventIntegrationTestBase {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final byte[] SONG = lameMp3("mpeg1-stereo-60s");

    @LocalServerPort
    int port;

    @Autowired
    private RecordingObjectStore store;

    private User artist;

    @BeforeEach
    void verifiedArtist() {
        store.reset();
        artist = verifiedArtist("slots-artist@example.com");
    }

    @AfterEach
    void deleteRows() {
        store.reset();
        jdbcTemplate.update("DELETE FROM music_rights_licenses");
        jdbcTemplate.update("DELETE FROM music_audio_revisions");
        jdbcTemplate.update("DELETE FROM music");
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
    }

    @Test
    void 파싱_자리가_다_차면_본문을_해석하기_전에_503이고_요청이_끝나면_자리가_돌아온다() throws Exception {
        List<Socket> stalled = new ArrayList<>();
        try {
            stalled.add(stalledUpload(artist));
            stalled.add(stalledUpload(artist));

            HttpResponse<String> refused = awaitStatus(503);

            assertThat(code(refused)).isEqualTo("MUSIC_UPLOAD_UNAVAILABLE");
        } finally {
            for (Socket socket : stalled) {
                socket.close();
            }
        }

        assertThat(code(awaitStatus(400))).isEqualTo("VALIDATION_ERROR");
    }

    @Test
    void 쓰기_허가가_다_차면_저장소에_올리지_않고_503이고_끝나면_허가가_돌아온다() throws Exception {
        User other = verifiedArtist("slots-other@example.com");
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        store.beforePut = () -> {
            if (first.getAndSet(false)) {
                writing.countDown();
                await(release);
            }
        };
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<HttpResponse<String>> holding = executor.submit(() -> upload(artist));
            try {
                assertThat(writing.await(20, TimeUnit.SECONDS)).isTrue();

                HttpResponse<String> refused = upload(other);

                assertThat(refused.statusCode()).isEqualTo(503);
                assertThat(code(refused)).isEqualTo("MUSIC_UPLOAD_UNAVAILABLE");
                assertThat(store.puts).isEmpty();
            } finally {
                release.countDown();
            }
            assertThat(holding.get(20, TimeUnit.SECONDS).statusCode()).isEqualTo(201);
        }
        assertThat(upload(other).statusCode()).isEqualTo(201);
    }

    @Test
    void 파싱_자리가_다_차면_등록_정보_제출도_본문을_해석하기_전에_503이다() throws Exception {
        String musicId = JSON.readTree(upload(artist).body()).path("musicId").asString();
        List<Socket> stalled = new ArrayList<>();
        try {
            stalled.add(stalledUpload(artist));
            stalled.add(stalledUpload(artist));
            awaitStatus(503);

            HttpResponse<String> refused =
                    MusicRequests.submitRegistration(port, bearer(artist), musicId, brokenUpload());

            assertThat(refused.statusCode()).isEqualTo(503);
            assertThat(code(refused)).isEqualTo("COPYRIGHT_REGISTRATION_BUSY");
        } finally {
            for (Socket socket : stalled) {
                socket.close();
            }
        }

        awaitStatus(400);
        assertThat(code(MusicRequests.submitRegistration(port, bearer(artist), musicId, brokenUpload())))
                .isEqualTo("VALIDATION_ERROR");
    }

    private HttpResponse<String> upload(User caller) throws IOException, InterruptedException {
        return MusicRequests.upload(port, bearer(caller), validUpload(SONG));
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("시험이 저장 중인 요청을 풀어 주지 않았다");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("저장 중인 요청의 대기가 끊겼다", e);
        }
    }

    private User verifiedArtist(String email) {
        User user = newUser(UserRole.ARTIST, email);
        MusicFixtures.recordSandboxVerification(jdbcTemplate, uuidV7Generator, user.getId());
        return user;
    }

    /** 본문을 다 보내지 않아 서버가 파싱을 끝내지 못하는 업로드 */
    private Socket stalledUpload(User caller) throws IOException {
        Socket socket = new Socket("localhost", port);
        String head = "POST /api/v1/me/music HTTP/1.1\r\n"
                + "Host: localhost\r\n"
                + "Authorization: " + bearer(caller) + "\r\n"
                + "Content-Type: multipart/form-data; boundary="
                + MultipartFormPartsTomcatIntegrationTest.Body.BOUNDARY + "\r\n"
                + "Content-Length: 100000\r\n\r\n"
                + "--" + MultipartFormPartsTomcatIntegrationTest.Body.BOUNDARY + "\r\n";
        socket.getOutputStream().write(head.getBytes(US_ASCII));
        socket.getOutputStream().flush();
        return socket;
    }

    /** 다른 요청이 자리를 잡거나 놓을 때까지 필수 파트가 빠진 업로드를 되풀이해 보낸다. */
    private HttpResponse<String> awaitStatus(int status) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        HttpResponse<String> response = MusicRequests.upload(port, bearer(artist), brokenUpload());
        while (response.statusCode() != status && System.nanoTime() < deadline) {
            Thread.sleep(100);
            response = MusicRequests.upload(port, bearer(artist), brokenUpload());
        }
        assertThat(response.statusCode()).isEqualTo(status);
        return response;
    }

    private static String code(HttpResponse<String> response) {
        return JSON.readTree(response.body()).path("code").asString();
    }
}

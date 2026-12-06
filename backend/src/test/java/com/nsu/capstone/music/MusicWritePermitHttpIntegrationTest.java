package com.nsu.capstone.music;

import static com.nsu.capstone.music.MusicFixtures.lameMp3;
import static com.nsu.capstone.music.MusicRequests.registration;
import static com.nsu.capstone.music.MusicRequests.submitRegistration;
import static com.nsu.capstone.music.MusicRequests.upload;
import static com.nsu.capstone.music.MusicRequests.uploadText;
import static com.nsu.capstone.music.MusicRequests.validUpload;
import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.verification.identity.IdentityFixtures;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.json.JsonMapper;

/** 객체를 지우는 동안에도 다른 곡 쓰기 요청이 성공한다(ADR music_upload/07 §9). 파싱 자리는 기본값이고 쓰기 허가는 하나다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(WritePermitReleaseReproIntegrationTest.StoreDouble.class)
@TestPropertySource(
        properties = {
            "music.storage.enabled=true",
            "music.storage.bucket=nsu209-test",
            "music.registry.provider=DEMO",
            "music.registry.demo.registration-number=DEMO-C-2026-000001",
            "music.registry.demo.classification=음악",
            "music.registry.demo.title=봄비",
            "music.registry.demo.holder-name=가상작곡가",
            "music.write-permits=1",
            "music.write-wait=PT1S",
            "user-request-limit.budgets.music.capacity=1000",
            "user-request-limit.budgets.music.refill-every=PT1S"
        })
class MusicWritePermitHttpIntegrationTest extends EventIntegrationTestBase {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String NUMBER = "DEMO-C-2026-000001";

    private static final byte[] PDF = HexFormat.of().parseHex("255044462d312e370a25e2e3cfd30a");

    private static final byte[] SONG = lameMp3("mpeg1-stereo-60s");

    @LocalServerPort
    int port;

    @Autowired
    private WritePermitReleaseReproIntegrationTest.BlockingObjectStore store;

    @Autowired
    private DataSource dataSource;

    private final ExecutorService thread = Executors.newSingleThreadExecutor();

    @BeforeEach
    void resetStore() {
        store.reset();
    }

    @AfterEach
    void cleanUp() throws InterruptedException {
        store.release.countDown();
        thread.shutdown();
        assertThat(thread.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        jdbcTemplate.update("DELETE FROM music_rights_licenses");
        jdbcTemplate.update("DELETE FROM music_audio_revisions");
        jdbcTemplate.update("DELETE FROM music");
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
    }

    @Test
    void 재제출의_이전_등록증을_지우는_동안에도_다른_아티스트의_업로드는_201이다() throws Exception {
        User registrant = namedArtist("nsu209-registrant@example.com");
        User other = namedArtist("nsu209-uploader@example.com");
        HttpResponse<String> uploaded = upload(port, bearer(registrant), validUpload(SONG));
        assertThat(uploaded.statusCode()).isEqualTo(201);
        String musicId = JSON.readTree(uploaded.body()).path("musicId").asString();
        assertThat(register(registrant, musicId).statusCode()).isEqualTo(200);
        int activeBefore = pool().getActiveConnections();
        store.isArmed.set(true);

        Future<HttpResponse<String>> resubmission = thread.submit(() -> register(registrant, musicId));
        assertThat(store.deleting.await(10, TimeUnit.SECONDS)).isTrue();

        assertThat(pool().getActiveConnections()).isEqualTo(activeBefore);
        assertThat(upload(port, bearer(other), validUpload(SONG)).statusCode()).isEqualTo(201);

        store.release.countDown();
        assertThat(resubmission.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
    }

    @Test
    void 업로드의_롤백_삭제가_도는_동안에도_다른_아티스트의_업로드는_201이다() throws Exception {
        User failing = namedArtist("nsu209-failing@example.com");
        User other = namedArtist("nsu209-succeeding@example.com");
        // 첫 업로드의 둘째 PUT(이용허락서)만 실패시켜, 먼저 올린 원본을 지우는 롤백 삭제를 만든다
        AtomicInteger puts = new AtomicInteger();
        store.beforePut = () -> {
            if (puts.incrementAndGet() == 2) {
                throw new IllegalStateException("이용허락서 PUT 실패");
            }
        };
        int activeBefore = pool().getActiveConnections();
        store.isArmed.set(true);

        Future<HttpResponse<String>> rolledBack = thread.submit(() -> upload(
                port,
                bearer(failing),
                uploadText("true")
                        .file("file", "spring.mp3", "audio/mpeg", SONG)
                        .file("licenseFiles", "a.pdf", "application/pdf", PDF)));
        assertThat(store.deleting.await(10, TimeUnit.SECONDS)).isTrue();

        assertThat(pool().getActiveConnections()).isEqualTo(activeBefore);
        assertThat(upload(port, bearer(other), validUpload(SONG)).statusCode()).isEqualTo(201);

        store.release.countDown();
        assertThat(rolledBack.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(500);
    }

    private HttpResponse<String> register(User caller, String musicId) throws IOException, InterruptedException {
        return submitRegistration(port, bearer(caller), musicId, registration(NUMBER, PDF));
    }

    private User namedArtist(String email) {
        User user = newUser(UserRole.ARTIST, email);
        IdentityFixtures.recordMockVerification(jdbcTemplate, uuidV7Generator, user.getId(), "가상작곡가");
        return user;
    }

    private HikariPoolMXBean pool() throws SQLException {
        return dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
    }
}

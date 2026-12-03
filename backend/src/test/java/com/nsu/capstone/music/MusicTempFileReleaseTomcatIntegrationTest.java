package com.nsu.capstone.music;

import static com.nsu.capstone.music.MusicFixtures.lameMp3;
import static com.nsu.capstone.music.MusicRequests.validUpload;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.verification.identity.IdentityFixtures;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.json.JsonMapper;

/** 파싱 자리를 놓는 시점에 그 요청의 Tomcat 임시 파일이 남지 않는다(ADR music_upload/04 §5). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MusicUploadIntegrationTest.StoreDouble.class)
@TestPropertySource(
        properties = {
            "music.storage.enabled=true",
            "music.storage.bucket=nsu89-test",
            "music.registry.provider=DEMO",
            "music.registry.demo.registration-number=DEMO-C-2026-000001",
            "music.registry.demo.classification=음악",
            "music.registry.demo.title=봄비",
            "music.registry.demo.holder-name=가상작곡가",
            "user-request-limit.budgets.music.capacity=1000",
            "user-request-limit.budgets.music.refill-every=PT1S"
        })
class MusicTempFileReleaseTomcatIntegrationTest extends EventIntegrationTestBase {

    private static final Path LOCATION =
            Path.of(System.getProperty("java.io.tmpdir"), "nsu89-release-" + UUID.randomUUID());

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final byte[] SONG = lameMp3("mpeg1-stereo-60s");

    private static final byte[] PDF = HexFormat.of().parseHex("255044462d312e370a25e2e3cfd30a");

    @LocalServerPort
    int port;

    @Autowired
    private RecordingObjectStore store;

    @MockitoSpyBean
    private MusicRequestSlots slots;

    /** 파싱 자리를 놓을 때마다 그 순간 임시 디렉터리에 있던 파일 수 */
    private final List<Long> filesAtRelease = new CopyOnWriteArrayList<>();

    private User artist;

    @DynamicPropertySource
    static void multipartLocation(DynamicPropertyRegistry registry) {
        registry.add("spring.servlet.multipart.location", LOCATION::toString);
    }

    @BeforeEach
    void countFilesWhenParseSlotIsReleased() {
        store.reset();
        artist = newUser(UserRole.ARTIST, "release-artist@example.com");
        IdentityFixtures.recordMockVerification(jdbcTemplate, uuidV7Generator, artist.getId(), "가상작곡가");
        doAnswer(call -> {
                    MusicRequestSlots.Slot slot = (MusicRequestSlots.Slot) call.callRealMethod();
                    return (MusicRequestSlots.Slot) () -> {
                        filesAtRelease.add(temporaryFiles());
                        slot.close();
                    };
                })
                .when(slots)
                .parseSlot(any());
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
    void 성공한_업로드는_임시_파일을_지운_뒤에_파싱_자리를_놓는다() throws Exception {
        List<Long> filesWhileStoring = new CopyOnWriteArrayList<>();
        store.beforePut = () -> filesWhileStoring.add(temporaryFiles());

        HttpResponse<String> response = MusicRequests.upload(port, bearer(artist), validUpload(SONG));

        assertThat(response.statusCode()).isEqualTo(201);
        // 같은 디렉터리를 보고 있음을 먼저 확인한다
        assertThat(filesWhileStoring).isNotEmpty().allMatch(count -> count > 0);
        assertThat(filesAtRelease).containsExactly(0L);
    }

    @Test
    void 성공한_등록_정보_제출은_임시_파일을_지운_뒤에_파싱_자리를_놓는다() throws Exception {
        String musicId = JSON.readTree(MusicRequests.upload(port, bearer(artist), validUpload(SONG))
                        .body())
                .path("musicId")
                .asString();
        filesAtRelease.clear();
        List<Long> filesWhileStoring = new CopyOnWriteArrayList<>();
        store.beforePut = () -> filesWhileStoring.add(temporaryFiles());

        HttpResponse<String> response = MusicRequests.submitRegistration(
                port, bearer(artist), musicId, MusicRequests.registration("DEMO-C-2026-000001", PDF));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(filesWhileStoring).isNotEmpty().allMatch(count -> count > 0);
        assertThat(filesAtRelease).containsExactly(0L);
    }

    @Test
    void Tomcat_파싱_뒤에_파일_이름_해석이_실패해도_임시_파일을_지운_뒤에_파싱_자리를_놓는다() throws Exception {
        var badFileName = MusicRequests.brokenUpload()
                .part("form-data; name=\"file\"; filename*=UTF-8''x%zz", "audio/mpeg", new byte[1]);

        HttpResponse<String> response = MusicRequests.upload(port, bearer(artist), badFileName);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(filesAtRelease).containsExactly(0L);
    }

    @Test
    void 검증에_실패한_업로드도_임시_파일을_지운_뒤에_파싱_자리를_놓는다() throws Exception {
        HttpResponse<String> response = MusicRequests.upload(port, bearer(artist), MusicRequests.brokenUpload());

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(filesAtRelease).containsExactly(0L);
    }

    @Test
    void 서버_오류로_끝난_업로드도_임시_파일을_지운_뒤에_파싱_자리를_놓는다() throws Exception {
        store.beforePut = () -> {
            throw new IllegalStateException("시험용 저장 실패");
        };

        HttpResponse<String> response = MusicRequests.upload(port, bearer(artist), validUpload(SONG));

        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(filesAtRelease).containsExactly(0L);
    }

    /** 파싱이 중간에 실패하면 지우는 것은 Tomcat이다. 앱이 기대는 이 전제를 고정한다. */
    @Test
    void 파싱이_중간에_실패한_업로드는_파싱_자리를_놓을_때_임시_파일이_없다() throws Exception {
        byte[] whole = MusicRequests.brokenUpload()
                .file("file", "a.mp3", "audio/mpeg", new byte[64 * 1024])
                .file("licenseFiles", "b.pdf", "application/pdf", new byte[64 * 1024])
                .bytes();
        // 두 번째 파일의 가운데에서 본문이 끝난다
        byte[] cut = Arrays.copyOf(whole, whole.length - 32 * 1024);
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/me/music"))
                .header("Authorization", bearer(artist))
                .header(
                        "Content-Type",
                        "multipart/form-data; boundary=" + MultipartFormPartsTomcatIntegrationTest.Body.BOUNDARY)
                .POST(HttpRequest.BodyPublishers.ofByteArray(cut))
                .build();

        try (HttpClient client = HttpClient.newHttpClient()) {
            assertThat(client.send(request, HttpResponse.BodyHandlers.ofString())
                            .statusCode())
                    .isEqualTo(400);
        }
        assertThat(filesAtRelease).containsExactly(0L);
    }

    private static long temporaryFiles() {
        try (Stream<Path> files = Files.list(LOCATION)) {
            return files.count();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

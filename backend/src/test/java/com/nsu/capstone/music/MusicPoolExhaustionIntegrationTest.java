package com.nsu.capstone.music;

import static com.nsu.capstone.music.MusicFixtures.lameMp3;
import static com.nsu.capstone.music.MusicRequests.validUpload;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.verification.identity.IdentityFixtures;
import com.nsu.capstone.verification.identity.IdentityVerifications;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.json.JsonMapper;

/** DB 연결을 빌리지 못하는 서버의 곡 업로드(ADR music_upload/04 §5). 파싱 자리와 쓰기 허가를 하나씩만 둔다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MusicUploadIntegrationTest.StoreDouble.class)
@TestPropertySource(
        properties = {
            "music.storage.enabled=true",
            "music.storage.bucket=nsu89-test",
            "music.parse-slots=1",
            "music.write-permits=1",
            "music.registry.provider=DEMO",
            "music.registry.demo.registration-number=DEMO-C-2026-000001",
            "music.registry.demo.classification=음악",
            "music.registry.demo.title=봄비",
            "music.registry.demo.holder-name=가상작곡가",
            "spring.datasource.hikari.connection-timeout=1000",
            "nsu.test.demo-write.real-decision=true",
            "app.demo-write.allowed-emails=pool-artist@example.com,pool-named@example.com"
        })
class MusicPoolExhaustionIntegrationTest extends EventIntegrationTestBase {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final byte[] SONG = lameMp3("mpeg1-stereo-60s");

    @LocalServerPort
    int port;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private RecordingObjectStore store;

    @MockitoSpyBean
    private IdentityVerifications identities;

    @MockitoSpyBean
    private MusicDeletions deletions;

    private final List<Connection> held = Collections.synchronizedList(new ArrayList<>());

    private User artist;

    @BeforeEach
    void verifiedArtist() {
        store.reset();
        artist = newUser(UserRole.ARTIST, "pool-artist@example.com");
        MusicFixtures.recordSandboxVerification(jdbcTemplate, uuidV7Generator, artist.getId());
    }

    @AfterEach
    void deleteRows() throws SQLException {
        releaseConnections();
        jdbcTemplate.update("DELETE FROM music_rights_licenses");
        jdbcTemplate.update("DELETE FROM music_audio_revisions");
        jdbcTemplate.update("DELETE FROM music");
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
    }

    @Test
    void 요청_전부터_연결이_없으면_시연_쓰기_검사에서_500이고_연결이_돌아오면_다시_받는다() throws Exception {
        exhaustPool();

        HttpResponse<String> refused = upload();

        assertThat(refused.statusCode()).isEqualTo(500);
        assertThat(JSON.readTree(refused.body()).path("code").asString()).isEqualTo("INTERNAL_SERVER_ERROR");
        releaseConnections();
        assertThat(upload().statusCode()).isEqualTo(201);
    }

    @Test
    void 계정_상태를_읽은_뒤_연결이_없으면_트랜잭션_시작에서_503이고_자리가_돌아온다() throws Exception {
        doAnswer(invocation -> {
                    Object verified = invocation.callRealMethod();
                    exhaustPool();
                    return verified;
                })
                .doCallRealMethod()
                .when(identities)
                .isVerifiedArtist(artist.getId());

        HttpResponse<String> refused = upload();

        assertThat(refused.statusCode()).isEqualTo(503);
        assertThat(JSON.readTree(refused.body()).path("code").asString()).isEqualTo("MUSIC_UPLOAD_UNAVAILABLE");
        assertThat(store.puts).isEmpty();
        releaseConnections();
        assertThat(upload().statusCode()).isEqualTo(201);
    }

    @Test
    void 등록_정보_제출도_요청_전부터_연결이_없으면_500이다() throws Exception {
        User named = namedArtist();
        String musicId = uploadSong(named);
        exhaustPool();

        HttpResponse<String> refused = submitRegistration(named, musicId);

        assertThat(refused.statusCode()).isEqualTo(500);
        assertThat(JSON.readTree(refused.body()).path("code").asString()).isEqualTo("INTERNAL_SERVER_ERROR");
        releaseConnections();
        assertThat(submitRegistration(named, musicId).statusCode()).isEqualTo(200);
    }

    @Test
    void 등록_정보_제출_중에_연결이_없어지면_503이고_자리가_돌아온다() throws Exception {
        User named = namedArtist();
        String musicId = uploadSong(named);
        store.reset();
        doAnswer(invocation -> {
                    Object identity = invocation.callRealMethod();
                    exhaustPool();
                    return identity;
                })
                .doCallRealMethod()
                .when(identities)
                .registryMatchIdentity(named.getId());

        HttpResponse<String> refused = submitRegistration(named, musicId);

        assertThat(refused.statusCode()).isEqualTo(503);
        assertThat(JSON.readTree(refused.body()).path("code").asString()).isEqualTo("COPYRIGHT_REGISTRATION_BUSY");
        assertThat(store.puts).isEmpty();
        releaseConnections();
        assertThat(submitRegistration(named, musicId).statusCode()).isEqualTo(200);
    }

    @Test
    void 곡_삭제_중에_연결이_없어지면_503_MUSIC_DELETE_BUSY이고_연결이_돌아오면_지워진다() throws Exception {
        String musicId = JSON.readTree(upload().body()).path("musicId").asString();
        doAnswer(invocation -> {
                    exhaustPool();
                    return invocation.callRealMethod();
                })
                .doCallRealMethod()
                .when(deletions)
                .delete(artist.getId(), musicId);

        HttpResponse<String> refused = deleteSong(musicId);

        assertThat(refused.statusCode()).isEqualTo(503);
        assertThat(JSON.readTree(refused.body()).path("code").asString()).isEqualTo("MUSIC_DELETE_BUSY");
        releaseConnections();
        assertThat(deleteSong(musicId).statusCode()).isEqualTo(204);
    }

    private HttpResponse<String> deleteSong(String musicId) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/v1/me/music/" + musicId))
                .header("Authorization", bearer(artist))
                .DELETE()
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private User namedArtist() {
        User named = newUser(UserRole.ARTIST, "pool-named@example.com");
        IdentityFixtures.recordMockVerification(jdbcTemplate, uuidV7Generator, named.getId(), "가상작곡가");
        return named;
    }

    private String uploadSong(User owner) throws IOException, InterruptedException {
        HttpResponse<String> response = MusicRequests.upload(port, bearer(owner), validUpload(SONG));
        assertThat(response.statusCode()).isEqualTo(201);
        return JSON.readTree(response.body()).path("musicId").asString();
    }

    private HttpResponse<String> submitRegistration(User caller, String musicId)
            throws IOException, InterruptedException {
        return MusicRequests.submitRegistration(
                port,
                bearer(caller),
                musicId,
                MusicRequests.registration(
                        "DEMO-C-2026-000001", HexFormat.of().parseHex("255044462d312e370a25e2e3cfd30a")));
    }

    private HttpResponse<String> upload() throws IOException, InterruptedException {
        return MusicRequests.upload(port, bearer(artist), validUpload(SONG));
    }

    private void exhaustPool() throws SQLException {
        int size = dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize();
        for (int i = 0; i < size; i++) {
            held.add(dataSource.getConnection());
        }
    }

    private void releaseConnections() throws SQLException {
        synchronized (held) {
            for (Connection connection : held) {
                connection.close();
            }
            held.clear();
        }
    }
}

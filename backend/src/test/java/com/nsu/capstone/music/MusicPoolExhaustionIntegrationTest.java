package com.nsu.capstone.music;

import static com.nsu.capstone.music.MusicFixtures.lameMp3;
import static com.nsu.capstone.music.MusicRequests.validUpload;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.verification.identity.IdentityVerifications;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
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
            "spring.datasource.hikari.connection-timeout=1000"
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
    void 계정_상태를_읽을_연결이_없으면_503이고_연결이_돌아오면_다시_받는다() throws Exception {
        exhaustPool();

        HttpResponse<String> refused = upload();

        assertThat(refused.statusCode()).isEqualTo(503);
        assertThat(JSON.readTree(refused.body()).path("code").asString()).isEqualTo("MUSIC_UPLOAD_UNAVAILABLE");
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

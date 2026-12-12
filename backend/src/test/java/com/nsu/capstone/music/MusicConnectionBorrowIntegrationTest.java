package com.nsu.capstone.music;

import static com.nsu.capstone.global.config.DatabaseConnectionWaitBudgetTest.ACCOUNT_CHECK;
import static com.nsu.capstone.global.config.DatabaseConnectionWaitBudgetTest.REGISTRATION_SUBMIT_BORROWS;
import static com.nsu.capstone.global.config.DatabaseConnectionWaitBudgetTest.SONG_UPLOAD_BORROWS;
import static com.nsu.capstone.music.MusicFixtures.lameMp3;
import static com.nsu.capstone.music.MusicRequests.validUpload;
import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.ConnectionBorrowCountingConfiguration;
import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.verification.identity.IdentityFixtures;
import com.zaxxer.hikari.HikariDataSource;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HexFormat;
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

/** 곡 쓰기 요청 하나가 DB 연결을 빌리는 횟수(ADR db_timeouts/01 테스트 기준 4). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({MusicUploadIntegrationTest.StoreDouble.class, ConnectionBorrowCountingConfiguration.class})
@TestPropertySource(
        properties = {
            "music.storage.enabled=true",
            "music.storage.bucket=nsu224-test",
            "music.registry.provider=DEMO",
            "music.registry.demo.registration-number=DEMO-C-2026-000001",
            "music.registry.demo.classification=음악",
            "music.registry.demo.title=봄비",
            "music.registry.demo.holder-name=가상작곡가",
            "app.scheduling.enabled=false"
        })
class MusicConnectionBorrowIntegrationTest extends EventIntegrationTestBase {

    private static final byte[] SONG = lameMp3("mpeg1-stereo-60s");

    @LocalServerPort
    int port;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private RecordingObjectStore store;

    @Autowired
    private ConnectionBorrowCountingConfiguration.BorrowCounter borrows;

    private User artist;

    @BeforeEach
    void verifiedArtist() {
        store.reset();
        artist = newUser(UserRole.ARTIST, "borrow-artist@example.com");
        MusicFixtures.recordSandboxVerification(jdbcTemplate, uuidV7Generator, artist.getId());
    }

    @AfterEach
    void deleteRows() {
        jdbcTemplate.update("DELETE FROM music_rights_licenses");
        jdbcTemplate.update("DELETE FROM music_audio_revisions");
        jdbcTemplate.update("DELETE FROM music");
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
    }

    /** 같은 파일 충돌로 다시 판정하는 업로드가 가장 많이 빌린다. */
    @Test
    void 같은_파일_충돌로_다시_판정하는_업로드는_예산_이하로_빌린다() throws Exception {
        assertThat(MusicRequests.upload(port, bearer(artist), validUpload(SONG)).statusCode())
                .isEqualTo(201);
        jdbcTemplate.update("UPDATE music SET deleted_at = now(), deleted_reason = 'AI_INPUT_REJECTED'");
        store.reset();
        // 같은 파일 조회와 저장 사이에 곡을 되살린다. 풀 밖의 연결이라 횟수에 섞이지 않는다
        store.beforePut = this::restoreSongOutsideThePool;
        int before = borrows.count();

        HttpResponse<String> response = MusicRequests.upload(port, bearer(artist), validUpload(SONG));

        assertThat(borrows.count() - before).isPositive().isLessThanOrEqualTo(SONG_UPLOAD_BORROWS + ACCOUNT_CHECK);
        assertThat(response.statusCode()).isEqualTo(201);
        // 새로 올린 객체를 지웠다면 충돌 뒤 재판정까지 간 요청이다
        assertThat(store.deletes).isNotEmpty().isEqualTo(store.puts);
    }

    @Test
    void 성공하는_등록_정보_제출은_예산_이하로_빌린다() throws Exception {
        User named = newUser(UserRole.ARTIST, "borrow-named@example.com");
        IdentityFixtures.recordMockVerification(jdbcTemplate, uuidV7Generator, named.getId(), "가상작곡가");
        HttpResponse<String> uploaded = MusicRequests.upload(port, bearer(named), validUpload(SONG));
        assertThat(uploaded.statusCode()).isEqualTo(201);
        String musicId = JsonMapper.builder()
                .build()
                .readTree(uploaded.body())
                .path("musicId")
                .asString();
        int before = borrows.count();

        HttpResponse<String> response = MusicRequests.submitRegistration(
                port,
                bearer(named),
                musicId,
                MusicRequests.registration(
                        "DEMO-C-2026-000001", HexFormat.of().parseHex("255044462d312e370a25e2e3cfd30a")));

        assertThat(borrows.count() - before)
                .isPositive()
                .isLessThanOrEqualTo(REGISTRATION_SUBMIT_BORROWS + ACCOUNT_CHECK);
        assertThat(response.statusCode()).isEqualTo(200);
    }

    private void restoreSongOutsideThePool() {
        try {
            HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
            try (Connection connection =
                            DriverManager.getConnection(pool.getJdbcUrl(), pool.getUsername(), pool.getPassword());
                    Statement statement = connection.createStatement()) {
                statement.executeUpdate("UPDATE music SET deleted_at = NULL, deleted_reason = NULL");
            }
        } catch (SQLException failed) {
            throw new IllegalStateException("곡을 되살리지 못했다", failed);
        }
    }
}

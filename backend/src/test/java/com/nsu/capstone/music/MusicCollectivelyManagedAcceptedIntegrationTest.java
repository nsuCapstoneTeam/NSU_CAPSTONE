package com.nsu.capstone.music;

import static com.nsu.capstone.music.MusicFixtures.lameMp3;
import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.json.JsonMapper;

/** 신탁곡 검사를 끈 설정(04 §5 신탁곡). 신탁단체 협의가 끝난 뒤의 운영을 본다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MusicUploadIntegrationTest.StoreDouble.class)
@TestPropertySource(
        properties = {
            "music.storage.enabled=true",
            "music.storage.bucket=nsu89-test",
            "music.rejects-collectively-managed=false"
        })
class MusicCollectivelyManagedAcceptedIntegrationTest extends EventIntegrationTestBase {

    @LocalServerPort
    private int port;

    @AfterEach
    void deleteRows() {
        jdbcTemplate.update("DELETE FROM music_audio_revisions");
        jdbcTemplate.update("DELETE FROM music");
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
    }

    @Test
    void 신탁곡_검사를_끈_서버는_신탁곡을_201로_받고_신고를_그대로_남긴다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "collective-artist@example.com");
        MusicFixtures.recordSandboxVerification(jdbcTemplate, uuidV7Generator, artist.getId());
        MultipartFormPartsTomcatIntegrationTest.Body body = new MultipartFormPartsTomcatIntegrationTest.Body()
                .text("title", "봄비")
                .text("isCover", "false")
                .text("isOwnComposition", "true")
                .text("hasThirdPartyRights", "false")
                .text("isCollectivelyManaged", "true")
                .text("isRightsWarranted", "true")
                .text("rightsWarrantyVersion", "v1")
                .file("file", "spring.mp3", "audio/mpeg", lameMp3("mpeg1-stereo-60s"));

        HttpResponse<String> response = MusicRequests.upload(port, bearer(artist), body);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        assertThat(JsonMapper.builder()
                        .build()
                        .readTree(response.body())
                        .path("isCollectivelyManaged")
                        .asBoolean())
                .isTrue();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT is_collectively_managed FROM music WHERE artist_id = ?", Boolean.class, artist.getId()))
                .isTrue();
    }
}

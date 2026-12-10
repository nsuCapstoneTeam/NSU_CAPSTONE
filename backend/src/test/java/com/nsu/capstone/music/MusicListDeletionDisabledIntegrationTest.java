package com.nsu.capstone.music;

import static com.nsu.capstone.music.MusicFixtures.lameMp3;
import static com.nsu.capstone.music.MusicRequests.validUpload;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 삭제를 켰다가 끈 서버(04 §1.2). 삭제 설정을 끈 채로 띄운 서버에 요청한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MusicUploadIntegrationTest.StoreDouble.class)
@TestPropertySource(
        properties = {
            "music.storage.enabled=true",
            "music.storage.bucket=nsu207-test",
            "music.ai-rejection.delete-enabled=false",
            "music.ai-rejection.period=P2D"
        })
class MusicListDeletionDisabledIntegrationTest extends EventIntegrationTestBase {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final byte[] SONG = lameMp3("mpeg1-stereo-60s");

    @LocalServerPort
    private int port;

    @Autowired
    private MusicTransactions transactions;

    @Autowired
    private MusicTable table;

    @Autowired
    private AiInputRejections rejections;

    /** 곡과 본인확인 표가 users를 참조하므로 다른 테스트의 사용자 정리가 막히지 않게 지운다. */
    @AfterEach
    void deleteRows() {
        jdbcTemplate.update("DELETE FROM music_rights_licenses");
        jdbcTemplate.update("DELETE FROM music_audio_revisions");
        jdbcTemplate.update("DELETE FROM music");
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
    }

    @Test
    void 삭제를_끈_서버에서도_지운_곡은_남아_다시_올릴_수_없고_새로_거절된_곡은_items에_FAILED다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "list-disabled@example.com");
        MusicFixtures.recordSandboxVerification(jdbcTemplate, uuidV7Generator, artist.getId());
        String deleted = upload(artist, SONG);
        // 삭제가 켜져 있던 동안 지운 곡
        new AiInputRejections(transactions, table, Duration.ofSeconds(3), true).reject(UUID.fromString(deleted), 1);
        String kept = upload(artist, lameMp3("mpeg1-mono-60s"));

        rejections.reject(UUID.fromString(kept), 1);

        HttpResponse<String> list = list(artist);
        assertThat(list.statusCode()).isEqualTo(200);
        JsonNode body = JSON.readTree(list.body());
        assertThat(body.path("deletedItems").values())
                .extracting(item -> item.path("musicId").asString())
                .containsExactly(deleted);
        assertThat(body.path("items").values())
                .extracting(
                        item -> item.path("musicId").asString(),
                        item -> item.path("audioStatus").asString())
                .containsExactly(tuple(kept, "FAILED"));
        HttpResponse<String> blocked = MusicRequests.upload(port, bearer(artist), validUpload(SONG));
        assertThat(blocked.statusCode()).isEqualTo(409);
        assertThat(JSON.readTree(blocked.body()).path("code").asString()).isEqualTo("MUSIC_AUDIO_REJECTED");
    }

    private String upload(User caller, byte[] audio) throws IOException, InterruptedException {
        HttpResponse<String> response = MusicRequests.upload(port, bearer(caller), validUpload(audio));
        assertThat(response.statusCode()).isEqualTo(201);
        return JSON.readTree(response.body()).path("musicId").asString();
    }

    private HttpResponse<String> list(User caller) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/me/music"))
                .header("Authorization", bearer(caller))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}

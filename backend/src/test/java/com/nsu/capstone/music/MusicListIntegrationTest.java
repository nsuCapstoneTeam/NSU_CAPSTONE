package com.nsu.capstone.music;

import static com.nsu.capstone.music.MusicFixtures.lameMp3;
import static com.nsu.capstone.music.MusicRequests.validUpload;
import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 내 곡 목록 API(04 §1.2). 실제 Tomcat과 PostgreSQL을 쓰고 저장소만 대역이다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MusicUploadIntegrationTest.StoreDouble.class)
@TestPropertySource(
        properties = {
            "music.storage.enabled=true",
            "music.storage.bucket=nsu207-test",
            "music.ai-rejection.delete-enabled=true",
            "music.ai-rejection.period=P2D"
        })
class MusicListIntegrationTest extends EventIntegrationTestBase {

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

    private User artist;

    @BeforeEach
    void verifiedArtist() {
        artist = newUser(UserRole.ARTIST, "list-artist@example.com");
        MusicFixtures.recordSandboxVerification(jdbcTemplate, uuidV7Generator, artist.getId());
    }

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
    void 올린_곡이_업로드_응답과_같은_모양으로_items에_있고_deletedItems는_비어_있다() throws Exception {
        JsonNode uploaded = upload(artist, SONG);

        HttpResponse<String> response = list(artist);

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("items", "deletedItems");
        assertThat(body.path("items").values()).containsExactly(uploaded);
        assertThat(body.path("deletedItems").isArray()).isTrue();
        assertThat(body.path("deletedItems").size()).isZero();
    }

    @Test
    void items는_올린_시각_내림차순이고_같으면_musicId_내림차순이다() throws Exception {
        // 저장 순서와 파일 해시 순서를 기대 순서의 반대로 둔다
        UUID older = insertSong(artist, 1, "2026-10-17T00:00:00Z");
        UUID lowerId = insertSong(artist, 2, "2026-10-18T00:00:00Z");
        UUID higherId = insertSong(artist, 3, "2026-10-18T00:00:00Z");

        JsonNode items = listBody(artist).path("items");

        assertThat(items.values())
                .extracting(item -> item.path("musicId").asString())
                .containsExactly(higherId.toString(), lowerId.toString(), older.toString());
    }

    @Test
    void AI가_거절해_지운_곡은_items에서_빠지고_deletedItems에_네_칸으로_나온다() throws Exception {
        UUID deleted = insertSong(artist, 1, "2026-10-17T00:00:00Z");
        rejections.reject(deleted, 1);
        String deletedAt = MusicView.timestamp(jdbcTemplate
                .queryForObject("SELECT deleted_at FROM music WHERE id = ?", OffsetDateTime.class, deleted)
                .toInstant());

        JsonNode body = listBody(artist);

        assertThat(body.path("items").size()).isZero();
        assertThat(JSON.writeValueAsString(body.path("deletedItems")))
                .isEqualTo("[{\"musicId\":\"" + deleted + "\",\"title\":\"곡 1\","
                        + "\"deletedReason\":\"AI_INPUT_REJECTED\",\"deletedAt\":\"" + deletedAt + "\"}]");
    }

    @Test
    void deletedItems는_지운_시각_내림차순이고_같으면_musicId_내림차순이다() throws Exception {
        UUID newest = insertSong(artist, 1, "2026-10-17T00:00:00Z");
        UUID lowerId = insertSong(artist, 2, "2026-10-17T00:00:00Z");
        UUID higherId = insertSong(artist, 3, "2026-10-17T00:00:00Z");
        List.of(newest, lowerId, higherId).forEach(musicId -> rejections.reject(musicId, 1));
        OffsetDateTime now = OffsetDateTime.now();
        deletedAt(newest, now.minusHours(1));
        deletedAt(lowerId, now.minusHours(2));
        deletedAt(higherId, now.minusHours(2));

        JsonNode deletedItems = listBody(artist).path("deletedItems");

        assertThat(deletedItems.values())
                .extracting(item -> item.path("musicId").asString())
                .containsExactly(newest.toString(), higherId.toString(), lowerId.toString());
    }

    @Test
    void 거절_기간_안의_곡만_deletedItems에_있고_그_파일만_다시_올릴_수_없다() throws Exception {
        byte[] otherSong = lameMp3("mpeg1-mono-60s");
        String inside = upload(artist, SONG).path("musicId").asString();
        String outside = upload(artist, otherSong).path("musicId").asString();
        rejections.reject(UUID.fromString(inside), 1);
        rejections.reject(UUID.fromString(outside), 1);
        OffsetDateTime boundary = OffsetDateTime.now().minusDays(2);
        deletedAt(UUID.fromString(inside), boundary.plusMinutes(1));
        deletedAt(UUID.fromString(outside), boundary.minusMinutes(1));

        assertThat(listBody(artist).path("deletedItems").values())
                .extracting(item -> item.path("musicId").asString())
                .containsExactly(inside);
        HttpResponse<String> blocked = MusicRequests.upload(port, bearer(artist), validUpload(SONG));
        assertThat(blocked.statusCode()).isEqualTo(409);
        assertThat(JSON.readTree(blocked.body()).path("code").asString()).isEqualTo("MUSIC_AUDIO_REJECTED");
        upload(artist, otherSong);
    }

    @Test
    void 지운_곡이_21개면_최근_20개만_보이고_빠진_곡의_파일도_다시_올릴_수_없다() throws Exception {
        String oldest = upload(artist, SONG).path("musicId").asString();
        rejections.reject(UUID.fromString(oldest), 1);
        deletedAt(UUID.fromString(oldest), OffsetDateTime.now().minusHours(1));
        for (int number = 1; number <= 20; number++) {
            rejections.reject(insertSong(artist, number, "2026-10-17T00:00:00Z"), 1);
        }

        assertThat(listBody(artist).path("deletedItems").values())
                .hasSize(20)
                .extracting(item -> item.path("musicId").asString())
                .doesNotContain(oldest);
        HttpResponse<String> blocked = MusicRequests.upload(port, bearer(artist), validUpload(SONG));
        assertThat(blocked.statusCode()).isEqualTo(409);
        assertThat(JSON.readTree(blocked.body()).path("code").asString()).isEqualTo("MUSIC_AUDIO_REJECTED");
    }

    /** 지운 시각만 옮긴다. 거절 기간은 DB의 now()로 판정한다. */
    private void deletedAt(UUID musicId, OffsetDateTime time) {
        jdbcTemplate.update("UPDATE music SET deleted_at = ? WHERE id = ?", time, musicId);
    }

    /** 업로드가 만드는 것과 같은 곡을 넣는다. number가 musicId와 파일 해시의 순서를 정한다. */
    private UUID insertSong(User owner, int number, String createdAt) {
        MusicTable.NewSong song = new MusicTable.NewSong(
                UUID.fromString("00000000-0000-7000-8000-%012d".formatted(number)),
                new MusicTitle("곡 " + number),
                new RightsDeclaration(false, true, false, false, "v1"),
                ObjectKey.aiSample(UUID.randomUUID()),
                new AudioFacts(AudioFormat.MP3, 58_000_000L),
                1,
                new Sha256("%064d".formatted(number)),
                Instant.parse(createdAt),
                List.of());
        return transactions.write(Deadline.in(Duration.ofSeconds(3)), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> {
            table.insertUpload(scope.lockArtist(owner.getId()), song);
            return song.musicId();
        });
    }

    private JsonNode listBody(User caller) throws IOException, InterruptedException {
        HttpResponse<String> response = list(caller);
        assertThat(response.statusCode()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private JsonNode upload(User caller, byte[] audio) throws IOException, InterruptedException {
        HttpResponse<String> response = MusicRequests.upload(port, bearer(caller), validUpload(audio));
        assertThat(response.statusCode()).isEqualTo(201);
        return JSON.readTree(response.body());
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

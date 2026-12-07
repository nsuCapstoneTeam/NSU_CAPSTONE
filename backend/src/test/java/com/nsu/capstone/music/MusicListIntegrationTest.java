package com.nsu.capstone.music;

import static com.nsu.capstone.music.MusicFixtures.lameMp3;
import static com.nsu.capstone.music.MusicRequests.validUpload;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.nsu.capstone.StatementCountingConfiguration;
import com.nsu.capstone.StatementLog;
import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 내 곡 목록 API(04 §1.2). 실제 Tomcat과 PostgreSQL을 쓰고 저장소만 대역이다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({MusicUploadIntegrationTest.StoreDouble.class, StatementCountingConfiguration.class})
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

    @Autowired
    private ApplicationContext context;

    @Autowired
    private StatementLog statements;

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

    @Test
    void 두_아티스트가_같은_파일을_올려도_각자_자기_곡만_본다() throws Exception {
        User other = newUser(UserRole.ARTIST, "list-other@example.com");
        MusicFixtures.recordSandboxVerification(jdbcTemplate, uuidV7Generator, other.getId());
        byte[] rejectedSong = lameMp3("mpeg1-mono-60s");
        String mine = upload(artist, SONG).path("musicId").asString();
        String myDeleted = upload(artist, rejectedSong).path("musicId").asString();
        String theirs = upload(other, SONG).path("musicId").asString();
        String theirDeleted = upload(other, rejectedSong).path("musicId").asString();
        rejections.reject(UUID.fromString(myDeleted), 1);
        rejections.reject(UUID.fromString(theirDeleted), 1);

        assertThat(musicIds(artist, "items")).containsExactly(mine);
        assertThat(musicIds(artist, "deletedItems")).containsExactly(myDeleted);
        assertThat(musicIds(other, "items")).containsExactly(theirs);
        assertThat(musicIds(other, "deletedItems")).containsExactly(theirDeleted);
    }

    private List<String> musicIds(User caller, String list) throws IOException, InterruptedException {
        return listBody(caller)
                .path(list)
                .valueStream()
                .map(item -> item.path("musicId").asString())
                .toList();
    }

    @Test
    void items에는_처리_상태와_재생_중단과_시연용_곡이_모두_업로드_응답과_같은_칸으로_있다(@TempDir Path directory) throws Exception {
        Path seedFile = Files.write(directory.resolve("seed.mp3"), lameMp3("mpeg1-mono-60s"));
        assertThat(DemoMusicSeed.create(context, artist.getEmail(), "시연용 곡", seedFile))
                .isZero();
        JsonNode uploaded = upload(artist, SONG);
        UUID active = insertSong(artist, 1, "2026-10-17T00:00:00Z");
        UUID failed = insertSong(artist, 2, "2026-10-17T00:00:00Z");
        UUID suspended = insertSong(artist, 3, "2026-10-17T00:00:00Z");
        jdbcTemplate.update("UPDATE music_audio_revisions SET processing_status = 'ACTIVE' WHERE music_id = ?", active);
        jdbcTemplate.update("UPDATE music_audio_revisions SET processing_status = 'FAILED' WHERE music_id = ?", failed);
        jdbcTemplate.update("UPDATE music SET suspended_at = now() WHERE id = ?", suspended);
        recordRegistration(artist, active, "DEMO-C-2026-000001");

        String raw = list(artist).body();
        JsonNode items = JSON.readTree(raw).path("items");

        assertThat(items.values())
                .extracting(
                        item -> item.path("title").asString(),
                        item -> item.path("rights").path("basis").asString(),
                        item -> item.path("audioStatus").asString(),
                        item -> item.path("rights").path("isSuspended").asBoolean())
                .containsExactlyInAnyOrder(
                        tuple("시연용 곡", "DEMO_SEED", "PROCESSING", false),
                        tuple("봄비", "DECLARED", "PROCESSING", false),
                        tuple("곡 1", "DECLARED", "ACTIVE", false),
                        tuple("곡 2", "DECLARED", "FAILED", false),
                        tuple("곡 3", "DECLARED", "PROCESSING", true));
        assertThat(items.values()).contains(uploaded).allSatisfy(item -> {
            assertThat(item.propertyNames()).containsExactlyInAnyOrderElementsOf(uploaded.propertyNames());
            assertThat(item.path("rights").propertyNames())
                    .containsExactlyInAnyOrderElementsOf(uploaded.path("rights").propertyNames());
        });
        assertThat(raw).doesNotContain("DEMO-C-2026-000001", "private/", "audioRevision", "sha256");
    }

    private void recordRegistration(User owner, UUID musicId, String number) {
        UUID verificationId = jdbcTemplate.queryForObject(
                "SELECT id FROM identity_verifications WHERE user_id = ?", UUID.class, owner.getId());
        transactions.write(Deadline.in(Duration.ofSeconds(3)), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> {
            table.recordRegistration(
                    scope.lockArtist(owner.getId()),
                    new MusicTable.Registration(
                            musicId,
                            new RegistrationNumber(number),
                            NOW,
                            verificationId,
                            ObjectKey.rightsEvidence(UUID.randomUUID()),
                            RegistrySource.DEMO));
            return musicId;
        });
    }

    @Test
    void 본인확인_전_아티스트는_두_목록이_비어_있고_시드_곡이_생기면_보인다(@TempDir Path directory) throws Exception {
        User unverified = newUser(UserRole.ARTIST, "list-unverified@example.com");
        assertThat(list(unverified).body()).isEqualTo("{\"items\":[],\"deletedItems\":[]}");
        Path seedFile = Files.write(directory.resolve("seed.mp3"), SONG);

        assertThat(DemoMusicSeed.create(context, unverified.getEmail(), "시연용 곡", seedFile))
                .isZero();

        assertThat(listBody(unverified).path("items").values())
                .extracting(item -> item.path("rights").path("basis").asString())
                .containsExactly("DEMO_SEED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUSPENDED", "WITHDRAWN"})
    void ACTIVE가_아닌_아티스트도_자기_곡을_본다(String accountStatus) throws Exception {
        String musicId = upload(artist, SONG).path("musicId").asString();
        jdbcTemplate.update("UPDATE users SET status = ? WHERE id = ?", accountStatus, artist.getId());

        assertThat(musicIds(artist, "items")).containsExactly(musicId);
    }

    @Test
    void 비로그인은_401이고_EVENT_PARTNER는_403이다() throws Exception {
        HttpResponse<String> anonymous = send(listRequest());
        assertThat(anonymous.statusCode()).isEqualTo(401);
        assertThat(JSON.readTree(anonymous.body()).path("code").asString()).isEqualTo("AUTHENTICATION_REQUIRED");

        HttpResponse<String> eventPartner = list(partner);
        assertThat(eventPartner.statusCode()).isEqualTo(403);
        assertThat(JSON.readTree(eventPartner.body()).path("code").asString()).isEqualTo("ACCESS_DENIED");
    }

    @Test
    void 목록_한_번의_SQL_문장은_하나다() throws Exception {
        upload(artist, SONG);
        rejections.reject(insertSong(artist, 1, "2026-10-17T00:00:00Z"), 1);
        String authorization = bearer(artist);
        statements.clear();

        HttpResponse<String> response = send(listRequest().header("Authorization", authorization));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(statements.statements()).singleElement().asString().contains("UNION ALL");
    }

    @Test
    void 목록은_곡_요청_한도를_쓰지_않고_한도를_다_써도_열린다() throws Exception {
        for (int sent = 0; sent < 15; sent++) {
            assertThat(list(artist).statusCode()).isEqualTo(200);
        }
        for (int sent = 0; sent < 10; sent++) {
            assertThat(MusicRequests.upload(port, bearer(artist), MusicRequests.brokenUpload())
                            .statusCode())
                    .isEqualTo(400);
        }
        assertThat(MusicRequests.upload(port, bearer(artist), MusicRequests.brokenUpload())
                        .statusCode())
                .isEqualTo(429);

        assertThat(list(artist).statusCode()).isEqualTo(200);
    }

    @Test
    void multipart_본문은_인증보다_먼저_415이고_64KiB를_넘으면_413이다() throws Exception {
        HttpResponse<String> small = send(multipartList(new byte[1024]));
        assertThat(small.statusCode()).isEqualTo(415);
        assertThat(small.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");

        HttpResponse<String> large = send(multipartList(new byte[64 * 1024 + 1]));
        assertThat(large.statusCode()).isEqualTo(413);
        assertThat(JSON.readTree(large.body()).path("code").asString()).isEqualTo("REQUEST_BODY_TOO_LARGE");
    }

    private HttpRequest.Builder multipartList(byte[] body) {
        return listRequest()
                .header("Content-Type", "multipart/form-data; boundary=x")
                .method("GET", HttpRequest.BodyPublishers.ofByteArray(body));
    }

    @Test
    void 지운_곡은_곡_수_한도에_들지_않는다() throws Exception {
        String deleted = upload(artist, SONG).path("musicId").asString();
        rejections.reject(UUID.fromString(deleted), 1);

        upload(artist, lameMp3("mpeg1-mono-60s"));
        upload(artist, lameMp3("mpeg2-stereo-60s"));
        upload(artist, lameMp3("mpeg2-mono-60s"));

        JsonNode body = listBody(artist);
        assertThat(body.path("items").size()).isEqualTo(3);
        assertThat(body.path("deletedItems").size()).isEqualTo(1);
    }

    @Test
    void 삭제를_끈_뒤에도_지운_곡은_남고_새로_거절된_곡은_items에_FAILED다() throws Exception {
        String deleted = upload(artist, SONG).path("musicId").asString();
        rejections.reject(UUID.fromString(deleted), 1);
        String kept = upload(artist, lameMp3("mpeg1-mono-60s")).path("musicId").asString();
        AiInputRejections deletionDisabled = new AiInputRejections(transactions, table, Duration.ofSeconds(3), false);

        deletionDisabled.reject(UUID.fromString(kept), 1);

        JsonNode body = listBody(artist);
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
        return send(listRequest().header("Authorization", bearer(caller)));
    }

    private HttpRequest.Builder listRequest() {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/me/music"));
    }

    private static HttpResponse<String> send(HttpRequest.Builder request) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}

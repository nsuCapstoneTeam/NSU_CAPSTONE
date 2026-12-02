package com.nsu.capstone.music;

import static com.nsu.capstone.music.MusicFixtures.lameMp3;
import static java.nio.charset.StandardCharsets.UTF_8;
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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 곡 업로드 API(04 §2). 실제 Tomcat과 PostgreSQL을 쓰고 저장소만 대역이다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MusicUploadIntegrationTest.StoreDouble.class)
@TestPropertySource(properties = {"music.storage.enabled=true", "music.storage.bucket=nsu89-test"})
class MusicUploadIntegrationTest extends EventIntegrationTestBase {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final byte[] SONG = lameMp3("mpeg1-stereo-60s");

    private static final byte[] PDF = HexFormat.of().parseHex("255044462d312e370a25e2e3cfd30a");

    private static final byte[] PNG = HexFormat.of().parseHex("89504e470d0a1a0a0000000d4948445200000001");

    @TestConfiguration(proxyBeanMethods = false)
    static class StoreDouble {
        @Bean
        @Primary
        RecordingObjectStore recordingObjectStore() {
            return new RecordingObjectStore();
        }

        @Bean
        @Primary
        SuspendedFiles suspendedFiles() {
            return new SuspendedFiles();
        }
    }

    /** 중단 기록 대역 */
    static class SuspendedFiles implements RightsSuspensionRecords {

        private final Set<String> recorded = ConcurrentHashMap.newKeySet();

        @Override
        public boolean isRecorded(UUID artistId, Sha256 sha256) {
            return recorded.contains(artistId + ":" + sha256.hex());
        }
    }

    @Autowired
    private SuspendedFiles suspendedFiles;

    @LocalServerPort
    int port;

    @Autowired
    private RecordingObjectStore store;

    private User artist;

    @BeforeEach
    void verifiedArtist() {
        store.reset();
        artist = newUser(UserRole.ARTIST, "upload-artist@example.com");
        verify(artist);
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
    void 본인확인한_아티스트가_MP3를_올리면_201이고_처리_중인_DECLARED_곡이다() throws Exception {
        HttpResponse<String> response = upload(artist, validUpload(SONG));

        assertThat(response.statusCode()).isEqualTo(201);
        JsonNode music = JSON.readTree(response.body());
        assertThat(music.propertyNames())
                .containsExactlyInAnyOrder(
                        "musicId",
                        "title",
                        "isCover",
                        "isOwnComposition",
                        "hasThirdPartyRights",
                        "isCollectivelyManaged",
                        "rights",
                        "audioStatus",
                        "createdAt");
        assertThat(music.path("title").asString()).isEqualTo("봄비");
        assertThat(music.path("isCover").asBoolean()).isFalse();
        assertThat(music.path("isOwnComposition").asBoolean()).isTrue();
        assertThat(music.path("hasThirdPartyRights").asBoolean()).isFalse();
        assertThat(music.path("isCollectivelyManaged").asBoolean()).isFalse();
        assertThat(JSON.writeValueAsString(music.path("rights")))
                .isEqualTo(
                        "{\"basis\":\"DECLARED\",\"isRegistrationMatched\":false,\"registrySource\":null,\"isSuspended\":false}");
        assertThat(music.path("audioStatus").asString()).isEqualTo("PROCESSING");
        assertThat(music.path("createdAt").asString()).isEqualTo("2026-10-18T10:00:00+09:00");
        assertThat(store.puts).singleElement().asString().startsWith("private/ai-samples/");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT object_key FROM music_audio_revisions WHERE music_id = ? AND processing_status = 'PROCESSING'",
                        String.class,
                        UUID.fromString(music.path("musicId").asString())))
                .isEqualTo(store.puts.getFirst());
    }

    @Test
    void 아티스트가_아니면_본문을_해석하기_전에_403이다() throws Exception {
        HttpResponse<String> response = upload(partner, brokenUpload());

        assertError(response, 403, "ACCESS_DENIED");
    }

    @Test
    void 정지된_아티스트는_본문을_해석하기_전에_403이다() throws Exception {
        jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", artist.getId());

        HttpResponse<String> response = upload(artist, brokenUpload());

        assertError(response, 403, "ACCESS_DENIED");
    }

    @Test
    void 본인확인하지_않은_아티스트는_본문을_해석하기_전에_403이다() throws Exception {
        User unverified = newUser(UserRole.ARTIST, "unverified-artist@example.com");

        HttpResponse<String> response = upload(unverified, brokenUpload());

        // shortcut: IDENTITY_VERIFICATION_REQUIRED는 NSU-128이 ErrorCode에 넣는다. 그 머지 뒤 이 코드로 바꾼다
        assertError(response, 403, "ACCESS_DENIED");
    }

    @Test
    void 곡_요청_한도_10건을_넘으면_본문을_해석하기_전에_429다() throws Exception {
        for (int sent = 0; sent < 10; sent++) {
            assertError(upload(artist, brokenUpload()), 400, "VALIDATION_ERROR");
        }

        HttpResponse<String> response = upload(artist, brokenUpload());

        assertError(response, 429, "TOO_MANY_REQUESTS");
        assertThat(response.headers().firstValue("Retry-After")).isPresent();
    }

    @Test
    void 지원하지_않는_음원이면_400이고_아무것도_남지_않는다() throws Exception {
        HttpResponse<String> response = upload(artist, validUpload("음원이 아닌 글".getBytes(UTF_8)));

        assertError(response, 400, "UNSUPPORTED_AUDIO_FORMAT");
    }

    @Test
    void 이용허락서는_내용으로_판별한_형식으로_비공개_저장소에_올리고_곡과_함께_저장한다() throws Exception {
        MultipartFormPartsTomcatIntegrationTest.Body body = uploadText("true")
                .file("file", "spring.mp3", "audio/mpeg", SONG)
                .file("licenseFiles", "a.txt", "text/plain", PDF)
                .file("licenseFiles", "b.txt", "text/plain", PNG);

        HttpResponse<String> response = upload(artist, body);

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(JSON.readTree(response.body()).path("hasThirdPartyRights").asBoolean())
                .isTrue();
        List<Map<String, Object>> licenses = jdbcTemplate.queryForList(
                "SELECT object_key, format, size_bytes, encode(sha256, 'hex') AS sha256 FROM music_rights_licenses ORDER BY format DESC");
        assertThat(licenses)
                .extracting(row -> row.get("format"), row -> row.get("size_bytes"), row -> row.get("sha256"))
                .containsExactly(
                        tuple("PNG", (long) PNG.length, sha256(PNG)), tuple("PDF", (long) PDF.length, sha256(PDF)));
        assertThat(licenses)
                .allSatisfy(row -> assertThat((String) row.get("object_key")).startsWith("private/rights-evidence/"));
        assertThat(store.contentTypes)
                .containsEntry((String) licenses.get(0).get("object_key"), "image/png")
                .containsEntry((String) licenses.get(1).get("object_key"), "application/pdf")
                .containsValue("audio/mpeg")
                .hasSize(3);
    }

    @Test
    void 같은_파일을_같은_내용으로_다시_올리면_저장소에_쓰지_않고_처음_곡을_201로_준다() throws Exception {
        HttpResponse<String> first = upload(
                artist,
                uploadText("true")
                        .file("file", "spring.mp3", "audio/mpeg", SONG)
                        .file("licenseFiles", "a.pdf", "application/pdf", PDF)
                        .file("licenseFiles", "b.png", "image/png", PNG));
        assertThat(first.statusCode()).isEqualTo(201);
        store.reset();
        clock.set(clock.instant().plus(Duration.ofMinutes(5)));

        HttpResponse<String> again = upload(
                artist,
                uploadText("true")
                        .file("file", "again.mp3", "audio/mpeg", SONG)
                        .file("licenseFiles", "b.png", "image/png", PNG)
                        .file("licenseFiles", "a.pdf", "application/pdf", PDF));

        assertThat(again.statusCode()).isEqualTo(201);
        assertThat(JSON.readTree(again.body())).isEqualTo(JSON.readTree(first.body()));
        assertThat(store.puts).isEmpty();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM music", Long.class))
                .isEqualTo(1);
    }

    @Test
    void 같은_파일을_다른_내용으로_다시_올리면_409다() throws Exception {
        assertThat(upload(artist, validUpload(SONG)).statusCode()).isEqualTo(201);
        store.reset();
        MultipartFormPartsTomcatIntegrationTest.Body retitled = new MultipartFormPartsTomcatIntegrationTest.Body()
                .file("file", "spring.mp3", "audio/mpeg", SONG)
                .text("title", "여름비")
                .text("isCover", "false")
                .text("isOwnComposition", "true")
                .text("hasThirdPartyRights", "false")
                .text("isCollectivelyManaged", "false")
                .text("isRightsWarranted", "true")
                .text("rightsWarrantyVersion", "v1");

        HttpResponse<String> response = upload(artist, retitled);

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo("MUSIC_ALREADY_UPLOADED");
        assertThat(store.puts).isEmpty();
    }

    @Test
    void 삭제하지_않은_곡이_셋이면_새_곡은_409이고_삭제한_곡은_세지_않는다() throws Exception {
        for (String name : List.of("mpeg1-stereo-60s", "mpeg1-mono-60s", "mpeg1-stereo-56s")) {
            assertThat(upload(artist, validUpload(lameMp3(name))).statusCode()).isEqualTo(201);
        }
        store.reset();
        byte[] fourth = lameMp3("mpeg1-mono-56s");

        HttpResponse<String> rejected = upload(artist, validUpload(fourth));

        assertThat(rejected.statusCode()).isEqualTo(409);
        assertThat(JSON.readTree(rejected.body()).path("code").asString()).isEqualTo("MUSIC_LIMIT_EXCEEDED");
        assertThat(store.puts).isEmpty();

        jdbcTemplate.update(
                "UPDATE music SET deleted_at = now() WHERE id = (SELECT id FROM music ORDER BY id LIMIT 1)");

        assertThat(upload(artist, validUpload(fourth)).statusCode()).isEqualTo(201);
    }

    @Test
    void 중단_기록이_있는_파일은_다시_올리면_409다() throws Exception {
        suspendedFiles.recorded.add(artist.getId() + ":" + sha256(SONG));

        HttpResponse<String> response = upload(artist, validUpload(SONG));

        assertError(response, 409, "MUSIC_RIGHTS_SUSPENDED");
    }

    private static String sha256(byte[] content) throws NoSuchAlgorithmException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    }

    /** 필수 파트가 빠져, 본문을 해석하면 400이 되는 요청 */
    private static MultipartFormPartsTomcatIntegrationTest.Body brokenUpload() {
        return new MultipartFormPartsTomcatIntegrationTest.Body().text("title", "봄비");
    }

    private void assertError(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo(code);
        assertThat(store.puts).isEmpty();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM music", Long.class))
                .isZero();
    }

    private void verify(User user) {
        UUID attemptId = uuidV7Generator.generate();
        jdbcTemplate.update("""
                INSERT INTO identity_verification_attempts
                    (id, user_id, status, rejection_reason, created_at, expires_at, closed_at)
                VALUES (?, ?, 'VERIFIED', NULL, now(), now() + interval '15 minutes', now())
                """, attemptId, user.getId());
        jdbcTemplate.update("""
                INSERT INTO identity_verifications
                    (id, user_id, attempt_id, source, mock_name_ciphertext, verified_at)
                VALUES (?, ?, ?, 'SANDBOX', NULL, now())
                """, uuidV7Generator.generate(), user.getId(), attemptId);
    }

    private static MultipartFormPartsTomcatIntegrationTest.Body validUpload(byte[] audio) {
        return uploadText("false").file("file", "spring.mp3", "audio/mpeg", audio);
    }

    private static MultipartFormPartsTomcatIntegrationTest.Body uploadText(String hasThirdPartyRights) {
        return new MultipartFormPartsTomcatIntegrationTest.Body()
                .text("title", "  봄비 ")
                .text("isCover", "false")
                .text("isOwnComposition", "true")
                .text("hasThirdPartyRights", hasThirdPartyRights)
                .text("isCollectivelyManaged", "false")
                .text("isRightsWarranted", "true")
                .text("rightsWarrantyVersion", "v1");
    }

    private HttpResponse<String> upload(User caller, MultipartFormPartsTomcatIntegrationTest.Body body)
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/me/music"))
                .header("Authorization", bearer(caller))
                .header(
                        "Content-Type",
                        "multipart/form-data; boundary=" + MultipartFormPartsTomcatIntegrationTest.Body.BOUNDARY)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.bytes()))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}

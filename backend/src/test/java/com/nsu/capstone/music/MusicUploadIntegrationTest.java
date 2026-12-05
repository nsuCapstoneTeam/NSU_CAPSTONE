package com.nsu.capstone.music;

import static com.nsu.capstone.music.MusicFixtures.lameMp3;
import static com.nsu.capstone.music.MusicRequests.brokenUpload;
import static com.nsu.capstone.music.MusicRequests.uploadText;
import static com.nsu.capstone.music.MusicRequests.validUpload;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.verification.identity.IdentityFixtures;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
@TestPropertySource(
        properties = {
            "music.storage.enabled=true",
            "music.storage.bucket=nsu89-test",
            "music.ai-rejection.delete-enabled=true",
            "music.ai-rejection.period=P2D"
        })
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

    @Autowired
    private AiInputRejections rejections;

    @Autowired
    private DataSource dataSource;

    private User artist;

    @BeforeEach
    void verifiedArtist() {
        store.reset();
        artist = newUser(UserRole.ARTIST, "upload-artist@example.com");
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
        assertThat(jdbcTemplate.queryForObject("SELECT rights_warranty_version FROM music", String.class))
                .isEqualTo("v1");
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

        assertError(response, 403, "IDENTITY_VERIFICATION_REQUIRED");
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

    @ParameterizedTest
    @ValueSource(strings = {"title", "isCover"})
    void 텍스트_파트가_올바른_UTF_8이_아니면_400이고_아무것도_남지_않는다(String broken) throws Exception {
        var body = new MultipartFormPartsTomcatIntegrationTest.Body().file("file", "spring.mp3", "audio/mpeg", SONG);
        Map.of(
                        "title", "봄비",
                        "isCover", "false",
                        "isOwnComposition", "true",
                        "hasThirdPartyRights", "false",
                        "isCollectivelyManaged", "false",
                        "isRightsWarranted", "true",
                        "rightsWarrantyVersion", "v1")
                .forEach((name, value) -> {
                    byte[] sent = value.getBytes(UTF_8);
                    if (name.equals(broken)) {
                        // UTF-8에 나올 수 없는 바이트를 끝에 붙인다
                        sent = Arrays.copyOf(sent, sent.length + 1);
                        sent[sent.length - 1] = (byte) 0xFF;
                    }
                    body.part("form-data; name=\"" + name + "\"", null, sent);
                });

        assertError(upload(artist, body), 400, "VALIDATION_ERROR");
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

        jdbcTemplate.update("UPDATE music SET deleted_at = now(), deleted_reason = 'AI_INPUT_REJECTED'"
                + " WHERE id = (SELECT id FROM music ORDER BY id LIMIT 1)");

        assertThat(upload(artist, validUpload(fourth)).statusCode()).isEqualTo(201);
    }

    @Test
    void 중단_기록이_있는_파일은_다시_올리면_409다() throws Exception {
        suspendedFiles.recorded.add(artist.getId() + ":" + sha256(SONG));

        HttpResponse<String> response = upload(artist, validUpload(SONG));

        assertError(response, 409, "MUSIC_RIGHTS_SUSPENDED");
    }

    @Test
    void AI가_거절해_지운_파일을_다시_올리면_409이고_곡과_원본이_생기지_않는다() throws Exception {
        rejectByAi(upload(artist, validUpload(SONG)), 1);
        store.reset();

        HttpResponse<String> again = upload(artist, validUpload(SONG));

        assertThat(again.statusCode()).isEqualTo(409);
        assertThat(JSON.readTree(again.body()).path("code").asString()).isEqualTo("MUSIC_AUDIO_REJECTED");
        assertThat(store.puts).isEmpty();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM music", Long.class))
                .isEqualTo(1L);
    }

    @Test
    void 설정한_거절_기간이_지나면_AI가_거절한_파일도_다시_올릴_수_있다() throws Exception {
        rejectByAi(upload(artist, validUpload(SONG)), 1);
        // 이 테스트의 거절 기간은 2일이다. 기본값 7일로 판정하면 아직 막힌다
        jdbcTemplate.update("UPDATE music SET deleted_at = now() - interval '2 days 1 minute'");

        assertThat(upload(artist, validUpload(SONG)).statusCode()).isEqualTo(201);
    }

    @Test
    void 원본을_바꾼_뒤_새_파일이_거절되면_그_파일만_막고_처음_파일은_받는다() throws Exception {
        byte[] replacement = lameMp3("mpeg1-mono-60s");
        HttpResponse<String> first = upload(artist, validUpload(SONG));
        replaceFailedOriginal(UUID.fromString(musicId(first)), replacement);
        rejectByAi(first, 2);

        HttpResponse<String> rejected = upload(artist, validUpload(replacement));
        HttpResponse<String> original = upload(artist, validUpload(SONG));

        assertThat(rejected.statusCode()).isEqualTo(409);
        assertThat(JSON.readTree(rejected.body()).path("code").asString()).isEqualTo("MUSIC_AUDIO_REJECTED");
        assertThat(original.statusCode()).isEqualTo(201);
    }

    @Test
    void 다른_아티스트는_AI가_거절한_파일도_올릴_수_있다() throws Exception {
        rejectByAi(upload(artist, validUpload(SONG)), 1);
        User other = newUser(UserRole.ARTIST, "upload-other@example.com");
        MusicFixtures.recordSandboxVerification(jdbcTemplate, uuidV7Generator, other.getId());

        assertThat(upload(other, validUpload(SONG)).statusCode()).isEqualTo(201);
    }

    @Test
    void 중단_기록도_남은_AI_거절_파일은_MUSIC_RIGHTS_SUSPENDED다() throws Exception {
        rejectByAi(upload(artist, validUpload(SONG)), 1);
        suspendedFiles.recorded.add(artist.getId() + ":" + sha256(SONG));

        HttpResponse<String> again = upload(artist, validUpload(SONG));

        assertThat(again.statusCode()).isEqualTo(409);
        assertThat(JSON.readTree(again.body()).path("code").asString()).isEqualTo("MUSIC_RIGHTS_SUSPENDED");
    }

    @Test
    void AI가_거절해_지운_곡은_곡_수에_세지_않는다() throws Exception {
        HttpResponse<String> first = upload(artist, validUpload(SONG));
        for (String name : List.of("mpeg1-mono-60s", "mpeg1-stereo-56s")) {
            assertThat(upload(artist, validUpload(lameMp3(name))).statusCode()).isEqualTo(201);
        }
        rejectByAi(first, 1);

        assertThat(upload(artist, validUpload(lameMp3("mpeg1-mono-56s"))).statusCode())
                .isEqualTo(201);
        assertThat(songCount()).isEqualTo(3L);
    }

    @Test
    void AI_거절_처리와_같은_파일의_업로드가_겹쳐도_둘_다_끝나고_새_곡은_생기지_않는다() throws Exception {
        UUID song = UUID.fromString(musicId(upload(artist, validUpload(SONG))));

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
                Connection other = MusicFixtures.holdSongLock(dataSource, artist.getId())) {
            Future<AiInputRejections.Outcome> rejection = executor.submit(() -> rejections.reject(song, 1));
            Future<HttpResponse<String>> again = executor.submit(() -> upload(artist, validUpload(SONG)));
            // 둘 다 잠금에서 기다리게 한 뒤 함께 풀어, 실제로 겹치게 한다
            MusicFixtures.awaitSongLockWaiters(jdbcTemplate, 2);
            other.rollback();

            assertThat(rejection.get(30, TimeUnit.SECONDS)).isEqualTo(AiInputRejections.Outcome.DELETED);
            // 업로드가 먼저면 살아 있는 곡을 돌려주고(201), 거절 처리가 먼저면 막는다(409)
            assertThat(again.get(30, TimeUnit.SECONDS).statusCode()).isIn(201, 409);
        }
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM music", Long.class))
                .isEqualTo(1L);
    }

    @Test
    void 올리는_사이에_같은_파일의_곡이_생기면_다시_판정해_그_곡을_201로_준다() throws Exception {
        HttpResponse<String> first = upload(artist, validUpload(SONG));
        jdbcTemplate.update("UPDATE music SET deleted_at = now(), deleted_reason = 'AI_INPUT_REJECTED'");
        store.reset();
        // 잠금을 거치지 않는 쓰기. 같은 파일 조회와 저장 사이에 곡을 되살린다. 다른 스레드라 업로드 트랜잭션에 섞이지 않는다
        store.beforePut = () -> CompletableFuture.runAsync(
                        () -> jdbcTemplate.update("UPDATE music SET deleted_at = NULL, deleted_reason = NULL"))
                .join();

        HttpResponse<String> response = upload(artist, validUpload(SONG));

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(JSON.readTree(response.body())).isEqualTo(JSON.readTree(first.body()));
        assertThat(store.puts).hasSize(1);
        assertThat(store.deletes).isEqualTo(store.puts);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM music", Long.class))
                .isEqualTo(1L);
    }

    @Test
    void 같은_아티스트의_업로드가_겹쳐도_곡은_셋을_넘지_않는다() throws Exception {
        assertThat(upload(artist, validUpload(SONG)).statusCode()).isEqualTo(201);
        assertThat(upload(artist, validUpload(lameMp3("mpeg1-mono-60s"))).statusCode())
                .isEqualTo(201);

        List<Integer> statuses = uploadTogether(lameMp3("mpeg1-stereo-56s"), lameMp3("mpeg1-mono-56s"));

        assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        assertThat(songCount()).isEqualTo(3L);
    }

    @Test
    void 같은_파일의_업로드가_겹치면_곡_하나를_둘_다_201로_받는다() throws Exception {
        List<Integer> statuses = uploadTogether(SONG, SONG);

        assertThat(statuses).containsExactly(201, 201);
        assertThat(songCount()).isEqualTo(1L);
        assertThat(store.puts).hasSize(1);
    }

    @Test
    void 삭제한_곡과_같은_파일은_새_곡으로_201이다() throws Exception {
        HttpResponse<String> first = upload(artist, validUpload(SONG));
        jdbcTemplate.update("UPDATE music SET deleted_at = now(), deleted_reason = 'AI_INPUT_REJECTED'");

        HttpResponse<String> again = upload(artist, validUpload(SONG));

        assertThat(again.statusCode()).isEqualTo(201);
        assertThat(musicId(again)).isNotEqualTo(musicId(first));
    }

    /** 412를 받은 키도 지우므로(ADR §6) 키는 요청과 파일마다 달라야 한다. */
    @Test
    void 객체_키는_한_요청의_파일마다_다르고_같은_내용의_두_요청에서도_다르다() throws Exception {
        MultipartFormPartsTomcatIntegrationTest.Body sameContent = uploadText("true")
                .file("file", "spring.mp3", "audio/mpeg", SONG)
                .file("licenseFiles", "a.pdf", "application/pdf", PDF)
                .file("licenseFiles", "b.pdf", "application/pdf", PDF);
        assertThat(upload(artist, sameContent).statusCode()).isEqualTo(201);
        jdbcTemplate.update("UPDATE music SET deleted_at = now(), deleted_reason = 'AI_INPUT_REJECTED'");

        assertThat(upload(artist, sameContent).statusCode()).isEqualTo(201);

        assertThat(store.puts).hasSize(6).doesNotHaveDuplicates();
    }

    /** 키마다 지우면 저장소 시간 상한이 키 수만큼 쌓여 앞단 nginx가 먼저 끊는다(ADR §5·§6). */
    @Test
    void 파일_여섯_개_중_마지막_저장이_실패하면_정리_삭제는_키_여섯_개를_담은_호출_한_번이다() throws Exception {
        MultipartFormPartsTomcatIntegrationTest.Body fiveLicenses =
                uploadText("true").file("file", "spring.mp3", "audio/mpeg", SONG);
        for (int license = 1; license <= 5; license++) {
            fiveLicenses.file("licenseFiles", license + ".pdf", "application/pdf", PDF);
        }
        store.beforePut = () -> {
            if (store.puts.size() == 5) {
                throw new IllegalStateException("마지막 저장 실패");
            }
        };

        HttpResponse<String> response = upload(artist, fiveLicenses);

        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(store.puts).hasSize(5);
        assertThat(store.deleteCalls)
                .singleElement()
                .satisfies(keys ->
                        assertThat(keys).hasSize(6).doesNotHaveDuplicates().containsAll(store.puts));
    }

    @Test
    void 다른_아티스트는_같은_파일을_올릴_수_있다() throws Exception {
        assertThat(upload(artist, validUpload(SONG)).statusCode()).isEqualTo(201);
        User other = newUser(UserRole.ARTIST, "upload-other@example.com");
        MusicFixtures.recordSandboxVerification(jdbcTemplate, uuidV7Generator, other.getId());

        assertThat(upload(other, validUpload(SONG)).statusCode()).isEqualTo(201);
        assertThat(songCount()).isEqualTo(2L);
    }

    @Test
    void 아티스트가_아닌_요청은_한도를_넘게_보내도_403이다() throws Exception {
        for (int attempt = 0; attempt < 11; attempt++) {
            assertThat(upload(partner, brokenUpload()).statusCode()).isEqualTo(403);
        }
    }

    @Test
    void 같은_아티스트의_앞_업로드가_잠금을_오래_잡으면_뒤_업로드는_저장_없이_503이다() throws Exception {
        CountDownLatch storing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        store.beforePut = () -> {
            if (first.getAndSet(false)) {
                storing.countDown();
                awaitRelease(release);
            }
        };
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<HttpResponse<String>> holding = executor.submit(() -> upload(artist, validUpload(SONG)));
            try {
                assertThat(storing.await(20, TimeUnit.SECONDS)).isTrue();

                HttpResponse<String> refused = upload(artist, validUpload(lameMp3("mpeg1-mono-60s")));

                assertThat(refused.statusCode()).isEqualTo(503);
                assertThat(JSON.readTree(refused.body()).path("code").asString())
                        .isEqualTo("MUSIC_UPLOAD_UNAVAILABLE");
                assertThat(store.puts).isEmpty();
            } finally {
                release.countDown();
            }
            assertThat(holding.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(201);
        }
        assertThat(songCount()).isEqualTo(1L);
    }

    private static void awaitRelease(CountDownLatch release) {
        try {
            if (!release.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("시험이 저장 중인 업로드를 풀어 주지 않았다");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("저장 중인 업로드의 대기가 끊겼다", e);
        }
    }

    private void rejectByAi(HttpResponse<String> uploaded, long audioRevision) {
        assertThat(rejections.reject(UUID.fromString(musicId(uploaded)), audioRevision))
                .isEqualTo(AiInputRejections.Outcome.DELETED);
    }

    /** 입력 거절이 아닌 이유로 처음 파일이 FAILED가 되고 원본을 바꾼 상태. 원본 교체(NSU-103)가 아직 없어 행을 직접 바꾼다. */
    private void replaceFailedOriginal(UUID musicId, byte[] replacement) throws NoSuchAlgorithmException {
        jdbcTemplate.update(
                "UPDATE music_audio_revisions SET processing_status = 'FAILED' WHERE music_id = ?", musicId);
        jdbcTemplate.update(
                "INSERT INTO music_audio_revisions (music_id, artist_id, audio_revision, object_key, audio_format,"
                        + " size_bytes, sha256, duration_micros, processing_status, created_at)"
                        + " VALUES (?, ?, 2, ?, 'MP3', 1, decode(?, 'hex'), 60000000, 'PROCESSING', now())",
                musicId,
                artist.getId(),
                ObjectKey.aiSample(UUID.randomUUID()).getValue(),
                sha256(replacement));
        jdbcTemplate.update("UPDATE music SET audio_revision = 2 WHERE id = ?", musicId);
    }

    private static String musicId(HttpResponse<String> response) {
        return JSON.readTree(response.body()).path("musicId").asString();
    }

    /** 두 업로드를 동시에 보낸다. 둘 다 저장까지 오면 함께 지나가게 해, 잠금이 없으면 겹침이 드러난다. */
    private List<Integer> uploadTogether(byte[] first, byte[] second) throws Exception {
        CyclicBarrier bothStoring = new CyclicBarrier(2);
        store.beforePut = () -> awaitBriefly(bothStoring);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<HttpResponse<String>> one = executor.submit(() -> upload(artist, validUpload(first)));
            Future<HttpResponse<String>> other = executor.submit(() -> upload(artist, validUpload(second)));
            return List.of(
                    one.get(30, TimeUnit.SECONDS).statusCode(),
                    other.get(30, TimeUnit.SECONDS).statusCode());
        }
    }

    /** 상대가 잠금에서 기다리면 1초 뒤에 지나간다. */
    private static void awaitBriefly(CyclicBarrier barrier) {
        try {
            barrier.await(1, TimeUnit.SECONDS);
        } catch (TimeoutException | BrokenBarrierException e) {
            // 상대가 저장까지 오지 못했다
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("저장 중인 업로드의 대기가 끊겼다", e);
        }
    }

    private long songCount() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM music WHERE deleted_at IS NULL", Long.class);
    }

    private static String sha256(byte[] content) throws NoSuchAlgorithmException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    }

    private void assertError(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo(code);
        assertThat(store.puts).isEmpty();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM music", Long.class))
                .isZero();
    }

    @Test
    void 등록부를_설정하지_않은_서버의_등록_정보_제출은_503이고_등록증을_올리지_않는다() throws Exception {
        User named = newUser(UserRole.ARTIST, "upload-registry-none@example.com");
        IdentityFixtures.recordMockVerification(jdbcTemplate, uuidV7Generator, named.getId(), "가상작곡가");
        String musicId = JSON.readTree(upload(named, validUpload(SONG)).body())
                .path("musicId")
                .asString();
        store.reset();

        HttpResponse<String> response = MusicRequests.submitRegistration(
                port, bearer(named), musicId, MusicRequests.registration("DEMO-C-2026-000001", PDF));

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo("COPYRIGHT_REGISTRY_UNAVAILABLE");
        assertThat(store.puts).isEmpty();
    }

    @Test
    void 잠금_뒤_문장이_문장_상한에_걸리면_500이고_곡과_올린_원본이_남지_않는다() throws Exception {
        // 여러 보유자를 차례로 기다려 나는 57014(ADR music_upload/07 §5)를 곡 INSERT에서 바로 낸다
        jdbcTemplate.execute("CREATE FUNCTION nsu209_cancel_insert() RETURNS trigger LANGUAGE plpgsql AS "
                + "$$ BEGIN RAISE EXCEPTION 'canceled' USING ERRCODE = '57014'; END $$");
        jdbcTemplate.execute("CREATE TRIGGER nsu209_cancel_insert BEFORE INSERT ON music"
                + " FOR EACH ROW EXECUTE FUNCTION nsu209_cancel_insert()");
        try {
            HttpResponse<String> response = upload(artist, validUpload(SONG));

            assertThat(response.statusCode()).isEqualTo(500);
            assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo("INTERNAL_SERVER_ERROR");
        } finally {
            jdbcTemplate.execute("DROP FUNCTION nsu209_cancel_insert() CASCADE");
        }

        assertThat(songCount()).isZero();
        assertThat(store.puts).hasSize(1);
        assertThat(store.deletes).containsExactlyElementsOf(store.puts);
    }

    private HttpResponse<String> upload(User caller, MultipartFormPartsTomcatIntegrationTest.Body body)
            throws IOException, InterruptedException {
        return MusicRequests.upload(port, bearer(caller), body);
    }
}

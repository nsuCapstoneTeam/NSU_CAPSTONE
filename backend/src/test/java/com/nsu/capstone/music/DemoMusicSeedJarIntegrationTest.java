package com.nsu.capstone.music;

import static com.nsu.capstone.music.MusicFixtures.lameMp3;
import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.redis.autoconfigure.DataRedisConnectionDetails;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.localstack.LocalStackContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

/** 같은 빌드의 시드 jar로 시연 시드 곡을 만든다(ADR music_upload/04 §9). 저장소는 LocalStack이다. */
@Testcontainers
class DemoMusicSeedJarIntegrationTest extends EventIntegrationTestBase {

    private static final String BUCKET = "nsu89-seed";

    // 2026-03부터 최신 이미지는 인증 토큰을 요구한다. 토큰 없이 도는 마지막 4.x 고정 버전을 쓴다
    @Container
    static final LocalStackContainer LOCALSTACK =
            new LocalStackContainer(DockerImageName.parse("localstack/localstack:4.12.0")).withServices("s3");

    private static S3Client s3;

    @TempDir
    private Path directory;

    @Autowired
    private JdbcConnectionDetails database;

    @Autowired
    private DataRedisConnectionDetails redis;

    private User artist;

    @BeforeAll
    static void createBucket() {
        s3 = S3Client.builder()
                .endpointOverride(LOCALSTACK.getEndpoint())
                .region(Region.of(LOCALSTACK.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(LOCALSTACK.getAccessKey(), LOCALSTACK.getSecretKey())))
                .forcePathStyle(true)
                .build();
        s3.createBucket(bucket -> bucket.bucket(BUCKET));
    }

    @AfterAll
    static void closeClient() {
        s3.close();
    }

    @BeforeEach
    void seededArtist() {
        artist = newUser(UserRole.ARTIST, "seed-artist@example.com");
    }

    @AfterEach
    void deleteRows() {
        jdbcTemplate.update("DELETE FROM music_audio_revisions");
        jdbcTemplate.update("DELETE FROM music");
    }

    @Test
    void 시드_jar는_신고가_없는_DEMO_SEED_곡과_원본_객체를_만든다() throws Exception {
        byte[] audio = lameMp3("mpeg1-stereo-60s");

        SeedRun run = runSeed(artist.getEmail(), "시연용 곡", audioFile(audio));

        assertThat(run.exitCode()).as(run.output()).isZero();
        assertThat(run.output()).contains("HTTP 포트를 열지 않았다");
        UUID created =
                jdbcTemplate.queryForObject("SELECT id FROM music WHERE artist_id = ?", UUID.class, artist.getId());
        assertThat(run.musicIdLines()).containsExactly("musicId=" + created);
        Map<String, Object> song = jdbcTemplate.queryForMap("SELECT * FROM music WHERE artist_id = ?", artist.getId());
        assertThat(song)
                .containsEntry("title", "시연용 곡")
                .containsEntry("rights_basis", "DEMO_SEED")
                .containsEntry("is_cover", null)
                .containsEntry("is_own_composition", null)
                .containsEntry("has_third_party_rights", null)
                .containsEntry("is_collectively_managed", null)
                .containsEntry("rights_warranty_version", null)
                .containsEntry("rights_warranted_at", null)
                .containsEntry("registration_number", null)
                .containsEntry("audio_revision", 1L);
        byte[] sha256 = MessageDigest.getInstance("SHA-256").digest(audio);
        assertThat((byte[]) song.get("upload_sha256")).isEqualTo(sha256);
        Map<String, Object> revision =
                jdbcTemplate.queryForMap("SELECT * FROM music_audio_revisions WHERE music_id = ?", song.get("id"));
        assertThat(revision)
                .containsEntry("audio_revision", 1L)
                .containsEntry("audio_format", "MP3")
                .containsEntry("size_bytes", (long) audio.length)
                .containsEntry("processing_status", "PROCESSING");
        assertThat((byte[]) revision.get("sha256")).isEqualTo(sha256);
        assertThat((long) revision.get("duration_micros")).isBetween(56_000_000L, 60_000_000L);
        String key = (String) revision.get("object_key");
        assertThat(key).startsWith("private/ai-samples/");
        assertThat(s3.getObjectAsBytes(get -> get.bucket(BUCKET).key(key)).asByteArray())
                .isEqualTo(audio);
    }

    @Test
    void 같은_아티스트의_곡이_이미_같은_파일이면_만들지_않고_실패한다() throws Exception {
        Path audio = audioFile(lameMp3("mpeg1-stereo-60s"));
        assertThat(runSeed(artist.getEmail(), "시연용 곡", audio).exitCode()).isZero();
        int objects = objectCount();

        SeedRun again = runSeed(artist.getEmail(), "시연용 곡", audio);

        assertThat(again.exitCode()).as(again.output()).isEqualTo(3);
        assertThat(again.output()).contains("MUSIC_ALREADY_UPLOADED");
        assertThat(again.musicIdLines()).isEmpty();
        assertThat(songCount()).isOne();
        assertThat(objectCount()).isEqualTo(objects);
    }

    private int songCount() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM music WHERE artist_id = ?", Integer.class, artist.getId());
    }

    private static int objectCount() {
        return s3.listObjectsV2(list -> list.bucket(BUCKET)).keyCount();
    }

    private Path audioFile(byte[] content) throws IOException {
        return Files.write(directory.resolve("seed.mp3"), content);
    }

    /** 표준입력에 이메일, 곡 제목, MP3 경로 세 줄을 쓰고 시드 jar의 {@code DemoMusicSeed}를 실행한다. */
    private SeedRun runSeed(String email, String title, Path audio) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Dloader.main=com.nsu.capstone.music.DemoMusicSeed",
                "-cp",
                System.getProperty("seed.jar.path"),
                "org.springframework.boot.loader.launch.PropertiesLauncher");
        builder.environment().putAll(environment());
        Path errors = directory.resolve("stderr.log");
        builder.redirectError(errors.toFile());
        Process process = builder.start();
        try {
            CompletableFuture<byte[]> output = CompletableFuture.supplyAsync(() -> readAll(process));
            try (OutputStream input = process.getOutputStream()) {
                input.write((email + "\n" + title + "\n" + audio + "\n").getBytes(StandardCharsets.UTF_8));
            }
            assertThat(process.waitFor(120, TimeUnit.SECONDS)).as("시드가 끝나지 않았다").isTrue();
            return new SeedRun(
                    process.exitValue(), new String(output.join(), StandardCharsets.UTF_8), Files.readString(errors));
        } finally {
            process.destroyForcibly();
        }
    }

    private Map<String, String> environment() {
        Base64.Encoder base64 = Base64.getEncoder();
        return Map.ofEntries(
                Map.entry("SPRING_DATASOURCE_URL", database.getJdbcUrl()),
                Map.entry("SPRING_DATASOURCE_USERNAME", database.getUsername()),
                Map.entry("SPRING_DATASOURCE_PASSWORD", database.getPassword()),
                Map.entry("SPRING_DATA_REDIS_HOST", redis.getStandalone().getHost()),
                Map.entry(
                        "SPRING_DATA_REDIS_PORT",
                        String.valueOf(redis.getStandalone().getPort())),
                Map.entry("APP_ENVIRONMENT", "DEMO"),
                Map.entry("SIGNUP_VERIFICATION_HMAC_SECRET", "test-only-signup-verification-hmac-secret"),
                Map.entry("SIGNUP_REQUIRED_TERMS", "service:v1,privacy:v1,demo-notice:v1,overseas-transfer:v1"),
                Map.entry(
                        "JWT_ACCESS_TOKEN_SECRET",
                        base64.encodeToString(
                                "test-only-jwt-secret-at-least-32-bytes".getBytes(StandardCharsets.UTF_8))),
                Map.entry("IDENTITY_VERIFICATION_PROVIDER", "PORTONE_TEST"),
                Map.entry("IDENTITY_NAME_ENCRYPTION_KEY", base64.encodeToString(new byte[32])),
                Map.entry("PORTONE_API_SECRET", "test-only-portone-api-secret"),
                Map.entry("PORTONE_STORE_ID", "test-store-id"),
                Map.entry("PORTONE_CHANNEL_KEY", "test-channel-key"),
                Map.entry("PORTONE_TEST_CHANNEL_PG_PROVIDER", "kcp"),
                Map.entry("PORTONE_TEST_CHANNEL_PG_MERCHANT_ID", "AO6R1"),
                // 시드도 서버와 같은 설정으로 뜬다. AI 서버는 부르지 않는다
                Map.entry("RECOMMENDATION_AI_BASE_URL", "http://127.0.0.1:1"),
                Map.entry("MUSIC_STORAGE_ENABLED", "true"),
                Map.entry("MUSIC_STORAGE_BUCKET", BUCKET),
                Map.entry("MUSIC_STORAGE_REGION", LOCALSTACK.getRegion()),
                Map.entry("MUSIC_STORAGE_ENDPOINT", LOCALSTACK.getEndpoint().toString()),
                Map.entry("AWS_ACCESS_KEY_ID", LOCALSTACK.getAccessKey()),
                Map.entry("AWS_SECRET_ACCESS_KEY", LOCALSTACK.getSecretKey()));
    }

    private static byte[] readAll(Process process) {
        try {
            return process.getInputStream().readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private record SeedRun(int exitCode, String stdout, String stderr) {

        String output() {
            return stdout + stderr;
        }

        /** 시연 준비 스크립트가 `grep '^musicId='`로 고르는 줄 */
        List<String> musicIdLines() {
            return stdout.lines().filter(line -> line.startsWith("musicId=")).toList();
        }
    }
}

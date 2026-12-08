package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.testcontainers.localstack.LocalStackContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/** 원본 음원의 재생 주소 서명(ADR recommendation_generation/03 D3·D4, 테스트 S3·S4). 실제 S3는 runbook S15의 켜기 전 확인이 본다. */
class AudioUrlsIntegrationTest extends EventIntegrationTestBase {

    private static final String BUCKET = "nsu87-private";

    private static final Instant NOW = Instant.parse("2026-12-07T01:00:00.123456Z");

    // 2026-03부터 최신 이미지는 인증 토큰을 요구한다. 토큰 없이 도는 마지막 4.x 고정 버전을 쓴다
    private static final LocalStackContainer LOCALSTACK =
            new LocalStackContainer(DockerImageName.parse("localstack/localstack:4.12.0")).withServices("s3");

    private static S3Client s3;

    private static S3Presigner presigner;

    @Autowired
    MusicTable table;

    @Autowired
    MusicProperties properties;

    @Autowired
    ApplicationContext context;

    @BeforeAll
    static void startLocalStack() {
        LOCALSTACK.start();
        // 운영 설정은 기본 자격 증명 공급자를 쓴다. LocalStack은 어떤 키든 받는다
        System.setProperty("aws.accessKeyId", LOCALSTACK.getAccessKey());
        System.setProperty("aws.secretAccessKey", LOCALSTACK.getSecretKey());
        StaticCredentialsProvider credentials = StaticCredentialsProvider.create(
                AwsBasicCredentials.create(LOCALSTACK.getAccessKey(), LOCALSTACK.getSecretKey()));
        s3 = S3Client.builder()
                .endpointOverride(LOCALSTACK.getEndpoint())
                .region(Region.of(LOCALSTACK.getRegion()))
                .credentialsProvider(credentials)
                .forcePathStyle(true)
                .build();
        s3.createBucket(bucket -> bucket.bucket(BUCKET));
        presigner = S3Presigner.builder()
                .endpointOverride(LOCALSTACK.getEndpoint())
                .region(Region.of(LOCALSTACK.getRegion()))
                .credentialsProvider(credentials)
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(true)
                        .checksumValidationEnabled(false)
                        .build())
                .build();
    }

    @AfterAll
    static void stopLocalStack() {
        presigner.close();
        s3.close();
        LOCALSTACK.stop();
        System.clearProperty("aws.accessKeyId");
        System.clearProperty("aws.secretAccessKey");
    }

    @Test
    void 서명한_주소로_GET하면_올린_바이트를_받고_만료는_설정값만큼_뒤다() throws Exception {
        byte[] original = "original-audio-bytes".getBytes(StandardCharsets.UTF_8);
        UUID musicId = songWithOriginal(original);

        SignedAudioUrl signed = audioUrls(Duration.ofMinutes(10)).sign(musicId, 1);

        HttpResponse<byte[]> response = HttpClient.newHttpClient()
                .send(
                        HttpRequest.newBuilder(URI.create(signed.url())).GET().build(),
                        HttpResponse.BodyHandlers.ofByteArray());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(original);
        assertThat(URI.create(signed.url()).getPath()).startsWith("/" + BUCKET + "/private/ai-samples/");
        assertThat(URI.create(signed.url()).getQuery()).contains("X-Amz-Expires=600");
        assertThat(signed.issuedAt()).isEqualTo(Instant.parse("2026-12-07T01:00:00Z"));
        assertThat(signed.expiresAt()).isEqualTo(Instant.parse("2026-12-07T01:10:00Z"));
    }

    @Test
    void 없는_revision으로_서명하면_MUSIC_NOT_FOUND다() {
        UUID musicId = songWithOriginal("original".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> audioUrls(Duration.ofMinutes(10)).sign(musicId, 2))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MUSIC_NOT_FOUND));
    }

    @Test
    void 재생_스위치가_꺼져_있으면_저장소를_건드리지_않고_PLAYBACK_UNAVAILABLE이다() {
        AudioUrls off = new AudioUrls(
                new MusicProperties.Playback(false, Duration.ofMinutes(10)),
                null,
                BUCKET,
                table,
                Clock.fixed(NOW, ZoneOffset.UTC));

        assertThatThrownBy(() -> off.sign(UUID.randomUUID(), 1))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PLAYBACK_UNAVAILABLE));
    }

    @Test
    void 주소에_응답_Cache_Control_no_store를_서명한다() {
        UUID musicId = songWithOriginal("original".getBytes(StandardCharsets.UTF_8));

        SignedAudioUrl signed = audioUrls(Duration.ofMinutes(10)).sign(musicId, 1);

        assertThat(URI.create(signed.url()).getQuery()).contains("response-cache-control=no-store");
    }

    @Test
    void 서명이_실패하면_PLAYBACK_UNAVAILABLE이고_주소_없는_ERROR_로그_한_줄을_남긴다() {
        UUID musicId = songWithOriginal("original".getBytes(StandardCharsets.UTF_8));
        S3Presigner withoutCredentials = S3Presigner.builder()
                .region(Region.of(LOCALSTACK.getRegion()))
                .endpointOverride(LOCALSTACK.getEndpoint())
                .credentialsProvider(() -> {
                    throw SdkClientException.create("자격 증명을 찾지 못했다");
                })
                .build();
        AudioUrls broken = new AudioUrls(
                new MusicProperties.Playback(true, Duration.ofMinutes(10)),
                withoutCredentials,
                BUCKET,
                table,
                Clock.fixed(NOW, ZoneOffset.UTC));
        Logger logger = (Logger) LoggerFactory.getLogger(AudioUrls.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            assertThatThrownBy(() -> broken.sign(musicId, 1))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PLAYBACK_UNAVAILABLE));
        } finally {
            logger.detachAppender(logs);
            withoutCredentials.close();
        }

        assertThat(logs.list).hasSize(1);
        assertThat(logs.list.get(0).getLevel()).isEqualTo(Level.ERROR);
        assertThat(logs.list.get(0).getFormattedMessage()).doesNotContain("X-Amz-Signature");
    }

    /** 운영 설정(MusicConfig)이 만든 AudioUrls가 저장소 주소·region·path-style로 실제 서명한다. 서명기는 빈이 아니라 AudioUrls 안에 있다. */
    @Test
    void 설정이_만든_AudioUrls는_저장소_주소로_서명하고_서명기는_빈이_아니다() throws Exception {
        byte[] original = "wired-bytes".getBytes(StandardCharsets.UTF_8);
        UUID musicId = songWithOriginal(original);
        MusicProperties base = properties;
        MusicProperties on = new MusicProperties(
                new MusicProperties.Storage(
                        true,
                        BUCKET,
                        LOCALSTACK.getRegion(),
                        LOCALSTACK.getEndpoint().toString(),
                        Duration.ofSeconds(5),
                        Duration.ofSeconds(15)),
                base.rightsWarranty(),
                base.rejectsCollectivelyManaged(),
                base.license(),
                base.audio(),
                base.transactionTimeout(),
                base.writeWait(),
                base.parseSlots(),
                base.parseSlotWait(),
                base.writePermits(),
                base.registry(),
                base.aiRejection(),
                new MusicProperties.Playback(true, Duration.ofMinutes(10)));

        AudioUrls wired = new MusicConfig().audioUrls(on, table, Clock.fixed(NOW, ZoneOffset.UTC));
        SignedAudioUrl signed = wired.sign(musicId, 1);

        HttpResponse<byte[]> response = HttpClient.newHttpClient()
                .send(
                        HttpRequest.newBuilder(URI.create(signed.url())).GET().build(),
                        HttpResponse.BodyHandlers.ofByteArray());
        assertThat(response.body()).isEqualTo(original);
        assertThat(context.getBeanNamesForType(S3Presigner.class)).isEmpty();
    }

    private AudioUrls audioUrls(Duration ttl) {
        return new AudioUrls(
                new MusicProperties.Playback(true, ttl), presigner, BUCKET, table, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    /** ACTIVE revision 1의 원본을 저장소에 올려 둔 곡 하나 */
    private UUID songWithOriginal(byte[] original) {
        User artist = newUser(UserRole.ARTIST, "artist-" + UUID.randomUUID() + "@example.com");
        UUID musicId = uuidV7Generator.generate();
        String key = "private/ai-samples/" + UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO music
                    (id, artist_id, title, is_cover, is_own_composition, has_third_party_rights,
                     is_collectively_managed, rights_basis, rights_warranty_version, rights_warranted_at,
                     upload_sha256, audio_revision, created_at)
                VALUES (?, ?, '곡', FALSE, TRUE, FALSE, FALSE, 'DECLARED', 'v1', now(),
                        sha256(convert_to(CAST(? AS text), 'UTF8')), 1, now())
                """, musicId, artist.getId(), musicId);
        jdbcTemplate.update("""
                INSERT INTO music_audio_revisions
                    (music_id, artist_id, audio_revision, object_key, audio_format, size_bytes, sha256,
                     duration_micros, processing_status, created_at)
                SELECT id, artist_id, 1, ?, 'MP3', ?, upload_sha256, 1, 'ACTIVE', now()
                FROM music WHERE id = ?
                """, key, original.length, musicId);
        s3.putObject(request -> request.bucket(BUCKET).key(key), RequestBody.fromBytes(original));
        return musicId;
    }
}

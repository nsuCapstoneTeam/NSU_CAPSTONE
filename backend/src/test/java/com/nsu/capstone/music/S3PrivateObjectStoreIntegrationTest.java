package com.nsu.capstone.music;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.io.ByteArrayInputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.localstack.LocalStackContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.SdkResponse;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.interceptor.Context;
import software.amazon.awssdk.core.interceptor.ExecutionAttributes;
import software.amazon.awssdk.core.interceptor.ExecutionInterceptor;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.model.BucketVersioningStatus;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectsResponse;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Error;
import software.amazon.awssdk.services.s3.model.S3Object;

/** S3 키와 조건부 저장은 LocalStack으로 확인한다(ADR music_upload/04 §6, §13). */
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class S3PrivateObjectStoreIntegrationTest {

    private static final String BUCKET = "nsu89-private";

    // 2026-03부터 최신 이미지는 인증 토큰을 요구한다. 토큰 없이 도는 마지막 4.x 고정 버전을 쓴다
    @Container
    static final LocalStackContainer LOCALSTACK =
            new LocalStackContainer(DockerImageName.parse("localstack/localstack:4.12.0")).withServices("s3");

    private static S3Client s3;

    private static S3PrivateObjectStore store;

    @BeforeAll
    static void createBucket() {
        s3 = localStackClient().build();
        s3.createBucket(bucket -> bucket.bucket(BUCKET));
        store = new S3PrivateObjectStore(s3, BUCKET, Duration.ofSeconds(30));
    }

    @AfterAll
    static void closeClient() {
        s3.close();
    }

    @Test
    void 버전_관리를_켠_버킷으로_저장소를_켜면_뜨지_않는다() {
        String bucket = bucketWithVersioning(BucketVersioningStatus.ENABLED);

        storageOn(bucket)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("버전 관리")
                        .hasMessageContaining("Enabled"));
    }

    @Test
    void 버킷의_버전_관리_상태를_확인하지_못하면_뜨지_않는다() {
        String missing = "nsu89-" + UUID.randomUUID();

        storageOn(missing)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("버전 관리 상태를 확인하지 못했다"));
    }

    @Test
    void 버전_관리를_멈춘_버킷으로_저장소를_켜면_뜨지_않는다() {
        String bucket = bucketWithVersioning(BucketVersioningStatus.SUSPENDED);

        storageOn(bucket)
                .run(context -> assertThat(context).hasFailed().getFailure().hasMessageContaining("Suspended"));
    }

    @Test
    void 버전_관리를_켠_적이_없는_버킷이면_뜬다() {
        storageOn(BUCKET).run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void 새_키에_내용과_Content_Type으로_저장한다() {
        byte[] content = "original".getBytes(UTF_8);
        ObjectKey key = ObjectKey.aiSample(UUID.randomUUID());

        boolean created = store.put(key, file(content), "audio/mpeg");

        assertThat(created).isTrue();
        ResponseBytes<GetObjectResponse> stored = read(key);
        assertThat(stored.asByteArray()).isEqualTo(content);
        assertThat(stored.response().contentType()).isEqualTo("audio/mpeg");
    }

    /** 브라우저의 audio 요소는 Range 요청을 보내므로 200과 206 모두 캐시에 남지 않아야 한다(ADR recommendation_generation/03 D11). */
    @Test
    void 저장한_원본은_전체_읽기와_Range_읽기_응답이_모두_no_store다() {
        ObjectKey key = ObjectKey.aiSample(UUID.randomUUID());
        store.put(key, file("original-audio-bytes".getBytes(UTF_8)), "audio/mpeg");

        GetObjectResponse whole = read(key).response();
        ResponseBytes<GetObjectResponse> ranged = s3.getObjectAsBytes(
                request -> request.bucket(BUCKET).key(key.getValue()).range("bytes=0-3"));

        assertThat(whole.sdkHttpResponse().statusCode()).isEqualTo(200);
        assertThat(whole.cacheControl()).isEqualTo("no-store");
        assertThat(ranged.response().sdkHttpResponse().statusCode()).isEqualTo(206);
        assertThat(ranged.response().cacheControl()).isEqualTo("no-store");
    }

    @Test
    void 같은_키가_이미_있으면_덮어쓰지_않고_false다() {
        ObjectKey key = ObjectKey.rightsEvidence(UUID.randomUUID());
        store.put(key, file("first".getBytes(UTF_8)), "application/pdf");

        boolean created = store.put(key, file("second".getBytes(UTF_8)), "application/pdf");

        assertThat(created).isFalse();
        assertThat(read(key).asByteArray()).isEqualTo("first".getBytes(UTF_8));
    }

    @Test
    void 지우면_객체가_없어지고_없는_키를_지워도_성공이다() {
        ObjectKey key = ObjectKey.aiSample(UUID.randomUUID());
        store.put(key, file("original".getBytes(UTF_8)), "audio/mpeg");

        store.delete(List.of(key));
        store.delete(List.of(ObjectKey.aiSample(UUID.randomUUID())));

        assertThat(exists(key)).isFalse();
    }

    @Test
    void 여러_키를_한_번에_지우면_모두_없어지고_없는_키가_섞여도_성공이다() {
        ObjectKey audio = ObjectKey.aiSample(UUID.randomUUID());
        ObjectKey evidence = ObjectKey.rightsEvidence(UUID.randomUUID());
        store.put(audio, file("original".getBytes(UTF_8)), "audio/mpeg");
        store.put(evidence, file("license".getBytes(UTF_8)), "application/pdf");

        store.delete(List.of(audio, ObjectKey.rightsEvidence(UUID.randomUUID()), evidence));

        assertThat(exists(audio)).isFalse();
        assertThat(exists(evidence)).isFalse();
    }

    @Test
    void 지울_키가_없으면_S3를_부르지_않는다() {
        S3PrivateObjectStore missingBucket =
                new S3PrivateObjectStore(s3, "nsu89-" + UUID.randomUUID(), Duration.ofSeconds(30));

        assertThatCode(() -> missingBucket.delete(List.of())).doesNotThrowAnyException();
    }

    @Test
    void 저장한_원본을_기록된_크기만큼_읽는다() {
        byte[] content = "original".getBytes(UTF_8);
        ObjectKey key = ObjectKey.aiSample(UUID.randomUUID());
        store.put(key, file(content), "audio/mpeg");

        assertThat(store.read(key, content.length))
                .isInstanceOfSatisfying(
                        SourceRead.Bytes.class,
                        read -> assertThat(read.content()).isEqualTo(content));
    }

    @Test
    void 기록된_크기보다_큰_원본은_Oversized다() {
        ObjectKey key = ObjectKey.aiSample(UUID.randomUUID());
        store.put(key, file("original".getBytes(UTF_8)), "audio/mpeg");

        assertThat(store.read(key, "original".length() - 1)).isEqualTo(new SourceRead.Oversized());
    }

    @Test
    void 없는_키는_Unavailable이다() {
        assertThat(store.read(ObjectKey.aiSample(UUID.randomUUID()), 1))
                .isEqualTo(new SourceRead.Unavailable("NoSuchKey"));
    }

    /** S3의 DeleteObjects는 한 요청에 키를 1,000개까지 받는다. */
    @Test
    void 키가_1001개면_1000개와_1개로_나눠_모두_지운다() {
        String bucket = newBucket();
        List<ObjectKey> keys = putObjects(bucket, 1001);
        List<Integer> requestSizes = new ArrayList<>();

        try (S3Client recording = clientBeforeDelete(
                request -> requestSizes.add(request.delete().objects().size()))) {
            new S3PrivateObjectStore(recording, bucket, Duration.ofSeconds(30)).delete(keys);
        }

        assertThat(requestSizes).containsExactly(1000, 1);
        assertThat(s3.listObjectsV2(request -> request.bucket(bucket)).contents())
                .isEmpty();
    }

    /** 커밋 뒤 삭제라, 한 묶음이 실패해도 남는 객체를 줄인다. */
    @Test
    void 한_묶음이_실패해도_던지지_않고_나머지_묶음을_지우며_실패한_묶음의_키만_WARN에_남긴다(CapturedOutput output) {
        String bucket = newBucket();
        List<ObjectKey> keys = putObjects(bucket, 1001);

        try (S3Client failing = clientBeforeDelete(request -> {
            if (request.delete().objects().size() == 1000) {
                throw SdkClientException.create("첫 묶음 실패");
            }
        })) {
            assertThatCode(() -> new S3PrivateObjectStore(failing, bucket, Duration.ofSeconds(30)).delete(keys))
                    .doesNotThrowAnyException();
        }

        String lastKey = keys.getLast().getValue();
        assertThat(s3.listObjectsV2(request -> request.bucket(bucket).prefix(lastKey))
                        .contents())
                .isEmpty();
        // Spring 없이 도는 테스트라 로그 형식이 실행 순서에 따라 달라, 문구로 고른다
        List<String> leftovers = output.getAll()
                .lines()
                .filter(line -> line.contains("객체를 지우지 못해 정리 작업에 맡긴다"))
                .toList();
        assertThat(leftovers).hasSize(1000).allMatch(line -> line.contains("WARN"));
        assertThat(leftovers)
                .filteredOn(line -> line.contains(keys.getFirst().getValue()))
                .hasSize(1);
        assertThat(leftovers).noneMatch(line -> line.contains(lastKey));
        // JSON 로그는 예외 메시지를 빼므로 타입으로 본다
        assertThat(output.getAll()).contains("software.amazon.awssdk.core.exception.SdkClientException");
    }

    /** 정리 작업은 돌려받은 키로만 곡의 정리를 표시한다(ADR music_upload/09 §5). */
    @Test
    void 삭제가_확인된_키만_돌려주고_실패한_묶음과_저장소가_거절한_키는_뺀다() {
        String bucket = newBucket();
        List<ObjectKey> keys = new ArrayList<>(putObjects(bucket, 1002));
        ObjectKey missing = ObjectKey.aiSample(UUID.randomUUID());
        keys.add(missing);
        ObjectKey refused = keys.get(1001);

        Set<ObjectKey> confirmed;
        try (S3Client failing = localStackClient()
                .overrideConfiguration(config -> config.addExecutionInterceptor(new ExecutionInterceptor() {
                    @Override
                    public void beforeExecution(Context.BeforeExecution context, ExecutionAttributes attributes) {
                        if (context.request() instanceof DeleteObjectsRequest request
                                && request.delete().objects().size() == 1000) {
                            throw SdkClientException.create("첫 묶음 실패");
                        }
                    }

                    @Override
                    public SdkResponse modifyResponse(Context.ModifyResponse context, ExecutionAttributes attributes) {
                        if (context.response() instanceof DeleteObjectsResponse response) {
                            return response.toBuilder()
                                    .errors(S3Error.builder()
                                            .key(refused.getValue())
                                            .code("AccessDenied")
                                            .build())
                                    .build();
                        }
                        return context.response();
                    }
                }))
                .build()) {
            confirmed = new S3PrivateObjectStore(failing, bucket, Duration.ofSeconds(30)).delete(keys);
        }

        assertThat(confirmed).containsExactlyInAnyOrder(keys.get(1000), missing);
    }

    /** 키마다 예외를 붙이면 1,000개 묶음 하나가 같은 스택을 1,000번 남긴다. */
    @Test
    void 실패한_묶음의_예외는_묶음당_WARN_한_번에만_붙고_키마다_남기는_WARN에는_없다() {
        List<ObjectKey> keys = Stream.generate(() -> ObjectKey.aiSample(UUID.randomUUID()))
                .limit(1001)
                .toList();
        Logger logger = (Logger) LoggerFactory.getLogger(S3PrivateObjectStore.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        try (S3Client failing = clientBeforeDelete(request -> {
            throw SdkClientException.create("묶음 실패");
        })) {
            new S3PrivateObjectStore(failing, BUCKET, Duration.ofSeconds(30)).delete(keys);
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list).allMatch(event -> event.getLevel() == Level.WARN);
        assertThat(appender.list)
                .filteredOn(event -> event.getThrowableProxy() != null)
                .extracting(ILoggingEvent::getFormattedMessage)
                .containsExactly("S3 객체 삭제 요청이 실패했다. 키 1000개", "S3 객체 삭제 요청이 실패했다. 키 1개");
        assertThat(appender.list)
                .filteredOn(event -> event.getThrowableProxy() == null)
                .extracting(ILoggingEvent::getFormattedMessage)
                .containsExactlyElementsOf(keys.stream()
                        .map(key -> "객체를 지우지 못해 정리 작업에 맡긴다: " + key.getValue())
                        .toList());
    }

    /** DeleteObjects를 보내기 직전에 hook을 부르는 클라이언트 */
    private static S3Client clientBeforeDelete(Consumer<DeleteObjectsRequest> hook) {
        return localStackClient()
                .overrideConfiguration(config -> config.addExecutionInterceptor(new ExecutionInterceptor() {
                    @Override
                    public void beforeExecution(Context.BeforeExecution context, ExecutionAttributes attributes) {
                        if (context.request() instanceof DeleteObjectsRequest request) {
                            hook.accept(request);
                        }
                    }
                }))
                .build();
    }

    private static S3ClientBuilder localStackClient() {
        return S3Client.builder()
                .endpointOverride(LOCALSTACK.getEndpoint())
                .region(Region.of(LOCALSTACK.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(LOCALSTACK.getAccessKey(), LOCALSTACK.getSecretKey())))
                .forcePathStyle(true);
    }

    private static String newBucket() {
        String bucket = "nsu205-" + UUID.randomUUID();
        s3.createBucket(request -> request.bucket(bucket));
        return bucket;
    }

    private static List<ObjectKey> putObjects(String bucket, int count) {
        S3PrivateObjectStore target = new S3PrivateObjectStore(s3, bucket, Duration.ofSeconds(30));
        List<ObjectKey> keys = Stream.generate(() -> ObjectKey.aiSample(UUID.randomUUID()))
                .limit(count)
                .toList();
        keys.parallelStream().forEach(key -> target.put(key, file("x".getBytes(UTF_8)), "audio/mpeg"));
        return keys;
    }

    private static String bucketWithVersioning(BucketVersioningStatus status) {
        String bucket = "nsu89-" + UUID.randomUUID();
        s3.createBucket(request -> request.bucket(bucket));
        s3.putBucketVersioning(
                request -> request.bucket(bucket).versioningConfiguration(versioning -> versioning.status(status)));
        return bucket;
    }

    /** LocalStack의 이 버킷에 저장하도록 켠 곡 모듈 */
    private static ApplicationContextRunner storageOn(String bucket) {
        return MusicConfigTest.moduleRunner(10)
                .withPropertyValues(
                        "music.storage.enabled=true",
                        "music.storage.bucket=" + bucket,
                        "music.storage.region=" + LOCALSTACK.getRegion(),
                        "music.storage.endpoint=" + LOCALSTACK.getEndpoint())
                .withSystemProperties(
                        "aws.accessKeyId=" + LOCALSTACK.getAccessKey(),
                        "aws.secretAccessKey=" + LOCALSTACK.getSecretKey());
    }

    private static ResponseBytes<GetObjectResponse> read(ObjectKey key) {
        return s3.getObjectAsBytes(request -> request.bucket(BUCKET).key(key.getValue()));
    }

    private static boolean exists(ObjectKey key) {
        return s3.listObjectsV2(request -> request.bucket(BUCKET)).contents().stream()
                .map(S3Object::key)
                .anyMatch(key.getValue()::equals);
    }

    private static IncomingFile file(byte[] content) {
        return new IncomingFile(content.length, () -> new ByteArrayInputStream(content));
    }
}

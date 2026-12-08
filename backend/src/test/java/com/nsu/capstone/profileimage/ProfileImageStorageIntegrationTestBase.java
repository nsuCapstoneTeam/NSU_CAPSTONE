package com.nsu.capstone.profileimage;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.localstack.LocalStackContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Object;

/** 저장소를 LocalStack으로 켠 설정. 컨테이너는 이 클래스를 쓰는 테스트가 함께 쓴다(JVM이 끝날 때 Ryuk이 지운다). */
public abstract class ProfileImageStorageIntegrationTestBase extends ProfileImageIntegrationTestBase {

    protected static final String BUCKET = "profile-image-test";

    // 2026-03부터 최신 이미지는 인증 토큰을 요구한다. 토큰 없이 도는 마지막 4.x 고정 버전을 쓴다
    static final LocalStackContainer LOCALSTACK =
            new LocalStackContainer(DockerImageName.parse("localstack/localstack:4.12.0")).withServices("s3");

    protected static final S3Client S3;

    static {
        LOCALSTACK.start();
        S3 = S3Client.builder()
                .region(Region.of(LOCALSTACK.getRegion()))
                .endpointOverride(LOCALSTACK.getEndpoint())
                .forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(LOCALSTACK.getAccessKey(), LOCALSTACK.getSecretKey())))
                .build();
        S3.createBucket(bucket -> bucket.bucket(BUCKET));
    }

    @DynamicPropertySource
    public static void storage(DynamicPropertyRegistry registry) {
        useFakeCredentials();
        registry.add("profile-image.storage.enabled", () -> "true");
        registry.add("profile-image.storage.bucket", () -> BUCKET);
        registry.add("profile-image.storage.region", LOCALSTACK::getRegion);
        registry.add(
                "profile-image.storage.endpoint", () -> LOCALSTACK.getEndpoint().toString());
        // 정리 작업은 테스트가 직접 부른다. 예약 실행이 대기열을 중간에 바꾸지 않게 한다
        registry.add("profile-image.sweep-interval", () -> "PT1H");
    }

    /**
     * 앱의 S3 클라이언트는 SDK 기본 provider chain을 쓴다. LocalStack의 가짜 자격 증명만 넣는다. 같은 JVM의 재생 주소
     * 테스트가 끝나며 이 속성을 지우므로, 컨텍스트를 만들 때와 테스트마다 다시 넣는다.
     */
    @BeforeEach
    void restoreCredentials() {
        useFakeCredentials();
    }

    private static void useFakeCredentials() {
        System.setProperty("aws.accessKeyId", LOCALSTACK.getAccessKey());
        System.setProperty("aws.secretAccessKey", LOCALSTACK.getSecretKey());
    }

    @AfterEach
    void emptyBucket() {
        storedKeys()
                .forEach(
                        key -> S3.deleteObject(request -> request.bucket(BUCKET).key(key)));
    }

    static void store(String key) {
        S3.putObject(request -> request.bucket(BUCKET).key(key), RequestBody.fromBytes(new byte[] {1}));
    }

    static List<String> storedKeys() {
        return S3.listObjectsV2(request -> request.bucket(BUCKET)).contents().stream()
                .map(S3Object::key)
                .toList();
    }
}

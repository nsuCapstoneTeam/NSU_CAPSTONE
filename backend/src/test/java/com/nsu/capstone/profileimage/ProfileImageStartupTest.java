package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import software.amazon.awssdk.services.s3.model.BucketVersioningStatus;

/** 어긋난 설정으로는 서버를 띄우지 않는다(ADR profile_image/00 O1). Hikari connection-timeout은 서버 설정값을 쓴다. */
class ProfileImageStartupTest {

    private final ApplicationContextRunner server = new ApplicationContextRunner()
            .withUserConfiguration(ProfileImageConfig.class)
            .withBean(ProfileImageTable.class, () -> mock(ProfileImageTable.class))
            .withBean(Clock.class, Clock::systemUTC)
            .withBean(DataSource.class, ProfileImageStartupTest::serverDataSource);

    private String previousAccessKey;
    private String previousSecretKey;

    /** 이 클래스만 따로 돌려도 앱의 S3 클라이언트가 LocalStack 자격 증명을 찾게 하고, 끝나면 되돌린다. */
    @BeforeEach
    void useFakeCredentials() {
        previousAccessKey = System.getProperty("aws.accessKeyId");
        previousSecretKey = System.getProperty("aws.secretAccessKey");
        ProfileImageStorageIntegrationTestBase.useFakeCredentials();
    }

    @AfterEach
    void restoreCredentials() {
        restore("aws.accessKeyId", previousAccessKey);
        restore("aws.secretAccessKey", previousSecretKey);
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    /** 4 × (api-call-timeout 15초 + connection-timeout 1초 + 6초) = 88초 */
    @Test
    void 유예_시간이_정상_경로의_4배보다_짧으면_뜨지_않는다() {
        server.withPropertyValues("profile-image.intent-grace=PT1M27S")
                .run(started -> assertThat(started)
                        .hasFailed()
                        .getFailure()
                        .hasMessageContaining("profile-image.intent-grace"));
        server.withPropertyValues("profile-image.intent-grace=PT1M28S")
                .run(started -> assertThat(started).hasNotFailed());
    }

    /** 자리가 0개면 서버는 떠 있는데 모든 올리기가 503이 된다. */
    @ParameterizedTest
    @ValueSource(strings = {"profile-image.decode-slots=0", "profile-image.decode-slot-wait=PT-1S"})
    void 디코딩_자리_설정이_잘못되면_뜨지_않는다(String setting) {
        server.withPropertyValues(setting)
                .run(started -> assertThat(started)
                        .hasFailed()
                        .getFailure()
                        .hasMessageContaining(setting.substring(0, setting.indexOf('='))));
    }

    @Test
    void 저장소를_켰는데_버킷_이름이_없으면_뜨지_않는다() {
        server.withPropertyValues("profile-image.storage.enabled=true", "profile-image.storage.bucket=")
                .run(started -> assertThat(started)
                        .hasFailed()
                        .getFailure()
                        .hasMessageContaining("profile-image.storage.bucket"));
    }

    /** 버전 관리를 켠 적이 있으면 삭제가 표식만 더해 지운 사진이 이전 버전으로 남는다. */
    @ParameterizedTest
    @EnumSource(
            value = BucketVersioningStatus.class,
            names = {"ENABLED", "SUSPENDED"})
    void 버전_관리를_켠_적이_있는_버킷이면_뜨지_않는다(BucketVersioningStatus status) {
        String bucket = "versioned-" + UUID.randomUUID();
        ProfileImageStorageIntegrationTestBase.S3.createBucket(request -> request.bucket(bucket));
        ProfileImageStorageIntegrationTestBase.S3.putBucketVersioning(
                request -> request.bucket(bucket).versioningConfiguration(config -> config.status(status)));

        storageOn(bucket)
                .run(started -> assertThat(started)
                        .hasFailed()
                        .getFailure()
                        .hasMessageContaining("버전 관리")
                        .hasMessageContaining(status.toString()));
    }

    @Test
    void 버전_관리를_켠_적이_없는_버킷이면_뜬다() {
        storageOn(ProfileImageStorageIntegrationTestBase.BUCKET)
                .run(started -> assertThat(started).hasNotFailed());
    }

    private static HikariDataSource serverDataSource() {
        HikariDataSource dataSource = new HikariDataSource();
        try {
            dataSource.setConnectionTimeout(Long.parseLong(
                    PropertiesLoaderUtils.loadProperties(new ClassPathResource("config/database.properties"))
                            .getProperty("spring.datasource.hikari.connection-timeout")));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return dataSource;
    }

    private ApplicationContextRunner storageOn(String bucket) {
        var localStack = ProfileImageStorageIntegrationTestBase.LOCALSTACK;
        return server.withPropertyValues(
                "profile-image.storage.enabled=true",
                "profile-image.storage.bucket=" + bucket,
                "profile-image.storage.region=" + localStack.getRegion(),
                "profile-image.storage.endpoint=" + localStack.getEndpoint());
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT1M", "PT10M"})
    void 서명_기간이_1분에서_10분이면_뜬다(String ttl) {
        server.withPropertyValues("profile-image.url-ttl=" + ttl)
                .run(started -> assertThat(started).hasNotFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT0S", "PT59S", "PT10M1S", "PT11M"})
    void 서명_기간이_범위를_벗어나면_뜨지_않는다(String ttl) {
        server.withPropertyValues("profile-image.url-ttl=" + ttl)
                .run(started ->
                        assertThat(started).hasFailed().getFailure().hasMessageContaining("profile-image.url-ttl"));
    }
}

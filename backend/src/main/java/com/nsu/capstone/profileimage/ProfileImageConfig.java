package com.nsu.capstone.profileimage;

import com.zaxxer.hikari.HikariDataSource;
import java.net.URI;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import javax.sql.DataSource;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/** 프로필 이미지 모듈의 빈을 조립한다. 설정 파일은 이 클래스가 읽는다. */
@Configuration(proxyBeanMethods = false)
@PropertySource("classpath:config/profile-image.properties")
@EnableConfigurationProperties(ProfileImageProperties.class)
class ProfileImageConfig {

    @Bean
    DecodeSlots decodeSlots(ProfileImageProperties properties) {
        return new DecodeSlots(properties.decodeSlots(), properties.decodeSlotWait());
    }

    @Bean
    ProfileImageCodec profileImageCodec() {
        return new ProfileImageCodec();
    }

    /**
     * 정리 작업 전용 스레드 하나. 저장소가 느리면 한 번에 api-call-timeout까지 걸려, 같은 스레드를 쓰는 다른 예약 작업이
     * 밀린다. defaultCandidate=false라야 Boot의 기본 taskScheduler가 그대로 만들어진다. 요청 스레드가 일을 넘기지 않는
     * 스케줄러라 RequestIdExecutors로 옮길 요청 ID는 없다.
     */
    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler profileImageSweepScheduler() {
        return new ThreadPoolTaskSchedulerBuilder()
                .poolSize(1)
                .threadNamePrefix("profile-image-sweep-")
                .build();
    }

    /** S3 클라이언트는 빈으로 내놓지 않는다. 곡 모듈의 클라이언트와 타입이 겹친다. */
    @Bean
    ProfileImageStore profileImageStore(ProfileImageProperties properties) {
        ProfileImageProperties.Storage storage = properties.storage();
        if (!storage.enabled()) {
            return new DisabledProfileImageStore();
        }
        AwsCredentialsProvider credentials =
                DefaultCredentialsProvider.builder().build();
        Region region = Region.of(storage.region());
        S3ClientBuilder client = S3Client.builder()
                .region(region)
                .credentialsProvider(credentials)
                .overrideConfiguration(limits -> limits.apiCallAttemptTimeout(storage.apiCallAttemptTimeout())
                        .apiCallTimeout(storage.apiCallTimeout()));
        S3Presigner.Builder presigner = S3Presigner.builder().region(region).credentialsProvider(credentials);
        if (!storage.endpoint().isBlank()) {
            URI endpoint = URI.create(storage.endpoint());
            client.endpointOverride(endpoint).forcePathStyle(true);
            presigner
                    .endpointOverride(endpoint)
                    .serviceConfiguration(S3Configuration.builder()
                            .pathStyleAccessEnabled(true)
                            .build());
        }
        return new S3ProfileImageStore(client.build(), presigner.build(), credentials, storage.bucket());
    }

    /** 어긋난 설정으로는 서버를 띄우지 않는다(ADR profile_image/00 "설정"). */
    @Bean
    SmartInitializingSingleton profileImageSettingsAreSafe(
            ProfileImageProperties properties, DataSource dataSource, ProfileImageStore store) {
        return () -> {
            Duration ttl = properties.urlTtl();
            if (ttl.compareTo(Duration.ofMinutes(1)) < 0 || ttl.compareTo(Duration.ofMinutes(10)) > 0) {
                throw new IllegalStateException("profile-image.url-ttl은 1분 이상 10분 이하여야 한다: " + ttl);
            }
            if (properties.decodeSlots() < 1) {
                throw new IllegalStateException("profile-image.decode-slots는 1 이상이어야 한다: " + properties.decodeSlots());
            }
            if (properties.decodeSlotWait().isNegative()) {
                throw new IllegalStateException(
                        "profile-image.decode-slot-wait는 음수일 수 없다: " + properties.decodeSlotWait());
            }
            // 올리기의 정상 경로(저장소 호출, DB 연결 대기, 문장 두 번)가 유예 시간 안에 끝나야 정리 작업과 겹치지 않는다
            Duration shortest = properties
                    .storage()
                    .apiCallTimeout()
                    .plus(connectionTimeout(dataSource))
                    .plusSeconds(6)
                    .multipliedBy(4);
            if (properties.intentGrace().compareTo(shortest) < 0) {
                throw new IllegalStateException(
                        "profile-image.intent-grace는 " + shortest + " 이상이어야 한다: " + properties.intentGrace());
            }
            if (!properties.storage().enabled()) {
                return;
            }
            if (properties.storage().bucket().isBlank()) {
                throw new IllegalStateException("저장소를 켜려면 profile-image.storage.bucket이 있어야 한다");
            }
            store.requirePermanentDeletes();
        };
    }

    private static Duration connectionTimeout(DataSource dataSource) {
        try {
            return Duration.ofMillis(dataSource.unwrap(HikariDataSource.class).getConnectionTimeout());
        } catch (SQLException e) {
            throw new IllegalStateException("DB 연결 대기 상한을 읽지 못했다", e);
        }
    }

    @Bean
    ProfileImages profileImages(ProfileImageTable table, ProfileImageSigner signer, ProfileImageProperties properties) {
        return new ProfileImages(table, signer, properties.storage().enabled());
    }

    @Bean
    ProfileImageSigner profileImageSigner(ProfileImageStore store, ProfileImageProperties properties, Clock clock) {
        return new ProfileImageSigner(store, properties.urlTtl(), clock);
    }
}

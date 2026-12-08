package com.nsu.capstone.profileimage;

import java.net.URI;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;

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

    /** S3 클라이언트는 빈으로 내놓지 않는다. 곡 모듈의 클라이언트와 타입이 겹친다. */
    @Bean
    ProfileImageStore profileImageStore(ProfileImageProperties properties) {
        ProfileImageProperties.Storage storage = properties.storage();
        if (!storage.enabled()) {
            return new DisabledProfileImageStore();
        }
        S3ClientBuilder builder = S3Client.builder()
                .region(Region.of(storage.region()))
                .overrideConfiguration(limits -> limits.apiCallAttemptTimeout(storage.apiCallAttemptTimeout())
                        .apiCallTimeout(storage.apiCallTimeout()));
        if (!storage.endpoint().isBlank()) {
            builder.endpointOverride(URI.create(storage.endpoint())).forcePathStyle(true);
        }
        return new S3ProfileImageStore(builder.build(), storage.bucket());
    }
}

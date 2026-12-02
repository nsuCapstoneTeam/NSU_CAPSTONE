package com.nsu.capstone.music;

import com.nsu.capstone.identity.application.ArtistWriteAccess;
import com.nsu.capstone.identity.support.UuidV7Generator;
import com.nsu.capstone.verification.identity.IdentityVerifications;
import java.net.URI;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;

/** 곡 모듈의 빈을 조립한다. 설정 파일은 이 클래스가 읽는다(application.properties를 고치지 않는다). */
@Configuration(proxyBeanMethods = false)
@PropertySource("classpath:config/music.properties")
@EnableConfigurationProperties(MusicProperties.class)
class MusicConfig {

    @Bean
    S3Client musicS3Client(MusicProperties properties) {
        MusicProperties.Storage storage = properties.storage();
        S3ClientBuilder builder = S3Client.builder()
                .region(Region.of(storage.region()))
                // 곡 쓰기 트랜잭션 안에서 부르므로 SDK 재시도를 합친 시간까지 묶는다(ADR §5)
                .overrideConfiguration(limits -> limits.apiCallAttemptTimeout(storage.apiCallAttemptTimeout())
                        .apiCallTimeout(storage.apiCallTimeout()));
        if (!storage.endpoint().isBlank()) {
            builder.endpointOverride(URI.create(storage.endpoint())).forcePathStyle(true);
        }
        return builder.build();
    }

    @Bean
    PrivateObjectStore privateObjectStore(S3Client musicS3Client, MusicProperties properties) {
        return new S3PrivateObjectStore(musicS3Client, properties.storage().bucket());
    }

    @Bean
    RightsSuspensionRecords rightsSuspensionRecords() {
        return new NoRightsSuspensionRecords();
    }

    @Bean
    MusicTable musicTable(JdbcClient jdbc) {
        return new MusicTable(jdbc);
    }

    @Bean
    MusicTransactions musicTransactions(
            PlatformTransactionManager transactionManager,
            JdbcClient jdbc,
            ArtistWriteAccess artistAccess,
            PrivateObjectStore store,
            MusicProperties properties) {
        return new MusicTransactions(transactionManager, jdbc, artistAccess, store, properties.transactionTimeout());
    }

    @Bean
    MusicRequestSlots musicRequestSlots(MusicProperties properties) {
        return new MusicRequestSlots(properties.parseSlots(), properties.parseSlotWait(), properties.writePermits());
    }

    @Bean
    MusicUploads musicUploads(
            IdentityVerifications identities,
            MusicTransactions transactions,
            MusicTable table,
            RightsSuspensionRecords suspensions,
            UuidV7Generator ids,
            Clock clock,
            MusicRequestSlots slots,
            MusicProperties properties) {
        MusicProperties.Audio audio = properties.audio();
        UploadForm.Rules rules = new UploadForm.Rules(
                properties.rightsWarranty().requestVersion(),
                properties.license().maxFiles(),
                properties.rejectsCollectivelyManaged());
        UploadPolicy policy = new UploadPolicy(
                audio.minDuration(),
                audio.maxDuration(),
                properties.license().maxSize().toBytes());
        AudioInspector inspector = new AudioInspector(
                new Mp3FrameMeter(Math.toIntExact(audio.maxId3v2Size().toBytes())));
        return new MusicUploads(
                identities,
                rules,
                policy,
                inspector,
                transactions,
                table,
                suspensions,
                ids,
                clock,
                properties.writeWait(),
                properties.storage().enabled(),
                slots);
    }
}

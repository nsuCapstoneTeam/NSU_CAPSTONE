package com.nsu.capstone.music;

import com.nsu.capstone.global.aiserver.AiServerAuth;
import com.nsu.capstone.global.alert.OperatorAlertSender;
import com.nsu.capstone.global.config.AppEnvironment;
import com.nsu.capstone.identity.application.ArtistWriteAccess;
import com.nsu.capstone.identity.support.UuidV7Generator;
import com.nsu.capstone.verification.identity.IdentityVerifications;
import com.zaxxer.hikari.HikariDataSource;
import java.net.URI;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import javax.sql.DataSource;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/** 곡 모듈의 빈을 조립한다. 설정 파일은 이 클래스가 읽는다(application.properties를 고치지 않는다). */
@Configuration(proxyBeanMethods = false)
@PropertySource({"classpath:config/music.properties", "classpath:config/music-ai-registration.properties"})
@EnableConfigurationProperties({MusicProperties.class, AiRegistrationProperties.class})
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
    PrivateObjectStore privateObjectStore(
            S3Client musicS3Client, MusicProperties properties, AiRegistrationProperties registration) {
        return new S3PrivateObjectStore(musicS3Client, properties.storage().bucket(), registration.sourceReadTimeout());
    }

    /** 지운 서류가 남는 저장소로는 서버를 띄우지 않는다(ADR §6). */
    @Bean
    SmartInitializingSingleton musicStorageDeletesPermanently(MusicProperties properties, PrivateObjectStore store) {
        return () -> {
            if (properties.storage().enabled()) {
                store.requirePermanentDeletes();
            }
        };
    }

    @Bean
    RightsSuspensionRecords rightsSuspensionRecords() {
        return new NoRightsSuspensionRecords();
    }

    /** 서명기는 빈으로 두지 않고 AudioUrls가 갖는다. 재생이 꺼진 서버는 서명기를 만들지 않는다(ADR recommendation_generation/03 D3). */
    @Bean(destroyMethod = "close")
    AudioUrls audioUrls(MusicProperties properties, MusicTable table, Clock clock) {
        MusicProperties.Storage storage = properties.storage();
        S3Presigner presigner = properties.playback().enabled() ? musicS3Presigner(storage) : null;
        return new AudioUrls(properties.playback(), presigner, storage.bucket(), table, clock);
    }

    private static S3Presigner musicS3Presigner(MusicProperties.Storage storage) {
        S3Presigner.Builder builder = S3Presigner.builder().region(Region.of(storage.region()));
        S3Configuration.Builder configuration = S3Configuration.builder()
                // 서명은 로컬 계산이다. 응답 검증 설정은 쓰지 않는다
                .checksumValidationEnabled(false);
        if (!storage.endpoint().isBlank()) {
            builder.endpointOverride(URI.create(storage.endpoint()));
            configuration.pathStyleAccessEnabled(true);
        }
        return builder.serviceConfiguration(configuration.build()).build();
    }

    @Bean
    MusicTable musicTable(JdbcClient jdbc) {
        return new MusicTable(jdbc);
    }

    @Bean
    MusicTransactions musicTransactions(
            MusicRequestSlots slots,
            PlatformTransactionManager transactionManager,
            JdbcClient jdbc,
            ArtistWriteAccess artistAccess,
            PrivateObjectStore store,
            MusicProperties properties) {
        return new MusicTransactions(
                slots, transactionManager, jdbc, artistAccess, store, properties.transactionTimeout());
    }

    @Bean
    MusicRequestSlots musicRequestSlots(MusicProperties properties) {
        return new MusicRequestSlots(properties.parseSlots(), properties.parseSlotWait(), properties.writePermits());
    }

    /** 곡 쓰기가 DB 연결을 모두 잡아 다른 API가 멈추지 않게 한다. 풀 크기가 확정되도록 모든 빈을 만든 뒤에 본다. */
    @Bean
    SmartInitializingSingleton musicWritePermitsFitConnectionPool(MusicProperties properties, DataSource dataSource) {
        return () -> {
            // 저장소를 끈 서버는 개발·테스트용이라 검사하지 않는다(ADR music_upload/09 §5)
            if (!properties.storage().enabled()) {
                return;
            }
            int connections = unwrapPool(dataSource).getMaximumPoolSize();
            if (properties.writePermits() < 1 || properties.writePermits() >= connections) {
                throw new IllegalStateException("music.write-permits는 1 이상이고 DB 최대 연결 수 " + connections + "보다 작아야 한다");
            }
        };
    }

    @Bean
    SmartInitializingSingleton musicAiRegistrationSettingsFit(
            AiRegistrationProperties registration, MusicProperties properties, DataSource dataSource) {
        return () -> {
            HikariDataSource pool = unwrapPool(dataSource);
            // 시간 예산은 등록 작업의 것이다. 꺼 둔 환경은 기존 Hikari 설정 때문에 기동이 막히지 않는다(ADR §15)
            if (registration.enabled()) {
                registration.requireDeadlineMarginCovers(Duration.ofMillis(pool.getConnectionTimeout()));
                registration.requireLeaseCovers(properties.writeWait());
                registration.requireRunnable(
                        properties.storage().enabled(), properties.writePermits(), pool.getMaximumPoolSize());
            }
        };
    }

    @Bean
    RegistrationSendGate registrationSendGate(
            JdbcClient jdbc, AiRegistrationProperties registration, MusicProperties properties) {
        return new RegistrationSendGate(jdbc, registration.budgets(properties.writeWait()));
    }

    @Bean
    AudioRegistrationTable audioRegistrationTable(
            JdbcClient jdbc,
            PlatformTransactionManager transactionManager,
            RegistrationSendGate gate,
            AiRegistrationProperties registration) {
        return new AudioRegistrationTable(
                jdbc,
                transactionManager,
                gate.eligibleSql(),
                registration.maxInFlight(),
                registration.lease(),
                registration.backoff().base(),
                registration.backoff().max());
    }

    @Bean
    AudioEmbeddingClient audioEmbeddingClient(AiRegistrationProperties registration, AiServerAuth auth) {
        // 꺼진 환경은 요청을 보내지 않는다. 빈 주소를 넘겨 남은 주소를 검사하지 않고 머리글도 붙이지 않는다(ADR ai_server_auth/00 §6).
        String tokenTarget = registration.enabled() ? registration.baseUrl() : "";
        return new HttpAudioEmbeddingClient(
                registration.baseUrl(),
                timeouts(registration.register()),
                timeouts(registration.status()),
                auth.interceptorFor(tokenTarget, "music.ai-registration.base-url"));
    }

    private static HttpAudioEmbeddingClient.Timeouts timeouts(AiRegistrationProperties.Http http) {
        return new HttpAudioEmbeddingClient.Timeouts(http.connectTimeout(), http.readTimeout());
    }

    @Bean(destroyMethod = "stop")
    RegistrationAlerts registrationAlerts(
            OperatorAlertSender sender, AiRegistrationProperties registration, Clock clock) {
        return new RegistrationAlerts(sender, registration.alertInterval(), clock);
    }

    @Bean
    RevisionTransitions revisionTransitions(
            MusicTransactions transactions,
            MusicTable table,
            AudioRegistrationTable attempts,
            MusicProperties properties,
            AiRegistrationProperties registration) {
        return new RevisionTransitions(
                transactions,
                table,
                attempts,
                properties.writeWait(),
                registration.notifyActive().enabled());
    }

    /** 창구의 결과가 늘면 여기서 컴파일 오류가 나게 이름 문자열로 옮기지 않는다(ADR music_upload/06 §3·§11). */
    @Bean
    InputRejections inputRejections(AiInputRejections window) {
        return claimed -> switch (window.reject(
                claimed.ref().musicId(), claimed.ref().audioRevision())) {
            case DELETED -> InputRejections.Outcome.DELETED;
            case KEPT -> InputRejections.Outcome.KEPT;
            case NOT_APPLICABLE -> InputRejections.Outcome.NOT_APPLICABLE;
        };
    }

    @Bean
    ActiveNotifier activeNotifier(
            AiRegistrationProperties registration,
            RegistrationSendGate gate,
            AudioEmbeddingClient ai,
            AudioRegistrationTable attempts,
            RegistrationAlerts alerts) {
        return new ActiveNotifier(registration.notifyActive().enabled(), gate, ai, attempts, alerts);
    }

    @Bean
    AudioRegistrationRun audioRegistrationRun(
            AiRegistrationProperties registration,
            RegistrationSendGate gate,
            AudioEmbeddingClient ai,
            PrivateObjectStore store,
            AudioRegistrationTable attempts,
            RevisionTransitions transitions,
            InputRejections rejections,
            RegistrationAlerts alerts,
            ActiveNotifier notifier) {
        AttemptPolicy policy = new AttemptPolicy(
                registration.resendWait(),
                registration.processingPoll().interval(),
                registration.processingPoll().max());
        return new AudioRegistrationRun(
                policy,
                gate,
                ai,
                store,
                attempts,
                transitions,
                rejections,
                alerts,
                notifier,
                registration.deadlineMargin());
    }

    @Bean(destroyMethod = "stop")
    AudioRegistrationJob audioRegistrationJob(
            AiRegistrationProperties registration,
            AudioRegistrationTable attempts,
            AudioRegistrationRun run,
            RegistrationAlerts alerts,
            ActiveNotifier notifier) {
        return new AudioRegistrationJob(
                registration.enabled(),
                registration.maxInFlight(),
                attempts,
                run::process,
                alerts,
                registration.stuckAlertAfter(),
                registration.stuckBatch(),
                notifier);
    }

    private static HikariDataSource unwrapPool(DataSource dataSource) {
        try {
            return dataSource.unwrap(HikariDataSource.class);
        } catch (SQLException e) {
            throw new IllegalStateException("DB 연결 풀의 크기를 읽지 못했다", e);
        }
    }

    @Bean
    AiInputRejections aiInputRejections(MusicTransactions transactions, MusicTable table, MusicProperties properties) {
        return new AiInputRejections(
                transactions,
                table,
                properties.writeWait(),
                properties.aiRejection().deleteEnabled());
    }

    @Bean
    CopyrightRegistry copyrightRegistry(MusicProperties properties, AppEnvironment environment) {
        return switch (properties.registry().provider()) {
            case NONE -> number -> new RegistryLookup.Unavailable();
            // 가상 등록부는 시연 환경에만 둔다. default를 두지 않아, 환경 값이 늘면 여기서 컴파일 오류가 난다(ADR §9)
            case DEMO ->
                switch (environment) {
                    case DEMO -> new DemoCopyrightRegistry(properties.registry().demo());
                };
        };
    }

    @Bean
    RegistryLookupQuota registryLookupQuota(StringRedisTemplate redis, Clock clock, MusicProperties properties) {
        return new RegistryLookupQuota(redis, clock, properties.registry().hourlyLookupLimit());
    }

    @Bean
    CopyrightRegistrations copyrightRegistrations(
            IdentityVerifications identities,
            CopyrightRegistry registry,
            MusicTransactions transactions,
            MusicTable table,
            Clock clock,
            MusicRequestSlots slots,
            RegistryLookupQuota lookups,
            MusicProperties properties) {
        // 등록증 상한은 이용허락서와 같은 서류 상한이다(04 §2.1·§3.1 모두 5MiB)
        return new CopyrightRegistrations(
                identities,
                registry,
                transactions,
                table,
                clock,
                properties.writeWait(),
                slots,
                properties.license().maxSize().toBytes(),
                lookups);
    }

    @Bean
    MusicDeletions musicDeletions(MusicTransactions transactions, MusicTable table, MusicProperties properties) {
        return new MusicDeletions(
                transactions,
                table,
                properties.writeWait(),
                properties.storage().enabled());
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
                slots,
                properties.aiRejection().period());
    }
}

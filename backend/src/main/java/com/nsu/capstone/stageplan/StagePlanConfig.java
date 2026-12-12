package com.nsu.capstone.stageplan;

import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.image.ImageNormalizer;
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

/**
 * 무대 도면 모듈의 빈을 조립한다. 설정 파일은 이 클래스가 읽는다.
 *
 * <p>shortcut: 프로필 이미지 저장·서명·정리 코드를 복사했다, 세 번째 파일 기능을 만들 때 global로 합친다
 */
@Configuration(proxyBeanMethods = false)
@PropertySource("classpath:config/stage-plan.properties")
@EnableConfigurationProperties(StagePlanProperties.class)
class StagePlanConfig {

    static final String NORMALIZER = "stagePlanNormalizer";

    /**
     * 정리 작업 전용 스레드 하나. 저장소가 느리면 한 번에 api-call-timeout까지 걸려, 같은 스레드를 쓰는 다른 예약 작업이
     * 밀린다. defaultCandidate=false라야 Boot의 기본 taskScheduler가 그대로 만들어진다.
     */
    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler stagePlanSweepScheduler() {
        return new ThreadPoolTaskSchedulerBuilder()
                .poolSize(1)
                .threadNamePrefix("stage-plan-sweep-")
                .build();
    }

    /** 출력 크기와 오류 코드가 기능마다 달라 이 모듈에만 넘긴다. 다른 기능의 정규화기와 섞이지 않게 이름으로만 받는다. */
    @Bean(name = NORMALIZER, defaultCandidate = false)
    ImageNormalizer stagePlanNormalizer() {
        return new ImageNormalizer(
                2048, ErrorCode.UNSUPPORTED_STAGE_PLAN_FORMAT, ErrorCode.STAGE_PLAN_DIMENSIONS_OUT_OF_RANGE);
    }

    @Bean
    UploadSlots uploadSlots(StagePlanProperties properties) {
        return new UploadSlots(properties.uploadSlots(), properties.uploadSlotWait());
    }

    /** S3 클라이언트는 빈으로 내놓지 않는다. 곡·프로필 이미지 모듈의 클라이언트와 타입이 겹친다. */
    @Bean
    StagePlanStore stagePlanStore(StagePlanProperties properties) {
        StagePlanProperties.Storage storage = properties.storage();
        if (!storage.enabled()) {
            return new DisabledStagePlanStore();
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
        return new S3StagePlanStore(client.build(), presigner.build(), credentials, storage.bucket());
    }

    /** 어긋난 설정으로는 서버를 띄우지 않는다(ADR event_stage_plan/00 "설정"). */
    @Bean
    SmartInitializingSingleton stagePlanSettingsAreSafe(
            StagePlanProperties properties, DataSource dataSource, StagePlanStore store) {
        return () -> {
            Duration ttl = properties.urlTtl();
            if (ttl.compareTo(Duration.ofMinutes(1)) < 0 || ttl.compareTo(Duration.ofMinutes(10)) > 0) {
                throw new IllegalStateException("stage-plan.url-ttl은 1분 이상 10분 이하여야 한다: " + ttl);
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
                        "stage-plan.intent-grace는 " + shortest + " 이상이어야 한다: " + properties.intentGrace());
            }
            // 자리가 0개면 서버는 떠 있는데 모든 올리기가 503이 된다
            if (properties.uploadSlots() < 1) {
                throw new IllegalStateException("stage-plan.upload-slots는 1 이상이어야 한다: " + properties.uploadSlots());
            }
            if (properties.uploadSlotWait().isNegative()) {
                throw new IllegalStateException(
                        "stage-plan.upload-slot-wait는 음수일 수 없다: " + properties.uploadSlotWait());
            }
            if (!properties.storage().enabled()) {
                return;
            }
            if (properties.storage().bucket().isBlank()) {
                throw new IllegalStateException("저장소를 켜려면 stage-plan.storage.bucket이 있어야 한다");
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
    StagePlanSigner stagePlanSigner(StagePlanStore store, StagePlanProperties properties, Clock clock) {
        return new StagePlanSigner(store, properties.urlTtl(), clock);
    }
}

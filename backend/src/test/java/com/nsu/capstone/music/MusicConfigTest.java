package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.services.s3.S3Client;

/** 곡 설정: 출시 기본값을 고정하고, 지킬 수 없는 설정이면 서버가 뜨지 않는다(ADR music_upload/04 §5·§9). */
class MusicConfigTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(MusicProperties.class)
    static class BindOnly {}

    @Test
    void S3_호출은_설정_파일의_시간_상한을_넘지_않는다() throws Exception {
        releaseRunner().run(context -> {
            try (S3Client s3 = new MusicConfig().musicS3Client(context.getBean(MusicProperties.class))) {
                ClientOverrideConfiguration limits =
                        s3.serviceClientConfiguration().overrideConfiguration();

                assertThat(limits.apiCallAttemptTimeout()).contains(Duration.ofSeconds(5));
                assertThat(limits.apiCallTimeout()).contains(Duration.ofSeconds(15));
            }
        });
    }

    @Test
    void 저장소를_켜고_버킷을_비우면_뜨지_않는다() throws Exception {
        releaseRunner()
                .withPropertyValues("music.storage.enabled=true", "music.storage.bucket= ")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("music.storage.bucket"));
    }

    @Test
    void 파일_여섯_개의_저장_시간이_트랜잭션_수명에_닿으면_뜨지_않는다() throws Exception {
        releaseRunner()
                .withPropertyValues("music.storage.api-call-timeout=PT20S", "music.transaction-timeout=PT2M")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("music.storage.api-call-timeout"));
    }

    /** 설정 파일의 출시 기본값 그대로. */
    private static ApplicationContextRunner releaseRunner() throws IOException {
        Properties file = PropertiesLoaderUtils.loadAllProperties("config/music.properties");
        String[] pairs = file.stringPropertyNames().stream()
                .map(name -> name + "=" + file.getProperty(name))
                .toArray(String[]::new);
        return new ApplicationContextRunner()
                .withUserConfiguration(BindOnly.class)
                .withPropertyValues(pairs);
    }
}

package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.time.Duration;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.support.PropertiesLoaderUtils;

/** AI 음원 등록 설정: 출시 기본값을 고정하고, 지킬 수 없는 설정이면 서버가 뜨지 않는다(ADR music_upload/06 §2·§15). */
class AiRegistrationPropertiesTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AiRegistrationProperties.class)
    static class BindOnly {}

    @Test
    void 출시_기본값은_꺼진_상태이고_ADR의_값이다() throws IOException {
        releaseRunner()
                .run(context -> assertThat(context.getBean(AiRegistrationProperties.class))
                        .isEqualTo(new AiRegistrationProperties(
                                false,
                                "",
                                1,
                                Duration.ofSeconds(10),
                                Duration.ofMinutes(10),
                                Duration.ofSeconds(60),
                                Duration.ofMinutes(5),
                                new AiRegistrationProperties.NotifyActive(false),
                                new AiRegistrationProperties.Http(Duration.ofSeconds(3), Duration.ofSeconds(60)),
                                new AiRegistrationProperties.Http(Duration.ofSeconds(1), Duration.ofSeconds(2)),
                                new AiRegistrationProperties.ProcessingPoll(Duration.ofSeconds(5), 12),
                                Duration.ofSeconds(5),
                                new AiRegistrationProperties.Backoff(Duration.ofMinutes(1), Duration.ofHours(1)),
                                Duration.ofSeconds(30),
                                Duration.ofMinutes(30),
                                100,
                                Duration.ofMinutes(10))));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "tick",
                "lease",
                "deadline-margin",
                "ai-busy-hold",
                "register.connect-timeout",
                "register.read-timeout",
                "status.connect-timeout",
                "status.read-timeout",
                "processing-poll.interval",
                "resend-wait",
                "backoff.base",
                "backoff.max",
                "source-read-timeout",
                "stuck-alert-after",
                "alert-interval"
            })
    void 시간_값이_0이면_그_속성_이름을_알리고_뜨지_않는다(String key) throws IOException {
        releaseRunner()
                .withPropertyValues("music.ai-registration." + key + "=0s")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessage("music.ai-registration." + key + "은 0보다 커야 한다"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"max-in-flight", "processing-poll.max", "stuck-batch"})
    void 개수_값이_0이면_그_속성_이름을_알리고_뜨지_않는다(String key) throws IOException {
        releaseRunner()
                .withPropertyValues("music.ai-registration." + key + "=0")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessage("music.ai-registration." + key + "은 1 이상이어야 한다"));
    }

    @Test
    void backoff_base가_max보다_길면_뜨지_않고_같으면_뜬다() throws IOException {
        releaseRunner()
                .withPropertyValues("music.ai-registration.backoff.base=1h")
                .run(context -> assertThat(context).hasNotFailed());
        releaseRunner()
                .withPropertyValues("music.ai-registration.backoff.base=3601s")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessage("music.ai-registration.backoff.base는 music.ai-registration.backoff.max 이하여야 한다"));
    }

    /** 기본값의 합은 30 + 6 + 126 + 30 + 96 + 3 + 30 = 321초다(§5). */
    @Test
    void lease가_한_시도의_최악_시간_합보다_길지_않으면_뜨지_않는다() {
        enabledRunner(10)
                .withPropertyValues("music.ai-registration.lease=322s")
                .run(context -> assertThat(context).hasNotFailed());
        enabledRunner(10)
                .withPropertyValues("music.ai-registration.lease=321s")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasMessageContaining("music.ai-registration.lease"));
    }

    @Test
    void 꺼져_있으면_lease가_한_시도의_최악_시간_합보다_짧아도_뜬다() {
        MusicConfigTest.moduleRunner(10)
                .withPropertyValues("music.ai-registration.lease=321s")
                .run(context -> assertThat(context).hasNotFailed());
    }

    /** 여유가 200초면 S3 읽기 30초와 첫 GET 203초, 첫 PUT 263초의 합 496초가 §5의 식보다 길다. */
    @Test
    void lease가_첫_GET과_원본_읽기와_첫_PUT의_남은_시간_검사를_통과할_만큼_길지_않으면_뜨지_않는다() {
        enabledRunner(10)
                .withPropertyValues("music.ai-registration.deadline-margin=200s", "music.ai-registration.lease=497s")
                .run(context -> assertThat(context).hasNotFailed());
        enabledRunner(10)
                .withPropertyValues("music.ai-registration.deadline-margin=200s", "music.ai-registration.lease=496s")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasMessageContaining("music.ai-registration.lease"));
    }

    /** 대역 풀의 connection-timeout은 Hikari 기본값 30초이고 문장 상한은 10초다. */
    @Test
    void deadline_margin이_연결_대기와_문장_상한의_합보다_길지_않으면_뜨지_않는다() {
        enabledRunner(10)
                .withPropertyValues("music.ai-registration.deadline-margin=41s")
                .run(context -> assertThat(context).hasNotFailed());
        enabledRunner(10)
                .withPropertyValues("music.ai-registration.deadline-margin=40s")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasMessageContaining("music.ai-registration.deadline-margin"));
    }

    /** 연결 대기 50초에 문장 상한을 더하면 기본 `deadline-margin` 60초와 같다. */
    @Test
    void 연결_대기가_긴_환경도_꺼져_있으면_뜨고_켜면_deadline_margin을_알리고_뜨지_않는다() {
        MusicConfigTest.moduleRunner(poolWaiting(Duration.ofSeconds(50)))
                .run(context -> assertThat(context).hasNotFailed());
        enabledRunner(MusicConfigTest.moduleRunner(poolWaiting(Duration.ofSeconds(50))))
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasMessageContaining("music.ai-registration.deadline-margin"));
    }

    private static HikariDataSource poolWaiting(Duration connectionTimeout) {
        HikariDataSource pool = new HikariDataSource();
        pool.setMaximumPoolSize(10);
        pool.setConnectionTimeout(connectionTimeout.toMillis());
        return pool;
    }

    /** 상수와 DB 설정이 갈라지면 deadline-margin 검사가 실제보다 짧은 문장 상한을 본다. */
    @Test
    void 검사에_쓰는_DB_문장_상한은_database_properties의_statement_timeout과_같다() throws IOException {
        String options = PropertiesLoaderUtils.loadAllProperties("config/database.properties")
                .getProperty("spring.datasource.hikari.data-source-properties.options");

        assertThat(options).contains("statement_timeout=" + AiRegistrationProperties.STATEMENT_LIMIT.toSeconds() + "s");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "ai.internal:8000",
                "ftp://ai.internal",
                "http://",
                "http://ai.internal:0",
                "http://ai.internal:65536",
                "http://user@ai.internal",
                "http://ai.internal/",
                "http://ai.internal/v1",
                "http://ai.internal?x=1",
                "http://ai.internal#x",
                "http://ai internal"
            })
    void 켜면_AI_주소가_경로와_쿼리_없는_http_주소가_아니면_주소_값을_감추고_뜨지_않는다(String baseUrl) throws IOException {
        releaseRunner()
                .withPropertyValues("music.ai-registration.enabled=true", "music.ai-registration.base-url=" + baseUrl)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessage("music.ai-registration.base-url은 경로와 쿼리가 없는 http 또는 https 주소여야 하고, 포트는 1~65535다")
                        .hasNoCause());
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://ai.internal", "https://ai.internal:8443", "HTTP://127.0.0.1:65535"})
    void 켜도_경로_없는_http_주소면_뜬다(String baseUrl) throws IOException {
        releaseRunner()
                .withPropertyValues("music.ai-registration.enabled=true", "music.ai-registration.base-url=" + baseUrl)
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void 켜고_저장소를_끄면_뜨지_않는다() {
        enabledRunner(10).run(context -> assertThat(context).hasNotFailed());
        enabledRunner(10)
                .withPropertyValues("music.storage.enabled=false")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasMessageContaining("music.storage.enabled"));
    }

    /** 기본 쓰기 허가 4개와 작업 스레드 1개, 스케줄러 1개를 더한 6보다 풀이 커야 한다(§5). */
    @Test
    void 켜면_DB_연결이_쓰기_허가와_작업_스레드와_스케줄러를_넘지_못하면_뜨지_않는다() {
        enabledRunner(7).run(context -> assertThat(context).hasNotFailed());
        enabledRunner(6)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasMessageContaining("music.ai-registration.max-in-flight"));
    }

    @Test
    void 켜면_동시_등록_수가_쓰기_허가보다_작지_않으면_뜨지_않는다() {
        enabledRunner(20)
                .withPropertyValues("music.ai-registration.max-in-flight=3")
                .run(context -> assertThat(context).hasNotFailed());
        enabledRunner(20)
                .withPropertyValues("music.ai-registration.max-in-flight=4")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasMessageContaining("music.ai-registration.max-in-flight"));
    }

    /** 풀 5는 쓰기 허가(4)만 맞고, 켰을 때 필요한 수(쓰기 허가 + 동시 등록 수 + 1)보다 작다. */
    @Test
    void 꺼져_있으면_쓰기_허가만_맞는_작은_풀과_저장소_없이도_뜬다() {
        MusicConfigTest.moduleRunner(5).run(context -> assertThat(context).hasNotFailed());
    }

    /** 곡 모듈 전체를 저장소와 AI 등록을 켠 상태로 띄운다. 저장소는 대역이다. */
    private static ApplicationContextRunner enabledRunner(int maximumPoolSize) {
        return enabledRunner(MusicConfigTest.moduleRunner(maximumPoolSize));
    }

    private static ApplicationContextRunner enabledRunner(ApplicationContextRunner module) {
        return module.withBean(
                        "storeDouble",
                        PrivateObjectStore.class,
                        RecordingObjectStore::new,
                        definition -> definition.setPrimary(true))
                .withPropertyValues(
                        "music.storage.enabled=true",
                        "music.storage.bucket=nsu63-test",
                        "music.ai-registration.enabled=true",
                        "music.ai-registration.base-url=http://ai.internal");
    }

    /** 설정 파일의 출시 기본값 그대로. 개발자 환경의 AI 주소는 읽지 않는다. */
    private static ApplicationContextRunner releaseRunner() throws IOException {
        Properties file = PropertiesLoaderUtils.loadAllProperties("config/music-ai-registration.properties");
        String[] pairs = file.stringPropertyNames().stream()
                .map(name -> name + "=" + file.getProperty(name))
                .toArray(String[]::new);
        return new ApplicationContextRunner()
                .withUserConfiguration(BindOnly.class)
                .withPropertyValues(pairs)
                .withPropertyValues("RECOMMENDATION_AI_BASE_URL=");
    }
}

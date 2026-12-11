package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.nsu.capstone.global.aiserver.AiServerAuth;
import com.nsu.capstone.global.alert.OperatorAlertSender;
import com.nsu.capstone.global.config.AppEnvironment;
import com.nsu.capstone.global.config.DatabaseTimeoutValidation;
import com.nsu.capstone.identity.application.ArtistWriteAccess;
import com.nsu.capstone.identity.support.UuidV7Generator;
import com.nsu.capstone.verification.identity.IdentityVerifications;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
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

    /** 합이 앞단 nginx의 150초에 닿으면 서버가 답하기 전에 504가 날 수 있다(ADR §5). 기본값의 합은 141초다. */
    @Test
    void 대기와_트랜잭션_수명과_정리_삭제_시간의_합이_150초에_닿으면_뜨지_않는다() throws Exception {
        releaseRunner()
                .withPropertyValues("music.transaction-timeout=PT128S")
                .run(context -> assertThat(context).hasNotFailed());
        releaseRunner()
                .withPropertyValues("music.transaction-timeout=PT129S")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("합 150초")
                        .hasMessageContaining("proxy_read_timeout"));
    }

    /** 값이 어긋나면 앱이 시작을 허용한 설정에서도 nginx가 먼저 끊을 수 있다. */
    @Test
    void 앱이_보는_앞단_대기_시간은_README의_곡_업로드_proxy_read_timeout과_같다() throws IOException {
        // Gradle은 backend 디렉터리에서 테스트를 돌린다
        Matcher documented =
                Pattern.compile("proxy_read_timeout (\\d+)s;").matcher(Files.readString(Path.of("README.md")));

        assertThat(documented.find()).isTrue();
        assertThat(MusicProperties.FRONT_PROXY_READ_TIMEOUT)
                .isEqualTo(Duration.ofSeconds(Long.parseLong(documented.group(1))));
    }

    @Test
    void AI_거절_곡의_자동_삭제는_기본으로_꺼져_있고_거절_기간은_7일이다() throws Exception {
        releaseRunner()
                .run(context -> assertThat(
                                context.getBean(MusicProperties.class).aiRejection())
                        .isEqualTo(new MusicProperties.AiRejection(false, Duration.ofDays(7))));
    }

    /** 단위를 빠뜨린 값({@code 7}은 7ms)이면 AI가 거절한 파일의 재업로드를 막지 못한다(ADR music_upload/05 §7). */
    @ParameterizedTest
    @ValueSource(strings = {"PT0S", "-PT1S", "7", "PT0.0000001S", "PT23H59M59S"})
    void AI_거절_기간이_1일보다_짧으면_뜨지_않는다(String period) throws Exception {
        releaseRunner()
                .withPropertyValues("music.ai-rejection.period=" + period)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("music.ai-rejection.period"));
    }

    /** 아주 큰 값은 업로드의 거절 기록 조회가 DB interval로 바꾸지 못한다. */
    @ParameterizedTest
    @ValueSource(strings = {"P30DT1S", "P200000000D"})
    void AI_거절_기간이_30일보다_길면_뜨지_않는다(String period) throws Exception {
        releaseRunner()
                .withPropertyValues("music.ai-rejection.period=" + period)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("music.ai-rejection.period"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"P1D", "P30D"})
    void AI_거절_기간이_1일과_30일이면_뜬다(String period) throws Exception {
        releaseRunner()
                .withPropertyValues("music.ai-rejection.period=" + period)
                .run(context -> assertThat(context).hasNotFailed());
    }

    /** 저장소를 꺼 두면 버킷이 영구 삭제하는지 검사하지 않는다(ADR music_upload/05 §12). */
    @Test
    void AI_거절_곡의_자동_삭제를_켜고_저장소를_끄면_뜨지_않는다() throws Exception {
        releaseRunner()
                .withPropertyValues("music.ai-rejection.delete-enabled=true")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("music.ai-rejection.delete-enabled")
                        .hasMessageContaining("music.storage.enabled"));
    }

    /** 길이 설정만 넓히면 Spring이 받은 곡을 AI가 거절해 원본과 권리 서류가 지워진다(ADR music_upload/05 §3·§12). */
    @Test
    void AI_거절_곡의_자동_삭제를_켜고_길이_하한이_56초보다_짧으면_뜨지_않는다() throws Exception {
        autoDeleteRunner()
                .withPropertyValues("music.audio.min-duration=PT56S")
                .run(context -> assertThat(context).hasNotFailed());
        autoDeleteRunner()
                .withPropertyValues("music.audio.min-duration=PT55S")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("music.ai-rejection.delete-enabled")
                        .hasMessageContaining("music.audio.min-duration"));
    }

    @Test
    void AI_거절_곡의_자동_삭제를_켜고_길이_상한이_60초보다_길면_뜨지_않는다() throws Exception {
        autoDeleteRunner()
                .withPropertyValues("music.audio.max-duration=PT60S")
                .run(context -> assertThat(context).hasNotFailed());
        autoDeleteRunner()
                .withPropertyValues("music.audio.max-duration=PT61S")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("music.ai-rejection.delete-enabled")
                        .hasMessageContaining("music.audio.max-duration"));
    }

    /** 하한이 상한보다 길면 모든 업로드가 길이 검사에서 거절된다. */
    @Test
    void 길이_하한이_상한보다_길면_뜨지_않고_같으면_뜬다() throws Exception {
        releaseRunner()
                .withPropertyValues("music.audio.min-duration=PT58S", "music.audio.max-duration=PT58S")
                .run(context -> assertThat(context).hasNotFailed());
        releaseRunner()
                .withPropertyValues("music.audio.min-duration=PT60S", "music.audio.max-duration=PT56S")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("music.audio.min-duration")
                        .hasMessageContaining("music.audio.max-duration"));
    }

    @Test
    void AI_거절_곡의_자동_삭제를_끄면_길이_설정이_AI_범위_밖이어도_뜬다() throws Exception {
        releaseRunner()
                .withPropertyValues("music.audio.min-duration=PT55S", "music.audio.max-duration=PT61S")
                .run(context -> assertThat(context).hasNotFailed());
    }

    /** 5초를 넘으면 문장 상한 10초가 먼저 걸릴 수 있고, 1ms 미만이면 모든 곡 쓰기가 마감 지남이다(ADR music_upload/07 D5). */
    @ParameterizedTest
    @ValueSource(strings = {"PT5.001S", "PT11S", "PT0S", "PT0.0005S", "-PT1S"})
    void 쓰기_대기가_1ms_이상_5초_이하가_아니면_뜨지_않는다(String wait) throws Exception {
        releaseRunner()
                .withPropertyValues("music.write-wait=" + wait)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("music.write-wait"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT0.001S", "PT5S"})
    void 쓰기_대기가_1ms와_5초면_뜬다(String wait) throws Exception {
        releaseRunner()
                .withPropertyValues("music.write-wait=" + wait)
                .run(context -> assertThat(context).hasNotFailed());
    }

    /** 값이 갈라지면 잠금 대기가 DB 상한 순서(db_timeouts/00)를 벗어난다. */
    @Test
    void 쓰기_대기_최댓값은_DB_잠금_대기_최댓값과_같다() {
        assertThat(MusicProperties.MAX_WRITE_WAIT)
                .isEqualTo(ReflectionTestUtils.getField(DatabaseTimeoutValidation.class, "MAX_LOCK_TIMEOUT"));
    }

    @Test
    void 파싱_자리가_0이면_뜨지_않는다() throws Exception {
        releaseRunner()
                .withPropertyValues("music.parse-slots=0")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("music.parse-slots"));
    }

    @Test
    void 이용허락서_크기_상한이_DB가_받는_5MiB를_넘으면_뜨지_않는다() throws Exception {
        releaseRunner()
                .withPropertyValues("music.license.max-size=5242881B")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("music.license.max-size"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "music-rights-warranty:",
                "music-rights-warranty:v1234567890123456789012345678901234567890123456789012345678901234"
            })
    void 문구_버전이_비었거나_저장할_수_없게_길면_뜨지_않는다(String version) throws Exception {
        releaseRunner()
                .withPropertyValues("music.rights-warranty.version=" + version)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("music.rights-warranty.version"));
    }

    /** S2: 서명 기간은 1분 이상 10분 이하다(SSOT STORAGE-103, ADR recommendation_generation/03 D4). */
    @ParameterizedTest
    @ValueSource(strings = {"PT0S", "PT59S", "PT10M1S"})
    void 주소의_서명_기간이_1분보다_짧거나_10분보다_길면_뜨지_않는다(String ttl) throws Exception {
        releaseRunner()
                .withPropertyValues("music.playback.url-ttl=" + ttl)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("music.playback.url-ttl"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT1M", "PT10M"})
    void 주소의_서명_기간이_1분과_10분이면_뜬다(String ttl) throws Exception {
        releaseRunner()
                .withPropertyValues("music.playback.url-ttl=" + ttl)
                .run(context -> assertThat(context).hasNotFailed());
    }

    /** S1: 저장소가 꺼져 있으면 서명할 원본이 없다(ADR recommendation_generation/03 D2). */
    @Test
    void 재생을_켜고_저장소를_끄면_두_속성_이름을_알리며_뜨지_않는다() throws Exception {
        releaseRunner()
                .withPropertyValues("music.playback.enabled=true")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("music.playback.enabled")
                        .hasMessageContaining("music.storage.enabled"));
    }

    /** 곡 삭제는 저장소를 꺼도 쓰기 허가를 쓴다(ADR music_upload/09 §5). */
    @Test
    void 저장소를_꺼도_쓰기_허가가_DB_최대_연결_수보다_작지_않으면_뜨지_않는다() {
        moduleRunner(5).run(context -> assertThat(context).hasNotFailed());
        moduleRunner(1)
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasMessageContaining("music.write-permits"));
    }

    @Test
    void 쓰기_허가가_DB_최대_연결_수보다_작지_않으면_뜨지_않는다() {
        storageRunner(10)
                .withPropertyValues("music.write-permits=9")
                .run(context -> assertThat(context).hasNotFailed());
        storageRunner(10)
                .withPropertyValues("music.write-permits=10")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasMessageContaining("music.write-permits"));
    }

    @Test
    void 저장소를_켜고_쓰기_허가가_0이면_뜨지_않는다() {
        storageRunner(10)
                .withPropertyValues("music.write-permits=0")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasMessageContaining("music.write-permits"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"registration-number", "classification", "title", "holder-name"})
    void 가상_등록부를_켜고_레코드_값을_비우면_뜨지_않는다(String key) {
        demoRegistryRunner().run(context -> assertThat(context).hasNotFailed());
        demoRegistryRunner()
                .withPropertyValues("music.registry.demo." + key + "= ")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("music.registry.demo." + key));
    }

    @ParameterizedTest
    @ValueSource(strings = {"C-2026-000001", "demo-C-2026-000001", "DEMO-12345678901234567890123456"})
    void 가상_등록번호가_DEMO_접두어가_아니거나_30자를_넘으면_뜨지_않는다(String number) {
        demoRegistryRunner()
                .withPropertyValues("music.registry.demo.registration-number=" + number)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("music.registry.demo.registration-number"));
    }

    /** 뒤에 붙인 것은 차례로 공백, 줄바꿈 없는 공백(NBSP), 폭 없는 공백이다. */
    @ParameterizedTest
    @ValueSource(
            strings = {"DEMO-C-2026-000001 ", "DEMO-C-2026-000001" + (char) 0x00A0, "DEMO-C-2026-000001" + (char) 0x200B
            })
    void 가상_등록번호가_제출_값처럼_정리하면_달라지면_뜨지_않는다(String number) {
        // withPropertyValues는 값의 뒤 공백을 지우므로 property source를 직접 넣는다
        demoRegistryRunner()
                .withInitializer(context -> context.getEnvironment()
                        .getPropertySources()
                        .addFirst(new MapPropertySource(
                                "number", Map.of("music.registry.demo.registration-number", number))))
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("music.registry.demo.registration-number"));
    }

    @Test
    void 가상_분류가_음악이_아니면_뜨지_않고_공백과_정규화_차이는_받는다() {
        String decomposed = Normalizer.normalize(" 음악 ", Normalizer.Form.NFD);
        demoRegistryRunner()
                .withPropertyValues("music.registry.demo.classification=" + decomposed)
                .run(context -> assertThat(context).hasNotFailed());
        demoRegistryRunner()
                .withPropertyValues("music.registry.demo.classification=어문")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("music.registry.demo.classification"));
    }

    @Test
    void 등록부를_켜고_저장소를_끄면_뜨지_않는다() {
        demoRegistryRunner()
                .withPropertyValues("music.storage.enabled=false")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("music.storage.enabled"));
    }

    @Test
    void 목록에_없는_등록부_제공자면_뜨지_않는다() {
        demoRegistryRunner()
                .withPropertyValues("music.registry.provider=ODCLOUD")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().rootCause().hasMessageContaining("ODCLOUD"));
    }

    private static ApplicationContextRunner demoRegistryRunner() {
        return storageRunner(10)
                .withPropertyValues(
                        "music.registry.provider=DEMO",
                        "music.registry.demo.registration-number=DEMO-C-2026-000001",
                        "music.registry.demo.classification=음악",
                        "music.registry.demo.title=봄비",
                        "music.registry.demo.holder-name=가상작곡가");
    }

    private static ApplicationContextRunner storageRunner(int maximumPoolSize) {
        return moduleRunner(maximumPoolSize)
                // 실제 버킷이 없으므로 저장소는 대역이다. 시작할 때의 버킷 확인은 S3PrivateObjectStoreIntegrationTest가 본다
                .withBean(
                        "storeDouble",
                        PrivateObjectStore.class,
                        RecordingObjectStore::new,
                        definition -> definition.setPrimary(true))
                .withPropertyValues("music.storage.enabled=true", "music.storage.bucket=nsu89-test");
    }

    /** 곡 모듈 전체. 다른 모듈의 빈은 대역이고, 연결 풀은 크기만 정한다. */
    static ApplicationContextRunner moduleRunner(int maximumPoolSize) {
        HikariDataSource pool = new HikariDataSource();
        pool.setMaximumPoolSize(maximumPoolSize);
        return moduleRunner(pool);
    }

    static ApplicationContextRunner moduleRunner(HikariDataSource pool) {
        return moduleRunnerWithoutAiServerAuth(pool).withBean(AiServerAuth.class, AiServerAuth::withoutToken);
    }

    /** 서비스 토큰까지 운영 설정 클래스로 조립하는 시험이 쓴다. */
    static ApplicationContextRunner moduleRunnerWithoutAiServerAuth(HikariDataSource pool) {
        return new ApplicationContextRunner()
                .withUserConfiguration(MusicConfig.class)
                .withBean(DataSource.class, () -> pool)
                .withBean(JdbcClient.class, () -> mock(JdbcClient.class))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .withBean(ArtistWriteAccess.class, () -> mock(ArtistWriteAccess.class))
                .withBean(IdentityVerifications.class, () -> mock(IdentityVerifications.class))
                .withBean(UuidV7Generator.class, () -> mock(UuidV7Generator.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(OperatorAlertSender.class, () -> mock(OperatorAlertSender.class))
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .withBean(AppEnvironment.class, () -> AppEnvironment.DEMO);
    }

    /** 출시 기본값에 AI 거절 곡의 자동 삭제를 켠 설정. 자동 삭제는 저장소를 켜야 한다. */
    private static ApplicationContextRunner autoDeleteRunner() throws IOException {
        return releaseRunner()
                .withPropertyValues(
                        "music.ai-rejection.delete-enabled=true",
                        "music.storage.enabled=true",
                        "music.storage.bucket=nsu205-test");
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

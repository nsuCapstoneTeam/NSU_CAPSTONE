package com.nsu.capstone.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 연결 대기 예산(docs/adr/db_timeouts/01 Decision 2·3). 풀만 찬 경우에 요청 하나가 기다리는 합이 앞단 상한보다 짧아야 한다.
 */
public class DatabaseConnectionWaitBudgetTest {

    private static final String ADR = "docs/adr/db_timeouts/01_connection_wait_timeout.md";

    // 요청 하나가 DB 연결을 빌리는 횟수의 상한. 빌리는 횟수 시험이 실제 요청으로 확인한다.
    public static final int SONG_UPLOAD_BORROWS = 4;
    public static final int REGISTRATION_SUBMIT_BORROWS = 5;
    public static final int EVENT_RECOMMENDATION_BORROWS = 7;
    private static final int INSTANT_RECOMMENDATION_BORROWS = 3;
    /** 인증한 요청의 계정 조회 한 번(탈퇴 확인 WithdrawnAccountFilter). 시연 쓰기 판정(#372)도 이 조회의 결과를 쓴다. */
    public static final int ACCOUNT_CHECK = 1;
    /** 생성 잠금을 쥔 동안: 행사 추천에서 잠금 앞의 snapshot을 뺀다(ADR Rationale "예산"). */
    private static final int BORROWS_UNDER_GENERATION_LOCK = EVENT_RECOMMENDATION_BORROWS - 1;

    // 설정 파일과 코드에서 읽을 수 없는 값
    /** nginx `/api/`의 기본 proxy_read_timeout(runbook demo_deployment N4) */
    private static final Duration API_FRONT_LIMIT = Duration.ofSeconds(60);
    /** ResultTable.limitLockWait의 lock_timeout */
    private static final Duration SAVE_LOCK_WAIT = Duration.ofSeconds(3);
    /** GenerationLocks.MARGIN_OVER_AI */
    private static final Duration GENERATION_LOCK_MARGIN = Duration.ofSeconds(30);

    @Test
    void 커밋한_설정은_연결_대기_예산_여섯_줄을_모두_지킨다() throws IOException {
        assertThat(budgetViolations(committed(config("database")))).as(ADR).isEmpty();
    }

    @Test
    void 연결_대기를_2초로_늘리면_곡_업로드와_등록_정보_제출이_예산을_넘는다() throws IOException {
        Properties database = config("database");
        database.setProperty("spring.datasource.hikari.connection-timeout", "2000");

        // 합은 설정을 바꾸면 달라지므로 보지 않는다. 합은 아래 고정 입력 시험이 본다.
        assertThat(budgetViolations(committed(database)))
                .satisfiesExactly(
                        upload -> assertThat(upload).startsWith("곡 업로드:"),
                        registration -> assertThat(registration).startsWith("등록 정보 제출:"));
    }

    /** 입력은 ADR Rationale "예산"의 식에 있는 값이고, 기대하는 합은 그 표의 2초 열이다. */
    @Test
    void 예산_식은_ADR_표의_2초_열과_같은_합을_낸다() {
        BudgetInputs adrTwoSeconds = new BudgetInputs(
                Duration.ofSeconds(2), // 연결 대기
                Duration.ofSeconds(10), // 문장 상한
                Duration.ofSeconds(141), // 곡 경로의 최악 응답
                Duration.ofSeconds(150), // 곡 경로의 앞단 상한
                Duration.ofSeconds(25), // AI 마감
                Duration.ofSeconds(1), // 요청 한도의 Redis 전체 상한
                Duration.ofSeconds(1), // Redis 명령 상한
                Duration.ofSeconds(60)); // AI 등록 점유 여유

        assertThat(budgetViolations(adrTwoSeconds))
                .as(ADR)
                .satisfiesExactly(
                        upload -> assertThat(upload).contains("곡 업로드", "152000ms"),
                        registration -> assertThat(registration).contains("등록 정보 제출", "155000ms"));
    }

    /** 확인 하나가 연결 대기보다 길 수 없다. Hikari 7.0.2는 길어도 줄여 주지 않고, 받는 최솟값은 250ms다. */
    @Test
    void 연결_확인_상한은_250ms_이상이고_연결_대기_상한보다_짧다() throws IOException {
        Properties database = config("database");

        assertThat(millis(database, "spring.datasource.hikari.validation-timeout", "5000"))
                .as(ADR)
                .isGreaterThanOrEqualTo(Duration.ofMillis(250))
                .isLessThan(millis(database, "spring.datasource.hikari.connection-timeout", "30000"));
    }

    private record BudgetInputs(
            Duration connectionWait,
            Duration statementTimeout,
            Duration musicWorstResponse,
            Duration musicFrontLimit,
            Duration aiTotal,
            Duration requestLimitStep,
            Duration redisStep,
            Duration aiRegistrationMargin) {}

    private static BudgetInputs committed(Properties database) throws IOException {
        Properties music = config("music");
        Duration musicWorstResponse = duration(music, "music.parse-slot-wait")
                .plus(duration(music, "music.write-wait"))
                .plus(duration(music, "music.transaction-timeout"))
                .plus(duration(music, "music.storage.api-call-timeout"));
        Duration musicFrontLimit = (Duration) ReflectionTestUtils.getField(
                classNamed("com.nsu.capstone.music.MusicProperties"), "FRONT_PROXY_READ_TIMEOUT");
        Duration aiTotal = duration(config("recommendation-ai"), "recommendation.ai.total-timeout");
        Duration requestLimitStep = duration(config("user-request-limit"), "user-request-limit.redis-total-timeout");
        Duration redisStep = duration(config("redis"), "spring.data.redis.timeout");
        return new BudgetInputs(
                millis(database, "spring.datasource.hikari.connection-timeout", "30000"),
                statementTimeout(database),
                musicWorstResponse,
                musicFrontLimit,
                aiTotal,
                requestLimitStep,
                redisStep,
                duration(config("music-ai-registration"), "music.ai-registration.deadline-margin"));
    }

    /** 어긴 줄마다 이름과 합을 담은 설명 하나 */
    private static List<String> budgetViolations(BudgetInputs inputs) {
        Duration connectionWait = inputs.connectionWait();
        Duration musicWorstResponse = inputs.musicWorstResponse();
        Duration musicFrontLimit = inputs.musicFrontLimit();
        Duration aiTotal = inputs.aiTotal();
        Duration requestLimitStep = inputs.requestLimitStep();
        Duration redisStep = inputs.redisStep();

        List<String> violations = new ArrayList<>();
        requireShorter(
                violations,
                "곡 업로드",
                connectionWait
                        .multipliedBy(SONG_UPLOAD_BORROWS + ACCOUNT_CHECK)
                        .plus(musicWorstResponse)
                        .plus(requestLimitStep),
                musicFrontLimit);
        // Redis 두 단계: 요청 한도, 등록부 조회 횟수
        requireShorter(
                violations,
                "등록 정보 제출",
                connectionWait
                        .multipliedBy(REGISTRATION_SUBMIT_BORROWS + ACCOUNT_CHECK)
                        .plus(musicWorstResponse)
                        .plus(requestLimitStep)
                        .plus(redisStep),
                musicFrontLimit);
        // Redis 세 단계: 요청 한도, 생성 잠금 잡기와 놓기
        requireShorter(
                violations,
                "행사 추천",
                connectionWait
                        .multipliedBy(EVENT_RECOMMENDATION_BORROWS + ACCOUNT_CHECK)
                        .plus(aiTotal)
                        .plus(SAVE_LOCK_WAIT)
                        .plus(requestLimitStep)
                        .plus(redisStep.multipliedBy(2)),
                API_FRONT_LIMIT);
        requireShorter(
                violations,
                "즉시 추천",
                connectionWait
                        .multipliedBy(INSTANT_RECOMMENDATION_BORROWS + ACCOUNT_CHECK)
                        .plus(aiTotal)
                        .plus(requestLimitStep),
                API_FRONT_LIMIT);
        Duration underLock =
                connectionWait.multipliedBy(BORROWS_UNDER_GENERATION_LOCK).plus(SAVE_LOCK_WAIT);
        if (underLock.compareTo(GENERATION_LOCK_MARGIN) > 0) {
            violations.add(
                    "생성 잠금 여유: " + underLock.toMillis() + "ms는 " + GENERATION_LOCK_MARGIN.toMillis() + "ms 이하여야 한다");
        }
        requireShorter(
                violations,
                "AI 등록 점유 여유",
                connectionWait.plus(inputs.statementTimeout()),
                inputs.aiRegistrationMargin());
        return violations;
    }

    private static void requireShorter(List<String> violations, String name, Duration sum, Duration limit) {
        if (sum.compareTo(limit) >= 0) {
            violations.add(name + ": " + sum.toMillis() + "ms는 " + limit.toMillis() + "ms보다 작아야 한다");
        }
    }

    private static Duration statementTimeout(Properties database) {
        Matcher statement = Pattern.compile("-c statement_timeout=(\\d+m?s)")
                .matcher(database.getProperty("spring.datasource.hikari.data-source-properties.options", ""));
        assertThat(statement.find()).as("options의 statement_timeout. %s", ADR).isTrue();
        return DurationStyle.detectAndParse(statement.group(1));
    }

    /** 설정이 없으면 Hikari 기본값(ms)이 걸린다. */
    private static Duration millis(Properties properties, String key, String hikariDefault) {
        return Duration.ofMillis(Long.parseLong(properties.getProperty(key, hikariDefault)));
    }

    /** 자리표시자({@code ${NAME:기본값}})는 환경 변수 없이 파일의 기본값으로 푼다. */
    private static Duration duration(Properties properties, String key) {
        MutablePropertySources sources = new MutablePropertySources();
        sources.addLast(new PropertiesPropertySource("file", properties));
        String value = new PropertySourcesPropertyResolver(sources).getProperty(key);
        assertThat(value).as(key).isNotNull();
        return DurationStyle.detectAndParse(value);
    }

    private static Class<?> classNamed(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException exception) {
            throw new IllegalStateException("클래스를 찾지 못했다: " + name, exception);
        }
    }

    private static Properties config(String name) throws IOException {
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(Path.of("src/main/resources/config", name + ".properties"))) {
            properties.load(reader);
        }
        return properties;
    }
}

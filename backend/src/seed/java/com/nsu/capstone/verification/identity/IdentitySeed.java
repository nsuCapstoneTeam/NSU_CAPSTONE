package com.nsu.capstone.verification.identity;

import com.nsu.capstone.NsuCapstoneApplication;
import java.io.BufferedReader;
import java.io.Console;
import java.io.IOError;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.config.ScheduledTaskHolder;

/**
 * Mock 본인확인 시드 진입점. 서버 jar에는 들어가지 않고, 같은 빌드의 시드 jar로 시연 서버 안에서 실행한다(ADR identity_verification/01).
 *
 * <p>서블릿 컨텍스트를 {@code server.port=-1}로 띄워 HTTP 포트를 열지 않고, Flyway를 끈다(스키마는 같은 버전의 서버가 이미 올렸다). 기록은 HTTP와 같은 시작→완료
 * 서비스 경로를 Mock 제공자로 지나가 쓴다. 대상 계정(이메일)과 이름은 표준입력으로만 받는다. 환경 변수와 명령행 인수는 읽지 않는다. 환경 변수는 컨테이너 설정과
 * {@code /proc/<pid>/environ}에, 인수는 프로세스 목록에 남기 때문이다.
 */
public final class IdentitySeed {

    private static final Logger log = LoggerFactory.getLogger(IdentitySeed.class);

    private IdentitySeed() {}

    public static void main(String[] args) {
        System.exit(run());
    }

    static int run() {
        if (refusesTerminalInput()) {
            return 2;
        }
        SeedInput input = readInput();
        if (input == null) {
            log.error("표준입력에서 이메일과 이름 두 줄을 읽지 못했다");
            return 2;
        }
        if (hasUndecodableInput(input.email()) || hasUndecodableInput(input.name())) {
            log.error("UTF-8로 읽을 수 없는 바이트가 있다");
            return 2;
        }
        String email = input.email();
        if (email.isBlank()) {
            log.error("이메일이 비어 있다");
            return 2;
        }
        IdentityName name;
        try {
            name = IdentityName.of(input.name());
        } catch (IllegalArgumentException invalid) {
            log.error("이름 형식이 올바르지 않다");
            return 2;
        }

        SpringApplication application = new SpringApplication(NsuCapstoneApplication.class);
        MockIdentityVerificationProvider mock = MockIdentityVerificationProvider.alwaysVerifiedAs(name);
        application.addInitializers(context -> ((GenericApplicationContext) context)
                .registerBean(
                        "seedMockIdentityVerificationProvider",
                        IdentityVerificationProvider.class,
                        () -> mock,
                        definition -> definition.setPrimary(true)));
        // 주 웹서버와 actuator 관리 서버가 실제로 연 포트. 둘 다 -1로 막지만, 막지 못했을 때 알아채려고 이벤트로 모은다.
        List<Integer> openedPorts = new CopyOnWriteArrayList<>();
        application.addListeners((ApplicationListener<WebServerInitializedEvent>) event -> {
            int port = event.getWebServer().getPort();
            if (port > 0) {
                openedPorts.add(port);
            }
        });
        // 명령행 인수는 환경 변수(SERVER_PORT, MANAGEMENT_SERVER_PORT)와 application.properties의 spring.flyway.enabled보다
        // 우선한다. setDefaultProperties는 우선순위가 가장 낮아 이들에 밀린다.
        // --app.scheduling.enabled=false는 예약 작업(@Scheduled)을 하나도 등록하지 않게 한다. 등록되면 시드 프로세스가 서버와 같은 시각에 그 작업을 돌린다.
        try (ConfigurableApplicationContext context = application.run(
                "--server.port=-1",
                "--management.server.port=-1",
                "--spring.flyway.enabled=false",
                "--app.scheduling.enabled=false")) {
            return seed(context, email.strip().toLowerCase(Locale.ROOT), openedPorts);
        }
    }

    /**
     * 터미널에 친 값을 안전하게 읽을 수 없는 실행이면 이유를 알리고 true를 돌려준다. 회차 시드도 같은 판정을 쓴다(ADR demo_environment/03 §3).
     *
     * <p>터미널 콘솔은 친 글자를 {@code stdin.encoding}으로 읽는다. UTF-8이 아니면 한글이 다른 글자로 바뀌고, 바뀐 이름은 실명 형식을 통과해 저장된다. 출력만 돌리면 터미널
     * 콘솔이 없어지고, 그대로 읽으면 직접 친 값이 화면에 보인다. 파이프 입력은 UTF-8로 읽으므로 어느 쪽에도 해당하지 않는다.
     */
    public static boolean refusesTerminalInput() {
        Console console = System.console();
        if (console != null && console.isTerminal()) {
            if (StandardCharsets.UTF_8.equals(Charset.forName(System.getProperty("stdin.encoding"), null))) {
                return false;
            }
            // 로캘 때문에 한글이 깨져 보여도 옵션은 읽히게 ASCII로 적는다
            System.err.println("터미널 입력 인코딩이 UTF-8이 아니라 아무것도 읽지 않는다. java에 다음 옵션을 붙여 다시 실행한다 "
                    + "-Dstdin.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8");
            return true;
        }
        if (!standardInputIsTerminal()) {
            return false;
        }
        System.err.println("입력을 화면에서 가릴 수 없어 아무것도 읽지 않는다. 출력을 돌리지 않고 다시 실행한다");
        return true;
    }

    /** UTF-8로 읽을 수 없는 바이트는 오류 없이 대체 문자(U+FFFD)로 바뀐다. 그런 값은 입력과 다르다. 회차 시드도 같은 판정을 쓴다(ADR demo_environment/03 §3). */
    public static boolean hasUndecodableInput(String value) {
        return value.indexOf(0xFFFD) >= 0;
    }

    /** 표준입력을 물려받은 {@code test -t 0}의 종료 코드로 본다. 확인하지 못하면 터미널로 여긴다. */
    private static boolean standardInputIsTerminal() {
        try {
            return new ProcessBuilder("test", "-t", "0")
                            .redirectInput(ProcessBuilder.Redirect.INHERIT)
                            .start()
                            .waitFor()
                    == 0;
        } catch (IOException unavailable) {
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return true;
        }
    }

    /**
     * 터미널이면 프롬프트를 보이고 이름은 화면에 보이지 않게 읽는다. 터미널이 아니면(파이프, {@code docker run -i}) 표준입력 첫 줄을 이메일, 둘째 줄을 이름으로 읽는다.
     * 두 줄을 다 읽지 못하면 null이다. 읽은 값은 로그에 남기지 않는다.
     */
    private static SeedInput readInput() {
        Console console = System.console();
        try {
            if (console != null && console.isTerminal()) {
                String email = console.readLine("이메일: ");
                char[] typed = console.readPassword("이름: ");
                if (email == null || typed == null) {
                    return null;
                }
                try {
                    return new SeedInput(email, new String(typed));
                } finally {
                    Arrays.fill(typed, '\0');
                }
            }
            BufferedReader lines = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            String email = lines.readLine();
            String name = lines.readLine();
            return email == null || name == null ? null : new SeedInput(email, name);
        } catch (IOException | IOError unreadable) {
            return null;
        }
    }

    /** 표준입력에서 읽은 이메일과 이름. 값이므로 문자열로 만들거나 로그에 싣지 않는다. */
    private record SeedInput(String email, String name) {
        @Override
        public String toString() {
            return "SeedInput[****]";
        }
    }

    private static int seed(ConfigurableApplicationContext context, String email, List<Integer> openedPorts) {
        if (!openedPorts.isEmpty()) {
            log.error("HTTP 포트가 열려 있다. 시드는 주 서버와 관리 서버 어느 포트도 열지 않아야 한다");
            return 4;
        }
        log.info("HTTP 포트를 열지 않았다(server.port=-1, management.server.port=-1)");

        long scheduledTasks = context.getBeansOfType(ScheduledTaskHolder.class).values().stream()
                .mapToLong(holder -> holder.getScheduledTasks().size())
                .sum();
        if (scheduledTasks > 0) {
            log.error("예약 작업이 {}개 등록돼 있다. 시드는 어떤 예약 작업도 등록하지 않아야 한다", scheduledTasks);
            return 5;
        }
        log.info("예약 작업을 등록하지 않았다");

        UUID userId = context.getBean(JdbcClient.class)
                .sql("SELECT id FROM users WHERE email = :email AND role = 'ARTIST'")
                .param("email", email)
                .query(UUID.class)
                .optional()
                .orElse(null);
        if (userId == null) {
            log.error("시드 대상 아티스트를 찾을 수 없다");
            return 3;
        }

        return createMock(
                context.getBean(IdentityVerificationService.class),
                context.getBean(IdentityVerificationRepository.class),
                context.getBean(Clock.class),
                userId);
    }

    /**
     * HTTP와 같은 시작→완료 서비스 경로로 MOCK 기록을 만든다. 완료는 기록이 이미 있으면 출처를 보지 않고 성공을 돌려주므로(시작과 완료 사이에 같은 계정의 다른 본인확인이
     * 먼저 확정된 경우), 저장된 기록이 이번 시도로 만든 MOCK일 때만 성공(0)으로 끝낸다.
     */
    static int createMock(
            IdentityVerificationService service, IdentityVerificationRepository repository, Clock clock, UUID userId) {
        IdentityVerificationId attemptId;
        try {
            attemptId = IdentityVerificationId.parse(service.start(userId).identityVerificationId());
            service.complete(userId, attemptId, clock.instant());
        } catch (IdentityVerificationException failure) {
            log.error("Mock 본인확인을 만들지 못했다. 이유: {}", failure.getReason());
            return 3;
        }
        StoredVerification stored = repository.findVerification(userId).orElse(null);
        if (stored == null
                || stored.source() != IdentitySource.MOCK
                || !stored.attemptId().equals(attemptId)) {
            log.error("다른 본인확인이 먼저 확정돼 Mock 기록을 만들지 못했다. 저장된 출처: {}", stored == null ? "없음" : stored.source());
            return 3;
        }
        log.info("Mock 본인확인을 만들었다. 출처: {}", IdentitySource.MOCK);
        return 0;
    }
}

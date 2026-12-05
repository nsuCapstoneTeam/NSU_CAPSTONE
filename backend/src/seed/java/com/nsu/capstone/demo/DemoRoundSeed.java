package com.nsu.capstone.demo;

import com.nsu.capstone.NsuCapstoneApplication;
import com.nsu.capstone.artist.profile.ArtistProfiles;
import com.nsu.capstone.artist.profile.DemoArtistProfileSeed;
import com.nsu.capstone.artist.schedule.ArtistSchedules;
import com.nsu.capstone.artist.schedule.DemoArtistScheduleSeed;
import com.nsu.capstone.event.application.EventRegistrationService;
import com.nsu.capstone.event.domain.EventContent;
import com.nsu.capstone.event.domain.EventType;
import com.nsu.capstone.event.domain.Genre;
import com.nsu.capstone.event.domain.Visibility;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.identity.application.AccountWriteAccess;
import com.nsu.capstone.identity.application.SignupPersistenceService;
import com.nsu.capstone.identity.application.UserIdGenerator;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.presentation.dto.CreateEventPartnerSignupSessionRequest;
import com.nsu.capstone.identity.signup.SignupIdentityNormalizer;
import com.nsu.capstone.identity.signup.SignupTermsConsent;
import com.nsu.capstone.identity.verification.terms.RequiredTermsPolicy;
import com.nsu.capstone.identity.verification.terms.TermVersion;
import com.nsu.capstone.partner.profile.application.EventPartnerProfileService;
import com.nsu.capstone.partner.profile.application.ProfileContent;
import com.nsu.capstone.verification.identity.IdentitySeed;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.io.BufferedReader;
import java.io.Console;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 시연 회차 시드 진입점. 서버 jar에는 들어가지 않고, 같은 빌드의 시드 jar로 시연 서버 안에서 회차마다 한 번 실행한다(ADR demo_environment/03).
 *
 * <p>실행: {@code java -Dloader.main=com.nsu.capstone.demo.DemoRoundSeed -cp <시드 jar>
 * org.springframework.boot.loader.launch.PropertiesLauncher}
 */
public final class DemoRoundSeed {

    private static final Logger log = LoggerFactory.getLogger(DemoRoundSeed.class);

    private static final String PHONE = "01000000000";
    private static final String AGREEMENT = "동의";
    private static final String REGION = "11440";
    // shortcut: 행사 날짜 고정(2027-06-26). 그 뒤에도 시드를 쓰면 날짜를 바꾼다.
    private static final LocalDate EVENT_DATE = LocalDate.of(2027, 6, 26);

    private DemoRoundSeed() {}

    public static void main(String[] args) {
        System.exit(run());
    }

    /** {@code additions}는 테스트용 main이 시계를 고정할 때만 넘긴다. 운영 진입점은 아무것도 넘기지 않는다. */
    static int run(ApplicationContextInitializer<?>... additions) {
        Input input = openInput();
        if (input == null) {
            return 2;
        }
        Accounts accounts;
        try (ValidatorFactory validation = Validation.buildDefaultValidatorFactory()) {
            Validator validator = validation.getValidator();
            accounts = new Accounts(
                    login("A", input, validator),
                    login("A'", input, validator),
                    login("B", input, validator),
                    login("EVENT_PARTNER", input, validator));
        } catch (InputRejected rejected) {
            log.error(rejected.getMessage());
            return 2;
        }
        SpringApplication application = new SpringApplication(NsuCapstoneApplication.class);
        application.addInitializers(additions);
        // 주 웹서버와 actuator 관리 서버가 실제로 연 포트. 둘 다 -1로 막지만, 막지 못했을 때 알아채려고 이벤트로 모은다.
        List<Integer> openedPorts = new CopyOnWriteArrayList<>();
        application.addListeners((ApplicationListener<WebServerInitializedEvent>) event -> {
            int port = event.getWebServer().getPort();
            if (port > 0) {
                openedPorts.add(port);
            }
        });
        // 서블릿 컨텍스트를 포트 없이 띄우고 Flyway와 예약 작업을 끈다. 이유는 IdentitySeed와 같다.
        try (ConfigurableApplicationContext context = application.run(
                "--server.port=-1",
                "--management.server.port=-1",
                "--spring.flyway.enabled=false",
                "--app.scheduling.enabled=false")) {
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
            return seed(context, accounts, input);
        }
    }

    private static int seed(ApplicationContext context, Accounts accounts, Input input) {
        RequiredTermsPolicy terms = context.getBean(RequiredTermsPolicy.class);
        // 동의 입력은 사람을 기다리므로 트랜잭션을 열기 전에 끝낸다(§5)
        List<TermVersion> agreed = new ArrayList<>();
        for (TermVersion term : terms.requiredTerms().stream()
                .sorted(Comparator.comparing(TermVersion::id))
                .toList()) {
            String answer =
                    input.consent("약관 " + term.id() + " (버전 " + term.version() + ")에 동의하면 '" + AGREEMENT + "'를 입력한다:");
            if (answer == null || !AGREEMENT.equals(answer.strip())) {
                log.error("필수 약관에 모두 동의해야 한다");
                return 2;
            }
            agreed.add(term);
        }
        // 동의 시각은 마지막 동의를 받은 때다(§9)
        SignupTermsConsent consent =
                terms.accept(agreed, context.getBean(Clock.class).instant());
        Round round;
        try {
            // 모든 쓰기는 savepoint 없는 트랜잭션 하나다. 중간에 실패하면 아무것도 남지 않는다(ADR demo_environment/03 §5)
            round = new TransactionTemplate(context.getBean(PlatformTransactionManager.class))
                    .execute(status -> createRound(context, accounts, consent));
        } catch (BusinessException rejected) {
            log.error("시연 회차를 만들지 못했다. 오류 코드: {}", rejected.getErrorCode());
            return 3;
        } catch (RoundRejected rejected) {
            log.error(rejected.getMessage());
            return 3;
        }
        // 콘솔 로그는 JSON이라, 옮겨 적을 값은 키로 시작하는 줄로 따로 찍는다(ADR demo_environment/03 §7)
        System.out.println("artistAId=" + round.artistA());
        System.out.println("artistAReserveId=" + round.reserve());
        System.out.println("artistBId=" + round.artistB());
        System.out.println("eventPartnerId=" + round.partner());
        System.out.println("privateEventId=" + round.privateEvent());
        System.out.println("publicEventId=" + round.publicEvent());
        return 0;
    }

    private static Round createRound(ApplicationContext context, Accounts accounts, SignupTermsConsent consent) {
        // 첫 문장이다. 정지·탈퇴 트랜잭션이 계정 행을 잡고 있어도 3초만 기다린다(§4)
        context.getBean(JdbcClient.class).sql("SET LOCAL lock_timeout = '3s'").update();
        // 저장 전 확인은 같은 트랜잭션에서 첫 쓰기 전에 한다(§4)
        for (Login artist : List.of(accounts.artistA(), accounts.reserve(), accounts.artistB())) {
            if (findUserId(context, artist).isPresent()) {
                throw new RoundRejected("이미 계정이 있는 이메일이다. 자리: " + artist.slot());
            }
        }
        Optional<UUID> existingPartner = findUserId(context, accounts.partner());
        existingPartner.ifPresent(partnerId -> requireReusablePartner(context, partnerId, accounts.partner()));
        UUID artistA = createUser(context, accounts.artistA(), User::createArtist, consent);
        UUID reserve = createUser(context, accounts.reserve(), User::createArtist, consent);
        UUID artistB = createUser(context, accounts.artistB(), User::createArtist, consent);
        UUID partner = existingPartner.orElseGet(
                () -> createUser(context, accounts.partner(), User::createEventPartner, consent));
        createArtistProfile(context, artistA, "시연 아티스트 A");
        createArtistProfile(context, reserve, "시연 아티스트 A 예비");
        savePartnerProfile(context, partner);
        return new Round(
                artistA,
                reserve,
                artistB,
                partner,
                registerEvent(context, partner, "[시연] 비공개 캠퍼스 공연", Visibility.PRIVATE),
                registerEvent(context, partner, "[시연] 공개 캠퍼스 공연", Visibility.PUBLIC));
    }

    /** 상태 확인은 계정 행을 {@code FOR SHARE}로 잠가, 회차를 만드는 동안 정지·탈퇴가 끼어들지 못하게 한다(§4). */
    private static void requireReusablePartner(ApplicationContext context, UUID partnerId, Login login) {
        if (context.getBean(AccountWriteAccess.class).requireActive(partnerId) != UserRole.EVENT_PARTNER) {
            throw new RoundRejected("재사용할 수 없는 계정이다. 역할이 다르다. 자리: " + login.slot());
        }
        PasswordEncoder encoder = context.getBean(PasswordEncoder.class);
        // OAuth 전용 계정은 password_hash가 없어 결과가 비고, 그대로 불일치가 된다
        boolean matches = context.getBean(JdbcClient.class)
                .sql("SELECT password_hash FROM users WHERE id = :id")
                .param("id", partnerId)
                .query(String.class)
                .optional()
                .filter(hash -> encoder.matches(login.password(), hash))
                .isPresent();
        if (!matches) {
            throw new RoundRejected("재사용할 수 없는 계정이다. 비밀번호가 다르다. 자리: " + login.slot());
        }
    }

    private static UUID createUser(
            ApplicationContext context, Login login, UserFactory factory, SignupTermsConsent consent) {
        User user = factory.create(
                context.getBean(UserIdGenerator.class).generate(),
                login.email(),
                context.getBean(PasswordEncoder.class).encode(login.password()),
                PHONE);
        return context.getBean(SignupPersistenceService.class)
                .save(user, consent)
                .getId();
    }

    private static Optional<UUID> findUserId(ApplicationContext context, Login login) {
        return context.getBean(JdbcClient.class)
                .sql("SELECT id FROM users WHERE email = :email")
                .param("email", login.email())
                .query(UUID.class)
                .optional();
    }

    private static void createArtistProfile(ApplicationContext context, UUID artistId, String name) {
        DemoArtistProfileSeed.save(context.getBean(ArtistProfiles.class), artistId, name, REGION);
        DemoArtistScheduleSeed.addAvailable(context.getBean(ArtistSchedules.class), artistId, EVENT_DATE);
    }

    private static void savePartnerProfile(ApplicationContext context, UUID partnerId) {
        context.getBean(EventPartnerProfileService.class)
                .save(
                        partnerId,
                        new ProfileContent(
                                "시연 행사 담당자",
                                "시연 기획사(가상)",
                                "시연용 가상 계정입니다.",
                                List.of(EventType.CAMPUS_EVENT.name()),
                                List.of(REGION)));
    }

    /** 두 행사는 이름과 공개 범위만 다르다(ADR demo_environment/03 §6). 멱등 키는 실행마다, 행사마다 새로 만든다(§5). */
    private static UUID registerEvent(ApplicationContext context, UUID partnerId, String name, Visibility visibility) {
        EventContent content = new EventContent(
                name,
                EventType.CAMPUS_EVENT,
                EVENT_DATE.atTime(LocalTime.of(18, 0)),
                EVENT_DATE.atTime(LocalTime.of(20, 0)),
                30,
                "시연 공연장(가상)",
                REGION,
                null,
                List.of(Genre.POP, Genre.BALLAD),
                null,
                null,
                null,
                300_000,
                1_000_000,
                300,
                "시연용으로 만든 가상 행사입니다. 실제 섭외가 아닙니다.",
                visibility,
                null);
        return context.getBean(EventRegistrationService.class)
                .register(partnerId, UUID.randomUUID(), content)
                .getId();
    }

    /** 이메일은 가입 요청과 같게 정규화하고 같은 제약으로 확인한다(§3). 비밀번호는 입력 그대로 둔다. */
    private static Login login(String slot, Input input, Validator validator) {
        String typed = input.email(slot);
        String password = input.password(slot);
        if (typed == null || password == null) {
            throw new InputRejected("표준입력에서 계정 8줄을 읽지 못했다");
        }
        String email = SignupIdentityNormalizer.email(typed);
        if (!validator
                .validateValue(CreateEventPartnerSignupSessionRequest.class, "email", email)
                .isEmpty()) {
            throw new InputRejected("이메일 형식이 올바르지 않다. 자리: " + slot);
        }
        if (password.codePointCount(0, password.length()) < 16) {
            throw new InputRejected("비밀번호가 16자보다 짧다. 자리: " + slot);
        }
        // BCrypt가 받는 상한이다. 넘으면 앱을 띄운 뒤 해시에서 실패하므로 입력에서 거절한다(§3)
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new InputRejected("비밀번호가 UTF-8 72바이트를 넘는다. 자리: " + slot);
        }
        if (!password.equals(password.strip())) {
            throw new InputRejected("비밀번호 앞뒤에 공백 문자가 있다. 자리: " + slot);
        }
        return new Login(slot, email, password);
    }

    /** 터미널이면 콘솔로 묻고, 아니면 표준입력의 줄을 차례로 읽는다(§3). 아무것도 읽으면 안 되는 실행이면 null이다. */
    private static Input openInput() {
        Console console = System.console();
        if (console != null && console.isTerminal()) {
            return IdentitySeed.refusesTerminalEncoding() ? null : new TerminalInput(console);
        }
        // 출력만 돌리면 터미널 콘솔이 없어진다. 그대로 읽으면 직접 치는 비밀번호가 화면에 보인다
        if (standardInputIsTerminal()) {
            System.err.println("비밀번호를 화면에서 가릴 수 없어 아무것도 읽지 않는다. 출력을 돌리지 않고 다시 실행한다");
            return null;
        }
        // ssh·docker exec를 터미널 없이 써서 직접 치면 이 길로 온다. 시드는 그 화면을 가릴 수 없다
        System.err.println("경고: 표준입력이 터미널이 아니라 입력이 화면에 가려지지 않는다");
        return new PipedInput(new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)));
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

    /** 사람이나 파이프에서 값을 하나씩 받는다. 더 받지 못하면 null이다. */
    private interface Input {
        String email(String slot);

        String password(String slot);

        String consent(String question);
    }

    private record TerminalInput(Console console) implements Input {
        @Override
        public String email(String slot) {
            return console.readLine("%s 이메일: ", slot);
        }

        @Override
        public String password(String slot) {
            char[] typed = console.readPassword("%s 비밀번호: ", slot);
            if (typed == null) {
                return null;
            }
            try {
                return new String(typed);
            } finally {
                Arrays.fill(typed, '\0');
            }
        }

        @Override
        public String consent(String question) {
            return console.readLine("%s ", question);
        }
    }

    private record PipedInput(BufferedReader lines) implements Input {
        @Override
        public String email(String slot) {
            return line();
        }

        @Override
        public String password(String slot) {
            return line();
        }

        @Override
        public String consent(String question) {
            System.err.println(question);
            return line();
        }

        private String line() {
            try {
                return lines.readLine();
            } catch (IOException unreadable) {
                throw new UncheckedIOException(unreadable);
            }
        }
    }

    private interface UserFactory {
        User create(UUID id, String email, String passwordHash, String phone);
    }

    /** 표준입력에서 읽은 로그인 값. 문자열로 만들거나 로그에 싣지 않는다. */
    private record Login(String slot, String email, String password) {
        @Override
        public String toString() {
            return "Login[" + slot + "]";
        }
    }

    private record Accounts(Login artistA, Login reserve, Login artistB, Login partner) {
        Accounts {
            if (Stream.of(artistA, reserve, artistB, partner)
                            .map(Login::email)
                            .distinct()
                            .count()
                    < 4) {
                throw new InputRejected("네 계정의 이메일은 서로 달라야 한다");
            }
        }
    }

    /** 입력이 규칙에 맞지 않는다. 메시지는 그대로 로그에 남으므로 입력 값을 담지 않는다(§3). */
    private static final class InputRejected extends RuntimeException {
        InputRejected(String reason) {
            super(reason);
        }
    }

    /** 저장 전 확인에 걸렸다. 메시지는 그대로 로그에 남으므로 계정을 자리로만 부르고 입력 값을 담지 않는다(§3). */
    private static final class RoundRejected extends RuntimeException {
        RoundRejected(String reason) {
            super(reason);
        }
    }

    /** 커밋한 회차의 ID 6개 */
    private record Round(UUID artistA, UUID reserve, UUID artistB, UUID partner, UUID privateEvent, UUID publicEvent) {}
}

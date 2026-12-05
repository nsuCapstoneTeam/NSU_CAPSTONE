package com.nsu.capstone.demo;

import com.nsu.capstone.NsuCapstoneApplication;
import com.nsu.capstone.artist.profile.ArtistProfiles;
import com.nsu.capstone.artist.profile.DemoArtistProfileSeed;
import com.nsu.capstone.artist.schedule.ArtistSchedules;
import com.nsu.capstone.artist.schedule.DemoArtistScheduleSeed;
import com.nsu.capstone.identity.application.SignupPersistenceService;
import com.nsu.capstone.identity.application.UserIdGenerator;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.signup.SignupIdentityNormalizer;
import com.nsu.capstone.identity.signup.SignupTermsConsent;
import com.nsu.capstone.identity.verification.terms.RequiredTermsPolicy;
import com.nsu.capstone.identity.verification.terms.TermVersion;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 시연 회차 시드 진입점. 서버 jar에는 들어가지 않고, 같은 빌드의 시드 jar로 시연 서버 안에서 회차마다 한 번 실행한다(ADR demo_environment/03).
 *
 * <p>실행: {@code java -Dloader.main=com.nsu.capstone.demo.DemoRoundSeed -cp <시드 jar>
 * org.springframework.boot.loader.launch.PropertiesLauncher}
 */
public final class DemoRoundSeed {

    private static final String PHONE = "01000000000";
    private static final String REGION = "11440";
    // shortcut: 행사 날짜 고정(2027-06-26). 그 뒤에도 시드를 쓰면 날짜를 바꾼다.
    private static final LocalDate EVENT_DATE = LocalDate.of(2027, 6, 26);

    private DemoRoundSeed() {}

    public static void main(String[] args) {
        System.exit(run());
    }

    /** {@code additions}는 테스트용 main이 시계를 고정할 때만 넘긴다. 운영 진입점은 아무것도 넘기지 않는다. */
    static int run(ApplicationContextInitializer<?>... additions) {
        BufferedReader lines = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        Accounts accounts = new Accounts(
                new Login(line(lines), line(lines)),
                new Login(line(lines), line(lines)),
                new Login(line(lines), line(lines)),
                new Login(line(lines), line(lines)));
        SpringApplication application = new SpringApplication(NsuCapstoneApplication.class);
        application.addInitializers(additions);
        // 서블릿 컨텍스트를 포트 없이 띄우고 Flyway와 예약 작업을 끈다. 이유는 IdentitySeed와 같다.
        try (ConfigurableApplicationContext context = application.run(
                "--server.port=-1",
                "--management.server.port=-1",
                "--spring.flyway.enabled=false",
                "--app.scheduling.enabled=false")) {
            return seed(context, accounts);
        }
    }

    private static int seed(ApplicationContext context, Accounts accounts) {
        RequiredTermsPolicy terms = context.getBean(RequiredTermsPolicy.class);
        SignupTermsConsent consent = terms.accept(
                new ArrayList<TermVersion>(terms.requiredTerms()),
                context.getBean(Clock.class).instant());
        UUID artistA = createUser(context, accounts.artistA(), User::createArtist, consent);
        UUID reserve = createUser(context, accounts.reserve(), User::createArtist, consent);
        UUID artistB = createUser(context, accounts.artistB(), User::createArtist, consent);
        UUID partner = createUser(context, accounts.partner(), User::createEventPartner, consent);
        createArtistProfile(context, artistA, "시연 아티스트 A");
        createArtistProfile(context, reserve, "시연 아티스트 A 예비");
        // 콘솔 로그와 섞이므로 키로 시작하는 줄을 따로 찍는다(ADR demo_environment/03 §7)
        System.out.println("artistAId=" + artistA);
        System.out.println("artistAReserveId=" + reserve);
        System.out.println("artistBId=" + artistB);
        System.out.println("eventPartnerId=" + partner);
        return 0;
    }

    private static UUID createUser(
            ApplicationContext context, Login login, UserFactory factory, SignupTermsConsent consent) {
        User user = factory.create(
                context.getBean(UserIdGenerator.class).generate(),
                SignupIdentityNormalizer.email(login.email()),
                context.getBean(PasswordEncoder.class).encode(login.password()),
                PHONE);
        return context.getBean(SignupPersistenceService.class).save(user, consent).getId();
    }

    private static void createArtistProfile(ApplicationContext context, UUID artistId, String name) {
        DemoArtistProfileSeed.save(context.getBean(ArtistProfiles.class), artistId, name, REGION);
        DemoArtistScheduleSeed.addAvailable(context.getBean(ArtistSchedules.class), artistId, EVENT_DATE);
    }

    private static String line(BufferedReader lines) {
        try {
            return lines.readLine();
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    private interface UserFactory {
        User create(UUID id, String email, String passwordHash, String phone);
    }

    /** 표준입력에서 읽은 로그인 값. 문자열로 만들거나 로그에 싣지 않는다. */
    private record Login(String email, String password) {
        @Override
        public String toString() {
            return "Login[****]";
        }
    }

    private record Accounts(Login artistA, Login reserve, Login artistB, Login partner) {}
}

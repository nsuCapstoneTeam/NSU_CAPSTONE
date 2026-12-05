package com.nsu.capstone.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.event.application.CanViewPrivateEvent;
import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.event.repository.EventRepository;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.redis.autoconfigure.DataRedisConnectionDetails;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.security.crypto.password.PasswordEncoder;

/** 같은 빌드의 시드 jar로 시연 회차를 만든다(ADR demo_environment/03). */
class DemoRoundSeedJarIntegrationTest extends EventIntegrationTestBase {

    /** 고정 시계의 시각: 시연 서버 점검 회차 날인 2026-12-10 10:00 (Asia/Seoul) */
    private static final String SEED_NOW = "2026-12-10T01:00:00Z";

    private static final List<String> ACCOUNTS = List.of(
            "Seed.Artist-A+R1@Example.com",
            "test-only-password-artist-a",
            "seed.reserve+r1@example.com",
            "test-only-password-reserve",
            "seed.artist-b+r1@example.com",
            "test-only-password-artist-b",
            "seed.host@example.com",
            "test-only-password-host");

    /** 다음 회차: A·A'·B는 새 주소이고 EVENT_PARTNER는 같은 값이다. */
    private static final List<String> NEXT_ROUND = List.of(
            "seed.artist-a+r2@example.com",
            "test-only-password-artist-a",
            "seed.reserve+r2@example.com",
            "test-only-password-reserve",
            "seed.artist-b+r2@example.com",
            "test-only-password-artist-b",
            "seed.host@example.com",
            "test-only-password-host");

    private static final List<String> CONSENTS = List.of("동의", "동의", "동의", "동의");

    /** 가짜 터미널 드라이버. 프롬프트가 나오면 짝지은 값을 친다. 비밀번호는 에코가 꺼진 뒤에 쳐야 하므로 프롬프트 뒤에 잠깐 기다린다. */
    private static final String TERMINAL_DRIVER = """
            import os, pty, select, subprocess, sys, time
            typed = sys.stdin.buffer.read().split(b"\\n")
            steps = [(typed[i], typed[i + 1]) for i in range(0, len(typed) - 1, 2)]
            mode, command = sys.argv[1], sys.argv[2:]
            master, slave = pty.openpty()
            output = slave if mode == "terminal" else subprocess.PIPE
            child = subprocess.Popen(command, stdin=slave, stdout=output, stderr=output, close_fds=True, start_new_session=True)
            os.close(slave)
            if mode != "terminal":
                try:
                    out, err = child.communicate(timeout=110)
                except subprocess.TimeoutExpired:
                    child.kill()
                    out, err = child.communicate()
                sys.stdout.buffer.write(out)
                sys.stderr.buffer.write(err)
                sys.exit(child.returncode)
            seen, mark, step, deadline = b"", 0, 0, time.time() + 110
            while time.time() < deadline:
                ready, _, _ = select.select([master], [], [], 0.2)
                if ready:
                    try:
                        chunk = os.read(master, 4096)
                    except OSError:
                        break
                    if not chunk:
                        break
                    seen += chunk
                if step < len(steps) and steps[step][0] in seen[mark:]:
                    mark = len(seen)
                    time.sleep(0.5)
                    os.write(master, steps[step][1] + b"\\n")
                    step += 1
                elif not ready and child.poll() is not None:
                    break
            if child.poll() is None:
                child.kill()
            code = child.wait()
            sys.stdout.buffer.write(seen)
            sys.stdout.flush()
            sys.exit(code)
            """;

    @TempDir
    private Path directory;

    @Autowired
    private JdbcConnectionDetails database;

    @Autowired
    private DataRedisConnectionDetails redis;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private CanViewPrivateEvent canViewPrivateEvent;

    /** 다음 테스트 클래스가 users를 지울 수 있게, users를 참조하는 행 가운데 이 테스트가 만드는 것을 지운다. */
    @AfterEach
    void deleteSeededRows() {
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
        jdbcTemplate.update("DELETE FROM events");
        jdbcTemplate.update("DELETE FROM artist_schedules");
        jdbcTemplate.update("DELETE FROM artist_profiles");
        jdbcTemplate.update("DELETE FROM event_partner_profiles");
        jdbcTemplate.update("DELETE FROM user_terms_agreements");
    }

    @Test
    void 파이프_입력과_동의_네_줄로_계정_네_개와_약관_동의를_만들고_ID를_출력한다() throws Exception {
        SeedRun run = seedAt(SEED_NOW, ACCOUNTS, CONSENTS);

        assertThat(run.exitCode()).as(run.output()).isZero();
        assertAccount(run, "artistAId", "seed.artist-a+r1@example.com", ACCOUNTS.get(1), "ARTIST");
        assertAccount(run, "artistAReserveId", ACCOUNTS.get(2), ACCOUNTS.get(3), "ARTIST");
        assertAccount(run, "artistBId", ACCOUNTS.get(4), ACCOUNTS.get(5), "ARTIST");
        assertAccount(run, "eventPartnerId", ACCOUNTS.get(6), ACCOUNTS.get(7), "EVENT_PARTNER");
    }

    @Test
    void A와_A_예비에게만_정해진_프로필과_AVAILABLE_일정을_만든다() throws Exception {
        SeedRun run = seedAt(SEED_NOW, ACCOUNTS, CONSENTS);

        assertThat(run.exitCode()).as(run.output()).isZero();
        assertArtistProfileAndSchedule(run.id("artistAId"), "시연 아티스트 A");
        assertArtistProfileAndSchedule(run.id("artistAReserveId"), "시연 아티스트 A 예비");
        assertThat(count("SELECT count(*) FROM artist_profiles WHERE user_id = ?", run.id("artistBId")))
                .isZero();
        assertThat(count("SELECT count(*) FROM artist_schedules WHERE user_id = ?", run.id("artistBId")))
                .isZero();
        assertThat(count("SELECT count(*) FROM identity_verifications")).isZero();
    }

    private void assertArtistProfileAndSchedule(UUID artist, String name) {
        assertThat(jdbcTemplate.queryForMap("""
                        SELECT name, bio, array_to_string(artist_types, ',') AS artist_types,
                            array_to_string(genres, ',') AS genres, array_to_string(region_codes, ',') AS regions,
                            fee_min, fee_max
                        FROM artist_profiles WHERE user_id = ?
                        """, artist))
                .containsEntry("name", name)
                .containsEntry("bio", "시연용 가상 아티스트입니다.")
                .containsEntry("artist_types", "SOLO")
                .containsEntry("genres", "POP,BALLAD,ACOUSTIC")
                .containsEntry("regions", "11440")
                .containsEntry("fee_min", 300_000L)
                .containsEntry("fee_max", 700_000L);
        assertThat(jdbcTemplate.queryForList("""
                        SELECT to_char(start_at AT TIME ZONE 'Asia/Seoul', 'YYYY-MM-DD HH24:MI') || ' ~ '
                            || to_char(end_at AT TIME ZONE 'Asia/Seoul', 'YYYY-MM-DD HH24:MI') || ' ' || status
                        FROM artist_schedules WHERE user_id = ?
                        """, String.class, artist))
                .containsExactly("2027-06-26 12:00 ~ 2027-06-26 23:00 AVAILABLE");
    }

    @Test
    void EVENT_PARTNER_프로필과_정해진_값의_PRIVATE과_PUBLIC_행사를_하나씩_만든다() throws Exception {
        SeedRun run = seedAt(SEED_NOW, ACCOUNTS, CONSENTS);

        assertThat(run.exitCode()).as(run.output()).isZero();
        assertPartnerProfile(run.id("eventPartnerId"));
        assertEvent(run.id("privateEventId"), run.id("eventPartnerId"), "PRIVATE", "[시연] 비공개 캠퍼스 공연");
        assertEvent(run.id("publicEventId"), run.id("eventPartnerId"), "PUBLIC", "[시연] 공개 캠퍼스 공연");
        assertThat(count("SELECT count(*) FROM events WHERE event_partner_id = ?", run.id("eventPartnerId")))
                .isEqualTo(2);
    }

    private void assertPartnerProfile(UUID partnerId) {
        assertThat(jdbcTemplate.queryForMap("""
                        SELECT name, organization, bio, array_to_string(event_types, ',') AS event_types,
                            array_to_string(region_codes, ',') AS regions
                        FROM event_partner_profiles WHERE user_id = ?
                        """, partnerId))
                .containsEntry("name", "시연 행사 담당자")
                .containsEntry("organization", "시연 기획사(가상)")
                .containsEntry("bio", "시연용 가상 계정입니다.")
                .containsEntry("event_types", "CAMPUS_EVENT")
                .containsEntry("regions", "11440");
    }

    private void assertEvent(UUID eventId, UUID partnerId, String visibility, String name) {
        assertThat(jdbcTemplate.queryForMap("""
                        SELECT event_partner_id, visibility, status, name, event_type,
                            to_char(start_at AT TIME ZONE 'Asia/Seoul', 'YYYY-MM-DD HH24:MI') AS starts,
                            to_char(end_at AT TIME ZONE 'Asia/Seoul', 'YYYY-MM-DD HH24:MI') AS ends,
                            performance_minutes, venue, region_code, artist_type,
                            array_to_string(genres, ',') AS genres, mood, tempo, vocal,
                            budget_min, budget_max, expected_audience, description
                        FROM events WHERE id = ?
                        """, eventId))
                .containsEntry("event_partner_id", partnerId)
                .containsEntry("visibility", visibility)
                .containsEntry("name", name)
                .containsEntry("event_type", "CAMPUS_EVENT")
                .containsEntry("starts", "2027-06-26 18:00")
                .containsEntry("ends", "2027-06-26 20:00")
                .containsEntry("performance_minutes", 30)
                .containsEntry("venue", "시연 공연장(가상)")
                .containsEntry("region_code", "11440")
                .containsEntry("artist_type", null)
                .containsEntry("genres", "POP,BALLAD")
                .containsEntry("mood", null)
                .containsEntry("tempo", null)
                .containsEntry("vocal", null)
                .containsEntry("budget_min", 300_000L)
                .containsEntry("budget_max", 1_000_000L)
                .containsEntry("expected_audience", 300)
                .containsEntry("description", "시연용으로 만든 가상 행사입니다. 실제 섭외가 아닙니다.");
    }

    @Test
    void A와_A_예비가_본인확인을_마치면_운영_판정으로_PRIVATE_행사를_본다() throws Exception {
        SeedRun run = seedAt(SEED_NOW, ACCOUNTS, CONSENTS);
        assertThat(run.exitCode()).as(run.output()).isZero();
        Event privateEvent = eventRepository.findById(run.id("privateEventId")).orElseThrow();

        for (String key : List.of("artistAId", "artistAReserveId")) {
            UUID artist = run.id(key);
            verifyIdentity(artist);

            assertThat(canViewPrivateEvent.canView(privateEvent, artist))
                    .as(key)
                    .isTrue();
        }
    }

    @Test
    void 다음_회차는_EVENT_PARTNER를_재사용하고_프로필을_다시_저장하며_행사를_새로_만든다() throws Exception {
        SeedRun first = seedAt(SEED_NOW, ACCOUNTS, CONSENTS);
        assertThat(first.exitCode()).as(first.output()).isZero();
        UUID partnerId = first.id("eventPartnerId");
        jdbcTemplate.update("UPDATE event_partner_profiles SET name = '바꾼 이름' WHERE user_id = ?", partnerId);

        SeedRun second = seedAt(SEED_NOW, NEXT_ROUND, CONSENTS);

        assertThat(second.exitCode()).as(second.output()).isZero();
        assertThat(second.id("eventPartnerId")).isEqualTo(partnerId);
        assertThat(second.id("privateEventId")).isNotEqualTo(first.id("privateEventId"));
        assertThat(second.id("publicEventId")).isNotEqualTo(first.id("publicEventId"));
        assertThat(count("SELECT count(*) FROM events WHERE event_partner_id = ?", partnerId))
                .isEqualTo(4);
        assertThat(count("SELECT count(*) FROM user_terms_agreements WHERE user_id = ?", partnerId))
                .isEqualTo(4);
        assertPartnerProfile(partnerId);
    }

    @Test
    void 행사_시작_1초_전의_시계에서는_회차를_만든다() throws Exception {
        SeedRun run = seedAt("2027-06-26T08:59:59Z", ACCOUNTS, CONSENTS);

        assertThat(run.exitCode()).as(run.output()).isZero();
    }

    @Test
    void 행사_시작_시각이_되면_종료_코드_3이고_계정과_프로필과_일정과_행사와_동의가_하나도_남지_않는다() throws Exception {
        SeedRun run = seedAt("2027-06-26T09:00:00Z", ACCOUNTS, CONSENTS);

        assertThat(run.exitCode()).as(run.output()).isEqualTo(3);
        assertThat(run.output()).contains("EVENT_START_IN_PAST");
        assertOnlyExistingUsers(1);
    }

    /** 위치는 입력 8줄에서 그 계정의 이메일 줄이다. */
    @ParameterizedTest(name = "{0}")
    @CsvSource({"A, 0", "A', 2", "B, 4"})
    void 이미_쓴_아티스트_이메일이면_저장하기_전에_그_자리를_알리고_종료_코드_3으로_끝난다(String slot, int line) throws Exception {
        newUser(UserRole.ARTIST, ACCOUNTS.get(line).toLowerCase(Locale.ROOT));

        SeedRun run = seed(ACCOUNTS, CONSENTS);

        assertThat(run.exitCode()).as(run.output()).isEqualTo(3);
        assertThat(run.output()).contains("이미 계정이 있는 이메일이다. 자리: " + slot + "\"");
        assertOnlyExistingUsers(2);
    }

    @Test
    void EVENT_PARTNER_이메일의_계정이_ARTIST면_종료_코드_3이고_아무것도_남지_않는다() throws Exception {
        existingAccount(UserRole.ARTIST, ACCOUNTS.get(7));

        SeedRun run = seed(ACCOUNTS, CONSENTS);

        assertThat(run.exitCode()).as(run.output()).isEqualTo(3);
        assertOnlyExistingUsers(2);
    }

    @Test
    void 재사용할_EVENT_PARTNER의_비밀번호가_다르면_종료_코드_3이고_아무것도_남지_않는다() throws Exception {
        existingAccount(UserRole.EVENT_PARTNER, "test-only-password-other");

        SeedRun run = seed(ACCOUNTS, CONSENTS);

        assertThat(run.exitCode()).as(run.output()).isEqualTo(3);
        assertThat(run.output()).contains("비밀번호가 다르다. 자리: EVENT_PARTNER");
        assertOnlyExistingUsers(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUSPENDED", "WITHDRAWN"})
    void 재사용할_EVENT_PARTNER가_ACTIVE가_아니면_종료_코드_3이고_아무것도_남지_않는다(String status) throws Exception {
        User partner = existingAccount(UserRole.EVENT_PARTNER, ACCOUNTS.get(7));
        jdbcTemplate.update("UPDATE users SET status = ? WHERE id = ?", status, partner.getId());

        SeedRun run = seed(ACCOUNTS, CONSENTS);

        assertThat(run.exitCode()).as(run.output()).isEqualTo(3);
        assertOnlyExistingUsers(2);
    }

    @Test
    void 비밀번호가_없는_OAuth_전용_EVENT_PARTNER는_재사용하지_않고_종료_코드_3이다() throws Exception {
        newUser(UserRole.EVENT_PARTNER, ACCOUNTS.get(6));
        jdbcTemplate.update("UPDATE users SET password_hash = NULL WHERE email = ?", ACCOUNTS.get(6));

        SeedRun run = seed(ACCOUNTS, CONSENTS);

        assertThat(run.exitCode()).as(run.output()).isEqualTo(3);
        assertOnlyExistingUsers(2);
    }

    @Test
    void EVENT_PARTNER를_정지하는_트랜잭션과_겹치면_그_커밋을_기다렸다가_종료_코드_3이고_아무것도_남지_않는다() throws Exception {
        User partner = existingAccount(UserRole.EVENT_PARTNER, ACCOUNTS.get(7));

        try (Connection suspending = uncommittedSuspension(partner.getId())) {
            CompletableFuture<SeedRun> running = seedInBackground();
            awaitLockWait(running);
            suspending.commit();

            SeedRun run = running.get(120, TimeUnit.SECONDS);
            assertThat(run.exitCode()).as(run.output()).isEqualTo(3);
        }
        assertOnlyExistingUsers(2);
    }

    @Test
    void 잠금이_풀리지_않으면_기다림을_포기하고_0이_아닌_코드로_끝나며_아무것도_남지_않는다() throws Exception {
        User partner = existingAccount(UserRole.EVENT_PARTNER, ACCOUNTS.get(7));

        try (Connection suspending = uncommittedSuspension(partner.getId())) {
            CompletableFuture<SeedRun> running = seedInBackground();
            awaitLockWait(running);
            long waitingSince = System.nanoTime();
            while (lockWaiters() > 0) {
                Thread.sleep(20);
            }

            // 서버 설정의 statement_timeout(10초)이 아니라 lock_timeout(3초)에서 끊긴다
            assertThat(Duration.ofNanos(System.nanoTime() - waitingSince)).isLessThan(Duration.ofSeconds(7));
            SeedRun run = running.get(120, TimeUnit.SECONDS);
            assertThat(run.exitCode()).as(run.output()).isNotZero();
        }
        assertOnlyExistingUsers(2);
    }

    /** 계정을 SUSPENDED로 바꾸고 커밋하지 않은 연결. 닫으면 커밋하지 않은 변경은 버려진다. */
    private Connection uncommittedSuspension(UUID userId) throws SQLException {
        Connection connection =
                DriverManager.getConnection(database.getJdbcUrl(), database.getUsername(), database.getPassword());
        connection.setAutoCommit(false);
        try (PreparedStatement suspend =
                connection.prepareStatement("UPDATE users SET status = 'SUSPENDED' WHERE id = ?")) {
            suspend.setObject(1, userId);
            assertThat(suspend.executeUpdate()).isOne();
        }
        return connection;
    }

    private CompletableFuture<SeedRun> seedInBackground() {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return seed(ACCOUNTS, CONSENTS);
            } catch (IOException | InterruptedException failed) {
                throw new IllegalStateException(failed);
            }
        });
    }

    private void awaitLockWait(Future<?> running) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        while (lockWaiters() == 0) {
            assertThat(running.isDone() || System.nanoTime() > deadline)
                    .as("시드가 계정 행의 잠금을 기다리지 않았다")
                    .isFalse();
            Thread.sleep(20);
        }
    }

    @Test
    void 계정_입력이_8줄보다_적으면_앱을_띄우지_않고_종료_코드_2로_끝난다() throws Exception {
        SeedRun run = seed(ACCOUNTS.subList(0, 7), List.of());

        assertRejectedInput(run, "표준입력에서 계정 8줄을 읽지 못했다");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "seed.reserve.example.com"})
    void 이메일이_가입_형식이_아니면_앱을_띄우지_않고_종료_코드_2로_끝난다(String email) throws Exception {
        SeedRun run = seed(accountsWith(2, email), CONSENTS);

        assertRejectedInput(run, "이메일 형식이 올바르지 않다. 자리: A'");
    }

    @Test
    void 비밀번호가_15자면_앱을_띄우지_않고_종료_코드_2로_끝난다() throws Exception {
        SeedRun run = seed(accountsWith(3, "test-only-pw-15"), CONSENTS);

        assertRejectedInput(run, "비밀번호가 16자보다 짧다. 자리: A'");
    }

    @Test
    void 비밀번호가_UTF_8로_73바이트면_앱을_띄우지_않고_종료_코드_2로_끝난다() throws Exception {
        SeedRun run = seed(accountsWith(3, "가".repeat(24) + "a"), CONSENTS);

        assertRejectedInput(run, "비밀번호가 UTF-8 72바이트를 넘는다. 자리: A'");
    }

    @ParameterizedTest
    @ValueSource(strings = {" test-only-password", "test-only-password ", "\ttest-only-password", "                "})
    void 비밀번호_앞뒤에_공백_문자가_있으면_앱을_띄우지_않고_종료_코드_2로_끝난다(String password) throws Exception {
        SeedRun run = seed(accountsWith(3, password), CONSENTS);

        assertRejectedInput(run, "비밀번호 앞뒤에 공백 문자가 있다. 자리: A'");
    }

    /** 위치는 입력 8줄에서 A의 이메일을 다시 넣을 줄이다. A'·B·EVENT_PARTNER의 이메일 줄이다. */
    @ParameterizedTest
    @ValueSource(ints = {2, 4, 6})
    void 네_이메일_가운데_정규화해_같은_주소가_있으면_앱을_띄우지_않고_종료_코드_2로_끝난다(int line) throws Exception {
        SeedRun run = seed(accountsWith(line, " SEED.artist-a+r1@example.com "), CONSENTS);

        assertRejectedInput(run, "네 계정의 이메일은 서로 달라야 한다");
    }

    @Test
    void 비밀번호가_정확히_16자이거나_UTF_8로_72바이트면_회차를_만든다() throws Exception {
        List<String> accounts = accountsWith(1, "test-only-pw-016");
        accounts.set(3, "가".repeat(24));

        SeedRun run = seedAt(SEED_NOW, accounts, CONSENTS);

        assertThat(run.exitCode()).as(run.output()).isZero();
    }

    /** UTF-8로 읽을 수 없는 바이트는 오류 없이 대체 문자(U+FFFD)로 바뀐다. 그대로 두면 입력과 다른 값이 저장된다(ADR 검증 14). */
    @ParameterizedTest(name = "{0}")
    @MethodSource("undecodableAccountLines")
    void 계정_입력에_UTF_8로_읽을_수_없는_바이트가_있으면_회차를_만들지_않고_종료_코드_2로_끝난다(String row, int line, String latin1) throws Exception {
        List<String> lines = accountsWith(line, latin1);
        lines.addAll(CONSENTS);

        SeedRun run = runPiped(
                List.of("-Dloader.main=" + DemoRoundSeed.class.getName()),
                ACCOUNTS,
                bytesWithLatin1Line(lines, line),
                Map.of());

        assertRejectedInput(run, "UTF-8로 읽을 수 없는 바이트가 있다. 자리: A");
        assertThat(run.output()).doesNotContain(Character.toString(0xFFFD));
    }

    /** ISO-8859-1의 {@code ÿ}는 0xFF 한 바이트이고, 그 바이트는 UTF-8로 읽을 수 없다. */
    static Stream<Arguments> undecodableAccountLines() {
        return Stream.of(
                Arguments.of("A 비밀번호가 0xFF 16바이트다", 1, "ÿ".repeat(16)),
                Arguments.of("A 이메일에 0xFF가 있다", 0, "seed.artistÿ@example.com"));
    }

    /** 줄마다 줄바꿈을 붙인 바이트. {@code latin1Line}번째 줄만 ISO-8859-1로, 나머지는 UTF-8로 쓴다. */
    private static byte[] bytesWithLatin1Line(List<String> lines, int latin1Line) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (int line = 0; line < lines.size(); line++) {
            Charset charset = line == latin1Line ? StandardCharsets.ISO_8859_1 : StandardCharsets.UTF_8;
            bytes.writeBytes((lines.get(line) + "\n").getBytes(charset));
        }
        return bytes.toByteArray();
    }

    /** {@code line}번째 입력 줄만 바꾼 계정 입력 8줄 */
    private static List<String> accountsWith(int line, String value) {
        List<String> accounts = new ArrayList<>(ACCOUNTS);
        accounts.set(line, value);
        return accounts;
    }

    private void assertRejectedInput(SeedRun run, String reason) {
        assertThat(run.exitCode()).as(run.output()).isEqualTo(2);
        assertThat(run.output()).contains(reason).doesNotContain("Starting DemoRoundSeed");
        assertOnlyExistingUsers(1);
    }

    @Test
    void 파이프_실행은_필수_약관을_ID_순으로_ID와_버전을_보여_표준오류에_안내한다() throws Exception {
        SeedRun run = seed(ACCOUNTS, CONSENTS);

        assertThat(run.stderr())
                .containsSubsequence(
                        "약관 demo-notice (버전 v1)",
                        "약관 overseas-transfer (버전 v1)",
                        "약관 privacy (버전 v1)",
                        "약관 service (버전 v1)");
    }

    @Test
    void 앞뒤에_공백이_있는_동의도_동의로_받는다() throws Exception {
        SeedRun run = seedAt(SEED_NOW, ACCOUNTS, List.of(" 동의", "동의 ", "\t동의", "  동의  "));

        assertThat(run.exitCode()).as(run.output()).isZero();
    }

    @Test
    void 표준입력이_터미널이_아니면_입력을_읽기_전에_화면에_가려지지_않는다는_경고를_낸다() throws Exception {
        Path errors = directory.resolve("waiting-stderr.log");
        ProcessBuilder builder = seedProcess(List.of("-Dloader.main=" + DemoRoundSeed.class.getName()));
        builder.redirectOutput(directory.resolve("waiting-stdout.log").toFile()).redirectError(errors.toFile());
        Process process = builder.start();
        try {
            // 아무것도 넣지 않은 채로 기다린다
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
            while (!Files.readString(errors).contains("입력이 화면에 가려지지 않는다")) {
                assertThat(process.isAlive() && System.nanoTime() < deadline)
                        .as(Files.readString(errors))
                        .isTrue();
                Thread.sleep(50);
            }
        } finally {
            process.destroyForcibly();
        }
    }

    @Test
    void 터미널이면_프롬프트로_묻고_필수_약관의_ID와_버전을_보이며_비밀번호는_화면에_되돌리지_않는다() throws Exception {
        assumeTrue(hasPtySupport(), "python3의 pty 모듈이 있어야 가짜 터미널 시험을 할 수 있다");
        SeedRun run =
                runInTerminal("terminal", utf8TerminalOptions(fixedClockOptions(SEED_NOW)), terminalRound(), Map.of());

        assertThat(run.exitCode()).as(run.output()).isZero();
        assertThat(run.id("artistAId")).isNotNull();
        assertThat(run.output())
                .doesNotContain(ACCOUNTS.get(1), ACCOUNTS.get(3), ACCOUNTS.get(5), ACCOUNTS.get(7))
                .doesNotContain("입력이 화면에 가려지지 않는다");
    }

    @Test
    void 터미널에_친_비밀번호가_UTF_8로_읽을_수_없는_바이트면_회차를_만들지_않고_종료_코드_2로_끝난다() throws Exception {
        assumeTrue(hasPtySupport(), "python3의 pty 모듈이 있어야 가짜 터미널 시험을 할 수 있다");
        List<String> typed = terminalRound();
        typed.set(3, "ÿ".repeat(16));

        SeedRun run = runInTerminal(
                "terminal",
                utf8TerminalOptions(List.of("-Dloader.main=" + DemoRoundSeed.class.getName())),
                bytesWithLatin1Line(typed, 3),
                Map.of());

        assertRejectedInput(run, "UTF-8로 읽을 수 없는 바이트가 있다. 자리: A");
        assertThat(run.output()).doesNotContain("ÿ", Character.toString(0xFFFD));
    }

    /** 터미널에서 한 회차를 끝까지 치는 (기다릴 프롬프트, 칠 값)의 짝 */
    private static List<String> terminalRound() {
        List<String> typed = new ArrayList<>();
        List<String> slots = List.of("A", "A'", "B", "EVENT_PARTNER");
        for (int slot = 0; slot < slots.size(); slot++) {
            typed.add(slots.get(slot) + " 이메일: ");
            typed.add(ACCOUNTS.get(slot * 2));
            typed.add(slots.get(slot) + " 비밀번호: ");
            typed.add(ACCOUNTS.get(slot * 2 + 1));
        }
        for (String term : List.of("demo-notice", "overseas-transfer", "privacy", "service")) {
            typed.add("약관 " + term + " (버전 v1)에 동의하면 '동의'를 입력한다: ");
            typed.add("동의");
        }
        return typed;
    }

    private static List<String> utf8TerminalOptions(List<String> entryOptions) {
        List<String> options = new ArrayList<>(List.of("-Dstdin.encoding=UTF-8", "-Dstdout.encoding=UTF-8"));
        options.addAll(entryOptions);
        return options;
    }

    @Test
    void 표준입력만_터미널이면_아무것도_묻지_않고_출력을_돌리지_말라고_알린_뒤_종료_코드_2로_끝난다() throws Exception {
        assumeTrue(hasPtySupport(), "python3의 pty 모듈이 있어야 가짜 터미널 시험을 할 수 있다");

        SeedRun run = runInTerminal(
                "stdin-only",
                List.of("-Dstderr.encoding=UTF-8", "-Dloader.main=" + DemoRoundSeed.class.getName()),
                List.of(),
                Map.of());

        assertThat(run.exitCode()).as(run.output()).isEqualTo(2);
        assertThat(run.stderr()).contains("출력을 돌리지 않고 다시 실행한다");
        assertThat(run.output()).doesNotContain("이메일: ").doesNotContain("Starting DemoRoundSeed");
    }

    /** 프롬프트에 8줄을 치게 해, 묻는 실행이면 끝까지 가게 한다. 로캘이 C고 출력 인코딩 옵션이 없으면 프롬프트의 한글이 물음표가 된다. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("nonUtf8Terminals")
    void 터미널_입력_인코딩이_UTF_8이_아니면_아무것도_묻지_않고_붙일_옵션을_알린_뒤_종료_코드_2로_끝난다(
            String row, List<String> encodingOptions, String emailPrompt, String passwordPrompt) throws Exception {
        assumeTrue(hasPtySupport(), "python3의 pty 모듈이 있어야 가짜 터미널 시험을 할 수 있다");
        List<String> typed = new ArrayList<>();
        List<String> slots = List.of("A", "A'", "B", "EVENT_PARTNER");
        for (int slot = 0; slot < slots.size(); slot++) {
            typed.add(slots.get(slot) + emailPrompt);
            typed.add(ACCOUNTS.get(slot * 2));
            typed.add(slots.get(slot) + passwordPrompt);
            typed.add(ACCOUNTS.get(slot * 2 + 1));
        }
        typed.add("v1)");
        typed.add("");
        List<String> options = new ArrayList<>(encodingOptions);
        options.add("-Dloader.main=" + DemoRoundSeed.class.getName());

        SeedRun run = runInTerminal("terminal", options, typed, Map.of("LC_ALL", "C"));

        assertThat(run.exitCode()).as(run.output()).isEqualTo(2);
        assertThat(run.output())
                .contains("-Dstdin.encoding=UTF-8")
                .doesNotContain(emailPrompt)
                .doesNotContain("Starting DemoRoundSeed");
        assertOnlyExistingUsers(1);
    }

    static Stream<Arguments> nonUtf8Terminals() {
        return Stream.of(
                Arguments.of("인코딩 옵션이 없다", List.of(), " ???: ", " ????: "),
                Arguments.of(
                        "출력 인코딩 옵션만 있다",
                        List.of("-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8"),
                        " 이메일: ",
                        " 비밀번호: "));
    }

    /**
     * 시드 jar를 가짜 터미널(pty)에 붙인다. {@code typed}는 (기다릴 프롬프트, 칠 값)의 짝이다. {@code mode}가 {@code terminal}이면 입출력이 모두 터미널이고,
     * {@code stdin-only}이면 표준입력만 터미널이고 출력은 파이프다.
     */
    private SeedRun runInTerminal(
            String mode, List<String> options, List<String> typed, Map<String, String> extraEnvironment)
            throws IOException, InterruptedException {
        return runInTerminal(
                mode, options, String.join("\n", typed).getBytes(StandardCharsets.UTF_8), extraEnvironment);
    }

    private SeedRun runInTerminal(String mode, List<String> options, byte[] typed, Map<String, String> extraEnvironment)
            throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("python3", "-I", "-c", TERMINAL_DRIVER, mode));
        command.addAll(seedCommand(options));
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().putAll(environment());
        builder.environment().putAll(extraEnvironment);
        Path out = directory.resolve("terminal-stdout.log");
        Path errors = directory.resolve("terminal-stderr.log");
        builder.redirectOutput(out.toFile()).redirectError(errors.toFile());
        Process process = builder.start();
        try {
            try (OutputStream input = process.getOutputStream()) {
                input.write(typed);
            }
            assertThat(process.waitFor(150, TimeUnit.SECONDS)).as("시드가 끝나지 않았다").isTrue();
            return new SeedRun(process.exitValue(), Files.readString(out), Files.readString(errors));
        } finally {
            process.destroyForcibly();
        }
    }

    private static boolean hasPtySupport() throws InterruptedException {
        try {
            Process probe = new ProcessBuilder("python3", "-I", "-c", "import pty")
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            return probe.waitFor(10, TimeUnit.SECONDS) && probe.exitValue() == 0;
        } catch (IOException missing) {
            return false;
        }
    }

    @Test
    void 환경에_서버_포트가_있어도_HTTP_포트를_열지_않고_예약_작업을_등록하지_않는다() throws Exception {
        SeedRun run = runPiped(
                fixedClockOptions(SEED_NOW),
                ACCOUNTS,
                CONSENTS,
                Map.of("SERVER_PORT", "0", "MANAGEMENT_SERVER_PORT", "0"));

        assertThat(run.exitCode()).as(run.output()).isZero();
        // server.port=-1로 뜨면 Tomcat은 "started on port -1"을 남긴다. 양수 포트가 있으면 실제로 연 것이다
        assertThat(run.stdout())
                .contains("HTTP 포트를 열지 않았다", "예약 작업을 등록하지 않았다")
                .doesNotContainPattern("Tomcat started on ports? [0-9]");
    }

    static Stream<List<String>> refusedConsents() {
        return Stream.of(
                List.of("아니오", "동의", "동의", "동의"),
                List.of("동의", "동의", "동의", ""),
                List.of("동의", "동의", "동의함", "동의"),
                List.of("동의", "동의", "동의"));
    }

    @ParameterizedTest
    @MethodSource("refusedConsents")
    void 필수_약관_네_개에_모두_동의하지_않으면_종료_코드_2이고_계정과_동의가_남지_않는다(List<String> consents) throws Exception {
        SeedRun run = seed(ACCOUNTS, consents);

        assertThat(run.exitCode()).as(run.output()).isEqualTo(2);
        assertThat(run.output()).contains("필수 약관에 모두 동의해야 한다");
        assertOnlyExistingUsers(1);
    }

    /** {@code FOR SHARE} 잠금을 기다리는 연결 수 */
    private int lockWaiters() {
        return count(
                "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query LIKE '%FOR SHARE'");
    }

    /** 시드의 EVENT_PARTNER 이메일에 그 비밀번호로 로그인되는 계정을 미리 만든다. */
    private User existingAccount(UserRole role, String password) {
        User account = newUser(role, ACCOUNTS.get(6));
        jdbcTemplate.update(
                "UPDATE users SET password_hash = ? WHERE id = ?", passwordEncoder.encode(password), account.getId());
        return account;
    }

    /** 공통 준비의 EVENT_PARTNER와 테스트가 미리 만든 계정만 남아 있다. */
    private void assertOnlyExistingUsers(int users) {
        assertThat(count("SELECT count(*) FROM users")).isEqualTo(users);
        for (String table : List.of(
                "artist_profiles", "artist_schedules", "event_partner_profiles", "events", "user_terms_agreements")) {
            assertThat(count("SELECT count(*) FROM " + table)).as(table).isZero();
        }
    }

    /** 운영 진입점으로 실행한다. 날짜와 무관한 거절에만 쓴다. */
    private SeedRun seed(List<String> accounts, List<String> consents) throws IOException, InterruptedException {
        return runPiped(List.of("-Dloader.main=" + DemoRoundSeed.class.getName()), accounts, consents, Map.of());
    }

    /** README의 확인 SQL이 기대는 전제다. 회차의 계정 행과 행사 행이 같은 트랜잭션에서 만들어져 {@code xmin}이 같다. */
    @Test
    void 두_회차를_만들면_각_계정_행과_xmin이_같은_행사는_그_회차의_PRIVATE과_PUBLIC_하나씩뿐이다() throws Exception {
        SeedRun first = seedAt(SEED_NOW, ACCOUNTS, CONSENTS);
        assertThat(first.exitCode()).as(first.output()).isZero();
        SeedRun second = seedAt(SEED_NOW, NEXT_ROUND, CONSENTS);
        assertThat(second.exitCode()).as(second.output()).isZero();

        for (SeedRun round : List.of(first, second)) {
            for (String account : List.of("artistAId", "artistAReserveId", "artistBId")) {
                assertThat(jdbcTemplate.queryForList(
                                "SELECT e.visibility || ':' || e.id FROM users u JOIN events e ON e.xmin = u.xmin "
                                        + "WHERE u.id = ?",
                                String.class,
                                round.id(account)))
                        .as(account)
                        .containsExactlyInAnyOrder(
                                "PRIVATE:" + round.id("privateEventId"), "PUBLIC:" + round.id("publicEventId"));
            }
        }
    }

    private void verifyIdentity(UUID userId) {
        UUID attempt = uuidV7Generator.generate();
        jdbcTemplate.update("""
                INSERT INTO identity_verification_attempts (id, user_id, status, created_at, expires_at, closed_at)
                VALUES (?, ?, 'VERIFIED', now(), now() + interval '15 minutes', now())
                """, attempt, userId);
        jdbcTemplate.update("""
                INSERT INTO identity_verifications (id, user_id, attempt_id, source, verified_at)
                VALUES (?, ?, ?, 'SANDBOX', now())
                """, uuidV7Generator.generate(), userId, attempt);
    }

    private int count(String sql, Object... arguments) {
        return jdbcTemplate.queryForObject(sql, Integer.class, arguments);
    }

    private void assertAccount(SeedRun run, String key, String email, String password, String role) {
        UUID id = run.id(key);
        Map<String, Object> user = jdbcTemplate.queryForMap("SELECT * FROM users WHERE id = ?", id);
        assertThat(user)
                .containsEntry("email", email)
                .containsEntry("role", role)
                .containsEntry("status", "ACTIVE")
                .containsEntry("phone", "01000000000");
        assertThat(passwordEncoder.matches(password, (String) user.get("password_hash")))
                .isTrue();
        assertThat(jdbcTemplate.queryForList(
                        "SELECT term_id || ':' || version FROM user_terms_agreements WHERE user_id = ? ORDER BY term_id",
                        String.class,
                        id))
                .containsExactly("demo-notice:v1", "overseas-transfer:v1", "privacy:v1", "service:v1");
        assertThat(jdbcTemplate.queryForList(
                        "SELECT DISTINCT agreed_at FROM user_terms_agreements WHERE user_id = ?", Timestamp.class, id))
                .containsExactly(Timestamp.from(Instant.parse(SEED_NOW)));
    }

    /** 고정 시계의 테스트용 main으로 실행한다. 성공을 기대하는 실행은 모두 이 길이다(행사 날짜가 고정이라서). */
    private SeedRun seedAt(String now, List<String> accounts, List<String> consents)
            throws IOException, InterruptedException {
        return runPiped(fixedClockOptions(now), accounts, consents, Map.of());
    }

    /** 시계를 고정하는 테스트용 main으로 시드 jar를 띄우는 JVM 옵션 */
    private List<String> fixedClockOptions(String now) throws IOException {
        Path loader = directory.resolve("loader");
        Path main = loader.resolve("com/nsu/capstone/demo/DemoRoundSeedFixedClockMain.class");
        Files.createDirectories(main.getParent());
        try (InputStream compiled =
                DemoRoundSeedFixedClockMain.class.getResourceAsStream("DemoRoundSeedFixedClockMain.class")) {
            Files.write(main, compiled.readAllBytes());
        }
        return List.of(
                "-D" + DemoRoundSeedFixedClockMain.NOW_PROPERTY + "=" + now,
                "-Dloader.path=" + loader,
                "-Dloader.main=" + DemoRoundSeedFixedClockMain.class.getName());
    }

    /**
     * 표준입력을 파이프로 넣는 실행은 모두 여기를 지난다. 입력한 이메일과 비밀번호가 출력 어디에도(표준출력, 표준오류, 로그) 없는지 여기서 본다(ADR 검증 10).
     */
    private SeedRun runPiped(
            List<String> options, List<String> accounts, List<String> consents, Map<String, String> extraEnvironment)
            throws IOException, InterruptedException {
        List<String> lines = new ArrayList<>(accounts);
        lines.addAll(consents);
        byte[] stdin = (String.join("\n", lines) + "\n").getBytes(StandardCharsets.UTF_8);
        return runPiped(options, accounts, stdin, extraEnvironment);
    }

    private SeedRun runPiped(
            List<String> options, List<String> accounts, byte[] stdin, Map<String, String> extraEnvironment)
            throws IOException, InterruptedException {
        ProcessBuilder builder = seedProcess(options);
        builder.environment().putAll(extraEnvironment);
        Path out = directory.resolve("stdout.log");
        Path errors = directory.resolve("stderr.log");
        builder.redirectOutput(out.toFile()).redirectError(errors.toFile());
        Process process = builder.start();
        try {
            try (OutputStream input = process.getOutputStream()) {
                input.write(stdin);
            } catch (IOException closedByChild) {
                // 입력을 다 읽기 전에 끝난 실행은 종료 코드로 판정한다
            }
            assertThat(process.waitFor(120, TimeUnit.SECONDS)).as("시드가 끝나지 않았다").isTrue();
            SeedRun run = new SeedRun(process.exitValue(), Files.readString(out), Files.readString(errors));
            for (String typed : accounts) {
                if (!typed.isBlank()) {
                    assertThat(run.output().toLowerCase(Locale.ROOT))
                            .as("입력한 이메일과 비밀번호는 출력에 없어야 한다")
                            .doesNotContain(typed.strip().toLowerCase(Locale.ROOT));
                }
            }
            return run;
        } finally {
            process.destroyForcibly();
        }
    }

    private ProcessBuilder seedProcess(List<String> options) {
        ProcessBuilder builder = new ProcessBuilder(seedCommand(options));
        builder.environment().putAll(environment());
        return builder;
    }

    private static List<String> seedCommand(List<String> options) {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(options);
        command.add("-cp");
        command.add(System.getProperty("seed.jar.path"));
        command.add("org.springframework.boot.loader.launch.PropertiesLauncher");
        return command;
    }

    private Map<String, String> environment() {
        Base64.Encoder base64 = Base64.getEncoder();
        return Map.ofEntries(
                Map.entry("SPRING_DATASOURCE_URL", database.getJdbcUrl()),
                Map.entry("SPRING_DATASOURCE_USERNAME", database.getUsername()),
                Map.entry("SPRING_DATASOURCE_PASSWORD", database.getPassword()),
                Map.entry("SPRING_DATA_REDIS_HOST", redis.getStandalone().getHost()),
                Map.entry(
                        "SPRING_DATA_REDIS_PORT",
                        String.valueOf(redis.getStandalone().getPort())),
                Map.entry("APP_ENVIRONMENT", "DEMO"),
                Map.entry("SIGNUP_VERIFICATION_HMAC_SECRET", "test-only-signup-verification-hmac-secret"),
                Map.entry("SIGNUP_REQUIRED_TERMS", "service:v1,privacy:v1,demo-notice:v1,overseas-transfer:v1"),
                Map.entry(
                        "JWT_ACCESS_TOKEN_SECRET",
                        base64.encodeToString(
                                "test-only-jwt-secret-at-least-32-bytes".getBytes(StandardCharsets.UTF_8))),
                Map.entry("IDENTITY_VERIFICATION_PROVIDER", "PORTONE_TEST"),
                Map.entry("IDENTITY_NAME_ENCRYPTION_KEY", base64.encodeToString(new byte[32])),
                Map.entry("PORTONE_API_SECRET", "test-only-portone-api-secret"),
                Map.entry("PORTONE_STORE_ID", "test-store-id"),
                Map.entry("PORTONE_CHANNEL_KEY", "test-channel-key"),
                Map.entry("PORTONE_TEST_CHANNEL_PG_PROVIDER", "kcp"),
                Map.entry("PORTONE_TEST_CHANNEL_PG_MERCHANT_ID", "AO6R1"),
                // 시드도 서버와 같은 설정으로 뜬다. AI 서버는 부르지 않는다
                Map.entry("RECOMMENDATION_AI_BASE_URL", "http://127.0.0.1:1"));
    }

    private record SeedRun(int exitCode, String stdout, String stderr) {

        String output() {
            return stdout + stderr;
        }

        /** 콘솔 로그와 섞이므로 키로 시작하는 줄을 고른다(ADR §7). */
        UUID id(String key) {
            List<String> values = stdout.lines()
                    .filter(line -> line.startsWith(key + "="))
                    .map(line -> line.substring(key.length() + 1))
                    .toList();
            assertThat(values).as(output()).hasSize(1);
            return UUID.fromString(values.getFirst());
        }
    }
}

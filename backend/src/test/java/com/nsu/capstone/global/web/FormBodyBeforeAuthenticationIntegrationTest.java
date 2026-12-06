package com.nsu.capstone.global.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.logging.LogCapture;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * PUT·PATCH·DELETE의 폼 본문을 인증 전에 읽지 않는다(ADR request_body_limit/01 테스트 기준 1~8). 실제 Tomcat에 원시 소켓으로 보낸다. MockMvc는 모든
 * 메서드의 폼 본문을 파라미터로 풀어 주므로 이 차이를 보지 못한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class FormBodyBeforeAuthenticationIntegrationTest extends EventIntegrationTestBase {

    private static final String FORM = "application/x-www-form-urlencoded";

    private static final int LIMIT = 64 * 1024;

    private static final String PARTNER_PROFILE = "/api/v1/me/event-partner-profile";

    private static final String ARTIST_PROFILE = "/api/v1/me/artist-profile";

    private static final String LOGIN = "/api/v1/auth/login";

    private static final String PUBLIC_PORT_ADMIN_PATH = "/api/admin/v1/artists/0192f3a4-7b1c-7a00-9e2f-3b5c1d2e4f60";

    private static final List<String> WRITE_METHODS = List.of("PUT", "PATCH", "DELETE");

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final Duration COMPLETION_LINE_TIMEOUT = Duration.ofSeconds(10);

    private static final String REQUEST_ID_FILTER = "com.nsu.capstone.global.logging.RequestIdFilter";

    @LocalServerPort
    int port;

    @Autowired
    Environment environment;

    private Level originalFilterLevel;

    /** 400 미만의 완료 줄은 DEBUG다. 성공 응답도 완료 줄 수로 로그가 다 모였는지 알 수 있게 이 로거만 DEBUG로 둔다. */
    @BeforeEach
    void showSuccessCompletionLines() {
        Logger filterLogger = (Logger) LoggerFactory.getLogger(REQUEST_ID_FILTER);
        originalFilterLevel = filterLogger.getLevel();
        filterLogger.setLevel(Level.DEBUG);
    }

    @AfterEach
    void restoreFilterLevel() {
        ((Logger) LoggerFactory.getLogger(REQUEST_ID_FILTER)).setLevel(originalFilterLevel);
    }

    /** 기준 1: 인증 전에는 폼 본문을 해석하지 않으므로 경로와 메서드에 관계없이 401이고 ERROR가 없다. */
    @Test
    void 토큰_없이_잘못_인코딩한_폼을_보내면_보호_경로_없는_경로_공개_경로_모두_401이다() throws Exception {
        for (String method : WRITE_METHODS) {
            for (String path : List.of(PARTNER_PROFILE, "/api/v1/no-such-route", LOGIN)) {
                Observed observed = observe(RawSocket.request(method, path).body(FORM, bytes("a=%zz")));

                assertUnauthenticated(observed, method + " " + path);
            }
        }
    }

    /** 기준 2: 잘못 인코딩하는 모양이 달라도, 전송 방식이나 Accept가 달라도 같다. */
    @Test
    void 토큰_없이_다른_모양으로_잘못_인코딩한_폼을_보내도_401이다() throws Exception {
        Map<String, RawSocket.Request> requests = Map.of(
                "이름이 잘못된 폼", RawSocket.request("PUT", PARTNER_PROFILE).body(FORM, bytes("%zz=a")),
                "끝이 잘린 퍼센트", RawSocket.request("PUT", PARTNER_PROFILE).body(FORM, bytes("a=%")),
                "chunked로 보낸 폼",
                        RawSocket.request("PUT", PARTNER_PROFILE)
                                .body(FORM, bytes("a=%zz"))
                                .chunked(),
                "Accept가 text/html인 폼",
                        RawSocket.request("PUT", PARTNER_PROFILE)
                                .header("Accept", "text/html")
                                .body(FORM, bytes("a=%zz")));

        for (Map.Entry<String, RawSocket.Request> entry : requests.entrySet()) {
            assertUnauthenticated(observe(entry.getValue()), entry.getKey());
        }
    }

    /** 기준 3: 로그인한 요청은 본문을 받는 API에서 형식이 틀렸다는 415다. 토큰이 맞는데 401이던 것이 고쳐진다. */
    @Test
    void 유효한_토큰으로_본문을_받는_API에_폼을_보내면_415다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        Map<String, RawSocket.Request> requests = Map.of(
                "JSON을 받는 API, 잘못 인코딩한 폼",
                        RawSocket.request("PUT", PARTNER_PROFILE)
                                .header("Authorization", bearer(partner))
                                .body(FORM, bytes("a=%zz")),
                "JSON을 받는 API, chunked 65,537바이트 폼",
                        RawSocket.request("PUT", PARTNER_PROFILE)
                                .header("Authorization", bearer(partner))
                                .body(FORM, formOfSize(LIMIT + 1))
                                .chunked(),
                "업로드 multipart를 받는 API, 잘못 인코딩한 폼",
                        RawSocket.request("PUT", "/api/v1/me/music/" + UUID.randomUUID() + "/copyright-registration")
                                .header("Authorization", bearer(artist))
                                .body(FORM, bytes("a=%zz")));

        for (Map.Entry<String, RawSocket.Request> entry : requests.entrySet()) {
            Observed observed = observe(entry.getValue());

            assertThat(observed.response().status()).as(entry.getKey()).isEqualTo(415);
            assertThat(observed.response().header("Content-Type")).startsWith("application/problem+json");
            assertQuiet(observed, entry.getKey());
            assertThat(observed.completionLines()).as(entry.getKey()).hasSize(1);
        }
    }

    /** 기준 4: 본문을 받지 않는 쓰기 API는 폼 본문이 깨져 있어도 처리한다(Decision 7). */
    @Test
    void 유효한_토큰으로_본문을_받지_않는_DELETE에_깨진_폼을_보내도_처리한다() throws Exception {
        User badlyEncoded = newArtistWithProfile("artist@example.com");
        User oversized = newArtistWithProfile("artist-chunked@example.com");

        Observed first = observe(RawSocket.request("DELETE", ARTIST_PROFILE)
                .header("Authorization", bearer(badlyEncoded))
                .body(FORM, bytes("a=%zz")));
        Observed second = observe(RawSocket.request("DELETE", ARTIST_PROFILE)
                .header("Authorization", bearer(oversized))
                .body(FORM, formOfSize(LIMIT + 1))
                .chunked());

        assertThat(first.response().status()).isEqualTo(204);
        assertQuiet(first, "잘못 인코딩한 폼");
        assertThat(profileRows(badlyEncoded)).as("잘못 인코딩한 폼의 DELETE 뒤 프로필").isZero();
        assertThat(second.response().status()).isEqualTo(204);
        assertQuiet(second, "chunked 65,537바이트 폼");
        assertThat(profileRows(oversized)).as("chunked 폼의 DELETE 뒤 프로필").isZero();
    }

    /** 기준 5: 폼 본문이 깨져 있어도 URL 역할 규칙은 그대로 적용된다. */
    @Test
    void 역할이_다른_토큰으로_깨진_폼을_보내면_403이다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");

        Observed observed = observe(RawSocket.request("PUT", PARTNER_PROFILE)
                .header("Authorization", bearer(artist))
                .body(FORM, bytes("a=%zz")));

        assertThat(observed.response().status()).isEqualTo(403);
        assertThat(JSON.readTree(observed.response().body()).path("code").asString())
                .isEqualTo("ACCESS_DENIED");
        assertQuiet(observed, "역할이 다른 토큰");
    }

    /** 기준 7: 길이를 밝힌 65,537바이트는 인증보다 먼저 413이다. 바꾸지 않는 동작이다. */
    @Test
    void 토큰_없이_길이를_밝힌_65537바이트_폼은_인증보다_먼저_413이다() throws IOException {
        RawSocket.Response response =
                RawSocket.send(port, RawSocket.request("PUT", PARTNER_PROFILE).body(FORM, formOfSize(LIMIT + 1)));

        assertThat(response.status()).isEqualTo(413);
        assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo("REQUEST_BODY_TOO_LARGE");
    }

    /** 기준 8(공개 포트): 공개 포트의 관리자 경로는 폼 본문과 관계없이 본문 없는 404다(계약 12 §1.1). */
    @Test
    void 공개_포트의_관리자_경로에_잘못_인코딩한_폼을_보내면_본문_없는_404다() throws Exception {
        for (String method : WRITE_METHODS) {
            Observed observed = observe(RawSocket.request(method, PUBLIC_PORT_ADMIN_PATH)
                    .header("Authorization", "Bearer not-an-admin-key")
                    .body(FORM, bytes("a=%zz")));

            assertThat(observed.response().status()).as(method).isEqualTo(404);
            assertThat(observed.response().body()).as(method + " 응답 본문").isEmpty();
            assertQuiet(observed, method);
            assertThat(observed.completionLines()).as(method).hasSize(1);
        }
    }

    private User newArtistWithProfile(String email) throws Exception {
        User artist = newUser(UserRole.ARTIST, email);
        mockMvc.perform(put(ARTIST_PROFILE)
                        .header("Authorization", bearer(artist))
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"name":"노을밴드","bio":"어쿠스틱 록 밴드입니다.","artistTypes":["BAND"],\
                                "genres":["ROCK","ACOUSTIC"],"regionCodes":["41","11","11680"],\
                                "feeMin":500000,"feeMax":1500000}"""))
                .andExpect(status().isOk());
        assertThat(profileRows(artist)).as("준비한 프로필").isEqualTo(1);
        return artist;
    }

    private long profileRows(User user) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM artist_profiles WHERE user_id = ?", Long.class, user.getId());
    }

    private void assertUnauthenticated(Observed observed, String label) throws IOException {
        assertThat(observed.response().status()).as(label).isEqualTo(401);
        assertThat(JSON.readTree(observed.response().body()).path("code").asString())
                .as(label)
                .isEqualTo("AUTHENTICATION_REQUIRED");
        assertQuiet(observed, label);
        assertThat(observed.completionLines()).as(label + " 완료 줄").hasSize(1);
        assertThat(observed.completionLines().get(0).path("level").asString())
                .as(label)
                .isEqualTo("INFO");
    }

    /** ERROR·WARN 줄이 없고, 응답과 로그에 폼 본문의 값이 없다. 실패 메시지에는 줄의 내용이 아니라 로거 이름만 싣는다. */
    private static void assertQuiet(Observed observed, String label) {
        assertThat(observed.events().stream()
                        .filter(event -> List.of("WARN", "ERROR")
                                .contains(event.path("level").asString("")))
                        .map(event -> event.path("logger_name").asString("(로거 이름 없음)")))
                .as(label + " WARN·ERROR 줄의 로거")
                .isEmpty();
        assertThat(observed.response().bodyText()).as(label + " 응답 본문").doesNotContain("%zz");
        assertThat(observed.events().stream()
                        .map(event -> event.path("message").asString("")
                                + event.path("stack_trace").asString(""))
                        .filter(text -> text.contains("%zz"))
                        .count())
                .as(label + " 폼 값이 든 줄 수")
                .isZero();
    }

    /** 요청 하나를 보내고 완료 줄이 남을 때까지 기다린 뒤 그 동안의 로그를 함께 돌려준다. 고정 sleep은 쓰지 않는다. */
    private Observed observe(RawSocket.Request request) throws Exception {
        try (LogCapture capture = LogCapture.start(environment)) {
            RawSocket.Response response = RawSocket.send(port, request);
            awaitCompletionLine(capture);
            return new Observed(
                    response,
                    capture.lines().stream().map(line -> JSON.readTree(line)).toList());
        }
    }

    private static void awaitCompletionLine(LogCapture capture) throws InterruptedException {
        Instant deadline = Instant.now().plus(COMPLETION_LINE_TIMEOUT);
        while (capture.lines().stream().noneMatch(line -> line.contains("요청 처리 완료"))
                && Instant.now().isBefore(deadline)) {
            Thread.sleep(20);
        }
    }

    private record Observed(RawSocket.Response response, List<JsonNode> events) {

        List<JsonNode> completionLines() {
            return events.stream()
                    .filter(event -> event.path("message").asString("").contains("요청 처리 완료"))
                    .toList();
        }
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] formOfSize(int size) {
        byte[] form = new byte[size];
        Arrays.fill(form, (byte) 'v');
        form[0] = 'k';
        form[1] = '=';
        return form;
    }
}

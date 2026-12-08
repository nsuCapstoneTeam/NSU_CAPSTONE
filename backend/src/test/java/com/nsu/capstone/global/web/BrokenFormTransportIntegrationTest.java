package com.nsu.capstone.global.web;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;
import tools.jackson.databind.json.JsonMapper;

/**
 * 깨진 전송으로 도착한 PUT 폼도 인증 전에는 읽지 않고, 인증 뒤에는 본문을 받는지에 따라 처리한다(ADR request_body_limit/01 테스트 기준 10·11·13의
 * (a)~(e)). 깨진 전송은 잘못된 chunk 크기, 덜 보내고 보내기를 끝냄, 덜 보내고 멈춤이다. 실제 Tomcat에 원시 소켓으로 보낸다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BrokenFormTransportIntegrationTest extends EventIntegrationTestBase {

    private static final int LIMIT = 64 * 1024;

    private static final String CHUNKED = "Transfer-Encoding: chunked";

    /** 머리말이 밝힌 길이(100)보다 짧은 본문. */
    private static final String SHORT_LENGTH = "Content-Length: 100";

    private static final byte[] BAD_CHUNK_PAYLOAD = "zz\r\na=1\r\n0\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1);

    private static final byte[] PARTIAL_BODY = "a=1".getBytes(StandardCharsets.ISO_8859_1);

    private static final String PARTNER_PROFILE = "/api/v1/me/event-partner-profile";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Autowired
    Environment environment;

    private Level originalFilterLevel;

    @BeforeEach
    void showSuccessCompletionLines() {
        originalFilterLevel = ObservedExchange.showSuccessCompletionLines();
    }

    @AfterEach
    void restoreFilterLevel() {
        ObservedExchange.restoreCompletionLines(originalFilterLevel);
    }

    /** 기준 10: 토큰이 없으면 전송이 어떻게 깨졌든 본문을 읽기 전에 401이고, 행사는 그대로다. */
    @Test
    void 토큰_없이_깨진_전송의_폼을_보내면_401이고_행사는_그대로다() throws Exception {
        for (Transport transport : Transport.values()) {
            String eventId = registeredId(validBody());

            ObservedExchange observed =
                    ObservedExchange.observe(environment, () -> transport.send(port, cancellation(eventId), null));

            assertThat(observed.response()).as(transport.label).isNotNull();
            assertThat(observed.response().status()).as(transport.label).isEqualTo(401);
            assertThat(JSON.readTree(observed.response().body()).path("code").asString())
                    .as(transport.label)
                    .isEqualTo("AUTHENTICATION_REQUIRED");
            observed.assertNoWarnOrError(transport.label);
            assertThat(observed.completionLines()).as(transport.label + " 완료 줄").hasSize(1);
            assertThat(eventStatus(eventId)).as(transport.label + " 뒤 행사").isEqualTo("OPEN");
        }
    }

    /** 기준 11: 본문을 받지 않는 행사 취소는 폼 본문의 모양과 전송 방식에 관계없이 처리한다. 길이를 밝힌 65,537바이트만 413이다. */
    @Test
    void 행사_소유자가_깨진_폼으로_취소를_보내도_처리한다() throws Exception {
        for (String label : new String[] {"잘못 인코딩", "chunked 65,537바이트"}) {
            String eventId = registeredId(validBody());
            byte[] body =
                    label.startsWith("chunked") ? formOfSize(LIMIT + 1) : "a=%zz".getBytes(StandardCharsets.UTF_8);
            RawSocket.Request request = RawSocket.request("PUT", cancellation(eventId))
                    .header("Authorization", bearer(partner))
                    .body(BrokenFormTransport.FORM, body);
            ObservedExchange observed = ObservedExchange.observe(
                    environment, () -> RawSocket.send(port, label.startsWith("chunked") ? request.chunked() : request));

            assertCancelled(observed, eventId, label);
        }
        for (Transport transport : Transport.values()) {
            String eventId = registeredId(validBody());

            ObservedExchange observed = ObservedExchange.observe(
                    environment, () -> transport.send(port, cancellation(eventId), bearer(partner)));

            assertCancelled(observed, eventId, transport.label);
        }
    }

    @Test
    void 행사_소유자가_길이를_밝힌_65537바이트_폼으로_취소를_보내면_413이고_행사는_그대로다() throws Exception {
        String eventId = registeredId(validBody());

        ObservedExchange observed = ObservedExchange.observe(
                environment,
                () -> RawSocket.send(
                        port,
                        RawSocket.request("PUT", cancellation(eventId))
                                .header("Authorization", bearer(partner))
                                .body(BrokenFormTransport.FORM, formOfSize(LIMIT + 1))));

        assertThat(observed.response().status()).isEqualTo(413);
        assertThat(JSON.readTree(observed.response().body()).path("code").asString())
                .isEqualTo("REQUEST_BODY_TOO_LARGE");
        assertThat(eventStatus(eventId)).isEqualTo("OPEN");
    }

    /** 기준 13의 (a)~(c): 본문을 받는 API는 깨진 전송에서 처리하지 않는다. 상태 코드는 측정한 값에만 건다. */
    @Test
    void 본문을_받는_API에_깨진_전송의_폼을_보내면_처리하지_않는다() throws Exception {
        ObservedExchange badChunk = ObservedExchange.observe(
                environment, () -> Transport.BAD_CHUNK_SIZE.send(port, PARTNER_PROFILE, bearer(partner)));
        ObservedExchange endedShort = ObservedExchange.observe(
                environment, () -> Transport.ENDED_SHORT.send(port, PARTNER_PROFILE, bearer(partner)));
        ObservedExchange stalled = ObservedExchange.observe(
                environment, () -> Transport.STALLED.send(port, PARTNER_PROFILE, bearer(partner)));

        assertThat(badChunk.response().status()).as("(a) 잘못된 chunk 크기").isEqualTo(400);
        badChunk.assertNoError("(a)");
        for (var entry :
                Map.of("(b) 덜 보내고 보내기를 끝냄", endedShort, "(c) 덜 보내고 멈춤", stalled).entrySet()) {
            assertThat(entry.getValue().response().status()).as(entry.getKey()).isEqualTo(415);
            assertThat(entry.getValue().response().header("Content-Type")).startsWith("application/problem+json");
            entry.getValue().assertNoWarnOrError(entry.getKey());
        }
        assertThat(partnerProfileRows()).as("처리하지 않은 요청 뒤 프로필").isZero();
    }

    /** 기준 13의 (d): 본문 없이 보내기를 끝내도 처리하지 않는다. 상태 코드와 응답 시간은 정하지 않는다. */
    @Test
    void 본문을_받는_API에_헤더만_보내고_보내기를_끝내도_처리하지_않는다() throws Exception {
        byte[] head = BrokenFormTransport.head("PUT", PARTNER_PROFILE, bearer(partner), SHORT_LENGTH);

        ObservedExchange observed =
                ObservedExchange.observe(environment, () -> BrokenFormTransport.sendThenEnd(port, head, new byte[0]));

        observed.assertNoError("(d)");
        assertThat(partnerProfileRows()).as("(d) 뒤 프로필").isZero();
    }

    /** 기준 13의 (e): 업로드 PUT은 본문을 읽지 않고 헤더의 Content-Type만 보고 415다. */
    @Test
    void 업로드_PUT에_폼_헤더만_보내고_멈춰도_본문을_기다리지_않고_415다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        byte[] head = BrokenFormTransport.head(
                "PUT",
                "/api/v1/me/music/" + UUID.randomUUID() + "/copyright-registration",
                bearer(artist),
                SHORT_LENGTH);

        ObservedExchange observed =
                ObservedExchange.observe(environment, () -> BrokenFormTransport.sendThenStall(port, head, new byte[0]));

        assertThat(observed.response().status()).isEqualTo(415);
        assertThat(observed.response().header("Content-Type")).startsWith("application/problem+json");
        observed.assertNoError("(e)");
    }

    private void assertCancelled(ObservedExchange observed, String eventId, String label) {
        assertThat(observed.response()).as(label).isNotNull();
        assertThat(observed.response().status()).as(label).isEqualTo(200);
        assertThat(eventStatus(eventId)).as(label + " 뒤 행사").isEqualTo("CANCELLED");
        observed.assertNoWarnOrError(label);
    }

    private static String cancellation(String eventId) {
        return "/api/v1/events/" + eventId + "/cancellation";
    }

    private String eventStatus(String eventId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM events WHERE id = ?", String.class, UUID.fromString(eventId));
    }

    private long partnerProfileRows() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM event_partner_profiles", Long.class);
    }

    private static byte[] formOfSize(int size) {
        byte[] form = new byte[size];
        Arrays.fill(form, (byte) 'v');
        form[0] = 'k';
        form[1] = '=';
        return form;
    }

    /** 폼 본문을 깨뜨리는 세 가지 전송. 토큰이 없으면 authorization은 null이다. */
    private enum Transport {
        BAD_CHUNK_SIZE("(a) 잘못된 chunk 크기"),
        ENDED_SHORT("(b) 덜 보내고 보내기를 끝냄"),
        STALLED("(c) 덜 보내고 멈춤");

        private final String label;

        Transport(String label) {
            this.label = label;
        }

        RawSocket.Response send(int port, String path, String authorization) throws IOException {
            return switch (this) {
                case BAD_CHUNK_SIZE ->
                    BrokenFormTransport.sendThenWaitForClose(
                            port, BrokenFormTransport.head("PUT", path, authorization, CHUNKED), BAD_CHUNK_PAYLOAD);
                case ENDED_SHORT ->
                    BrokenFormTransport.sendThenEnd(
                            port, BrokenFormTransport.head("PUT", path, authorization, SHORT_LENGTH), PARTIAL_BODY);
                case STALLED ->
                    BrokenFormTransport.sendThenStall(
                            port, BrokenFormTransport.head("PUT", path, authorization, SHORT_LENGTH), PARTIAL_BODY);
            };
        }
    }
}

package com.nsu.capstone.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nsu.capstone.ConnectionBorrowCountingConfiguration;
import com.nsu.capstone.event.repository.EventRepository;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.security.AuthTokenIssuer;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.RequestBuilder;

/**
 * 연결 풀이 찬 서버(연결 대기 상한 1초, 운영 값)에서 모든 경로가 {@code 503 SERVER_BUSY}와 {@code Retry-After: 1}로 답한다(ADR
 * db_timeouts/03 시험 1~3, 9). 기존 시험 {@code RecommendationPoolExhaustionIntegrationTest}·{@code
 * MusicPoolExhaustionIntegrationTest}가 행사 추천, 곡 업로드, 등록 정보 제출을 맡는다.
 */
@Import(ConnectionBorrowCountingConfiguration.class)
@TestPropertySource(
        properties = {
            "app.scheduling.enabled=false",
            "music.storage.enabled=true",
            "music.storage.bucket=audio-url-test",
            "music.storage.endpoint=http://localhost:9000",
            "music.playback.enabled=true"
        })
class ConnectionWaitServerBusyIntegrationTest extends EventIntegrationTestBase {

    private static final Duration WITHIN = Duration.ofSeconds(5);

    @MockitoBean(name = "musicStorageDeletesPermanently")
    private SmartInitializingSingleton storageStartupCheck;

    @MockitoSpyBean
    private EventRepository eventRepository;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private AuthTokenIssuer tokenIssuer;

    @Autowired
    private ConnectionBorrowCountingConfiguration.BorrowCounter borrows;

    private final List<Connection> held = new ArrayList<>();

    @AfterEach
    void releaseConnections() throws SQLException {
        for (Connection connection : held) {
            connection.close();
        }
        held.clear();
    }

    @Test
    void eventDetailAnswersServerBusyAndRecoversWhenAConnectionIsFree() throws Exception {
        String eventId = registeredId(validBody());

        Reply busy = whilePoolIsExhausted(get("/api/v1/events/{id}", eventId).header("Authorization", bearer(partner)));

        busy.assertServerBusy();
        assertThat(perform(get("/api/v1/events/{id}", eventId).header("Authorization", bearer(partner)))
                        .getStatus())
                .isEqualTo(200);
    }

    @Test
    void instantRecommendationAnswersServerBusy() throws Exception {
        whilePoolIsExhausted(post("/api/v1/instant-recommendations")
                        .header("Authorization", bearer(partner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"genres\":[\"ROCK\"]}"))
                .assertServerBusy();
    }

    @Test
    void playbackUrlAnswersServerBusy() throws Exception {
        String eventId = registeredId(validBody());

        whilePoolIsExhausted(get(
                                "/api/v1/events/{e}/recommendations/{r}/music/{m}/audio-url",
                                eventId,
                                UUID.randomUUID(),
                                UUID.randomUUID())
                        .header("Authorization", bearer(partner)))
                .assertServerBusy();
    }

    @Test
    void eventRegistrationAnswersServerBusyAndTheSameKeyRegistersOnceTheConnectionIsBack() throws Exception {
        Reply busy = whilePoolIsExhausted(eventRegistration("0192f3b0-7c1e-7a2b-9d4e-1a2b3c4d5e6f"));

        busy.assertServerBusy();
        assertThat(perform(eventRegistration("0192f3b0-7c1e-7a2b-9d4e-1a2b3c4d5e6f"))
                        .getStatus())
                .isEqualTo(201);
    }

    @Test
    void eventRegistrationAnswersServerBusyEvenWhenTheWaitFailureCarriesALockTimeoutState() throws Exception {
        doThrow(new DataAccessResourceFailureException(
                        "연결을 열지 못했다",
                        new SQLTransientConnectionException("대기 상한 초과", new SQLException("잠금 대기", "55P03"))))
                .when(eventRepository)
                .findByEventPartnerIdAndIdempotencyKey(any(), any());

        assertThat(perform(eventRegistration("0192f3b0-7c1e-7a2b-9d4e-1a2b3c4d5e70")))
                .satisfies(response -> {
                    assertThat(response.getStatus()).isEqualTo(503);
                    assertThat(response.getContentAsString()).contains("\"code\":\"SERVER_BUSY\"");
                });
    }

    @Test
    void loginAnswersServerBusyAndRejectsAnUnknownAccountOnceTheConnectionIsBack() throws Exception {
        RequestBuilder login = post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"nobody@example.com\",\"password\":\"wrong-password-1\"}");

        whilePoolIsExhausted(login).assertServerBusy();
        assertThat(perform(login).getStatus()).isEqualTo(401);
    }

    @Test
    void refreshTokenReissueAnswersServerBusy() throws Exception {
        String refreshToken = tokenIssuer
                .issue(partner.getId(), partner.getRole())
                .refreshToken()
                .value();

        whilePoolIsExhausted(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .assertServerBusy();
    }

    @Test
    void answersJsonEvenWhenTheClientOnlyAcceptsHtml() throws Exception {
        String eventId = registeredId(validBody());

        whilePoolIsExhausted(get("/api/v1/events/{id}", eventId)
                        .accept(MediaType.TEXT_HTML)
                        .header("Authorization", bearer(partner)))
                .assertServerBusy();
    }

    @Test
    void aPrivateEventAndAMissingEventGetTheSameResponseWhenThePoolIsExhausted() throws Exception {
        java.util.Map<String, Object> body = validBody();
        body.put("visibility", "PRIVATE");
        String privateId = registeredId(body);
        User artist = newUser(UserRole.ARTIST, "viewer@example.com");

        Reply privateEvent =
                whilePoolIsExhausted(get("/api/v1/events/{id}", privateId).header("Authorization", bearer(artist)));
        Reply missingEvent = whilePoolIsExhausted(
                get("/api/v1/events/{id}", UUID.randomUUID()).header("Authorization", bearer(artist)));

        privateEvent.assertServerBusy();
        assertThat(privateEvent.sameAs(missingEvent))
                .as("있는 PRIVATE 행사와 없는 행사의 응답")
                .isTrue();
    }

    @Test
    void eventDetailBorrowsTwoConnectionsWhenThePoolIsFree() throws Exception {
        java.util.Map<String, Object> body = validBody();
        body.put("visibility", "PRIVATE");
        String privateId = registeredId(body);
        User artist = newUser(UserRole.ARTIST, "viewer@example.com");
        int before = borrows.count();

        perform(get("/api/v1/events/{id}", privateId).header("Authorization", bearer(artist)));

        // 탈퇴 확인 필터의 계정 조회 1번 + 처리기 트랜잭션 시작 1번(ADR db_timeouts/01 연결을 빌리는 횟수)
        assertThat(borrows.count() - before).isEqualTo(2);
    }

    /** 시연 서버 쓰기 판정(DemoWriteFilter)이 처리기와 같은 응답을 쓰는지 본다(ADR db_timeouts/03 시험 9). */
    @Nested
    @TestPropertySource(
            properties = {"nsu.test.demo-write.real-decision=true", "app.demo-write.allowed-emails=partner@example.com"
            })
    class DemoWrite {

        @Test
        void theFilterAnswersTheSameResponseAsTheHandler() throws Exception {
            String eventId = registeredId(validBody());

            Reply filter = whilePoolIsExhausted(
                    post("/api/v1/events/{id}/recommendations", eventId).header("Authorization", bearer(partner)));
            Reply handler =
                    whilePoolIsExhausted(get("/api/v1/events/{id}", eventId).header("Authorization", bearer(partner)));

            filter.assertServerBusy();
            assertThat(filter.sameAs(handler)).as("필터와 처리기의 응답").isTrue();
        }
    }

    private RequestBuilder eventRegistration(String idempotencyKey) throws Exception {
        return post("/api/v1/events")
                .header("Authorization", bearer(partner))
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(validBody()));
    }

    private MockHttpServletResponse perform(RequestBuilder request) throws Exception {
        return mockMvc.perform(request).andReturn().getResponse();
    }

    private Reply whilePoolIsExhausted(RequestBuilder request) throws Exception {
        int size = dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize();
        for (int i = 0; i < size; i++) {
            held.add(dataSource.getConnection());
        }
        long startedAt = System.nanoTime();
        try {
            return new Reply(perform(request), Duration.ofNanos(System.nanoTime() - startedAt));
        } finally {
            releaseConnections();
        }
    }

    private record Reply(MockHttpServletResponse response, Duration elapsed) {

        void assertServerBusy() throws Exception {
            assertThat(response.getStatus()).isEqualTo(503);
            assertThat(response.getHeader("Retry-After")).isEqualTo("1");
            assertThat(response.getContentType()).startsWith("application/json");
            assertThat(response.getContentAsString()).contains("\"code\":\"SERVER_BUSY\"");
            assertThat(elapsed).isLessThan(WITHIN);
        }

        boolean sameAs(Reply other) throws Exception {
            return response.getStatus() == other.response.getStatus()
                    && java.util.Objects.equals(
                            response.getHeader("Retry-After"), other.response.getHeader("Retry-After"))
                    && java.util.Objects.equals(response.getContentType(), other.response.getContentType())
                    && response.getContentAsString().equals(other.response.getContentAsString());
        }
    }
}

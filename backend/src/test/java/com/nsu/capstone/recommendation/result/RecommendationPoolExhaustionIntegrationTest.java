package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.aiserver.AiServerAuth;
import com.nsu.capstone.global.exception.ConnectionWaitFailure;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.music.domain.RightsBasis;
import com.nsu.capstone.recommendation.eligibility.domain.MusicCandidate;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;

/**
 * 연결 풀이 찬 서버의 행사 추천(NSU-224, ADR db_timeouts/01 Decision 6). 운영 설정이 30초로 돌아가면 실패해야 하므로
 * 이 클래스에서는 {@code connection-timeout}을 덮지 않는다.
 */
class RecommendationPoolExhaustionIntegrationTest extends EventIntegrationTestBase {

    private static final FakeAiServer AI = startAi();

    @MockitoBean
    private MusicCatalog catalog;

    @MockitoSpyBean
    private MappingGate mappingGate;

    @Autowired
    private DataSource dataSource;

    @TestBean
    private AiMusicSearch aiSearch;

    static AiMusicSearch aiSearch() {
        return AiMusicSearch.create(
                new AiSearchProperties(
                        AI.baseUrl(),
                        Duration.ofSeconds(10),
                        Duration.ofSeconds(10),
                        Duration.ofSeconds(180),
                        Duration.ofSeconds(5),
                        100),
                AiServerAuth.withoutToken());
    }

    private final List<Connection> held = new CopyOnWriteArrayList<>();

    @BeforeEach
    void resetAi() {
        AI.reset();
    }

    @AfterEach
    void releaseConnections() throws SQLException {
        for (Connection connection : held) {
            connection.close();
        }
        held.clear();
    }

    @Test
    void failsWithinSecondsWithoutCallingTheAiWhenNoConnectionIsFree() throws Exception {
        String eventId = registeredId(validBody());
        AI.respond(200, rankingOfOneEligibleSong());
        exhaustPool();

        long startedAt = System.nanoTime();
        generate(eventId)
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "1"))
                .andExpect(jsonPath("$.code").value("SERVER_BUSY"));
        Duration elapsed = Duration.ofNanos(System.nanoTime() - startedAt);

        releaseConnections();
        assertThat(elapsed).isLessThan(Duration.ofSeconds(5));
        assertThat(AI.requests()).isEmpty();
        assertThat(savedResults()).isZero();
        // 연결이 돌아오면 같은 요청이 AI까지 간다. 위의 0건이 준비 부족 때문이 아니라는 확인이다.
        generate(eventId).andExpect(status().isCreated());
        assertThat(AI.requests()).hasSize(1);
    }

    /** 재확인이 연결을 기다리다 실패해도 응답은 SERVER_BUSY이고, 같은 요청에 다른 code의 ERROR와 스택이 함께 남지 않는다(ADR db_timeouts/03 Decision 7). */
    @Test
    void answersServerBusyWithoutAnAiSearchErrorLogWhenTheRecheckWaitsForAConnection() throws Exception {
        String eventId = registeredId(validBody());
        AI.reply(exchange -> {
            try {
                exhaustPool();
            } catch (SQLException failed) {
                throw new IOException("연결 풀을 비우지 못했다", failed);
            }
            FakeAiServer.write(exchange, 503, RETRYABLE_ERROR);
        });
        AI.respond(200, rankingOfOneEligibleSong());
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        root.addAppender(logs);
        try {
            generate(eventId)
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(header().string("Retry-After", "1"))
                    .andExpect(jsonPath("$.code").value("SERVER_BUSY"));
        } finally {
            root.detachAppender(logs);
        }

        assertThat(logs.list)
                .filteredOn(log -> log.getLevel().isGreaterOrEqual(Level.ERROR))
                .extracting(ILoggingEvent::getLoggerName)
                .doesNotContain(AiMusicSearch.class.getName());
        assertThat(logs.list)
                .filteredOn(log -> log.getLoggerName().equals(ConnectionWaitFailure.class.getName()))
                .hasSize(1);
        releaseConnections();
        assertThat(savedResults()).isZero();
    }

    private void exhaustPool() throws SQLException {
        int size = dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize();
        for (int i = 0; i < size; i++) {
            held.add(dataSource.getConnection());
        }
    }

    private ResultActions generate(String eventId) throws Exception {
        return mockMvc.perform(
                post("/api/v1/events/{eventId}/recommendations", eventId).header("Authorization", bearer(partner)));
    }

    private String rankingOfOneEligibleSong() {
        User artist = newUser(UserRole.ARTIST, "pool-artist@example.com");
        jdbcTemplate.update("""
                INSERT INTO artist_profiles
                    (user_id, name, bio, artist_types, genres, region_codes, fee_min, fee_max, updated_at)
                VALUES (?, '노을밴드', NULL, ARRAY['BAND'], ARRAY[]::varchar[], ARRAY['11680'], 300000, 500000, now())
                """, artist.getId());
        jdbcTemplate.update("""
                INSERT INTO artist_schedules (id, user_id, start_at, end_at, status)
                VALUES (gen_random_uuid(), ?, '2026-11-06 17:00:00+09', '2026-11-06 20:00:00+09', 'AVAILABLE')
                """, artist.getId());
        UUID musicId = new SongRows(jdbcTemplate, uuidV7Generator).song(artist.getId(), "첫 곡");
        MusicFacts facts = new MusicFacts(
                musicId,
                artist.getId(),
                "첫 곡",
                false,
                OptionalLong.of(1),
                RightsBasis.DECLARED,
                false,
                true,
                Instant.parse("2026-09-01T00:00:00Z"));
        when(catalog.activeCandidates())
                .thenReturn(List.of(new MusicCandidate(musicId, 1, artist.getId(), RightsBasis.DECLARED, false)));
        when(catalog.facts(anyCollection())).thenReturn(Map.of(musicId, facts));
        doReturn(Optional.of(new SearchQuery("an energetic rock song", 1)))
                .when(mappingGate)
                .admit(any());
        return """
                {"resultVersion":"v1","results":[\
                {"musicId":"%s","audioRevision":1,"rank":1,"musicSimilarity":90.0,"details":null}]}""".formatted(musicId);
    }

    private int savedResults() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM recommendation_results", Integer.class);
    }

    private static final String RETRYABLE_ERROR = """
            {"code":"MODEL_UNAVAILABLE","message":"Model is loading.","retryable":true,"requestId":"req-example"}""";

    private static FakeAiServer startAi() {
        try {
            return new FakeAiServer();
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }
}

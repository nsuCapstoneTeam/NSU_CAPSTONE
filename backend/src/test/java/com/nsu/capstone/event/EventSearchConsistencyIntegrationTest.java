package com.nsu.capstone.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.artist.schedule.ArtistSchedules;
import com.nsu.capstone.artist.schedule.SavedArtistSchedule;
import com.nsu.capstone.artist.schedule.ScheduleWindow;
import com.nsu.capstone.event.application.EventService;
import com.nsu.capstone.event.repository.EventSearchRepository;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.recommendation.eligibility.infrastructure.SavedArtistProfileReader;
import com.nsu.capstone.recommendation.eligibility.infrastructure.SavedArtistScheduleReader;
import com.nsu.capstone.verification.identity.IdentityVerifications;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@DisplayName("행사 찾기: 한 요청은 한 시점으로 읽고, 판정 조회가 실패하면 목록 전체가 500이다(ADR 07 결정 6·7)")
class EventSearchConsistencyIntegrationTest extends EventSearchTestBase {

    @Autowired
    EventService eventService;

    @Autowired
    ArtistSchedules artistSchedules;

    @Autowired
    PlatformTransactionManager transactionManager;

    @MockitoSpyBean
    IdentityVerifications identityVerifications;

    @MockitoSpyBean
    SavedArtistProfileReader profileReader;

    @MockitoSpyBean
    SavedArtistScheduleReader scheduleReader;

    @MockitoSpyBean
    EventSearchRepository searchRepository;

    @Test
    @DisplayName("첫 문장 뒤에 다른 트랜잭션이 커밋한 행사 삭제와 일정 변경은 그 요청의 결과에 섞이지 않는다")
    void readsEventsAndEntitlementFromOneSnapshot() throws Exception {
        User artist = verifiedArtist("singer@example.com");
        String hidden = registeredId(weddingOn("2026-11-07"));
        addSchedule(artist, "2026-11-07", "10:00", "14:00", "AVAILABLE");
        String open = registeredId(startingAt("2026-11-14", "12:00"));
        TransactionTemplate otherConnection = new TransactionTemplate(transactionManager);
        otherConnection.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        doAnswer(invocation -> {
                    Object verified = invocation.callRealMethod();
                    otherConnection.executeWithoutResult(tx -> {
                        eventService.delete(UUID.fromString(open), partner.getId());
                        jdbcTemplate.update("DELETE FROM artist_schedules WHERE user_id = ?", artist.getId());
                    });
                    return verified;
                })
                .when(identityVerifications)
                .isVerifiedArtist(artist.getId());

        assertThat(foundIds(artist)).containsExactly(hidden, open);

        reset(identityVerifications);
        assertThat(foundIds(artist)).as("다음 요청은 커밋한 값을 본다").isEmpty();
    }

    @Test
    @DisplayName("지역별 행사 수도 첫 문장 뒤에 커밋한 삭제를 섞지 않는다")
    void countsFromOneSnapshot() throws Exception {
        User artist = verifiedArtist("singer@example.com");
        String open = registeredId(startingAt("2026-11-14", "12:00"));
        TransactionTemplate otherConnection = new TransactionTemplate(transactionManager);
        otherConnection.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        doAnswer(invocation -> {
                    Object verified = invocation.callRealMethod();
                    otherConnection.executeWithoutResult(
                            tx -> eventService.delete(UUID.fromString(open), partner.getId()));
                    return verified;
                })
                .when(identityVerifications)
                .isVerifiedArtist(artist.getId());

        perform("/api/v1/events/region-counts", artist)
                .andExpect(jsonPath("$.total").value(1));

        reset(identityVerifications);
        perform("/api/v1/events/region-counts", artist)
                .andExpect(jsonPath("$.total").value(0));
    }

    @Test
    @DisplayName("visibility=PUBLIC이면 판정에 필요한 값을 읽지 않는다")
    void skipsJudgementWhenOnlyPublicEventsAreAsked() throws Exception {
        User artist = verifiedArtist("singer@example.com");
        registeredId(weddingOn("2026-11-07"));

        assertThat(foundIds(artist, "visibility=PUBLIC")).isEmpty();

        verifyNoInteractions(identityVerifications, profileReader, scheduleReader);
    }

    @ParameterizedTest(name = "{0} 조회 실패")
    @ValueSource(strings = {"본인확인", "프로필", "후보", "일정"})
    @DisplayName("판정 조회가 예외면 500이고, 숨은 PRIVATE 행사가 있든 없든 응답이 같다")
    void failsTheWholeListRegardlessOfHiddenEvents(String source) throws Exception {
        User artist = verifiedArtist("singer@example.com");
        registeredId(startingAt("2026-11-14", "12:00"));
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("조회 실패");
        switch (source) {
            case "본인확인" -> doThrow(failure).when(identityVerifications).isVerifiedArtist(artist.getId());
            case "프로필" -> doThrow(failure).when(profileReader).findByArtistIds(any());
            case "후보" -> doThrow(failure).when(searchRepository).findPrivateCandidates(any(), any(), any(), any());
            default -> doThrow(failure).when(scheduleReader).findTouchingAny(any(), any());
        }

        String withoutPrivate = failedBody(artist);
        registeredId(weddingOn("2026-11-07"));

        assertThat(failedBody(artist)).isEqualTo(withoutPrivate);
    }

    private String failedBody(User viewer) throws Exception {
        return search(viewer)
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_SERVER_ERROR"))
                .andReturn()
                .getResponse()
                .getContentAsString();
    }

    @Test
    @DisplayName("일정은 후보 시간대에 걸치거나 맞닿는 것만 읽고, 시간대가 22,000개여도 읽는다")
    void readsOnlySchedulesTouchingTheCandidateWindows() throws Exception {
        User artist = verifiedArtist("singer@example.com");
        addSchedule(artist, "2026-11-07", "10:00", "14:00", "AVAILABLE");
        addSchedule(artist, "2027-06-01", "10:00", "14:00", "AVAILABLE");
        addSchedule(artist, "2028-06-01", "10:00", "14:00", "BOOKED");
        addSchedule(artist, "2029-11-07", "10:00", "12:00", "AVAILABLE");
        jdbcTemplate.update(
                "INSERT INTO artist_schedules (id, user_id, start_at, end_at, status, title) "
                        + "VALUES (?, ?, '2029-11-30 12:00:00+09', '2029-12-01 12:00:00+09', 'HOLD', NULL)",
                uuidV7Generator.generate(),
                artist.getId());
        List<ScheduleWindow> windows = List.of(noonOf(2026, 11, 7), noonOf(2029, 11, 7), noonOf(2029, 12, 1));

        assertThat(artistSchedules.findTouchingAny(artist.getId(), windows))
                .extracting(SavedArtistSchedule::start)
                .containsExactly(
                        LocalDateTime.of(2026, 11, 7, 10, 0),
                        LocalDateTime.of(2029, 11, 7, 10, 0),
                        LocalDateTime.of(2029, 11, 30, 12, 0));
        assertThat(artistSchedules.findTouchingAny(artist.getId(), List.of())).isEmpty();
        assertThat(artistSchedules.findTouchingAny(artist.getId(), Collections.nCopies(22_000, noonOf(2026, 11, 7))))
                .hasSize(1);
    }

    private static ScheduleWindow noonOf(int year, int month, int day) {
        return new ScheduleWindow(LocalDateTime.of(year, month, day, 12, 0), LocalDateTime.of(year, month, day, 13, 0));
    }
}

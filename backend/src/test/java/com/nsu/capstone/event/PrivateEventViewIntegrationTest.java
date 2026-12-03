package com.nsu.capstone.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.application.CanViewPrivateEvent;
import com.nsu.capstone.event.application.EventService;
import com.nsu.capstone.event.recommendation.EventRecommendationInputService;
import com.nsu.capstone.event.repository.EventRepository;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.verification.identity.IdentityVerifications;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.ClassUtils;

@DisplayName("PRIVATE 행사 열람: 조건에 맞는 아티스트만 본다(03 행사 API §4)")
class PrivateEventViewIntegrationTest extends EventIntegrationTestBase {

    @Autowired
    ApplicationContext context;

    @Autowired
    EventRecommendationInputService recommendationInput;

    @Autowired
    EventService eventService;

    @Autowired
    PlatformTransactionManager transactionManager;

    @MockitoSpyBean
    IdentityVerifications identityVerifications;

    @MockitoSpyBean
    EventRepository eventRepository;

    @MockitoSpyBean
    CanViewPrivateEvent canViewPrivateEvent;

    /** 본인확인 행은 users를 참조한다. 다음 테스트의 준비가 users를 지울 수 있게 여기서 지운다. */
    @AfterEach
    void deleteIdentityRows() {
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
    }

    @Test
    @DisplayName("조건에 맞는 아티스트는 본인확인을 마치기 전에는 404, 마친 뒤에는 200으로 본다")
    void matchingArtistSeesThePrivateEventOnlyAfterIdentityVerification() throws Exception {
        String eventId = registeredId(privateBody());
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        saveMatchingProfile(artist);
        addAvailableSchedule(artist);

        view(artist, eventId).andExpect(status().isNotFound());

        verifyIdentity(artist);

        view(artist, eventId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(eventId));
    }

    @Test
    @DisplayName("CanViewPrivateEvent 빈은 하나이고 조건 판정 구현이다")
    void theOnlyPrivateViewJudgementIsTheMatchingArtistOne() {
        assertThat(context.getBeansOfType(CanViewPrivateEvent.class).values())
                .singleElement()
                .satisfies(bean -> assertThat(ClassUtils.getUserClass(bean).getSimpleName())
                        .isEqualTo("MatchingArtistCanViewPrivateEvent"));
    }

    @Test
    @DisplayName("거부한 404의 본문은 없는 행사의 404와 같다. EVENT_PARTNER, 정지된 ARTIST, 장르가 안 맞는 ARTIST")
    void rejectionLooksExactlyLikeAMissingEvent() throws Exception {
        String eventId = registeredId(privateBody());
        User stranger = newUser(UserRole.EVENT_PARTNER, "stranger@example.com");
        User suspended = matchingArtist("suspended@example.com");
        jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", suspended.getId());
        User otherGenre = matchingArtist("ballad@example.com");
        saveProfile(otherGenre, List.of("BALLAD"));

        for (User viewer : List.of(stranger, suspended, otherGenre)) {
            String missing = notFoundBody(viewer, UUID.randomUUID().toString());

            assertThat(notFoundBody(viewer, eventId)).as(viewer.getEmail()).isEqualTo(missing);
        }
    }

    @Test
    @DisplayName("조건에 맞는 아티스트는 시작한 행사도 취소한 행사도 본다")
    void matchingArtistStillSeesStartedAndCancelledEvents() throws Exception {
        String started = registeredId(privateBody());
        String cancelled = registeredId(privateBody());
        User artist = matchingArtist("artist@example.com");
        mockMvc.perform(put("/api/v1/events/" + cancelled + "/cancellation").header("Authorization", bearer(partner)))
                .andExpect(status().isOk());
        clock.set(Instant.parse("2026-11-06T09:30:00Z")); // 18:30 (Asia/Seoul), 행사 중

        view(artist, started).andExpect(status().isOk());
        view(artist, cancelled)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    @DisplayName("PRIVATE 행사의 수정·취소·삭제·추천 입력은 조건에 맞든 아니든 404이고 판정 조회가 돌지 않는다")
    void nonOwnerWritesAreNotFoundWithoutAnyJudgementQuery() throws Exception {
        String eventId = registeredId(privateBody());
        User matching = matchingArtist("artist@example.com");
        User otherGenre = matchingArtist("ballad@example.com");
        saveProfile(otherGenre, List.of("BALLAD"));
        clearInvocations(identityVerifications);

        for (User artist : List.of(matching, otherGenre)) {
            update(artist, eventId, privateBody()).andExpect(status().isNotFound());
            mockMvc.perform(put("/api/v1/events/" + eventId + "/cancellation").header("Authorization", bearer(artist)))
                    .andExpect(status().isNotFound());
            mockMvc.perform(delete("/api/v1/events/" + eventId).header("Authorization", bearer(artist)))
                    .andExpect(status().isNotFound());
            assertThatThrownBy(() ->
                            recommendationInput.snapshotForRecommendation(UUID.fromString(eventId), artist.getId()))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            rejected -> assertThat(rejected.getErrorCode()).isEqualTo(ErrorCode.EVENT_NOT_FOUND));
        }

        verifyNoInteractions(identityVerifications);
    }

    @Test
    @DisplayName("상세 조회로 PRIVATE 행사를 보는 아티스트도 댓글 목록과 작성은 404이고 열람 판정이 돌지 않는다")
    void commentRequestsOnAPrivateEventNeverConsultTheViewJudgement() throws Exception {
        String eventId = registeredId(privateBody());
        User artist = matchingArtist("artist@example.com");
        view(artist, eventId).andExpect(status().isOk());
        verify(canViewPrivateEvent).canView(any(), eq(artist.getId()));
        clearInvocations(canViewPrivateEvent);
        String comments = "/api/v1/events/" + eventId + "/comments";

        mockMvc.perform(get(comments).header("Authorization", bearer(artist)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));
        mockMvc.perform(post(comments)
                        .header("Authorization", bearer(artist))
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("body", "댓글"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));

        verifyNoInteractions(canViewPrivateEvent);
    }

    @Test
    @DisplayName("PUBLIC 행사를 조건에 맞는 아티스트가 고치려 하면 403이다")
    void matchingArtistCannotUpdateAPublicEvent() throws Exception {
        String eventId = registeredId(validBody());
        User artist = matchingArtist("artist@example.com");

        update(artist, eventId, validBody()).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("판정 조회만 실패해도 없는 행사와 같은 404와 본문이다")
    void failingJudgementLooksExactlyLikeAMissingEvent() throws Exception {
        String eventId = registeredId(privateBody());
        User artist = matchingArtist("artist@example.com");
        doThrow(new QueryTimeoutException("본인확인 조회 시간 초과"))
                .when(identityVerifications)
                .isVerifiedArtist(artist.getId());
        String missing = notFoundBody(artist, UUID.randomUUID().toString());

        assertThat(notFoundBody(artist, eventId)).isEqualTo(missing);
    }

    @Test
    @DisplayName("행사 조회가 실패하면 판정 실패와 달리 500이다")
    void failingEventReadIsAServerError() throws Exception {
        String eventId = registeredId(privateBody());
        User artist = matchingArtist("artist@example.com");
        doThrow(new QueryTimeoutException("행사 조회 시간 초과")).when(eventRepository).findByIdAndDeletedAtIsNull(any());

        view(artist, eventId).andExpect(status().isInternalServerError());
    }

    @Test
    @DisplayName("행사를 읽은 뒤 삭제와 본인확인이 차례로 커밋되면 404다. 행사와 열람 자격을 한 시점으로 읽는다")
    void eventAndEntitlementAreReadFromOneSnapshot() throws Exception {
        String eventId = registeredId(privateBody());
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        saveMatchingProfile(artist);
        addAvailableSchedule(artist);
        TransactionTemplate otherConnection = new TransactionTemplate(transactionManager);
        otherConnection.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        // 행사를 읽은 뒤, 본인확인을 조회하기 직전에 다른 연결이 두 변경을 차례로 커밋한다
        doAnswer(invocation -> {
                    otherConnection.executeWithoutResult(
                            status -> eventService.delete(UUID.fromString(eventId), partner.getId()));
                    otherConnection.executeWithoutResult(status -> verifyIdentity(artist));
                    return invocation.callRealMethod();
                })
                .when(identityVerifications)
                .isVerifiedArtist(artist.getId());

        view(artist, eventId).andExpect(status().isNotFound());

        verify(identityVerifications).isVerifiedArtist(artist.getId());
        // 콜백이 예외로 끝나도 404가 되므로, 두 변경이 실제로 커밋됐는지 따로 확인한다
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM events WHERE id = ? AND deleted_at IS NOT NULL",
                        Integer.class,
                        UUID.fromString(eventId)))
                .as("행사 삭제 커밋")
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM identity_verifications WHERE user_id = ?", Integer.class, artist.getId()))
                .as("본인확인 기록 커밋")
                .isEqualTo(1);
    }

    private User matchingArtist(String email) throws Exception {
        User artist = newUser(UserRole.ARTIST, email);
        saveMatchingProfile(artist);
        addAvailableSchedule(artist);
        verifyIdentity(artist);
        return artist;
    }

    private String notFoundBody(User viewer, String eventId) throws Exception {
        return view(viewer, eventId)
                .andExpect(status().isNotFound())
                .andReturn()
                .getResponse()
                .getContentAsString();
    }

    private ResultActions update(User caller, String eventId, Map<String, Object> body) throws Exception {
        return mockMvc.perform(put("/api/v1/events/" + eventId)
                .header("Authorization", bearer(caller))
                .contentType(APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    private Map<String, Object> privateBody() {
        Map<String, Object> body = validBody();
        body.put("visibility", "PRIVATE");
        return body;
    }

    private ResultActions view(User viewer, String eventId) throws Exception {
        return mockMvc.perform(get("/api/v1/events/" + eventId).header("Authorization", bearer(viewer)));
    }

    /** {@link #privateBody()}의 행사(11680, BAND, ROCK·POP, 예산 300,000~500,000)에 맞는 프로필. */
    private void saveMatchingProfile(User artist) throws Exception {
        saveProfile(artist, List.of("ROCK"));
    }

    private void saveProfile(User artist, List<String> genres) throws Exception {
        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("name", "밴드");
        profile.put("bio", null);
        profile.put("artistTypes", List.of("BAND"));
        profile.put("genres", genres);
        profile.put("regionCodes", List.of("11"));
        profile.put("feeMin", 300000);
        profile.put("feeMax", 800000);
        mockMvc.perform(put("/api/v1/me/artist-profile")
                        .header("Authorization", bearer(artist))
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(profile)))
                .andExpect(status().isOk());
    }

    /** 행사 시간(2026-11-06 18:00~19:00)을 덮는 AVAILABLE 일정. */
    private void addAvailableSchedule(User artist) {
        jdbcTemplate.update(
                "INSERT INTO artist_schedules (id, user_id, start_at, end_at, status, title) "
                        + "VALUES (?, ?, CAST(? AS timestamptz), CAST(? AS timestamptz), 'AVAILABLE', NULL)",
                uuidV7Generator.generate(),
                artist.getId(),
                "2026-11-06 17:00:00+09",
                "2026-11-06 20:00:00+09");
    }

    private void verifyIdentity(User artist) {
        UUID attemptId = uuidV7Generator.generate();
        jdbcTemplate.update(
                "INSERT INTO identity_verification_attempts "
                        + "(id, user_id, status, rejection_reason, created_at, expires_at, closed_at) "
                        + "VALUES (?, ?, 'VERIFIED', NULL, now(), now() + interval '15 minutes', now())",
                attemptId,
                artist.getId());
        jdbcTemplate.update(
                "INSERT INTO identity_verifications "
                        + "(id, user_id, attempt_id, source, mock_name_ciphertext, verified_at) "
                        + "VALUES (?, ?, ?, 'SANDBOX', NULL, now())",
                uuidV7Generator.generate(),
                artist.getId(),
                attemptId);
    }
}

package com.nsu.capstone.event.recommendation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.event.domain.EventType;
import com.nsu.capstone.event.domain.Genre;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 추천을 만들 수 있는 조건과 snapshot(03 행사 API §8.1·§8.2). 추천 API 자체는 NSU-63이다. */
@DisplayName("추천 입력을 만들 수 있는 조건")
class EventRecommendationInputIntegrationTest extends EventIntegrationTestBase {

    static final Instant START = Instant.parse("2026-11-06T09:00:00Z");

    @Autowired
    EventRecommendationInputService inputService;

    UUID idOf(String id) {
        return UUID.fromString(id);
    }

    void cancel(String id) throws Exception {
        mockMvc.perform(put("/api/v1/events/" + id + "/cancellation").header("Authorization", bearer(partner)))
                .andExpect(status().isOk());
    }

    void assertRejectedWith(UUID eventId, User caller, ErrorCode expected) {
        assertThatThrownBy(() -> inputService.snapshotForRecommendation(eventId, caller.getId()))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(expected));
    }

    @Test
    @DisplayName("등록자는 시작 전 OPEN 행사의 snapshot을 받는다")
    void ownerGetsSnapshotOfAnOpenEventThatHasNotStarted() throws Exception {
        UUID id = idOf(registeredId(validBody()));

        EventSnapshot snapshot = inputService.snapshotForRecommendation(id, partner.getId());

        assertThat(snapshot.eligibility().start()).isEqualTo(LocalDateTime.of(2026, 11, 6, 18, 0));
        assertThat(snapshot.eligibility().regionCode()).isEqualTo("11680");
        assertThat(snapshot.conditions().eventType()).isEqualTo(EventType.UNIVERSITY_FESTIVAL);
        assertThat(snapshot.conditions().genres()).containsExactly(Genre.POP, Genre.ROCK);
    }

    @Test
    @DisplayName("추천 결과 재생은 등록자만 하고, 취소하거나 시작한 행사도 통과한다")
    void recommendationResultAccessIsForTheOwnerEvenAfterCancelOrStart() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        String publicId = registeredId(validBody());
        Map<String, Object> privateBody = validBody();
        privateBody.put("visibility", "PRIVATE");
        String privateId = registeredId(privateBody);
        cancel(publicId);
        clock.set(START);

        inputService.requireRecommendationResultAccess(idOf(publicId), partner.getId());
        inputService.requireRecommendationResultAccess(idOf(privateId), partner.getId());
        assertThatThrownBy(() -> inputService.requireRecommendationResultAccess(idOf(publicId), artist.getId()))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
        assertThatThrownBy(() -> inputService.requireRecommendationResultAccess(idOf(privateId), artist.getId()))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.EVENT_NOT_FOUND));
        assertThatThrownBy(() -> inputService.requireRecommendationResultAccess(UUID.randomUUID(), partner.getId()))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.EVENT_NOT_FOUND));
    }

    @Test
    @DisplayName("권한을 행사 상태보다 먼저 검사한다")
    void permissionIsCheckedBeforeEventState() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        String publicId = registeredId(validBody());
        Map<String, Object> privateBody = validBody();
        privateBody.put("visibility", "PRIVATE");
        String privateId = registeredId(privateBody);
        cancel(publicId);
        cancel(privateId);
        clock.set(START);

        assertRejectedWith(idOf(publicId), artist, ErrorCode.ACCESS_DENIED);
        assertRejectedWith(idOf(privateId), artist, ErrorCode.EVENT_NOT_FOUND);
        assertRejectedWith(UUID.randomUUID(), partner, ErrorCode.EVENT_NOT_FOUND);
    }

    @Test
    @DisplayName("취소와 시작이 겹치면 EVENT_CANCELLED를 먼저 돌려준다")
    void cancelledEventIsRejectedBeforeStartedEvent() throws Exception {
        UUID cancelled = idOf(registeredId(validBody()));
        UUID started = idOf(registeredId(validBody()));
        UUID both = idOf(registeredId(validBody()));
        cancel(cancelled.toString());
        cancel(both.toString());
        clock.set(START);

        assertRejectedWith(cancelled, partner, ErrorCode.EVENT_CANCELLED);
        assertRejectedWith(started, partner, ErrorCode.EVENT_ALREADY_STARTED);
        assertRejectedWith(both, partner, ErrorCode.EVENT_CANCELLED);
    }

    @Test
    @DisplayName("지금 시작하는 행사는 이미 시작한 행사로 본다")
    void eventStartingExactlyNowIsAlreadyStarted() throws Exception {
        UUID id = idOf(registeredId(validBody()));
        clock.set(START.minusSeconds(1));
        assertThat(inputService.snapshotForRecommendation(id, partner.getId())).isNotNull();

        clock.set(START);
        assertRejectedWith(id, partner, ErrorCode.EVENT_ALREADY_STARTED);
    }

    @Test
    @DisplayName("삭제한 행사는 등록자에게도 EVENT_NOT_FOUND다")
    void deletedEventIsNotFoundForTheOwnerToo() throws Exception {
        UUID id = idOf(registeredId(validBody()));
        mockMvc.perform(delete("/api/v1/events/" + id).header("Authorization", bearer(partner)))
                .andExpect(status().isNoContent());

        assertRejectedWith(id, partner, ErrorCode.EVENT_NOT_FOUND);
    }

    @Test
    @DisplayName("저장한 행사의 지문은 추천 입력이 바뀔 때만 달라진다")
    void fingerprintOfStoredEventChangesOnlyWhenRecommendationInputsChange() throws Exception {
        String id = registeredId(validBody());
        EventFingerprint before = inputService
                .snapshotForRecommendation(idOf(id), partner.getId())
                .fingerprint();

        Map<String, Object> renamed = validBody();
        renamed.put("name", "이름만 바꿈");
        renamed.put("genres", List.of("POP", "ROCK"));
        renamed.put("visibility", "PRIVATE");
        renamed.remove("details");
        replace(id, renamed);
        assertThat(inputService
                        .snapshotForRecommendation(idOf(id), partner.getId())
                        .fingerprint())
                .isEqualTo(before);

        Map<String, Object> moved = validBody();
        moved.put("endDate", "2026-11-07");
        moved.put("endTime", "18:00");
        // 위에서 PRIVATE로 바꿨으므로 PUBLIC으로 되돌리는 수정은 revision이 필요하다(03 §5.4)
        moved.put(
                "revision",
                jdbcTemplate.queryForObject("SELECT revision FROM events WHERE id = ?", Long.class, idOf(id)));
        replace(id, moved);
        assertThat(inputService
                        .snapshotForRecommendation(idOf(id), partner.getId())
                        .fingerprint())
                .isNotEqualTo(before);

        replace(id, validBody());
        assertThat(inputService
                        .snapshotForRecommendation(idOf(id), partner.getId())
                        .fingerprint())
                .isEqualTo(before);
    }

    @Test
    @DisplayName("현재 지문은 취소하고 시작 시각이 지난 행사에도 돌려준다")
    void currentFingerprintIsReturnedForACancelledAndStartedEventToo() throws Exception {
        String id = registeredId(validBody());
        EventFingerprint saved = inputService
                .snapshotForRecommendation(idOf(id), partner.getId())
                .fingerprint();
        cancel(id);
        clock.set(START);

        assertThat(inputService.currentFingerprint(idOf(id), partner.getId())).contains(saved);
    }

    @Test
    @DisplayName("삭제한 행사의 현재 지문은 빈 값이다")
    void currentFingerprintOfADeletedEventIsEmpty() throws Exception {
        String id = registeredId(validBody());
        mockMvc.perform(delete("/api/v1/events/" + id).header("Authorization", bearer(partner)))
                .andExpect(status().is2xxSuccessful());

        assertThat(inputService.currentFingerprint(idOf(id), partner.getId())).isEmpty();
    }

    void replace(String id, Map<String, Object> body) throws Exception {
        mockMvc.perform(put("/api/v1/events/" + id)
                        .header("Authorization", bearer(partner))
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());
    }
}

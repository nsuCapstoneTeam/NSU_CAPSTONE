package com.nsu.capstone.stageplan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.application.CanViewPrivateEvent;
import com.nsu.capstone.event.application.EventService;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;

/** 받기(계약 20 §3, 테스트 기준 7, ADR event_stage_plan/00 D9·G1·G2). 저장소는 꺼 둔 기본 설정이다. */
@ExtendWith(OutputCaptureExtension.class)
class StagePlanReadIntegrationTest extends StagePlanIntegrationTestBase {

    @Autowired
    EventService eventService;

    @MockitoSpyBean
    StagePlanStore store;

    @MockitoSpyBean
    CanViewPrivateEvent canViewPrivateEvent;

    @Test
    void 도면이_없으면_stagePlan이_null이다() throws Exception {
        UUID eventId = newEvent();

        read(partner, eventId.toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stagePlan").value((Object) null));
    }

    @Test
    void 저장소를_끈_서버는_도면_행이_있으면_형식과_크기를_주고_주소만_null이며_저장소를_부르지_않는다() throws Exception {
        UUID eventId = newEvent();
        insertPlan(eventId);

        read(partner, eventId.toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stagePlan.contentType").value("image/jpeg"))
                .andExpect(jsonPath("$.stagePlan.byteSize").value(1))
                .andExpect(jsonPath("$.stagePlan.url").value((Object) null));

        verify(store, never()).presign(anyString(), any());
    }

    @Test
    void PUBLIC_행사의_도면은_다른_로그인_사용자도_받는다() throws Exception {
        UUID eventId = newEvent();
        insertPlan(eventId);
        User artist = newUser(UserRole.ARTIST, "viewer@example.com");

        read(artist, eventId.toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stagePlan.contentType").value("image/jpeg"));
    }

    @Test
    void 볼_수_없는_PRIVATE_행사는_404이고_조건을_통과한_아티스트는_200이며_열람_로그를_남긴다(CapturedOutput output) throws Exception {
        Map<String, Object> body = validBody();
        body.put("visibility", "PRIVATE");
        UUID eventId = UUID.fromString(registeredId(body));
        insertPlan(eventId);
        User artist = newUser(UserRole.ARTIST, "viewer@example.com");

        read(artist, eventId.toString())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));

        doReturn(true).when(canViewPrivateEvent).canView(any(), any());
        read(artist, eventId.toString()).andExpect(status().isOk());

        assertThat(output.getAll())
                .contains("PRIVATE 행사 열람을 허용했다: eventId=" + eventId + ", viewerId=" + artist.getId());
        read(partner, eventId.toString()).andExpect(status().isOk());
    }

    @Test
    void 취소하거나_시작한_행사의_도면도_받는다() throws Exception {
        UUID cancelled = newEvent();
        insertPlan(cancelled);
        eventService.cancel(cancelled, partner.getId());
        UUID started = newEvent();
        insertPlan(started);
        clock.set(Instant.parse("2026-11-06T10:00:00Z"));

        read(partner, cancelled.toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stagePlan.byteSize").value(1));
        read(partner, started.toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stagePlan.byteSize").value(1));
    }

    @Test
    void 지운_행사는_404이고_형식이_틀린_id는_400이다() throws Exception {
        UUID eventId = newEvent();
        insertPlan(eventId);
        eventService.delete(eventId, partner.getId());

        read(partner, eventId.toString()).andExpect(status().isNotFound());
        read(partner, "not-a-uuid")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EVENT_ID"));
        read(partner, UUID.randomUUID().toString()).andExpect(status().isNotFound());
    }

    @Test
    void 토큰이_없으면_401이고_multipart_본문을_실으면_인증보다_먼저_415다() throws Exception {
        UUID eventId = newEvent();

        mockMvc.perform(get("/api/v1/events/" + eventId + "/stage-plan")).andExpect(status().isUnauthorized());
        mockMvc.perform(multipart(HttpMethod.GET, "/api/v1/events/" + eventId + "/stage-plan"))
                .andExpect(status().isUnsupportedMediaType());
    }

    private ResultActions read(User caller, String eventId) throws Exception {
        return mockMvc.perform(
                get("/api/v1/events/" + eventId + "/stage-plan").header("Authorization", bearer(caller)));
    }
}

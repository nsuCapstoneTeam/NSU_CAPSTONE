package com.nsu.capstone.admin.artist.presentation.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.admin.artist.domain.EvidenceEvent;
import com.nsu.capstone.admin.artist.domain.EvidenceEventType;
import com.nsu.capstone.admin.artist.domain.EvidenceVerificationType;
import com.nsu.capstone.admin.auth.OperatorLogin;
import com.nsu.capstone.event.presentation.dto.PageResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 운영자 아이디는 JSON 응답에는 있고 객체의 문자열 표현에는 없다(ADR admin_system/00 13번). */
class EvidenceEventResponseTest {

    private static final String LOGIN = "zz-operator-sample";

    /** MVC 응답 DEBUG 로그는 응답 객체의 `toString()`을 남긴다. */
    @Test
    void 증빙_이력_응답의_문자열_표현에는_운영자_아이디가_없고_JSON에는_있다() {
        EvidenceEventResponse item = EvidenceEventResponse.from(new EvidenceEvent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                EvidenceVerificationType.BUSINESS_REGISTRATION,
                EvidenceEventType.GRANTED,
                new OperatorLogin(LOGIN),
                null,
                Instant.parse("2026-11-20T01:00:00Z")));
        PageResponse<EvidenceEventResponse> page = new PageResponse<>(List.of(item), 0, 20, 1, 1);

        assertThat(page.toString()).contains(item.eventId().toString()).doesNotContain(LOGIN);
        assertThat(item.toString()).doesNotContain(LOGIN);
        assertThat(JsonMapper.builder().build().writeValueAsString(page)).contains("\"operator\":\"" + LOGIN + "\"");
    }
}

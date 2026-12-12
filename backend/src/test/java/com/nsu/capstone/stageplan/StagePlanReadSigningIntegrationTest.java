package com.nsu.capstone.stageplan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import software.amazon.awssdk.core.exception.SdkClientException;

/** 저장소를 켠 서버의 받기(계약 20 §3, ADR event_stage_plan/00 G1·G3). */
@ExtendWith(OutputCaptureExtension.class)
class StagePlanReadSigningIntegrationTest extends StagePlanStorageIntegrationTestBase {

    @MockitoSpyBean
    StagePlanStore objectStore;

    @Test
    void 도면이_있으면_서명_주소와_함께_준다() throws Exception {
        UUID eventId = newEvent();
        String key = insertPlan(eventId);

        MvcResult result = mockMvc.perform(
                        get("/api/v1/events/" + eventId + "/stage-plan").header("Authorization", bearer(partner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stagePlan.contentType").value("image/jpeg"))
                .andExpect(jsonPath("$.stagePlan.byteSize").value(1))
                .andReturn();

        String url = objectMapper
                .readTree(result.getResponse().getContentAsString())
                .get("stagePlan")
                .get("url")
                .asString();
        assertThat(url).contains(key).contains("X-Amz-Signature=");
    }

    @Test
    void 서명에_실패해도_200이고_주소만_null이며_서명_주소는_로그에_남지_않는다(CapturedOutput output) throws Exception {
        UUID eventId = newEvent();
        insertPlan(eventId);
        doThrow(SdkClientException.create("자격 증명을 얻지 못했다")).when(objectStore).presign(anyString(), any());

        mockMvc.perform(get("/api/v1/events/" + eventId + "/stage-plan").header("Authorization", bearer(partner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stagePlan.byteSize").value(1))
                .andExpect(jsonPath("$.stagePlan.url").value((Object) null));

        assertThat(output.getAll()).containsOnlyOnce("무대 도면 주소를 만들지 못했다");
    }

    @Test
    void 응답_객체의_문자열_표현에는_서명_주소가_없다() {
        StagePlanResponse response = StagePlanResponse.of(1, new StagePlanUrl("https://s3/x?X-Amz-Signature=abc"));

        assertThat(response.toString()).doesNotContain("X-Amz-Signature").doesNotContain("https://s3");
    }
}

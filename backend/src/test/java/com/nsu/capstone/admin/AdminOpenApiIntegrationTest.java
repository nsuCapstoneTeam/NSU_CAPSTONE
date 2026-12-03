package com.nsu.capstone.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 관리자 경로는 공개 API 문서에 싣지 않는다(계약 12 §1.7). */
class AdminOpenApiIntegrationTest extends AdminIntegrationTestBase {

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void 공개_API_문서에_관리자_경로와_Admin_스키마가_없다() throws Exception {
        JsonNode docs = objectMapper.readTree(mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));

        assertThat(docs.path("paths").propertyNames()).isNotEmpty().noneMatch(path -> path.startsWith("/api/admin"));
        assertThat(docs.path("components").path("schemas").propertyNames())
                .isNotEmpty()
                .noneMatch(name -> name.startsWith("Admin")
                        || name.contains("EvidenceEvent")
                        || name.contains("ExternalAccountEvent"));
    }
}

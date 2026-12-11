package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 주소 칸은 문서에서도 객체가 아니라 null일 수 있는 문자열이다(ADR profile_image/00 R8). */
class ProfileImageApiDocsIntegrationTest extends ProfileImageIntegrationTestBase {

    @Test
    void 이미지_주소_칸은_null일_수_있는_문자열로_적힌다() throws Exception {
        JsonNode schemas = objectMapper
                .readTree(mockMvc.perform(get("/v3/api-docs"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .path("components")
                .path("schemas");

        // Artist는 추천 응답의 artist 객체다(02 §2.1)
        for (String response :
                new String[] {"ProfileImageResponse", "EventPartnerProfileResponse", "ArtistProfileResponse", "Artist"
                }) {
            JsonNode field = schemas.path(response).path("properties").path("profileImageUrl");

            assertThat(field.path("type").toString()).as(response).contains("\"string\"", "\"null\"");
            assertThat(field.has("$ref")).as(response).isFalse();
        }
    }
}

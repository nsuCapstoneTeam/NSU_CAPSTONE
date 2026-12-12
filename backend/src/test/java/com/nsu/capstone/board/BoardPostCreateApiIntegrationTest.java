package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 게시글 작성 API(14 게시판 API §1·§4·§5). */
class BoardPostCreateApiIntegrationTest extends BoardPostIntegrationTestBase {

    @Test
    void 쓰기_자격이_있으면_201과_게시글을_돌려주고_Location은_상세_경로다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");

        var result = postBoard(writer, UUID.randomUUID(), "RECRUITMENT", " 송년회 듀오 ", "12/20 19시")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.category").value("RECRUITMENT"))
                .andExpect(jsonPath("$.title").value("송년회 듀오"))
                .andExpect(jsonPath("$.body").value("12/20 19시"))
                .andExpect(jsonPath("$.author.role").value("EVENT_PARTNER"))
                .andExpect(jsonPath("$.author.name").value("새벽 기획사"))
                .andExpect(jsonPath("$.isMine").value(true))
                .andReturn();

        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(result.getResponse().getHeader("Location"))
                .isEqualTo("/api/v1/board-posts/" + body.get("id").asString());
        assertThat(body.propertyNames())
                .containsExactlyInAnyOrderElementsOf(
                        Set.of("id", "category", "title", "body", "author", "isMine", "createdAt", "editedAt"));
        assertThat(body.get("editedAt").isNull()).isTrue();
        assertThat(body.get("createdAt").asString()).matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\+09:00");
        assertThat(postCount()).isEqualTo(1);
    }

    @Test
    void 같은_키로_같은_내용을_다시_보내면_201과_같은_글이다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        UUID key = UUID.randomUUID();
        String first = postBoard(writer, key, "FREE", "제목", "본문")
                .andReturn()
                .getResponse()
                .getContentAsString();

        String again = postBoard(writer, key, "FREE", " 제목 ", "본문")
                .andExpect(status().isCreated())
                .andExpect(header().string(
                                "Location",
                                "/api/v1/board-posts/"
                                        + objectMapper.readTree(first).get("id").asString()))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(objectMapper.readTree(again)).isEqualTo(objectMapper.readTree(first));
        assertThat(postCount()).isEqualTo(1);
    }

    @Test
    void 같은_키로_다른_내용이면_422에_저장된_글의_postId를_더한다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        UUID key = UUID.randomUUID();
        String firstId = objectMapper
                .readTree(postBoard(writer, key, "FREE", "제목", "본문")
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("id")
                .asString();

        var result = postBoard(writer, key, "FREE", "다른 제목", "본문")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"))
                .andExpect(jsonPath("$.postId").value(firstId))
                .andReturn();

        assertThat(objectMapper
                        .readTree(result.getResponse().getContentAsString())
                        .propertyNames())
                .containsExactlyInAnyOrder("code", "message", "postId");
    }

    @Test
    void 다른_오류_응답에는_postId_키가_없다() throws Exception {
        User noProfile = newUser(com.nsu.capstone.identity.domain.UserRole.EVENT_PARTNER, "noprofile@example.com");

        var result = postBoard(noProfile, UUID.randomUUID(), "FREE", "제목", "본문")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PROFILE_REQUIRED"))
                .andReturn();

        assertThat(objectMapper
                        .readTree(result.getResponse().getContentAsString())
                        .has("postId"))
                .isFalse();
    }

    @Test
    void 키가_없거나_형식이_틀리면_400_VALIDATION_ERROR이고_자격_403보다_앞이다() throws Exception {
        User noProfile = newUser(com.nsu.capstone.identity.domain.UserRole.EVENT_PARTNER, "noprofile@example.com");
        String json = "{\"category\":\"FREE\",\"title\":\"제목\",\"body\":\"본문\"}";

        for (String key : new String[] {
            null, "", "not-a-uuid", UUID.randomUUID().toString().toUpperCase(), "\"" + UUID.randomUUID() + "\""
        }) {
            postBoardJson(noProfile, key, json)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
    }

    @Test
    void 쓰기_자격이_없으면_내용이_틀려도_403이다() throws Exception {
        User noProfile = newUser(com.nsu.capstone.identity.domain.UserRole.EVENT_PARTNER, "noprofile@example.com");

        postBoardJson(noProfile, UUID.randomUUID().toString(), "{}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PROFILE_REQUIRED"));
    }

    @Test
    void 필드가_없거나_null이거나_분류가_목록_밖이면_400_VALIDATION_ERROR다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");

        for (String json : new String[] {
            "{}",
            "{\"category\":null,\"title\":\"제목\",\"body\":\"본문\"}",
            "{\"category\":\"free\",\"title\":\"제목\",\"body\":\"본문\"}",
            "{\"category\":\"FREE\",\"title\":\" \",\"body\":\"본문\"}",
            "{\"category\":\"FREE\",\"title\":\"제목\"}"
        }) {
            postBoardJson(writer, UUID.randomUUID().toString(), json)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        assertThat(postCount()).isZero();
    }

    @Test
    void 문자열이_아닌_필드와_깨진_JSON은_코드_없는_표준_400이다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");

        for (String json : new String[] {
            "{\"category\":\"FREE\",\"title\":123,\"body\":\"본문\"}",
            "{\"category\":[\"FREE\"],\"title\":\"제목\",\"body\":\"본문\"}",
            "{\"category\":\"FREE\",\"title\":\"제목\",\"body\":true}",
            "{\"category\":\"FREE\",\"title\":{},\"body\":\"본문\"}",
            "{깨진",
            ""
        }) {
            var result = postBoardJson(writer, UUID.randomUUID().toString(), json)
                    .andExpect(status().isBadRequest())
                    .andReturn();
            assertThat(result.getResponse().getContentAsString()).doesNotContain("VALIDATION_ERROR");
        }
    }

    @Test
    void 토큰이_없으면_401이다() throws Exception {
        mockMvc.perform(post("/api/v1/board-posts")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType("application/json")
                        .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }
}

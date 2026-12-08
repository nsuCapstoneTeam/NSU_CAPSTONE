package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 게시글 삭제 API(14 게시판 API §6·§7). */
class BoardPostDeleteApiIntegrationTest extends BoardPostIntegrationTestBase {

    private String createdId(User writer) throws Exception {
        return objectMapper
                .readTree(postBoard(writer, UUID.randomUUID(), "FREE", "제목", "본문")
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("id")
                .asString();
    }

    @Test
    void 작성자가_지우면_204이고_한_번_더_지워도_204다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        String id = createdId(writer);

        deleteBoard(writer, id).andExpect(status().isNoContent());
        deleteBoard(writer, id).andExpect(status().isNoContent());

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT deleted_at IS NOT NULL AND title IS NULL FROM board_posts WHERE id = ?::uuid",
                        Boolean.class,
                        id))
                .isTrue();
    }

    @Test
    void 남의_글은_403이고_없는_글과_남이_지운_글은_404다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        User other = partnerWithProfile("other@example.com", "다른 기획", "다른 기획사");
        String id = createdId(writer);

        deleteBoard(other, id)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        deleteBoard(writer, UUID.randomUUID().toString())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BOARD_POST_NOT_FOUND"));

        deleteBoard(writer, id).andExpect(status().isNoContent());
        deleteBoard(other, id)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BOARD_POST_NOT_FOUND"));
    }

    @Test
    void 경로의_postId_형식이_틀리면_400_INVALID_BOARD_POST_ID다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");

        for (String id : new String[] {"abc", UUID.randomUUID().toString().toUpperCase(), "123"}) {
            deleteBoard(writer, id)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_BOARD_POST_ID"));
        }
    }

    @Test
    void 쓰기_자격이_없는_작성자도_자기_글은_지운다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        String id = createdId(writer);
        jdbcTemplate.update("DELETE FROM event_partner_profiles");

        deleteBoard(writer, id).andExpect(status().isNoContent());
    }

    @Test
    void 토큰이_없으면_401이다() throws Exception {
        mockMvc.perform(delete("/api/v1/board-posts/" + UUID.randomUUID()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }
}

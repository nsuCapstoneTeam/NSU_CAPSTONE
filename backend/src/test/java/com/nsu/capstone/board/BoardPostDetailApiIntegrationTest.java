package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 게시글 상세(14 게시판 API §13.2). */
class BoardPostDetailApiIntegrationTest extends BoardPostIntegrationTestBase {

    @Test
    void 상세는_게시글_하나를_주고_isMine은_호출자_기준이다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        User reader = eligibleArtist("reader@example.com", "새벽 밴드");
        JsonNode created = objectMapper.readTree(postBoard(writer, UUID.randomUUID(), "RECRUITMENT", "제목", "본문\n둘째 줄")
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString());
        String id = created.get("id").asString();

        JsonNode mine = json(getBoard(writer, id).andExpect(status().isOk()));
        JsonNode others = json(getBoard(reader, id).andExpect(status().isOk()));

        assertThat(mine).isEqualTo(created);
        assertThat(others.propertyNames())
                .containsExactlyInAnyOrderElementsOf(
                        Set.of("id", "category", "title", "body", "author", "isMine", "createdAt", "editedAt"));
        assertThat(others.get("editedAt").isNull()).isTrue();
        assertThat(others.get("body").asString()).isEqualTo("본문\n둘째 줄");
        assertThat(others.get("author").get("role").asString()).isEqualTo("EVENT_PARTNER");
        assertThat(others.get("author").get("name").asString()).isEqualTo("새벽 기획사");
        assertThat(others.get("isMine").asBoolean()).isFalse();
    }

    @Test
    void 지운_글은_작성자에게도_404이고_없는_id는_404_형식이_틀린_id는_400이다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        String id = objectMapper
                .readTree(postBoard(writer, UUID.randomUUID(), "FREE", "제목", "본문")
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("id")
                .asString();
        deleteBoard(writer, id).andExpect(status().isNoContent());

        getBoard(writer, id)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BOARD_POST_NOT_FOUND"));
        getBoard(writer, UUID.randomUUID().toString())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BOARD_POST_NOT_FOUND"));
        for (String invalid : new String[] {id.toUpperCase(), id.replace("-", "")}) {
            getBoard(writer, invalid)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_BOARD_POST_ID"));
        }
    }

    private JsonNode json(org.springframework.test.web.servlet.ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString());
    }
}

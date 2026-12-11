package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** 게시글 수정 API(14 게시판 API §14). */
class BoardPostEditApiIntegrationTest extends BoardPostIntegrationTestBase {

    private JsonNode json(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private String createdId(User writer, String category, String title, String body) throws Exception {
        return json(postBoard(writer, UUID.randomUUID(), category, title, body).andExpect(status().isCreated()))
                .get("id")
                .asString();
    }

    @Test
    void 작성자가_분류_제목_본문을_모두_바꾸면_200과_고친_글이고_목록과_상세에도_editedAt이_보인다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        clock.set(NOW.plusSeconds(60));
        JsonNode created = json(postBoard(writer, UUID.randomUUID(), "RECRUITMENT", "처음 제목", "처음 본문")
                .andExpect(status().isCreated()));
        String id = created.get("id").asString();
        Instant editedAt = NOW.plusSeconds(120).plusNanos(123_456_000);
        clock.set(editedAt);

        JsonNode edited = json(putBoard(writer, id, "FREE", " 새 제목 ", "새 본문\r\n둘째 줄")
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Location"))
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.category").value("FREE"))
                .andExpect(jsonPath("$.title").value("새 제목"))
                .andExpect(jsonPath("$.body").value("새 본문\n둘째 줄"))
                .andExpect(jsonPath("$.isMine").value(true))
                .andExpect(jsonPath("$.createdAt").value(created.get("createdAt").asString()))
                .andExpect(jsonPath("$.editedAt").value("2026-10-18T10:02:00+09:00")));

        assertThat(json(getBoard(writer, id)).get("editedAt").asString()).isEqualTo("2026-10-18T10:02:00+09:00");
        assertThat(json(listBoard(writer, "")).get("items").get(0)).isEqualTo(edited);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT edited_at = ? FROM board_posts WHERE id = ?::uuid",
                        Boolean.class,
                        java.sql.Timestamp.from(editedAt),
                        id))
                .isTrue();
    }

    private String rowVersion(String id) {
        return jdbcTemplate.queryForObject("SELECT xmin::text FROM board_posts WHERE id = ?::uuid", String.class, id);
    }

    @Test
    void 정리한_세_값이_저장된_값과_같으면_행을_바꾸지_않고_200이며_editedAt도_그대로다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        String id = createdId(writer, "FREE", "제목", "본문");
        String untouched = rowVersion(id);

        putBoard(writer, id, "FREE", " 제목 ", "본문\r\n")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.editedAt").value((Object) null));
        assertThat(rowVersion(id)).isEqualTo(untouched);

        clock.set(NOW.plusSeconds(60));
        putBoard(writer, id, "FREE", "고친 제목", "본문").andExpect(status().isOk());
        String edited = rowVersion(id);
        clock.set(NOW.plusSeconds(120));
        putBoard(writer, id, "FREE", "고친 제목", "본문")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.editedAt").value("2026-10-18T10:01:00+09:00"));
        assertThat(rowVersion(id)).isEqualTo(edited);
    }

    @Test
    void 분류만_다른_요청은_바꾼다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        String id = createdId(writer, "FREE", "제목", "본문");

        putBoard(writer, id, "RECRUITMENT", "제목", "본문")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.category").value("RECRUITMENT"))
                .andExpect(jsonPath("$.editedAt").value("2026-10-18T10:00:00+09:00"));
    }
}

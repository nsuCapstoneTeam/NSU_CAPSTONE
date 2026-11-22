package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.sql.Timestamp;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 삭제(10 행사 댓글 API §6). */
class CommentDeleteApiIntegrationTest extends CommentIntegrationTestBase {

    @Test
    void 작성자가_지우면_204이고_본문과_수정_시각을_바로_비운다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String id = createdId(postComment(partner, publicEventId(), "지울 댓글"));

        deleteComment(partner, id).andExpect(status().isNoContent());

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT body, edited_at, deleted_at FROM event_comments WHERE id = ?::uuid", id);
        assertThat(row.get("body")).isNull();
        assertThat(row.get("edited_at")).isNull();
        assertThat(((Timestamp) row.get("deleted_at")).toInstant()).isEqualTo(NOW);
    }

    @Test
    void 작성자가_아니면_403_ACCESS_DENIED이고_댓글은_그대로다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        User other = partnerWithProfile("other@example.com", "박담당", "다른재단");
        String id = createdId(postComment(partner, publicEventId(), "남의 댓글"));

        deleteComment(other, id)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        assertThat(jdbcTemplate.queryForObject("SELECT body FROM event_comments WHERE id = ?::uuid", String.class, id))
                .isEqualTo("남의 댓글");
    }
}

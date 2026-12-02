package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.sql.Timestamp;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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

    @Test
    void 다시_지워도_204이고_처음_지운_시각이_그대로다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String id = createdId(postComment(partner, publicEventId(), "지울 댓글"));
        deleteComment(partner, id).andExpect(status().isNoContent());
        clock.set(NOW.plusSeconds(600));

        deleteComment(partner, id).andExpect(status().isNoContent());

        Timestamp deletedAt = jdbcTemplate.queryForObject(
                "SELECT deleted_at FROM event_comments WHERE id = ?::uuid", Timestamp.class, id);
        assertThat(deletedAt.toInstant()).isEqualTo(NOW);
    }

    @ParameterizedTest
    @ValueSource(strings = {"visibility = 'PRIVATE'", "deleted_at = now()"})
    void 작성자는_행사가_숨어도_지운다(String hide) throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        String id = createdId(postComment(partner, eventId, "숨은 행사의 내 댓글"));
        jdbcTemplate.update("UPDATE events SET " + hide + " WHERE id = ?::uuid", eventId);

        deleteComment(partner, id).andExpect(status().isNoContent());
    }

    @Test
    void 작성자는_계정이_정지돼도_지운다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String id = createdId(postComment(partner, publicEventId(), "정지 전에 쓴 댓글"));
        setStatus(partner, "SUSPENDED");

        deleteComment(partner, id).andExpect(status().isNoContent());
    }

    @Test
    void 댓글_id_형식이_틀리면_400이고_없는_댓글은_404다() throws Exception {
        deleteComment(partner, "not-a-uuid")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_COMMENT_ID"));
        deleteComment(partner, "0192f3a4-0000-7000-8000-000000000001")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COMMENT_NOT_FOUND"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"visibility = 'PRIVATE'", "deleted_at = now()"})
    void 작성자가_아닌_사람이_숨은_행사의_댓글을_지우려_하면_404_COMMENT_NOT_FOUND다(String hide) throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        User other = partnerWithProfile("other@example.com", "박담당", "다른재단");
        String eventId = publicEventId();
        String id = createdId(postComment(partner, eventId, "숨는 댓글"));
        jdbcTemplate.update("UPDATE events SET " + hide + " WHERE id = ?::uuid", eventId);

        deleteComment(other, id)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COMMENT_NOT_FOUND"));
    }

    @Test
    void 작성자가_아닌_사람이_지운_댓글을_지우려_하면_404_COMMENT_NOT_FOUND다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        User other = partnerWithProfile("other@example.com", "박담당", "다른재단");
        String id = createdId(postComment(partner, publicEventId(), "지운 댓글"));
        deleteComment(partner, id).andExpect(status().isNoContent());

        deleteComment(other, id)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COMMENT_NOT_FOUND"));
    }
}

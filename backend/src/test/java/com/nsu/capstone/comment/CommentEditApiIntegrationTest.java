package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.sql.Timestamp;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 댓글 수정(10 행사 댓글 API §6). */
class CommentEditApiIntegrationTest extends CommentIntegrationTestBase {

    @Test
    void 작성자가_아니면_403_ACCESS_DENIED이고_본문은_그대로다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        User other = partnerWithProfile("other@example.com", "박담당", "다른재단");
        String id = createdId(postComment(partner, publicEventId(), "처음 본문"));

        putComment(other, id, "가로챈 본문")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        assertThat(jdbcTemplate.queryForMap("SELECT body, edited_at FROM event_comments WHERE id = ?::uuid", id))
                .containsEntry("body", "처음 본문")
                .containsEntry("edited_at", null);
    }

    @Test
    void 지운_댓글은_작성자도_다른_사람도_고칠_수_없어_404다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        User other = partnerWithProfile("other@example.com", "박담당", "다른재단");
        String id = createdId(postComment(partner, publicEventId(), "지울 댓글"));
        deleteComment(partner, id).andExpect(status().isNoContent());

        putComment(partner, id, "되살리기")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COMMENT_NOT_FOUND"));
        putComment(other, id, "되살리기")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COMMENT_NOT_FOUND"));

        assertThat(jdbcTemplate.queryForMap("SELECT body, edited_at FROM event_comments WHERE id = ?::uuid", id))
                .containsEntry("body", null)
                .containsEntry("edited_at", null);
    }

    @Test
    void 같은_본문으로_고치면_200이고_editedAt은_바뀌지_않는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String id = createdId(postComment(partner, publicEventId(), "처음 본문"));
        clock.set(NOW.plusSeconds(120));
        putComment(partner, id, "고친 본문").andExpect(status().isOk());
        clock.set(NOW.plusSeconds(240));

        JsonNode same = json(putComment(partner, id, "고친 본문").andExpect(status().isOk()));

        assertThat(same.get("body").asString()).isEqualTo("고친 본문");
        assertThat(same.get("editedAt").asString()).isEqualTo("2026-10-18T10:02:00+09:00");
        assertThat(jdbcTemplate
                        .queryForObject("SELECT edited_at FROM event_comments WHERE id = ?::uuid", Timestamp.class, id)
                        .toInstant())
                .isEqualTo(NOW.plusSeconds(120));
    }

    @Test
    void 한_번도_안_고친_댓글을_같은_본문으로_고쳐도_editedAt은_null이다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String id = createdId(postComment(partner, publicEventId(), "처음 본문"));
        clock.set(NOW.plusSeconds(120));

        JsonNode same = json(putComment(partner, id, "처음 본문").andExpect(status().isOk()));

        assertThat(same.get("editedAt").isNull()).isTrue();
        assertThat(jdbcTemplate.queryForMap("SELECT edited_at FROM event_comments WHERE id = ?::uuid", id))
                .containsEntry("edited_at", null);
    }

    @Test
    void 작성자가_본문을_고치면_200과_새_본문_editedAt을_준다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String id = createdId(postComment(partner, publicEventId(), "처음 본문"));
        clock.set(NOW.plusSeconds(120));

        JsonNode edited = json(putComment(partner, id, "고친 본문").andExpect(status().isOk()));

        assertThat(edited.get("id").asString()).isEqualTo(id);
        assertThat(edited.get("parentId").isNull()).isTrue();
        assertThat(edited.get("body").asString()).isEqualTo("고친 본문");
        assertThat(edited.get("author").get("name").asString()).isEqualTo("남서울문화재단");
        assertThat(edited.get("isMine").asBoolean()).isTrue();
        assertThat(edited.get("isDeleted").asBoolean()).isFalse();
        assertThat(edited.get("createdAt").asString()).isEqualTo("2026-10-18T10:00:00+09:00");
        assertThat(edited.get("editedAt").asString()).isEqualTo("2026-10-18T10:02:00+09:00");
        assertThat(edited.get("replyCount").asInt()).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT body FROM event_comments WHERE id = ?::uuid", String.class, id))
                .isEqualTo("고친 본문");
        assertThat(jdbcTemplate
                        .queryForObject("SELECT edited_at FROM event_comments WHERE id = ?::uuid", Timestamp.class, id)
                        .toInstant())
                .isEqualTo(NOW.plusSeconds(120));
    }
}

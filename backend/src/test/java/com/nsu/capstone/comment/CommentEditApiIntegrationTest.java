package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.sql.Timestamp;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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

    @ParameterizedTest
    @ValueSource(strings = {"visibility = 'PRIVATE'", "deleted_at = now()"})
    void 숨은_행사의_댓글은_작성자도_고칠_수_없어_404다(String hide) throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        String id = createdId(postComment(partner, eventId, "처음 본문"));
        jdbcTemplate.update("UPDATE events SET " + hide + " WHERE id = ?::uuid", eventId);

        putComment(partner, id, "고친 본문")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COMMENT_NOT_FOUND"));

        assertThat(jdbcTemplate.queryForObject("SELECT body FROM event_comments WHERE id = ?::uuid", String.class, id))
                .isEqualTo("처음 본문");
    }

    @Test
    void 숨은_행사가_다시_PUBLIC이_되면_고칠_수_있다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        String id = createdId(postComment(partner, eventId, "처음 본문"));
        jdbcTemplate.update("UPDATE events SET visibility = 'PRIVATE' WHERE id = ?::uuid", eventId);
        jdbcTemplate.update("UPDATE events SET visibility = 'PUBLIC' WHERE id = ?::uuid", eventId);

        putComment(partner, id, "고친 본문").andExpect(status().isOk());
    }

    @Test
    void 댓글_id_형식이_틀리면_400이고_없는_댓글은_404다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");

        putComment(partner, "not-a-uuid", "본문")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_COMMENT_ID"));
        putComment(partner, "0192f3a4-0000-7000-8000-000000000001", "본문")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COMMENT_NOT_FOUND"));
    }

    @Test
    void 본문이_틀리면_댓글이_없어도_404가_아니라_400_VALIDATION_ERROR다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");

        putCommentJson(partner, "0192f3a4-0000-7000-8000-000000000001", "{\"body\":null}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void 쓰기_자격이_없으면_본문과_댓글_조회보다_먼저_403이다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String id = createdId(postComment(partner, publicEventId(), "처음 본문"));
        setStatus(partner, "SUSPENDED");

        putComment(partner, id, "고친 본문")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        putCommentJson(partner, id, "{\"body\":null}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        putComment(partner, "0192f3a4-0000-7000-8000-000000000001", "본문")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        assertThat(jdbcTemplate.queryForObject("SELECT body FROM event_comments WHERE id = ?::uuid", String.class, id))
                .isEqualTo("처음 본문");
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
    void 답글이_달린_최상위_댓글을_고치면_replyCount는_지우지_않은_답글_수다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        User other = partnerWithProfile("other@example.com", "박담당", "다른재단");
        String rootId = createdId(postComment(partner, publicEventId(), "처음 본문"));
        postReply(other, rootId, "첫 답글").andExpect(status().isCreated());
        String deletedReplyId = createdId(postReply(other, rootId, "지울 답글"));
        postReply(partner, rootId, "둘째 답글").andExpect(status().isCreated());
        deleteComment(other, deletedReplyId).andExpect(status().isNoContent());

        JsonNode edited = json(putComment(partner, rootId, "고친 본문").andExpect(status().isOk()));

        assertThat(edited.get("replyCount").asInt()).isEqualTo(2);
    }

    @Test
    void 답글을_고치면_parentId가_있고_replyCount는_null이다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String rootId = createdId(postComment(partner, publicEventId(), "처음 본문"));
        String replyId = createdId(postReply(partner, rootId, "처음 답글"));

        JsonNode edited = json(putComment(partner, replyId, "고친 답글").andExpect(status().isOk()));

        assertThat(edited.get("parentId").asString()).isEqualTo(rootId);
        assertThat(edited.get("body").asString()).isEqualTo("고친 답글");
        assertThat(edited.get("replyCount").isNull()).isTrue();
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

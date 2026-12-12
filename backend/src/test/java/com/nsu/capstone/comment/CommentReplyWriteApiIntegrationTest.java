package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/** 답글 쓰기(10 행사 댓글 API §1, §7.1). */
class CommentReplyWriteApiIntegrationTest extends CommentIntegrationTestBase {

    @Test
    void 최상위_댓글에_답글을_쓰면_201과_parentId를_가진_댓글을_돌려준다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        User other = partnerWithProfile("other@example.com", "박담당", "다른재단");
        String rootId = createdId(postComment(partner, publicEventId(), "주차 가능한가요?"));

        JsonNode reply = json(postReply(other, rootId, "네, 가능합니다.").andExpect(status().isCreated()));

        assertThat(new ArrayList<>(reply.propertyNames()))
                .containsExactlyInAnyOrder(
                        "id",
                        "parentId",
                        "body",
                        "author",
                        "isMine",
                        "isDeleted",
                        "createdAt",
                        "editedAt",
                        "replyCount");
        assertThat(reply.get("id").asString()).isNotEqualTo(rootId);
        assertThat(reply.get("parentId").asString()).isEqualTo(rootId);
        assertThat(reply.get("body").asString()).isEqualTo("네, 가능합니다.");
        assertThat(reply.get("author").get("name").asString()).isEqualTo("다른재단");
        assertThat(reply.get("author").get("isEventOwner").asBoolean()).isFalse();
        assertThat(reply.get("isMine").asBoolean()).isTrue();
        assertThat(reply.get("isDeleted").asBoolean()).isFalse();
        assertThat(reply.get("editedAt").isNull()).isTrue();
        assertThat(reply.get("replyCount").isNull()).isTrue();
    }

    @Test
    void 없는_댓글에는_404_COMMENT_NOT_FOUND다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");

        postReply(partner, "0192f3a4-0000-7000-8000-000000000001", "네, 가능합니다.")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COMMENT_NOT_FOUND"));
        assertThat(commentCount()).isZero();
    }

    @Test
    void 행사가_숨으면_그_댓글에도_404_COMMENT_NOT_FOUND다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        String rootId = createdId(postComment(partner, eventId, "주차 가능한가요?"));
        jdbcTemplate.update("UPDATE events SET visibility = 'PRIVATE' WHERE id = ?::uuid", eventId);

        postReply(partner, rootId, "네, 가능합니다.")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COMMENT_NOT_FOUND"));
        assertThat(commentCount()).isEqualTo(1);
    }

    @Test
    void 답글에_답글은_409_COMMENT_NOT_REPLYABLE이고_행이_생기지_않는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String rootId = createdId(postComment(partner, publicEventId(), "주차 가능한가요?"));
        String replyId = createdId(postReply(partner, rootId, "네, 가능합니다."));

        postReply(partner, replyId, "감사합니다.")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("COMMENT_NOT_REPLYABLE"));
        assertThat(commentCount()).isEqualTo(2);
    }

    @Test
    void 지운_최상위_댓글에_답글은_409_COMMENT_NOT_REPLYABLE이다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String rootId = createdId(postComment(partner, publicEventId(), "지울 댓글"));
        deleteComment(partner, rootId).andExpect(status().isNoContent());

        postReply(partner, rootId, "네, 가능합니다.")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("COMMENT_NOT_REPLYABLE"));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM event_comments WHERE parent_id IS NOT NULL", Integer.class))
                .isZero();
    }

    @ParameterizedTest
    @CsvSource({"SUSPENDED, 403, ACCESS_DENIED", "WITHDRAWN, 401, AUTHENTICATION_REQUIRED"})
    void 정지_계정의_답글은_403이고_탈퇴_계정은_401이며_행이_생기지_않는다(String status, int expectedStatus, String code) throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        User other = partnerWithProfile("other@example.com", "박담당", "다른재단");
        String rootId = createdId(postComment(partner, publicEventId(), "주차 가능한가요?"));
        setStatus(other, status);

        postReply(other, rootId, "네, 가능합니다.")
                .andExpect(status().is(expectedStatus))
                .andExpect(jsonPath("$.code").value(code));
        assertThat(commentCount()).isEqualTo(1);
    }

    @Test
    void 프로필이_없는_EVENT_PARTNER의_답글은_403_PROFILE_REQUIRED이고_행이_생기지_않는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        User noProfile = newUser(UserRole.EVENT_PARTNER, "noprofile@example.com");
        String rootId = createdId(postComment(partner, publicEventId(), "주차 가능한가요?"));

        postReply(noProfile, rootId, "네, 가능합니다.")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PROFILE_REQUIRED"));
        assertThat(commentCount()).isEqualTo(1);
    }

    @Test
    void 쓰기_자격이_없으면_없는_댓글과_틀린_본문으로_보내도_403이다() throws Exception {
        User noProfile = newUser(UserRole.EVENT_PARTNER, "noprofile@example.com");
        String missingId = "0192f3a4-0000-7000-8000-000000000001";

        mockMvc.perform(post("/api/v1/comments/" + missingId + "/replies")
                        .header("Authorization", bearer(noProfile))
                        .contentType(APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PROFILE_REQUIRED"));
        assertThat(commentCount()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-uuid", "0192F3A4-0000-7000-8000-000000000001", "0192f3a4000070008000000000000001"})
    void 댓글_id_형식이_틀리면_400_INVALID_COMMENT_ID다(String commentId) throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");

        postReply(partner, commentId, "네, 가능합니다.")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_COMMENT_ID"));
    }
}

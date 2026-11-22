package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 댓글 쓰기(10 행사 댓글 API §1, §4). */
class CommentWriteApiIntegrationTest extends CommentIntegrationTestBase {

    @Test
    void 소속이_있는_EVENT_PARTNER가_PUBLIC_행사에_쓰면_201과_댓글을_돌려준다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();

        JsonNode comment = json(postComment(partner, eventId, "주차 가능한가요?").andExpect(status().isCreated()));

        assertThat(new ArrayList<>(comment.propertyNames()))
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
        assertThat(comment.get("id").asString()).matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
        assertThat(comment.get("parentId").isNull()).isTrue();
        assertThat(comment.get("body").asString()).isEqualTo("주차 가능한가요?");
        assertThat(new ArrayList<>(comment.get("author").propertyNames()))
                .containsExactlyInAnyOrder("role", "name", "isEventOwner");
        assertThat(comment.get("author").get("role").asString()).isEqualTo("EVENT_PARTNER");
        assertThat(comment.get("author").get("name").asString()).isEqualTo("남서울문화재단");
        assertThat(comment.get("author").get("isEventOwner").asBoolean()).isTrue();
        assertThat(comment.get("isMine").asBoolean()).isTrue();
        assertThat(comment.get("isDeleted").asBoolean()).isFalse();
        assertThat(comment.get("createdAt").asString()).isEqualTo("2026-10-18T10:00:00+09:00");
        assertThat(comment.get("editedAt").isNull()).isTrue();
        assertThat(comment.get("replyCount").asInt()).isZero();
    }
}

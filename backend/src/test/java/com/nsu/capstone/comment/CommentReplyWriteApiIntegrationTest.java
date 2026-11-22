package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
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
}

package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 스레드 목록(10 행사 댓글 API §5.1). */
class CommentThreadListApiIntegrationTest extends CommentIntegrationTestBase {

    @Test
    void 최상위_댓글을_최신순으로_주고_다음_페이지가_없으면_nextCursor는_null이다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        User other = partnerWithProfile("other@example.com", "박담당", "다른재단");
        String eventId = publicEventId();
        clock.set(NOW.plusSeconds(60));
        postComment(partner, eventId, "첫 댓글").andExpect(status().isCreated());
        clock.set(NOW.plusSeconds(120));
        postComment(other, eventId, "둘째 댓글").andExpect(status().isCreated());

        JsonNode page = json(getThreads(partner, eventId).andExpect(status().isOk()));

        assertThat(new ArrayList<>(page.propertyNames())).containsExactlyInAnyOrder("items", "nextCursor");
        assertThat(page.get("nextCursor").isNull()).isTrue();
        JsonNode items = page.get("items");
        assertThat(items).hasSize(2);
        assertThat(items.get(0).get("body").asString()).isEqualTo("둘째 댓글");
        assertThat(items.get(0).get("author").get("name").asString()).isEqualTo("다른재단");
        assertThat(items.get(0).get("author").get("isEventOwner").asBoolean()).isFalse();
        assertThat(items.get(0).get("isMine").asBoolean()).isFalse();
        assertThat(items.get(0).get("replyCount").asInt()).isZero();
        assertThat(items.get(1).get("body").asString()).isEqualTo("첫 댓글");
        assertThat(items.get(1).get("author").get("isEventOwner").asBoolean()).isTrue();
        assertThat(items.get(1).get("isMine").asBoolean()).isTrue();
    }

    @Test
    void 지운_최상위_댓글은_지우지_않은_답글이_없으면_목록에서_빠진다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        String deletedId = createdId(postComment(partner, eventId, "지울 댓글"));
        clock.set(NOW.plusSeconds(60));
        postComment(partner, eventId, "남기는 댓글").andExpect(status().isCreated());
        deleteComment(partner, deletedId).andExpect(status().isNoContent());

        JsonNode items =
                json(getThreads(partner, eventId).andExpect(status().isOk())).get("items");

        assertThat(items).hasSize(1);
        assertThat(items.get(0).get("body").asString()).isEqualTo("남기는 댓글");
    }

    @Test
    void 지운_최상위_댓글에_지우지_않은_답글이_있으면_자리로_남는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        User other = partnerWithProfile("other@example.com", "박담당", "다른재단");
        String eventId = publicEventId();
        String rootId = createdId(postComment(partner, eventId, "지울 댓글"));
        postReply(other, rootId, "남는 답글").andExpect(status().isCreated());
        deleteComment(partner, rootId).andExpect(status().isNoContent());

        JsonNode items =
                json(getThreads(partner, eventId).andExpect(status().isOk())).get("items");

        assertThat(items).hasSize(1);
        JsonNode placeholder = items.get(0);
        assertThat(placeholder.get("id").asString()).isEqualTo(rootId);
        assertThat(placeholder.get("parentId").isNull()).isTrue();
        assertThat(placeholder.get("body").isNull()).isTrue();
        assertThat(placeholder.get("author").isNull()).isTrue();
        assertThat(placeholder.get("isMine").asBoolean()).isFalse();
        assertThat(placeholder.get("isDeleted").asBoolean()).isTrue();
        assertThat(placeholder.get("editedAt").isNull()).isTrue();
        assertThat(placeholder.get("replyCount").asInt()).isEqualTo(1);
    }

    @Test
    void 답글은_목록에_들어가지_않고_replyCount로_센다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        User other = partnerWithProfile("other@example.com", "박담당", "다른재단");
        String eventId = publicEventId();
        String withReplies = createdId(postComment(partner, eventId, "답글이 달린 댓글"));
        clock.set(NOW.plusSeconds(60));
        postComment(partner, eventId, "답글이 없는 댓글").andExpect(status().isCreated());
        postReply(other, withReplies, "첫 답글").andExpect(status().isCreated());
        postReply(partner, withReplies, "둘째 답글").andExpect(status().isCreated());

        JsonNode items =
                json(getThreads(other, eventId).andExpect(status().isOk())).get("items");

        assertThat(items).hasSize(2);
        assertThat(items.get(0).get("body").asString()).isEqualTo("답글이 없는 댓글");
        assertThat(items.get(0).get("replyCount").asInt()).isZero();
        assertThat(items.get(1).get("body").asString()).isEqualTo("답글이 달린 댓글");
        assertThat(items.get(1).get("replyCount").asInt()).isEqualTo(2);
    }
}

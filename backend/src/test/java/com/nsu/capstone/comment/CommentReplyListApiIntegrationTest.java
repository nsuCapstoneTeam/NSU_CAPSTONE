package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/** 답글 목록(10 행사 댓글 API §5.2). */
class CommentReplyListApiIntegrationTest extends CommentIntegrationTestBase {

    @Test
    void 지운_답글_id와_남은_답글이_없는_지운_최상위_댓글_id도_200과_빈_목록이다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String rootId = createdId(postComment(partner, publicEventId(), "지울 댓글"));
        String replyId = createdId(postReply(partner, rootId, "지울 답글"));
        deleteComment(partner, replyId).andExpect(status().isNoContent());
        deleteComment(partner, rootId).andExpect(status().isNoContent());

        for (String id : new String[] {replyId, rootId}) {
            JsonNode page = json(getReplies(partner, id).andExpect(status().isOk()));
            assertThat(page.get("items")).isEmpty();
            assertThat(page.get("nextCursor").isNull()).isTrue();
        }
    }

    @Test
    void 최상위_댓글을_지웠어도_그_답글은_읽는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String rootId = createdId(postComment(partner, publicEventId(), "지울 댓글"));
        postReply(partner, rootId, "남는 답글").andExpect(status().isCreated());
        deleteComment(partner, rootId).andExpect(status().isNoContent());

        JsonNode items =
                json(getReplies(partner, rootId).andExpect(status().isOk())).get("items");

        assertThat(items).hasSize(1);
        assertThat(items.get(0).get("body").asString()).isEqualTo("남는 답글");
    }

    @Test
    void 답글_id로_부르면_200과_빈_목록이다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String rootId = createdId(postComment(partner, publicEventId(), "주차 가능한가요?"));
        String replyId = createdId(postReply(partner, rootId, "네, 가능합니다."));

        JsonNode page = json(getReplies(partner, replyId).andExpect(status().isOk()));

        assertThat(page.get("items")).isEmpty();
        assertThat(page.get("nextCursor").isNull()).isTrue();
    }

    @Test
    void 댓글_id_형식이_틀리면_400이고_없는_댓글과_숨은_행사의_댓글은_404다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        String rootId = createdId(postComment(partner, eventId, "숨는 댓글"));
        jdbcTemplate.update("UPDATE events SET visibility = 'PRIVATE' WHERE id = ?::uuid", eventId);

        getReplies(partner, "not-a-uuid")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_COMMENT_ID"));
        getReplies(partner, "0192f3a4-0000-7000-8000-000000000001")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COMMENT_NOT_FOUND"));
        getReplies(partner, rootId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COMMENT_NOT_FOUND"));
    }

    @Test
    void 쓰기_자격이_없는_ARTIST도_두_목록을_읽는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        String eventId = publicEventId();
        String rootId = createdId(postComment(partner, eventId, "주차 가능한가요?"));
        postReply(partner, rootId, "네, 가능합니다.").andExpect(status().isCreated());

        assertThat(json(getThreads(artist, eventId).andExpect(status().isOk())).get("items"))
                .hasSize(1);
        assertThat(json(getReplies(artist, rootId).andExpect(status().isOk())).get("items"))
                .hasSize(1);
    }

    @Test
    void 정지된_사용자도_답글이_있는_두_목록을_읽는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        User suspended = partnerWithProfile("suspended@example.com", "박담당", "다른재단");
        String eventId = publicEventId();
        String rootId = createdId(postComment(partner, eventId, "주차 가능한가요?"));
        postReply(partner, rootId, "네, 가능합니다.").andExpect(status().isCreated());
        setStatus(suspended, "SUSPENDED");

        JsonNode threads =
                json(getThreads(suspended, eventId).andExpect(status().isOk())).get("items");
        JsonNode replies =
                json(getReplies(suspended, rootId).andExpect(status().isOk())).get("items");

        assertThat(threads).hasSize(1);
        assertThat(threads.get(0).get("replyCount").asInt()).isEqualTo(1);
        assertThat(replies).hasSize(1);
        assertThat(replies.get(0).get("body").asString()).isEqualTo("네, 가능합니다.");
    }

    @Test
    void size만큼_끊어_오래된순으로_주고_nextCursor를_그대로_넘기면_다음_쪽을_준다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String rootId = createdId(postComment(partner, publicEventId(), "주차 가능한가요?"));
        for (int i = 1; i <= 5; i++) {
            clock.set(NOW.plusSeconds(60L * i));
            postReply(partner, rootId, "답글 " + i).andExpect(status().isCreated());
        }

        JsonNode first = json(getReplies(partner, rootId, "size=2").andExpect(status().isOk()));
        JsonNode second = json(getReplies(
                        partner,
                        rootId,
                        "size=2&cursor=" + first.get("nextCursor").asString())
                .andExpect(status().isOk()));
        JsonNode third = json(getReplies(
                        partner,
                        rootId,
                        "size=2&cursor=" + second.get("nextCursor").asString())
                .andExpect(status().isOk()));

        assertThat(bodies(first)).containsExactly("답글 1", "답글 2");
        assertThat(bodies(second)).containsExactly("답글 3", "답글 4");
        assertThat(bodies(third)).containsExactly("답글 5");
        assertThat(third.get("nextCursor").isNull()).isTrue();
    }

    @Test
    void 저장한_시각이_같은_답글이_쪽_경계에_걸려도_id로_이어진다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        String rootId = createdId(postComment(partner, eventId, "주차 가능한가요?"));
        for (int i = 1; i <= 5; i++) {
            insertReply("0192f3a4-0000-7000-8000-00000000000" + i, eventId, rootId, partner, "답글 " + i, NOW);
        }

        JsonNode first = json(getReplies(partner, rootId, "size=2").andExpect(status().isOk()));
        JsonNode second = json(getReplies(
                        partner,
                        rootId,
                        "size=2&cursor=" + first.get("nextCursor").asString())
                .andExpect(status().isOk()));
        JsonNode third = json(getReplies(
                        partner,
                        rootId,
                        "size=2&cursor=" + second.get("nextCursor").asString())
                .andExpect(status().isOk()));

        assertThat(bodies(first)).containsExactly("답글 1", "답글 2");
        assertThat(bodies(second)).containsExactly("답글 3", "답글 4");
        assertThat(bodies(third)).containsExactly("답글 5");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "size=abc",
                "size=0",
                "size=101",
                "cursor=not-base64!",
                "cursor=",
                // 만들 수 없는 시각(Long.MIN_VALUE, Long.MAX_VALUE)의 cursor
                "cursor=djE6LTkyMjMzNzIwMzY4NTQ3NzU4MDg6MDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAw",
                "cursor=djE6OTIyMzM3MjAzNjg1NDc3NTgwNzowMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDA"
            })
    void size와_cursor가_틀리면_댓글이_없어도_404가_아니라_400_VALIDATION_ERROR다(String query) throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");

        getReplies(partner, "0192f3a4-0000-7000-8000-000000000001", query)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    private static List<String> bodies(JsonNode page) {
        List<String> bodies = new ArrayList<>();
        page.get("items").forEach(item -> bodies.add(item.get("body").asString()));
        return bodies;
    }

    @Test
    void 지우지_않은_답글을_오래된순으로_준다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        User other = partnerWithProfile("other@example.com", "박담당", "다른재단");
        String rootId = createdId(postComment(partner, publicEventId(), "주차 가능한가요?"));
        clock.set(NOW.plusSeconds(60));
        String deletedReplyId = createdId(postReply(other, rootId, "지울 답글"));
        clock.set(NOW.plusSeconds(120));
        postReply(other, rootId, "첫 답글").andExpect(status().isCreated());
        clock.set(NOW.plusSeconds(180));
        postReply(partner, rootId, "둘째 답글").andExpect(status().isCreated());
        deleteComment(other, deletedReplyId).andExpect(status().isNoContent());

        JsonNode page = json(getReplies(partner, rootId).andExpect(status().isOk()));

        assertThat(page.get("nextCursor").isNull()).isTrue();
        JsonNode items = page.get("items");
        assertThat(items).hasSize(2);
        assertThat(items.get(0).get("body").asString()).isEqualTo("첫 답글");
        assertThat(items.get(0).get("parentId").asString()).isEqualTo(rootId);
        assertThat(items.get(0).get("author").get("name").asString()).isEqualTo("다른재단");
        assertThat(items.get(0).get("author").get("isEventOwner").asBoolean()).isFalse();
        assertThat(items.get(0).get("isMine").asBoolean()).isFalse();
        assertThat(items.get(0).get("replyCount").isNull()).isTrue();
        assertThat(items.get(1).get("body").asString()).isEqualTo("둘째 답글");
        assertThat(items.get(1).get("author").get("isEventOwner").asBoolean()).isTrue();
        assertThat(items.get(1).get("isMine").asBoolean()).isTrue();
    }
}

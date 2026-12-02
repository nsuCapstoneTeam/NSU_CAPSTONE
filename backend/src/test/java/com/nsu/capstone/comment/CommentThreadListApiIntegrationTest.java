package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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

    @ParameterizedTest
    @ValueSource(strings = {"visibility = 'PRIVATE'", "deleted_at = now()"})
    void 숨은_행사와_지운_행사의_목록은_등록자에게도_404_EVENT_NOT_FOUND다(String hide) throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        postComment(partner, eventId, "숨는 댓글").andExpect(status().isCreated());
        jdbcTemplate.update("UPDATE events SET " + hide + " WHERE id = ?::uuid", eventId);

        getThreads(partner, eventId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));
    }

    @Test
    void 행사_id_형식이_틀리면_400이고_없는_행사는_404_EVENT_NOT_FOUND다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");

        getThreads(partner, "not-a-uuid")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EVENT_ID"));
        getThreads(partner, "0192f3a4-0000-7000-8000-000000000001")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));
    }

    @Test
    void 숨었던_행사가_다시_PUBLIC이_되면_댓글이_그대로_다시_보인다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        postComment(partner, eventId, "돌아온 댓글").andExpect(status().isCreated());
        jdbcTemplate.update("UPDATE events SET visibility = 'PRIVATE' WHERE id = ?::uuid", eventId);
        getThreads(partner, eventId).andExpect(status().isNotFound());

        jdbcTemplate.update("UPDATE events SET visibility = 'PUBLIC' WHERE id = ?::uuid", eventId);

        assertThat(bodies(json(getThreads(partner, eventId).andExpect(status().isOk()))))
                .containsExactly("돌아온 댓글");
    }

    @Test
    void 취소한_행사와_시작한_행사의_댓글도_읽는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String cancelledId = publicEventId();
        postComment(partner, cancelledId, "취소 이유가 궁금합니다.").andExpect(status().isCreated());
        mockMvc.perform(put("/api/v1/events/" + cancelledId + "/cancellation").header("Authorization", bearer(partner)))
                .andExpect(status().isOk());
        String startedId = publicEventId();
        postComment(partner, startedId, "공연 잘 봤습니다.").andExpect(status().isCreated());
        clock.set(Instant.parse("2026-11-07T00:00:00Z"));

        assertThat(bodies(json(getThreads(partner, cancelledId).andExpect(status().isOk()))))
                .containsExactly("취소 이유가 궁금합니다.");
        assertThat(bodies(json(getThreads(partner, startedId).andExpect(status().isOk()))))
                .containsExactly("공연 잘 봤습니다.");
    }

    @Test
    void 정지된_사용자도_스레드_목록을_읽는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        User suspended = partnerWithProfile("suspended@example.com", "박담당", "다른재단");
        String eventId = publicEventId();
        postComment(partner, eventId, "읽히는 댓글").andExpect(status().isCreated());
        setStatus(suspended, "SUSPENDED");

        assertThat(bodies(json(getThreads(suspended, eventId).andExpect(status().isOk()))))
                .containsExactly("읽히는 댓글");
    }

    @Test
    void size만큼_끊어_주고_nextCursor를_그대로_넘기면_다음_쪽을_준다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        for (int i = 1; i <= 5; i++) {
            clock.set(NOW.plusSeconds(60L * i));
            postComment(partner, eventId, "댓글 " + i).andExpect(status().isCreated());
        }

        JsonNode first = json(getThreads(partner, eventId, "size=2").andExpect(status().isOk()));
        JsonNode second = json(getThreads(
                        partner,
                        eventId,
                        "size=2&cursor=" + first.get("nextCursor").asString())
                .andExpect(status().isOk()));
        JsonNode third = json(getThreads(
                        partner,
                        eventId,
                        "size=2&cursor=" + second.get("nextCursor").asString())
                .andExpect(status().isOk()));

        assertThat(bodies(first)).containsExactly("댓글 5", "댓글 4");
        assertThat(bodies(second)).containsExactly("댓글 3", "댓글 2");
        assertThat(bodies(third)).containsExactly("댓글 1");
        assertThat(third.get("nextCursor").isNull()).isTrue();
    }

    @Test
    void 저장한_시각이_같은_항목이_쪽_경계에_걸려도_id로_이어진다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        for (int i = 1; i <= 5; i++) {
            insertRoot("0192f3a4-0000-7000-8000-00000000000" + i, eventId, partner, "댓글 " + i, NOW);
        }

        JsonNode first = json(getThreads(partner, eventId, "size=2").andExpect(status().isOk()));
        JsonNode second = json(getThreads(
                        partner,
                        eventId,
                        "size=2&cursor=" + first.get("nextCursor").asString())
                .andExpect(status().isOk()));
        JsonNode third = json(getThreads(
                        partner,
                        eventId,
                        "size=2&cursor=" + second.get("nextCursor").asString())
                .andExpect(status().isOk()));

        assertThat(bodies(first)).containsExactly("댓글 5", "댓글 4");
        assertThat(bodies(second)).containsExactly("댓글 3", "댓글 2");
        assertThat(bodies(third)).containsExactly("댓글 1");
    }

    @Test
    void 같은_초_안에서_마이크로초가_다른_항목은_저장한_시각_순서다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        // id 순서와 시각 순서를 반대로 둔다. 시각의 마이크로초가 순서와 cursor에서 잘리면 순서가 뒤집힌다.
        insertRoot("0192f3a4-0000-7000-8000-000000000003", eventId, partner, "가장 오래됨", NOW.plusNanos(1_000));
        insertRoot("0192f3a4-0000-7000-8000-000000000002", eventId, partner, "가운데", NOW.plusNanos(2_000));
        insertRoot("0192f3a4-0000-7000-8000-000000000001", eventId, partner, "가장 최신", NOW.plusNanos(3_000));

        JsonNode first = json(getThreads(partner, eventId, "size=1").andExpect(status().isOk()));
        JsonNode second = json(getThreads(
                        partner,
                        eventId,
                        "size=1&cursor=" + first.get("nextCursor").asString())
                .andExpect(status().isOk()));
        JsonNode third = json(getThreads(
                        partner,
                        eventId,
                        "size=1&cursor=" + second.get("nextCursor").asString())
                .andExpect(status().isOk()));

        assertThat(bodies(first)).containsExactly("가장 최신");
        assertThat(bodies(second)).containsExactly("가운데");
        assertThat(bodies(third)).containsExactly("가장 오래됨");
    }

    @Test
    void 쪽_사이에_앞쪽_항목을_지워도_다음_쪽이_밀리지_않는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        String lastId = null;
        for (int i = 1; i <= 5; i++) {
            clock.set(NOW.plusSeconds(60L * i));
            lastId = createdId(postComment(partner, eventId, "댓글 " + i));
        }
        JsonNode first = json(getThreads(partner, eventId, "size=2").andExpect(status().isOk()));
        deleteComment(partner, lastId).andExpect(status().isNoContent());

        JsonNode second = json(getThreads(
                        partner,
                        eventId,
                        "size=2&cursor=" + first.get("nextCursor").asString())
                .andExpect(status().isOk()));

        assertThat(bodies(first)).containsExactly("댓글 5", "댓글 4");
        assertThat(bodies(second)).containsExactly("댓글 3", "댓글 2");
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "0", "-1", "101", "1.5", "", "99999999999"})
    void size가_정수가_아니거나_1에서_100_밖이면_400_VALIDATION_ERROR다(String size) throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();

        getThreads(partner, eventId, "size=" + size)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "not-base64!",
                "bm90LWEtY3Vyc29y",
                "djE6YWJjOjAxOTJmM2E0LTAwMDAtNzAwMC04MDAwLTAwMDAwMDAwMDAwMQ",
                "djE6MTc2MDc1MDQwMDAwMDAwMDpub3QtYS11dWlk",
                "djI6MTc2MDc1MDQwMDAwMDAwMDowMTkyZjNhNC0wMDAwLTcwMDAtODAwMC0wMDAwMDAwMDAwMDE",
                "djE6OTk5OTk5OTk5OTk5OTk5OTk5OTk6MDE5MmYzYTQtMDAwMC03MDAwLTgwMDAtMDAwMDAwMDAwMDAx",
                // 시각이 Long.MIN_VALUE·Long.MAX_VALUE·10000년인 cursor. 글자는 서버가 만든 모양이지만 만들 수 없는 시각이다
                "djE6LTkyMjMzNzIwMzY4NTQ3NzU4MDg6MDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAw",
                "djE6OTIyMzM3MjAzNjg1NDc3NTgwNzowMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDA",
                "djE6MjUzNDAyMzAwODAwMDAwMDAwOjAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMA"
            })
    void cursor가_우리가_만든_값이_아니면_400_VALIDATION_ERROR다(String cursor) throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();

        getThreads(partner, eventId, "cursor=" + cursor)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                // 1970-01-01T00:00:00Z와 9999-12-31T23:59:59.999999Z. 서버가 만들 수 있는 시각의 양 끝은 받는다
                "djE6MDowMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDA",
                "djE6MjUzNDAyMzAwNzk5OTk5OTk5OjAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMA"
            })
    void cursor의_시각이_만들_수_있는_범위의_양_끝이면_받는다(String cursor) throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();

        getThreads(partner, eventId, "cursor=" + cursor).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"size=abc", "size=0", "size=101", "cursor=not-base64!", "cursor="})
    void size와_cursor가_틀리면_행사가_없어도_404가_아니라_400_VALIDATION_ERROR다(String query) throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");

        getThreads(partner, "0192f3a4-0000-7000-8000-000000000001", query)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "100"})
    void size의_경계값은_받는다(String size) throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();

        getThreads(partner, eventId, "size=" + size).andExpect(status().isOk());
    }

    @Test
    void size가_없으면_20개를_주고_다음_쪽_cursor가_있다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        for (int i = 1; i <= 21; i++) {
            insertRoot(
                    String.format("0192f3a4-0000-7000-8000-%012d", i), eventId, partner, "댓글 " + i, NOW.plusSeconds(i));
        }

        JsonNode page = json(getThreads(partner, eventId).andExpect(status().isOk()));

        assertThat(page.get("items")).hasSize(20);
        assertThat(page.get("nextCursor").isNull()).isFalse();
    }

    private static List<String> bodies(JsonNode page) {
        List<String> bodies = new ArrayList<>();
        page.get("items").forEach(item -> bodies.add(item.get("body").asString()));
        return bodies;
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

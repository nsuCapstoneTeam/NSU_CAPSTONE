package com.nsu.capstone.comment;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

/**
 * 댓글 쓰기의 계정별 요청 한도 COMMENT(10 행사 댓글 API §7.1, ADR user_request_limit/00). 시계는 고정되어 있다. 통합 테스트의 기본 한도는 넉넉하므로,
 * 이 클래스만 출시 기본값의 숫자를 다시 적는다.
 */
@TestPropertySource(
        properties = {
            "user-request-limit.budgets.comment.capacity=10",
            "user-request-limit.budgets.comment.refill-every=PT1M"
        })
class CommentRequestLimitIntegrationTest extends CommentIntegrationTestBase {

    @Test
    void 쓰기_답글_수정_삭제는_한도_하나를_나눠_쓰고_11번째는_429와_Retry_After_60이다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        String rootId = createdId(postComment(partner, eventId, "첫 댓글"));
        String replyId = createdId(postReply(partner, rootId, "답글"));
        for (int i = 0; i < 4; i++) {
            putComment(partner, rootId, "수정 " + i).andExpect(status().isOk());
        }
        for (int i = 0; i < 4; i++) {
            deleteComment(partner, replyId).andExpect(status().isNoContent());
        }

        expectTooManyRequests(postComment(partner, eventId, "열한 번째"));
        expectTooManyRequests(postReply(partner, rootId, "열한 번째"));
        expectTooManyRequests(putComment(partner, rootId, "열한 번째"));
        expectTooManyRequests(deleteComment(partner, rootId));
    }

    @Test
    void 깨진_JSON은_한도를_쓰지_않고_본문_검증_400은_1회를_쓴다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        for (int i = 0; i < 12; i++) {
            postCommentJson(partner, eventId, "{깨진 JSON").andExpect(status().isBadRequest());
        }
        for (int i = 0; i < 10; i++) {
            postCommentJson(partner, eventId, "{}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }

        expectTooManyRequests(postComment(partner, eventId, "열한 번째"));
    }

    @Test
    void 두_목록은_한도를_쓰지_않고_한도를_다_쓴_뒤에도_읽는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        String rootId = createdId(postComment(partner, eventId, "첫 댓글"));
        for (int i = 0; i < 12; i++) {
            getThreads(partner, eventId).andExpect(status().isOk());
            getReplies(partner, rootId).andExpect(status().isOk());
        }
        for (int i = 0; i < 9; i++) {
            createdId(postReply(partner, rootId, "답글 " + i));
        }

        expectTooManyRequests(postReply(partner, rootId, "열한 번째"));
        getThreads(partner, eventId).andExpect(status().isOk());
        getReplies(partner, rootId).andExpect(status().isOk());
    }

    private static void expectTooManyRequests(ResultActions result) throws Exception {
        result.andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"));
    }
}

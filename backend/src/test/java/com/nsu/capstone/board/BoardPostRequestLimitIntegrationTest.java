package com.nsu.capstone.board;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

/**
 * 게시글 작성·삭제의 계정별 요청 한도 BOARD_POST(14 게시판 API §7.1, ADR user_request_limit/00). 시계는 고정되어 있다.
 * 통합 테스트의 기본 한도는 넉넉하므로, 이 클래스만 출시 기본값의 숫자를 다시 적는다.
 */
@TestPropertySource(
        properties = {
            "user-request-limit.budgets.board-post.capacity=5",
            "user-request-limit.budgets.board-post.refill-every=PT2M"
        })
class BoardPostRequestLimitIntegrationTest extends BoardPostIntegrationTestBase {

    private static void expectTooManyRequests(ResultActions result) throws Exception {
        result.andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "120"))
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"));
    }

    @Test
    void 작성과_삭제는_한도_하나를_나눠_쓰고_6번째는_429와_Retry_After_120이다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        String id = objectMapper
                .readTree(postBoard(writer, UUID.randomUUID(), "FREE", "제목", "본문")
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("id")
                .asString();
        postBoard(writer, UUID.randomUUID(), "FREE", "제목2", "본문").andExpect(status().isCreated());
        for (int i = 0; i < 3; i++) {
            deleteBoard(writer, id).andExpect(status().isNoContent());
        }

        expectTooManyRequests(postBoard(writer, UUID.randomUUID(), "FREE", "여섯 번째", "본문"));
        expectTooManyRequests(deleteBoard(writer, id));
        postBoard(partnerWithProfile("other@example.com", "다른", "다른 기획사"), UUID.randomUUID(), "FREE", "t", "b")
                .andExpect(status().isCreated());
    }

    @Test
    void 수정도_같은_한도를_쓰고_작성_수정_삭제를_섞은_6번째는_429이며_깨진_JSON은_쓰지_않는다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        String id = objectMapper
                .readTree(postBoard(writer, UUID.randomUUID(), "FREE", "제목", "본문")
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("id")
                .asString();
        for (int i = 0; i < 8; i++) {
            putBoardJson(writer, id, "{깨진 JSON").andExpect(status().isBadRequest());
        }
        putBoard(writer, id, "FREE", "고친 제목", "본문").andExpect(status().isOk());
        putBoard(writer, id, "FREE", "고친 제목", "본문").andExpect(status().isOk());
        putBoardJson(writer, id, "{}").andExpect(status().isBadRequest());
        putBoard(writer, UUID.randomUUID().toString(), "FREE", "제목", "본문").andExpect(status().isNotFound());

        expectTooManyRequests(putBoard(writer, id, "FREE", "여섯 번째", "본문"));
        expectTooManyRequests(deleteBoard(writer, id));
    }

    @Test
    void 목록과_상세는_한도를_쓰지_않고_한도를_다_쓴_뒤에도_200이다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        String id = objectMapper
                .readTree(postBoard(writer, UUID.randomUUID(), "FREE", "제목", "본문")
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("id")
                .asString();
        for (int i = 0; i < 6; i++) {
            listBoard(writer, "").andExpect(status().isOk());
            getBoard(writer, id).andExpect(status().isOk());
        }
        postBoard(writer, UUID.randomUUID(), "FREE", "두 번째", "본문").andExpect(status().isCreated());

        for (int i = 0; i < 3; i++) {
            deleteBoard(writer, UUID.randomUUID().toString()).andExpect(status().isNotFound());
        }
        expectTooManyRequests(deleteBoard(writer, id));
        listBoard(writer, "").andExpect(status().isOk());
        getBoard(writer, id).andExpect(status().isOk());
    }

    @Test
    void 없는_글의_삭제_404도_1회를_쓴다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        for (int i = 0; i < 5; i++) {
            deleteBoard(writer, UUID.randomUUID().toString()).andExpect(status().isNotFound());
        }

        expectTooManyRequests(deleteBoard(writer, UUID.randomUUID().toString()));
    }

    @Test
    void 깨진_JSON은_한도를_쓰지_않고_키_오류와_본문_검증_400과_자격_403도_1회를_쓴다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        for (int i = 0; i < 8; i++) {
            postBoardJson(writer, UUID.randomUUID().toString(), "{깨진 JSON").andExpect(status().isBadRequest());
        }
        for (int i = 0; i < 5; i++) {
            postBoardJson(writer, UUID.randomUUID().toString(), "{}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }

        expectTooManyRequests(postBoard(writer, UUID.randomUUID(), "FREE", "여섯 번째", "본문"));
    }
}

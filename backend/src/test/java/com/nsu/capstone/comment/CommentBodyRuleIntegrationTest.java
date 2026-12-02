package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.ResultActions;

/** 댓글 본문 규칙(10 행사 댓글 API §3). 본문은 JSON 문자열 안에 쓰는 이스케이프 그대로 보낸다. */
class CommentBodyRuleIntegrationTest extends CommentIntegrationTestBase {

    private String eventId;

    @BeforeEach
    void registerEvent() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        eventId = publicEventId();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\\n\\n\\t", "\\u00a0\\u00a0", "\\u200b\\u2060\\ufeff"})
    void 보이는_글자가_없는_본문은_400_VALIDATION_ERROR다(String body) throws Exception {
        expectRejected(send(body));
    }

    private ResultActions send(String escapedBody) throws Exception {
        return postCommentJson(partner, eventId, "{\"body\":\"" + escapedBody + "\"}");
    }

    private void expectRejected(ResultActions result) throws Exception {
        result.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(commentCount()).isZero();
    }
}

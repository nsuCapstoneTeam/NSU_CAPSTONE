package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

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

    @Test
    void CRLF와_CR은_LF로_저장하고_가운데_줄바꿈과_탭은_남기며_앞뒤_공백은_지운다() throws Exception {
        JsonNode comment =
                json(send(" \\r\\n첫 줄\\r\\n둘째\\t줄\\r셋째 줄\\n넷째 줄 \\r\\n ").andExpect(status().isCreated()));

        String expected = "첫 줄\n둘째\t줄\n셋째 줄\n넷째 줄";
        assertThat(comment.get("body").asString()).isEqualTo(expected);
        assertThat(jdbcTemplate.queryForObject("SELECT body FROM event_comments", String.class))
                .isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"벨\\u0007소리", "\\u000b앞의 세로 탭", "뒤의 폼 피드\\f", "지우기\\u007f문자", "C1\\u0085문자", "\\u001b[31m색"})
    void LF와_TAB_밖의_제어_문자가_있으면_앞뒤에_있어도_400_VALIDATION_ERROR다(String body) throws Exception {
        expectRejected(send(body));
    }

    @ParameterizedTest
    @ValueSource(strings = {"널\\u0000문자", "앞 서로게이트\\ud83c", "\\udfb8뒤 서로게이트"})
    void NUL과_짝_없는_서로게이트는_400_VALIDATION_ERROR다(String body) throws Exception {
        expectRejected(send(body));
    }

    @ParameterizedTest
    @ValueSource(strings = {"가", "🎸"})
    void 길이는_코드포인트로_세어_1000자는_받고_1001자는_400_VALIDATION_ERROR다(String letter) throws Exception {
        expectRejected(send(letter.repeat(1001)));

        JsonNode comment = json(send(" " + letter.repeat(1000) + " ").andExpect(status().isCreated()));

        assertThat(comment.get("body").asString()).isEqualTo(letter.repeat(1000));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{깨진 JSON", "", "{\"body\":[\"배열\"]}"})
    void 깨진_JSON과_빈_요청_본문과_문자열이_아닌_값은_code_없는_ProblemDetail_400이다(String json) throws Exception {
        postCommentJson(partner, eventId, json)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").doesNotExist());
        assertThat(commentCount()).isZero();
    }

    private ResultActions send(String escapedBody) throws Exception {
        return postCommentJson(partner, eventId, "{\"body\":\"" + escapedBody + "\"}");
    }

    private void expectRejected(ResultActions result) throws Exception {
        result.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(commentCount()).isZero();
    }
}

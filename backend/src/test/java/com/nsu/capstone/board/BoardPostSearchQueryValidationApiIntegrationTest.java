package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** 검색어 q의 규칙(14 게시판 API §13.4 "검색어 규칙", §10 "검색어 검사"). */
class BoardPostSearchQueryValidationApiIntegrationTest extends BoardPostIntegrationTestBase {

    private User reader;

    @BeforeEach
    void reader() {
        reader = partnerWithProfile("reader@example.com", "새벽 담당", "새벽 기획사");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "   ",
                "\u00a0\u200b",
                "가나\n다",
                "가나\r다",
                "가나\t다",
                "\n가나",
                "가나\t",
                "가\u0000나",
                "가\u0007나",
                "가\u0085나",
                "가\u2028나",
                "가\u2029나",
            })
    void 규칙을_어긴_검색어는_400_VALIDATION_ERROR다(String query) throws Exception {
        search(query)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void 코드포인트_101개의_검색어는_400_VALIDATION_ERROR다() throws Exception {
        search("가".repeat(101))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        search("😀".repeat(101))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void 검색어를_두_번_보내면_같은_값이어도_400_VALIDATION_ERROR다() throws Exception {
        mockMvc.perform(get("/api/v1/board-posts?q=a&q=b").header("Authorization", bearer(reader)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mockMvc.perform(get("/api/v1/board-posts?q=a&q=a").header("Authorization", bearer(reader)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void 앞뒤_공백을_지운_값으로_찾는다() throws Exception {
        insertPost(reader, "FREE", "밴드 구합니다", "본문");
        insertPost(reader, "FREE", "공연장 후기", "본문");

        assertThat(titles(search("  밴드\u00a0"))).containsExactly("밴드 구합니다");
    }

    @Test
    void 이모지_100개와_앞뒤_공백을_붙인_100자는_통과한다() throws Exception {
        insertPost(reader, "FREE", "😀".repeat(100), "본문");

        assertThat(titles(search("😀".repeat(100)))).containsExactly("😀".repeat(100));
        assertThat(titles(search("  " + "가".repeat(100) + "  "))).isEmpty();
    }

    @Test
    void 쉼표는_글자라_a_쉼표_b를_그대로_찾는다() throws Exception {
        insertPost(reader, "FREE", "a,b 목록", "본문");
        insertPost(reader, "FREE", "a만 있는 글", "본문");

        assertThat(titles(search("a,b"))).containsExactly("a,b 목록");
    }

    private ResultActions search(String query) throws Exception {
        return mockMvc.perform(
                get("/api/v1/board-posts").queryParam("q", query).header("Authorization", bearer(reader)));
    }

    private List<String> titles(ResultActions result) throws Exception {
        JsonNode page = objectMapper.readTree(
                result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        List<String> titles = new ArrayList<>();
        page.get("items").forEach(item -> titles.add(item.get("title").asString()));
        return titles;
    }
}

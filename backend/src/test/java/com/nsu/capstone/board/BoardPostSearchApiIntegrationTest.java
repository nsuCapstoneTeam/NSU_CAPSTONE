package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** 게시글 검색의 일치 규칙(14 게시판 API §13.4, §10 "검색 일치"). */
class BoardPostSearchApiIntegrationTest extends BoardPostIntegrationTestBase {

    private User reader;

    @BeforeEach
    void reader() {
        reader = partnerWithProfile("reader@example.com", "새벽 담당", "새벽 기획사");
    }

    @Test
    void 제목에_검색어가_든_글만_나온다() throws Exception {
        insertPost(reader, "FREE", "밴드 구합니다", "본문 하나");
        insertPost(reader, "FREE", "공연장 후기", "본문 둘");

        assertThat(searchTitles("밴드")).containsExactly("밴드 구합니다");
    }

    @Test
    void 본문에만_검색어가_든_글도_나온다() throws Exception {
        insertPost(reader, "FREE", "첫 글", "이번 주말 밴드 합주 가능하신 분");
        insertPost(reader, "FREE", "둘째 글", "공연장 대관 문의");

        assertThat(searchTitles("합주")).containsExactly("첫 글");
    }

    @Test
    void 영문_대소문자는_구별하지_않는다() throws Exception {
        insertPost(reader, "FREE", "Band 모집", "본문");

        assertThat(searchTitles("bAND")).containsExactly("Band 모집");
    }

    @Test
    void 가운데_공백도_글자라_띄어쓰기가_다르면_맞지_않는다() throws Exception {
        insertPost(reader, "FREE", "공연모집", "본문");
        insertPost(reader, "FREE", "공연 모집", "본문");

        assertThat(searchTitles("공연 모집")).containsExactly("공연 모집");
    }

    @Test
    void 제목_끝과_본문_앞에_걸친_문자열은_맞지_않는다() throws Exception {
        insertPost(reader, "FREE", "공연 모", "집 글입니다");

        assertThat(searchTitles("모집")).isEmpty();
    }

    @Test
    void 퍼센트_밑줄_역슬래시는_글자로_찾는다() throws Exception {
        insertPost(reader, "FREE", "할인 100% 행사", "본문");
        insertPost(reader, "FREE", "1000원 행사", "본문");
        insertPost(reader, "FREE", "abc 파일", "본문");
        insertPost(reader, "FREE", "a_c 파일", "본문");
        insertPost(reader, "FREE", "경로 a\\c 입니다", "본문");

        assertThat(searchTitles("100%")).containsExactly("할인 100% 행사");
        assertThat(searchTitles("a_c")).containsExactly("a_c 파일");
        assertThat(searchTitles("a\\c")).containsExactly("경로 a\\c 입니다");
    }

    /** 검색어를 쿼리 파라미터로 보내고(MockMvc가 인코딩한다), 나온 글의 제목을 순서대로 돌려준다. */
    private List<String> searchTitles(String query) throws Exception {
        return titles(search(query));
    }

    private ResultActions search(String query) throws Exception {
        return mockMvc.perform(get("/api/v1/board-posts").queryParam("q", query).header("Authorization", bearer(reader)));
    }

    private List<String> titles(ResultActions result) throws Exception {
        JsonNode page = objectMapper.readTree(
                result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        List<String> titles = new ArrayList<>();
        page.get("items").forEach(item -> titles.add(item.get("title").asString()));
        return titles;
    }
}

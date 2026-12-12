package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.UUID;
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

    @Test
    void 분류를_함께_주면_그_분류의_맞는_글만_나온다() throws Exception {
        insertPost(reader, "FREE", "자유 밴드 글", "본문");
        insertPost(reader, "RECRUITMENT", "구인 밴드 글", "본문");

        assertThat(titles(searchWith("밴드", "category", "RECRUITMENT"))).containsExactly("구인 밴드 글");
        assertThat(titles(searchWith("밴드", "category", "FREE"))).containsExactly("자유 밴드 글");
        assertThat(searchTitles("밴드")).containsExactlyInAnyOrder("자유 밴드 글", "구인 밴드 글");
    }

    @Test
    void 지운_글은_검색에_나오지_않는다() throws Exception {
        insertPost(reader, "FREE", "지울 밴드 글", "본문");
        insertPost(reader, "FREE", "남길 밴드 글", "본문");
        jdbcTemplate.update(
                "UPDATE board_posts SET title = NULL, body = NULL, request_hash = NULL, deleted_at = now() WHERE title = ?",
                "지울 밴드 글");

        assertThat(searchTitles("밴드")).containsExactly("남길 밴드 글");
    }

    @Test
    void 맞는_글이_없으면_빈_쪽이고_다음_쪽_표시도_없다() throws Exception {
        insertPost(reader, "FREE", "공연장 후기", "본문");

        JsonNode page = objectMapper.readTree(search("없는말")
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());

        assertThat(page.get("items")).isEmpty();
        assertThat(page.get("nextCursor").isNull()).isTrue();
    }

    @Test
    void 커서로_맞는_글만_이어서_읽고_글_수가_쪽_크기의_배수여도_빈_쪽이_따로_오지_않는다() throws Exception {
        Instant base = Instant.parse("2026-12-01T00:00:00Z");
        for (int i = 0; i < 4; i++) {
            insertPostAt(reader, UUID.randomUUID(), "FREE", "밴드 " + i, base.plusSeconds(i));
            insertPostAt(reader, UUID.randomUUID(), "FREE", "공연 " + i, base.plusSeconds(10 + i));
        }

        JsonNode first = pageOf("밴드", "size", "2");
        assertThat(titlesOf(first)).containsExactly("밴드 3", "밴드 2");
        JsonNode second = pageOf("밴드", "size", "2", "cursor", first.get("nextCursor").asString());
        assertThat(titlesOf(second)).containsExactly("밴드 1", "밴드 0");
        assertThat(second.get("nextCursor").isNull()).isTrue();
    }

    private JsonNode pageOf(String q, String... extraNameValues) throws Exception {
        return objectMapper.readTree(searchWith(q, extraNameValues)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
    }

    private static List<String> titlesOf(JsonNode page) {
        List<String> titles = new java.util.ArrayList<>();
        page.get("items").forEach(item -> titles.add(item.get("title").asString()));
        return titles;
    }

    private ResultActions searchWith(String query, String... extraNameValues) throws Exception {
        var request = get("/api/v1/board-posts").queryParam("q", query).header("Authorization", bearer(reader));
        for (int i = 0; i < extraNameValues.length; i += 2) {
            request = request.queryParam(extraNameValues[i], extraNameValues[i + 1]);
        }
        return mockMvc.perform(request);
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

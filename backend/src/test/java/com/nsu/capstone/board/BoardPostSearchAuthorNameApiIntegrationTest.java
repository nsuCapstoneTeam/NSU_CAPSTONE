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

/** 작성자 표시 이름으로 찾기(14 게시판 API §13.4 "맞는 글", §10 "검색의 작성자 이름"). */
class BoardPostSearchAuthorNameApiIntegrationTest extends BoardPostIntegrationTestBase {

    private User reader;

    @BeforeEach
    void reader() {
        reader = partnerWithProfile("reader@example.com", "읽는 담당", "읽는 기획사");
    }

    @Test
    void 아티스트는_활동명으로_맞는다() throws Exception {
        User dawn = eligibleArtist("dawn@example.com", "새벽 밴드");
        User noon = eligibleArtist("noon@example.com", "한낮 밴드");
        insertPost(dawn, "FREE", "구인 글", "본문 하나");
        insertPost(noon, "FREE", "다른 글", "본문 둘");

        assertThat(searchTitles("새벽")).containsExactly("구인 글");
    }

    @Test
    void 행사_담당자는_소속이_있으면_소속으로만_맞고_없으면_이름으로_맞는다() throws Exception {
        User withOrganization = partnerWithProfile("org@example.com", "김담당", "남서울문화재단");
        User withoutOrganization = partnerWithProfile("noorg@example.com", "박담당", null);
        insertPost(withOrganization, "FREE", "소속 있는 글", "본문 하나");
        insertPost(withoutOrganization, "FREE", "소속 없는 글", "본문 둘");

        assertThat(searchTitles("남서울")).containsExactly("소속 있는 글");
        assertThat(searchTitles("김담당")).isEmpty();
        assertThat(searchTitles("박담당")).containsExactly("소속 없는 글");
    }

    private List<String> searchTitles(String query) throws Exception {
        JsonNode page = objectMapper.readTree(search(query)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        List<String> titles = new ArrayList<>();
        page.get("items").forEach(item -> titles.add(item.get("title").asString()));
        return titles;
    }

    private ResultActions search(String query) throws Exception {
        return mockMvc.perform(get("/api/v1/board-posts").queryParam("q", query).header("Authorization", bearer(reader)));
    }
}

package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.community.author.CommunityAuthors;
import com.nsu.capstone.global.text.LikePattern;
import com.nsu.capstone.identity.domain.User;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.IllegalTransactionStateException;
import tools.jackson.databind.JsonNode;

/** 작성자 표시 이름으로 찾기(14 게시판 API §13.4 "맞는 글", §10 "검색의 작성자 이름"). */
class BoardPostSearchAuthorNameApiIntegrationTest extends BoardPostIntegrationTestBase {

    @Autowired
    CommunityAuthors authors;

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

    @Test
    void 탈퇴한_작성자와_프로필이_없는_작성자는_이름으로_맞지_않고_정지된_작성자는_맞는다() throws Exception {
        User withdrawn = partnerWithProfile("withdrawn@example.com", "탈퇴 담당", "탈퇴 기획사");
        User profileDeleted = eligibleArtist("deleted@example.com", "지운 밴드");
        User suspended = partnerWithProfile("suspended@example.com", "정지 담당", "정지 기획사");
        insertPost(withdrawn, "FREE", "탈퇴한 사람의 글", "본문");
        insertPost(profileDeleted, "FREE", "프로필 지운 사람의 글", "본문");
        insertPost(suspended, "FREE", "정지된 사람의 글", "본문");
        jdbcTemplate.update("UPDATE users SET status = 'WITHDRAWN' WHERE id = ?", withdrawn.getId());
        jdbcTemplate.update("DELETE FROM artist_profiles WHERE user_id = ?", profileDeleted.getId());
        jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", suspended.getId());

        assertThat(searchTitles("탈퇴 기획사")).isEmpty();
        assertThat(searchTitles("지운 밴드")).isEmpty();
        assertThat(searchTitles("정지 기획사")).containsExactly("정지된 사람의 글");
    }

    @Test
    void 이름을_바꾸면_지난_글이_새_이름으로_맞는다() throws Exception {
        User artist = eligibleArtist("artist@example.com", "옛 이름");
        insertPost(artist, "FREE", "지난 글", "본문");
        giveArtistProfile(artist, "새 이름");

        assertThat(searchTitles("옛 이름")).isEmpty();
        assertThat(searchTitles("새 이름")).containsExactly("지난 글");
    }

    @Test
    void 이름과_제목에_모두_맞아도_글은_한_번만_나온다() throws Exception {
        User artist = eligibleArtist("artist@example.com", "새벽 밴드");
        insertPost(artist, "FREE", "새벽 밴드 합주", "새벽 본문");

        assertThat(searchTitles("새벽")).containsExactly("새벽 밴드 합주");
    }

    @Test
    void 소속이_공백뿐인_행사_담당자는_표시처럼_담당자_이름으로_맞는다() throws Exception {
        User blank = partnerWithProfile("blank@example.com", "공백담당", "x");
        jdbcTemplate.update("UPDATE event_partner_profiles SET organization = '   ' WHERE user_id = ?", blank.getId());
        User empty = partnerWithProfile("empty@example.com", "빈칸담당", "x");
        jdbcTemplate.update("UPDATE event_partner_profiles SET organization = '' WHERE user_id = ?", empty.getId());
        insertPost(blank, "FREE", "공백 소속 글", "본문");
        insertPost(empty, "FREE", "빈 소속 글", "본문");

        assertThat(searchTitles("공백담당")).containsExactly("공백 소속 글");
        assertThat(searchTitles("빈칸담당")).containsExactly("빈 소속 글");
    }

    @Test
    void 이름에_든_퍼센트와_밑줄도_글자로_맞는다() throws Exception {
        User percent = eligibleArtist("percent@example.com", "100%_밴드");
        User plain = eligibleArtist("plain@example.com", "1000밴드");
        insertPost(percent, "FREE", "퍼센트 글", "본문");
        insertPost(plain, "FREE", "평범한 글", "본문");

        assertThat(searchTitles("100%")).containsExactly("퍼센트 글");
        assertThat(searchTitles("0%_밴")).containsExactly("퍼센트 글");
    }

    @Test
    void 트랜잭션_밖에서_작성자_후보를_찾으면_바로_실패한다() {
        assertThatThrownBy(() -> authors.idsNamedLike(LikePattern.containing("새벽")))
                .isInstanceOf(IllegalTransactionStateException.class);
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
        return mockMvc.perform(
                get("/api/v1/board-posts").queryParam("q", query).header("Authorization", bearer(reader)));
    }
}

package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.artist.profile.ArtistProfiles;
import com.nsu.capstone.identity.domain.User;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

/** 검색은 한 시점의 데이터를 읽는다(14 게시판 API §13.4, §10 "검색의 한 시점"). */
class BoardPostSearchSnapshotIntegrationTest extends BoardPostIntegrationTestBase {

    @MockitoSpyBean
    ArtistProfiles profiles;

    @Test
    void 작성자_후보를_찾은_뒤_다른_연결이_이름을_바꿔_커밋해도_바꾸기_전_이름으로_맞은_글과_이름을_준다() throws Exception {
        User reader = partnerWithProfile("reader@example.com", "읽는 담당", "읽는 기획사");
        User artist = eligibleArtist("artist@example.com", "옛이름밴드");
        insertPost(artist, "FREE", "지난 글", "본문");
        doAnswer(call -> {
                    Object candidates = call.callRealMethod();
                    // 다른 연결(다른 스레드의 풀 연결)이 바꾸고 커밋한 뒤에야 돌아온다
                    CompletableFuture.runAsync(() -> jdbcTemplate.update(
                                    "UPDATE artist_profiles SET name = '새이름밴드' WHERE user_id = ?", artist.getId()))
                            .join();
                    return candidates;
                })
                .when(profiles)
                .idsWithNameLike(any());

        JsonNode page = objectMapper.readTree(mockMvc.perform(get("/api/v1/board-posts")
                        .queryParam("q", "옛이름")
                        .header("Authorization", bearer(reader)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());

        assertThat(page.get("items")).hasSize(1);
        assertThat(page.get("items").get(0).get("title").asString()).isEqualTo("지난 글");
        assertThat(page.get("items").get(0).get("author").get("name").asString()).isEqualTo("옛이름밴드");
    }
}

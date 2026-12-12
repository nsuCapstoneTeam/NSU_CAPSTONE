package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 검색 결과는 같은 분류의 목록을 "검색 일치" 규칙으로 거른 것과 같다(14 게시판 API §13.4, §10 "검색과 목록"). */
class BoardPostSearchVersusListApiIntegrationTest extends BoardPostIntegrationTestBase {

    private static final String TERM = "밴드";

    @Test
    void 검색_결과를_끝까지_넘긴_것은_같은_분류_목록을_끝까지_넘겨_일치_규칙으로_거른_것과_같은_글_같은_순서다() throws Exception {
        User reader = partnerWithProfile("reader@example.com", "읽는 담당", "읽는 기획사");
        User artist = eligibleArtist("artist@example.com", "새벽 밴드");
        User suspended = partnerWithProfile("suspended@example.com", "정지 담당", "정지 밴드 기획사");
        User withdrawn = partnerWithProfile("withdrawn@example.com", "탈퇴 담당", "탈퇴 밴드 기획사");
        User noProfile = eligibleArtist("noprofile@example.com", "지운 밴드");
        User plain = partnerWithProfile("plain@example.com", "평범 담당", "평범 기획사");
        insertPost(artist, "FREE", "자유 글 하나", "본문");
        insertPost(artist, "RECRUITMENT", "구인 글 하나", "본문");
        insertPost(suspended, "FREE", "정지 글", "본문");
        insertPost(withdrawn, "FREE", "탈퇴 글", "본문");
        insertPost(withdrawn, "RECRUITMENT", "탈퇴 밴드 구인", "본문");
        insertPost(noProfile, "FREE", "프로필 없는 글", "본문");
        insertPost(noProfile, "RECRUITMENT", "프로필 없는 밴드 구인", "본문");
        insertPost(plain, "FREE", "평범 글", "본문");
        insertPost(plain, "FREE", "본문에만 있는 글", "여기에 BAND가 아니라 밴드가 있다");
        insertPost(plain, "RECRUITMENT", "평범 밴드 구인", "본문");
        insertPost(plain, "FREE", "지울 밴드 글", "본문");
        jdbcTemplate.update(
                "UPDATE board_posts SET title = NULL, body = NULL, request_hash = NULL, deleted_at = now() WHERE title = ?",
                "지울 밴드 글");
        jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", suspended.getId());
        jdbcTemplate.update("UPDATE users SET status = 'WITHDRAWN' WHERE id = ?", withdrawn.getId());
        jdbcTemplate.update("DELETE FROM artist_profiles WHERE user_id = ?", noProfile.getId());

        for (String category : List.of("", "RECRUITMENT", "FREE")) {
            List<String> expected = pages(reader, null, category).stream()
                    .filter(item -> matches(item, TERM))
                    .map(item -> item.get("id").asString())
                    .toList();
            List<JsonNode> found = pages(reader, TERM, category);

            assertThat(found.stream().map(item -> item.get("id").asString()).toList())
                    .as("분류 '" + category + "'")
                    .isEqualTo(expected);
            assertThat(found.stream().map(item -> item.get("title").asString()))
                    .as("분류 '" + category + "'의 지운 글")
                    .doesNotContain("지울 밴드 글");
            assertThat(found).as("분류 '" + category + "'").isNotEmpty();
        }
        List<String> all = pages(reader, TERM, "").stream()
                .map(item -> item.get("title").asString())
                .toList();
        assertThat(all)
                .contains("정지 글", "프로필 없는 밴드 구인", "탈퇴 밴드 구인", "본문에만 있는 글")
                .doesNotContain("탈퇴 글", "프로필 없는 글", "평범 글");
    }

    @Test
    void 맞는_글이_없으면_빈_쪽과_null_다음_쪽_표시다() throws Exception {
        User reader = partnerWithProfile("reader@example.com", "읽는 담당", "읽는 기획사");
        insertPost(reader, "FREE", "공연장 후기", "본문");

        JsonNode page = objectMapper.readTree(request(reader, "없는말", "", null)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());

        assertThat(page.get("items")).isEmpty();
        assertThat(page.get("nextCursor").isNull()).isTrue();
    }

    /** 표시 이름은 응답 항목의 author.name이다. 이름이 없으면 이름으로는 맞지 않는다. */
    private static boolean matches(JsonNode item, String term) {
        String needle = term.toLowerCase(Locale.ROOT);
        JsonNode name = item.get("author").get("name");
        return item.get("title").asString().toLowerCase(Locale.ROOT).contains(needle)
                || item.get("body").asString().toLowerCase(Locale.ROOT).contains(needle)
                || (!name.isNull() && name.asString().toLowerCase(Locale.ROOT).contains(needle));
    }

    /** size=2로 끝까지 넘긴 모든 항목. term이 null이면 목록이다. */
    private List<JsonNode> pages(User reader, String term, String category) throws Exception {
        List<JsonNode> items = new ArrayList<>();
        String cursor = null;
        do {
            JsonNode page = objectMapper.readTree(request(reader, term, category, cursor)
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString());
            page.get("items").forEach(items::add);
            cursor = page.get("nextCursor").isNull()
                    ? null
                    : page.get("nextCursor").asString();
        } while (cursor != null);
        return items;
    }

    private org.springframework.test.web.servlet.ResultActions request(
            User reader, String term, String category, String cursor) throws Exception {
        var request = get("/api/v1/board-posts").queryParam("size", "2").header("Authorization", bearer(reader));
        if (term != null) {
            request = request.queryParam("q", term);
        }
        if (!category.isEmpty()) {
            request = request.queryParam("category", category);
        }
        if (cursor != null) {
            request = request.queryParam("cursor", cursor);
        }
        return mockMvc.perform(request);
    }
}

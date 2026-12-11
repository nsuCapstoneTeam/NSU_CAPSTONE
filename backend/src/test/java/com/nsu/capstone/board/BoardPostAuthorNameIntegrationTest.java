package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 목록·상세의 작성자 이름(14 게시판 API §4.1, §10 "목록·상세의 작성자 이름"). */
class BoardPostAuthorNameIntegrationTest extends BoardPostIntegrationTestBase {

    @Test
    void 역할마다_표시_이름이_다르고_상세는_같은_글의_목록_항목과_같다() throws Exception {
        User reader = partnerWithProfile("reader@example.com", "읽는 담당", "읽는 기획사");
        User artist = eligibleArtist("artist@example.com", "새벽 밴드");
        User withOrganization = partnerWithProfile("org@example.com", "김담당", "남서울문화재단");
        User withoutOrganization = partnerWithProfile("noorg@example.com", "박담당", null);
        String artistPost = write(artist, "아티스트 글");
        String organizationPost = write(withOrganization, "소속 있는 글");
        String contactPost = write(withoutOrganization, "소속 없는 글");

        Map<String, JsonNode> items = items(reader);

        assertThat(items.get(artistPost).get("author").get("role").asString()).isEqualTo("ARTIST");
        assertThat(items.get(artistPost).get("author").get("name").asString()).isEqualTo("새벽 밴드");
        assertThat(items.get(organizationPost).get("author").get("name").asString())
                .isEqualTo("남서울문화재단");
        assertThat(items.get(contactPost).get("author").get("name").asString()).isEqualTo("박담당");
        for (String id : items.keySet()) {
            assertThat(detail(reader, id)).isEqualTo(items.get(id));
        }
    }

    @Test
    void 탈퇴했거나_프로필을_지운_작성자는_이름이_null이고_정지된_작성자의_이름은_보인다() throws Exception {
        User reader = partnerWithProfile("reader@example.com", "읽는 담당", "읽는 기획사");
        User withdrawn = partnerWithProfile("withdrawn@example.com", "탈퇴 담당", "탈퇴 기획사");
        User profileDeleted = eligibleArtist("deleted@example.com", "지운 밴드");
        User suspended = partnerWithProfile("suspended@example.com", "정지 담당", "정지 기획사");
        String withdrawnPost = write(withdrawn, "탈퇴한 사람의 글");
        String profileDeletedPost = write(profileDeleted, "프로필 지운 사람의 글");
        String suspendedPost = write(suspended, "정지된 사람의 글");
        jdbcTemplate.update("UPDATE users SET status = 'WITHDRAWN' WHERE id = ?", withdrawn.getId());
        jdbcTemplate.update("DELETE FROM artist_profiles WHERE user_id = ?", profileDeleted.getId());
        jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", suspended.getId());

        Map<String, JsonNode> items = items(reader);

        assertThat(items.get(withdrawnPost).get("author").get("role").asString())
                .isEqualTo("EVENT_PARTNER");
        assertThat(items.get(withdrawnPost).get("author").get("name").isNull()).isTrue();
        assertThat(items.get(profileDeletedPost).get("author").get("role").asString())
                .isEqualTo("ARTIST");
        assertThat(items.get(profileDeletedPost).get("author").get("name").isNull())
                .isTrue();
        assertThat(items.get(suspendedPost).get("author").get("name").asString())
                .isEqualTo("정지 기획사");
        assertThat(detail(reader, withdrawnPost).get("author").get("name").isNull())
                .isTrue();
        assertThat(detail(reader, profileDeletedPost).get("author").get("name").isNull())
                .isTrue();
    }

    @Test
    void 프로필_이름을_바꾸면_지난_글에_새_이름이_보인다() throws Exception {
        User reader = partnerWithProfile("reader@example.com", "읽는 담당", "읽는 기획사");
        User artist = eligibleArtist("artist@example.com", "옛 이름");
        String id = write(artist, "지난 글");

        giveArtistProfile(artist, "새 이름");

        assertThat(items(reader).get(id).get("author").get("name").asString()).isEqualTo("새 이름");
        assertThat(detail(reader, id).get("author").get("name").asString()).isEqualTo("새 이름");
    }

    private String write(User author, String title) throws Exception {
        return objectMapper
                .readTree(postBoard(author, UUID.randomUUID(), "FREE", title, "본문")
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("id")
                .asString();
    }

    private Map<String, JsonNode> items(User reader) throws Exception {
        Map<String, JsonNode> items = new HashMap<>();
        objectMapper
                .readTree(listBoard(reader, "")
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("items")
                .forEach(item -> items.put(item.get("id").asString(), item));
        return items;
    }

    private JsonNode detail(User reader, String id) throws Exception {
        return objectMapper.readTree(getBoard(reader, id)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
    }
}

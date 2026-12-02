package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** ARTIST의 댓글 쓰기 자격과 표시 이름(10 행사 댓글 API §2, §4.1). */
class CommentArtistAuthorIntegrationTest extends CommentIntegrationTestBase {

    private static final String ROOT_ID = "0192f3a4-0000-7000-8000-000000000101";

    @Test
    void 본인확인을_마치고_프로필이_있는_ARTIST는_댓글을_쓴다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        verifyIdentity(artist);
        giveArtistProfile(artist, "밤하늘밴드");
        String eventId = publicEventId();

        JsonNode comment = json(postComment(artist, eventId, "공연하고 싶습니다.").andExpect(status().isCreated()));

        assertThat(comment.get("author").get("role").asString()).isEqualTo("ARTIST");
        assertThat(comment.get("author").get("name").asString()).isEqualTo("밤하늘밴드");
        assertThat(comment.get("author").get("isEventOwner").asBoolean()).isFalse();
        assertThat(commentCount()).isEqualTo(1);
    }

    @Test
    void 본인확인을_마쳤어도_프로필이_없는_ARTIST는_403_PROFILE_REQUIRED이고_행이_생기지_않는다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        verifyIdentity(artist);
        String eventId = publicEventId();

        postComment(artist, eventId, "공연하고 싶습니다.")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PROFILE_REQUIRED"));
        assertThat(commentCount()).isZero();
    }

    @Test
    void 본인확인을_하지_않은_ARTIST의_답글과_수정은_403_IDENTITY_VERIFICATION_REQUIRED이고_행은_그대로다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        giveArtistProfile(artist, "밤하늘밴드");
        String eventId = publicEventId();
        insertRoot(ROOT_ID, eventId, artist, "처음 본문", NOW);

        expectForbidden(postReply(artist, ROOT_ID, "답글"), "IDENTITY_VERIFICATION_REQUIRED");
        expectForbidden(putComment(artist, ROOT_ID, "새 본문"), "IDENTITY_VERIFICATION_REQUIRED");
        assertThat(commentCount()).isEqualTo(1);
        assertThat(body(ROOT_ID)).isEqualTo("처음 본문");
    }

    @Test
    void 프로필이_없는_ARTIST의_답글과_수정은_403_PROFILE_REQUIRED이고_행은_그대로다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        verifyIdentity(artist);
        String eventId = publicEventId();
        insertRoot(ROOT_ID, eventId, artist, "처음 본문", NOW);

        expectForbidden(postReply(artist, ROOT_ID, "답글"), "PROFILE_REQUIRED");
        expectForbidden(putComment(artist, ROOT_ID, "새 본문"), "PROFILE_REQUIRED");
        assertThat(commentCount()).isEqualTo(1);
        assertThat(body(ROOT_ID)).isEqualTo("처음 본문");
    }

    @Test
    void ARTIST의_활동명은_바꾸면_지난_댓글에도_새_이름이_보이고_프로필을_지우면_null이다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        verifyIdentity(artist);
        giveArtistProfile(artist, "밤하늘밴드");
        String eventId = publicEventId();
        createdId(postComment(artist, eventId, "공연하고 싶습니다."));

        giveArtistProfile(artist, "새벽밴드");
        assertThat(firstAuthor(eventId).get("name").asString()).isEqualTo("새벽밴드");

        jdbcTemplate.update("DELETE FROM artist_profiles WHERE user_id = ?", artist.getId());
        JsonNode author = firstAuthor(eventId);
        assertThat(author.get("role").asString()).isEqualTo("ARTIST");
        assertThat(author.get("name").isNull()).isTrue();
    }

    @Test
    void 탈퇴한_ARTIST의_이름은_null이다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        verifyIdentity(artist);
        giveArtistProfile(artist, "밤하늘밴드");
        String eventId = publicEventId();
        createdId(postComment(artist, eventId, "공연하고 싶습니다."));
        setStatus(artist, "WITHDRAWN");

        assertThat(firstAuthor(eventId).get("name").isNull()).isTrue();
    }

    private static void expectForbidden(ResultActions result, String code) throws Exception {
        result.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(code));
    }

    private JsonNode firstAuthor(String eventId) throws Exception {
        return json(getThreads(partner, eventId).andExpect(status().isOk()))
                .get("items")
                .get(0)
                .get("author");
    }

    private String body(String commentId) {
        return jdbcTemplate.queryForObject(
                "SELECT body FROM event_comments WHERE id = ?::uuid", String.class, commentId);
    }
}

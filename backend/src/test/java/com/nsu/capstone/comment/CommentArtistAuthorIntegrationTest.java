package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** ARTIST의 댓글 쓰기 자격과 표시 이름(10 행사 댓글 API §2, §4.1). */
class CommentArtistAuthorIntegrationTest extends CommentIntegrationTestBase {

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
}

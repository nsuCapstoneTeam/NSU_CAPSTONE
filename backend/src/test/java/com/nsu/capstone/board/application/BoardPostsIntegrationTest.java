package com.nsu.capstone.board.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.nsu.capstone.board.BoardPostIntegrationTestBase;
import com.nsu.capstone.community.author.AuthorDisplay;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** 글 작성과 삭제의 판정 순서와 결과(14 게시판 API §5·§7). 실제 PostgreSQL로 확인한다. */
class BoardPostsIntegrationTest extends BoardPostIntegrationTestBase {

    @Autowired
    BoardPosts posts;

    @MockitoSpyBean
    BoardPostStore store;

    private User writer() {
        return partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
    }

    private static void assertError(Runnable action, ErrorCode expected) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    private static final PostSubmission VALID = new PostSubmission("FREE", "제목", "본문");

    @Test
    void 쓰기_자격이_없으면_저장하지_않고_사유별로_거절한다() {
        User unverifiedArtist = newUser(UserRole.ARTIST, "unverified@example.com");
        giveArtistProfile(unverifiedArtist, "무명");
        User noProfile = newUser(UserRole.EVENT_PARTNER, "noprofile@example.com");

        assertError(
                () -> posts.create(unverifiedArtist.getId(), UUID.randomUUID(), VALID),
                ErrorCode.IDENTITY_VERIFICATION_REQUIRED);
        assertError(() -> posts.create(noProfile.getId(), UUID.randomUUID(), VALID), ErrorCode.PROFILE_REQUIRED);
        assertError(() -> posts.create(UUID.randomUUID(), UUID.randomUUID(), VALID), ErrorCode.ACCESS_DENIED);
        assertThat(postCount()).isZero();
    }

    @Test
    void 자격이_없으면_내용이_잘못돼도_403이_먼저다() {
        User noProfile = newUser(UserRole.EVENT_PARTNER, "noprofile@example.com");

        assertError(
                () -> posts.create(noProfile.getId(), UUID.randomUUID(), new PostSubmission("NOPE", "", "")),
                ErrorCode.PROFILE_REQUIRED);
    }

    @Test
    void 같은_키로_같은_내용을_다시_보내면_먼저_저장한_글을_돌려주고_새로_저장하지_않는다() {
        User writer = writer();
        UUID key = UUID.randomUUID();
        BoardPostView first = posts.create(writer.getId(), key, new PostSubmission("FREE", "제목", "첫 줄\n둘째 줄"));

        // 줄바꿈이 CRLF고 제목에 공백이 붙어도 정리한 내용이 같으면 같은 요청이다
        BoardPostView again = posts.create(writer.getId(), key, new PostSubmission("FREE", " 제목 ", "첫 줄\r\n둘째 줄"));

        assertThat(again).isEqualTo(first);
        assertThat(postCount()).isEqualTo(1);
    }

    @Test
    void 같은_키로_다른_내용을_보내면_먼저_저장한_글의_id와_함께_거절하고_바꾸지_않는다() {
        User writer = writer();
        UUID key = UUID.randomUUID();
        BoardPostView first = posts.create(writer.getId(), key, VALID);

        assertThatThrownBy(() -> posts.create(writer.getId(), key, new PostSubmission("FREE", "다른 제목", "본문")))
                .isInstanceOfSatisfying(BoardPostKeyReusedException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_KEY_REUSED);
                    assertThat(e.getPostId()).isEqualTo(first.id());
                });
        assertThat(jdbcTemplate.queryForObject("SELECT title FROM board_posts WHERE id = ?", String.class, first.id()))
                .isEqualTo("제목");
        assertThat(postCount()).isEqualTo(1);
    }

    @Test
    void 지운_글의_키로_보내면_내용과_상관없이_글을_찾을_수_없다() {
        User writer = writer();
        UUID key = UUID.randomUUID();
        BoardPostView first = posts.create(writer.getId(), key, VALID);
        jdbcTemplate.update(
                "UPDATE board_posts SET title = NULL, body = NULL, request_hash = NULL, deleted_at = now() WHERE id = ?",
                first.id());

        assertError(() -> posts.create(writer.getId(), key, VALID), ErrorCode.BOARD_POST_NOT_FOUND);
        assertError(
                () -> posts.create(writer.getId(), key, new PostSubmission("RECRUITMENT", "다른", "내용")),
                ErrorCode.BOARD_POST_NOT_FOUND);
        assertThat(postCount()).isEqualTo(1);
    }

    private String column(UUID postId, String column) {
        return jdbcTemplate.queryForObject(
                "SELECT " + column + "::text FROM board_posts WHERE id = ?", String.class, postId);
    }

    @Test
    void 작성자가_지우면_제목_본문을_비우고_지운_시각을_남기며_한_번_더_지워도_같다() {
        User writer = writer();
        BoardPostView post = posts.create(writer.getId(), UUID.randomUUID(), VALID);

        posts.delete(writer.getId(), post.id());

        assertThat(column(post.id(), "title")).isNull();
        assertThat(column(post.id(), "body")).isNull();
        assertThat(column(post.id(), "request_hash")).isNull();
        assertThat(column(post.id(), "deleted_at")).isNotNull();
        String deletedAt = column(post.id(), "deleted_at");

        posts.delete(writer.getId(), post.id());

        assertThat(column(post.id(), "deleted_at")).isEqualTo(deletedAt);
    }

    @Test
    void 작성자의_삭제는_UPDATE_한_문장이고_바뀐_행이_없을_때만_글을_읽는다() {
        User writer = writer();
        BoardPostView post = posts.create(writer.getId(), UUID.randomUUID(), VALID);

        posts.delete(writer.getId(), post.id());

        verify(store, never()).owner(post.id());

        posts.delete(writer.getId(), post.id());

        verify(store).owner(post.id());
    }

    @Test
    void 없는_글은_404이고_남의_글은_403이며_남이_지운_글은_404다() {
        User writer = writer();
        User other = partnerWithProfile("other@example.com", "다른 기획", "다른 기획사");
        BoardPostView post = posts.create(writer.getId(), UUID.randomUUID(), VALID);

        assertError(() -> posts.delete(writer.getId(), UUID.randomUUID()), ErrorCode.BOARD_POST_NOT_FOUND);
        assertError(() -> posts.delete(other.getId(), post.id()), ErrorCode.ACCESS_DENIED);
        assertThat(column(post.id(), "title")).isEqualTo("제목");

        posts.delete(writer.getId(), post.id());

        assertError(() -> posts.delete(other.getId(), post.id()), ErrorCode.BOARD_POST_NOT_FOUND);
    }

    @Test
    void 쓰기_자격이_있으면_정리한_내용으로_저장하고_내가_쓴_글로_돌려준다() {
        User writer = writer();

        BoardPostView view = posts.create(
                writer.getId(),
                UUID.randomUUID(),
                new PostSubmission("RECRUITMENT", "  송년회 듀오  ", "12/20 19시\r\n음향 준비됨"));

        assertThat(view.category()).isEqualTo(BoardCategory.RECRUITMENT);
        assertThat(view.title()).isEqualTo("송년회 듀오");
        assertThat(view.body()).isEqualTo("12/20 19시\n음향 준비됨");
        assertThat(view.author()).isEqualTo(new AuthorDisplay(UserRole.EVENT_PARTNER, "새벽 기획사"));
        assertThat(view.isMine()).isTrue();
        assertThat(view.createdAt()).isEqualTo(NOW.truncatedTo(java.time.temporal.ChronoUnit.MICROS));
        assertThat(jdbcTemplate.queryForObject("SELECT title FROM board_posts WHERE id = ?", String.class, view.id()))
                .isEqualTo("송년회 듀오");
    }
}

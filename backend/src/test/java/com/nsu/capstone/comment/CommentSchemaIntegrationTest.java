package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/** API를 거치지 않고 SQL로 직접 넣어도 DB가 잘못된 모양을 막는다(10 행사 댓글 API §8, §10 "답글 1단계"). */
class CommentSchemaIntegrationTest extends CommentIntegrationTestBase {

    private static final String ROOT = "0192f3a4-0000-7000-8000-000000000001";
    private static final String REPLY = "0192f3a4-0000-7000-8000-000000000002";
    private static final String REPLY_OF_REPLY = "0192f3a4-0000-7000-8000-000000000003";

    @Test
    void 답글의_답글을_직접_넣으면_FK가_거절한다() throws Exception {
        String eventId = publicEventId();
        insertRoot(ROOT, eventId, partner, "본문", NOW);
        insertReply(REPLY, eventId, ROOT, partner, "답글", NOW);

        assertThatThrownBy(() -> insertReply(REPLY_OF_REPLY, eventId, REPLY, partner, "답글의 답글", NOW))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_event_comments_parent");
        assertThat(commentCount()).isEqualTo(2);
    }

    @Test
    void 다른_행사의_부모를_가진_답글을_직접_넣으면_FK가_거절한다() throws Exception {
        String eventId = publicEventId();
        String otherEventId = publicEventId();
        insertRoot(ROOT, eventId, partner, "본문", NOW);

        assertThatThrownBy(() -> insertReply(REPLY, otherEventId, ROOT, partner, "다른 행사의 답글", NOW))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_event_comments_parent");
        assertThat(commentCount()).isEqualTo(1);
    }

    @Test
    void 비었거나_공백뿐인_본문은_CHECK가_거절한다() throws Exception {
        String eventId = publicEventId();

        assertThatThrownBy(() -> insertRoot(ROOT, eventId, partner, "", NOW))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_event_comments_body");
        assertThatThrownBy(() -> insertRoot(ROOT, eventId, partner, "   ", NOW))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_event_comments_body");
        assertThat(commentCount()).isZero();
    }

    @Test
    void 지우지_않은_행의_본문이_NULL이면_CHECK가_거절한다() throws Exception {
        String eventId = publicEventId();

        assertThatThrownBy(() -> jdbcTemplate.update(
                        "INSERT INTO event_comments (id, event_id, author_id, body, created_at)"
                                + " VALUES (?::uuid, ?::uuid, ?::uuid, NULL, now())",
                        ROOT,
                        eventId,
                        partner.getId().toString()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_event_comments_deleted_body");
    }

    @Test
    void 지운_행에_본문이나_수정_시각이_남으면_CHECK가_거절한다() throws Exception {
        String eventId = publicEventId();
        insertRoot(ROOT, eventId, partner, "본문", NOW);
        jdbcTemplate.update("UPDATE event_comments SET edited_at = now() WHERE id = ?::uuid", ROOT);

        assertThatThrownBy(() ->
                        jdbcTemplate.update("UPDATE event_comments SET deleted_at = now() WHERE id = ?::uuid", ROOT))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_event_comments_deleted_body");
        assertThatThrownBy(() -> jdbcTemplate.update(
                        "UPDATE event_comments SET body = NULL, deleted_at = now() WHERE id = ?::uuid", ROOT))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_event_comments_deleted_edit");
    }

    @Test
    void 본문은_코드포인트_1000자까지이고_1001자는_거절한다() throws Exception {
        String eventId = publicEventId();
        insertRoot(ROOT, eventId, partner, "😀".repeat(1000), NOW);

        assertThatThrownBy(() -> insertRoot(REPLY, eventId, partner, "a".repeat(1001), NOW))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(commentCount()).isEqualTo(1);
    }
}
